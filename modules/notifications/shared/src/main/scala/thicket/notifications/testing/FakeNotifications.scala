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

package thicket.notifications.testing

import scala.collection.mutable
import thicket.device.{Availability, Permission}
import thicket.notifications.{Notice, Notifications}
import thicket.signals.Disposable

/** [[Notifications]] a test reads and drives: what is up, what is still to come, and [[open]] for the user's tap. */
final class FakeNotifications(var allowed: Boolean = true) extends Notifications {

  /** Those up now, by id. */
  val shown: mutable.LinkedHashMap[String, Notice] = mutable.LinkedHashMap.empty

  /** Those to come, by id, with the time of each. */
  val scheduled: mutable.LinkedHashMap[String, (Notice, Long)] = mutable.LinkedHashMap.empty

  private val inbox = thicket.notifications.Opened(_())

  def availability: Availability =
    if allowed then Availability.Available else Availability.NeedsPermission(Permission.Notifications)

  def show(notice: Notice): Unit = if allowed then shown(notice.id) = notice

  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit = scheduled(notice.id) = notice -> atMillis

  def cancel(id: String): Unit = {
    shown.remove(id)
    val _ = scheduled.remove(id)
  }

  def cancelAll(): Unit = {
    shown.clear()
    scheduled.clear()
  }

  def onOpen(f: String => Unit): Disposable = inbox.listen(f)

  /** Time reaches `millis`: what was to come by then is up. */
  def reach(millis: Long): Unit = {
    val due = scheduled.values.filter(_._2 <= millis).map(_._1).toList
    due.foreach { n =>
      scheduled.remove(n.id)
      show(n)
    }
  }

  /** The user opens it; it goes from the screen, as on a phone. */
  def open(id: String): Unit = {
    shown.remove(id)
    inbox.opened(id)
  }

}
