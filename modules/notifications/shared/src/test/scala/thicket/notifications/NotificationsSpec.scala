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

package thicket.notifications

import scala.collection.mutable
import thicket.device.{Availability, Permission}
import thicket.notifications.testing.FakeNotifications
import zio.test.*

object NotificationsSpec extends ZIOSpecDefault {

  final private class Desk {

    var time = 1000L
    val shown:   mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty
    val timers:  mutable.ArrayBuffer[(Long, () => Unit)] = mutable.ArrayBuffer.empty
    val waiting: WhileRunning =
      WhileRunning(
        () => time,
        (
          ms,
          f
        ) => timers += (time + ms) -> f,
        n => shown += s"${n.id}:${n.title}"
      )

    /** Time passes, and with it every timer that is due, those set on the way included. */
    def pass(ms: Long): Unit = {
      val until = time + ms
      while timers.exists(_._1 <= until) do {
        val t = timers.minBy(_._1)
        timers -= t
        time = time.max(t._1)
        t._2()
      }
      time = until
    }

  }

  def spec: Spec[Any, Nothing] =
    suite("Notifications")(
      test("while running: each is shown at its time, once") {
        val d = Desk()
        d.waiting.schedule(Notice("late", "b"), 200000L)
        d.waiting.schedule(Notice("soon", "a"), 3000L)
        d.pass(1999)
        val before = d.shown.toList
        d.pass(1)
        val soon = d.shown.toList
        d.pass(10000000L)
        assertTrue(
          before.isEmpty,
          soon == List("soon:a"),
          d.shown.toList == List("soon:a", "late:b"),
          d.waiting.size == 0
        )
      },
      test("while running: a time already past is shown in the next turn") {
        val d = Desk()
        d.waiting.schedule(Notice("a", "a"), 5L)
        val before = d.shown.size
        d.pass(0)
        assertTrue(before == 0, d.shown.size == 1)
      },
      test("while running: the same id again replaces it, and one cancelled is not shown") {
        val d = Desk()
        d.waiting.schedule(Notice("a", "old"), 2000L)
        d.waiting.schedule(Notice("a", "new"), 4000L)
        d.waiting.schedule(Notice("b", "b"), 3000L)
        d.waiting.cancel("b")
        d.pass(10000)
        assertTrue(d.shown.toList == List("a:new"))
      },
      test("while running: a clock set forward is noticed within a minute") {
        val d = Desk()
        d.waiting.schedule(Notice("a", "a"), 100000000L)
        d.time = 100000000L
        d.pass(0)
        assertTrue(d.shown.toList == List("a:a"))
      },
      test("the tap that started the app is heard by the first to listen, once, and not from inside onOpen") {
        val turns = mutable.ArrayBuffer.empty[() => Unit]
        val inbox = Opened(turns += _)
        val heard = mutable.ArrayBuffer.empty[String]
        inbox.opened("tea")
        inbox.listen(id => heard += s"first $id")
        val inside = heard.size
        turns.toList.foreach(_())
        inbox.listen(id => heard += s"second $id")
        turns.toList.foreach(_())
        assertTrue(inside == 0, heard.toList == List("first tea"))
      },
      test("everyone listening hears a tap, until disposed") {
        val inbox = Opened(_())
        val heard = mutable.ArrayBuffer.empty[String]
        val a = inbox.listen(id => heard += s"a $id")
        inbox.listen(id => heard += s"b $id")
        inbox.opened("1")
        a.dispose()
        inbox.opened("2")
        assertTrue(heard.toList == List("a 1", "b 1", "b 2"))
      },
      test("FakeNotifications: allowed or not, scheduled, reached, opened and cancelled") {
        val f = FakeNotifications(allowed = false)
        val asks = f.availability
        f.show(Notice("no", "no"))
        val none = f.shown.isEmpty
        f.allowed = true
        val heard = mutable.ArrayBuffer.empty[String]
        f.onOpen(heard += _)
        f.schedule(Notice("a", "a"), 10L)
        f.schedule(Notice("b", "b"), 20L)
        f.reach(10L)
        val up = f.shown.keys.toList
        f.open("a")
        f.cancel("b")
        assertTrue(
          asks == Availability.NeedsPermission(Permission.Notifications),
          none,
          up == List("a"),
          heard.toList == List("a"),
          f.shown.isEmpty,
          f.scheduled.isEmpty
        )
      }
    ) @@ TestAspect.sequential

}
