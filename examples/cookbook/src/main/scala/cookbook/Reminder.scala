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

package cookbook

// show
import thicket.core.Element
import thicket.core.dsl.*
import thicket.device.{Availability, PermissionStatus, Permissions}
import thicket.notifications.{Notice, Notifications}
import thicket.signals.Var

def reminderScreen(
  notices:     Notifications,
  permissions: Permissions,
  now:         () => Long
): Element = {
  val said = Var("")

  def remind(): Unit = {
    notices.schedule(Notice("tea", "Tea is ready"), now() + 5 * 60 * 1000)
    said.set("I'll tell you in five minutes.")
  }

  // Ask for the permission when it is needed, so that the user sees what it is for.
  def pressed(): Unit =
    notices.availability match {
      case Availability.Available          => remind()
      case Availability.Unavailable(why)   => said.set(why)
      case Availability.NeedsPermission(p) =>
        permissions.request(p) {
          case PermissionStatus.Granted => remind()
          case _                        => said.set("Allow notifications in the system settings to be reminded.")
        }
    }

  Column(spacing = 12, padding = 16)(
    Button("Remind me about the tea")(pressed()),
    Label(said)
  )
}
// end
