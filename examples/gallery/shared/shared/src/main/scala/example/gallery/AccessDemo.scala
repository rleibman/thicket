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

import scala.concurrent.duration.Duration
import thicket.device.*
import thicket.signals.{Owner, Signal, Var}

/** The App lock and connection section's state. The lock starts off, and once on locks every time the app is left. */
final class AccessDemo(
  check:     OwnerCheck,
  network:   Network,
  lifecycle: AppLifecycle
)(using Owner
) {

  private val answer: Var[String] = Var(AccessDemo.notAsked)
  private val lock:   AppLock = AccessDemo.lock(check, lifecycle)

  val connection: Signal[String] = network.state.map(AccessDemo.connectionLabel)

  /** Asked when the screen is made: false on a phone with no screen lock, until the app is started again. */
  val canAsk: Boolean = check.availability != Availability.Unavailable(AccessDemo.noOwner)

  val ownerLabel: String =
    check.availability match {
      case Availability.Unavailable(why) => s"Owner: $why"
      case _                             => "Owner: can be asked for"
    }

  val open: Signal[Boolean] = lock.locked.map(!_)

  /** What came of the last button pressed. */
  val answered: Signal[String] = answer

  val status: Signal[String] =
    Signal.computed(AccessDemo.lockLabel(lock.enabled(), lock.locked()))

  def turn(on: Boolean): Unit = asking(lock.turn(on, AccessDemo.reason))

  def unlock(): Unit = asking(lock.unlock(AccessDemo.reason))

  private def asking(ask: (Boolean => Unit) => Unit): Unit = {
    answer.set(AccessDemo.asking)
    ask(ok => answer.set(if ok then AccessDemo.yes else AccessDemo.no))
  }

}

object AccessDemo {

  /** One for the process: Android makes a new screen at every rotation. */
  private var made: Option[AppLock] = None

  private def lock(
    check:     OwnerCheck,
    lifecycle: AppLifecycle
  ): AppLock =
    made.getOrElse {
      val l = AppLock(check, lifecycle, on = false, after = Duration.Zero)
      l.askByItself(reason)
      made = Some(l)
      l
    }

  val reason:  String = "Open the gallery"
  val secret:  String = "Seen only while the lock is off or open"
  val noOwner: String = "nobody to ask for on this desktop"

  val notAsked: String = "Answer: not asked"
  val asking:   String = "Answer: asking"
  val yes:      String = "Answer: it was the owner"
  val no:       String = "Answer: no"

  def lockLabel(
    on:     Boolean,
    locked: Boolean
  ): String = if !on then "Lock: off" else if locked then "Lock: on, locked" else "Lock: on, open"

  def connectionLabel(c: Connection): String =
    c match {
      case Connection.Offline       => "Connection: none"
      case Connection.Online(false) => "Connection: online"
      case Connection.Online(true)  => "Connection: online, metered"
    }

}
