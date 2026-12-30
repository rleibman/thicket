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
import scala.concurrent.duration.*
import thicket.device.testing.{FakeLifecycle, FakeOwnerCheck}
import zio.test.*

object AppLockSpec extends ZIOSpecDefault {

  final private class Phone(
    on:    Boolean = true,
    after: FiniteDuration = 5.minutes
  ) {

    val check: FakeOwnerCheck = FakeOwnerCheck()
    val life:  FakeLifecycle = FakeLifecycle()
    val lock:  AppLock = AppLock(check, life, on, after)
    val heard: mutable.ArrayBuffer[Boolean] = mutable.ArrayBuffer.empty

    def open(): Unit = {
      lock.unlock("open")(heard += _)
      check.answer(true)
    }

    def leave(): Unit = life.set(AppState.Background)

    def back(later: FiniteDuration): Unit = {
      check.time += later
      life.set(AppState.Foreground)
    }

    def locked: Boolean = lock.locked.now

  }

  def spec: Spec[Any, Nothing] =
    suite("AppLock")(
      test("it starts locked, and opens for whoever passes") {
        val p = Phone()
        val before = p.locked
        p.lock.unlock("open")(p.heard += _)
        p.check.answer(false)
        val refused = p.locked
        p.open()
        assertTrue(before, refused, !p.locked, p.heard.toList == List(false, true))
      },
      test("off, it is never locked and asks nothing") {
        val p = Phone(on = false)
        p.lock.askByItself("open")
        p.lock.unlock("open")(p.heard += _)
        p.leave()
        p.back(1.hour)
        assertTrue(!p.locked, p.heard.toList == List(true), p.check.asked.isEmpty)
      },
      test("a short time away leaves it open, a long one locks it, and short ones do not add up") {
        val p = Phone()
        p.open()
        p.leave()
        p.back(4.minutes)
        p.leave()
        p.back(4.minutes)
        val short = p.locked
        p.leave()
        p.back(5.minutes)
        assertTrue(!short, p.locked)
      },
      test("after = zero locks it every time") {
        val p = Phone(after = Duration.Zero)
        p.open()
        p.leave()
        p.back(Duration.Zero)
        assertTrue(p.locked)
      },
      test("a clock that went back locks it") {
        val p = Phone()
        p.check.time = 1.hour
        p.open()
        p.leave()
        p.check.time = Duration.Zero
        p.back(1.second)
        assertTrue(p.locked)
      },
      test("asking by itself: at the start and on each return locked, one prompt at a time") {
        val p = Phone()
        p.lock.askByItself("own")
        p.lock.unlock("button")(p.heard += _)
        p.check.answer(true)
        p.leave()
        p.back(1.minute)
        val open = p.check.asked.toList
        p.leave()
        p.back(1.hour)
        assertTrue(open == List("own"), p.check.asked.toList == List("own", "own"), p.heard.toList == List(false))
      },
      test("made before the app is in sight, it asks once it is") {
        val check = FakeOwnerCheck()
        val life = FakeLifecycle(AppState.Background)
        val lock = AppLock(check, life, on = true)
        lock.askByItself("own")
        val before = check.asked.size
        life.set(AppState.Foreground)
        assertTrue(before == 0, check.asked.size == 1)
      },
      test("a prompt cancelled does not come back by itself, until the user has been elsewhere") {
        val p = Phone()
        p.lock.askByItself("own")
        // The PIN's screen on Android: the app goes out of sight under it, and is back right after the answer.
        p.leave()
        p.check.time += 10.seconds
        p.check.answer(false)
        p.back(100.millis)
        val afterCancel = p.check.asked.size
        p.leave()
        p.back(10.seconds)
        assertTrue(afterCancel == 1, p.check.asked.size == 2, p.locked)
      },
      test("a prompt that covers the app opens it, with after = zero too") {
        val p = Phone(after = Duration.Zero)
        p.lock.unlock("open")(p.heard += _)
        p.leave()
        p.check.time += 20.seconds
        p.check.answer(true)
        p.back(100.millis)
        val opened = !p.locked
        p.leave()
        p.back(100.millis)
        assertTrue(opened, p.heard.toList == List(true), p.locked)
      },
      test("passed under the prompt but back much later: locked") {
        val p = Phone(after = Duration.Zero)
        p.lock.unlock("open")(p.heard += _)
        p.leave()
        p.check.answer(true)
        p.back(1.minute)
        assertTrue(p.locked)
      },
      test("an answer heard hours after the app was left opens nothing") {
        val p = Phone()
        p.lock.unlock("open")(p.heard += _)
        p.leave()
        p.back(3.hours)
        p.check.answer(true)
        assertTrue(p.locked, p.heard.toList == List(false))
      },
      test("turning it on or off asks first, and only a pass changes it") {
        val p = Phone(on = false)
        p.lock.turn(true, "on")(p.heard += _)
        p.check.answer(false)
        val refused = p.lock.enabled.now
        p.lock.turn(true, "on")(p.heard += _)
        p.check.answer(true)
        val on = p.lock.enabled.now
        val open = !p.locked
        p.lock.turn(false, "off")(p.heard += _)
        p.check.answer(false)
        val still = p.lock.enabled.now
        p.lock.turn(false, "off")(p.heard += _)
        p.check.answer(true)
        assertTrue(!refused, on, open, still, !p.lock.enabled.now, p.heard.toList == List(false, true, false, true))
      },
      test("a phone that lost its screen lock stays locked and asks nothing, until the app forgets everything") {
        val p = Phone()
        p.check.allowed = Availability.Unavailable("no screen lock")
        p.lock.askByItself("own")
        p.lock.unlock("open")(p.heard += _)
        val stuck = p.locked
        p.lock.forget()
        assertTrue(stuck, p.check.asked.isEmpty, p.heard.toList == List(false), !p.locked)
      },
      test("a platform that throws leaves no prompt behind") {
        val real = FakeOwnerCheck()
        var broken = true
        val check = new OwnerCheck {
          def availability:                                   Availability = Availability.Available
          def clock:                                          FiniteDuration = real.clock
          def ask(reason: String)(onResult: Boolean => Unit): Unit =
            if broken then throw IllegalStateException("not declared") else real.ask(reason)(onResult)
        }
        val lock = AppLock(check, FakeLifecycle(), on = true)
        val thrown = scala.util.Try(lock.unlock("open")(_ => ()))
        broken = false
        lock.unlock("open")(_ => ())
        real.answer(true)
        assertTrue(thrown.isFailure, !lock.locked.now)
      },
      test("disposed, it no longer follows the app") {
        val p = Phone()
        p.open()
        p.lock.dispose()
        p.leave()
        p.back(1.hour)
        assertTrue(!p.locked, p.check.asked.toList == List("open"))
      }
    ) @@ TestAspect.sequential

}
