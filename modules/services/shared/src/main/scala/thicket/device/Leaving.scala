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

package thicket.device

import scala.collection.mutable
import thicket.signals.Disposable

/** Time to finish something the user should not lose - a save, an upload - when they leave the app in the middle of it.
  *
  * {{{
  * val hold = work.begin("save")(() => upload.cancel())
  * upload.start(onDone = () => hold.dispose())   // on the UI thread
  * }}}
  *
  * A phone stops an app soon after it leaves the screen. Between `begin` and `dispose` it is left running, for a while:
  * about 30 seconds on iOS, about a minute on Android. Nobody promises a length, so keep the work short and able to
  * start again. A desktop does not stop apps, so there it never runs out; it does not keep the app from being quit.
  *
  * Begin before the work, while the app is on screen. All of it from the UI thread.
  */
trait BackgroundWork {

  /** Asks for the time. `name` is for the platform's own logs.
    *
    * @param onExpired
    *   the time is up, or there was none to give: stop, and leave things so that the work can be done again. Called at
    *   most once, on the UI thread, never before `begin` returns, and not after the result is disposed.
    * @return
    *   dispose it when the work is done, whether it went well or not
    */
  def begin(name: String)(onExpired: () => Unit): Disposable

}

object BackgroundWork {

  /** For a platform that does not stop an app nobody is looking at: GTK, and tests. */
  val unlimited: BackgroundWork =
    new BackgroundWork {
      def begin(name: String)(onExpired: () => Unit): Disposable = () => ()
    }

}

/** One request to the platform for however many pieces of work are under way: `start` with the first, `stop` after the
  * last. `start` answers whether the platform gave any time; `later` runs something on the UI thread in its next turn.
  */
final private[thicket] class WorkHolds(
  start: String => Boolean,
  stop:  () => Unit,
  later: (() => Unit) => Unit
) extends BackgroundWork {

  private val holds = mutable.LinkedHashMap.empty[Long, () => Unit]
  private var last = 0L

  /** Counts the requests, so that a refusal heard late does not end work that a newer one was given time for. */
  private var requests = 0L

  def size: Int = holds.size

  def begin(name: String)(onExpired: () => Unit): Disposable = {
    // Before anything is kept: a `start` that throws leaves nothing behind.
    if holds.isEmpty then {
      requests += 1
      val mine = requests
      if !start(name) then later(() => if requests == mine then expire())
    }
    last += 1
    val id = last
    holds(id) = onExpired
    () => if holds.remove(id).isDefined && holds.isEmpty then stop()
  }

  /** The platform took the time back: it is not told to stop. Every piece of work hears, even if one throws. */
  def expire(): Unit = {
    val all = holds.values.toList
    holds.clear()
    all.foreach(f =>
      try f()
      catch { case e: Exception => thicket.signals.ErrorSink.report(e) }
    )
  }

}

/** Keeping the screen's content out of the app switcher, for an app that shows something private.
  *
  *   - **iOS** covers the app's windows whenever it is not the one in use, which includes a system alert over it.
  *   - **Android 13 and later** shows a blank card in the switcher, once the user has gone elsewhere: opened straight
  *     from the app, the switcher shows the live window, and Android has no setting for that.
  *   - **Before Android 13** the only way also refuses the user's own screenshots, and casting.
  *   - **macOS and GTK** have none, and say so in [[availability]].
  *
  * It is not a lock: whoever opens the app sees everything.
  */
trait ScreenPrivacy {

  def availability: Availability

  /** From the UI thread. Off until asked for; holds for every window of the app until changed. */
  def hideInSwitcher(hide: Boolean): Unit

}

object ScreenPrivacy {

  /** Where there is no way to hide it, for `reason`. */
  def unavailable(reason: String): ScreenPrivacy =
    new ScreenPrivacy {

      def availability: Availability = Availability.Unavailable(reason)

      def hideInSwitcher(hide: Boolean): Unit = ()

    }

}
