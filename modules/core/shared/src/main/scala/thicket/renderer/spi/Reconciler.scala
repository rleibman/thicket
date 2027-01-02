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

package thicket.renderer.spi

import scala.collection.mutable
import thicket.core.{Attr, Element, Theme}
import thicket.renderer.{MenuItem, SwipeAction}
import thicket.signals.{Owner, Signal, Var}

/** Mounts an [[Element]] tree onto a [[Renderer]] and keeps it in step with its signals.
  *
  * The model is a tree of *slots*. A slot is one position in a parent's child list, and it contributes zero or more
  * handles to that parent. Static widgets contribute exactly one; dynamic regions ([[Element.Show]],
  * [[Element.ForEach]]) contribute a number that changes over time, which is the whole difficulty.
  *
  * Two consequences drive the design:
  *
  *   - A region must know *where* to insert, and the contract only offers "after this sibling". So a slot can be asked
  *     for its last handle, and a region finds its anchor by walking backwards over its preceding siblings until one is
  *     non-empty. Empty regions are therefore transparent, which is what lets two adjacent `Show`s work.
  *   - Re-rendering a region must not make the region's effect depend on everything its body reads. The body is mounted
  *     inside `Signal.untracked`, so only the region's own signal re-triggers it; effects created *inside* the body
  *     still track normally and are owned by a child `Owner` that is disposed when that content goes away.
  */
object Reconciler {

  /** Builds `element` into native widgets through `renderer` and keeps them in step with the signals it reads.
    *
    * Everything the tree creates — effects, child owners, the widgets' handlers — lives under `owner`. The returned
    * [[Mounted]] destroys the widgets; disposing `owner` stops the effects. A host does both when a screen goes, and
    * the root of the tree is not attached to anything: the host puts [[Mounted.handle]] where it belongs.
    */
  def mount[H](
    renderer:    Renderer { type Handle = H },
    element:     Element
  )(using owner: Owner
  ): Mounted[H] = {
    val slot = Slot.build(renderer, element, parent = None, anchor = () => None)
    Mounted(slot)
  }

}

/** A mounted tree. Dispose it to destroy the widgets; dispose the `Owner` that mounted it to stop the effects.
  * (`dispose` does both for anything the tree created itself.)
  */
final class Mounted[H] private[thicket] (private[thicket] val slot: Slot[H]) {

  /** The root handle. An element without a widget of its own, such as a `Show`, is in a `Column`. */
  def handle: H =
    slot.ownedHandles.headOption.getOrElse(throw new IllegalStateException("this tree has no root widget"))

  def handles:   Vector[H] = slot.handles
  def dispose(): Unit = slot.dispose()

}

// ---------------------------------------------------------------------------------------

sealed private[thicket] trait Slot[H] {

  /** The handles this slot contributes to its parent *for positioning*, in order.
    *
    * A presented slot contributes none: its widget was never attached, so using it as an anchor asks the toolkit to
    * position against something that is not a child. On Android `ViewGroup.indexOfChild` answers -1 and the next
    * sibling silently jumps to the front; on GTK `gtk_box_insert_child_after` emits a critical. Neither fails loudly,
    * which is exactly why this has to be empty rather than merely skipped at the call sites.
    */
  def handles: Vector[H]

  /** Every handle this slot owns, positioned or not.
    *
    * Only [[Mounted.handle]] wants this: a host mounting a single `Alert` still needs its handle back, even though that
    * handle anchors nothing.
    */
  def ownedHandles: Vector[H] = handles

  /** The last handle this slot contributes, if any — the anchor a following sibling uses. */
  def lastHandle: Option[H] = handles.lastOption

  def dispose(): Unit

}

