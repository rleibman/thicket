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

import thicket.renderer.{
  AlertAction,
  Alignment,
  CalendarDate,
  ContentFit,
  Edge,
  Emphasis,
  Icon,
  ImageSource,
  MenuItem,
  Orientation,
  PlatformView,
  SwipeAction,
  TextInput,
  TextRole
}
import thicket.renderer.spi.{Prop, WidgetKind}
import thicket.signals.Signal

/** A property of a widget, static or signal-driven. */
sealed private[thicket] trait Attr

private[thicket] object Attr {

  final case class Static(prop: Prop) extends Attr

  /** A property driven by a signal.
    *
    * The signal is kept *unmapped*, with the conversion carried alongside, because `Signal.map` needs a `using Owner`
    * and threading a lifetime through every DSL call would put it in app code. The reconciler already owns a lifetime
    * and maps at mount time, so app code never mentions `Owner`.
    */
  final case class Reactive[A](
    signal: Signal[A],
    toProp: A => Prop
  ) extends Attr

}

/** The declarative description of a UI.
  *
  * Most of a tree is [[Element.Widget]], which is fixed once mounted — only its properties change. The *dynamic* cases
  * are where structure changes over time: `Show` (and `Switch`, built on it) and `ForEach`, plus `LazyColumn`, which is
  * `ForEach` asking the renderer for a recycling container. `Fragment` and `Provide` contribute no node of their own.
  * Each dynamic case costs real complexity in the reconciler, which is why there are this few; tabs, an optional
  * section and a switch are all expressed with them.
  */
sealed trait Element

object Element {

  final private[thicket] case class Widget(
    kind:     WidgetKind,
    attrs:    Seq[Attr],
    children: Seq[Element]
  ) extends Element

  /** Mounts `body` while `when` holds, and unmounts it — disposing its effects — when it does not. `body` is by-name
    * because it must be re-evaluated on each remount.
    */
  final private[thicket] case class Show(
    when: Signal[Boolean],
    body: () => Element
  ) extends Element

  /** A keyed list. Items that keep their key keep their widgets, so reordering moves existing widgets rather than
    * rebuilding them — which is what preserves focus, scroll position and animations.
    *
    * The body receives a `Signal[A]`, not an `A`. That is deliberate: when an item's key survives but its *data*
    * changes, the row must update without being rebuilt. Handing the body a plain value would make the row's content a
    * snapshot taken at mount time, and the list would silently show stale data — which is the failure mode keying
    * otherwise introduces. With a signal, a changed field patches exactly the widget bound to it.
    */
  final private[thicket] case class ForEach[A, K](
    items: Signal[Seq[A]],
    key:   A => K,
    body:  Signal[A] => Element
  ) extends Element

  /** Several elements in one slot, with no widget of their own. Lets a dynamic region produce more than one child.
    */
  final private[thicket] case class Fragment(children: Seq[Element]) extends Element

  /** A theme scoped to a subtree.
    *
    * Not a widget: it contributes no node and the renderers never see it. Roles resolve to colours as an element is
    * *built*, so this is simply the theme in effect while `child` is built — including later, when a region inside it
    * rebuilds, because a region captures the theme in scope where it was declared.
    */
  final private[thicket] case class Provide(
    theme: Theme,
    child: Element
  ) extends Element

  /** A long list, where only the visible rows need to exist.
    *
    * Semantically identical to [[ForEach]] — same keying, same `Signal[A]` per row — but it asks the renderer for a
    * virtualising container. Renderers that have one materialise only what is on screen; the rest fall back to mounting
    * every row, which is correct and simply heavier. A row must have a single root widget, the same constraint every
    * recycling container imposes.
    */
  final private[thicket] case class LazyColumn[A, K](
    items: Signal[Seq[A]],
    key:   A => K,
    body:  Signal[A] => Element,
    // The list's own props — `.grow`, `.padding` — applied to the container the renderer makes.
    attrs: Seq[Attr] = Nil,
    // The heading each item belongs under; blank for none.
    section: A => String,
    // What can be done to a row by swiping it aside; None for a list without any.
    swipe: Option[A => Seq[SwipeAction]] = None
  ) extends Element

}

/** The widget constructors.
  *
  * Plain functions with varargs children rather than the context-function builder sketched in §7.3 — that syntax can be
  * layered on later without changing any of this.
  */
object dsl {

  /** Resolve a role against the app's theme. `None` means "leave it to the platform", which is both the default and the
    * native-looking answer.
    */
  private def tintOf(role: ColorRole): Option[Rgb] = Theme.active.get(role)

  import Attr.*
  import Element.*

  private def text(v: String | Signal[String]): Attr =
    v match {
      case s: String                    => Static(Prop.Text(s))
      case s: Signal[String] @unchecked => Reactive(s, Prop.Text(_))
    }

  private def enabledAttr(v: Boolean | Signal[Boolean]): Attr =
    v match {
      case b: Boolean                    => Static(Prop.Enabled(b))
      case s: Signal[Boolean] @unchecked => Reactive(s, Prop.Enabled(_))
    }

