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
import zio.test.*

object LeavingSpec extends ZIOSpecDefault {

  final private class Platform(var gives: Boolean = true) {

    val heard = mutable.ArrayBuffer.empty[String]
    val turns = mutable.ArrayBuffer.empty[() => Unit]
    val work: WorkHolds = WorkHolds(n => { heard += s"start $n"; gives }, () => heard += "stop", turns += _)

    def turn(): Unit = {
      val now = turns.toList
      turns.clear()
      now.foreach(_())
    }

  }

  def spec: Spec[Any, Nothing] =
    suite("BackgroundWork")(
      test("several pieces of work are one request, ended after the last") {
        val p = Platform()
        val a = p.work.begin("a")(() => p.heard += "a expired")
        val b = p.work.begin("b")(() => p.heard += "b expired")
        a.dispose()
        a.dispose()
        val before = p.heard.toList
        b.dispose()
        assertTrue(before == List("start a"), p.heard.toList == List("start a", "stop"))
      },
      test("when the time is up each hears once, and disposing afterwards does nothing") {
        val p = Platform()
        val a = p.work.begin("a")(() => p.heard += "a expired")
        val _ = p.work.begin("b")(() => p.heard += "b expired")
        p.work.expire()
        p.work.expire()
        a.dispose()
        assertTrue(p.heard.toList == List("start a", "a expired", "b expired"), p.work.size == 0)
      },
      test("no time to give: it says so after begin has returned, unless the work is already done") {
        val p = Platform(gives = false)
        val _ = p.work.begin("a")(() => p.heard += "a expired")
        val before = p.heard.toList
        p.turn()
        val b = p.work.begin("b")(() => p.heard += "b expired")
        b.dispose()
        p.turn()
        assertTrue(
          before == List("start a"),
          p.heard.toList == List("start a", "a expired", "start b", "stop")
        )
      },
      test("no time to give: everything begun before that is heard is told") {
        val p = Platform(gives = false)
        val _ = p.work.begin("a")(() => p.heard += "a expired")
        val _ = p.work.begin("b")(() => p.heard += "b expired")
        p.turn()
        assertTrue(p.heard.toList == List("start a", "a expired", "b expired"), p.work.size == 0)
      },
      test("a refusal heard late does not end the work a newer request was given time for") {
        val p = Platform(gives = false)
        p.work.begin("a")(() => p.heard += "a expired").dispose()
        p.gives = true
        val _ = p.work.begin("b")(() => p.heard += "b expired")
        p.turn()
        assertTrue(p.heard.toList == List("start a", "stop", "start b"), p.work.size == 1)
      },
      test("a platform that throws leaves nothing behind, and nothing is told") {
        val heard = mutable.ArrayBuffer.empty[String]
        var broken = true
        val work = WorkHolds(_ => if broken then throw IllegalStateException("no manifest") else true, () => (), _())
        val thrown = scala.util.Try(work.begin("a")(() => heard += "a expired"))
        val left = work.size
        broken = false
        val _ = work.begin("b")(() => ())
        assertTrue(thrown.isFailure, left == 0, heard.isEmpty, work.size == 1)
      },
      test("work begun after the time was up asks again") {
        val p = Platform()
        val _ = p.work.begin("a")(() => ())
        p.work.expire()
        p.work.begin("b")(() => ()).dispose()
        assertTrue(p.heard.toList == List("start a", "start b", "stop"))
      }
    )

}
