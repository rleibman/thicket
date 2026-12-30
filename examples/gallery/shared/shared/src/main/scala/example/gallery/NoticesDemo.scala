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

import thicket.device.Availability
import thicket.notifications.{Notice, Notifications}
import thicket.signals.{Owner, Signal, Var}

/** The Notifications section's state: one put up now, one a little later, and which was opened. */
final class NoticesDemo(notices: Notifications)(using owner: Owner) {

  private val able:  Var[String] = Var(NoticesDemo.ableLabel(notices.availability))
  private val heard: Var[String] = Var(NoticesDemo.noneOpened)

  // As the app starts, so that the tap that started it is heard.
  owner.own(notices.onOpen { id =>
    println(s"[gallery] opened notification $id")
    heard.set(NoticesDemo.openedLabel(id))
  })

  /** As it was when the screen was made, or a button last pressed. */
  val availability: Signal[String] = able

  val opened: Signal[String] = heard

  def show(): Unit = {
    look()
    notices.show(NoticesDemo.now)
  }

  def later(): Unit = {
    look()
    notices.schedule(NoticesDemo.later, System.currentTimeMillis() + NoticesDemo.laterMs)
  }

  def cancelAll(): Unit = {
    look()
    notices.cancelAll()
  }

  private def look(): Unit = able.set(NoticesDemo.ableLabel(notices.availability))

}

object NoticesDemo {

  val now: Notice =
    Notice(
      "now",
      "The kettle is on",
      "Put up at once by the gallery",
      lockScreen = Some("Something in the kitchen")
    )

  val later: Notice = Notice("later", "Tea is ready", "Put up five seconds after you asked")

  val laterMs: Long = 5000L

  val noneOpened: String = "Opened: none yet"

  def openedLabel(id: String): String = s"Opened: $id"

  def ableLabel(a: Availability): String =
    a match {
      case Availability.Available          => "Notifying: allowed"
      case Availability.NeedsPermission(_) => "Notifying: ask in the Device section first"
      case Availability.Unavailable(why)   => s"Notifying: $why"
    }

}
