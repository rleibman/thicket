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

import zio.test.*

/** The single-threaded contract (A-06). JVM and Native only; JS has no threads.
  *
  * `ThreadGuard.install` is process-global, so these must not overlap with anything else touching the graph — hence
  * `sequential`, and the reset after each test.
  */
object ThreadGuardSpec extends ZIOSpecDefault {

  def spec =
    suite("ThreadGuard")(
      test("writing from another thread is rejected") {
        val chk = Checks()
        ThreadGuard.install(ThreadGuard.owningThread)
        try {
          val a = Var(0)
          a.set(1)
          chk.eq(a.now, 1)

          @volatile var caught: Option[Throwable] = None
          val t = new Thread(() => caught = scala.util.Try(a.set(2)).failed.toOption)
          t.start()
          t.join()

          caught match {
            case Some(e: IllegalStateException) =>
              chk.yes(e.getMessage.contains("single-threaded"), e.getMessage)
            case other =>
              chk.yes(false, s"expected IllegalStateException, got $other")
          }
          chk.eq(a.now, 1, "the rejected write must not have taken effect")
        } finally ThreadGuard.install(ThreadGuard.off)
        chk.result
      },
      test("the owner is the thread that made the guard, even if another one touches the graph first") {
        val chk = Checks()
        ThreadGuard.install(ThreadGuard.owningThread)
        try {
          val a = Var(0)
          @volatile var caught: Option[Throwable] = None
          val t = new Thread(() => caught = scala.util.Try(a.set(1)).failed.toOption)
          t.start()
          t.join()

          chk.yes(caught.exists(_.isInstanceOf[IllegalStateException]), s"the other thread's first write: $caught")
          chk.eq(scala.util.Try(a.set(2)).isSuccess, true, "the owner's own write")
          chk.eq(a.now, 2)
        } finally ThreadGuard.install(ThreadGuard.off)
        chk.result
      },
      test("whatever else changes the graph is rejected too, and changes nothing") {
        val chk = Checks()
        ThreadGuard.install(ThreadGuard.owningThread)
        try {
          val o = Owner()
          val a = Var(1)
          val c = Signal.computed(a() + 1)(using o)
          def elsewhere(body: => Any): Boolean = {
            @volatile var rejected = false
            val t = new Thread(() =>
              rejected = scala.util.Try(body).failed.toOption.exists(_.isInstanceOf[IllegalStateException])
            )
            t.start()
            t.join()
            rejected
          }
          chk.yes(elsewhere(Signal.batch(())), "batch")
          chk.yes(elsewhere(c.now), "a computed's now")
          chk.yes(elsewhere(Signal.effect(())(using o)), "effect")
          chk.yes(elsewhere(Signal.computed(1)(using o)), "computed")
          chk.yes(elsewhere(Signal.untracked(())), "untracked")
          chk.yes(elsewhere(o.dispose()), "dispose")
          chk.no(elsewhere(a.now), "a Var's now is free")
          chk.no(o.disposed)
          chk.eq(o.childCount, 1)
          chk.eq(c.now, 2)
          o.dispose()
        } finally ThreadGuard.install(ThreadGuard.off)
        chk.result
      },
      test("ThreadGuard.off allows cross-thread writes") {
        val chk = Checks()
        ThreadGuard.install(ThreadGuard.off)
        val a = Var(0)
        val t = new Thread(() => a.set(42))
        t.start()
        t.join()
        chk.eq(a.now, 42)
        chk.result
      }
    ) @@ TestAspect.sequential

}
