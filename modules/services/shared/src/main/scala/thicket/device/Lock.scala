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

import scala.concurrent.duration.*
import thicket.signals.{Disposable, Owner, Signal, Var}

/** Asking whoever holds the device to show that it is theirs: a fingerprint, a face, or the device's own PIN, pattern
  * or password. The platform's screen, and the platform's answer; the app never sees what was typed.
  *
  * It says who is there and protects nothing by itself: what the app stored is as readable as before. [[AppLock]] is
  * the lock made from it.
  */
trait OwnerCheck {

  /** `Unavailable` where there is nothing to ask for: no screen lock set on this phone, or a desktop without one. The
    * user can change that at any time, so ask each time. Never `NeedsPermission`.
    */
  def availability: Availability

  /** Shows the platform's prompt. From the UI thread, with the app on screen; one at a time.
    *
    * @param reason
    *   what it is for, in the user's language, as the prompt shows it: "Open your records"
    * @param onResult
    *   called once, later, on the UI thread: true only if the platform says they passed. Cancelled, failed too often,
    *   taken away by the system or not available are all false
    */
  def ask(reason: String)(onResult: Boolean => Unit): Unit

  /** Time since some fixed moment, on a clock that runs while the device sleeps and that changing the date does not
    * move.
    */
  def clock: FiniteDuration

}

object OwnerCheck {

  /** Where nobody can be asked, for `reason`: GTK. */
  def unavailable(reason: String): OwnerCheck =
    new OwnerCheck {

      def availability: Availability = Availability.Unavailable(reason)

      def ask(reason: String)(onResult: Boolean => Unit): Unit = thicket.core.UiThread.run(() => onResult(false))

      def clock: FiniteDuration = System.nanoTime().nanos

    }

}

/** The app's own lock: it opens locked, locks again when the user has been away for a while, and opens for whoever
  * passes the device's own check.
  *
  * {{{
  * object Lock { lazy val app = AppLock(ownerCheck, lifecycle, on = preferences.getBoolean("lock").getOrElse(false)) }
  * Lock.app.askByItself("Open your records")
  * Show(Lock.app.locked)(Button("Unlock")(Lock.app.unlock("Open your records")(_ => ())))
  * Show(Lock.app.locked.map(!_))(records)
  * }}}
  *
  * '''Make one for the process''', not one for each screen or Android Activity: a new one is locked, so a lock made in
  * `createApp` would ask again at every rotation. The app keeps the user's choice; this only starts from it.
  *
  * It covers the screen, not the data. Use it with [[ScreenPrivacy]], or the app switcher shows what it hides.
  *
  * @param on
  *   whether the user wants the lock
  * @param after
  *   how long the app may be out of sight without locking. Zero locks it every time
  */
