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

import thicket.core.Rgb
import thicket.renderer.*

/** A property change. An enum rather than `Map[String, Any]` so the compiler checks that each renderer handles every
  * case — one of the reasons for doing this in Scala at all.
  */
enum Prop {

  case Text(value: String)
  case OnTap(handler: () => Unit)
  case Spacing(dp: Int)
  case Padding(dp: Int)
  case Enabled(value: Boolean)

  /** A list can be reloaded by hand, with the platform's gesture or its keyboard shortcut. `title` is for a screen
    * reader's menu, where the platform doesn't have a name of its own for it.
    */
  case OnRefresh(
    handler: () => Unit,
    title:   String
  )

  /** The list is loading: the platform's own spinner shows. It hides only when this says so. */
  case Refreshing(value: Boolean)

  /** Greyed-out hint shown while a text field is empty. */
  case Placeholder(value: String)

  /** Fired as the user edits. The renderer must *not* fire this when the app pushes a new value in — that would be an
    * echo, and with a signal bound to it, a loop.
    */
  case OnTextChange(handler: String => Unit)

  /** What a text field is for: the keyboard it brings up, and what the platform may do to the text as it is typed. Sent
    * with every `TextField` and `SecureField`; a renderer uses what its platform has and ignores the rest.
    */
  case Input(value: TextInput)

  /** How many lines of text a `TextArea` is tall, in its own font. */
  case Lines(count: Int)

  /** Return was pressed in a text field, or the on-screen keyboard's action key. Not for a `TextArea`. */
  case OnSubmit(handler: () => Unit)

  /** Whether a text field should have the keyboard's focus. It arrives before the widget is on screen, where no toolkit
    * can focus it, so a renderer remembers `true` and takes the focus once the widget is shown. `false` takes the focus
    * away only from a field that has it.
    */
  case Focused(value: Boolean)

  /** A text field got the focus, or lost it, whoever moved it: the user, the app, or another field taking it. Unlike
    * [[OnTextChange]] the app's own change is reported too, because giving one field the focus takes it from another,
    * and the app has to hear that. A field that is removed while it has the focus does not report it.
    */
  case OnFocusChange(handler: Boolean => Unit)

  case Checked(value: Boolean)
  case OnCheckedChange(handler: Boolean => Unit)

  /** Type role, mapped to each platform's own type scale rather than to a pixel size. Asking for "17pt semibold" would
    * be exactly the cross-platform lowest-common- denominator this project exists to avoid.
    */
  case Style(role: TextRole)

  /** Whether this child should absorb spare space along its parent's main axis. */
  case Grow(value: Boolean)

  /** Horizontal alignment of a widget's own content. */
  case Align(value: Alignment)

  /** An explicit colour override for this widget's foreground, or `None` for the platform's own token.
    */
  case Tint(color: Option[Rgb])

  /** An explicit colour override for this widget's background, or `None`. */
  case Fill(color: Option[Rgb])

  case Picture(source: Option[ImageSource])
  case Fit(value: ContentFit)

  /** Which way a [[WidgetKind.Scroll]] scrolls. Default [[Orientation.Vertical]].
    *
    * **Read at `create`, not at `update`.** On Android the two directions are different widget classes (`ScrollView`
    * and `HorizontalScrollView`), so a renderer cannot honour a later change without replacing the widget. A renderer
    * may ignore this prop in `update`; the framework does not animate or toggle it.
    */
  case Axis(value: Orientation)

  /** How far along a [[WidgetKind.ProgressBar]] is.
    *
    * `Some(fraction)` for determinate, clamped to 0.0–1.0 by the renderer; **`None` means indeterminate** — the work is
    * happening and its extent is unknown. Every toolkit here distinguishes the two, and the distinction is visible: an
    * indeterminate bar animates and a determinate one at 0.0 does not, so collapsing them would make "nothing has
    * happened yet" and "we cannot say" look identical.
    */
  case Progress(value: Option[Double])

  /** Where a [[WidgetKind.Slider]] currently sits, in the units of its [[Range]].
    *
    * Not a fraction. An app choosing a volume between 0 and 11 should say 7, not 0.636, and a renderer whose control is
    * integral underneath (Android's `SeekBar`) is the one that converts — which is where the conversion belongs, since
    * only it knows its own resolution.
    */
  case Value(value: Double)

  /** A slider's bounds. Sent before [[Value]] by the framework, because a value outside the range is meaningless and
    * every toolkit clamps it silently.
    */
  case Range(
    min: Double,
    max: Double
  )

  case OnValueChange(handler: Double => Unit)

  /** How far one press of a [[WidgetKind.Stepper]]'s − or + moves its [[Value]]. */
  case Step(by: Double)

  /** The body text of an [[WidgetKind.Alert]]. [[Text]] is its title.
    *
    * Two fields rather than one because all four toolkits have two and style them differently — `message`/`detail` on
    * GTK, `messageText`/`informativeText` on AppKit — and collapsing them would throw away the platform's own
    * typography.
    */
  case Message(value: String)

  /** An alert's choices, in order. The first is conventionally the default.
    *
    * Data, not child widgets: see [[WidgetKind.Alert]].
    */
  case Actions(value: Seq[AlertAction])

