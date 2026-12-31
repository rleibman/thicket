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

package thicket.renderer.apple

import scala.scalanative.unsafe.*
import thicket.core.{AppRoot, GcState, NavPage}
import thicket.renderer.spi.{Host, Mounted, Reconciler}
import thicket.signals.{Owner, Signal}

/** Hosts an element tree in an AppKit window.
  *
  * The whole entry point for a macOS target: `AppleApp.run("Title")(ui)`.
  */
object AppleApp {

  // A CFuncPtr cannot close over local state, so the mount parameters live here (S4).
  private var build: Owner ?=> AppRoot =
    (_: Owner) ?=> throw IllegalStateException("AppleApp.run was not given a UI")

  private val rootOwner = Owner()

  /** The mounted root view, available once the window has been built. The demo reads the tree back out of it with
    * `testing.AppleInspect`.
    */
  private[thicket] var rootHandle: Shim.Handle = null

  /** The renderer that mounted the tree. The demo's self-test asks it what a handle was created as; nothing in the
    * framework needs it.
    */
  private[thicket] var renderer: AppleRenderer = null

  /** Runs `f` on the main thread. Safe from any thread the platform permits — which on Apple means the main thread or a
    * Scala-created thread, never a GCD worker (S1).
    */
  def postToUi(f: () => Unit): Unit = Shim.sui_run_on_main(Handles.tapTrampoline, Handles.registerOneShot(f))

  /** [[postToUi]], after at least `delayMs`. */
  def postToUiAfter(delayMs: Int)(f: () => Unit): Unit =
    Shim.sui_run_on_main_after(delayMs, Handles.tapTrampoline, Handles.registerOneShot(f))

  /** Where a relative path of the app's own is — the lookup `ImageSource.FromFile` makes: as given when it exists from
    * the working directory (a binary run from its project), otherwise inside the app bundle's resources. An iOS app's
    * working directory is `/`, so an app that wants the *bytes* of its own file reads them from here (#73).
    */
  def resourcePath(path: String): String =
    Zone {
      val p = Shim.sui_resource_path(toCString(path))
      if p == null then path else fromCString(p)
    }

  /** Whether the platform's image class — `NSImage`, `UIImage` — decodes `bytes`. For a host choosing between two files
    * of one picture: AppKit draws SVG on macOS 14 and later but not on 13, the shim's minimum, and UIKit does not draw
    * it from a file or bytes at all (#85). Asks the decoder itself rather than the OS version, so the answer is what
    * the image view would do with the same bytes.
    */
  def decodesImage(bytes: Array[Byte]): Boolean =
    bytes.nonEmpty && Zone {
      val buf = alloc[Byte](bytes.length)
      var i = 0
      while i < bytes.length do {
        buf(i) = bytes(i)
        i += 1
      }
      Shim.sui_image_decodes(buf, bytes.length) == 1
    }

  /** Between the addresses of the screens handed to the shim: a control character no address has. */
  private val ScreenSeparator = '\u001f'

  /** Fired by the shim from `applicationDidFinishLaunching`, so the window and its root view exist by the time the tree
    * is mounted.
    */
  private val onReady: Shim.VoidCb =
    CFuncPtr1.fromScalaFunction((_: Long) =>
      GcState.guarded {
        renderer = AppleRenderer()
        given Owner = rootOwner
        val root = build

        // iOS closed the app in the background: the screens it had, before the first is mounted.
        val saved = Shim.sui_saved_screens()
        if saved != null then root.restoreScreens(fromCString(saved).split(ScreenSeparator).toSeq.filter(_.nonEmpty))

        // The stack is rendered the platform's way (`AppRoot.pages`): a navigation
        // controller on iOS, a sidebar on macOS. Each page is mounted once and stays mounted
        // while it is covered, which is what keeps the screen below a push alive.
        Signal.effect {
          val ps = root.pages()
          Signal.untracked(showPages(ps))
        }

        // The platform popped its own stack — a swipe, a back button, a sidebar choice.
        // `Nav` follows, or the two stacks diverge and the chrome starts lying.
        Shim.sui_on_pages_popped(
          Handles.intTrampoline,
          Handles.registerInt { depth =>
            while root.pages.now.size > depth && root.back() do ()
          }
        )

        // Native chrome, driven from AppRoot rather than drawn into the element tree: the
        // window title follows the top screen.
        Signal.effect(Zone(Shim.sui_window_set_title(toCString(root.title()))))

        // Told each time they change, because iOS asks the host for them, at a moment of its own.
        Signal.effect {
          val _ = root.pages()
          Zone(Shim.sui_set_screens(toCString(root.savedScreens.mkString(ScreenSeparator.toString))))
        }
        // Last: a link that started the app opens its screen now, over the ones above.
        Shim.sui_on_link(
          Handles.textTrampoline,
          Handles.texts.register { link =>
            val _ = root.open(link)
          }
        )
      }
    )

  /** The mounted content of each live page, by entry id, with the owner its effects belong to. */
  private val pageMounts = scala.collection.mutable.LinkedHashMap.empty[Long, (Owner, Mounted[Shim.Handle])]

  /** The mounted root of each page on the stack, bottom first. */
  private[thicket] def pageHandles: List[Shim.Handle] = pageMounts.values.map(_._2.handle).toList

  private def showPages(ps: Seq[NavPage]): Unit = {
    ps.foreach { p =>
      if !pageMounts.contains(p.id) then {
        // Owned by the root, not by the effect that noticed the page: re-running the effect on
        // the next push must not dispose the pages it already mounted.
        val o = Owner.child(using rootOwner)
        pageMounts(p.id) = (o, Reconciler.mount(renderer, p.content)(using o))
      }
    }
    Shim.sui_pages_begin()
    ps.foreach(p => Zone(Shim.sui_pages_add(p.id, pageMounts(p.id)._2.handle, toCString(p.screen.title))))
    Shim.sui_pages_commit()

    // Only after the platform has let go of them.
    val live = ps.map(_.id).toSet
    pageMounts.keys.filterNot(live).toList.foreach { id =>
      pageMounts.remove(id).foreach {
        (
          o,
          m
        ) =>
          m.dispose()
          o.dispose()
      }
    }
    ps.lastOption.foreach(top => rootHandle = pageMounts(top.id)._2.handle)
  }

  def run(
    title:  String,
    width:  Int = 480,
    height: Int = 460
  )(
    ui: Owner ?=> AppRoot
  ): Unit = {
    // The signal graph belongs to the main thread, and anything posted through UiThread is
    // delivered there — through dispatch_async(main), never a GCD worker (S1).
    Host.install(postToUi)
    build = ui

    // From here AppKit's run loop owns this thread, so Scala must not look Managed to the
    // GC while it is parked there (S3). `sui_app_start` does not return.
    GcState.releaseMainThread()
    Zone(Shim.sui_app_start(width, height, toCString(title), onReady, 0L))
  }

}
