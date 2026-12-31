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

import thicket.renderer.SwipeAction

/** Rows for a virtualising container to pull from.
  *
  * This is the one place the framework hands control *to* the renderer. Everywhere else the reconciler builds a tree
  * and the renderer obeys; a `ListView`, `RecyclerView`, `GtkListView` or `UITableView` instead asks for the row it is
  * about to show, and recycles the ones it is not. Implemented by the framework, called by the renderer.
  */
trait RowSource[H] {

  /** How many rows exist right now. */
  def count: Int

  /** The headings the rows are under, in order; empty for a list without any. Row numbers do not count headings. Asked
    * for again after every [[onInvalidate]].
    */
  def sections: RowSections = RowSections.flat(count)

  /** Produce the handle for row `index`.
    *
    * `recycled` is a handle the renderer previously got from this source and is no longer showing. Returning it
    * re-bound — rather than a fresh one — is what makes scrolling a long list cheap, and the framework does that by
    * writing the new item into the row's own signal, so only the widgets bound to changed fields are touched.
    */
  def bind(
    index:    Int,
    recycled: Option[H]
  ): H

  /** What swiping row `index` aside uncovers, the action nearest the edge first; empty for nothing. Ask when the user
    * begins: it may differ from row to row and change with the data. Each action belongs to the item the row shows now,
    * even if another is there by the time it is chosen.
    */
  def actions(index: Int): Seq[SwipeAction] = Nil

  /** The renderer will never show this handle again; the framework may dispose it. */
  def discard(handle: H): Unit

  /** The renderer registers here to be told when the data changed. */
  def onInvalidate(callback: () => Unit): Unit

}

/** The contract between the framework and a toolkit: everything the reconciler asks of GTK, Android views, AppKit or
  * UIKit, and nothing about any of them.
  *
  * A renderer turns [[WidgetKind]]s and [[Prop]]s into the platform's own widgets and keeps them in step: `create` with
  * the initial props, `update` with changes, `insertAfter` / `moveAfter` / `removeChild` for structure, `destroy` to
  * detach and release, `present` / `dismiss` for widgets shown over the app rather than placed in it, and
  * `createVirtualList` for a list that materialises only what is on screen. It is not thread-safe: every call is on the
  * UI thread, and `runOnUiThread` is how anything else gets there.
  *
  * Both enums are exhaustive under `-Werror`, so a new kind or prop breaks every renderer until it is handled — on
  * purpose; docs/14 §14.2 says what that means for compatibility. Every toolkit lays out its own children, from
  * `Spacing`, `Padding`, `Grow` and the alignments.
  */
trait Renderer {

  /** An opaque per-renderer widget reference. */
  type Handle

  def platform: String

  def create(
    kind:  WidgetKind,
    props: Seq[Prop]
  ): Handle

  /** Apply properties to an existing widget.
    *
    * **A renderer must not disturb a widget when written a value it already shows.** The reconciler cannot enforce
    * this: after a user edits a text field, the app writes the new value back through a signal, and from the
    * reconciler's side that is a genuine change it has never applied. Only the renderer can compare against what the
    * widget actually holds. Skipping the write is what stops the caret jumping to the end on every keystroke, and — for
    * renderers whose widgets emit a change event when set programmatically — what stops a bound field looping.
    *
    * **Order.** Props arrive in the order the element declares them, at `create` and here. Two pairs depend on it, and
    * the DSL always emits them in this order: a slider's [[Prop.Range]] before its [[Prop.Value]] (a value outside the
    * bounds is clamped silently by every toolkit), and a choice's [[Prop.Options]] before its [[Prop.Selected]]. A
    * renderer may rely on both; a hand-built `Seq[Prop]` must respect them.
    */
  def update(
    handle: Handle,
    patch:  Seq[Prop]
  ): Unit

  /** Insert `child` into `parent` directly after `after`, or first when `after` is `None`.
    *
    * Specified by preceding sibling rather than index because every toolkit can express that, while several (GTK among
    * them) have no insert-at-index primitive.
    */
  def insertAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit

  def removeChild(
    parent: Handle,
    child:  Handle
  ): Unit

  /** Move an already-attached `child` to sit directly after `after` (first when `None`).
    *
    * Keyed list reconciliation reorders existing widgets, and doing that as remove-then-insert destroys focus, scroll
    * position and in-flight animations on most toolkits. The default is still remove+insert so a renderer need not
    * implement it; anything with a native reorder should override.
    */
  def moveAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit = {
    removeChild(parent, child)
    insertAfter(parent, child, after)
  }

  /** Detach `handle` from its parent, if attached, and release it.
    *
    * Detaching is part of destroying, not a separate step the caller performs first. GTK forced this: `gtk_box_remove`
    * frees the removed widget's whole subtree, so a reconciler that removed a container and *then* destroyed its
    * children would be destroying freed memory. The reconciler therefore destroys depth-first — children before parents
    * — and each renderer detaches whatever it is given.
    */
  def destroy(handle: Handle): Unit

  /** Show a [[WidgetKind.presented]] widget over the app.
    *
    * Called instead of `insertAfter` when the node is mounted. The default throws rather than silently doing nothing: a
    * renderer that grows a presented kind and forgets to implement this would otherwise mount an alert that never
    * appears, which looks like the app ignoring the user.
    */
  def present(handle: Handle): Unit = throw new UnsupportedOperationException(s"$platform cannot present this widget")

  /** Dismiss a presented widget. Called when it unmounts, before `destroy`. */
  def dismiss(handle: Handle): Unit = throw new UnsupportedOperationException(s"$platform cannot dismiss this widget")

  /** Whether this renderer has a container that materialises only visible rows.
    *
    * Default `false`, and a renderer that says so is not deficient — the framework falls back to mounting every row,
    * which is correct, just heavier. That fallback is what lets a renderer be written without a virtualising container
    * on day one.
    */
  def supportsVirtualRows: Boolean = false

  /** Whether a row's [[RowSource.actions]] are put in its context menu as well. False where the platform has the swipe
    * and tells a screen reader about it by itself.
    */
  def rowActionsInMenu: Boolean = true

  /** Create a container that pulls rows from `source`. Only called when [[supportsVirtualRows]] is true.
    */
  def createVirtualList(source: RowSource[Handle]): Handle =
    throw new UnsupportedOperationException(s"$platform cannot virtualise rows")

  /** Run `f` on the UI thread. Safe to call from any thread the platform permits.
    *
    * On Apple targets, "any thread" means the main thread or a Scala-created thread — never a GCD queue, which
    * segfaults in the GC allocator (S1).
    */
  def runOnUiThread(f: () => Unit): Unit

}
