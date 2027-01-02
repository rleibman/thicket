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

package example.gallery

import thicket.core.*
import thicket.core.dsl.*
import thicket.renderer.{
  AlertAction,
  Alignment,
  CalendarDate,
  Capitalization,
  ContentFit,
  ContentHint,
  Emphasis,
  Icon,
  ImageSource,
  Keyboard,
  MenuItem,
  Orientation,
  PlatformView,
  SubmitLabel,
  SwipeAction,
  TextInput,
  TextRole
}
import thicket.renderer.spi.{Reconciler, Renderer, Steps}
import example.gallery.buildinfo.BuildInfo
import thicket.effect.zio.{UiRuntime, asSignal}
import thicket.signals.{Owner, Signal, Var}
import _root_.zio.{Runtime, Unsafe, ZIO}

/** Every component the framework has, on one screen, on every platform.
  *
  * This is a **conformance surface**, not a showcase. The catalogue is the framework's main claim — "these widgets
  * exist and are native everywhere" — and the only way that claim stays honest is if one screen exercises all of it and
  * is built on each platform we support. A widget that renders on GTK and silently does nothing on Android is a failure
  * the unit tests cannot see, because `TestRenderer` answers for all of them.
  *
  * **If you add a component, add it here in the same change.** `docs/12-component-status.md` §12.10 says so too, and
  * that is deliberate repetition: this file is the one a newcomer reads and that doc is the one a reviewer checks.
  *
  * Kept free of platform types so it compiles for JVM (Android) and Native (GTK, AppKit, UIKit) alike. Nothing here may
  * import a renderer.
  */
object Gallery {

  /** Everything with state lives here, so the screen itself is a pure function of signals. */
  final class Model {

    val text:   Var[String] = Var("")
    val secret: Var[String] = Var("")
    // The Text input section: which of its fields has the focus, what they hold, and whether they are on.
    val focus:    Var[Option[String]] = Var(None)
    val person:   Var[String] = Var("")
    val email:    Var[String] = Var("")
    val code:     Var[String] = Var("")
    val sent:     Var[Int] = Var(0)
    val note:     Var[String] = Var("")
    val large:    Var[Option[Array[Byte]]] = Var(None)
    val inputsOn: Var[Boolean] = Var(true)

    /** A field got the focus or lost it. One that lost it clears [[focus]] only if it is still the one named. */
    def holds(field: String)(on: Boolean): Unit =
      if on then focus.set(Some(field)) else if focus.now.contains(field) then focus.set(None)

    val checked: Var[Boolean] = Var(false)
    val toggled: Var[Boolean] = Var(true)
    val volume:  Var[Double] = Var(4.0)
    val picked:  Var[Int] = Var(1)
    val produce: Var[Seq[String]] = Var(Gallery.fruit)
    // How many choices the picker has reported: one the user did not make shows up here.
    val reports:   Var[Int] = Var(0)
    val span:      Var[Int] = Var(1)
    val due:       Var[CalendarDate] = Var(Gallery.firstDue)
    val linkTaps:  Var[Int] = Var(0)
    val labelTaps: Var[Int] = Var(0)
    val rowTaps:   Var[Int] = Var(0)
    // Swaps the horizontal Scroll's child for a taller one: its height has to follow (#76).
    val tallCols:  Var[Boolean] = Var(false)
    val gridExtra: Var[Boolean] = Var(false)

    /** The wrapping Row: the meal last pressed, and whether one more is in the middle. */
    val meal:      Var[String] = Var("")
    val moreMeals: Var[Boolean] = Var(false)

    /** Whether the Sections list's first book says who has it. */
    val borrowed: Var[Boolean] = Var(false)
    val lastIcon: Var[String] = Var("")
    // Not 0: the platform shows the first tab by default, so starting anywhere else is what
    // proves the app's initial selection reaches it (#70 review: GTK dropped it).
    val tab:      Var[Int] = Var(1)
    val extraTab: Var[Boolean] = Var(false)
    val busy:     Var[Boolean] = Var(false)
    val sheet:    Var[Boolean] = Var(false)
    val alerting: Var[Boolean] = Var(false)
    val size:     Var[Int] = Var(1)
    val count:    Var[Double] = Var(2.0)
    val amount:   Var[Double] = Var(1.5)
    // Which native label the Platform section shows: each new number is a new view, so the old one is released.
    val nativeView: Var[Int] = Var(1)

    /** The big list's data. A `Var`, not a constant: a list whose data never changes cannot show that a renderer
      * re-binds the rows it is showing when it does (review 2026-10-20, P1-3).
      */
    val bigRows: Var[Vector[Row_]] = Var(Vector.tabulate(10000)(i => Row_(i, s"Row $i")))

    /** A list under headings: one book on no shelf, then three on each of forty. */
    val books: Var[Vector[Book]] =
      Var(Book(0, "Loose book", "") +: Vector.tabulate(120)(i => Book(i + 1, s"Book ${i + 1}", s"Shelf ${i / 3 + 1}")))

    /** Whether the Sections list is loading, and what loads: a moment later there is one more book on no shelf. */
    val fetching: Var[Boolean] = Var(false)
    private var arrivals = 0

    def fetch(): Unit = {
      fetching.set(true)
      val wait = ZIO.sleep(_root_.zio.Duration.fromMillis(600)) *> ZIO.succeed(UiThread.run { () =>
        arrivals += 1
        books.set(Book(-arrivals, s"New book $arrivals", "") +: books.now)
        fetching.set(false)
      })
      Unsafe.unsafe { u =>
        given Unsafe = u
        val _ = Runtime.default.unsafe.fork(wait)
      }
    }

    /** What the first heading says, and what happens to the books under it. */
    def firstShelf: String = books.now.map(_.shelf).find(_.nonEmpty).getOrElse("")

    /** Rows for `ForEach`, so keyed reconciliation is exercised rather than described. */
    val rows: Var[Seq[Row_]] = Var(Seq(Row_(1, "First"), Row_(2, "Second"), Row_(3, "Third")))

    /** Determinate progress, derived rather than stored — the common real shape. */
    val progress: Signal[Option[Double]] = volume.map(v => Some(v / 11.0))

    private var nextId = 4

    def add(): Unit = {
      rows.set(rows.now :+ Row_(nextId, s"Row $nextId"))
      nextId += 1
    }

    def remove(id: Int): Unit = rows.set(rows.now.filterNot(_.id == id))

