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
import thicket.device.Availability
import thicket.signals.{Disposable, ErrorSink}

/** What a notification says.
  *
  * @param id
  *   the app's own name for it, never shown: another with the same id takes its place, and it is what
  *   [[Notifications.onOpen]] hears
  * @param lockScreen
  *   on Android, what a locked phone shows instead when its owner has chosen to hide what is private. Without it
  *   Android says only that there is something. iOS decides for itself, by the owner's "Show Previews"
  */
final case class Notice(
  id:         String,
  title:      String,
  body:       String = "",
  lockScreen: Option[String] = None
)

/** Notifications the app itself puts up, now or at a time to come. Nothing here comes from a server.
  *
  * {{{
  * notices.availability match {
  *   case Availability.NeedsPermission(p) => Button("Remind me")(permissions.request(p)(_ => ()))
  *   case Availability.Available          => Button("Remind me")(notices.schedule(Notice("tea", "Tea is ready"), inFiveMinutes))
  *   case Availability.Unavailable(why)   => Label(why)
  * }
  * }}}
  *
  * From the UI thread.
  */
trait Notifications {

  /** `NeedsPermission` until the user allows them, which they can take back at any time. */
  def availability: Availability

  /** Puts it up now, also while the app is in front. Nothing is seen without the permission. */
  def show(notice: Notice): Unit

  /** Puts it up at `atMillis`, in milliseconds since 1970: at once if that has passed. On a phone it does not need the
    * app to be running then, and outlives a restart; on a desktop it is only shown while the app runs. How exact it is
    * is the platform's choice: see the documentation.
    */
  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit

  /** Takes it down if it is up, and forgets it if it is still to come. */
  def cancel(id: String): Unit

  /** [[cancel]] for every one of the app's. */
  def cancelAll(): Unit

  /** Hears the id of a notification the user opened, on the UI thread, once the app is coming to the front. The tap
    * that started the app is heard too, by the first to listen: so listen as the app starts. Dispose the result to
    * stop.
    */
  def onOpen(f: String => Unit): Disposable

}

object Notifications {

  /** Where there are none, for `reason`. */
  def unavailable(reason: String): Notifications =
    new Notifications {

      def availability: Availability = Availability.Unavailable(reason)

      def show(notice: Notice): Unit = ()

      def schedule(
        notice:   Notice,
        atMillis: Long
      ): Unit = ()

      def cancel(id: String): Unit = ()

      def cancelAll(): Unit = ()

      def onOpen(f: String => Unit): Disposable = () => ()

    }

}

/** Who hears of a notification opened, and the one opened before anybody listened. `later` runs something on the UI
  * thread in its next turn.
  */
final private[notifications] class Opened(later: (() => Unit) => Unit) {

  private val listeners = mutable.LinkedHashMap.empty[Long, String => Unit]
  private var last = 0L
  private var waiting: Option[String] = None

  def opened(id: String): Unit =
    if listeners.isEmpty then waiting = Some(id)
    else listeners.values.toList.foreach(f => ErrorSink.catching(())(f(id)))

  def listen(f: String => Unit): Disposable = {
    last += 1
    val me = last
    listeners(me) = f
    // Never from inside `listen`, where the app is still being put together.
    if waiting.isDefined then
      later { () =>
        waiting.foreach { id =>
          waiting = None
          opened(id)
        }
      }
    () => { val _ = listeners.remove(me) }
  }

}

/** Notifications to come on a platform that keeps none itself: shown while the app runs. `after` runs something on the
  * UI thread in so many milliseconds.
  */
final private[notifications] class WhileRunning(
  now:   () => Long,
  after: (Int, () => Unit) => Unit,
  show:  Notice => Unit
) {

  private val waiting = mutable.LinkedHashMap.empty[String, (Notice, Long)]

  /** Counts the timers, so that one overtaken by a newer does nothing. */
  private var timer = 0L

  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit = {
    waiting(notice.id) = notice -> atMillis
    arm()
  }

  def cancel(id: String): Unit = { val _ = waiting.remove(id) }

  def cancelAll(): Unit = waiting.clear()

  def size: Int = waiting.size

  /** Looks at the clock at least once a minute: it may be set, and a timer stands still while the computer sleeps. */
  private def arm(): Unit = {
    timer += 1
    val mine = timer
    if waiting.nonEmpty then {
      val next = waiting.values.map(_._2).min - now()
      after(next.max(0L).min(WhileRunning.look).toInt, () => if timer == mine then due())
    }
  }

  private def due(): Unit = {
    val at = now()
    val ready = waiting.values.filter(_._2 <= at).map(_._1).toList
    ready.foreach(n => waiting.remove(n.id))
    ready.foreach(n => ErrorSink.catching(())(show(n)))
    arm()
  }

}

private object WhileRunning {

  val look: Long = 60000L

}