private[thicket] object Slot {

  /** `anchor` is evaluated lazily: a region's insertion point depends on how many handles its preceding siblings are
    * contributing *right now*, which changes over time.
    */
  def build[H](
    renderer:    Renderer { type Handle = H },
    element:     Element,
    parent:      Option[H],
    anchor:      () => Option[H]
  )(using owner: Owner
  ): Slot[H] =
    (element, parent) match {
      case (w: Element.Widget, _)              => widget(renderer, w, parent, anchor)
      case (s: Element.Show, Some(p))          => region(renderer, p, anchor, ShowSource(s))
      case (f: Element.ForEach[?, ?], Some(p)) => region(renderer, p, anchor, ForEachSource(f))
      case (Element.Fragment(kids), Some(p))   => fragment(renderer, kids, p, anchor)

      // A whole screen, or a row of a list.
      case (_: Element.Show | _: Element.ForEach[?, ?] | _: Element.Fragment, None) =>
        build(renderer, held(element), parent, anchor)

      // Contributes no node: it only changes which theme is in scope while its child is
      // built, because roles resolve to colours at build time.
      case (Element.Provide(theme, child), _) =>
        Theme.withActive(theme)(build(renderer, child, parent, anchor))
      case (l: Element.LazyColumn[?, ?], _) =>
        if renderer.supportsVirtualRows then virtualList(renderer, l, parent, anchor)
        else
          // Correct, just heavier: every row is mounted. Wrapped in a container so that a
          // `LazyColumn` is one widget on every renderer — otherwise the same element would
          // produce a different tree shape depending on who is drawing it.
          build(
            renderer,
            Element.Widget(
              thicket.renderer.spi.WidgetKind.Column,
              l.attrs,
              Seq(allRows(l, renderer.rowActionsInMenu))
            ),
            parent,
            anchor
          )
    }

  /** `element` in a `Column` of its own if it has no widget, so that what comes and goes in it has somewhere to be. */
  private def held(element: Element): Element =
    element match {
      case _: Element.Show | _: Element.ForEach[?, ?] | _: Element.Fragment => thicket.core.dsl.Column()(element)
      case p: Element.Provide => p.copy(child = held(p.child))
      case _ => element
    }

  /** Every row and heading of a list, for a renderer that cannot recycle rows. */
  private def allRows[A, K](
    l:     Element.LazyColumn[A, K],
    menus: Boolean
  ): Element = {
    // A heading is keyed by its text and which time it appears: an unsorted list may repeat one.
    type Place = Either[(String, Int), A]
    val places: Signal[Seq[Place]] = l.items.map { items =>
      val sections = RowSections.of(items.map(l.section))
      val rows = items.toIndexedSeq
      val seen = mutable.Map.empty[String, Int].withDefaultValue(0)
      (0 until sections.placeCount).map { i =>
        sections.at(i) match {
          case Left(title) =>
            seen(title) += 1
            Left((title, seen(title)))
          case Right(row) => Right(rows(row))
        }
      }
    }
    Element.ForEach[Place, Any](
      places,
      _.fold(identity, a => Right(l.key(a))),
      place =>
        place.now match {
          case Left((title, _)) =>
            import thicket.core.dsl.*
            Label(title, style = thicket.renderer.TextRole.Caption).heading
          // A row's key never becomes a heading's, so this place stays a row.
          case Right(first) => row(l, place.map(_.getOrElse(first)), menus)
        }
    )
  }

  /** One row of a list, with what can be done to it in its context menu if `menus`. */
  private[spi] def row[A, K](
    l:     Element.LazyColumn[A, K],
    item:  Signal[A],
    menus: Boolean
  ): Element = {
    val body = held(l.body(item))
    l.swipe.filter(_ => menus).fold(body) { swipe =>
      val own = ownMenu(body)
      def entries(a: A) =
        swipe(a).zipWithIndex.map {
          (
            action,
            i
          ) =>
            // Looked up again when chosen: the menu is only rebuilt when a title changes, and by then the row may show
            // another item.
            MenuItem(action.title)(swipe(item.now).lift(i).filter(_.title == action.title).foreach(_.onSelect()))
        }
      thicket.core.dsl.withAttr(body)(Attr.Reactive(item, a => Prop.ContextMenu(own ++ entries(a))))
    }
  }

  /** The menu the app gave a row itself. */
  private def ownMenu(e: Element): Seq[MenuItem] =
    e match {
      case w: Element.Widget =>
        w.attrs.collect { case Attr.Static(Prop.ContextMenu(items)) => items }.lastOption.getOrElse(Nil)
      case p: Element.Provide => ownMenu(p.child)
      case _ => Nil
    }

  private def widget[H](
    renderer:    Renderer { type Handle = H },
    w:           Element.Widget,
    parent:      Option[H],
    anchor:      () => Option[H]
  )(using owner: Owner
  ): Slot[H] = {
    val statics = w.attrs.collect { case Attr.Static(p) => p }
    val handle = renderer.create(w.kind, statics)
    val children = mutable.ArrayBuffer.empty[Slot[H]]
    val tellsSelection = w.kind == WidgetKind.TabView
    orLeaveToOwner(WidgetSlot(renderer, handle, children.toVector, tellsSelection)) {
      bindReactive(renderer, handle, w.attrs)
      mountChildren(renderer, w.children, handle, children)
      // A presented kind is shown over the app rather than attached to a parent — see
      // WidgetKind.presented. Mounting is what presents it, so `Show(flag)(Alert(...))` is
      // the whole of opening and closing one.
      if w.kind.presented then renderer.present(handle)
      else parent.foreach(p => renderer.insertAfter(p, handle, anchor()))
    }
    WidgetSlot(renderer, handle, children.toVector, tellsSelection, presented = w.kind.presented)
  }

  /** One effect per reactive attribute, writing its prop to `handle` when it changes. */
  private def bindReactive[H](
    renderer:    Renderer { type Handle = H },
    handle:      H,
    attrs:       Seq[Attr]
  )(using owner: Owner
  ): Unit =
    attrs.foreach {
      case r: Attr.Reactive[?] =>
        // `Signal.map` is a stateless view and does not memoise, so a coarse source can
        // re-fire an effect whose derived value is unchanged. Deduplicating here puts the
        // cutoff exactly where it pays — at the renderer boundary — without asking app
        // code to carry an `Owner` for `Signal.computed`.
        var last: Option[thicket.renderer.spi.Prop] = None
        val _ = Signal.effect {
          val p = r.toProp(r.signal())
          if !last.contains(p) then {
            last = Some(p)
            renderer.update(handle, Seq(p))
          }
        }
      case Attr.Static(_) => ()
    }

  private def fragment[H](
    renderer: Renderer { type Handle = H },
    kids:     Seq[Element],
    parent:   H,
    anchor:   () => Option[H]
  )(using Owner
  ): Slot[H] = {
    val slots = mutable.ArrayBuffer.empty[Slot[H]]
    orLeaveToOwner(FragmentSlot(slots.toVector)) {
      kids.foreach { kid =>
        val a = precedingAnchor(slots, slots.length, anchor)
        slots += build(renderer, kid, Some(parent), a)
      }
    }
    FragmentSlot(slots.toVector)
  }

  /** Runs `body`, and if it throws leaves what was built so far, `built`, for the owner to destroy.
    *
    * Not destroyed at once: effects already write to those widgets, and only the owner stops them.
    */
  private def orLeaveToOwner[H](built: => Slot[H])(body: => Unit)(using owner: Owner): Unit =
    try body
    catch {
      case e: Throwable =>
        val left = built
        owner.own(() => left.dispose())
        throw e
    }

  /** The anchor for the child at `index`: the last handle of the nearest preceding sibling that has one, else `outer`.
    *
    * Reads the shared buffer by index rather than capturing a copy of it per child, which made mounting k children
    * O(k²) (review 2026-10-20, P2-12). The buffer only grows, so the first `index` entries are fixed.
    */
  private def precedingAnchor[H](
    slots: mutable.ArrayBuffer[Slot[H]],
    index: Int,
    outer: () => Option[H]
  ): () => Option[H] =
    () => {
      var i = index - 1
      var found: Option[H] = None
      while found.isEmpty && i >= 0 do {
        found = slots(i).lastHandle
        i -= 1
      }
      found.orElse(outer())
    }

  /** Mounts a widget's children into `slots`, giving each the anchor of its preceding siblings. */
  private def mountChildren[H](
    renderer: Renderer { type Handle = H },
    kids:     Seq[Element],
    parent:   H,
    slots:    mutable.ArrayBuffer[Slot[H]]
  )(using Owner
  ): Unit =
    kids.foreach { kid =>
      slots += build(renderer, kid, Some(parent), precedingAnchor(slots, slots.length, () => None))
    }

  /** Back a virtualising container with rows mounted on demand. */
  private def virtualList[H, A, K](
    renderer:    Renderer { type Handle = H },
    spec:        Element.LazyColumn[A, K],
    parent:      Option[H],
    anchor:      () => Option[H]
  )(using owner: Owner
  ): Slot[H] = {
    val source = new VirtualRows[H, A, K](renderer, spec, owner)
    val handle = renderer.createVirtualList(source)
    val slot = VirtualListSlot(renderer, handle, source)
    orLeaveToOwner(slot) {
      // The list's own props. `.grow` on a LazyColumn used to be dropped by the DSL, so the
      // list never grew on any renderer (review 2026-10-20, P1-4).
      val statics = spec.attrs.collect { case Attr.Static(p) => p }
      if statics.nonEmpty then renderer.update(handle, statics)
      bindReactive(renderer, handle, spec.attrs)
      parent.foreach(p => renderer.insertAfter(p, handle, anchor()))
      // One effect for the whole list: the renderer is told the data changed and re-pulls
      // whatever it is showing. Individual rows still update through their own signals.
      val _ = Signal.effect {
        source.setItems(spec.items())
        source.invalidate()
      }
    }
    slot
  }

  private def region[H](
    renderer:    Renderer { type Handle = H },
    parent:      H,
    anchor:      () => Option[H],
    source:      RegionSource
  )(using owner: Owner
  ): Slot[H] = {
    val slot = RegionSlot[H](renderer, parent, anchor, source)
    // Only `source.current()` is read tracked; the mounting inside `reconcile` is
    // untracked, so the body's own signals do not re-trigger this effect.
    orLeaveToOwner(slot) {
      val _ = Signal.effect(slot.reconcile(source.current()))
    }
    slot
  }

}