  /** Text. `value` may be a signal; `style` picks the platform's own type role, `align` its horizontal alignment (start
    * and end follow the reading direction where the platform does), `emphasis` a secondary colour.
    *
    * A `Title` is also a heading to a screen reader. For a heading in another style, see `heading`.
    */
  def Label(
    value:    String | Signal[String],
    style:    TextRole = TextRole.Body,
    align:    Alignment = Alignment.Start,
    emphasis: Emphasis = Emphasis.Normal
  ): Element =
    Widget(
      WidgetKind.Label,
      Seq(
        text(value),
        Static(Prop.Style(style)),
        Static(Prop.Align(align)),
        Static(Prop.TextEmphasis(emphasis)),
        Static(Prop.Tint(tintOf(emphasis match {
          case Emphasis.Secondary => ColorRole.OnSurfaceSecondary
          case Emphasis.Normal    => ColorRole.OnSurface
        })))
      ) ++ Option.when(style == TextRole.Title)(Static(Prop.Heading)),
      Nil
    )

  /** A hairline rule, drawn at the platform's own weight and colour. */
  def Divider(): Element = Widget(WidgetKind.Divider, Nil, Nil)

  /** A view the platform's own code makes: a camera preview, later a map or a web view (`docs/17` §17.3). `view` comes
    * from the module that provides it and says how each renderer makes its native widget; a renderer it has nothing for
    * shows its `description` and that it is not available there. A signal swaps the view, releasing the old one.
    *
    * It is laid out as a leaf: `.grow` gives it the room its siblings leave, as for an `Image`.
    */
  def Platform(view: PlatformView | Signal[PlatformView]): Element = {
    val attr = view match {
      case s: Signal[PlatformView] @unchecked => Reactive(s, Prop.View(_))
      case v: PlatformView                    => Static(Prop.View(v))
    }
    Widget(WidgetKind.Platform, Seq(attr), Nil)
  }

  /** A picture from local data. Say what it shows with `accessibleLabel`, or that it is decoration with
    * `accessibleLabel("")`: a screen reader can't tell.
    *
    * There is no URL overload on purpose. Fetch with the app's effect system and render the result —
    * `RemoteData(imageBytes) { case Loading => …; case Done(src) => Image(src) }` — so loading and failure are handled
    * the same way as every other async value, and the framework stays out of HTTP, caching and retry policy.
    */
  def Image(
    source: ImageSource | Signal[ImageSource],
    fit:    ContentFit = ContentFit.Contain
  ): Element = {
    val attr = source match {
      case s: ImageSource                    => Static(Prop.Picture(Some(s)))
      case s: Signal[ImageSource] @unchecked => Reactive(s, v => Prop.Picture(Some(v)))
    }
    Widget(WidgetKind.Image, Seq(attr, Static(Prop.Fit(fit))), Nil)
  }

  /** A push button running `onTap`. Disabled while `enabled`, which may be a signal, is false; `role` picks the
    * platform's accent or destructive styling.
    */
  def Button(
    value:   String | Signal[String],
    enabled: Boolean | Signal[Boolean] = true,
    role:    ColorRole = ColorRole.Accent
  )(
    onTap: => Unit
  ): Element =
    Widget(
      WidgetKind.Button,
      Seq(
        text(value),
        Static(Prop.OnTap(() => onTap)),
        enabledAttr(enabled),
        Static(Prop.Fill(tintOf(role))),
        // A branded background carries its own foreground, derived if not given.
        Static(Prop.Tint(if role == ColorRole.Accent then tintOf(ColorRole.OnAccent) else None))
      ),
      Nil
    )

  /** Top-level sections, switched between with the platform's own tab bar, each kept alive while the others show.
    *
    * `selected` is an index into `tabs`, as for [[Picker]]; the user's choice is reported through `onSelect`, and the
    * app decides whether to write it back.
    *
    * {{{
    * TabView(model.tab)(model.tab.set)(
    *   Tab("Items", Icon.Home)(itemsScreen),
    *   Tab("Settings", Icon.Settings)(settingsScreen)
    * )
    * }}}
    */
  def TabView(selected: Int | Signal[Int])(onSelect: Int => Unit)(tabs: Element*): Element = {
    val selectedAttr = selected match {
      case i: Int                    => Static(Prop.Selected(i))
      case s: Signal[Int] @unchecked => Reactive(s, Prop.Selected(_))
    }
    Widget(WidgetKind.TabView, Seq(selectedAttr, Static(Prop.OnSelect(onSelect))), tabs)
  }

  /** One page of a [[TabView]]: a title, an icon — tab bars on iOS and Android are icon-led — and its content. */
  def Tab(
    title: String | Signal[String],
    icon:  Icon
  )(
    content: Element
  ): Element = Widget(WidgetKind.Tab, Seq(text(title), Static(Prop.Glyph(icon))), Seq(content))

