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

package thicket.core

import thicket.core.dsl.*
import thicket.renderer.spi.{WidgetKind, WrapLines}
import thicket.signals.{Checks, Owner}
import thicket.testing.TestRenderer
import thicket.renderer.spi.Reconciler
import zio.test.*

object WrapRowSpec extends ZIOSpecDefault {

  def spec =
    suite("A Row that wraps")(
      test("is a kind of its own, and a plain Row is as it was") {
        val o = Owner(); given Owner = o
        val chk = Checks()
        val r = TestRenderer()
        val wraps = Reconciler.mount(r, Row(spacing = 8, wrap = true)(Label("a"), Label("b"))).handle
        chk.eq(r.kind(wraps), WidgetKind.WrapRow)
        chk.eq(r.nodes(wraps).props("spacing"), "8")
        chk.eq(r.childrenOf(wraps).map(r.text), Seq("a", "b"))
        chk.eq(r.kind(Reconciler.mount(r, Row()(Label("a"))).handle), WidgetKind.Row)
        o.dispose()
        chk.result
      },
      test("a child starts a line only when it does not fit, the spacing before it counted") {
        val chk = Checks()
        chk.eq(WrapLines.of(Vector(40, 40), 20, 100), Vector(0 until 2))
        chk.eq(WrapLines.of(Vector(40, 41), 20, 100), Vector(0 until 1, 1 until 2))
        chk.eq(WrapLines.of(Vector(30, 30, 30, 30, 30), 5, 100), Vector(0 until 3, 3 until 5))
        chk.eq(WrapLines.of(Vector(0, 0, 0), 5, 10), Vector(0 until 3))
        chk.result
      },
      test("one too wide for any line has a line to itself, and there is never an empty line") {
        val chk = Checks()
        chk.eq(WrapLines.of(Vector(10, 500, 10), 5, 100), Vector(0 until 1, 1 until 2, 2 until 3))
        chk.eq(WrapLines.of(Vector(500), 5, 100), Vector(0 until 1))
        chk.eq(WrapLines.of(Vector.empty, 5, 100), Vector.empty)
        chk.eq(WrapLines.of(Vector(10, 10), 0, 0), Vector(0 until 2))
        chk.eq(WrapLines.of(Vector(50000, 50000), 8, Int.MaxValue), Vector(0 until 2))
        chk.result
      }
    )

}