// ---------------------------------------------------------------------------------------

final private class WidgetSlot[H](
  renderer:     Renderer { type Handle = H },
  val handle:   H,
  val children: Vector[Slot[H]],
  /** Losing a child may change what it has selected, which it tells the app: a `TabView`. */
  tellsSelection: Boolean,
  presented:      Boolean = false
) extends Slot[H] {

  // Empty when presented: see Slot.handles. The widget exists and is owned, but it is not
  // in the parent's child list, so it must not act as an anchor for what follows it.
  def handles:               Vector[H] = if presented then Vector.empty else Vector(handle)
  override def ownedHandles: Vector[H] = Vector(handle)

  private var disposed = false

  /** Idempotent: a second dispose would destroy native handles that are already freed. */
  def dispose(): Unit =
    if !disposed then {
      disposed = true
      // Its tabs go one by one, and each time another is shown. That is not the user choosing, so the app's own
      // selection has to stay what it was.
      if tellsSelection then renderer.update(handle, Seq(Prop.OnSelect(_ => ())))
      // Last to first: a container that places what comes after the one removed then has nothing to place.
      children.reverseIterator.foreach(_.dispose())
      // A presented widget is dismissed before it is destroyed. `destroy` detaches, and a
      // presented widget was never attached — so without this the alert would be freed while
      // still on screen.
      if presented then renderer.dismiss(handle)
      renderer.destroy(handle)
    }

}

