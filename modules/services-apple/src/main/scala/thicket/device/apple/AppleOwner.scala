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

import scala.concurrent.duration.*
import scala.scalanative.unsafe.*
import thicket.core.{GcState, UiThread}
import thicket.device.*
import thicket.signals.{Signal, Var}

/** Asks for the device's owner through LocalAuthentication: Face ID or Touch ID, else the passcode; on a Mac Touch ID,
  * a paired watch or the account's password.
  *
  * iOS needs `NSFaceIDUsageDescription` in the app's `Info.plist`, and shows it when Face ID is first used; without it
  * both `availability` and `ask` throw `IllegalStateException` saying so. Someone who refuses Face ID there is asked
  * for the passcode instead. Process-wide; needs `libthicketdevice.a`, as [[AppleDevice]] does.
  */
object AppleOwnerCheck extends OwnerCheck {

  private var waiting: Option[Boolean => Unit] = None

  private val answered: DeviceShim.IntCb =
    CFuncPtr2.fromScalaFunction(
      (
        _:      Long,
        passed: CInt
      ) =>
        GcState.guarded {
          val w = waiting
          waiting = None
          w.foreach(_(passed == 1))
        }
    )

  def availability: Availability =
    DeviceShim.thk_dev_owner_availability() match {
      case 0 => Availability.Available
      case 1 => Availability.Unavailable("no passcode is set on this device")
      case 2 =>
        throw IllegalStateException(
          "asking for the device's owner needs NSFaceIDUsageDescription in the app's Info.plist"
        )
      case _ => Availability.Unavailable("this device cannot ask for its owner now")
    }

  def ask(reason: String)(onResult: Boolean => Unit): Unit =
    if waiting.isDefined || availability != Availability.Available then UiThread.run(() => onResult(false))
    else {
      waiting = Some(onResult)
      // evaluatePolicy raises on an empty reason.
      Zone(DeviceShim.thk_dev_owner_ask(toCString(if reason.isBlank then " " else reason), answered, 0L))
    }

  def clock: FiniteDuration = DeviceShim.thk_dev_owner_clock_millis().millis

}

/** The connection, from `NWPathMonitor`. Metered is a path Apple calls expensive (cellular, a personal hotspot) or
  * constrained (Low Data Mode). Process-wide; first use on the main thread; needs `libthicketdevice.a`.
  */
object AppleNetwork extends Network {

  private val changed: DeviceShim.IntCb =
    CFuncPtr2.fromScalaFunction(
      (
        _:   Long,
        now: CInt
      ) => GcState.guarded(current.set(connection(now)))
    )

  private def connection(code: Int): Connection =
    code match {
      case 0 => Connection.Offline
      case 2 => Connection.Online(metered = true)
      case _ => Connection.Online(metered = false)
    }

  lazy private val current: Var[Connection] = Var(connection(DeviceShim.thk_dev_network_start(changed, 0L)))

  def state: Signal[Connection] = current

  /** For self-tests: what the system does when the connection changes. A simulator has the Mac's own connection. */
  object testing {

    def change(to: Connection): Unit =
      DeviceShim.thk_dev_test_network(
        to match {
          case Connection.Offline         => 0
          case Connection.Online(metered) => if metered then 2 else 1
        }
      )

  }

}