  /** A button that shows only an icon.
    *
    * `label` is required, not decoration: the button has no visible text, so it is what a screen reader announces and
    * what the platform shows as a tooltip.
    *
    * {{{
    * IconButton(Icon.Delete, "Delete item")(model.delete(item.id))
    * }}}
    */
  def IconButton(
    icon:    Icon,
    label:   String,
    enabled: Boolean | Signal[Boolean] = true
  )(
    onTap: => Unit
  ): Element = {
    require(label.trim.nonEmpty, "an IconButton needs a label: it is all a screen reader has to announce")
    Widget(
      WidgetKind.IconButton,
      Seq(
        Static(Prop.Glyph(icon)),
        Static(Prop.AccessibleLabel(label)),
        Static(Prop.OnTap(() => onTap)),
        enabledAttr(enabled)
      ),
      Nil
    )
  }

  /** Text that opens `url` when activated, drawn as each platform draws a link.
    *
    * A `Button` with [[thicket.renderer.spi.Prop.OpenUrl]] and **without** a button's accent fill: the fill is what
    * makes a button look like a button, and a link that looked like one would be lying about what it does — it leaves
    * the app.
    *
    * {{{
    * Link("Read the docs", "https://github.com/rleibman/thicket")
    * }}}
    *
    * To make something other than text open a URL, a row say, use the [[link]] modifier instead.
    */
  def Link(
    value: String | Signal[String],
    url:   String
  ): Element =
    Widget(
      WidgetKind.Button,
      Seq(text(value), Static(Prop.OpenUrl(url))),
      Nil
    )

  /** A single-line text field bound to a signal.
    *
    * Two-way: the field shows `value`, and edits are reported through `onChange`. Nothing here closes the loop for you
    * — the app decides whether to write the edit back, which is what makes validation, rejection and transformation
    * possible.
    *
    * `input` says what the field is for, which chooses the keyboard on a phone and what it may do to the text; see
    * [[thicket.renderer.TextInput]]. `.onSubmit` hears Return, `.focused` moves the focus, `.enabled` turns it off.
    */
  def TextField(
    value:       String | Signal[String],
    placeholder: String = "",
    input:       TextInput = TextInput.default
  )(
    onChange: String => Unit
  ): Element =
    Widget(
      WidgetKind.TextField,
      Seq(
        text(value),
        Static(Prop.Placeholder(placeholder)),
        Static(Prop.Input(input)),
        Static(Prop.OnTextChange(onChange))
      ),
      Nil
    )

  /** A check box with a label, bound to `checked`; `onChange` receives the user's new value. An app write to `checked`
    * does not call `onChange` back.
    */
  def Checkbox(
    checked: Boolean | Signal[Boolean],
    label:   String = ""
  )(
    onChange: Boolean => Unit
  ): Element = {
    val checkedAttr = checked match {
      case b: Boolean                    => Static(Prop.Checked(b))
      case s: Signal[Boolean] @unchecked => Reactive(s, Prop.Checked(_))
    }
    Widget(
      WidgetKind.Checkbox,
      Seq(checkedAttr, Static(Prop.Text(label)), Static(Prop.OnCheckedChange(onChange))),
      Nil
    )
  }

  /** A modal sheet: your own content, presented over the app while it is mounted.
    *
    * {{{
    * Show(model.editing) {
    *   Sheet("Edit item")(
    *     TextField(model.draft)(model.draft.set),
    *     Row()(Button("Save")(model.save()), Button("Cancel")(model.cancel()))
    *   )(onDismiss = model.cancel())
    * }
    * }}}
    *
    * Where [[Alert]] takes its buttons as data because every toolkit does, a `Sheet` takes an element subtree, because
    * its whole purpose is content the framework does not know the shape of. It is otherwise the same bargain: mounting
    * presents it, unmounting dismisses it, and `onDismiss` reports a *platform* dismissal — so it carries the same
    * obligation to take the sheet down itself. See [[Alert]] for why that matters.
    */
  def Sheet(
    title: String = ""
  )(
    content: Element*
  )(
    onDismiss: => Unit = ()
  ): Element =
    Widget(
      WidgetKind.Sheet,
      Seq(Static(Prop.Text(title)), Static(Prop.OnDismiss(() => onDismiss))),
      content
    )