    def rotate(): Unit =
      rows.now match {
        case Seq()        => ()
        case head +: rest => rows.set(rest :+ head)
      }

  }

  /** What a screen reader calls the SecureField. */
  val secretName: String = "The secret passphrase"

  /** On the object so the self-tests can name it. */
  val inputSection: String = "Text input — what a field is for, Return, and the focus"

  /** The large picture's size. */
  val largePicture: (Int, Int) = (2000, 1500)

  /** A picture that takes a while to decode, made here rather than shipped: a 24-bit BMP, the simplest format every
    * platform reads, 9 MB of it.
    */
  def largeBmp(): Array[Byte] = {
    val (w, h) = largePicture
    val stride = (w * 3 + 3) / 4 * 4
    val out = java.nio.ByteBuffer.allocate(54 + stride * h).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    out.put('B'.toByte).put('M'.toByte).putInt(out.capacity).putInt(0).putInt(54)
    out.putInt(40).putInt(w).putInt(h).putShort(1).putShort(24).putInt(0).putInt(stride * h)
    out.putInt(2835).putInt(2835).putInt(0).putInt(0)
    val data = out.array
    var y = 0
    while y < h do {
      var x = 0
      while x < w do {
        val at = 54 + y * stride + x * 3
        data(at) = (x * 255 / w).toByte
        data(at + 1) = (y * 255 / h).toByte
        data(at + 2) = ((x ^ y) & 0xff).toByte
        x += 1
      }
      y += 1
    }
    data
  }

  /** One line on a desktop; more on a phone when the user has chosen large text. */
  val longTitle: String = "A button whose title is long enough to need a second line"

  val wrapSection: String = "Row that wraps — what does not fit goes on to another line"
  val meals:       Seq[String] =
    Seq("Breakfast", "Second breakfast", "Elevenses", "Lunch", "Afternoon tea", "Dinner", "Supper")
  val lateMeal: String = "Brunch"

  /** What the first of `looseTags` says once it is known who has the book: long enough to need more room. */
  val borrowedTag: String = "borrowed by someone who has not said when it comes back"

  /** Under the Sections list's first book, in a Row that wraps. */
  val looseTags: Seq[String] =
    Seq("borrowed", "signed by the author", "first edition", "out of print", "a gift", "illustrated")

  /** What is wrong with a wrapping Row as a platform laid it out, if anything: every line starts at its start, holds
    * all that fits and no more, has `gap` between its children, and is centred on one height; the lines are `gap`
    * apart.
    *
    * @param children
    *   x, y, width and height of each, in the Row
    * @param slack
    *   how far off a place may be, for rounding
    */
  def wrapProblem(
    children: Seq[(Double, Double, Double, Double)],
    width:    Double,
    height:   Double,
    gap:      Double,
    slack:    Double,
    rtl:      Boolean
  ): Option[String] = {
    final case class Box(
      x:    Double,
      y:    Double,
      w:    Double,
      tall: Double
    ) {

      def end:    Double = x + w
      def middle: Double = y + tall / 2
      def bottom: Double = y + tall

    }
    def near(
      a: Double,
      b: Double
    ) = math.abs(a - b) <= slack
    val boxes = children.map(
      (
        x,
        y,
        w,
        h
      ) => Box(if rtl then width - x - w else x, y, w, h)
    )
    val lines = boxes.foldLeft(Vector.empty[Vector[Box]]) {
      (
        done,
        b
      ) =>
        done.lastOption match {
          case Some(line) if b.x > line.last.x => done.init :+ (line :+ b)
          case _                               => done :+ Vector(b)
        }
    }
    val pairs = lines.zip(lines.drop(1))
    Seq(
      "fewer than two lines"               -> (lines.length >= 2),
      "a line does not start at its start" -> lines.forall(l => near(l.head.x, 0)),
      "something is past the end"          -> boxes.forall(_.end <= width + slack),
      "the gaps in a line"                 -> lines.forall(l =>
        l.zip(l.drop(1)).forall(
            (
              a,
              b
            ) => near(b.x, a.end + gap)
          )
      ),
      "a line is not on one middle" -> lines.forall(l => l.forall(b => near(b.middle, l.head.middle))),
      "the gaps between lines"      -> pairs.forall(
        (
          a,
          b
        ) => near(b.map(_.y).min, a.map(_.bottom).max + gap)
      ),
      "a line ends too soon" -> pairs.forall(
        (
          a,
          b
        ) => a.last.end + gap + b.head.w > width - slack
      ),
      "its height" -> near(boxes.map(_.bottom).maxOption.getOrElse(0), height)
    ).collectFirst { case (what, false) =>
      val at = lines.map(_.map(b => f"${b.x}%.0f,${b.y}%.0f ${b.w}%.0fx${b.tall}%.0f").mkString(" | ")).mkString(" // ")
      f"$what, in $width%.0f x $height%.0f: $at"
    }
  }

  val areaSection: String = "TextArea — several lines, scrolling past its height"

  /** What "Long note" writes: more lines than the area is tall. */
  val longNote: String = (1 to 12).map(i => s"Line $i").mkString("\n")

  /** The date picker's starting date. A leap day, so a conversion that slips by one is visible as March 1. */
  val firstDue: CalendarDate = CalendarDate(2028, 2, 29)

  /** What an app hears from a `TabView` on its third tab when the screen it is on goes: nothing. For the self-tests. */
  def heardFromTabsLeaving[H](renderer: Renderer { type Handle = H }): List[Int] = {
    val owner = Owner()
    given Owner = owner
    var heard = List.empty[Int]
    val tabs = Reconciler.mount(
      renderer,
      TabView(2)(i => heard = i :: heard)(
        Tab("One", Icon.Home)(Label("1")),
        Tab("Two", Icon.Mail)(Label("2")),
        Tab("Three", Icon.Settings)(Label("3"))
      )
    )
    tabs.dispose()
    owner.dispose()
    heard
  }

  /** Buttons in the same theme, mounted beside the app, and how to take them down again. For the self-tests. */
  def themedButtons[H](
    renderer: Renderer { type Handle = H },
    count:    Int
  ): () => Unit = {
    val owner = Owner()
    given Owner = owner
    val buttons = Reconciler.mount(
      renderer,
      Provide(Theme.active.withColor(ColorRole.Accent, Rgb(0x20, 0x60, 0x40))) {
        Column()((1 to count).map(i => Button(s"$i")(()))*)
      }
    )
    () => {
      buttons.dispose()
      owner.dispose()
    }
  }

