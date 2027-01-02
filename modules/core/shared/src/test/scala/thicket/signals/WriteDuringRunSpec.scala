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

package thicket.signals

import scala.collection.mutable
import zio.test.*

/** What happens when a run changes what it has read, above all the first run, when nothing is subscribed yet (review
  * 2027-01-01, package 3).
  */
object WriteDuringRunSpec extends ZIOSpecDefault {

  private def thrown(body: => Unit): Option[Throwable] =
    try { body; None }
    catch { case e: Throwable => Some(e) }

  def spec =
    suite("Writes during a run")(
      test("a change made during an effect's first run runs it again") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val loading = Var(true)
        val seen = mutable.ArrayBuffer.empty[Boolean]
        Signal.effect {
          seen += loading()
          loading.set(false)
        }
        chk.eq(seen.toList, List(true, false))
        o.dispose()
        chk.result
      },
      test("the same through a computed, and later changes still arrive") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val n = Var(1)
        val doubled = Signal.computed(n() * 2)
        val seen = mutable.ArrayBuffer.empty[Int]
        Signal.effect {
          seen += doubled()
          if n.now == 1 then n.set(2)
        }
        chk.eq(seen.toList, List(2, 4))
        n.set(3)
        chk.eq(seen.toList, List(2, 4, 6), "the computed was left out of date, and passed nothing on")
        o.dispose()
        chk.result
      },
      test("a source read for the first time in a later run is no different") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val on = Var(false)
        val n = Var(1)
        val seen = mutable.ArrayBuffer.empty[Int]
        Signal.effect {
          if on() then {
            seen += n()
            n.set(5)
          }
        }
        on.set(true)
        chk.eq(seen.toList, List(1, 5))
        o.dispose()
        chk.result
      },
      test("inside a batch it runs again when the batch ends") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val n = Var(1)
        var runs = 0
        Signal.batch {
          Signal.effect { runs += 1; val _ = n(); n.set(2) }
          chk.eq(runs, 1)
        }
        chk.eq(runs, 2)
        o.dispose()
        chk.result
      },
      test("an effect that never stops changing what it reads is stopped, and still hears the next change") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val n = Var(0)
        val endless = Var(true)
        val sum = Signal.computed(n() + 1)
        var last = 0
        val error = thrown(Signal.effect {
          last = sum()
          if endless.now then n.set(last)
        })
        chk.yes(error.exists(_.getMessage.contains("changes a signal that it reads")), error.toString)
        endless.set(false)
        n.set(-5)
        chk.eq(last, -4)
        o.dispose()
        chk.result
      },
      test("an effect disposed during its own run is not subscribed again") {
        val chk = Checks()
        val o = Owner()
        val n = Var(0)
        Signal.effect {
          val _ = n()
          o.dispose()
        }(using o)
        chk.eq(n.observers.size, 0)
        chk.result
      },
      test("a computed whose owner is gone gives the current value, read before or not") {
        val chk = Checks()
        val o = Owner()
        val n = Var(1)
        val doubled = Signal.computed(n() * 2)(using o)
        chk.eq(doubled.now, 2)
        o.dispose()
        n.set(4)
        chk.eq(doubled.now, 8)
        val later = Owner()
        var seen = 0
        Signal.effect { seen = doubled() }(using later)
        n.set(5)
        chk.eq(seen, 10, "an effect that reads it follows what it reads")
        later.dispose()
        chk.result
      },
      test("a batch that fails throws its own error, with the effects' added") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val n = Var(0)
        Signal.effect(if n() == 1 then sys.error("effect"))
        val error = thrown(Signal.batch { n.set(1); sys.error("batch") })
        chk.eq(error.map(_.getMessage), Some("batch"))
        chk.eq(error.toList.flatMap(_.getSuppressed.toList).map(_.getMessage), List("effect"))
        o.dispose()
        chk.result
      },
      test("Owner.scoped and Owner.root dispose what was made before they failed") {
        val chk = Checks()
        val o = Owner()
        var disposed = 0
        val _ = thrown { val _ = Owner.scoped { summon[Owner].own(() => disposed += 1); sys.error("x") }(using o) }
        chk.eq(o.childCount, 0)
        val _ = thrown { val _ = Owner.root { summon[Owner].own(() => disposed += 1); sys.error("x") } }
        chk.eq(disposed, 2)
        o.dispose()
        chk.result
      },
      test("dropping some of many dependencies lets go of exactly those") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val all = Var(true)
        val sources = Vector.fill(5000)(Var(1))
        var sum = 0
        Signal.effect { sum = (if all() then sources else sources.take(10)).map(_()).sum }
        chk.eq(sum, 5000)
        all.set(false)
        chk.eq(sum, 10)
        chk.eq(sources.count(_.observers.nonEmpty), 10)
        o.dispose()
        chk.eq(sources.count(_.observers.nonEmpty), 0)
        chk.result
      }
    ) @@ TestAspect.sequential

}
