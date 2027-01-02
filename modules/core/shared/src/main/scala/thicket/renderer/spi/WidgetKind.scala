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

import thicket.renderer.*

/** The widget vocabulary a renderer must understand. Deliberately small for v0; every addition costs work in every
  * renderer, so the list grows only with evidence.
  */
enum WidgetKind {

  case Column, Row, Label, Button

  /** Single-line text input. The first widget whose data flows *back* to the app. */
  case TextField

  /** A boolean toggle. */
  case Checkbox

  /** A scrolling viewport around exactly one child. Unlike Column/Row it does not hold a list, which the reconciler has
    * to respect: inserting a second child replaces the first.
    *
    * Scrolls vertically unless created with [[Prop.Axis]]. A horizontal one is the answer to `Row` overflow: `Row`
    * itself clips, and every toolkit here has a scroller but only some have a wrapping box.
    */
  case Scroll

  /** A hairline rule between items, drawn by the platform at the platform's own weight and colour.
    */
  case Divider

  /** A picture. */
  case Image

  /** A boolean control shown as a sliding switch rather than a box with a tick.
    *
    * The same state as [[Checkbox]] and the same props — [[Prop.Checked]] and [[Prop.OnCheckedChange]] — deliberately a
    * separate kind rather than a style flag, because the platforms disagree about which one a given setting *is*: a
    * `GtkSwitch` is not a themed `GtkCheckButton`, and `UISwitch` is a different class from a checkbox AppKit has and
    * iOS does not. An app that picks one is making a platform-idiom choice, and the framework should not silently make
    * it for them.
    */
  case Toggle

  /** Blank, flexible space. Has no appearance of its own; its whole purpose is to take up the room its siblings do not,
    * which it does through [[Prop.Grow]].
    *
    * A `Row` with a `Spacer` between two children pushes them to the edges. This is how every toolkit here expects that
    * to be expressed, and it is why `Spacer` is a widget rather than an alignment prop on the parent.
    */
  case Spacer

  /** Determinate or indeterminate progress, per [[Prop.Progress]]. */
  case ProgressBar

  /** A continuous value chosen by dragging, within [[Prop.Range]]. */
  case Slider

  /** Single-line text input that does not show what it holds.
    *
    * A separate kind rather than a flag on [[TextField]] because AppKit makes it one: `NSSecureTextField` is a
    * different class, and a renderer whose widget is chosen at `create` cannot switch later. GTK could have done it
    * with a property and Android with an input type, but a kind that two renderers must have anyway is cheaper than a
    * prop that two renderers must refuse to honour.
    */
  case SecureField

  /** Text input of several lines, where Return makes a new one. As tall as [[Prop.Lines]] says; longer text scrolls
    * inside it.
    *
    * A kind of its own because every toolkit but Android has a class of its own for it: `GtkTextView`, `NSTextView`,
    * `UITextView`. It takes what a [[TextField]] takes, except [[Prop.OnSubmit]].
    */
  case TextArea

  /** A modal alert: a title, a message, and one or more choices.
    *
    * **Presented while it is mounted**, not inserted into the tree. `Show(confirming)(Alert(...))` is how it opens and
    * closes, which is the same mechanism [[ActivityIndicator]] uses and the same one the reconciler already provides —
    * rather than a second, imperative way to say the same thing.
    *
    * It has no children. Every toolkit here takes its buttons as *data* — an array of labels returning an index
    * (`gtk_alert_dialog_set_buttons`), or a label plus a callback (`AlertDialog.Builder.setButton`,
    * `NSAlert.addButton`, `UIAlertAction`) — so representing them as child widgets would mean every renderer creating
    * widgets it then had to throw away. They travel in [[Prop.Actions]] instead.
    */
  case Alert

  /** A modal sheet: an element subtree presented over the app.
    *
    * Like [[Alert]] it is [[presented]] rather than inserted, and like every container it holds children — which is the
    * point of building it second. `Alert` could have been special-cased; a presented kind that is *also* a container is
    * what shows the `present`/`dismiss` seam generalises, because the children mount into its handle by the ordinary
    * path and only the attachment differs.
    */
  case Sheet