  /** A modal alert, presented while it is mounted.
    *
    * {{{
    * Show(model.confirmingDelete) {
    *   Alert("Delete this item?", "This cannot be undone.")(
    *     AlertAction("Delete", destructive = true)(model.delete()),
    *     AlertAction("Cancel", cancel = true)(model.cancel())
    *   )(onDismiss = model.cancel())
    * }
    * }}}
    *
    * There is no `show()` call and nothing to close: flipping the signal off unmounts it, and unmounting is what
    * dismisses it. `onDismiss` fires when the *platform* dismisses it — Escape, a tap outside, a back gesture — which
    * is not the same as the user choosing a cancel button, and an app that conflates them will eventually be wrong
    * about whether the user declined or merely looked away.
    *
    * **Every handler must take the alert down**, `onDismiss` included. A platform dismissal removes the native dialog
    * without touching your signal, so an `onDismiss` that only records what happened leaves the signal `true` with
    * nothing on screen — and the alert can then never be reopened, because setting a signal to the value it already
    * holds propagates nothing. This is the one sharp edge of presenting by signal, and it is sharp in exactly one
    * direction: forgetting is silent.
    */
  def Alert(
    title:   String,
    message: String = ""
  )(
    actions: AlertAction*
  )(
    onDismiss: => Unit = ()
  ): Element =
    Widget(
      WidgetKind.Alert,
      Seq(
        Static(Prop.Text(title)),
        Static(Prop.Message(message)),
        Static(Prop.Actions(actions)),
        Static(Prop.OnDismiss(() => onDismiss))
      ),
      Nil
    )

  /** A continuous value chosen by dragging.
    *
    * `value` is in the units of `min`..`max`, not a fraction: an app choosing a volume between 0 and 11 says 7. A
    * renderer whose control is integral underneath does its own conversion, because only it knows its own resolution.
    */
  def Slider(
    value: Double | Signal[Double],
    min:   Double = 0.0,
    max:   Double = 1.0
  )(
    onChange: Double => Unit
  ): Element = {
    val valueAttr = value match {
      case d: Double                    => Static(Prop.Value(d))
      case s: Signal[Double] @unchecked => Reactive(s, Prop.Value(_))
    }
    Widget(
      WidgetKind.Slider,
      // Range first: a value outside its bounds is meaningless, and every toolkit clamps
      // silently rather than complaining.
      Seq(Static(Prop.Range(min, max)), valueAttr, Static(Prop.OnValueChange(onChange))),
      Nil
    )
  }

  /** A choice from a fixed list.
    *
    * `selected` is an index into `options`, not one of the strings: two options may share a label, and every toolkit's
    * selection API is index-based underneath. `-1` means nothing is selected, which is not the same as `0`.
    *
    * Both arguments take a plain value or a `Signal`, so a picker whose options are themselves loaded — a list of
    * countries, say — needs no special case.
    */
  /** One choice from a short list, every option on screen with a radio mark; `selected` is an index, `-1` for none, as
    * for `Picker`. On iOS, which has no radio control, a list with a checkmark on the chosen row.
    */
  def RadioGroup(
    options:  Seq[String] | Signal[Seq[String]],
    selected: Int | Signal[Int]
  )(
    onSelect: Int => Unit
  ): Element = {
    val optionsAttr = options match {
      case s: Seq[String] @unchecked         => Static(Prop.Options(s))
      case s: Signal[Seq[String]] @unchecked => Reactive(s, Prop.Options(_))
    }
    val selectedAttr = selected match {
      case i: Int                    => Static(Prop.Selected(i))
      case s: Signal[Int] @unchecked => Reactive(s, Prop.Selected(_))
    }
    // Options before the selection, as for Picker.
    Widget(WidgetKind.RadioGroup, Seq(optionsAttr, selectedAttr, Static(Prop.OnSelect(onSelect))), Nil)
  }

  /** A number changed a `step` at a time with − and +, within `min` to `max`. On Android, which has no stepper, a −
    * button, the value and a + button.
    */
  def Stepper(
    value: Double | Signal[Double],
    min:   Double = 0.0,
    max:   Double = 100.0,
    step:  Double = 1.0
  )(
    onChange: Double => Unit
  ): Element = {
    require(min.isFinite && max.isFinite, s"Stepper bounds must be finite numbers, not min=$min max=$max")
    require(min <= max, s"Stepper min ($min) must be <= max ($max)")
    require(step > 0.0 && step.isFinite, s"Stepper step must be a positive finite number, not $step")
    value match {
      case d: Double if !d.isFinite =>
        throw new IllegalArgumentException(s"Stepper value must be finite, not $d")
      case _ =>
    }
    val valueAttr = value match {
      case d: Double                    => Static(Prop.Value(d))
      case s: Signal[Double] @unchecked => Reactive(s, Prop.Value(_))
    }
    // Range and step first: a value is clamped to the range and shown to the step's precision.
    Widget(
      WidgetKind.Stepper,
      Seq(
        Static(Prop.Range(min, max)),
        Static(Prop.Step(step)),
        valueAttr,
        Static(Prop.OnValueChange(onChange))
      ),
      Nil
    )
  }