  /** The TabView's tab titles. On the object so the self-test can name them. */
  val tabTitles: Seq[String] = Seq("Home", "Mail", "Settings")

  /** The segmented control's options. On the object so the self-test can name them. */
  val spans: Seq[String] = Seq("Day", "Week", "Month")

  /** Where the gallery's links go. On the object so the self-test can say what should have opened. */
  val repoUrl:    String = "https://github.com/rleibman/thicket"
  val licenceUrl: String = "https://www.apache.org/licenses/LICENSE-2.0"

  /** The RadioGroup's options. */
  val sizes: Seq[String] = Seq("Small", "Medium", "Large")

  def sizeLabel(i: Int): String = sizes.lift(i).fold("(no size)")(s => s"Size: $s")

  /** The text of the native label the host's view makes for the Platform section, the `n`th time. */
  def nativeLabelText(n: Int): String = s"A native label, made by the host ($n)"

  /** The Platform section's view on a host that has none: each renderer shows that it is not available. */
  val noNativeLabel: PlatformView = new PlatformView {
    val description = "A native label"
  }

  /** A view no renderer has, so every platform shows its own "not available" for it. */
  val nowhere: PlatformView = new PlatformView {
    val description = "A view for no platform"
  }

  /** The message of the exception the "Throw from a handler" button raises, so a self-test can tell it apart. */
  val deliberate: String = "deliberate, from the gallery's Errors section"

  /** The logo, as a file and as the bytes of that file. A host with no filesystem path to it — an APK — passes the
    * bytes to [[app]] itself; `FromFile` then finds it in the APK's assets at the same relative path.
    *
    * [[logoSvg]] where the platform's image decoder draws SVG (GTK, through gdk-pixbuf; AppKit on macOS 14+, through
    * `NSImage`, #85); [[logo]], the PNG made from it by `bin/logo-assets.sh`, where it takes raster only (Android's
    * `BitmapFactory`, UIKit's `UIImage`, AppKit on macOS 13).
    */
  val logo:    String = "docs/assets/thicket-logo.png"
  val logoSvg: String = "docs/assets/thicket-logo.svg"

  /** The SVG's own size, from its `width` and `height`: what a decoder that reads the SVG reports for it (#85). */
  val logoSvgSize: (Double, Double) = (472.658, 599.168)

  /** The logo file the running app was given. Set by [[app]], for a host's self-test to know which picture it expects.
    */
  var currentLogoFile: String = logo