/** A virtualising container. Its rows are owned by the [[VirtualRows]] source, not by the slot tree, because the
  * renderer decides which of them exist.
  */
final private class VirtualListSlot[H](
  renderer:   Renderer { type Handle = H },
  val handle: H,
  source:     VirtualRows[H, ?, ?]
) extends Slot[H] {

  private var disposed = false

  def handles:   Vector[H] = Vector(handle)
  def dispose(): Unit =
    if !disposed then {
      disposed = true
      source.disposeAll()
      renderer.destroy(handle)
    }

}

/** Mounts rows on demand for a virtualising container, and re-binds recycled ones by writing the new item into the
  * row's own signal — so a scroll costs one property update per changed field rather than a rebuild.
  */
final private class VirtualRows[H, A, K](
  renderer: Renderer { type Handle = H },
  spec:     Element.LazyColumn[A, K],
  owner:    Owner
) extends RowSource[H] {

  final private class Row(
    val value:    Var[A],
    val rowOwner: Owner,
    val slot:     Slot[H]
  )

  /** The theme where the list was declared, as in [[RegionSlot]]: rows are built long after its `Provide` returned. */
  private val declaredTheme: Theme = Theme.active

  private val rows = scala.collection.mutable.Map.empty[H, Row]
  private var listeners = () => ()
  // The items as of the last change, indexed: `bind` runs once per row the toolkit shows, and
  // re-reading the signal there — then indexing a `List` — made each bind O(n) (review
  // 2026-10-20, P2-9).
  private var items:    IndexedSeq[A] = IndexedSeq.empty
  private var headings: RowSections = RowSections.flat(0)
  private var disposed = false

  // After the container is gone the source reports an empty list and stops notifying, so a
  // late data change cannot mount rows into a destroyed container. The list's *effect* is
  // owned by the enclosing `Owner`, which may outlive the slot — disposing the widgets and
  // disposing the effects are separate acts.
  def count:                                 Int = if disposed then 0 else items.length
  override def sections:                     RowSections = if disposed then RowSections.flat(0) else headings
  private[thicket] def setItems(xs: Seq[A]): Unit = {
    items = xs.toIndexedSeq
    headings = RowSections.of(items.view.map(spec.section))
  }
  def onInvalidate(callback: () => Unit): Unit = listeners = callback
  private[thicket] def invalidate():      Unit = if !disposed then listeners()

  def bind(
    index:    Int,
    recycled: Option[H]
  ): H = {
    if disposed then throw new IllegalStateException("bind on a disposed LazyColumn")
    if index < 0 || index >= items.length then throw new IndexOutOfBoundsException(s"row $index of ${items.length}")
    val item = items(index)

    recycled.flatMap(h => rows.get(h).map(h -> _)) match {
      case Some((handle, row)) =>
        row.value.set(item) // the row's own signals do the rest
        handle
      case None =>
        val rowOwner = Owner.child(using owner)
        val v = Var(item)
        val slot = Signal.untracked {
          given Owner = rowOwner
          // No parent: the container places the row itself.
          try
            Theme.withActive(declaredTheme)(
              Slot.build(renderer, Slot.row(spec, v, renderer.rowActionsInMenu), None, () => None)
            )
          catch { case e: Throwable => rowOwner.dispose(); throw e }
        }
        val handle = slot.handles.headOption.getOrElse(
          throw new IllegalArgumentException(
            "a LazyColumn row must have a single root widget that the container can place " +
              "(a Fragment has none, and a presented widget such as Alert places itself)"
          )
        )
        rows(handle) = new Row(v, rowOwner, slot)
        handle
    }
  }

  override def actions(index: Int): Seq[SwipeAction] =
    if disposed then Nil
    else items.lift(index).flatMap(item => spec.swipe.map(_(item))).getOrElse(Nil)

  def discard(handle: H): Unit =
    rows.remove(handle).foreach { row =>
      row.slot.dispose()
      row.rowOwner.dispose()
    }

  private[thicket] def disposeAll(): Unit = {
    disposed = true
    rows.values.foreach { row =>
      row.slot.dispose()
      row.rowOwner.dispose()
    }
    rows.clear()
  }

}