  def Picker(
    options:  Seq[String] | Signal[Seq[String]],
    selected: Int | Signal[Int]
  )(
    onSelect: Int => Unit
  ): Element = {
    val optionsAttr = options match {
      case s: Seq[String] @unchecked         => Static(Prop.Options(s))
      case s: Signal[Seq[String]] @unchecked => Reactive(s, Prop.Options(_))
    }
    val selectedAttr = selected match {
      case i: Int                    => Static(Prop.Selected(i))
      case s: Signal[Int] @unchecked => Reactive(s, Prop.Selected(_))
    }
    Widget(
      WidgetKind.Picker,
      // Options before selection, for the same reason Range precedes Value: an index into a
      // list that is not there yet means nothing, and a toolkit asked to select item 2 of an
      // empty menu either ignores it or throws.
      Seq(optionsAttr, selectedAttr, Static(Prop.OnSelect(onSelect))),
      Nil
    )
  }

  /** A calendar date, chosen with the platform's own date chooser.
    *
    * Two-way like a `TextField`: the control shows `value`, and the user's choice is reported through `onChange` — the
    * app decides whether to write it back, which is where "not in the past" belongs.
    *
    * {{{
    * DatePicker(model.due)(model.due.set)
    * }}}
    */
  def DatePicker(value: CalendarDate | Signal[CalendarDate])(onChange: CalendarDate => Unit): Element = {
    val valueAttr = value match {
      case d: CalendarDate                    => Static(Prop.DateValue(d))
      case s: Signal[CalendarDate] @unchecked => Reactive(s, Prop.DateValue(_))
    }
    Widget(WidgetKind.DatePicker, Seq(valueAttr, Static(Prop.OnDateChange(onChange))), Nil)
  }

  /** One choice from a few, with every option on screen at once.
    *
    * The same arguments as [[Picker]], and the same promise: `selected` is an index, `-1` is nothing selected. Use this
    * for two to five short options the user should see side by side — a view mode, a unit — and a `Picker` for anything
    * longer.
    */
  def SegmentedControl(
    options:  Seq[String] | Signal[Seq[String]],
    selected: Int | Signal[Int]
  )(
    onSelect: Int => Unit
  ): Element = {
    val optionsAttr = options match {
      case s: Seq[String] @unchecked         => Static(Prop.Options(s))
      case s: Signal[Seq[String]] @unchecked => Reactive(s, Prop.Options(_))
    }
    val selectedAttr = selected match {
      case i: Int                    => Static(Prop.Selected(i))
      case s: Signal[Int] @unchecked => Reactive(s, Prop.Selected(_))
    }
    // Options before the selection, as for Picker: an index into segments that do not
    // exist yet means nothing.
    Widget(WidgetKind.SegmentedControl, Seq(optionsAttr, selectedAttr, Static(Prop.OnSelect(onSelect))), Nil)
  }

  /** Text of several lines: a note, a message, an address. Return makes a new line, so there is no `.onSubmit`.
    *
    * It is `lines` lines tall, and longer text scrolls inside it; `.grow` gives it the room its siblings leave. Two-way
    * as `TextField` is, and `input`, `.focused` and `.enabled` work the same. A `submit` label or a keyboard of digits
    * alone makes no sense here: the platform's ordinary keyboard comes up, with its Return key.
    */
  def TextArea(
    value:       String | Signal[String],
    placeholder: String = "",
    lines:       Int = 4,
    input:       TextInput = TextInput.default
  )(
    onChange: String => Unit
  ): Element =
    Widget(
      WidgetKind.TextArea,
      Seq(
        text(value),
        Static(Prop.Placeholder(placeholder)),
        Static(Prop.Lines(math.max(1, lines))),
        Static(Prop.Input(input)),
        Static(Prop.OnTextChange(onChange))
      ),
      Nil
    )

  /** Single-line text input that does not show what it holds.
    *
    * Same shape as [[TextField]] — it is a separate widget because `NSSecureTextField` is a separate class, not because
    * the API differs.
    */
  def SecureField(
    value:       String | Signal[String],
    placeholder: String = "",
    input:       TextInput = TextInput.default
  )(
    onChange: String => Unit
  ): Element =
    Widget(
      WidgetKind.SecureField,
      Seq(
        text(value),
        Static(Prop.Placeholder(placeholder)),
        Static(Prop.Input(input)),
        Static(Prop.OnTextChange(onChange))
      ),
      Nil
    )

  /** A sliding switch. Same state as [[Checkbox]], different platform idiom — see
    * [[thicket.renderer.spi.WidgetKind.Toggle]] for why the framework does not choose between them on the app's behalf.
    */
  /** **No label**, unlike [[Checkbox]]. A `GtkSwitch` and a `UISwitch` have nowhere to put one; only Android's does.
    * Promising a label that two of four platforms would silently drop is worse than not having it, so the caption goes
    * beside the switch — which is what a settings row looks like on every one of them:
    *
    * {{{
    * Row()(Label("Dark mode"), Spacer(), Toggle(dark)(dark.set))
    * }}}
    */
  def Toggle(
    checked: Boolean | Signal[Boolean]
  )(
    onChange: Boolean => Unit
  ): Element = {
    val checkedAttr = checked match {
      case b: Boolean                    => Static(Prop.Checked(b))
      case s: Signal[Boolean] @unchecked => Reactive(s, Prop.Checked(_))
    }
    Widget(
      WidgetKind.Toggle,
      Seq(checkedAttr, Static(Prop.OnCheckedChange(onChange))),
      Nil
    )
  }