  /** A spinner: work is happening and its extent is unknown.
    *
    * It has no "running" prop. It spins while it is mounted, which makes `Show(loading)` the way to stop it — the same
    * mechanism as any other conditional subtree, rather than a second way to express the same thing.
    */
  case ActivityIndicator

  /** A choice from a fixed list: `GtkDropDown`, `Spinner`, `NSPopUpButton`, a menu-backed `UIButton`. Every toolkit has
    * one, so unlike `Radio` and `SegmentedControl` it passes §12.2a — the platforms differ in how the list is shown,
    * which is exactly what a native renderer is supposed to decide.
    */
  case Picker

  /** Children drawn over one another, later ones on top: `GtkOverlay`, `FrameLayout`, a plain `NSView` / `UIView`.
    *
    * Named for the z-axis on purpose. "Stack" already means three other things here — `NSStackView` and `UIStackView`
    * are what `Column` and `Row` *are*, and a `GtkStack` shows one child at a time — so a widget called `Stack` would
    * be misread by exactly the people who know the toolkits best.
    *
    * Each child keeps its natural size and is placed by [[Prop.StackAlignment]]; the stack is as large as its largest
    * child. [[Prop.Grow]] means nothing here, because a stack has no main axis to grow along.
    */
  case ZStack

  /** One choice from a few, every option visible at once: `NSSegmentedControl` / `UISegmentedControl`.
    *
    * **The one §12.2a exception, by the project owner's decision on #50.** Only the two Apple platforms have a native
    * one. It is built anyway, with each of the other two given its own closest construction rather than an imitation of
    * Apple's: on GTK a `linked` box of grouped toggle buttons, which is how GNOME apps drew this before
    * `AdwToggleGroup` existed; on Android a horizontal `RadioGroup`, the framework's one-of-a-few control.
    *
    * The same three props as [[Picker]] — [[Prop.Options]], [[Prop.Selected]] as an index, [[Prop.OnSelect]] — because
    * it is the same choice drawn differently: which of the two an app picks is about how many options there are and
    * whether they should all be on screen, not about what is being chosen.
    */
  case SegmentedControl

  /** A calendar date, chosen with the platform's own date chooser: a `.compact` `UIDatePicker`, a text-field
    * `NSDatePicker`, a `GtkMenuButton` that opens a `GtkCalendar`, a button that opens Android's `DatePickerDialog`.
    *
    * All four are the *compact* idiom — a control showing the date, which opens a calendar — rather than an inline
    * calendar, because that is what each platform puts in a form. The value is a [[CalendarDate]]: a day, with no time
    * and no time zone, so nothing can move it by a day on the way through.
    */
  case DatePicker

  /** Children in rows and columns: `GtkGrid`, `GridLayout`, `NSGridView`, and on UIKit a grid built from constraints.
    *
    * **A §12.2a exception**, by the project owner's decision on #60: UIKit has no grid view. The other three do, so it
    * is built, and UIKit's is a construction rather than an imitation of one of the others.
    *
    * Children flow into [[Prop.Columns]] columns, row by row, in child order; each column is as wide as its widest cell
    * and each row as tall as its tallest — what a label/value form needs, and what the three native grids do by
    * default. [[Prop.Spacing]] is the gap between cells on both axes. Spans and explicit placement are deliberately
    * absent until an app needs them.
    */
  case Grid

  /** A `Row` that goes on to another line where its children do not fit.
    *
    * **A §12.2a exception:** no platform has one on every version this project supports, so each renderer lays it out
    * itself. Each child is as wide as it likes, up to the whole line, and is centred in its line's height. Lines fill
    * in the reading direction, from the top, [[Prop.Spacing]] apart, as the children on them are. [[Prop.Grow]] on a
    * child is ignored.
    */
  case WrapRow

  /** A button that shows only an icon: a `GtkButton` with an icon name, an `ImageButton`, an `NSButton` / `UIButton`
    * with an image.
    *
    * A kind rather than a `Button` with an icon prop because Android's icon-only button is a different class
    * (`ImageButton`), the same reason `SecureField` is a kind. It has no visible text, so [[Prop.AccessibleLabel]] is
    * not optional: the DSL requires it, and every renderer also shows it as the platform's tooltip.
    */
  case IconButton

