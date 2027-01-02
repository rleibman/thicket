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

import thicket.testing.TestRenderer
import thicket.renderer.SwipeAction
import thicket.renderer.spi.{Mounted, Reconciler}
import scala.collection.mutable
import zio.test.*
import thicket.core.dsl.*
import thicket.signals.{Checks, ErrorSink, Owner, Signal, Var}

/** The reconciler and NavHost under the review's failure scenarios (2026-10-20: P1-4, P1-7, P1-8). Each of these
  * failed, or could not be written, before the fix.
  */
object ReconcilerFailureSpec extends ZIOSpecDefault {

  private def reported(body: => Unit): List[Throwable] = {
    val seen = mutable.ArrayBuffer.empty[Throwable]
    val previous = ErrorSink.installed
    ErrorSink.install(e => seen += e)
    try body
    finally ErrorSink.install(previous)
    seen.toList
  }

  def spec =
    suite("Reconciler failures")(
      test("duplicate keys: the first item is shown, the duplicate is reported, nothing is left behind") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq("a", "b"))
        var m: Mounted[Int] = null
        val seen = reported {
          m = Reconciler.mount(r, Column()(ForEach(items, key = (s: String) => s.take(1))(s => Label(s))))
          items.set(Seq("a1", "a2", "b"))
        }
        chk.eq(r.childrenOf(m.handle).map(r.text), Seq("a1", "b"))
        chk.yes(seen.exists(_.getMessage.contains("duplicate key a")), seen.toString)
        items.set(Nil)
        chk.eq(r.nodes.size, 1, "only the Column is left: no ghost row")
        o.dispose()
        chk.result
      },
      test("rows that leave a list go from the last to the first, as when the whole tree goes") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq(1, 2, 3, 4))
        val m = Reconciler.mount(r, Column()(ForEach(items, key = (i: Int) => i)(i => Label(i.map(_.toString)))))
        val rows = r.childrenOf(m.handle)
        items.set(Seq(3))
        chk.eq(r.destroyed.reverse, List(rows(3), rows(1), rows(0)))
        items.set(Nil)
        chk.eq(r.childrenOf(m.handle), Seq.empty)
        o.dispose()
        chk.result
      },
      test("a throw while mounting a new entry destroys nothing twice, and leaves nothing mounted untracked") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq(1, 2, 3))
        val m = Reconciler.mount(
          r,
          Column()(
            ForEach(items, key = (i: Int) => i)(i =>
              if i.now == 99 then sys.error("bad row") else Label(i.map(_.toString))
            )
          )
        )
        val thrown =
          try { items.set(Seq(3, 99, 1)); None }
          catch { case e: Throwable => Some(e) }
        chk.yes(thrown.exists(_.getMessage == "bad row"))
        m.dispose()
        val twice = r.destroyed.groupBy(identity).collect { case (h, hs) if hs.size > 1 => h }
        chk.eq(twice.toList, Nil, "every handle destroyed once")
        chk.eq(r.nodes.size, 0, "and every handle destroyed")
        o.dispose()
        chk.result
      },
      test(
        "a region directly in a region is placed after what is before it now, not what was there when it was mounted"
      ) {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val (a, c, b) = (Var(true), Var(true), Var(false))
        val m = Reconciler.mount(r, Column()(Show(a)(Label("A")), Show(c)(Show(b)(Label("B"))), Label("end")))
        def shown = r.childrenOf(m.handle).map(r.text)
        a.set(false)
        b.set(true)
        chk.eq(shown, Seq("B", "end"), "what was before it is gone")
        b.set(false)
        a.set(true)
        b.set(true)
        chk.eq(shown, Seq("A", "B", "end"), "what is before it came later")
        o.dispose()
        chk.result
      },
      test("a row that shows its content later does so in its own place, whatever happened to the rows before it") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val open = Map.from((1 to 4).map(_ -> Var(false)))
        val items = Var(Seq(1, 2, 3))
        val m = Reconciler.mount(
          r,
          Column()(Label("start"), ForEach(items, key = (i: Int) => i)(i => Show(open(i.now))(Label(i.now.toString))))
        )
        def shown = r.childrenOf(m.handle).map(r.text).mkString(" ")
        open(1).set(true)
        open(3).set(true)
        chk.eq(shown, "start 1 3")
        open(2).set(true)
        chk.eq(shown, "start 1 2 3")
        open(2).set(false)
        items.set(Seq(2, 3))
        open(2).set(true)
        chk.eq(shown, "start 2 3", "the row before it was removed")
        open(3).set(false)
        items.set(Seq(3, 2))
        open(3).set(true)
        chk.eq(shown, "start 3 2", "the rows changed places")
        items.set(Seq(3, 1, 2))
        open(1).set(false)
        open(1).set(true)
        chk.eq(shown, "start 3 1 2", "a row was added between")
        m.dispose()
        o.dispose()
        chk.eq(r.nodes.size, 0)
        chk.result
      },
      test("a row appended after one that shows nothing goes to the end") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq(1, 2, 3))
        val m =
          Reconciler.mount(
            r,
            Column()(ForEach(items, key = (i: Int) => i)(i => Show(i.map(_ != 3))(Label(i.map(_.toString)))))
          )
        items.set(Seq(1, 2, 3, 4))
        chk.eq(r.childrenOf(m.handle).map(r.text), Seq("1", "2", "4"))
        o.dispose()
        chk.result
      },
      test("a throw while appending leaves no row behind, and stops what the failed row had started") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq(1, 2, 3))
        val source = Var(0)
        var runs = 0
        val m = Reconciler.mount(
          r,
          Column()(ForEach(items, key = (i: Int) => i) { i =>
            if i.now != 99 then Label(i.map(_.toString))
            else
              Fragment(
                Label(source.map { n => runs += 1; n.toString }),
                ForEach(Var(Seq(1)), key = (n: Int) => n)(_ => sys.error("bad row"))
              )
          })
        )
        def shown = r.childrenOf(m.handle).map(r.text)
        val thrown =
          try { items.set(Seq(1, 2, 3, 4, 99)); None }
          catch { case e: Throwable => Some(e) }
        chk.yes(thrown.exists(_.getMessage == "bad row"), thrown.toString)
        items.set(Seq(1, 2, 3, 4))
        chk.eq(shown, Seq("1", "2", "3", "4"))
        val before = runs
        source.set(1)
        chk.yes(before > 0 && runs == before, s"the failed row's label still followed its signal: $before, then $runs")
        m.dispose()
        chk.eq(r.nodes.size, 0)
        o.dispose()
        chk.result
      },
      test("a row that fails half way leaves none of its widgets, in a Fragment or in a container") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val items = Var(Seq(1))
        val m = Reconciler.mount(
          r,
          Column()(
            ForEach(items, key = (i: Int) => i)(i =>
              Fragment(
                Label("before"),
                Column()(Label("in"), Show(i.map(_ > 0))(if i.now == 1 then Label("fine") else sys.error("bad row")))
              )
            )
          )
        )
        val (widgets, shown) = (r.nodes.size, r.childrenOf(m.handle))
        val thrown =
          try { items.set(Seq(1, 99)); None }
          catch { case e: Throwable => Some(e) }
        chk.yes(thrown.exists(_.getMessage == "bad row"), thrown.toString)
        chk.eq(r.childrenOf(m.handle), shown)
        chk.eq(r.nodes.size, widgets)
        m.dispose()
        o.dispose()
        chk.eq(r.nodes.size, 0)
        val twice = r.destroyed.groupBy(identity).collect { case (h, hs) if hs.size > 1 => h }
        chk.eq(twice.toList, Nil, "every handle destroyed once")
        chk.result
      },
      test("a widget whose first value fails is not left behind, nor is a list's") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        val items = Var(Seq(1))
        val bad = Var(0).map(_ => sys.error("bad value"): String)
        val m = Reconciler.mount(
          r,
          Column()(ForEach(items, key = (i: Int) => i) {
            case i if i.now == 1 => Label("fine")
            case i if i.now == 2 => Label(bad)
            case _               =>
              LazyColumn(Var(Seq(1)).map(_ => sys.error("bad value"): Seq[Int]), key = (i: Int) => i)(_ => Label(""))
          })
        )
        val widgets = r.nodes.size
        def fails(wanted: Seq[Int]) =
          try { items.set(wanted); "nothing thrown" }
          catch { case e: Throwable => e.getMessage }
        chk.eq(fails(Seq(1, 2)), "bad value")
        chk.eq(r.nodes.size, widgets, "the label")
        chk.eq(fails(Seq(1, 3)), "bad value")
        chk.eq(r.nodes.size, widgets, "the list")
        m.dispose()
        o.dispose()
        chk.eq(r.nodes.size, 0)
        chk.result
      },
      test("disposing a mounted tree twice destroys it once") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val m = Reconciler.mount(r, Column()(Label("x")))
        m.dispose()
        m.dispose()
        chk.eq(r.destroyed.size, 2)
        o.dispose()
        chk.result
      },
      test("NavHost builds each entry's screen once: content, title and actions are one Screen") {
        val chk = Checks()
        var built = 0
        val nav = Nav("home")
        val host = NavHost(nav) { route =>
          built += 1
          val field = Var("")
          Screen(title = route, actions = Seq(Action("Save")(())), content = TextField(field)(field.set))
        }
        val _ = host.pages.now
        val _ = host.title.now
        val _ = host.actions.now
        val _ = host.screen.now
        chk.eq(built, 1)
        chk.yes(host.screen.now eq host.pages.now.last.screen, "the chrome's Screen is the content's")
        nav.push("detail")
        val _ = host.title.now
        val _ = host.pages.now
        chk.eq(built, 2)
        chk.result
      },
      test("modifiers: on a LazyColumn they reach its container; through Provide, its child") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val m = Reconciler.mount(
          r,
          Column()(
            LazyColumn(Signal.const(Seq(1, 2)), key = (i: Int) => i)(i => Label(i.map(_.toString))).grow,
            Provide(Theme.active)(Label("themed")).grow
          )
        )
        val kids = r.childrenOf(m.handle)
        chk.eq(kids.map(k => r.nodes(k).props.get("grow")), Seq(Some("true"), Some("true")))
        o.dispose()
        chk.result
      },
      test("modifiers on Show, ForEach and Fragment fail where they are written, not silently") {
        val chk = Checks()
        val flag = Var(true)
        def fails(e: => Element) =
          try { val _ = e; false }
          catch { case _: IllegalArgumentException => true }
        chk.yes(fails(Show(flag)(Label("x")).padding(8)))
        chk.yes(fails(ForEach(Var(Seq(1)), key = (i: Int) => i)(_ => Label("x")).grow))
        chk.yes(fails(Fragment(Label("x")).safeArea()))
        chk.result
      },
      test("a Show, Switch, ForEach or Fragment can be a whole screen") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val on = Var(false)
        val n = Var(1)
        def shown(e: Element) = {
          val r = TestRenderer()
          val m = Reconciler.mount(r, e)
          () => r.childrenOf(m.handle).map(r.text)
        }
        val show = shown(Show(on)(Label("there")))
        val switch = shown(Switch(n)(i => Label(s"$i")))
        val each = shown(ForEach(n.map(1 to _), key = (i: Int) => i)(i => Label(i.map(_.toString))))
        val themed = shown(Provide(Theme.active)(Fragment(Label("a"), Label("b"))))
        chk.eq(show(), Nil)
        on.set(true)
        n.set(2)
        chk.eq(show(), Seq("there"))
        chk.eq(switch(), Seq("2"))
        chk.eq(each(), Seq("1", "2"))
        chk.eq(themed(), Seq("a", "b"))
        o.dispose()
        chk.result
      },
      test("and a row of a list, also one with swipe actions") {
        val chk = Checks()
        val items = Var(Seq(1, 2))
        val screen = thicket.testing.TestScreen(
          LazyColumn(
            items,
            key = (i: Int) => i,
            swipe = (i: Int) => Seq(SwipeAction("Drop")(items.update(_.filter(_ != i))))
          )(i => Provide(Theme.active)(Switch(i)(v => Label(s"row $v"))))
        )
        chk.eq(screen.texts, Seq("row 1", "row 2"))
        screen.chooseFromMenu("row 1", "Drop")
        chk.eq(screen.texts, Seq("row 2"))
        screen.close()
        chk.result
      }
    ) @@ TestAspect.sequential

}