  /** Blank, flexible space: it takes the room its siblings do not.
    *
    * `Row()(Label("left"), Spacer(), Label("right"))` pushes the two labels apart.
    */
  def Spacer(): Element = Widget(WidgetKind.Spacer, Seq(Static(Prop.Grow(true))), Nil)

  /** A progress bar.
    *
    * `None` is indeterminate — the work is happening and its extent is unknown — and is deliberately not the same as
    * `Some(0.0)`, which says nothing has happened yet.
    */
  def ProgressBar(value: Option[Double] | Signal[Option[Double]]): Element = {
    val attr = value match {
      case s: Signal[Option[Double]] @unchecked => Reactive(s, Prop.Progress(_))
      case v: Option[Double] @unchecked         => Static(Prop.Progress(v))
    }
    Widget(WidgetKind.ProgressBar, Seq(attr), Nil)
  }

  /** A spinner. It spins while it is mounted, so `Show(loading)(Spinner())` is how it stops — see
    * [[thicket.renderer.spi.WidgetKind.ActivityIndicator]].
    */
  def Spinner(): Element = Widget(WidgetKind.ActivityIndicator, Nil, Nil)

  /** A scrolling viewport around one child.
    *
    * `axis` is fixed for the widget's lifetime — see [[thicket.renderer.spi.Prop.Axis]]. A horizontal `Scroll` around a
    * `Row` is how an app handles a row too wide for the screen; `Row` on its own clips.
    */
  def Scroll(
    padding: Int = 0,
    axis:    Orientation = Orientation.Vertical
  )(
    child: Element
  ): Element =
    Widget(
      WidgetKind.Scroll,
      Seq(Static(Prop.Padding(padding)), Static(Prop.Axis(axis))),
      Seq(child)
    )

  /** Children stacked top to bottom, `spacing` apart and inset by `padding`. A child with `.grow` takes the height the
    * others leave.
    */
  def Column(
    spacing: Int = 0,
    padding: Int = 0
  )(
    children: Element*
  ): Element =
    Widget(
      WidgetKind.Column,
      Seq(Static(Prop.Spacing(spacing)), Static(Prop.Padding(padding))),
      children
    )

  /** Children in `columns` columns, filled row by row in order. Each column is as wide as its widest cell, so labels
    * and values line up:
    *
    * {{{
    * Grid(columns = 2, spacing = 8)(
    *   Label("Name"),  Label(user.name),
    *   Label("Email"), Label(user.email)
    * )
    * }}}
    *
    * A cell is just the next child, so `Show` and `ForEach` inside a grid add and remove cells, and the cells after
    * them move along.
    */
  def Grid(
    columns: Int,
    spacing: Int = 0,
    padding: Int = 0
  )(
    children: Element*
  ): Element = {
    require(columns >= 1, s"a Grid needs at least one column, not $columns")
    Widget(
      WidgetKind.Grid,
      Seq(Static(Prop.Columns(columns)), Static(Prop.Spacing(spacing)), Static(Prop.Padding(padding))),
      children
    )
  }

  /** Children left to right (right to left under an RTL locale), `spacing` apart and inset by `padding`. A child with
    * `.grow` takes the width the others leave.
    *
    * With `wrap`, children that don't fit go on to another line, `spacing` below. That suits buttons and tags, which at
    * a large text size would otherwise be squeezed or cut. Each child keeps its own width there, so `.grow` does
    * nothing.
    */
  def Row(
    spacing: Int = 0,
    padding: Int = 0,
    wrap:    Boolean = false
  )(
    children: Element*
  ): Element =
    Widget(
      if wrap then WidgetKind.WrapRow else WidgetKind.Row,
      Seq(Static(Prop.Spacing(spacing)), Static(Prop.Padding(padding))),
      children
    )

  /** Children drawn over one another, in order, so the last is on top.
    *
    * Each child keeps its natural size, and the stack is as large as the largest of them. `horizontal` and `vertical`
    * place the smaller ones: `ZStack(Alignment.End, Alignment.Start)(picture, badge)` puts the badge in the top
    * trailing corner of the picture, in either layout direction.
    */
  def ZStack(
    horizontal: Alignment = Alignment.Center,
    vertical:   Alignment = Alignment.Center
  )(
    children: Element*
  ): Element =
    Widget(
      WidgetKind.ZStack,
      Seq(Static(Prop.StackAlignment(horizontal, vertical))),
      children
    )

  /** Re-render `view` whenever `signal` changes.
    *
    * `Show` keys on a boolean, so it mounts and unmounts. This keys on the value itself, which is what an `RemoteData`
    * match needs: Loading -> Done is a different subtree, not a visibility change.
    */
  def Switch[A](signal: Signal[A])(view: A => Element): Element =
    Element.ForEach[A, A](signal.map(Seq(_)), identity, s => view(s.now))

