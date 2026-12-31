/*
 * Copyright 2026 Roberto Leibman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package thicket.renderer.android

import _root_.android.app.Activity
import _root_.android.content.Intent
import _root_.android.os.{Build, Bundle, Handler, Looper}
import _root_.android.transition.{Slide, TransitionManager}
import _root_.android.view.{Menu, MenuItem, View, WindowInsets}
import _root_.android.widget.FrameLayout
import _root_.android.window.{OnBackInvokedCallback, OnBackInvokedDispatcher}
import scala.annotation.nowarn
import thicket.core.{Action, AppRoot, Theme}
import thicket.renderer.spi.{Host, Mounted, Reconciler}
import thicket.signals.{Disposable, Owner, Signal, Tracking}

/** The Android host: an `Activity` that mounts an [[AppRoot]] and applies its chrome the platform's way.
  *
  * An app subclasses it and supplies [[createApp]]; everything else a host does is here. It used to be in each example
  * — the todo app's `MainActivity` had it, the gallery's `GalleryActivity` had a thinner copy without back handling or
  * Up — so an app had to copy about 120 lines out of an example (review 2026-10-20, P3-3).
  *
  *   - **Threads.** `Host.install` on the main thread: the graph belongs to it, and `UiThread` posts reach it through
  *     the main `Looper`.
  *   - **Pages.** One child view per `AppRoot.pages` entry, all kept mounted, the top one visible; a push slides in
  *     with the platform's `Slide`. Each page's owner is a child of the Activity's, so when the Activity is destroyed —
  *     on rotation, say — every page's effects stop with it (P2-19).
  *   - **Chrome.** Title, Up and the options menu follow the top screen; Back and Up pop, and Back at the root finishes
  *     the Activity.
  *   - **Links and saved screens.** With `Links` on the app's `NavHost`, a link opens its screen, and an app Android
  *     closed in the background shows the screens it had.
  *   - **Device services.** Start, stop, destruction, permission results and activity results go to every
  *     [[ThicketActivity.Listener]], which is how `thicket-services-android` hears them without the app forwarding
  *     anything (`docs/16` §16.7).
  */
abstract class ThicketActivity extends Activity {

  /** The app to show, built under the Activity's owner. `saved` is what [[onSaveInstanceState]] stored, if anything. */
  protected def createApp(saved: Option[Bundle])(using Owner): AppRoot

  /** Installed before anything is mounted. The default follows the user's Android theme entirely. */
  protected def theme: Theme = Theme.platform

  /** Called once the first pages are on screen: a self-test starts here. */
  protected def started(): Unit = ()

  /** The Activity's lifetime: every page, and everything the app made, is owned under it. */
  protected val rootOwner: Owner = Owner()

  // Set once in onCreate; read by everything after.
  private[thicket] var root:      AppRoot = scala.compiletime.uninitialized
  private[thicket] var renderer:  AndroidRenderer = scala.compiletime.uninitialized
  private[thicket] var container: FrameLayout = scala.compiletime.uninitialized

  /** What the pages were last told of the system's bars, for a page that comes later. */
  private var lastInsets: Option[WindowInsets] = None

  /** One mounted page per entry id, in stack order. */
  private val livePages = scala.collection.mutable.LinkedHashMap.empty[Long, (View, Mounted[View], Owner)]

  /** The view of the page on top, once there is one. */
  private[thicket] def topPage: Option[View] = livePages.lastOption.map(_._2._1)

  /** How many pages are mounted, for tests. */
  private[thicket] def pageCount: Int = livePages.size