  def logoBytes(path: String = logo): Array[Byte] =
    scala.util.Try(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path))).getOrElse(Array.emptyByteArray)

  /** The picker's options. On the object so the self-test can name them. */
  val fruit:      Seq[String] = Seq("Apple", "Banana", "Cherry")
  val vegetables: Seq[String] = Seq("Leek", "Okra", "Pea")

  final case class Book(
    id:    Int,
    title: String,
    shelf: String
  )

  final case class Row_(
    id:    Int,
    title: String
  )

  /** A labelled block, so the screen reads as a catalogue rather than a pile of widgets. */
  private def section(
    name: String
  )(
    body: Element*
  ): Element =
    Column(spacing = 8)(
      Label(name, style = TextRole.Caption, emphasis = Emphasis.Secondary).heading,
      Column(spacing = 8)(body*),
      Divider()
    )

  private def mealButton(model: Model)(name: String): Element = Button(name)(model.meal.set(name))

  /** What the effect in the Effects section produces, so a self-test can wait for it. */
  val effectResult: String = "Loaded 42, on the UI thread"

  def screen(
    model:      Model,
    loaded:     Signal[RemoteData[Nothing, String]],
    logoFile:   String,
    logo:       Array[Byte],
    storage:    Option[StorageDemo] = None,
    device:     Option[DeviceDemo] = None,
    location:   Option[LocationDemo] = None,
    motion:     Option[MotionDemo] = None,
    clip:       Option[ClipboardDemo] = None,
    pickers:    Option[PickersDemo] = None,
    sharing:    Option[ShareDemo] = None,
    preview:    Option[CameraPreviewDemo] = None,
    leaving:    Option[LeavingDemo] = None,
    access:     Option[AccessDemo] = None,
    notices:    Option[NoticesDemo] = None,
    nativeView: String => PlatformView = _ => Gallery.noNativeLabel
  ): Screen =
    Screen(
      title = "Thicket gallery",
      actions = Seq(Action("Add")(model.add()), Action("Rotate")(model.rotate())),
      // The gallery asks for it too, so a screenshot on a notched device is not clipped.
      // The padding is the Scroll's, not the Column's, so the one view `.safeArea()` is on has
      // both: the insets are added to the padding, not written over it (#76).
      content = Scroll(padding = 16)(
        Column(spacing = 16)(
          section("Label — every text role")(
            Label("Title", style = TextRole.Title),
            Label("Body"),
            Label("Caption", style = TextRole.Caption),
            Label("Secondary", emphasis = Emphasis.Secondary)
          ),
          section("Button — roles, and one disabled")(
            Row(spacing = 8)(
              Button("Accent")(()),
              Button("Danger", role = ColorRole.Danger)(()),
              Button("Disabled", enabled = false)(())
            ),
            Button(Gallery.longTitle)(())
          ),
          section("TextField and SecureField")(
            TextField(model.text, placeholder = "Type here")(model.text.set),
            // Announced by its name; the one above has only its placeholder to be announced by.
            SecureField(model.secret, placeholder = "Passphrase")(model.secret.set).accessibleLabel(secretName),
            // Proves the field is bound both ways rather than just displayed.
            Label(model.text.map(s => if s.isEmpty then "(empty)" else s"You typed: $s"))
          ),
          section(Gallery.inputSection)(
            // Return goes from the name to the address to the code, and sends from there.
            TextField(
              model.person,
              placeholder = "Name",
              input = TextInput(
                capitalization = Capitalization.Words,
                content = Some(ContentHint.PersonName),
                submit = SubmitLabel.Next
              )
            )(model.person.set)
              .focused(model.focus.map(_.contains("name")))(model.holds("name"))
              .onSubmit(model.focus.set(Some("email")))
              .enabled(model.inputsOn),
            TextField(model.email, placeholder = "Email", input = TextInput.email.copy(submit = SubmitLabel.Next))(
              model.email.set
            )
              .focused(model.focus.map(_.contains("email")))(model.holds("email"))
              .onSubmit(model.focus.set(Some("code")))
              .enabled(model.inputsOn),
            TextField(
              model.code,
              placeholder = "Code",
              input = TextInput(Keyboard.Number, content = Some(ContentHint.OneTimeCode), submit = SubmitLabel.Send)
            )(model.code.set)
              .focused(model.focus.map(_.contains("code")))(model.holds("code"))
              .onSubmit(model.sent.update(_ + 1))
              .enabled(model.inputsOn),
            Label(model.focus.map(f => s"Focus: ${f.getOrElse("none")}")),
            Label(model.sent.map(n => s"Sent $n times")),
            Row(spacing = 8)(
              Button("Focus the name", enabled = model.inputsOn)(model.focus.set(Some("name"))),
              Button("Let go")(model.focus.set(None)),
              Button("Fields on or off")(model.inputsOn.update(!_))
            )
          ),
          section(Gallery.areaSection)(
            // Three lines tall, on the same switch and the same focus as the fields above.
            TextArea(model.note, placeholder = "Notes", lines = 3)(model.note.set)
              .focused(model.focus.map(_.contains("note")))(model.holds("note"))
              .enabled(model.inputsOn),
            Label(model.note.map(n => s"Note: ${if n.isEmpty then 0 else n.count(_ == '\n') + 1} lines")),
            Row(spacing = 8)(
              Button("Write a note")(model.focus.set(Some("note"))),
              Button("Long note")(model.note.set(Gallery.longNote)),
              Button("Clear note")(model.note.set(""))
            )
          ),
          section("Checkbox and Toggle")(
            Checkbox(model.checked, label = "Checkbox")(model.checked.set),
            Row(spacing = 8)(
              Label("Toggle").grow,
              Toggle(model.toggled)(model.toggled.set).accessibleLabel("Toggle")
            ),
            Label(model.toggled.map(b => if b then "on" else "off"))
          ),
          section("Picker — a choice from a fixed list")(
            Picker(model.produce, model.picked) { i =>
              model.reports.set(model.reports.now + 1)
              model.picked.set(i)
            }.accessibleLabel("Produce"),
            Label(model.reports.map(n => s"The picker reported $n choices"), style = TextRole.Caption),
            // Observably bound, per the gallery's own rule: the label proves the selection
            // round-tripped rather than the control merely being drawn.
            Label(
              model.produce
                .zip(model.picked).map(
                  (
                    opts,
                    i
                  ) => opts.lift(i).fold("(nothing selected)")(f => s"Chose $f (index $i)")
                )
            ),
            Row(spacing = 8)(
              Button("Select last")(model.picked.set(Gallery.fruit.length - 1)),
              Button("Clear")(model.picked.set(-1)),
              // New options, same length: the selection is an index and must stay where it is,
              // with no choice reported that the user did not make (review 2026-10-20, P1-10).
              Button("Swap the options")(
                model.produce.set(if model.produce.now == Gallery.fruit then Gallery.vegetables else Gallery.fruit)
              )
            )
          ),
          section("DatePicker — a day, in the platform's own chooser")(
            DatePicker(model.due)(model.due.set).accessibleLabel("Due date"),
            // Bound: the label is the model's date, in ISO form, so it can be compared with
            // what the platform shows in its own format.
            Label(model.due.map(d => s"Due $d")),
            Button("Back to the leap day")(model.due.set(Gallery.firstDue))
          ),
          section("SegmentedControl — one of a few, all on screen")(
            SegmentedControl(Gallery.spans, model.span)(model.span.set),
            // Bound, per the gallery's rule: the label proves the choice round-tripped.
            Label(model.span.map(i => Gallery.spans.lift(i).fold("(no span)")(s => s"Showing a $s"))),
            Row(spacing = 8)(
              Button("Select first")(model.span.set(0)),
              Button("Clear")(model.span.set(-1))
            )
          ),
          // Two §12.2a exceptions (docs/12, 2026-11-03): each platform's own control where it has one, and a
          // construction where it has none — iOS's checkmark list, Android's − / value / + row.
          section("RadioGroup and Stepper — the platform's own, built where it has none")(
            RadioGroup(Gallery.sizes, model.size)(model.size.set),
            Label(model.size.map(Gallery.sizeLabel)),
            Stepper(model.count, min = 0, max = 5)(model.count.set).accessibleLabel("Count"),
            Label(model.count.map(c => s"Count: ${Steps.format(c, 1)}")),
            Stepper(model.amount, min = 0, max = 3, step = 0.25)(model.amount.set).accessibleLabel("Amount"),
            Label(model.amount.map(a => s"Amount: ${Steps.format(a, 0.25)}"))
          ),
          section("Link — opens a URL, drawn as each platform draws a link")(
            Link("thicket on GitHub", Gallery.repoUrl),
            // A link that also does something in the app. Both must run: a renderer that wires
            // one click handler per widget would let whichever came last win.
            Link("Apache License 2.0", Gallery.licenceUrl).onTap(model.linkTaps.set(model.linkTaps.now + 1)),
            Label(model.linkTaps.map(n => s"The licence link was tapped $n times"), style = TextRole.Caption),
            // A leaf with no action of its own, made tappable: OnTap must fire on any element, not
            // only on a Button or a container (review 2026-10-20 M6, #75).
            Label("Tap this label").onTap(model.labelTaps.set(model.labelTaps.now + 1)),
            // Both: a button to a screen reader, not a link.
            Label("A label with a page and a tap")
              .link(Gallery.licenceUrl).onTap(model.linkTaps.set(model.linkTaps.now + 1)),
            Label(model.labelTaps.map(n => s"The label was tapped $n times"), style = TextRole.Caption)
          ),
          section("Slider, ProgressBar, ActivityIndicator")(
            Slider(model.volume, min = 0, max = 11)(model.volume.set).accessibleLabel("Volume"),
            // Determinate, driven by the slider above, so the binding is visible.
            ProgressBar(model.progress).accessibleLabel("Volume, of the most there is"),
            // Indeterminate: animates on every platform, which is what tells it apart from 0.
            ProgressBar(None).accessibleLabel("Something without an end"),
            Row(spacing = 8)(
              Button(model.busy.map(b => if b then "Stop" else "Start"))(model.busy.set(!model.busy.now)),
              Show(model.busy)(Spinner())
            )
          ),
          section("Layout — Spacer, Grow, Divider, nested Row and Column")(
            Row(spacing = 8)(Label("left"), Spacer(), Label("right")),
            Row(spacing = 8)(Label("grown").grow, Label("fixed")),
            // A Spacer in a *Column*: Grow is along the parent's main axis, so here it pushes
            // "bottom" down to line up with the taller column beside it (review 2026-10-20, P1-4).
            Row(spacing = 8)(
              Column(spacing = 4)(Label("top"), Spacer(), Label("bottom")),
              Column(spacing = 4)(Label("one"), Label("two"), Label("three"), Label("four"))
            ),
            // Start, Center and End, so a renderer that maps them wrongly — or not RTL-aware — shows it.
            Label("Start", align = Alignment.Start),
            Label("Center", align = Alignment.Center),
            Label("End", align = Alignment.End),
            // A tappable Row: a tap is a press and a release inside it, not the press alone (#76).
            Row(spacing = 8)(
              Label("Tap this row"),
              Label(model.rowTaps.map(n => s"Row tapped $n times"), style = TextRole.Caption)
            ).onTap(model.rowTaps.set(model.rowTaps.now + 1))
          ),
          section("ZStack — children drawn over one another, last on top")(
            Row(spacing = 16)(
              // The badge case: trailing and top, so the two axes are told apart. The count is
              // the ForEach section's row count, so "Add" in the toolbar proves it is bound.
              ZStack(Alignment.End, Alignment.Start)(
                // Decoration: the badge says it all.
                Image(ImageSource.FromFile(logoFile), fit = ContentFit.Contain).accessibleLabel(""),
                Label(model.rows.map(rs => s"${rs.size} rows"), style = TextRole.Caption)
              ),
              // Centred, the default: a spinner over the content it is waiting on. Always
              // spinning, so the overlap is on screen without anyone having to start it.
              ZStack()(
                Label("Underneath\nthe spinner"),
                Spinner()
              )
            )
          ),
          section("Grid — cells flow into columns, each as wide as its widest cell")(
            Grid(columns = 2, spacing = 8)(
              Label("Typed above"),
              // Bound, per the gallery's rule: the TextField and the Slider earlier on this
              // screen drive these, so the cells are live rather than drawn once.
              Label(model.text.map(t => if t.isEmpty then "(nothing yet)" else t)),
              // A row appearing in the middle of the grid: every cell after it moves along.
              Show(model.gridExtra)(Fragment(Label("Inserted"), Label("a whole row"))),
              Label("Volume"),
              Label(model.volume.map(v => f"$v%.1f")),
              Label("A much longer label than the others"),
              Label("short")
            ),
            Button(model.gridExtra.map(b => if b then "Remove the row" else "Insert a row"))(
              model.gridExtra.set(!model.gridExtra.now)
            )
          ),
          section(Gallery.wrapSection)(
            // A Label among the Buttons, lower than they are, so that being centred in a line shows.
            Row(spacing = 8, wrap = true)(
              (Gallery.meals.take(3).map(mealButton(model)) ++
                Seq(Label("or"), Show(model.moreMeals)(mealButton(model)(Gallery.lateMeal))) ++
                Gallery.meals.drop(3).map(mealButton(model)))*
            ),
            Row(spacing = 8)(
              Button(model.moreMeals.map(b => if b then "Take it out" else "One more meal"))(
                model.moreMeals.set(!model.moreMeals.now)
              ),
              Label(model.meal.map(m => if m.isEmpty then "No meal chosen" else s"Chosen: $m"))
            )
          ),
          section("IconButton — every curated icon, each with its label")(
            // All 24 at once, so a reviewer sees every mapping on every platform; in a Grid,
            // which is what a toolbar of icons is.
            Grid(columns = 8, spacing = 4)(
              Icon.curated.map(i => IconButton(i, i.toString)(model.lastIcon.set(i.toString)))*
            ),
            Row(spacing = 8)(
              IconButton(Icon.Delete, "Delete (disabled)", enabled = false)(()),
              // Bound: proves a tap went through the renderer to the app.
              Label(model.lastIcon.map(n => if n.isEmpty then "Tap an icon" else s"Tapped $n"))
            )
          ),
          section("TabView — sections kept alive, switched with the platform's tab bar")(
            TabView(model.tab)(model.tab.set)(
              Tab(Gallery.tabTitles(0), Icon.Home)(Label("The home tab's content")),
              // A tab that appears in the middle: the others must keep their order and content.
              Show(model.extraTab)(Tab("Extra", Icon.Star)(Label("The extra tab's content"))),
              Tab(Gallery.tabTitles(1), Icon.Mail)(Label("The mail tab's content")),
              Tab(Gallery.tabTitles(2), Icon.Settings)(Label("The settings tab's content"))
            ),
            // Bound: the label is the app's own record of the selection, so a tap on the
            // platform's bar showing up here proves it went through the renderer.
            Label(model.tab.map(i => s"Showing tab $i")),
            Button(model.extraTab.map(b => if b then "Remove the extra tab" else "Add a tab in the middle"))(
              model.extraTab.set(!model.extraTab.now)
            )
          ),
          section("Image — the three content fits")(
            Row(spacing = 8)(
              Image(ImageSource.FromFile(logoFile), fit = ContentFit.Contain).accessibleLabel("The logo, whole"),
              Image(ImageSource.FromFile(logoFile), fit = ContentFit.Cover).accessibleLabel("The logo, cropped"),
              // The third fit, and the other source: bytes the app already holds, decoded by the
              // platform (review 2026-10-20, P2-23).
              Image(ImageSource.FromBytes(logo), fit = ContentFit.Fill).accessibleLabel("The logo, stretched")
            ),
            // 9 MB, decoded on another thread: the button lets go at once and the picture comes when it is ready.
            Button("Large picture")(model.large.set(Some(Gallery.largeBmp()))),
            Button("No large picture")(model.large.set(None)),
            Switch(model.large) {
              case None       => Label("(no large picture)")
              case Some(data) =>
                Image(ImageSource.FromBytes(data), fit = ContentFit.Contain).accessibleLabel("A large picture")
            }
          ),
          section("Scroll — horizontal, inside a vertical one")(
            // Padded: on every platform the padding insets the content and scrolls with it.
            Scroll(padding = 8, axis = Orientation.Horizontal)(
              // Replaced, not changed: the scroller's height follows its new child (#76).
              Switch(model.tallCols) { tall =>
                if tall then Row(spacing = 8)(Seq.tabulate(12)(i => Label(s"col $i\ntaller"))*)
                else Row(spacing = 8)(Seq.tabulate(12)(i => Label(s"col $i"))*)
              }
            ),
            Button(model.tallCols.map(t => if t then "Shorter columns" else "Taller columns"))(
              model.tallCols.set(!model.tallCols.now)
            )
          ),
          section("ForEach — keyed, with a context menu on each row")(
            Column(spacing = 4)(
              ForEach(model.rows, key = (r: Row_) => r.id) { row =>
                Row(spacing = 8)(
                  Label(row.map(_.title)).grow,
                  Button("Remove")(model.remove(row.now.id))
                ).contextMenu(
                  MenuItem("Remove")(model.remove(row.now.id)),
                  MenuItem("Rotate")(model.rotate())
                )
              }
            ),
            Label(model.rows.map(rs => s"${rs.length} rows — Add and Rotate are in the toolbar"))
          ),
          section("Provide — a theme scoped to one subtree")(
            Row(spacing = 8)(
              Button("App accent")(()),
              Provide(Theme.active.withColor(ColorRole.Accent, Rgb(0xb0, 0x30, 0x30))) {
                Button("Scoped red")(())
              }
            )
          ),
          // A prop, so there is nothing to *show* — the honest demonstration is the
          // declaration plus a note of what each platform does with it.
          section("SafeArea — a prop, because no toolkit models it as a widget")(
            Label("This screen is wrapped in .safeArea(), so its content clears the status bar."),
            Label(
              "Apple: safeAreaInsets. Android: WindowInsets on the view. GTK: nothing to do — " +
                "a desktop window's safe area is the whole window.",
              style = TextRole.Caption,
              emphasis = Emphasis.Secondary
            )
          ),
          // The embedding point (docs/17 §17.3): a view the host's own code makes, sized and released by the renderer.
          // The host makes a native label; the button replaces it, which releases the old one.
          section("Platform — a view the platform's own code makes")(
            Platform(model.nativeView.map(n => nativeView(Gallery.nativeLabelText(n)))),
            Button("Make the native view again")(model.nativeView.update(_ + 1)),
            Platform(Gallery.nowhere)
          ),
          // Proof that BuildInfo is wired, not just generated: this is `galleryShared`'s own
          // object, in its own package, carrying the git-derived version. Each module has
          // one, so a bug report from any platform can name the commit it was built from.
          section("BuildInfo — this module's own, from git")(
            Label(s"${BuildInfo.name} ${BuildInfo.version}", style = TextRole.Caption),
            Label(
              s"${BuildInfo.gitCurrentBranch} @ ${BuildInfo.gitHeadCommit.map(_.take(8)).getOrElse("unknown")}" +
                (if BuildInfo.gitUncommittedChanges then " (dirty)" else ""),
              style = TextRole.Caption,
              emphasis = Emphasis.Secondary
            ),
            Label(s"built ${BuildInfo.builtAtString}", style = TextRole.Caption, emphasis = Emphasis.Secondary)
          ),
          // A handler that throws must not take the app down: the renderer reports it to
          // ErrorSink and returns to the toolkit normally (review 2026-10-20, P0-3).
          section("Errors — a handler that throws is reported, and the app carries on")(
            Button("Throw from a handler")(throw RuntimeException(Gallery.deliberate))
          ),
          // A real ZIO effect, run on a worker and posted back through UiThread. It only ever
          // leaves Loading if the host installed a poster (review 2026-10-20, P0-5): before
          // that, no host did, and this would have sat at Loading on every platform.
          section("Effects — a ZIO effect, its result posted back to the UI thread")(
            RemoteData(loaded) {
              case RemoteData.Loading      => Label("Loading…")
              case RemoteData.Done(result) => Label(result)
              case RemoteData.Failed(_)    => Label("Failed")
            }
          ),
          // Device services (docs/16): preferences, SQLite and the platform's secure store, the
          // database and the secrets off the UI thread. Every host passes its own (Apple's storage since #98,
          // its Keychain since #108).
          section("Storage — preferences, SQLite and secrets, in the app's own places")(
            storage match {
              case None =>
                Label("No storage on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(s"Opened ${demo.opens} times"),
                  Label(demo.notes.map(_.fold(identity, StorageDemo.notesLabel))),
                  Button("Add a note")(demo.addNote()),
                  Label(demo.secret)
                )
            }
          ),
          // The app's lifecycle and a permission (docs/16 §16.10 item 3): the plumbing every later device service sits
          // on. Every host: GTK, Android, and Apple since #114.
          section("Device — the app's lifecycle, and asking for a permission")(
            device match {
              case None =>
                Label("No lifecycle or permissions on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.state),
                  Label(demo.returns.map(DeviceDemo.returnsLabel)),
                  Label(demo.notifications),
                  Button("Ask for notifications")(demo.askForNotifications())
                )
            }
          ),
          // The device's position (docs/16 §16.10 item 4), followed only while the app is in front. Android's
          // LocationManager, iOS's CLLocationManager; GTK and macOS have no location service yet and say so.
          section("Location — the device's position, while the app is in front")(
            location match {
              case None       => Label("No location on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.availability),
                  Label(demo.position),
                  Button("Use my location")(demo.use())
                )
            }
          ),
          // The motion sensors (docs/16 §16.10 item 4), running only while the app is in front. Android's
          // SensorManager; GTK has none to offer yet and says so.
          section("Motion — acceleration, rotation and attitude, while the app is in front")(
            motion match {
              case None       => Label("No motion sensors on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.sensors),
                  Label(demo.acceleration),
                  Label(demo.rotationRate),
                  Label(demo.attitude)
                )
            }
          ),
          section("Leaving the app — finish the work, and keep the screen out of the app switcher")(
            leaving match {
              case None       => Label("Not on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Row(spacing = 8)(
                    Button("Start the work")(demo.start()),
                    Button("Finish the work")(demo.finish())
                  ),
                  Label(demo.status),
                  Label(demo.privacyLabel),
                  Row(spacing = 8)(
                    Button("Hide in the switcher", enabled = demo.canHide)(demo.hide(true)),
                    Button("Show in the switcher", enabled = demo.canHide)(demo.hide(false))
                  )
                )
            }
          ),
          section("App lock and connection — ask for the device's owner, and follow the network")(
            access match {
              case None       => Label("Not on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.connection),
                  Label(demo.ownerLabel),
                  Label(demo.status),
                  Label(demo.answered),
                  Row(spacing = 8)(
                    Button("Lock on", enabled = demo.canAsk)(demo.turn(true)),
                    Button("Lock off", enabled = demo.canAsk)(demo.turn(false)),
                    Button("Unlock", enabled = demo.canAsk)(demo.unlock())
                  ),
                  Show(demo.open)(Label(AccessDemo.secret))
                )
            }
          ),
          section("Notifications — one now, one later, and the one you opened")(
            notices match {
              case None       => Label("Not on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.availability),
                  Label(demo.opened),
                  Row(spacing = 8)(
                    Button("Notify now")(demo.show()),
                    Button("Notify in 5 s")(demo.later()),
                    Button("Take them down")(demo.cancelAll())
                  )
                )
            }
          ),
          // The system clipboard and haptic taps (docs/16 §16.10 item 5). GTK has no haptics and says so.
          section("Clipboard and haptics — copy, paste, and a tap to feel")(
            clip match {
              case None       => Label("No clipboard or haptics on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Row(spacing = 8)(
                    Button("Copy") { val _ = demo.copy() },
                    Button("Paste")(demo.paste())
                  ),
                  Label(demo.pasted),
                  Label(demo.hapticsLabel),
                  Button("Tap")(demo.tap())
                )
            }
          ),
          // The system's pickers (docs/16 §16.10 item 5): each picked file comes back as a copy in the app's cache.
          section("Pickers and the camera — a photo, a document, saving one, and taking a photo")(
            pickers match {
              case None => Label("No pickers on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) if !demo.hasPickers =>
                Column(spacing = 8)(
                  Label("No pickers on this platform yet", emphasis = Emphasis.Secondary),
                  Button("Take a photo")(demo.takePhoto()),
                  Label(demo.taken)
                )
              case Some(demo) =>
                Column(spacing = 8)(
                  Button("Pick a photo")(demo.pickPhoto()),
                  Label(demo.photo),
                  Button("Open a document")(demo.openDocument()),
                  Label(demo.document),
                  Button("Save a document")(demo.saveDocument()),
                  Label(demo.saved),
                  Button("Take a photo")(demo.takePhoto()),
                  Label(demo.taken)
                )
            }
          ),
          // The share sheet (docs/16 §16.10 item 5): text, and a file served to the chosen app by Thicket's provider.
          section("Share — text and a file, to another app")(
            sharing match {
              case None       => Label("No share sheet on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.availability),
                  Row(spacing = 8)(
                    Button("Share text")(demo.shareText()),
                    Button("Share a file")(demo.shareFile())
                  ),
                  Label(demo.status)
                )
            }
          ),
          // A live preview in the app's own layout (docs/17), through the embedding point. Android's is Camera2,
          // Apple's AVCaptureSession (#148).
          section("Camera preview — live, in the app's own layout")(
            preview match {
              case None       => Label("No camera preview on this platform yet", emphasis = Emphasis.Secondary)
              case Some(demo) =>
                Column(spacing = 8)(
                  Label(demo.status),
                  // Hidden, the widget is unmounted, which must release the camera.
                  Show(demo.shown)(demo.preview.view()),
                  Row(spacing = 8)(
                    Button("Take from the preview")(demo.take()),
                    Button("Flip the camera")(demo.flip()),
                    Button("Hide or show the preview")(demo.toggleShown())
                  ),
                  Label(demo.lastPhoto.map(CameraPreviewDemo.photoLabel))
                )
            }
          ),
          section("Presented — Sheet and Alert are shown over the app, never inserted")(
            Row(spacing = 8)(
              Button("Open sheet")(model.sheet.set(true)),
              Button("Show alert", role = ColorRole.Danger)(model.alerting.set(true))
            ),
            Show(model.sheet) {
              Sheet("A sheet")(
                Column(spacing = 12, padding = 16)(
                  Label("A presented container with a live subtree inside it."),
                  TextField(model.text, placeholder = "Still bound")(model.text.set),
                  Button("Close")(model.sheet.set(false))
                )
              )(model.sheet.set(false))
            },
            Show(model.alerting) {
              Alert("Delete everything?", "This cannot be undone.")(
                AlertAction("Delete", destructive = true) {
                  model.rows.set(Nil)
                  model.alerting.set(false)
                },
                AlertAction("Cancel", cancel = true)(model.alerting.set(false))
              )(model.alerting.set(false))
            }
          )
        )
      ).safeArea()
    )

  /** A second screen, so navigation is exercised: a push, a title and a way back. */
  private def listScreen(model: Model): Screen =
    Screen(
      title = "10 000 rows",
      content = Column(spacing = 8, padding = 16)(
        Label("LazyColumn — virtualised where the platform has a recycling container.", style = TextRole.Caption),
        // Changes the rows on screen without changing what scrolls, so a renderer that only
        // tracks the count shows stale rows.
        Row(spacing = 8)(
          Button("Delete the first row")(model.bigRows.set(model.bigRows.now.drop(1))),
          Button("Rename the first row")(
            model.bigRows.set(
              model.bigRows.now.headOption.fold(Vector.empty[Row_])(r =>
                r.copy(title = s"Renamed ${r.id}") +: model.bigRows.now.tail
              )
            )
          )
        ),
        LazyColumn(model.bigRows, key = (r: Row_) => r.id) { row =>
          Row(spacing = 8)(Label(row.map(_.title)).grow)
        }.grow
      ).safeArea()
    )

  /** Section headings, each platform's own. */
  private def sectionsScreen(model: Model): Screen =
    Screen(
      title = "Sections",
      content = Column(spacing = 8, padding = 16)(
        Label("LazyColumn with section headings. The first book is under none.", style = TextRole.Caption),
        Label("Pull it down, or press Ctrl+R or ⌘R, and a new book arrives.", style = TextRole.Caption),
        Label("Swipe a book aside, or right-click it, to star or remove it.", style = TextRole.Caption),
        Row(spacing = 8, wrap = true)(
          // The headings change, and neither the rows nor how many there are.
          Button("Rename the first shelf") {
            val first = model.firstShelf
            model.books.set(model.books.now.map(b => if b.shelf == first then b.copy(shelf = "Shelf A") else b))
          },
          Button("Who has it?")(model.borrowed.set(true)),
          Button("Clear the first shelf") {
            val first = model.firstShelf
            model.books.set(model.books.now.filterNot(_.shelf == first))
          }
        ),
        Link("A link to the gallery's own page for book 7", s"$scheme://book/7"),
        LazyColumn(
          model.books,
          _.id,
          section = _.shelf,
          refresh = Refresh(model.fetching)(model.fetch()),
          swipe = book =>
            if book.title == "Loose book" then Nil
            else
              Seq(
                SwipeAction("Remove", destructive = true)(model.books.set(model.books.now.filterNot(_.id == book.id))),
                SwipeAction("Star")(
                  model.books
                    .set(model.books.now.map(b => if b.id == book.id then b.copy(title = s"${b.title} ★") else b))
                )
              )
        )(book =>
          Column(spacing = 4, padding = 8)(
            Label(book.map(_.title)),
            // A row whose height depends on its width: a list asks for the one before it has settled the other.
            Show(book.map(_.title == "Loose book"))(
              Row(spacing = 8, wrap = true)(
                (Label(model.borrowed.map(b => if b then borrowedTag else looseTags.head)) +: looseTags.tail.map(t =>
                  Label(t)
                ))*
              )
            )
          )
        ).grow
      ).safeArea()
    )

  /** Of the texts on screen, those of the Sections list: its headings and rows, for a host's self-test. */
  def sectionTexts(texts: Seq[String]): List[String] =
    texts
      .filter(t => t.startsWith("Shelf ") || t.startsWith("Book ") || t.startsWith("New ") || t == "Loose book").toList

  enum Route {

    case Catalogue, Big, Sections

    /** Only a link leads here. */
    case Book(id: Int)

  }

  /** What each host declares as the gallery's own: `thicketgallery://book/7`. */
  val scheme: String = "thicketgallery"

  private val links = Links[Route](
    write = {
      case Route.Catalogue => "/"
      case Route.Big       => "/big"
      case Route.Sections  => "/sections"
      case Route.Book(id)  => s"/book/$id"
    },
    read = {
      case "/"          => Some(Route.Catalogue)
      case "/big"       => Some(Route.Big)
      case "/sections"  => Some(Route.Sections)
      case s"/book/$id" => id.toIntOption.map(Route.Book(_))
      case _            => None
    }
  )

  private def bookScreen(id: Int): Screen =
    Screen(
      title = s"Book $id",
      content = Column(spacing = 8, padding = 16)(
        Label(s"A link opened book $id. Back goes to where you were."),
        Link("On to the next one", s"$scheme://book/${id + 1}")
      ).safeArea()
    )

  /** The running app's navigation, for a host's self-test to drive. Set by [[app]]. */
  var currentNav: Option[Nav[Route]] = None

  /** The running app's storage demo, for a host's self-test. Set by [[app]] when the host provides services. */
  var currentStorage: Option[StorageDemo] = None

  /** The running app's device demo, for a host's self-test. Set by [[app]] when the host provides a `Device`. */
  var currentDevice: Option[DeviceDemo] = None

  /** The running app's location demo, for a host's self-test. Set by [[app]] when the host provides a `Location`. */
  var currentLocation: Option[LocationDemo] = None

  /** The running app's motion demo, for a host's self-test. Set by [[app]] when the host provides `Motion`. */
  var currentMotion: Option[MotionDemo] = None

  /** The running app's clipboard and haptics demo, for a host's self-test. */
  var currentClipboard: Option[ClipboardDemo] = None

  /** The running app's pickers demo, for a host's self-test. */
  var currentPickers: Option[PickersDemo] = None

  /** The running app's share demo, for a host's self-test. */
  var currentShare: Option[ShareDemo] = None

  /** The running app's camera preview demo, for a host's self-test. */
  var currentPreview: Option[CameraPreviewDemo] = None

  /** The whole app, for a host to mount. Hosts differ only in how they start, in which logo file their platform can
    * draw, and in the device services they have.
    */
  def app(
    logoFile:   String = logo,
    logo:       Array[Byte] = Array.emptyByteArray,
    services:   Option[Services] = None,
    nativeView: String => PlatformView = _ => noNativeLabel
  )(using Owner
  ): AppRoot = {
    val bytes = if logo.nonEmpty then logo else logoBytes(logoFile)
    currentLogoFile = logoFile
    val model = Model()
    val storage = services.map(StorageDemo(_))
    currentStorage = storage
    val device = services.flatMap(_.device).map(DeviceDemo(_))
    currentDevice = device
    val location = services.flatMap(svc => svc.location.map(LocationDemo(_, svc.device)))
    currentLocation = location
    val motion = services.flatMap(_.motion).map(MotionDemo(_))
    currentMotion = motion
    val clip =
      services.filter(s => s.clipboard.isDefined || s.haptics.isDefined).map(s => ClipboardDemo(s.clipboard, s.haptics))
    currentClipboard = clip
    val pickers =
      services.flatMap(s =>
        // A camera without pickers (Apple, #129) still gets the section, with the camera alone.
        s.pickers
          .orElse(s.camera.map(_ => (PickersDemo.NoPickers, PickersDemo.NoPickers))).map(
            (
              photos,
              documents
            ) => PickersDemo(photos, documents, s.camera)
          )
      )
    currentPickers = pickers
    val sharing = services.flatMap(s => s.share.map(ShareDemo(_, s.storage.dirs.temp)))
    currentShare = sharing
    val preview = services.flatMap(_.cameraPreview).map(CameraPreviewDemo(_))
    currentPreview = preview
    val leaving = services.flatMap(_.leaving).map(LeavingDemo(_, _))
    val access = services.flatMap(s =>
      s.device
        .zip(s.access).map { case (d, (check, network)) =>
          AccessDemo(check, network, d.lifecycle)
        }
    )
    val notices = services.flatMap(_.notices).map(NoticesDemo(_))
    given UiRuntime[Any] = UiRuntime.default
    val loaded = ZIO.succeed(effectResult).asSignal
    val nav = Nav(Route.Catalogue)
    currentNav = Some(nav)
    NavHost(nav, links) {
      case Route.Catalogue =>
        val s =
          screen(
            model,
            loaded,
            logoFile,
            bytes,
            storage,
            device,
            location,
            motion,
            clip,
            pickers,
            sharing,
            preview,
            leaving,
            access,
            notices,
            nativeView
          )
        s.copy(actions =
          s.actions :+ Action("Big list")(nav.push(Route.Big)) :+ Action("Sections")(nav.push(Route.Sections))
        )
      case Route.Big      => listScreen(model)
      case Route.Sections => sectionsScreen(model)
      case Route.Book(id) => bookScreen(id)
    }
  }

}
