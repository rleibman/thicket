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

package example.gallery

import thicket.device.{Availability, BackgroundWork, ScreenPrivacy}
import thicket.signals.{Disposable, Signal, Var}

/** The Leaving section's state: a piece of work that asks for time to finish, and the app switcher's picture. */
final class LeavingDemo(
  work:    BackgroundWork,
  privacy: ScreenPrivacy
) {

  private val state: Var[String] = Var(LeavingDemo.none)
  private var hold:  Option[Disposable] = None

  val status: Signal[String] = state

  val canHide: Boolean = privacy.availability == Availability.Available

  val privacyLabel: String =
    privacy.availability match {
      case Availability.Unavailable(why) => s"App switcher: $why"
      case _                             => "App switcher: the screen can be hidden"
    }

  def start(): Unit = {
    hold.foreach(_.dispose())
    state.set(LeavingDemo.running)
    hold = Some(work.begin("gallery") { () =>
      hold = None
      state.set(LeavingDemo.expired)
    })
  }

  def finish(): Unit = {
    hold.foreach(_.dispose())
    hold = None
    state.set(LeavingDemo.finished)
  }

  def hide(on: Boolean): Unit = privacy.hideInSwitcher(on)

}

object LeavingDemo {

  val none:     String = "Work: none"
  val running:  String = "Work: running, and the system knows"
  val finished: String = "Work: finished"
  val expired:  String = "Work: out of time"
  val noHiding: String = "no way to hide it on this desktop"

}
