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

import thicket.renderer.SwipeAction
import thicket.testing.TestRenderer
import thicket.renderer.spi.{Reconciler, RowSection, RowSections}
import zio.test.*
import thicket.signals.Checks

import thicket.core.dsl.*
import thicket.signals.{Owner, Var}

/** `LazyColumn` against a recycling container.
  *
  * The claims worth pinning are the ones that distinguish it from `ForEach`: only visible rows exist, scrolling
  * re-binds rather than rebuilds, and the fallback on a renderer without a virtualising container is still correct.
  */

object VirtualSpec extends ZIOSpecDefault {

  final case class Item(
    id:    Int,
    title: String
  )

  private def items(n: Int): Seq[Item] = (1 to n).map(i => Item(i, s"Item $i"))

  private def mountList(
    r:    TestRenderer,
    data: Var[Seq[Item]]
  )(using Owner
  ) =

    Reconciler.mount(
      r,
      LazyColumn(data, key = (i: Item) => i.id)(item => Label(item.map(_.title)))
    )

  def spec =
    suite("Virtual")(
      test("only the visible rows are materialised") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 5
        val data = Var(items(10000))

        val _ = mountList(r, data)
        r.scrollTo(0)

        chk.eq(r.visibleRows.length, 5, "5 rows on screen, not 10 000")
        chk.eq(r.visibleRows.map(r.text), Seq("Item 1", "Item 2", "Item 3", "Item 4", "Item 5"))
        // One widget per row, plus the container.
        chk.yes(r.createCount <= 6, s"materialised ${r.createCount} widgets for a 10 000-row list")
        o.dispose()
        chk.result
      },
      test("sections: headings follow the data, and rows keep their numbers") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        val data = Var(Seq(Item(1, "loose"), Item(2, "a1"), Item(3, "a2"), Item(4, "b1")))
        val mounted = Reconciler.mount(
          r,
          LazyColumn(
            data,
            _.id,
            section = i => if i.title.startsWith("a") then "A" else if i.title.startsWith("b") then "B" else ""
          )(item => Label(item.map(_.title)))
        )
        r.scrollTo(0)
        chk.eq(r.rowHeadings, Seq("A" -> 1, "B" -> 3), "a blank section has no heading")
        chk.eq(r.visibleRows.map(r.text), Seq("loose", "a1", "a2", "b1"))
        data.set(data.now.filterNot(_.id == 3))
        chk.eq(r.rowHeadings, Seq("A" -> 1, "B" -> 2), "after a row goes")
        mounted.dispose()
        chk.eq(r.rowHeadings, Nil, "none once the list is gone")
        o.dispose()
        chk.result
      },
      test("sections: on a renderer that mounts every row, headings are labels among them") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val data = Var(Seq(Item(1, "a"), Item(2, "b"), Item(3, "a")))
        val mounted = Reconciler.mount(
          r,
          LazyColumn(data, _.id, section = _.title.toUpperCase)(item => Label(item.map(i => s"${i.id}${i.title}")))
        )
        def shown = r.nodes(mounted.handles.head).children.toSeq.map(r.text)
        chk.eq(shown, Seq("A", "1a", "B", "2b", "A", "3a"), "a repeated heading is drawn twice")
        val headed = r.nodes(mounted.handles.head).children.toSeq.filter(r.nodes(_).props.contains("heading"))
        chk.eq(headed.map(r.text), Seq("A", "B", "A"), "and is one to a screen reader")
        val built = r.createCount
        data.set(Seq(Item(1, "a"), Item(3, "a"), Item(2, "b")))
        chk.eq(shown, Seq("A", "1a", "3a", "B", "2b"))
        chk.eq(r.createCount, built, "moved, not rebuilt")
        o.dispose()
        chk.result
      },
      test("RowSections: places in a flat list") {
        val s = RowSections.of(Seq("", "x", "x", "", "y"))
        assertTrue(
          s.placeCount == 7,
          (0 until 7).map(s.at) == Seq(Right(0), Left("x"), Right(1), Right(2), Right(3), Left("y"), Right(4)),
          s.sectionOf(3).contains(RowSection("", 3)),
          !RowSections.of(Seq("", "")).nonEmpty,
          RowSections.of(Seq("", "")).sections.isEmpty,
          RowSections.of(Nil).placeCount == 0
        )
      },
      test("scrolling recycles rows instead of building new ones") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 5
        val data = Var(items(1000))

        val _ = mountList(r, data)
        r.scrollTo(0)
        val createdAfterFirstScreen = r.createCount

        r.scrollTo(5)
        chk.eq(r.visibleRows.map(r.text), Seq("Item 6", "Item 7", "Item 8", "Item 9", "Item 10"))
        chk.eq(
          r.createCount,
          createdAfterFirstScreen,
          "a scroll must re-bind recycled rows, not create widgets"
        )

        r.scrollTo(500)
        chk.eq(r.visibleRows.map(r.text).head, "Item 501")
        chk.eq(r.createCount, createdAfterFirstScreen, "still no new widgets")
        o.dispose()
        chk.result
      },
      test("a row's actions are its item's, also after the row is recycled") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 5
        var deleted = Seq.empty[Int]
        val data = Var((0 until 100).toList)
        val mounted = Reconciler.mount(
          r,
          LazyColumn(data, identity, swipe = n => Seq(SwipeAction("Delete")(deleted :+= n)))(n =>
            Label(n.map(_.toString))
          )
        )
        r.scrollTo(0)
        val before = r.rowActions(1).head
        r.scrollTo(50)
        // The same title on another item: the menu is not rebuilt, and must still mean the item shown.
        r.nodes(r.visibleRows.head).menu.head.onSelect()
        chk.eq(deleted, Seq(50))
        data.set(data.now.drop(1))
        r.rowActions(1).head.onSelect()
        before.onSelect()
        chk.eq(deleted, Seq(50, 2, 1), "an action uncovered before the change keeps its item")
        chk.eq(r.rowActions(1000).size, 0)
        mounted.dispose()
        chk.eq(r.rowActions(0).size, 0)
        o.dispose()
        chk.result
      },
      test("a live row follows its item's data") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 3
        val data = Var(items(100))

        val _ = mountList(r, data)
        r.scrollTo(0)
        chk.eq(r.visibleRows.map(r.text), Seq("Item 1", "Item 2", "Item 3"))

        data.update(xs => xs.updated(1, xs(1).copy(title = "edited")))
        chk.eq(r.visibleRows.map(r.text), Seq("Item 1", "edited", "Item 3"))
        o.dispose()
        chk.result
      },
      test("the row count follows the data") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 10
        val data = Var(items(3))

        val _ = mountList(r, data)
        r.scrollTo(0)
        chk.eq(r.visibleRows.length, 3)

        data.set(items(7))
        chk.eq(r.visibleRows.length, 7)

        data.set(items(2))
        chk.eq(r.visibleRows.length, 2)
        o.dispose()
        chk.result
      },
      test("disposing the list disposes every row it is holding") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = true
        r.windowSize = 4
        val data = Var(items(50))

        val m = mountList(r, data)
        r.scrollTo(0)
        val before = r.destroyed.length

        m.dispose()
        chk.yes(r.destroyed.length > before, "rows and the container were destroyed")

        // Disposing the widgets and disposing the effects are separate acts: the list's effect
        // belongs to the owner and may outlive the slot. What must hold in between is that a
        // late data change cannot resurrect rows into a container that no longer exists.
        val createdBefore = r.createCount
        val boundBefore = r.bindCount
        data.update(xs => xs.updated(0, xs.head.copy(title = "after dispose")))
        chk.eq(r.createCount, createdBefore, "no widgets built for a disposed list")
        chk.eq(r.bindCount, boundBefore, "the framework was not asked to bind a row")

        // Disposing the owner is what stops the effect itself.
        o.dispose()
        val after = r.opCount
        data.update(xs => xs.updated(0, xs.head.copy(title = "later still")))
        chk.eq(r.opCount, after, "a disposed owner's effects must not fire")
        chk.result
      },
      test("falls back to mounting every row when the renderer cannot virtualise") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        r.virtualising = false // the default, and what GTK does today
        val data = Var(items(20))

        val m = mountList(r, data)
        chk.eq(r.childrenOf(m.handle).length, 20, "correct, just heavier")
        chk.eq(r.childrenOf(m.handle).map(r.text).head, "Item 1")

        data.update(xs => xs.updated(0, xs.head.copy(title = "edited")))
        chk.eq(r.childrenOf(m.handle).map(r.text).head, "edited")
        o.dispose()
        chk.result
      }
    ) @@ TestAspect.sequential

}