  override def onCreate(saved: Bundle): Unit = {
    super.onCreate(saved)
    ThicketActivity.live += this
    val main = Handler(Looper.getMainLooper)
    Host.install(f => { val _ = main.post(() => f()) })
    Theme.install(theme)
    renderer = AndroidRenderer(this)
    renderer.pageInsets = v => lastInsets.filter(_ => v.getRootView eq container.getRootView)
    given Owner = rootOwner
    root = createApp(Option(saved))
    // Before the first page is mounted. An Activity made anew still has the link it was first opened with, which is
    // among the screens it saved; and so has one opened from the list of recent apps, where the user chose no link.
    Option(saved) match {
      case Some(b) => Option(b.getStringArray(ThicketActivity.Screens)).foreach(s => root.restoreScreens(s.toSeq))
      case None    =>
        if (getIntent.getFlags & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0 then openLink(getIntent)
    }

    // Not Fragments: `android.app.Fragment` is deprecated and the AndroidX one would be a
    // dependency. A FrameLayout and `android.transition` are platform API, and enough.
    container = FrameLayout(this)
    makeRoomForKeyboard()
    setContentView(container)
    Signal.effect(syncPages())

    Signal.effect(setTitle(root.title()))
    Signal.effect {
      val up = root.canGoBack()
      Option(getActionBar).foreach(_.setDisplayHomeAsUpEnabled(up))
    }
    // Android builds the menu on its own schedule: say it changed, and it asks.
    Signal.effect {
      currentActions = root.actions()
      invalidateOptionsMenu()
    }
    registerBackHandler()
    started()
  }

  /** End the screen where the keyboard starts.
    *
    * Android did this itself, by making the window smaller, until targetSdk 35 drew every app to the screen's edges: a
    * field low on a form was then typed into behind the keyboard. A `Scroll` that gets smaller brings its focused field
    * into view, and what is pinned to the bottom goes up with it. Before Android 11, and where the window still fits
    * inside the system's bars, the old way works and no keyboard is reported here.
    */
  private def makeRoomForKeyboard(): Unit =
    if Build.VERSION.SDK_INT >= Build.VERSION_CODES.R then
      container.setOnApplyWindowInsetsListener {
        (
          v:      View,
          insets: WindowInsets
        ) =>
          val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
          v.setPadding(0, 0, 0, keyboard)
          // The navigation bar is behind the keyboard, so `SafeArea` leaves it no room of its own meanwhile.
          val forPages = if keyboard == 0 then insets else insets.inset(0, 0, 0, keyboard)
          lastInsets = Some(forPages)
          forPages
      }

  /** Bring the container in line with `AppRoot.pages`; only the top page is visible. */
  private def syncPages()(using Tracking): Unit = {
    val pages = root.pages()
    val live = pages.view.map(_.id).toSet
    // Untracked: mounting reads the page's own signals, and a tracked mount would make them
    // dependencies of this effect, whose next run would then dispose the page's effects.
    Signal.untracked {
      livePages.keys.toSeq.reverse.filterNot(live).foreach { id =>
        livePages.remove(id).foreach {
          (
            view,
            mounted,
            owner
          ) =>
            container.removeView(view)
            mounted.dispose()
            owner.dispose()
        }
      }
      pages.filterNot(p => livePages.contains(p.id)).foreach { p =>
        val pageOwner = Owner.child(using rootOwner)
        val mounted = {
          given Owner = pageOwner
          Reconciler.mount(renderer, p.content)
        }
        livePages(p.id) = (mounted.handle, mounted, pageOwner)
        container.addView(mounted.handle)
      }
      TransitionManager.beginDelayedTransition(container, Slide())
      val top = livePages.lastOption.map(_._1)
      livePages.foreach(
        (
          id,
          entry
        ) => entry._1.setVisibility(if top.contains(id) then View.VISIBLE else View.GONE)
      )
    }
  }

  private var currentActions: Seq[Action] = Nil

  override def onCreateOptionsMenu(menu: Menu): Boolean = {
    menu.clear()
    currentActions.zipWithIndex.foreach {
      (
        a,
        i
      ) =>
        val item = menu.add(Menu.NONE, i, i, a.label)
        item.setEnabled(a.enabled)
        // IF_ROOM, not ALWAYS: Android decides what fits on the bar and what overflows.
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
    }
    true
  }

  /** Up first: `android.R.id.home` is a platform id and could collide with an action index. */
  override def onOptionsItemSelected(item: MenuItem): Boolean =
    if item.getItemId == _root_.android.R.id.home then {
      val _ = root.back()
      true
    } else
      currentActions.lift(item.getItemId) match {
        case Some(a) => a.onTap(); true
        case None    => super.onOptionsItemSelected(item)
      }

  /** Android 13+'s dispatcher, which also drives the predictive back gesture. */
  private def registerBackHandler(): Unit =
    if Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU then
      getOnBackInvokedDispatcher.registerOnBackInvokedCallback(
        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
        new OnBackInvokedCallback {
          def onBackInvoked(): Unit = if !root.back() then finish()
        }
      )

  /** Pre-Android-13 fallback; the dispatcher above supersedes it where available. */
  @nowarn("cat=deprecation")
  override def onBackPressed(): Unit =
    if !root.back() then super.onBackPressed()

  /** The link `intent` carries, if it is one: the manifest says which come here. */
  private def openLink(intent: Intent): Unit =
    if intent.getAction == Intent.ACTION_VIEW then
      Option(intent.getDataString).foreach { link =>
        val _ = root.open(link)
      }

  /** A link followed while the app is running. The manifest must say `launchMode="singleTop"`, or Android starts a
    * second copy of the Activity instead.
    */
  override def onNewIntent(intent: Intent): Unit = {
    super.onNewIntent(intent)
    openLink(intent)
  }

  /** Android calls this before it may close the app in the background, and gives it back to `onCreate`. */
  override def onSaveInstanceState(out: Bundle): Unit = {
    super.onSaveInstanceState(out)
    val screens = root.savedScreens
    if screens.nonEmpty then out.putStringArray(ThicketActivity.Screens, screens.toArray)
  }

  override def onStart(): Unit = {
    super.onStart()
    ThicketActivity.startedOnes += this
    ThicketActivity.tell(_.started(this))
  }

  override def onStop(): Unit = {
    ThicketActivity.startedOnes -= this
    ThicketActivity.tell(_.stopped(this))
    super.onStop()
  }

  override def onRequestPermissionsResult(
    requestCode: Int,
    permissions: Array[String],
    results:     Array[Int]
  ): Unit =
    if !ThicketActivity.listeners.exists(_.permissionsResult(this, requestCode, permissions, results)) then
      super.onRequestPermissionsResult(requestCode, permissions, results)

  override def onActivityResult(
    requestCode: Int,
    resultCode:  Int,
    data:        Intent
  ): Unit =
    if !ThicketActivity.listeners.exists(_.activityResult(this, requestCode, resultCode, Option(data))) then
      super.onActivityResult(requestCode, resultCode, data)

  override def onDestroy(): Unit = {
    rootOwner.dispose()
    ThicketActivity.live -= this
    ThicketActivity.tell(_.destroyed(this))
    super.onDestroy()
  }

}

object ThicketActivity {

