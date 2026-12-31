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

package thicket.renderer

/** Where a picture's data comes from.
  *
  * Deliberately only *local* data. The framework does not fetch, cache or retry: an app that needs an image over the
  * network already has an effect system for that, and `RemoteData[E, ImageSource]` composes with everything else —
  * loading and failure states become the same exhaustive match as any other async value. Building an HTTP client and a
  * cache eviction policy into a UI framework would duplicate what the app already has, and do it worse.
  */
enum ImageSource {

  case FromFile(path: String)

  /** The encoded picture. Not to be changed afterwards: a large one is read on another thread. */
  case FromBytes(data: Array[Byte])

}

object ImageSource {

  /** The largest encoded picture a renderer decodes at once, on the UI thread: an icon or a logo, which is then there
    * from the first frame. A larger one is decoded on another thread and shown when it is ready; until then the widget
    * keeps the picture it had. Only the last picture set is ever shown.
    */
  private[thicket] val decodedAtOnce: Int = 64 * 1024

}

/** How a picture fills the space it is given. */
enum ContentFit {

  case Contain, Cover, Fill

}

/** The keyboard a text field brings up on a phone. It is not a check on the text: Android also refuses other characters
  * as they are typed for the number keyboards, iOS takes whatever is pasted, and a desktop has no such keyboard. The
  * app checks the text.
  */
enum Keyboard {

  /** The platform's ordinary keyboard. */
  case Text

  /** Digits. */
  case Number

  /** Digits and a decimal separator, the user's own: a comma in much of the world. */
  case Decimal
  case Phone, Email, Url

}

/** What the on-screen keyboard capitalises by itself. */
enum Capitalization {

  /** The platform's habit for this kind of field; nothing for an address, a user name, a password or a code. */
  case Automatic
  case Off, Words, Sentences, Characters

}

/** What a text field holds, so that the platform can offer to fill it in: a saved password, a code from a message. */
enum ContentHint {

  case Username, Password, NewPassword, OneTimeCode
  case EmailAddress, PhoneNumber, PersonName, StreetAddress, PostalCode

}

/** The word on the on-screen keyboard's action key. It changes the word, not what the key does: that is
  * [[spi.Prop.OnSubmit]].
  */
enum SubmitLabel {

  case Automatic
  case Done, Go, Next, Search, Send

}

/** What a text field is for. The defaults are the platform's ordinary text field.
  *
  * {{{
  * TextField(email, input = TextInput.email)(email.set)
  * TextField(link, input = TextInput(keyboard = Keyboard.Url, submit = SubmitLabel.Go))(link.set)
  * }}}
  *
  * @param corrects
  *   whether the keyboard may correct, suggest and underline what is typed. Always off for the kinds of text where it
  *   can only do harm: see [[correctsText]]
  */
final case class TextInput(
  keyboard:       Keyboard = Keyboard.Text,
  capitalization: Capitalization = Capitalization.Automatic,
  corrects:       Boolean = true,
  content:        Option[ContentHint] = None,
  submit:         SubmitLabel = SubmitLabel.Automatic
) {

  /** An address, a user name, a password or a code: exact text, where a capital or a correction is a mistake. */
  def exact: Boolean =
    keyboard == Keyboard.Email || keyboard == Keyboard.Url || content.exists {
      case ContentHint.Username | ContentHint.Password | ContentHint.NewPassword | ContentHint.OneTimeCode |
          ContentHint.EmailAddress =>
        true
      case _ => false
    }

  /** [[capitalization]] with `Automatic` settled for [[exact]] text, for the renderers: the same on every platform. */
  def capitalizes: Capitalization =
    if capitalization == Capitalization.Automatic && exact then Capitalization.Off else capitalization

  /** [[corrects]], and not [[exact]] text. */
  def correctsText: Boolean = corrects && !exact

}

object TextInput {

  /** The platform's ordinary text field. */
  val default: TextInput = TextInput()

  /** An email address: its keyboard, nothing capitalised or corrected, filled in from the user's own. */
  val email: TextInput = TextInput(keyboard = Keyboard.Email, content = Some(ContentHint.EmailAddress))

  /** Text to be taken exactly as typed: nothing capitalised, nothing corrected. */
  val verbatim: TextInput = TextInput(capitalization = Capitalization.Off, corrects = false)

}

/** A native view from outside the renderers, for [[spi.WidgetKind.Platform]] (`docs/17` §17.3).
  *
  * Each renderer has its own extension of this trait that says how to make the native widget — a `GtkPlatformView`
  * makes a `GtkWidget*`, an `AndroidPlatformView` an Android `View` — and a module that provides a view (a camera
  * preview, say) implements the ones for the platforms it supports. A renderer given a view that does not extend its
  * own trait shows [[description]] and that it is not available there.
  */
trait PlatformView {

  /** What the view is, in a few words: shown where the platform has no such view, and read by tests. */
  def description: String

}