  /** Dismissed without choosing — Escape, a tap outside, the system back gesture.
    *
    * Distinct from choosing a cancel button: a platform can dismiss an alert without the app offering that choice, and
    * an app that treats the two as the same will eventually be wrong about whether the user declined or simply looked
    * away.
    */
  case OnDismiss(handler: () => Unit)

  /** A context menu the widget *has*, shown by the platform's own gesture.
    *
    * A prop rather than a widget kind, because that is how all four toolkits model it: `NSView.menu`,
    * `UIContextMenuInteraction`, a `GtkPopover` parented to the widget, a `PopupMenu` anchored at the view. None of
    * them is a sibling you place; each is a property of something already on screen.
    *
    * Which gesture opens it is the platform's business and deliberately not the app's: secondary click on a desktop,
    * long press on a phone. An app that hard-coded "right-click" would be wrong on Android and an app that hard-coded
    * "long press" would be wrong on GTK.
    */
  case ContextMenu(items: Seq[MenuItem])

  /** How prominent text should be, relative to the platform's own foreground colours.
    *
    * Not a colour. There is deliberately no way to say "grey #767676": a theme that pushes its own palette at every
    * platform is how cross-platform apps come to look like none of them, and it breaks dark mode and accessibility
    * contrast settings that the platform would otherwise handle. Roles map onto each platform's own tokens.
    */
  case TextEmphasis(value: Emphasis)

  /** A `Picker`'s choices, in order. */
  case Options(values: Seq[String])

  /** Which choice is selected, as an index into [[Options]]. `-1` for none.
    *
    * An index rather than the string: two options may share a label, and every toolkit's selection API is index-based
    * underneath.
    */
  case Selected(index: Int)

  case OnSelect(handler: Int => Unit)

  /** The icon a widget shows. Named `Glyph` rather than `Icon` so that it does not shadow the [[thicket.renderer.Icon]]
    * type inside `Prop`.
    */
  case Glyph(icon: Icon)

  /** What a screen reader announces for this widget, and what the platform shows as its tooltip where it has one.
    *
    * Required for anything that shows no text of its own — an [[WidgetKind.IconButton]] — and available on any widget.
    * Blank on an [[WidgetKind.Image]] says that it is decoration, which a screen reader is to pass over.
    *
    * A text field without one is announced by its [[Placeholder]].
    */
  case AccessibleLabel(text: String)

  /** This [[WidgetKind.Label]] is a heading, which a screen reader can jump to. It looks no different.
    *
    * Create-only: GTK fixes what a widget is when it is first shown.
    */
  case Heading

  /** How many columns a [[WidgetKind.Grid]]'s children flow into. At least 1. */
  case Columns(count: Int)

  /** A [[WidgetKind.DatePicker]]'s date. */
  case DateValue(date: CalendarDate)

  /** The date the user chose. Not called for the app's own writes. */
  case OnDateChange(handler: CalendarDate => Unit)

  /** Activating this widget opens `url` with whatever the platform opens URLs with — the default browser, or the app
    * registered for the scheme.
    *
    * A **prop, not a widget**, by the project owner's decision on #50 and §12.2a's rule: Android and both Apple
    * platforms model a link as "a button that opens this URL", so it is a property of a view, the same conclusion
    * `ContextMenu` reached. `GtkLinkButton` is how GTK *draws* one, not the model.
    *
    * On a `Button` it also takes the platform's link styling — GTK's `link` class, which is all `GtkLinkButton` is, the
    * theme's link colour on Android, a borderless link-tinted button on Apple. On anything else it is only behaviour,
    * like [[OnTap]]: a row that opens a page does not turn blue. Any `OnTap` on the same widget still runs.
    *
    * The framework opens the URL and does not look at it. Whether `mailto:` or a custom scheme works is the platform's
    * answer, not ours.
    */
  case OpenUrl(url: String)

  /** Where a [[WidgetKind.ZStack]] places each child within itself, on both axes.
    *
    * On the *stack*, not per child: the largest child fills the stack whatever its alignment, so what this decides is
    * where the smaller ones sit — a badge in a corner, a spinner in the middle. `Start` and `End` follow the layout
    * direction, as everywhere else in the contract.
    */
  case StackAlignment(
    horizontal: Alignment,
    vertical:   Alignment
  )

  /** Keep this widget's content out from under the system's own chrome — a notch, a status bar, a home indicator, a
    * rounded corner.
    *
    * A **prop, not a widget**, which is §12.2a answered a fifth time. No toolkit models a safe area as something you
    * place: Apple exposes `safeAreaInsets` on a view, Android hands insets to a listener on a view, and **GTK4 has no
    * such concept at all**. All three that have it describe a property of a view, so that is what this is.
    *
    * GTK's answer is therefore no padding, and that is *correct* rather than a stub: a desktop window's safe area is
    * the whole window. The distinction matters — a `SegmentedControl` on GTK would have to be imitated, where zero
    * insets here is the right answer honestly arrived at.
    */
  case SafeArea(edges: Set[Edge])

  /** The view a [[WidgetKind.Platform]] shows. Changing it releases the old native view and makes the new one. */
  case View(view: PlatformView)

}