  /** Top-level sections the user switches between, each kept alive: `AdwViewStack` with an `AdwViewSwitcherBar`,
    * `UITabBarController`, `NSTabViewController`, and on Android a bottom bar built from framework views.
    *
    * **A §12.2a exception** (#61, the project owner's decision): every tab control in Android's framework is deprecated
    * (`TabHost`, `TabWidget`, `ActionBar.Tab`) and the modern one is Material's, which this project does not depend on,
    * so Android's is a construction. Its children are [[Tab]]s, in order; which one shows is [[Prop.Selected]], an
    * index as for `Picker`, and the user's choice is [[Prop.OnSelect]]. Every tab stays mounted, so switching away and
    * back keeps a tab's scroll position and its state, as the native containers all do.
    *
    * Inserting or removing tabs keeps the user on the tab they are looking at. If that changes its index — a tab added
    * before it, or the visible tab itself removed — the new index is reported through `OnSelect`, so an app that writes
    * the selection back stays true without doing anything.
    */
  case TabView

  /** One page of a [[TabView]]: its title ([[Prop.Text]]), its icon ([[Prop.Glyph]]) and exactly one child, its content
    * — inserting a second replaces the first, as for `Scroll`.
    */
  case Tab

  /** One choice from a short list, every option shown with a radio mark: [[Prop.Options]], [[Prop.Selected]] (an index,
    * `-1` for none) and [[Prop.OnSelect]], as for [[Picker]].
    *
    * **A §12.2a exception** (`docs/12`, the owner's decision 2026-11-03). GTK groups `GtkCheckButton`s, Android has its
    * `RadioGroup` container, AppKit radio `NSButton`s; **UIKit has no radio control**, so iOS shows its idiom for one
    * choice of several, a list with a checkmark on the chosen row, as Settings does. A group, not a prop on each
    * button: Android's mutual exclusion is structural, and a group is the one shape every platform can take.
    */
  case RadioGroup

  /** A number changed a step at a time with − and +: [[Prop.Value]], [[Prop.Range]], [[Prop.Step]] and
    * [[Prop.OnValueChange]], as a [[Slider]] has without the step.
    *
    * **A §12.2a exception** (`docs/12`, the owner's decision 2026-11-03): `GtkSpinButton`, `NSStepper` and `UIStepper`;
    * **Android has none** (`NumberPicker` is a scrolling wheel, a different control), so its stepper is built from
    * framework views: a − button, the value, a + button.
    */
  case Stepper

  /** A view the platform's own code makes, which no other kind describes: a camera preview, later a map or a web view
    * (`docs/17` §17.3, the owner's decision 2026-11-01). The view is [[Prop.View]]: a [[PlatformView]] that the
    * renderer asks for its native widget, so the renderer itself knows nothing of cameras and an app links a camera
    * stack only when it shows one. Laid out like any leaf, released with its owner.
    *
    * A renderer handles this kind once, generically, inside a container of its own (a `GtkBox`, a `FrameLayout`), so a
    * changed view replaces the child and nothing else. A `PlatformView` that has nothing for this renderer shows a
    * label saying so, as a service's `Unavailable` does, rather than nothing.
    */
  case Platform

  /** Whether this kind is *presented over* the app rather than placed in the tree.
    *
    * A framework-level fact rather than a per-renderer one: an alert is not a child of anything on any of the four
    * toolkits. GTK says so in its types — `GtkAlertDialog` is a `GObject`, not a `GtkWidget`, so it could not be
    * inserted even if we wanted to — and AppKit, UIKit and Android all present rather than attach.
    *
    * The reconciler reads this and calls [[Renderer.present]] / [[Renderer.dismiss]] instead of `insertAfter` /
    * `removeChild`. Without it every renderer would need the same special case in three methods, which is twelve places
    * to keep in step and twelve chances to forget.
    */
  def presented: Boolean =
    this match {
      case Alert | Sheet => true
      case _             => false
    }

}