/** An icon, named for what it means rather than for how any one platform draws it (#61).
  *
  * Each curated name maps to the platform's own icon: a symbolic name from the GTK icon theme, an SF Symbol on Apple,
  * and on Android — which has no system icon set an app should use — bundled Material Symbols artwork, the set Android
  * apps actually show. The set is small on purpose: every entry is checked to exist on every platform, and adding one
  * is a change to all three mappings.
  *
  * [[Icon.Platform]] is the escape hatch for anything outside it, named per platform. On Android that name is a
  * drawable resource in the app's own package, since an app has resources even though this framework's jar cannot.
  */
enum Icon {

  case Add, Remove, Delete, Edit, Search, Settings, Share, Close
  case Back, Forward, Menu, More, Home, Person, Star, Check
  case Refresh, Info, Warning, Copy, Calendar, Mail, Send, Download

  case Platform(
    gtk:             String,
    sfSymbol:        String,
    androidDrawable: String
  )

}

object Icon {

  /** Every curated icon, for galleries and for the tests that check each one maps on every platform. */
  val curated: Seq[Icon] = Seq(
    Add,
    Remove,
    Delete,
    Edit,
    Search,
    Settings,
    Share,
    Close,
    Back,
    Forward,
    Menu,
    More,
    Home,
    Person,
    Star,
    Check,
    Refresh,
    Info,
    Warning,
    Copy,
    Calendar,
    Mail,
    Send,
    Download
  )

}

/** A day in the proleptic Gregorian calendar: no time, no time zone. `month` is 1–12 and `day` 1–31, as people write
  * them — the renderers convert, since Android's and GTK's months count from 0.
  *
  * Not `java.time.LocalDate`, which Scala Native does not have. Across the Apple boundary it travels as an **epoch
  * day** (days since 1970-01-01), and the shims read it at midnight UTC in a picker set to UTC: a whole day in any
  * calendar the user's locale shows, and never a different day because of where the device is.
  */
final case class CalendarDate(
  year:  Int,
  month: Int,
  day:   Int
) {

  require(month >= 1 && month <= 12, s"month $month is not 1-12")
  require(day >= 1 && day <= CalendarDate.daysIn(year, month), s"$year-$month has no day $day")

  /** Days since 1970-01-01, negative before it. Howard Hinnant's `days_from_civil`: exact for every Gregorian date, and
    * arithmetic only.
    */
  def toEpochDay: Int = {
    val y = if month <= 2 then year - 1 else year
    val era = (if y >= 0 then y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (if month > 2 then month - 3 else month + 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    era * 146097 + doe - 719468
  }

  override def toString: String = f"$year%04d-$month%02d-$day%02d"

}

object CalendarDate {

  /** The inverse of [[CalendarDate.toEpochDay]], Hinnant's `civil_from_days`. */
  def fromEpochDay(epochDay: Int): CalendarDate = {
    val z = epochDay + 719468
    val era = (if z >= 0 then z else z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if mp < 10 then mp + 3 else mp - 9
    CalendarDate(yoe + era * 400 + (if m <= 2 then 1 else 0), m, d)
  }

  def isLeap(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

  def daysIn(
    year:  Int,
    month: Int
  ): Int =
    month match {
      case 2              => if isLeap(year) then 29 else 28
      case 4 | 6 | 9 | 11 => 30
      case _              => 31
    }

}

enum Emphasis {

  case Normal, Secondary

}

enum TextRole {

  case Title, Body, Caption

}

/** An edge of the screen, for [[spi.Prop.SafeArea]].
  *
  * `Leading`/`Trailing` rather than left/right: both Apple platforms and Android lay out right-to-left under an RTL
  * locale, and a safe area pinned to "left" is wrong in Arabic on exactly the hardware that has a notch.
  */
enum Edge {

  case Top, Bottom, Leading, Trailing

}

object Edge {

  /** Every edge — the common case, and what `.safeArea` means with no arguments. */
  val all: Set[Edge] = Edge.values.toSet

}

enum Alignment {

  case Start, Center, End

}

enum Orientation {

  case Vertical, Horizontal

}

/** One entry in a [[spi.Prop.ContextMenu]].
  *
  * By-name body, re-evaluated per invocation, like `Button` and `AlertAction`.
  */
final case class MenuItem(
  label:   String,
  enabled: Boolean = true
)(
  body: => Unit
) {

  def onSelect(): Unit = body

}

/** One choice in an [[spi.WidgetKind.Alert]].
  *
  * `destructive` and `cancel` are *roles*, not styling: every platform draws them differently and puts them in a
  * different position — iOS red and last, AppKit leftmost — and an app that hard-codes a colour gets it wrong on three
  * of four.
  */
final case class AlertAction(
  label:       String,
  destructive: Boolean = false,
  cancel:      Boolean = false
)(
  body: => Unit
) {

  /** By-name, and re-evaluated per call, so `AlertAction("Delete")(model.delete())` reads the same as
    * `Button("Delete")(model.delete())` rather than making the caller write a thunk the rest of the DSL never asks for.
    */
  def onSelect(): Unit = body

}

/** Something to do to one row of a [[thicket.core.dsl.LazyColumn]], uncovered by swiping the row aside.
  *
  * `destructive` is a role, as in [[AlertAction]]: the platform draws it as the dangerous one.
  */
final case class SwipeAction(
  title:       String,
  destructive: Boolean = false
)(
  body: => Unit
) {

  def onSelect(): Unit = body

}