  /** Show `body` only while `when` is true. */
  def Show(when: Signal[Boolean])(body: => Element): Element = Element.Show(when, () => body)

  /** Render one element per item, identified by `key`.
    *
    * `body` receives a `Signal[A]` so a row updates in place when its item's data changes.
    */
  def ForEach[A, K](
    items: Signal[Seq[A]],
    key:   A => K
  )(
    body: Signal[A] => Element
  ): Element = Element.ForEach(items, key, body)

  /** As [[ForEach]], but asks the renderer to materialise only the visible rows.
    *
    * Use it when the list can be long. On a renderer without a virtualising container it behaves exactly like
    * `ForEach`.
    *
    * `section` divides the list under headings, drawn the platform's own way: a heading appears wherever its text
    * differs from the item before. The list is shown in the order given, so sort it by section first. Items whose
    * section is blank are under no heading.
    *
    * {{{
    * LazyColumn(meals, (m: Meal) => m.id, section = (m: Meal) => m.day)(meal => Label(meal.map(_.name)))
    * }}}
    *
    * `refresh` lets the list be reloaded by hand: see [[Refresh]].
    *
    * `swipe` says what can be done to a row. On a phone the row is swiped aside to uncover it; on a computer it is in
    * the row's right-click menu, and on Android in its long-press menu too, after whatever `contextMenu` the row has.
    * The first action is the one nearest the edge.
    *
    * {{{
    * LazyColumn(meals, _.id, swipe = meal => Seq(SwipeAction("Delete", destructive = true)(model.delete(meal))))(row)
    * }}}
    */
  def LazyColumn[A, K](
    items:   Signal[Seq[A]],
    key:     A => K,
    section: A => String = (_: A) => "",
    refresh: Refresh = Refresh.none,
    swipe:   A => Seq[SwipeAction] = noSwipe
  )(
    body: Signal[A] => Element
  ): Element =
    Element.LazyColumn(
      items,
      key,
      body,
      attrs = refresh.request.toList
        .flatMap(f => Seq(Static(Prop.OnRefresh(f, refresh.title)), Reactive(refresh.refreshing, Prop.Refreshing(_)))),
      section = section,
      swipe = Option.when(swipe ne noSwipe)(swipe)
    )

  /** The default for `swipe`, told apart by identity: a list without actions gets no menus. */
  private val noSwipe: Any => Seq[SwipeAction] = _ => Nil

  /** Group elements without introducing a widget. */
  def Fragment(children: Element*): Element = Element.Fragment(children)

  /** Apply a theme to one subtree, leaving the rest of the app alone.
    *
    * {{{
    * Provide(Theme.platform.withColor(ColorRole.Accent, Rgb(0xB0, 0x30, 0x30))) {
    *   Column()(Button("Delete")(model.delete()))
    * }
    * }}}
    *
    * Nests: an inner `Provide` wins inside its own subtree and nowhere else. The theme is whole, not merged with the
    * outer one — `Theme.platform.withColor(...)` to start from the platform, or `Theme.active.withColor(...)` to extend
    * what is already in scope.
    */
  def Provide(theme: Theme)(child: => Element): Element =
    // By-name, and built here under the theme. Roles resolve to colours as an element is
    // *constructed*, so a by-value parameter would be evaluated by the caller before this
    // function ran — outside the scope it is meant to be inside. The static cases failed
    // exactly that way while the region cases passed, which is a strange enough inversion
    // to be worth remembering.
    Element.Provide(theme, Theme.withActive(theme)(child))

  /** Nothing. Useful as the `else` of a `Show`-like conditional. */
  val Empty: Element = Element.Fragment(Nil)

  /** Modifiers.
    *
    * Extension methods that add a property to an already-built element, so a row can be made tappable or made to grow
    * without every constructor growing another parameter. `§7.3` left the choice between modifiers and named parameters
    * open; both are here — named parameters for what a widget always has, modifiers for what any widget might.
    */
  extension (element: Element) {

    /** Make any element respond to a tap, not just a `Button`.
      *
      * This is what a list row needs: a tappable container, with the platform's own press feedback, rather than a
      * button pretending to be a row. For a container, a `Label` or an `Image`, a screen reader is told it is a button,
      * called by the text in it, and on a desktop the keyboard reaches it. A control, such as a field or a slider,
      * keeps its own role and keys.
      */
    def onTap(handler: => Unit): Element = withAttr(Static(Prop.OnTap(() => handler)))

    /** Absorb spare space along the parent's main axis. */
    def grow: Element = withAttr(Static(Prop.Grow(true)))

    /** Attach a context menu, opened by whatever gesture the platform uses for one.
      *
      * {{{
      * Row()(Label(item.title)).contextMenu(
      *   MenuItem("Rename")(model.rename(item.id)),
      *   MenuItem("Delete")(model.delete(item.id))
      * )
      * }}}
      */
    def contextMenu(items: MenuItem*): Element = withAttr(Static(Prop.ContextMenu(items)))