final class AppLock(
  check:     OwnerCheck,
  lifecycle: AppLifecycle,
  on:        Boolean,
  after:     FiniteDuration = 5.minutes
) extends Disposable {

  import AppLock.*

  private val owner = Owner()
  private val chosen = Var(on)
  private var passed = false

  // Written by `settle`, not computed: a computed signal would forget its value when the lock is disposed.
  private val closed = Var(on)

  /** When the app went out of sight, if it is and was open. */
  private var leftAt: Option[FiniteDuration] = None
  private var away = false

  /** A prompt is up; and when the app first went out of sight since. */
  private var asking = false
  private var leftWhileAsking: Option[FiniteDuration] = None

  /** The prompt was passed while the app was out of sight, because the prompt was what covered it. */
  private var passedAway = false

  /** When a prompt was last cancelled or failed: the next one waits for the user, or cancelling would bring it back. */
  private var refusedAt: Option[FiniteDuration] = None

  private var ownReason: Option[() => String] = None

  /** Whether the user wants the lock. */
  val enabled: Signal[Boolean] = chosen

  /** Whether the app must not show what it keeps. False whenever the lock is off. */
  val locked: Signal[Boolean] = closed

  locally {
    val _ = Signal.effect {
      lifecycle.state() match {
        case AppState.Foreground => Signal.untracked(returned())
        case AppState.Background => Signal.untracked(left())
      }
    }(using owner)
  }

  /** Asks the owner to open the app; `onResult` hears whether it is open now. Open already, nothing is asked. False at
    * once if a prompt is up. If the phone has lost its screen lock nothing can open the app: look at the check's
    * `availability`, and offer what the app can do then.
    */
  def unlock(reason: String)(onResult: Boolean => Unit): Unit =
    if !locked.now then onResult(true) else prompt(reason)(onResult)

  /** From now on asks without being asked to, whenever the app comes into sight locked. A prompt the user cancelled
    * does not come back until they have been elsewhere, so keep a button that calls [[unlock]].
    */
  def askByItself(reason: => String): Unit = {
    ownReason = Some(() => reason)
    askIfDue()
  }

  /** Turns the lock on or off, asking first either way, so that nobody else holding the phone turns it off, and nobody
    * turns it on who then can't pass. `onResult` hears whether it is now as wanted: keep the choice then.
    */
  def turn(
    on:     Boolean,
    reason: String
  )(
    onResult: Boolean => Unit
  ): Unit =
    prompt(reason) { ok =>
      if ok then choose(on)
      onResult(ok)
    }

  /** Turns the lock off without asking. Only for an app that has just erased everything the lock was hiding. */
  def forget(): Unit = choose(false)

  /** Stops following the app. `locked` stays as it is. */
  def dispose(): Unit = {
    ownReason = None
    owner.dispose()
  }

  private def prompt(reason: String)(onResult: Boolean => Unit): Unit =
    if asking || check.availability != Availability.Available then onResult(false)
    else {
      asking = true
      leftWhileAsking = None
      try check.ask(reason)(ok => onResult(answered(ok)))
      catch {
        case e: Throwable =>
          asking = false
          throw e
      }
    }

  /** Whether the answer opened the app. */
  private def answered(ok: Boolean): Boolean = {
    val now = check.clock
    asking = false
    // An app stopped in the middle of a prompt hears the answer when it runs again, which may be hours later.
    val late = leftWhileAsking.exists(longer(_, now, after.max(typing)))
    leftWhileAsking = None
    if !ok then refusedAt = Some(now)
    else if !late then {
      refusedAt = None
      leftAt = Option.when(away)(now)
      passedAway = away
      passed = true
      settle()
    }
    ok && !late
  }

  private def left(): Unit = {
    val now = check.clock
    away = true
    if passed then leftAt = leftAt.orElse(Some(now))
    if asking then leftWhileAsking = leftWhileAsking.orElse(Some(now))
  }

  private def returned(): Unit = {
    val now = check.clock
    away = false
    val allowed = if passedAway then after.max(settling) else after
    if leftAt.exists(longer(_, now, allowed)) then passed = false
    if refusedAt.exists(longer(_, now, settling)) then refusedAt = None
    leftAt = None
    passedAway = false
    settle()
    askIfDue()
  }

  private def choose(on: Boolean): Unit = {
    chosen.set(on)
    settle()
  }

  private def settle(): Unit = closed.set(chosen.now && !passed)

  private def askIfDue(): Unit =
    if !away && !asking && refusedAt.isEmpty && locked.now then ownReason.foreach(r => prompt(r())(_ => ()))

}

object AppLock {

  /** On Android the PIN's screen covers the app, so the app comes back just after the answer: that is not a return. */
  private val settling = 2.seconds

  /** The longest a prompt may take once the app is out of sight: the PIN's screen again. */
  private val typing = 2.minutes

  /** A clock that went back, as after a restart, is no reason to trust it. */
  private def longer(
    from: FiniteDuration,
    to:   FiniteDuration,
    than: FiniteDuration
  ): Boolean = to < from || to - from >= than

}