  /** Where the saved state keeps `AppRoot.savedScreens`. */
  private val Screens = "thicket.screens"

  /** What a device service hears from every [[ThicketActivity]], on the main thread. Each method has a default that
    * does nothing.
    */
  trait Listener {

    /** `onStart`: the Activity is on screen. */
    def started(activity: ThicketActivity): Unit = ()

    /** `onStop`: the Activity is off screen. `activity.isChangingConfigurations` says whether it is only being
      * recreated, as on a rotation.
      */
    def stopped(activity: ThicketActivity): Unit = ()

    /** `onDestroy`, after the Activity's owner is disposed. `isFinishing` says whether it is closing for good. */
    def destroyed(activity: ThicketActivity): Unit = ()

    /** `onRequestPermissionsResult`. True if the request was this listener's. */
    def permissionsResult(
      activity:    ThicketActivity,
      requestCode: Int,
      permissions: Array[String],
      results:     Array[Int]
    ): Boolean = false

    /** `onActivityResult`: a picker, the camera or another app answering `startActivityForResult`. `data` is `None`
      * when the user cancelled. True if the request was this listener's.
      */
    def activityResult(
      activity:    ThicketActivity,
      requestCode: Int,
      resultCode:  Int,
      data:        Option[Intent]
    ): Boolean = false

  }

  // Main thread only, as are the Activity callbacks that read and write them.
  private val listeners = scala.collection.mutable.ArrayBuffer.empty[Listener]
  private val live = scala.collection.mutable.LinkedHashSet.empty[ThicketActivity]
  private val startedOnes = scala.collection.mutable.LinkedHashSet.empty[ThicketActivity]

  /** Adds `l`, from the main thread; disposing the result removes it. */
  def listen(l: Listener): Disposable = {
    listeners += l
    () => { val _ = listeners -= l }
  }

  /** The most recently created Activity not yet destroyed: the one a permission dialog is asked from. */
  def current: Option[ThicketActivity] = live.lastOption

  /** Whether any Activity is between `onStart` and `onStop`. */
  def anyStarted: Boolean = startedOnes.nonEmpty

  private def tell(f: Listener => Unit): Unit = listeners.toList.foreach(f)

}