    def padding(dp: Int): Element = withAttr(Static(Prop.Padding(dp)))

    /** What a screen reader announces for this element, and its tooltip where the platform has them.
      *
      * Give one to every control that has no text of its own: a switch, a slider, a picker, a progress bar. A text
      * field without one is announced by its placeholder. An empty one on an `Image` says that it is decoration, and a
      * screen reader passes over it. `TestScreen.unnamed` finds what was forgotten.
      */
    def accessibleLabel(text: String): Element = withAttr(Static(Prop.AccessibleLabel(text)))

    /** Make this `Label` a heading, which people using a screen reader jump between to find their way round a screen.
      * It looks no different. A `Label` in the `Title` style is one already.
      *
      * {{{
      * Label("Ingredients", style = TextRole.Caption).heading
      * }}}
      */
    def heading: Element =
      element match {
        case w: Widget if w.kind == WidgetKind.Label => w.withAttr(Static(Prop.Heading))
        case p: Provide                              => p.copy(child = p.child.heading)
        case _ =>
          throw new IllegalArgumentException(
            "only a Label can be a heading: put it on the Label that says what follows"
          )
      }

    /** Turn a control off while `value`, which may be a signal, is false. For a control: a field, a check box, a
      * slider, a picker. What it does to a container differs between platforms, so turn off the controls inside
      * instead.
      */
    def enabled(value: Boolean | Signal[Boolean]): Element = withAttr(enabledAttr(value))

    /** Run `handler` when Return, or the on-screen keyboard's action key, is pressed in this text field. On a phone the
      * keyboard goes away as well, unless the handler gives another field the focus.
      */
    def onSubmit(handler: => Unit): Element = withAttr(Static(Prop.OnSubmit(() => handler)))

    /** Tie this text field's focus to `value`: the field takes the keyboard when it becomes true, and gives it up when
      * it becomes false. `onChange` hears every change, the user's taps and the app's own.
      *
      * One signal for a whole form says which field has the focus. A field that loses it clears the signal only if it
      * still names that field, since the next one may have been named already:
      *
      * {{{
      * val focus = Var(Option.empty[Field])
      * def holds(f: Field)(on: Boolean): Unit =
      *   if on then focus.set(Some(f)) else if focus.now.contains(f) then focus.set(None)
      *
      * TextField(name)(name.set).focused(focus.map(_.contains(Field.Name)))(holds(Field.Name))
      *   .onSubmit(focus.set(Some(Field.Email)))
      * TextField(email)(email.set).focused(focus.map(_.contains(Field.Email)))(holds(Field.Email))
      * }}}
      */
    def focused(value: Signal[Boolean])(onChange: Boolean => Unit): Element =
      withAttr(Static(Prop.OnFocusChange(onChange))).withAttr(Reactive(value, Prop.Focused(_)))

    /** Open `url` when this element is activated, with whatever the platform opens URLs with.
      *
      * Behaviour only on anything but a `Button`: a row that opens a page keeps looking like a row. For text that looks
      * like a link, use [[dsl.Link]].
      */
    def link(url: String): Element = withAttr(Static(Prop.OpenUrl(url)))

    /** Keep this widget's content clear of the system's chrome — a notch, a status bar, a home indicator.
      *
      * {{{
      * Column()(…).safeArea()                   // every edge, the usual case
      * Column()(…).safeArea(Edge.Top)           // only the top; content runs under the
      *                                          // home indicator, which is often wanted
      * }}}
      *
      * A no-op on GTK, where a window's safe area is the whole window. That is the right answer for a desktop rather
      * than a gap — see `Prop.SafeArea`.
      */
    def safeArea(edges: Edge*): Element =
      withAttr(Static(Prop.SafeArea(if edges.isEmpty then Edge.all else edges.toSet)))

    /** A modifier lands on the element's own widget. `Provide` passes it to its child, and a `LazyColumn` to its
      * container. `Show`, `ForEach` and `Fragment` have no widget to carry one — they used to swallow it, so
      * `Show(..).padding(8)` compiled and did nothing (review 2026-10-20, P1-4) — and now say so where it is written.
      */
    private[thicket] def withAttr(attr: Attr): Element =
      element match {
        case w: Widget           => w.copy(attrs = w.attrs :+ attr)
        case l: LazyColumn[?, ?] => l.copy(attrs = l.attrs :+ attr)
        case p: Provide          => p.copy(child = p.child.withAttr(attr))
        case other @ (_: Show | _: ForEach[?, ?] | _: Fragment) =>
          throw new IllegalArgumentException(
            s"${other.getClass.getSimpleName} has no widget of its own to carry ${attr match {
                case Attr.Static(p)      => p.productPrefix
                case Attr.Reactive(_, _) => "a reactive property"
              }}; " +
              "apply it to a widget inside, or wrap it in a Column or Row"
          )
      }

  }

}