final private class FragmentSlot[H](val slots: Vector[Slot[H]]) extends Slot[H] {

  def handles:               Vector[H] = slots.flatMap(_.handles)
  override def ownedHandles: Vector[H] = slots.flatMap(_.ownedHandles)
  def dispose():             Unit = slots.reverseIterator.foreach(_.dispose())

}

/** What a dynamic region contributes, erased to `Any` so one `RegionSlot` serves both `Show` and `ForEach`. The two
  * sources below do the casting.
  */
private[thicket] trait RegionSource {

  /** The current keys and values. Read *tracked*: this is what re-triggers the region. */
  def current()(using thicket.signals.Tracking): Vector[(Any, Any)]

  /** Build the content for one entry, given a signal of that entry's value. */
  def build(value: Signal[Any]): Element

}

final private[thicket] class ShowSource(s: Element.Show) extends RegionSource {

  def current()(using thicket.signals.Tracking): Vector[(Any, Any)] =
    if s.when() then Vector((true, ())) else Vector.empty
  def build(value: Signal[Any]): Element = s.body()

}

final private[thicket] class ForEachSource[A, K](f: Element.ForEach[A, K]) extends RegionSource {

  def current()(using thicket.signals.Tracking): Vector[(Any, Any)] =
    f.items().iterator.map(a => (f.key(a).asInstanceOf[Any], a.asInstanceOf[Any])).toVector
  def build(value: Signal[Any]): Element = f.body(value.asInstanceOf[Signal[A]])

}

/** One entry currently mounted inside a region. `value` is a `Var` so that an item which keeps its key but changes its
  * data updates in place instead of being rebuilt.
  */
final private class RegionEntry[H](
  val key:   Any,
  val value: Var[Any],
  val owner: Owner,
  val slot:  Slot[H],
  val place: RegionPlace[H],
  var after: Option[H]
)

/** Where an entry is in its region: after `before`, or first. Content that comes and goes in an entry asks this each
  * time it is placed. The handle that was there when the entry was mounted may have been destroyed since, and a toolkit
  * given it crashes (review 2027-01-01, P0-1).
  */
