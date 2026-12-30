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

package thicket.notifications.apple

import scala.scalanative.unsafe.*
import thicket.core.{GcState, UiThread}
import thicket.device.{Availability, Permission, PermissionStatus}
import thicket.device.apple.{ApplePermissions, DeviceShim}
import thicket.notifications.*
import thicket.signals.Disposable

/** The app's notifications on iOS and macOS, through `UNUserNotificationCenter`. Process-wide, from the main thread;
  * needs `libthicketdevice.a`, as `AppleDevice` does.
  *
  * An app that uses it is the centre's delegate from before `main`, since iOS tells the tap that started an app only to
  * a delegate that is there by then. That tap waits for the first [[onOpen]].
  *
  * The system keeps those to come, to the second, whether or not the app runs. iOS keeps only the 64 nearest. A macOS
  * executable outside an app bundle has none: `availability` says so, and the rest does nothing.
  */
object AppleNotifications extends Notifications {

  /** `thicket_notice_early.c`. */
  @extern
  private object early {

    def thk_notice_linked(): Unit = extern

  }

  private val inbox = Opened(f => UiThread.run(f))

  private val opened: DeviceShim.TextCb =
    CFuncPtr2.fromScalaFunction(
      (
        _:  Long,
        id: CString
      ) => GcState.guarded(inbox.opened(fromCString(id)))
    )

  /** Whether there is a centre to talk to: asking for it outside a bundle ends the process. */
  lazy private val started: Boolean = {
    val bundled = fromCString(DeviceShim.thk_dev_permission_missing(Permission.Notifications.ordinal)).isEmpty
    early.thk_notice_linked()
    if bundled then DeviceShim.thk_dev_notice_start(opened, 0L)
    bundled
  }

  def availability: Availability =
    if !started then Availability.Unavailable("notifications need the app to run from an app bundle")
    else if ApplePermissions.status(Permission.Notifications) == PermissionStatus.Granted then Availability.Available
    else Availability.NeedsPermission(Permission.Notifications)

  def show(notice: Notice): Unit = schedule(notice, 0L)

  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit =
    if started then
      Zone(
        DeviceShim
          .thk_dev_notice_put(toCString(notice.id), toCString(notice.title), toCString(notice.body), atMillis)
      )

  def cancel(id: String): Unit = if started then Zone(DeviceShim.thk_dev_notice_remove(toCString(id)))

  def cancelAll(): Unit = if started then DeviceShim.thk_dev_notice_remove_all()

  def onOpen(f: String => Unit): Disposable = {
    val _ = started
    inbox.listen(f)
  }

  /** For self-tests: how many the system says are up, or still to come. */
  object testing {

    def shown: Int = if started then DeviceShim.thk_dev_test_notice_count(1) else 0

    def waiting: Int = if started then DeviceShim.thk_dev_test_notice_count(0) else 0

  }

}
