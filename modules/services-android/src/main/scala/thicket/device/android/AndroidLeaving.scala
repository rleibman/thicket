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

package thicket.device.android

import _root_.android.app.{Activity, Service}
import _root_.android.content.{Context, Intent}
import _root_.android.os.{Build, Handler, IBinder, Looper}
import _root_.android.view.WindowManager
import thicket.device.*
import thicket.renderer.android.ThicketActivity
import thicket.signals.Disposable

/** The service that is running while [[AndroidBackgroundWork]] holds time, and does nothing else: an app with a started
  * service is not stopped or frozen as an app nobody is looking at is. It needs no permission and shows no
  * notification, and Android ends it about a minute after the user leaves. In the app's manifest:
  * {{{
  * <service android:name="thicket.device.android.ThicketWorkService" android:exported="false" />
  * }}}
  */
final class ThicketWorkService extends Service {

  override def onBind(intent: Intent): IBinder = null

  // Not started again if the process is killed: the work went with it.
  override def onStartCommand(
    intent:  Intent,
    flags:   Int,
    startId: Int
  ): Int = Service.START_NOT_STICKY

  override def onDestroy(): Unit = {
    super.onDestroy()
    AndroidBackgroundWork.destroyed()
  }

}

/** Time to finish, as a started service: [[ThicketWorkService]], which must be in the app's manifest; without it
  * `begin` throws `IllegalStateException` saying so. Work begun while the app is already in the background gets no
  * time.
  */
final class AndroidBackgroundWork(context: Context) extends BackgroundWork {

  private val app: Context = Option(context.getApplicationContext).getOrElse(context)

  def begin(name: String)(onExpired: () => Unit): Disposable = {
    AndroidBackgroundWork.app = Some(app)
    AndroidBackgroundWork.holds.begin(name)(onExpired)
  }

}

object AndroidBackgroundWork {

  private val main = Handler(Looper.getMainLooper)
  private var app: Option[Context] = None

  /** How many of the service's ends we asked for: any other is Android taking the time back. */
  private var asked = 0

  private def intent(c: Context): Intent = Intent(c, classOf[ThicketWorkService])

  private val holds: WorkHolds = WorkHolds(
    _ => app.exists(start),
    () => app.foreach(c => if c.stopService(intent(c)) then asked += 1),
    f => { val _ = main.post(() => f()) }
  )

  private def start(c: Context): Boolean = {
    // Android refuses with an IllegalStateException when the app is already in the background.
    val component =
      try Some(Option(c.startService(intent(c))))
      catch { case _: IllegalStateException => None }
    component.exists { found =>
      if found.isEmpty then {
        holds.expire()
        throw IllegalStateException(
          "finishing work in the background needs Thicket's service in AndroidManifest.xml: " +
            """<service android:name="thicket.device.android.ThicketWorkService" android:exported="false" />"""
        )
      }
      true
    }
  }

  private[android] def destroyed(): Unit = if asked > 0 then asked -= 1 else holds.expire()

}

/** The app switcher's picture of the app, on every [[ThicketActivity]]. Process-wide. */
object AndroidScreenPrivacy extends ScreenPrivacy {

  private var hidden = false

  def availability: Availability = Availability.Available

  def hideInSwitcher(hide: Boolean): Unit = {
    hidden = hide
    ThicketActivity.current.foreach(apply)
  }

  private def apply(activity: Activity): Unit =
    if Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU then activity.setRecentsScreenshotEnabled(!hidden)
    else if hidden then activity.getWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else activity.getWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

  locally {
    val _ = ThicketActivity.listen(new ThicketActivity.Listener {

      // A new Activity, after a rotation say, starts with neither. Left alone unless asked: the app may set its own.
      override def started(activity: ThicketActivity): Unit = if hidden then apply(activity)

    })
  }

}