final private class RegionPlace[H](var before: Option[RegionEntry[H]])

/** The mutable heart of structural reconciliation. */
final private class RegionSlot[H](
  renderer: Renderer { type Handle = H },
  parent:   H,
  anchor:   () => Option[H],
  source:   RegionSource
) extends Slot[H] {

  /** The theme in scope where this region was declared.
    *
    * Captured once, at construction, because that is the only moment a `Provide` enclosing this region is still on the
    * stack. Every later rebuild — a `Show` flipping, a row appended an hour from now — restores it, so a themed list
    * stays themed.
    */
  private val declaredTheme: Theme = Theme.active

  private var entries: Vector[RegionEntry[H]] = Vector.empty

  def handles: Vector[H] = entries.flatMap(_.slot.handles)

  /** Without building [[handles]]: a following sibling asks this on every insert. */
  override def lastHandle: Option[H] = {
    var i = entries.length - 1
    var found: Option[H] = None
    while found.isEmpty && i >= 0 do {
      found = entries(i).slot.lastHandle
      i -= 1
    }
    found
  }

  def dispose(): Unit = {
    entries.reverseIterator.foreach(disposeEntry)
    entries = Vector.empty
  }

  private def disposeEntry(e: RegionEntry[H]): Unit = {
    // `Slot.dispose` destroys depth-first, and `Renderer.destroy` detaches. Removing the
    // entry's top handles here first would free their subtrees on toolkits where a
    // container owns its children, and the depth-first destroy would then touch freed
    // widgets — which is exactly what GTK reported.
    e.slot.dispose()
    e.owner.dispose() // stops every effect this entry's content created
  }

  /** The last handle of the nearest entry before `place` that shows anything, else what precedes the region. */
  private def handleBefore(place: RegionPlace[H]): Option[H] = {
    var entry = place.before
    var found: Option[H] = None
    while found.isEmpty && entry.nonEmpty do {
      found = entry.flatMap(_.slot.lastHandle)
      entry = entry.flatMap(_.place.before)
    }
    found.orElse(anchor())
  }

  /** Makes each entry's place follow the order of `es`. */
  private def link(es: Vector[RegionEntry[H]]): Unit = {
    var last: Option[RegionEntry[H]] = None
    es.foreach { e =>
      e.place.before = last
      last = Some(e)
    }
  }

  /** Mount one entry after `before`; `at` is the handle that precedes it now. If it throws, nothing of it is left.
    *
    * Untracked: the body's own signals belong to the body's effects, not to the region's, or every region would re-run
    * for any change anywhere beneath it.
    */
  private def mountEntry(
    key:    Any,
    value:  Any,
    before: Option[RegionEntry[H]],
    at:     Option[H]
  )(using
    parentOwner: Owner
  ): RegionEntry[H] = {
    val childOwner = Owner.child(using parentOwner)
    val v = Var[Any](value)
    val place = RegionPlace(before)
    val slot = Signal.untracked {
      given Owner = childOwner
      // `declaredTheme`, not `Theme.active`: a region rebuilds its entries whenever its
      // signal fires, which is long after the `Provide` that enclosed it has returned. A
      // row added to a themed list an hour later must still be themed.
      try
        Theme.withActive(declaredTheme)(
          Slot.build(renderer, source.build(v), Some(parent), () => handleBefore(place))
        )
      catch { case e: Throwable => childOwner.dispose(); throw e }
    }
    RegionEntry(key, v, childOwner, slot, place, after = at)
  }

  /** Diff the current entries against `next`, reusing anything whose key survived.
    *
    * Position is assigned in the same pass that mounts, so a new entry is inserted once, at its final place — inserting
    * during `Slot.build` and again here would duplicate it.
    */
  def reconcile(incoming: Vector[(Any, Any)])(using parentOwner: Owner): Unit = {
    // Fast path: the same keys in the same order, which is what every data-only change
    // looks like — an item edited, a checkbox toggled, a field typed into. The general
    // path below builds a key map, a key set, a filtered list and a fresh vector, which
    // for a 10 000-row list costs ~19 ms: a dropped frame on every keystroke. Here there
    // is nothing to allocate and nothing to move; `Var.set` no-ops on an unchanged value,
    // so untouched rows cost one comparison each.
    if incoming.length == entries.length then {
      var i = 0
      var same = true
      while (i < entries.length && same) {
        if entries(i).key != incoming(i)._1 then same = false
        i += 1
      }
      if same then {
        i = 0
        while (i < entries.length) {
          entries(i).value.set(incoming(i)._2)
          i += 1
        }
        return
      }
    }

    // Past the fast path, where keys can change, duplicates are possible: the fast path's keys
    // are the mounted entries' own, which are distinct.
    val next = distinctKeys(incoming)

    // Fast path 2: everything currently mounted is a prefix of what is wanted — an append.
    // Chat messages, log lines, an infinite scroll. The general path below is O(existing)
    // with a large constant; this touches only the added entries' widgets (the key check
    // above is one hash per key).
    if next.length > entries.length then {
      var i = 0
      var same = true
      while (i < entries.length && same) {
        if entries(i).key != next(i)._1 then same = false
        i += 1
      }
      if same then {
        i = 0
        while (i < entries.length) {
          entries(i).value.set(next(i)._2)
          i += 1
        }
        var previous = lastHandle.orElse(anchor())
        var last = entries.lastOption
        val added = Vector.newBuilder[RegionEntry[H]]
        i = entries.length
        // As below: a throw leaves `entries` holding exactly what is mounted.
        try
          while (i < next.length) {
            val e = mountEntry(next(i)._1, next(i)._2, last, previous)
            e.slot.lastHandle.foreach(h => previous = Some(h))
            last = Some(e)
            added += e
            i += 1
          }
        finally entries = entries ++ added.result()
        return
      }
    }

    val byKey = entries.iterator.map(e => e.key -> e).toMap
    val wanted = next.iterator.map(_._1).toSet

    // Drop what is gone first, so removals do not disturb the positions computed below —
    // and take them out of `entries` at once, so nothing that throws later can dispose them
    // a second time (review 2026-10-20, P1-7).
    val (kept, gone) = entries.partition(e => wanted.contains(e.key))
    entries = kept
    link(kept)
    gone.reverseIterator.foreach(disposeEntry)

    var previous = anchor()
    var last: Option[RegionEntry[H]] = None
    val rebuilt = Vector.newBuilder[RegionEntry[H]]
    val placed = mutable.HashSet.empty[Any]

    // A throw while mounting an entry leaves `entries` holding exactly what is mounted:
    // everything placed so far, then every survivor not yet reached. Each live entry is in
    // it once, so a later dispose destroys each widget once.
    try
      next.foreach {
        (
          key,
          value
        ) =>
          val entry = byKey.get(key) match {
            case Some(existing) =>
              // Same key, possibly new data: push it through the Var and let the row's own
              // effects patch whatever depends on it.
              existing.place.before = last
              existing.value.set(value)
              val hs = existing.slot.handles
              if hs.nonEmpty && existing.after != previous then {
                var prev = previous
                hs.foreach { h =>
                  renderer.moveAfter(parent, h, prev)
                  prev = Some(h)
                }
              }
              existing.after = previous
              existing

            case None => mountEntry(key, value, last, previous)
          }

          entry.slot.lastHandle.foreach(h => previous = Some(h))
          last = Some(entry)
          rebuilt += entry
          placed += key
      }
    finally {
      val done = rebuilt.result()
      val unreached = kept.filterNot(e => placed.contains(e.key))
      entries = done ++ unreached
      if unreached.nonEmpty then link(entries)
    }
  }

  /** The first entry for each key; a later duplicate is reported and left out.
    *
    * Keys identify entries, so two items with one key cannot both be mounted. `toMap` used to keep the *last* entry per
    * key, and the first one's widget and owner were never disposed — a ghost row whose effects kept running (review
    * 2026-10-20, P1-7a). A duplicate is a bug in the app's key function, so it is reported rather than thrown: the rest
    * of the list still renders.
    */
  private def distinctKeys(next: Vector[(Any, Any)]): Vector[(Any, Any)] = {
    val seen = mutable.HashSet.empty[Any]
    var dup: Option[Any] = None
    val out = next.filter {
      (
        k,
        _
      ) =>
        val fresh = seen.add(k)
        if !fresh && dup.isEmpty then dup = Some(k)
        fresh
    }
    dup.foreach(k =>
      thicket.signals.ErrorSink.report(
        IllegalArgumentException(s"ForEach: duplicate key $k; only the first item with it is shown")
      )
    )
    out
  }

}
