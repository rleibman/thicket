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

package thicket.device.apple

import scala.scalanative.unsafe.*
import thicket.core.{GcState, UiThread}
import thicket.device.*
import thicket.signals.Disposable

/** Time to finish: `UIApplication.beginBackgroundTask` on iOS. macOS does not stop an app nobody is looking at, but
  * slows it down (App Nap), which this keeps away. Process-wide; needs `libthicketdevice.a`, as [[AppleDevice]] does.
  */
object AppleBackgroundWork extends BackgroundWork {

  private val expired: DeviceShim.VoidCb =
    CFuncPtr1.fromScalaFunction((_: Long) => GcState.guarded(holds.expire()))

  private val holds: WorkHolds = WorkHolds(
    name => Zone(DeviceShim.thk_dev_work_begin(toCString(name), expired, 0L)) != 0,
    () => DeviceShim.thk_dev_work_end(),
    UiThread.run(_)
  )

  def begin(name: String)(onExpired: () => Unit): Disposable = holds.begin(name)(onExpired)

  /** For self-tests: whether the system is holding time for us, and what it does when that is up. */
  object testing {

    def held: Boolean = DeviceShim.thk_dev_test_work_held() != 0

    def expire(): Unit = DeviceShim.thk_dev_test_work_expire()

  }

}

/** iOS: a cover over the app whenever it is not the one in use. A Mac's own is [[ScreenPrivacy.unavailable]]. */
object IosScreenPrivacy extends ScreenPrivacy {

  def availability: Availability = Availability.Available

  def hideInSwitcher(hide: Boolean): Unit = DeviceShim.thk_dev_hide_in_switcher(if hide then 1 else 0)

  object testing {

    /** Tells the app it is being left, or is back, and answers how many covers are up. */
    def covers(away: Boolean): Int = DeviceShim.thk_dev_test_covers(if away then 1 else 0)

  }

}
