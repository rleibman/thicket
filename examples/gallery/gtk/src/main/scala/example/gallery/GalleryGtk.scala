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

import thicket.device.{AppState, Availability, BackgroundWork, OwnerCheck, ScreenPrivacy}
import thicket.device.gtk.{GtkDevice, GtkLifecycle, GtkNetwork}
import thicket.location.Location
import thicket.motion.{Motion, Sensor}
import thicket.clipboard.gtk.GtkClipboard
import thicket.haptics.Haptics
import thicket.pickers.gtk.GtkPickers
import thicket.camera.Camera
import thicket.share.Share
import thicket.camera.preview.CameraPreview
import thicket.sqlite.{NativeSqlite, Sqlite}
import thicket.sqlite.testing.JdbcConformance
import thicket.secrets.gtk.GtkSecrets
import thicket.secrets.testing.SecretsConformance
import thicket.storage.gtk.GtkStorage
import java.util.concurrent.atomic.AtomicBoolean
import scala.collection.mutable
import scala.scalanative.unsafe.{Ptr, Zone, toCString}
import sn.gnome.gtk4.internal.{GtkWidget, gtk_label_new}
import thicket.core.GcState
import thicket.renderer.Icon
import thicket.notifications.gtk.GtkNotifications
import thicket.renderer.gtk.{GtkApp, GtkPlatformView}
import thicket.renderer.gtk.testing.GtkInspect
import thicket.signals.ErrorSink

/** The gallery on GTK4.
  *
  * Deliberately thin: everything worth looking at is in `Gallery`, shared with the Android, macOS and iOS hosts, so the
  * same screen is what every platform renders. A host with its own version of the catalogue would hide the differences
  * this example exists to expose.
  *
  * With `THICKET_GALLERY_SELFTEST=1` it also checks that each component really is in the rendered tree. That is the
  * difference between a gallery and a screenshot: a widget can be written in `Gallery.scala`, compile on every
  * platform, and still render as nothing. Reading it back out of GTK is the only thing that notices.
  */
object GalleryGtk {

  private var failures = 0

  private def check(
    name:   String,
    ok:     Boolean,
    detail: => String = ""
  ): Unit =
    if ok then println(s"[gallery] ok   $name")
    else {
      failures += 1
      println(s"[gallery] FAIL $name")
      if detail.nonEmpty then println(s"             $detail")
    }

  /** Counts the widget kinds the renderer is supposed to have produced.
    *
    * Counts rather than presence, because "at least one" is a weak claim for a catalogue — the screen deliberately
    * shows several of each, and a renderer that collapsed them all into one widget would still satisfy a presence
    * check.
    */
  /** A 9 MB picture: not there when the button returns, which is what decoding it elsewhere means, and there soon. One
    * removed while it is decoded goes quietly.
    */
  private def largePictureChecks(root: Ptr[GtkWidget])(next: => Unit): Unit = {
    def press(label: String) =
      GtkInspect.click(
        GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
      )
    def pictures = GtkInspect.findAll(root)(GtkInspect.isPicture)
    def painted = pictures.count(GtkInspect.pictureState(_)._2)
    val before = pictures.length
    press("Large picture")
    val (shown, early) = (pictures.length, painted)
    val from = System.nanoTime()
    when(500)(painted == before + 1) {
      val ms = (System.nanoTime() - from) / 1000000
      check(
        "a large picture is decoded off the UI thread, and shown when it is ready",
        shown == before + 1 && early == before && painted == before + 1,
        s"$before pictures, then $shown with $early painted, then $painted"
      )
      println(s"[gallery]   the large picture took $ms ms")
      press("No large picture")
      press("Large picture")
      press("No large picture")
      GtkApp.postToUiAfter(ms.toInt * 2 + 500) { () =>
        check(
          "one that is removed while it is decoded is dropped",
          pictures.length == before && painted == before,
          s"${pictures.length} pictures, $painted painted"
        )
        next
      }
    }
  }

  /** The TextArea section. Its height is GTK's own, so each step waits for the layout after it. */
  private def textAreaChecks(root: Ptr[GtkWidget])(next: => Unit): Unit = {
    val area = GtkInspect.findAll(root)(GtkInspect.isTextView).head
    def text(prefix: String) = GtkInspect.allTexts(root).find(_.startsWith(prefix)).getOrElse("")
    def press(label: String) =
      GtkInspect.click(
        GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
      )
    def hint = GtkInspect.findAll(root)(w => GtkInspect.isLabel(w) && GtkInspect.allTexts(w) == List("Notes")).head
    def state = s"${GtkInspect.areaHeight(area)}; ${text("Note:")}; hint ${GtkInspect.isVisible(hint)}"
    val (height, _) = GtkInspect.areaHeight(area)
    def overflow = GtkInspect.areaHeight(area)._2

    check("text area: its placeholder shows while it is empty", GtkInspect.isVisible(hint), state)
    press("Write a note")
    GtkInspect.typeText(area, "one\ntwo\nthree")
    GtkApp.postToUiAfter(200) { () =>
      check(
        "text area: three typed lines reach the app and fit a TextArea of three, the placeholder gone",
        text("Note:") == "Note: 3 lines" && height > 0 && overflow <= 0 && !GtkInspect.isVisible(hint) &&
          GtkInspect.hasFocus(area) && text("Focus:") == "Focus: note",
        s"$state; ${text("Focus:")}"
      )
      GtkInspect.typeText(area, "\nfour")
      GtkApp.postToUiAfter(200) { () =>
        check(
          "text area: a fourth line scrolls inside it, and it is no taller",
          text("Note:") == "Note: 4 lines" && overflow > 0 && GtkInspect.areaHeight(area)._1 == height,
          s"$state; was $height tall"
        )
        press("Long note")
        val written = GtkInspect.areaText(area)
        press("Clear note")
        check(
          "text area: the app writes it and clears it, and the placeholder is back",
          written == Gallery.longNote && GtkInspect.areaText(area).isEmpty && GtkInspect.isVisible(hint) &&
            text("Note:") == "Note: 0 lines",
          s"${written.length} characters; $state"
        )
        press("Fields on or off")
        val off = GtkInspect.isSensitive(area)
        press("Fields on or off")
        press("Let go")
        check(
          "text area: a signal turns it off and on, and the app takes its focus",
          !off && GtkInspect.isSensitive(area) && !GtkInspect.hasFocus(area) && text("Focus:") == "Focus: none",
          s"on while off: $off; ${text("Focus:")}"
        )
        next
      }
    }
  }

  /** The Text input section: what GTK's input method is told, Return through "activate", and the focus asked of GTK. */
  private def textInputChecks(root: Ptr[GtkWidget]): Unit = {
    def field(hint: String) =
      GtkInspect.findAll(root)(w => GtkInspect.isEntry(w) && GtkInspect.placeholder(w) == hint).head
    def text(prefix: String) = GtkInspect.allTexts(root).find(_.startsWith(prefix)).getOrElse("")
    def press(label: String) =
      GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
    val (name, email, code) = (field("Name"), field("Email"), field("Code"))
    val all = List(name, email, code)
    def focused = all.map(GtkInspect.hasFocus)

    // GTK's own numbers: free form 0, e-mail 6, digits 2; no spell check 2, upper-case words 32. Not lower case (8),
    // which asks for the user's own capitals to be changed.
    val told = all.map(GtkInspect.entryInput)
    check(
      "text input: GTK is told what each field is for",
      told == List((0L, 32L), (6L, 2L), (2L, 2L)),
      told.toString
    )

    GtkInspect.click(press("Focus the name"))
    check(
      "text input: the app gives a field the focus, and hears that it has it",
      focused == List(true, false, false) && text("Focus:") == "Focus: name",
      s"$focused; ${text("Focus:")}"
    )
    GtkInspect.activate(name)
    check(
      "text input: Return moves the focus on, and the field that lost it does not clear the new one",
      focused == List(false, true, false) && text("Focus:") == "Focus: email",
      s"$focused; ${text("Focus:")}"
    )
    GtkInspect.activate(email)
    GtkInspect.activate(code)
    check(
      "text input: Return in the last field reaches the app",
      text("Sent") == "Sent 1 times" && focused == List(false, false, true),
      s"${text("Sent")}; $focused"
    )
    GtkInspect.click(press("Let go"))
    check(
      "text input: the app takes the focus away",
      focused == List(false, false, false) && text("Focus:") == "Focus: none",
      s"$focused; ${text("Focus:")}"
    )
    GtkInspect.click(press("Fields on or off"))
    check(
      "text input: a signal turns the fields and the button off",
      (press("Focus the name") :: all).forall(!GtkInspect.isSensitive(_)),
      (press("Focus the name") :: all).map(GtkInspect.isSensitive).toString
    )
    GtkInspect.click(press("Fields on or off"))
    check("text input: and on again", (press("Focus the name") :: all).forall(GtkInspect.isSensitive))
  }

  private def selfTest(): Unit = {
    val root = GtkInspect.rootHandle
    val texts = GtkInspect.allTexts(root)

    // Every section heading, so nothing silently failed to mount.
    List(
      "Label — every text role",
      "Button — roles, and one disabled",
      "TextField and SecureField",
      Gallery.inputSection,
      Gallery.areaSection,
      "Checkbox and Toggle",
      "Picker — a choice from a fixed list",
      "DatePicker — a day, in the platform's own chooser",
      "SegmentedControl — one of a few, all on screen",
      "RadioGroup and Stepper — the platform's own, built where it has none",
      "Link — opens a URL, drawn as each platform draws a link",
      "Slider, ProgressBar, ActivityIndicator",
      "Layout — Spacer, Grow, Divider, nested Row and Column",
      "ZStack — children drawn over one another, last on top",
      "Grid — cells flow into columns, each as wide as its widest cell",
      Gallery.wrapSection,
      "IconButton — every curated icon, each with its label",
      "TabView — sections kept alive, switched with the platform's tab bar",
      "Image — the three content fits",
      "Scroll — horizontal, inside a vertical one",
      "ForEach — keyed, with a context menu on each row",
      "Provide — a theme scoped to one subtree",
      "SafeArea — a prop, because no toolkit models it as a widget",
      "Camera preview — live, in the app's own layout",
      "Platform — a view the platform's own code makes",
      "BuildInfo — this module's own, from git",
      "Errors — a handler that throws is reported, and the app carries on",
      "Effects — a ZIO effect, its result posted back to the UI thread",
      "Presented — Sheet and Alert are shown over the app, never inserted"
    ).foreach(h => check(s"section is on screen: $h", texts.contains(h)))

    check(
      "labels in every role",
      texts.contains("Title") && texts.contains("Body") &&
        texts.contains("Caption") && texts.contains("Secondary")
    )
    val labels = GtkInspect.findAll(GtkInspect.rootHandle)(GtkInspect.isLabel)
    def headings = labels.filter(GtkInspect.isHeading).map(GtkInspect.allTexts(_).mkString).toSet
    check(
      "a Title and a section's title are headings to a screen reader, and other labels are not",
      headings("Title") && headings("Label — every text role") && !headings("Body") && !headings("Caption"),
      headings.toString
    )
    locally {
      val row = labels.find(GtkInspect.allTexts(_).contains("Tap this row")).map(GtkInspect.parent)
      val label = labels.find(GtkInspect.allTexts(_).contains("Tap this label"))
      def tapped = GtkInspect.allTexts(GtkInspect.rootHandle).find(_.startsWith("Row tapped")).getOrElse("(none)")
      check(
        "a Row and a Label with onTap are buttons to a screen reader, and Tab stops on them",
        (row ++ label).size == 2 && (row ++ label).forall(GtkInspect.isPressable)
      )
      check(
        "and so is a Label that opens a page as well",
        labels.exists(l =>
          GtkInspect.allTexts(l).contains("A label with a page and a tap") && GtkInspect.isPressable(l)
        )
      )
      // Not by its answer: the Label in the Row has a Return of its own, for links in its text.
      row.foreach(GtkInspect.pressShortcut(_, "Return"))
      check(
        "Enter does nothing to a Row while the focus is elsewhere",
        tapped == "Row tapped 0 times",
        tapped
      )
      val pressed = row.exists(r => GtkInspect.focus(r) && GtkInspect.pressShortcut(r, "Return"))
      check("with the focus on the Row, Enter taps it", pressed && tapped == "Row tapped 1 times", tapped)
      val spaced = row.exists(GtkInspect.pressShortcut(_, "space"))
      check("and so does Space", spaced && tapped == "Row tapped 2 times", tapped)
    }
    check("a disabled button is on screen, not just a reachable state", texts.contains("Disabled"))

    // BuildInfo is generated per module, so this proves the gallery's own object was wired
    // in rather than another module's winning the classpath — which is exactly what used to
    // happen when all fourteen generated `buildinfo.BuildInfo`.
    check(
      "the gallery shows its own BuildInfo, not another module's",
      texts.exists(_.startsWith("thicket-gallery-shared ")),
      texts.filter(_.contains("thicket-")).toString
    )

    // Two entries: TextField and SecureField. The secure one is the invisible one, which is
    // the only observable difference between them.
    val entries = GtkInspect.findAll(root)(GtkInspect.isEntry)
    check("both text entries exist", entries.length >= 2, s"${entries.length} entries")
    check(
      "exactly one entry hides its characters",
      entries.count(e => !GtkInspect.entryVisible(e)) == 1,
      s"${entries.count(e => !GtkInspect.entryVisible(e))} invisible entries"
    )

    textInputChecks(root)

    check("a GtkSwitch for Toggle", GtkInspect.findAll(root)(GtkInspect.isSwitch).nonEmpty)
    check("a GtkScale for Slider", GtkInspect.findAll(root)(GtkInspect.isScale).nonEmpty)
    // The picker's options reach the real control, and the bound label proves the selection
    // round-tripped rather than the drop-down just existing.
    check("the Picker offers its options", texts.contains("Banana"), texts.filter(_.contains("an")).toString)
    check(
      "and the selection is bound",
      texts.exists(_.startsWith("Chose ")),
      texts.filter(_.startsWith("Chose")).toString
    )
    // Swapping a Picker's options keeps its selection and reports nothing.
    def clickButton(label: String) =
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label))
        .headOption.foreach(GtkInspect.click)
    def reports = GtkInspect.allTexts(root).find(_.startsWith("The picker reported")).getOrElse("")
    val reportsBefore = reports
    clickButton("Clear")
    clickButton("Swap the options")
    check(
      "swapping the options with nothing selected selects nothing",
      GtkInspect.allTexts(root).contains("(nothing selected)"),
      GtkInspect.allTexts(root).filter(t => t.startsWith("Chose") || t.contains("nothing")).toString
    )
    clickButton("Select last")
    clickButton("Swap the options")
    check(
      "swapping them with a selection keeps it",
      GtkInspect.allTexts(root).contains("Chose Cherry (index 2)"),
      GtkInspect.allTexts(root).filter(_.startsWith("Chose")).toString
    )
    check(
      "and no swap reported a choice the user did not make",
      reports == reportsBefore,
      s"$reportsBefore -> $reports"
    )

    // DatePicker: a GtkMenuButton whose popover holds a GtkCalendar. Read back out of the
    // calendar itself, then a day is chosen the way a click does — "day-selected" — so the
    // bound label proves the choice went through the renderer and back to the app.
    val datePickers = GtkInspect.findAll(root)(w => GtkInspect.isMenuButton(w) && GtkInspect.calendarOf(w).nonEmpty)
    check("one GtkMenuButton with a GtkCalendar", datePickers.length == 1, datePickers.length.toString)
    datePickers.headOption.foreach { button =>
      GtkInspect.calendarOf(button).foreach { cal =>
        val start = Gallery.firstDue
        check(
          "the calendar shows the model's date, leap day and all",
          GtkInspect.calendarDate(cal) == (start.year, start.month, start.day),
          GtkInspect.calendarDate(cal).toString
        )
        val before = GtkInspect.menuButtonLabel(button)
        check("the button shows a date", before.nonEmpty, before)
        GtkInspect.chooseDay(cal, 2029, 1, 31)
        check(
          "choosing a day reaches the app",
          GtkInspect.allTexts(root).contains("Due 2029-01-31"),
          GtkInspect.allTexts(root).filter(_.startsWith("Due")).toString
        )
        check(
          "and the button shows the new date",
          GtkInspect.menuButtonLabel(button) != before,
          s"$before -> ${GtkInspect.menuButtonLabel(button)}"
        )
        // The calendar's own next-month arrow, clicked as the user would. Browsing is not
        // choosing: the app's date must not move (review 2026-10-20, P2-25).
        val arrows = GtkInspect.findAll(cal)(w => GtkInspect.isButton(w) && GtkInspect.buttonIconName(w).nonEmpty)
        val shownBefore = GtkInspect.calendarDate(cal)
        arrows.find(a => GtkInspect.buttonIconName(a).contains("end")).foreach(GtkInspect.click)
        check(
          "the calendar's own arrow moves it to the next month",
          GtkInspect.calendarDate(cal) != shownBefore,
          s"$shownBefore -> ${GtkInspect.calendarDate(cal)}"
        )
        check(
          "browsing to the next month does not choose a date",
          GtkInspect.allTexts(root).contains("Due 2029-01-31"),
          GtkInspect.allTexts(root).filter(_.startsWith("Due")).toString
        )
      }
    }

    // SegmentedControl: a `linked` box of grouped toggle buttons. Asked of the real
    // buttons — which one GTK says is active — and then clicked for real, so the bound
    // label proves the choice went through the renderer's handler and back.
    val segmented = GtkInspect.findAll(root)(w =>
      GtkInspect.hasCssClass(w, "linked") && GtkInspect.children(w).nonEmpty &&
        GtkInspect.children(w).forall(GtkInspect.isToggleButton)
    )
    check("one linked box of toggle buttons", segmented.length == 1, segmented.length.toString)
    segmented.headOption.foreach { box =>
      val segs = GtkInspect.children(box)
      def active = segs.map(GtkInspect.toggleActive)
      check(
        "a segment per option, in order",
        segs.map(GtkInspect.allTexts) == Gallery.spans.map(List(_)),
        segs.map(GtkInspect.allTexts).toString
      )
      check("the model's selection is the active segment", active == List(false, true, false), active.toString)
      GtkInspect.click(segs(2))
      check("clicking a segment makes it the only one active", active == List(false, false, true), active.toString)
      check(
        "and reaches the app",
        GtkInspect.allTexts(root).contains("Showing a Month"),
        GtkInspect.allTexts(root).filter(_.startsWith("Showing")).toString
      )
    }

    // Links. Clicked for real — "clicked" is emitted on the widget — with the opener
    // swapped for a recorder, so the check proves a click reaches the URL without launching
    // a browser on this machine. That GtkUriLauncher then opens it is not exercised here.
    val opened = GtkInspect.interceptUrls()
    val links = GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.hasCssClass(w, "link"))
    check(
      "both links are GtkButtons drawn as links",
      links.length == 2,
      links.map(GtkInspect.allTexts).toString
    )
    links.find(l => GtkInspect.allTexts(l) == List("thicket on GitHub")).foreach { l =>
      GtkInspect.click(l)
      check("clicking a link opens its URL", opened.toList == List(Gallery.repoUrl), opened.toString)
    }
    links.find(l => GtkInspect.allTexts(l) == List("Apache License 2.0")).foreach { l =>
      GtkInspect.click(l)
      check("a link with a tap opens its URL", opened.lastOption.contains(Gallery.licenceUrl), opened.toString)
      check(
        "and runs the tap as well",
        GtkInspect.allTexts(root).contains("The licence link was tapped 1 times"),
        GtkInspect.allTexts(root).filter(_.contains("licence")).toString
      )
    }

    // Grid: a GtkGrid whose cells are where their order says, read back from GTK with
    // gtk_grid_query_child. Then a row is inserted in the middle by clicking the real button,
    // and the cells after it must have moved down a row.
    // Ours, not any GtkGrid: GtkCalendar — the DatePicker's popover — is built from one,
    // and the first version of this check found that instead.
    val grids = GtkInspect.findAll(root)(g => GtkInspect.isGrid(g) && GtkInspect.allTexts(g).contains("Typed above"))
    check("the Grid is a GtkGrid", grids.length == 1, grids.length.toString)
    grids.headOption.foreach { grid =>
      def cells = GtkInspect.children(grid).map(c => (GtkInspect.allTexts(c).mkString, GtkInspect.gridCell(grid, c)))
      def at(text: String) = cells.find(_._1 == text).map(_._2)
      check(
        "cells flow row by row into two columns",
        at("Typed above").contains((0, 0)) && at("Volume").contains((0, 1)) && at("4.0").contains((1, 1)) &&
          at("short").contains((1, 2)),
        cells.toString
      )
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Insert a row"))
        .headOption.foreach(GtkInspect.click)
      check(
        "a row inserted in the middle lands there",
        at("Inserted").contains((0, 1)) && at("a whole row").contains((1, 1)),
        cells.toString
      )
      check(
        "and every cell after it moves down a row",
        at("Volume").contains((0, 2)) && at("short").contains((1, 3)),
        cells.toString
      )
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Remove the row"))
        .headOption.foreach(GtkInspect.click)
      check(
        "and removing it moves them back",
        at("Volume").contains((0, 1)) && at("Inserted").isEmpty,
        cells.toString
      )
    }

    // A Row that wraps, which GTK has no widget of: where its children are, as GTK allocated them.
    val wraps =
      GtkInspect.findAll(root)(w =>
        GtkInspect.children(w).exists(c => GtkInspect.isButton(c) && GtkInspect.allTexts(c) == List(Gallery.meals.head))
      )
    check("one wrapping Row", wraps.length == 1, wraps.length.toString)
    wraps.headOption.foreach { row =>
      def problem(rtl: Boolean) = {
        val (_, _, w, h) = GtkInspect.boundsIn(row, row)
        Gallery.wrapProblem(GtkInspect.children(row).map(GtkInspect.boundsIn(row, _)), w, h, gap = 8, slack = 1, rtl)
      }
      def press(text: String) =
        GtkInspect
          .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(text))
          .headOption.foreach(GtkInspect.click)
      def names = GtkInspect.children(row).flatMap(GtkInspect.allTexts)
      check(
        "what does not fit in it goes on to another line",
        problem(rtl = false).isEmpty,
        problem(rtl = false).toString
      )
      val mirrored = GtkInspect.rightToLeft(row)(problem(rtl = true))
      check("and from the right in a right-to-left language", mirrored.isEmpty, mirrored.toString)
      press("One more meal")
      check(
        "one shown later is where it is written",
        names.slice(3, 5) == List("or", Gallery.lateMeal),
        names.toString
      )
      press(Gallery.lateMeal)
      val chosen = GtkInspect.allTexts(root).find(_.startsWith("Chosen"))
      check("and can be pressed there", chosen.contains(s"Chosen: ${Gallery.lateMeal}"), chosen.toString)
      press("Take it out")
      check("and goes again", !names.contains(Gallery.lateMeal), names.toString)
    }

    // IconButton: a GtkButton showing a theme icon. For every curated icon: the button carries
    // the mapped name, the installed theme can actually draw it (not GTK's missing-image
    // icon), and the label reaches the tooltip. Then one is clicked for real.
    // Ours, by label: GtkCalendar (the DatePicker's popover) has icon buttons of its own for
    // its month and year arrows, and the first version of this count included them.
    val ourLabels = Icon.curated.map(_.toString).toSet + "Delete (disabled)"
    val iconButtons = GtkInspect.findAll(root)(w =>
      GtkInspect.isButton(w) && GtkInspect.buttonIconName(w).nonEmpty && ourLabels(GtkInspect.tooltip(w))
    )
    val byLabel = iconButtons.map(b => GtkInspect.tooltip(b) -> b).toMap
    check(
      "an icon button per curated icon, plus the disabled one",
      iconButtons.length == Icon.curated.size + 1,
      iconButtons.map(b => s"${GtkInspect.buttonIconName(b)}[${GtkInspect.tooltip(b)}]").toString
    )
    val wrong = Icon.curated.filterNot { i =>
      byLabel
        .get(i.toString).exists(b =>
          GtkInspect.buttonIconName(b) == GtkInspect.iconName(i) && GtkInspect.themeHasIcon(b, GtkInspect.iconName(i))
        )
    }
    check(
      "each shows its mapped icon, and the theme can draw every one",
      wrong.isEmpty,
      wrong.map(i => s"$i -> ${GtkInspect.iconName(i)}").toString
    )
    byLabel.get("Share").foreach(GtkInspect.click)
    check(
      "a tap reaches the app",
      GtkInspect.allTexts(root).contains("Tapped Share"),
      GtkInspect.allTexts(root).filter(_.startsWith("Tapped")).toString
    )

    // TabView: an AdwViewStack with an AdwViewSwitcherBar. The pages carry the titles and the
    // mapped icons; every tab's content is mounted; and a tab is switched the way a user does,
    // by clicking the switcher bar's own button.
    {
      val entries = GtkInspect.rendererEntries
      val heard = Gallery.heardFromTabsLeaving(GtkInspect.renderer)
      check("leaving a screen with tabs doesn't change the app's tab", heard == Nil, s"heard ${heard.reverse}")
      check(
        "and leaves nothing in the renderer's tables",
        GtkInspect.rendererEntries == entries,
        s"$entries before, ${GtkInspect.rendererEntries} after"
      )
    }
    {
      val sheets = GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Scoped red"))
        .flatMap(GtkInspect.colourSheet)
      check(
        "a themed button has the theme's background and the text colour that goes with it",
        sheets.exists(s => s.contains("background-color: rgb(176,48,48)") && s.contains("\n  color:")),
        sheets.toString
      )
      val before = GtkInspect.liveCssProviders
      val takeDown = Gallery.themedButtons(GtkInspect.renderer, 300)
      val during = GtkInspect.liveCssProviders
      takeDown()
      check(
        "300 buttons in one theme share a stylesheet, which goes with them",
        during == before + 1 && GtkInspect.liveCssProviders == before,
        s"$before before, $during with them, ${GtkInspect.liveCssProviders} after"
      )
    }
    val viewStacks = GtkInspect.findAll(root)(GtkInspect.isViewStack)
    check(
      "one AdwViewStack, with a switcher bar beside it",
      viewStacks.length == 1 && GtkInspect.findAll(root)(GtkInspect.isViewSwitcherBar).length == 1,
      s"${viewStacks.length} viewStacks"
    )
    viewStacks.headOption.foreach { stack =>
      val pages = GtkInspect.stackPages(stack)
      check(
        "the pages are the tabs, in order, with their mapped icons",
        pages.map(_._1) == Gallery.tabTitles &&
          pages.map(_._2) == List(Icon.Home, Icon.Mail, Icon.Settings).map(GtkInspect.iconName),
        pages.map(p => s"${p._1}/${p._2}").toString
      )
      check(
        "every tab's content is mounted, not only the visible one's",
        List("home", "mail", "settings").forall(t => GtkInspect.allTexts(stack).contains(s"The $t tab's content")),
        GtkInspect.allTexts(stack).toString
      )
      // The gallery starts on Mail, index 1, not the stack's default first page.
      check(
        "the app's initial tab is the visible page, not the stack's default",
        pages
          .lift(1).exists(_._3 == GtkInspect.visiblePage(stack)) && GtkInspect.allTexts(root).contains("Showing tab 1"),
        GtkInspect.allTexts(root).filter(_.startsWith("Showing")).toString
      )
      val bar = GtkInspect.findAll(root)(GtkInspect.isViewSwitcherBar).head
      GtkInspect
        .findAll(bar)(w => GtkInspect.isToggleButton(w) && GtkInspect.allTexts(w).contains("Settings"))
        .headOption.foreach(GtkInspect.click)
      check(
        "clicking the bar's Settings button shows that page",
        pages.lift(2).exists(_._3 == GtkInspect.visiblePage(stack))
      )
      check(
        "and reaches the app, as its index",
        GtkInspect.allTexts(root).contains("Showing tab 2"),
        GtkInspect.allTexts(root).filter(_.startsWith("Showing")).toString
      )
      // AdwViewStack can only append, so a tab inserted mid-list is placed by taking the later
      // pages out and adding them back: the order, the titles and the content must all survive.
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Add a tab in the middle"))
        .headOption.foreach(GtkInspect.click)
      val after = GtkInspect.stackPages(stack)
      check(
        "a tab inserted in the middle lands there, and the others keep their order",
        after.map(_._1) == List("Home", "Extra", "Mail", "Settings"),
        after.map(_._1).toString
      )
      check(
        "the user stays on Settings, and the app is told its new index",
        GtkInspect.visiblePage(stack) == after.last._3 && GtkInspect.allTexts(root).contains("Showing tab 3"),
        GtkInspect.allTexts(root).filter(_.startsWith("Showing")).toString
      )
      check(
        "and every tab still has its content",
        List("home", "extra", "mail", "settings").forall(t =>
          GtkInspect.allTexts(stack).contains(s"The $t tab's content")
        ),
        GtkInspect.allTexts(stack).toString
      )
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Remove the extra tab"))
        .headOption.foreach(GtkInspect.click)
      check(
        "and removing it restores the three",
        GtkInspect.stackPages(stack).map(_._1) == Gallery.tabTitles,
        GtkInspect.stackPages(stack).map(_._1).toString
      )
    }

    check("a GtkProgressBar", GtkInspect.findAll(root)(GtkInspect.isProgressBar).nonEmpty)

    // Layout (review 2026-10-20, P1-4, P2-26): Grow along the parent's main axis.
    def labelled(t: String) = GtkInspect.findAll(root)(w => GtkInspect.isLabel(w) && GtkInspect.allTexts(w) == List(t))
    val spacers = GtkInspect.findAll(root)(w =>
      GtkInspect.children(w).isEmpty && !GtkInspect.isLabel(w) && GtkInspect.expands(w) != (false, false) &&
        GtkInspect.allTexts(w).isEmpty && GtkInspect.naturalWidth(w) == 0 && GtkInspect.naturalHeight(w) == 0
    )
    check(
      "a Spacer in a Row expands across, one in a Column expands down",
      spacers.map(GtkInspect.expands).toSet == Set((true, false), (false, true)),
      spacers.map(GtkInspect.expands).toString
    )
    check(
      "a grown label in a Row expands across only",
      labelled("grown").map(GtkInspect.expands) == List((true, false)),
      labelled("grown").map(GtkInspect.expands).toString
    )
    check(
      "Start, Center and End labels sit where they say",
      // The last of each: the Spinner section's button is labelled "Start" too.
      List("Start", "Center", "End").flatMap(t => labelled(t).lastOption.map(GtkInspect.labelXAlign)) ==
        List(0.0f, 0.5f, 1.0f),
      List("Start", "Center", "End").map(t => t -> labelled(t).map(GtkInspect.labelXAlign)).toString
    )
    // A scroller's padding insets its content: it is on the child, not the scrolled window.
    val hscroll =
      GtkInspect.findAll(root)(w => GtkInspect.findScroller(w).contains(w) && GtkInspect.allTexts(w).contains("col 0"))
    // The innermost: the whole screen is inside a vertical Scroll too.
    hscroll.lastOption.foreach { s =>
      val content = GtkInspect.findAll(s)(w => GtkInspect.marginStart(w) == 8)
      check(
        "a padded Scroll insets its content, and not itself",
        GtkInspect.marginStart(s) == 0 && content.nonEmpty,
        s"scroller ${GtkInspect.marginStart(s)}, content margins ${content.size}"
      )
    }
    check("an indeterminate ProgressBar keeps a pulse timer running", GtkInspect.liveTimers >= 1)

    // Image: one GtkPicture per fit, each with something to paint — the bytes-backed one
    // included, so a decode that produced nothing would show.
    val pictures = GtkInspect.findAll(root)(GtkInspect.isPicture).map(GtkInspect.pictureState)
    check(
      "the three content fits, each with a picture to paint",
      List("Contain", "Cover", "Fill").forall(f => pictures.contains((f, true))),
      pictures.toString
    )

    // ZStack is a GtkOverlay. Child order is paint order, so the badge being *last* is the
    // claim that it is drawn on top; and the stack's size is the largest child's, which is
    // what `measure` on every overlay buys — without it a GtkOverlay with no main child
    // measures 0x0 and the whole section collapses.
    // Not the TextArea's overlay, which holds its placeholder.
    val stacks =
      GtkInspect.findAll(root)(w => GtkInspect.isOverlay(w) && GtkInspect.findAll(w)(GtkInspect.isTextView).isEmpty)
    check("two GtkOverlays for the two ZStacks", stacks.length == 2, s"${stacks.length} overlays")
    stacks.headOption.foreach { badge =>
      val kids = GtkInspect.children(badge)
      check(
        "the badge is the last child, so painted on top",
        kids.lastOption.exists(k => GtkInspect.allTexts(k).exists(_.endsWith(" rows"))),
        kids.map(GtkInspect.allTexts).toString
      )
      check(
        "the badge sits top-trailing",
        kids.lastOption.map(GtkInspect.placement).contains(("End", "Start")),
        kids.map(GtkInspect.placement).toString
      )
      val (w, h) = (GtkInspect.naturalWidth(badge), GtkInspect.naturalHeight(badge))
      val (cw, ch) = (kids.map(GtkInspect.naturalWidth).max, kids.map(GtkInspect.naturalHeight).max)
      check(
        "the stack is as large as its largest child",
        w == cw && h == ch && w > 0 && h > 0,
        s"stack ${w}x$h, largest child ${cw}x$ch"
      )
    }
    stacks.lift(1).foreach { centred =>
      val kids = GtkInspect.children(centred)
      check(
        "the spinner is over its content, centred",
        kids.length == 2 && GtkInspect.isSpinner(kids(1)) && GtkInspect.placement(kids(1)) == ("Center", "Center"),
        kids.map(GtkInspect.placement).toString
      )
    }

    // The ForEach rows each carry a context menu, so there is one popover per row.
    val popovers = GtkInspect.findAll(root)(GtkInspect.isPopover)
    check("one context-menu popover per row", popovers.length >= 3, s"${popovers.length} popovers")
    check(
      "the popovers hold the menu's items",
      popovers.exists(p => GtkInspect.allTexts(p).contains("Remove"))
    )

    // Presented widgets must *not* be in the tree until asked for — the property that makes
    // them presented rather than inserted.
    check(
      "no sheet or alert before it is asked for",
      !texts.contains("A presented container with a live subtree inside it.")
    )

    check(
      "a ZIO effect's result reached the screen through UiThread",
      texts.contains(Gallery.effectResult),
      texts.filter(t => t.startsWith("Load") || t == "Failed").toString
    )

    robustness(root)

    // The gallery styles more widgets than any other screen, so it is the best place to
    // notice a stylesheet GTK cannot parse (#30).
    check(
      "no CSS the renderer wrote failed to parse",
      GtkInspect.cssParseErrors == 0L,
      s"${GtkInspect.cssParseErrors} CSS parse errors"
    )

    radioStepperChecks(root)
    platformChecks(root)
    previewChecks(root)
    storageChecks(root)(
      textAreaChecks(root)(
        largePictureChecks(root)(
          deviceChecks(root)(
            locationChecks(root)(
              motionChecks(root)(noticeChecks(root)(clipboardChecks(root)(pickerChecks(root)(presentedAndNav(root)))))
            )
          )
        )
      )
    )
  }

  /** RadioGroup and Stepper on GTK (`docs/12` §12.2a): grouped `GtkCheckButton`s and `GtkSpinButton`s, each driven as
    * the user would, with the bound labels proving the value went round.
    */
  private def radioStepperChecks(root: Ptr[GtkWidget]): Unit = {
    def texts = GtkInspect.allTexts(root)
    def radios =
      Gallery.sizes.flatMap(label =>
        GtkInspect.findAll(root)(w => GtkInspect.isCheckButton(w) && GtkInspect.allTexts(w) == List(label))
      )
    def active = radios.map(GtkInspect.checkActive)
    check(
      "RadioGroup: one GtkCheckButton per option, the model's choice active",
      radios.length == 3 && active == List(false, true, false) && texts.contains(Gallery.sizeLabel(1)),
      s"${radios.length} buttons; active $active"
    )
    radios.lift(2).foreach(GtkInspect.checkClick)
    check(
      "RadioGroup: choosing another reports it, and the group lets only it be active",
      active == List(false, false, true) && texts.contains(Gallery.sizeLabel(2)),
      s"active $active; ${texts.filter(_.startsWith("Size"))}"
    )
    val spins = GtkInspect.findAll(root)(GtkInspect.isSpinButton)
    check(
      "Stepper: a GtkSpinButton each, showing its value to its step's precision",
      spins.map(GtkInspect.spinText) == List("2", "1.50"),
      spins.map(GtkInspect.spinText).toString
    )
    spins.foreach(GtkInspect.spinStep(_, forward = true))
    check(
      "Stepper: + moves each a step, and the app hears it",
      texts.contains("Count: 3") && texts.contains("Amount: 1.75"),
      texts.filter(t => t.startsWith("Count") || t.startsWith("Amount")).toString
    )
    spins.headOption.foreach(sb => (1 to 4).foreach(_ => GtkInspect.spinStep(sb, forward = true)))
    check(
      "Stepper: it stops at its maximum",
      spins.headOption.map(GtkInspect.spinValue).contains(5.0) && texts.contains("Count: 5"),
      s"${spins.headOption.map(GtkInspect.spinValue)}; ${texts.filter(_.startsWith("Count"))}"
    )
  }

  /** The Platform section's view on GTK: a plain `GtkLabel`, made here, outside the renderer, as a camera preview's
    * module would make its widget (docs/17 §17.3). It records what it made and what it was told to release.
    */
  final private class NativeLabel(text: String) extends GtkPlatformView {

    val description = "A native label"

    def create(): Ptr[GtkWidget] = {
      val w = Zone(gtk_label_new(toCString(text)))
      NativeLabel.made += w
      if NativeLabel.made.length > 2 then NativeLabel.made.remove(0, NativeLabel.made.length - 2)
      w
    }

    /** Reads the label's text back: the renderer must release the widget while it is still alive. */
    override def release(widget: Ptr[GtkWidget]): Unit =
      NativeLabel.released += (widget -> GtkInspect.allTexts(widget))

  }

  private object NativeLabel {

    val made = mutable.ArrayBuffer.empty[Ptr[GtkWidget]]
    val released = mutable.ArrayBuffer.empty[(Ptr[GtkWidget], List[String])]

  }

  /** The embedding point (docs/17 §17.3): the widget the host's view made is the one in the window, a view GTK has
    * nothing for says so, and replacing the view releases the old widget before it goes.
    */
  private def platformChecks(root: Ptr[GtkWidget]): Unit = {
    def inWindow(w: Ptr[GtkWidget]) = GtkInspect.findAll(root)(_ == w).nonEmpty
    val first = NativeLabel.made.headOption
    check(
      "Platform: the GtkLabel the host's view made is in the window, with its text",
      NativeLabel.made.length == 1 && first.exists(w =>
        inWindow(w) && GtkInspect.isLabel(w) && GtkInspect.allTexts(w) == List(Gallery.nativeLabelText(1))
      ),
      s"made ${NativeLabel.made.length}; in the window ${first.map(inWindow)}; texts ${first.map(GtkInspect.allTexts)}"
    )
    val nowhere = s"${Gallery.nowhere.description}: not available on GTK"
    check(
      "Platform: a view GTK has nothing for says so",
      GtkInspect.allTexts(root).contains(nowhere),
      GtkInspect.allTexts(root).filter(_.contains("not available")).toString
    )
    val entries = GtkInspect.rendererEntries
    GtkInspect
      .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Make the native view again"))
      .headOption.foreach(GtkInspect.click)
    val second = NativeLabel.made.lift(1)
    check(
      "Platform: a new view makes a new widget, in the old one's place",
      NativeLabel.made.length == 2 && second.exists(w =>
        inWindow(w) && GtkInspect.allTexts(w) == List(Gallery.nativeLabelText(2))
      ) && !GtkInspect.allTexts(root).contains(Gallery.nativeLabelText(1)),
      s"made ${NativeLabel.made.length}; texts ${GtkInspect.allTexts(root).filter(_.startsWith("A native"))}"
    )
    check(
      "Platform: and the old widget was released, while it was still alive",
      NativeLabel.released.toList == first.toList.map(_ -> List(Gallery.nativeLabelText(1))),
      s"released ${NativeLabel.released.map(_._2)}"
    )
    check(
      "Platform: replacing the view leaves the renderer's tables as they were",
      GtkInspect.rendererEntries == entries,
      s"$entries before, ${GtkInspect.rendererEntries} after"
    )
  }

  /** The camera preview on GTK (`docs/17`): unavailable, and saying so in its status, in its widget and in a capture's
    * answer.
    */
  private def previewChecks(root: Ptr[GtkWidget]): Unit = {
    def texts = GtkInspect.allTexts(root)
    val status = CameraPreviewDemo.statusLabel(running = false, Availability.Unavailable(noPreview))
    check(
      "Preview: the status says it is stopped and why",
      texts.contains(status),
      texts.filter(_.startsWith("Preview")).toString
    )
    val widget = s"Camera preview ($noPreview): not available on GTK"
    check(
      "Preview: its widget says it is not available on GTK",
      texts.contains(widget),
      texts.filter(_.startsWith("Camera preview")).toString
    )
    GtkInspect
      .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Take from the preview"))
      .headOption.foreach(GtkInspect.click)
    check(
      "Preview: a capture answers no photo",
      GtkInspect.allTexts(root).contains(CameraPreviewDemo.photoLabel(Some(None))),
      GtkInspect.allTexts(root).filter(_.contains("photo")).toString
    )
  }

  /** Lifecycle and permissions on GTK (docs/16 §16.10 item 3). The window is hidden and shown again through GTK, so the
    * state comes from the real map and unmap; minimising needs a window manager, which Xvfb does not have. On GTK every
    * permission is granted without asking, on the UI thread. The terminate hook is checked once the main loop has
    * ended, in `main`.
    */
  /** The Leaving section: a desktop gives work all the time it wants, and has no app switcher's picture to hide. */
  private def leavingChecks(root: Ptr[GtkWidget]): Unit = {
    def button(label: String) =
      GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
    def says(t: String) = GtkInspect.allTexts(root).contains(t)
    GtkInspect.click(button("Start the work"))
    val started = says(LeavingDemo.running)
    GtkInspect.click(button("Finish the work"))
    check("leaving: work is started and finished", started && says(LeavingDemo.finished))
    check(
      "leaving: no app switcher to hide from, and the section says so",
      says(s"App switcher: ${LeavingDemo.noHiding}") && !GtkInspect.isSensitive(button("Hide in the switcher"))
    )
  }

  /** The App lock and connection section: GNetworkMonitor's word is on screen; nobody to ask for, so no lock. */
  private def accessChecks(root: Ptr[GtkWidget]): Unit = {
    def button(label: String) =
      GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
    def says(t: String) = GtkInspect.allTexts(root).contains(t)
    val connection = AccessDemo.connectionLabel(GtkNetwork.state.now)
    println(s"[gallery] $connection")
    check("access: the section shows the connection GNetworkMonitor reports", says(connection))
    check(
      "access: a desktop has nobody to ask for: the section says so, and the lock is off and cannot be turned on",
      says(s"Owner: ${AccessDemo.noOwner}") && says(AccessDemo.lockLabel(on = false, locked = false)) &&
        says(AccessDemo.secret) && !GtkInspect.isSensitive(button("Lock on"))
    )
  }

  /** The Notifications section. The desktop's own part, showing one and saying it was opened, is played here: what it
    * would activate is activated.
    */
  private def noticeChecks(root: Ptr[GtkWidget])(next: => Unit): Unit = {
    def click(label: String): Unit =
      GtkInspect.click(
        GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).head
      )
    def says(t: String) = GtkInspect.allTexts(root).contains(t)
    // One left by an earlier run of the app: nothing was sent in this one.
    GtkNotifications.testing.open("earlier")
    check(
      "notifications: one opened before any was sent is heard",
      says(NoticesDemo.openedLabel("earlier"))
    )
    click("Notify now")
    GtkNotifications.testing.open(NoticesDemo.now.id)
    check(
      "notifications: one opened is heard, and the section says which",
      says(NoticesDemo.openedLabel(NoticesDemo.now.id))
    )
    click("Notify in 5 s")
    val one = GtkNotifications.testing.waiting
    click("Take them down")
    val none = GtkNotifications.testing.waiting
    check("notifications: one still to come is kept, until taken down", one == 1 && none == 0, s"$one, then $none")
    GtkNotifications.schedule(NoticesDemo.later, System.currentTimeMillis() + 300)
    GtkApp.postToUiAfter(200) { () =>
      val early = GtkNotifications.testing.waiting
      GtkApp.postToUiAfter(400) { () =>
        val late = GtkNotifications.testing.waiting
        check("notifications: it is sent at its time", early == 1 && late == 0, s"$early waiting, then $late")
        GtkNotifications.cancelAll()
        next
      }
    }
  }

  private def deviceChecks(root: Ptr[GtkWidget])(next: => Unit): Unit =
    Gallery.currentDevice match {
      case None =>
        check("the GTK host provides lifecycle and permissions", false, "Gallery.currentDevice is None")
        next
      case Some(demo) =>
        leavingChecks(root)
        accessChecks(root)
        import sn.gnome.gtk4.internal.{GtkWindow, gtk_widget_set_visible, gtk_window_present}
        val window = GtkInspect.windowHandle
        def onScreen(t: String) = GtkInspect.allTexts(root).contains(t)
        check(
          "the app is in the foreground while its window is shown, and the section says so",
          GtkApp.shown && GtkLifecycle.state.now == AppState.Foreground &&
            onScreen(DeviceDemo.stateLabel(AppState.Foreground)) && onScreen(DeviceDemo.returnsLabel(0)),
          s"shown ${GtkApp.shown}, ${GtkLifecycle.state.now}; " + GtkInspect
            .allTexts(root).filter(_.startsWith("The app"))
        )
        gtk_widget_set_visible(window, 0.asInstanceOf[sn.gnome.glib.internal.gboolean])
        when(100)(GtkLifecycle.state.now == AppState.Background) {
          check(
            "hiding the window puts the app in the background",
            !GtkApp.shown && GtkLifecycle.state.now == AppState.Background &&
              onScreen(DeviceDemo.stateLabel(AppState.Background)),
            s"shown ${GtkApp.shown}, ${GtkLifecycle.state.now}"
          )
          gtk_window_present(window.asInstanceOf[Ptr[GtkWindow]])
          when(250)(GtkLifecycle.state.now == AppState.Foreground) {
            check(
              "showing it again brings the app to the foreground, once",
              GtkApp.shown && onScreen(DeviceDemo.stateLabel(AppState.Foreground)) &&
                onScreen(DeviceDemo.returnsLabel(1)),
              s"shown ${GtkApp.shown}, ${GtkLifecycle.state.now}, returns ${demo.returns.now}"
            )
            terminateHook = Some(GtkLifecycle.onTerminate(() => terminated = true))
            GtkInspect
              .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Ask for notifications"))
              .headOption.foreach(GtkInspect.click)
            val synchronous = demo.notifications.now
            when(50)(demo.notifications.now != DeviceDemo.asking) {
              check(
                "asking for a permission answers Granted, on a later turn of the main loop",
                synchronous == DeviceDemo.asking && onScreen("Notifications: Granted"),
                s"right after the click: $synchronous; now ${demo.notifications.now}"
              )
              next
            }
          }
        }
    }

  /** Location on GTK (docs/16 §16.9, decision 7): no location service yet, so the section says why, "Use my location"
    * changes nothing, and no position ever arrives.
    */
  private def locationChecks(root: Ptr[GtkWidget])(next: => Unit): Unit = {
    Gallery.currentLocation match {
      case None =>
        check("the GTK host provides a Location", false, "Gallery.currentLocation is None")
      case Some(demo) =>
        GtkInspect
          .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Use my location"))
          .headOption.foreach(GtkInspect.click)
        val texts = GtkInspect.allTexts(root)
        val unavailable = LocationDemo.availabilityLabel(Availability.Unavailable(GalleryGtk.noLocation))
        check(
          "location says it is unavailable on the desktop, and asking for it changes nothing",
          texts.contains(unavailable) && texts.contains(
            LocationDemo.waiting
          ) && demo.position.now == LocationDemo.waiting,
          texts.filter(t => t.startsWith("Location") || t.startsWith("Position")).toString
        )
    }
    next
  }

  /** Motion on GTK (docs/16 §16.9, decision 7): no sensors yet, so the section says so and no reading arrives. */
  private def motionChecks(root: Ptr[GtkWidget])(next: => Unit): Unit = {
    Gallery.currentMotion match {
      case None =>
        check("the GTK host provides Motion", false, "Gallery.currentMotion is None")
      case Some(_) =>
        val texts = GtkInspect.allTexts(root)
        val expected = MotionDemo.sensorsLabel(Sensor.values.toList.map(_ -> Availability.Unavailable(noMotion)))
        check(
          "motion says the desktop has no sensors, and shows no reading",
          texts.contains(expected) && texts.contains(MotionDemo.noAcceleration) &&
            texts.contains(MotionDemo.noRotation) && texts.contains(MotionDemo.noAttitude),
          texts.filter(t => t.startsWith("Sensors") || t.startsWith("Acceleration")).toString
        )
    }
    next
  }

  /** The clipboard and haptics on GTK (docs/16 §16.10 item 5). "Copy" then "Paste", twice, through `GdkClipboard`: each
    * paste must show that round's copy, so a clipboard that kept the first text, or never took one, fails. The read is
    * asynchronous, so each check waits for the label to change, letting the main loop run.
    */
  private def clipboardChecks(root: Ptr[GtkWidget])(next: => Unit): Unit =
    Gallery.currentClipboard match {
      case None =>
        check("the GTK host provides a clipboard", false, "Gallery.currentClipboard is None")
        next
      case Some(demo) =>
        def press(label: String) =
          GtkInspect
            .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label))
            .headOption.foreach(GtkInspect.click)
        def round(n: Int)(andThen: => Unit): Unit = {
          val before = demo.pasted.now
          press("Copy")
          press("Paste")
          when(50)(demo.pasted.now != before) {
            val expected = ClipboardDemo.pastedLabel(demo.lastCopied)
            check(
              s"copy $n, then paste: the clipboard gives back that copy",
              demo.lastCopied.exists(_.endsWith(s"copy $n")) && GtkInspect.allTexts(root).contains(expected),
              s"copied ${demo.lastCopied}; ${demo.pasted.now}"
            )
            andThen
          }
        }
        round(1) {
          round(2) {
            check(
              "haptics say the desktop has none",
              GtkInspect.allTexts(root).contains(ClipboardDemo.hapticsLabel(Availability.Unavailable(noHaptics))),
              demo.hapticsLabel
            )
            next
          }
        }
    }

  /** The pickers on GTK (docs/16 §16.10 item 5), answered as a user would: the self-test finds the file chooser among
    * the app's windows (in-process, since `main` turns the portal off), sets a file on it, and accepts or cancels. Each
    * pick must come back as a copy in the app's cache holding the original's bytes; the save must write the file the
    * chooser was given.
    */
  private def pickerChecks(root: Ptr[GtkWidget])(next: => Unit): Unit =
    Gallery.currentPickers match {
      case None =>
        check("the GTK host provides the pickers", false, "Gallery.currentPickers is None")
        next
      case Some(demo) =>
        import java.nio.file.{Files, Path}
        val dir = Files.createTempDirectory("thicket-gallery-pickers")
        val photoFile = Path.of(Gallery.logo).toAbsolutePath
        val docFile = dir.resolve("thicket-test.txt")
        Files.write(docFile, "a test document\n".getBytes("UTF-8"))
        // In GTK 4 a file that does not exist yet only sets the save chooser's folder; the suggested name stays.
        val saveTo = dir.resolve(PickersDemo.savedName)
        val cache = storage.dirs.cache
        def press(label: String) =
          GtkInspect
            .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label))
            .headOption.foreach(GtkInspect.click)
        def same(
          a: Path,
          b: Path
        ) = Files.readAllBytes(a).sameElements(Files.readAllBytes(b))
        // The chooser, once it is up: answered with `file` (accept) or none (cancel). It loads its folder after it
        // appears, and an accept before the file is selected is ignored, so the answer is repeated until it closes.
        // `ready`: what must have happened before the answer, so a check on the open chooser runs first.
        def answer(
          file:  Option[Path],
          ready: => Boolean = true
        )(
          andThen: => Unit
        ): Unit = {
          def attempt(left: Int): Unit =
            PickerDriver.chooser match {
              case None                 => andThen
              case Some(_) if left == 0 =>
                check("the file chooser took the answer", false, s"still up after the answers; file $file")
                andThen
              case Some(d) =>
                PickerDriver.respond(d, file)
                GtkApp.postToUiAfter(300)(() => attempt(left - 1))
            }
          when(150)(PickerDriver.chooser.isDefined && ready) {
            if PickerDriver.chooser.isEmpty then check("the file chooser appeared", false, "no GtkFileChooserDialog")
            // A second, as a user would take: answered while it is still loading its folder, the chooser closes with
            // GTK's own criticals (thaw_updates; gtk_box_remove on CI's GTK 4.14).
            GtkApp.postToUiAfter(1000)(() => attempt(20))
          }
        }
        press("Pick a photo")
        // While the chooser is up, a second request answers empty, and no second chooser appears.
        // The answer below waits for this check: on CI it once closed the chooser first (0 choosers counted).
        var second: Option[Seq[Path]] = None
        var busyChecked = false
        when(100)(PickerDriver.chooser.isDefined) {
          pickers.documents.open(Nil)(r => second = Some(r))
          when(50)(second.isDefined) {
            check(
              "a picker asked for while one is up answers empty, without a second chooser",
              second.contains(Nil) && PickerDriver.choosers == 1,
              s"answered $second; ${PickerDriver.choosers} choosers"
            )
            busyChecked = true
          }
        }
        answer(Some(photoFile), busyChecked) {
          when(150)(demo.photo.now != PickersDemo.nothing("Photo")) {
            val got = demo.lastPhotos
            check(
              "the photo picker hands back the chosen photo, copied into the app's cache, byte for byte",
              got.size == 1 && got.forall(_.startsWith(cache)) && got.forall(same(_, photoFile)) &&
                demo.photo.now == PickersDemo.pickedLabel("Photo", got),
              s"${demo.photo.now}; $got"
            )
            press("Pick a photo")
            answer(None) {
              when(150)(demo.photo.now == "Photo: cancelled") {
                check(
                  "cancelling the photo picker answers nothing",
                  demo.photo.now == "Photo: cancelled",
                  demo.photo.now
                )
                press("Open a document")
                answer(Some(docFile)) {
                  when(150)(demo.document.now != PickersDemo.nothing("Document")) {
                    val docs = demo.lastDocuments
                    check(
                      "the document picker hands back the chosen file, copied into the app's cache, byte for byte",
                      docs.size == 1 && docs.forall(_.startsWith(cache)) && docs.forall(same(_, docFile)) &&
                        demo.document.now == "Document: thicket-test.txt (16 bytes)",
                      s"${demo.document.now}; $docs"
                    )
                    press("Save a document")
                    answer(Some(saveTo)) {
                      when(150)(demo.saved.now != PickersDemo.notSaved) {
                        check(
                          "saving a document writes where the chooser was told, and answers its name",
                          demo.saved.now == PickersDemo.savedLabel(Some(PickersDemo.savedName)) && Files.exists(
                            saveTo
                          ) &&
                            new String(Files.readAllBytes(saveTo), "UTF-8") == PickersDemo.savedText,
                          s"${demo.saved.now}; exists ${Files.exists(saveTo)}"
                        )
                        check(
                          "the camera says the desktop has none to take a photo with",
                          GtkInspect
                            .allTexts(root).contains(PickersDemo.cameraLabel(Availability.Unavailable(noCamera))),
                          demo.taken.now
                        )
                        check(
                          "share says the desktop has no share sheet",
                          GtkInspect
                            .allTexts(root).contains(ShareDemo.availabilityLabel(Availability.Unavailable(noShare))),
                          Gallery.currentShare.map(_.availability).toString
                        )
                        next
                      }
                    }
                  }
                }
              }
            }
          }
        }
    }

  /** Why the desktop has no camera capture: the portal's camera is a live stream, not a capture screen (docs/16 §16.3).
    */
  val noCamera: String = "no camera screen on the desktop"

  /** Why the desktop has no share: GTK has no share sheet (docs/16 §16.3). */
  val noShare: String = "no share sheet on the desktop"

  /** Why GTK has no camera preview yet: the portal and GStreamer come after Android and Apple (`docs/17` §17.8.2). */
  val noPreview: String = "no camera preview on the desktop yet"

  /** Why the desktop has no haptics: there is no haptic hardware to drive (docs/16 §16.3). */
  val noHaptics: String = "no haptics on the desktop"

  /** Why the desktop has no motion sensors: iio-sensor-proxy is not wired up yet (docs/16 §16.9, decision 7). */
  val noMotion: String = "no motion sensors on the desktop yet"

  /** Why the desktop has no location: GeoClue and the portal are not wired up yet (docs/16 §16.9, decision 7). */
  val noLocation: String = "no location service on the desktop yet"

  /** Set by the terminate hook the device checks register; read in `main` after the main loop ends. */
  private var terminated = false
  private var terminateHook: Option[thicket.signals.Disposable] = None

  /** Device services on GTK (docs/16): preferences in the XDG data directory, SQLite through the Scala Native driver,
    * and the "Add a note" button really writing a row. The database works on a worker, so the check waits for the count
    * to change, letting the main loop run.
    */
  private def storageChecks(root: Ptr[GtkWidget])(next: => Unit): Unit =
    Gallery.currentStorage match {
      case None =>
        check("the GTK host provides storage", false, "Gallery.currentStorage is None")
        next
      case Some(demo) =>
        val dirs = storage.dirs
        val texts = GtkInspect.allTexts(root)
        check(
          "the launch counter is on screen and stored in preferences",
          texts.contains(s"Opened ${demo.opens} times") &&
            storage.preferences.getLong(StorageDemo.opensKey).contains(demo.opens),
          texts.filter(_.startsWith("Opened")).toString
        )
        check(
          "preferences are in a file under the XDG data directory, and a new instance reads them back",
          dirs.data.toString.endsWith("/dev.thicket.gallery") &&
            thicket.storage
              .FilePreferences(dirs.data.resolve("preferences.properties"))
              .getLong(StorageDemo.opensKey).contains(demo.opens),
          dirs.toString
        )
        val results = JdbcConformance.run(NativeSqlite.driver, dirs.temp.resolve("conformance"))
        val failed = results.filterNot(_.passed).map(_.name).toSet
        check(
          s"JDBC conformance on the Scala Native driver: ${results.size} checks, only the known upstream defects fail",
          results.size >= 17 && failed == JdbcConformance.knownNativeFailures,
          results.filterNot(_.passed).map(r => s"${r.name}: ${r.detail}").mkString("; ")
        )
        val magnum = MagnumChecks.run(Sqlite.dataSource(dirs, "magnum-checks.db")(using NativeSqlite.driver))
        check(
          s"Magnum (Scala Native build) over the Native driver: ${magnum.size} checks, only the known driver gaps fail",
          magnum.size == 7 && magnum.filterNot(_.passed).map(_.name).toSet == MagnumChecks.knownNativeFailures,
          magnum.filterNot(_.passed).map(r => s"${r.name}: ${r.detail}").mkString("; ")
        )
        def count = demo.notes.now.toOption
        when(250)(count.isDefined) {
          val before = count.getOrElse(-1)
          GtkInspect
            .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Add a note"))
            .headOption.foreach(GtkInspect.click)
          when(250)(count.exists(_ == before + 1)) {
            check(
              "\"Add a note\" writes a row on the worker and the count reaches the screen",
              before >= 0 && GtkInspect.allTexts(root).contains(StorageDemo.notesLabel(before + 1)) &&
                java.nio.file.Files.exists(dirs.data.resolve("gallery.db")),
              s"before $before, now ${demo.notes.now}, " + GtkInspect.allTexts(root).filter(_.contains("SQLite"))
            )
            // Up to 30 s: past D-Bus's 25 s timeout, so a keyring that never answers is reported as such.
            when(1500)(demo.secret.now != StorageDemo.secretPending) {
              secretChecks(root, demo)
              next
            }
          }
        }
    }

  lazy private val storage = GtkStorage("dev.thicket.gallery")

  /** The pickers the gallery shows, kept for the self-test's one-at-a-time check. */
  lazy private val pickers = GtkPickers(storage.dirs.cache)

  /** Secrets on GTK: the Secret Service of the session the self-test runs in, which this machine and CI both provide
    * (CI starts a keyring). Required, not skipped when absent: a gallery that silently had no secrets would pass.
    */
  private def secretChecks(
    root: Ptr[GtkWidget],
    demo: StorageDemo
  ): Unit = {
    val texts = GtkInspect.allTexts(root)
    GtkSecrets.open("dev.thicket.gallery") match {
      case Left(reason) =>
        check("the session has a Secret Service for the gallery's secrets", false, reason)
      case Right(secrets) =>
        val token = secrets.get(StorageDemo.secretKey)
        println(s"[gallery]      this run: ${demo.secret.now}") // kept or stored: a restart should turn stored into kept
        check(
          "the gallery's secret is on screen as kept or stored, and reads back from the Secret Service",
          Set(StorageDemo.secretKept, StorageDemo.secretStored).contains(demo.secret.now) &&
            texts.contains(demo.secret.now) && token.exists(_.startsWith(StorageDemo.secretPrefix)),
          texts
            .filter(_.contains("ecret")).toString + s"; read back ${token.map(_.take(StorageDemo.secretPrefix.length))}"
        )
        val results = SecretsConformance.run(() => GtkSecrets.open("dev.thicket.gallery").toOption.get, "selftest.")
        check(
          s"secrets conformance on the Secret Service: all ${results.size} checks pass",
          results.size == 11 && results.forall(_.passed),
          results.filterNot(_.passed).map(r => s"${r.name}: ${r.detail}").mkString("; ")
        )
    }
  }

  /** Ends the main loop. The verdict is `main`'s, after it: the terminate hook runs as the application shuts down. */
  private def finish(): Unit = GtkApp.quit(failures min 120)

  /** The verdict, and the exit status: 0, or the failure count (capped below 124, which `timeout` uses). */
  private def verdict(): Int = {
    check("the terminate hook ran when the application shut down", terminateHook.isDefined && terminated)
    if failures == 0 then println(s"[gallery] ALL CHECKS PASSED")
    else println(s"[gallery] $failures CHECK(S) FAILED")
    Console.out.flush()
    failures min 120
  }

  /** Runs `next` once `cond` holds, letting the main loop run — layout, GtkListView binding the rows it shows, a page's
    * transition ending — for 20 ms between tries. A list materialises its rows when it is laid out, not when it is told
    * the data changed, and a popped page is freed when its animation finishes.
    */
  private def when(tries: Int)(cond: => Boolean)(next: => Unit): Unit =
    if tries <= 0 || cond then next
    else GtkApp.postToUiAfter(20)(() => when(tries - 1)(cond)(next))

  private def listTexts: List[String] =
    GtkInspect.allTexts(GtkInspect.rootHandle).filter(t => t.startsWith("Row ") || t.startsWith("Renamed "))

  /** The 10 000-row LazyColumn after its data changes under it (review 2026-10-20, P1-3, P2-2). */
  private def lazyList(
    baseline:  Int,
    entries:   Int,
    providers: Int
  ): Unit = {
    def click(label: String) =
      GtkInspect
        .findAll(GtkInspect.rootHandle)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label))
        .headOption.foreach(GtkInspect.click)
    check("the list shows its first rows", listTexts.headOption.contains("Row 0"), listTexts.take(3).toString)
    check("and only a bounded set of them", listTexts.nonEmpty && listTexts.size < 1000, listTexts.size.toString)
    click("Delete the first row")
    when(50)(listTexts.headOption.contains("Row 1")) {
      check(
        "deleting row 0 re-binds the rows on screen: the first is now Row 1",
        listTexts.take(2) == List("Row 1", "Row 2"),
        listTexts.take(3).toString
      )
      click("Rename the first row")
      when(50)(listTexts.headOption.contains("Renamed 1")) {
        check(
          "an edit that keeps the count reaches the row on screen",
          listTexts.take(2) == List("Renamed 1", "Row 2"),
          listTexts.take(3).toString
        )
        Gallery.currentNav.foreach(_.pop())
        // The page is freed when its transition ends, and its content released after that.
        // ...and the replaced catalogue is released, which is asynchronous too: GTK finalises a page when it lets go
        // of it, and after a frame has been drawn that is later than the pop (a ~200 ms pause before the reset was
        // enough to make the count below read one too many, then settle).
        when(200)(
          GtkInspect.containerDepth == 1 && GtkInspect.liveListBinders == 0 && GtkInspect.rendererEntries == entries
        ) {
          check(
            "leaving the list releases its list-view callbacks",
            GtkInspect.liveListBinders == 0,
            s"${GtkInspect.liveListBinders} still held"
          )
          // Not equal: the root page the reset replaced is released in the meantime too,
          // which is the same fix seen from the other side.
          // The reset replaced the catalogue with an identical one. The stylesheets can't show that the old one has
          // gone, because the two share them, so this counts what the renderer holds for its widgets.
          check(
            "the replaced catalogue's widgets have left the renderer's tables, and no stylesheet is left over",
            GtkInspect.rendererEntries == entries && GtkInspect.liveCssProviders == providers && providers > 0,
            s"$entries entries and $providers stylesheets before the reset, " +
              s"${GtkInspect.rendererEntries} and ${GtkInspect.liveCssProviders} after"
          )
          check(
            "and the page's other callbacks with it: no more are held than before it was pushed",
            GtkInspect.liveCallbacks <= baseline,
            s"$baseline before, ${GtkInspect.liveCallbacks} after"
          )
          listSections()
        }
      }
    }
  }

  /** Section headings: GtkListView draws them from the model's sections, and they follow the data. */
  private def listSections(): Unit = {
    def shown = Gallery.sectionTexts(GtkInspect.allTexts(GtkInspect.rootHandle))
    def click(label: String) =
      GtkInspect
        .findAll(GtkInspect.rootHandle)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label))
        .headOption.foreach(GtkInspect.click)
    def step(
      name: String,
      want: String*
    )(
      next: => Unit
    ): Unit =
      when(50)(shown.startsWith(want)) {
        check(name, shown.startsWith(want), shown.take(want.length + 1).toString)
        next
      }
    entriesBefore = GtkInspect.rendererEntries
    Gallery.currentNav.foreach(_.push(Gallery.Route.Sections))
    step(
      "a list with sections shows a heading before each one's rows",
      "Loose book",
      "Shelf 1",
      "Book 1",
      "Book 2",
      "Book 3",
      "Shelf 2",
      "Book 4"
    ) {
      // The unnamed section's header widget is there, and takes no room.
      val unnamed = GtkInspect
        .findAll(GtkInspect.rootHandle)(w =>
          GtkInspect.hasCssClass(w, "heading") && GtkInspect.allTexts(w).forall(_.isEmpty)
        ).headOption
      check(
        "rows under no heading have no gap above them",
        unnamed.exists(w => !GtkInspect.isMapped(w)),
        s"an unnamed heading is ${unnamed.fold("missing")(_ => "drawn")}"
      )
      check("and only a bounded set of rows exists", shown.size < 165, shown.size.toString)
      wrappingRowInList {
        click("Rename the first shelf")
        step("a heading follows its text", "Loose book", "Shelf A", "Book 1") {
          click("Clear the first shelf")
          step("a section goes with its last row", "Loose book", "Shelf 2", "Book 4", "Book 5", "Book 6", "Shelf 3") {
            listRefresh()
          }
        }
      }
    }
  }

  /** The first row ends in a Row that wraps: its height follows from the lines that one needs, and from a tag in it
    * that gets a longer text while it is shown.
    */
  private def wrappingRowInList(next: => Unit): Unit = {
    val root = GtkInspect.rootHandle
    // The row's own widget is the Column: the tags are in a Row in it.
    def row =
      GtkInspect
        .findAll(root)(w =>
          GtkInspect
            .children(w).headOption.exists(c => GtkInspect.isLabel(c) && GtkInspect.allTexts(c) == List("Loose book"))
        ).headOption
    def tall = row.fold(0.0)(r => GtkInspect.boundsIn(r, r)._4)
    val texts = Gallery.looseTags :+ Gallery.borrowedTag
    def tags =
      row.toList.flatMap(r =>
        GtkInspect
          .findAll(r)(w => GtkInspect.isLabel(w) && GtkInspect.allTexts(w).exists(texts.contains))
          .map(GtkInspect.boundsIn(r, _))
      )
    def under = tall - tags.map(t => t._2 + t._4).maxOption.getOrElse(0.0)
    def fits = tall > 0 && tags.length == Gallery.looseTags.length && math.abs(under) <= 1
    def state = s"${tags.map(t => (t._2, t._4))}, $under under them in $tall"
    when(50)(fits) {
      check(
        "a wrapping Row in a list's row has the height it needs",
        fits,
        state
      )
      val before = tall
      GtkInspect
        .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Who has it?"))
        .headOption.foreach(GtkInspect.click)
      def grown = fits && tall > before + 10
      when(50)(grown) {
        check("and the row grows with a text in it", grown, s"was $before; $state")
        next
      }
    }
  }

  /** The renderer's table entries before the list with sections was opened. */
  private var entriesBefore: Int = 0

  /** Ctrl+R, and the spinner over the list while it loads. */
  private def listRefresh(): Unit = {
    def root = GtkInspect.rootHandle
    def shown = Gallery.sectionTexts(GtkInspect.allTexts(root))
    check("a list that is not loading shows no spinner", !GtkInspect.isSpinning(root))
    val taken = GtkInspect.pressShortcut(root, "<Control>r")
    when(20)(GtkInspect.isSpinning(root)) {
      check("Ctrl+R asks the app to reload, and the spinner turns", taken && GtkInspect.isSpinning(root))
      when(100)(shown.startsWith(List("New book 1"))) {
        check(
          "the new row arrives, and the spinner goes",
          shown.startsWith(List("New book 1", "Loose book")) && !GtkInspect.isSpinning(root),
          s"${shown.take(3)}, spinning ${GtkInspect.isSpinning(root)}"
        )
        // Looked for in a widget with that book and no other: its row.
        def choose(
          book: String,
          item: String
        ) =
          GtkInspect
            .findAll(root) { w =>
              val texts = GtkInspect.allTexts(w)
              Gallery.sectionTexts(texts) == List(book) && texts.contains(item)
            }.headOption
            .exists(GtkInspect.clickMenuItem(_, item))
        check("a row with nothing to do to it has no menu", !choose("Loose book", "Remove"))
        val starred = choose("Book 5", "Star")
        val removed = choose("Book 4", "Remove")
        val left = List("New book 1", "Loose book", "Shelf 2", "Book 5 ★", "Book 6")
        when(100)(shown.startsWith(left)) {
          check(
            "a row's menu stars one book and removes another",
            starred && removed && shown.startsWith(left),
            s"$starred, $removed, ${shown.take(5)}"
          )
          Gallery.currentNav.foreach(_.pop())
          when(200)(GtkInspect.liveListBinders == 0) {
            check(
              "leaving the list releases its headings' callbacks too",
              GtkInspect.liveListBinders == 0,
              GtkInspect.liveListBinders.toString
            )
            check("and its shortcut goes with it", !GtkInspect.pressShortcut(root, "<Control>r"))
            check(
              "and every renderer table entry the page had",
              GtkInspect.rendererEntries == entriesBefore,
              s"$entriesBefore before, ${GtkInspect.rendererEntries} after"
            )
            finish()
          }
        }
      }
    }
  }

  /** Runs `then` once the Effects section's ZIO result has reached the screen, re-posting itself so the main loop keeps
    * draining posts in between — the result arrives through `UiThread`, as a post of its own. After `tries` it runs
    * anyway, and the check below reports what it saw.
    */
  private def afterEffect(tries: Int)(next: => Unit): Unit =
    if tries <= 0 || GtkInspect.allTexts(GtkInspect.rootHandle).contains(Gallery.effectResult) then next
    else GtkApp.postToUi(() => afterEffect(tries - 1)(next))

  /** A sheet closed by its own window's close button, then the navigation stack reset from one page deep (review
    * 2026-10-20, P0-4 and P1-9). Last, because the reset remounts the catalogue: `root` is gone afterwards.
    */
  private def presentedAndNav(root: Ptr[GtkWidget]): Unit = {
    def button(label: String) =
      GtkInspect.findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List(label)).headOption
    val baseline = GtkInspect.liveCallbacks
    val entriesBefore = GtkInspect.rendererEntries
    button("Open sheet").foreach(GtkInspect.click)
    val sheets = GtkInspect.windowsTitled("A sheet")
    check("opening the sheet shows a window titled after it", sheets.length == 1, sheets.length.toString)
    sheets.headOption.foreach { win =>
      // The window manager's close button: GTK emits close-request on the window. The
      // renderer vetoes it and reports it; the gallery's OnDismiss unmounts the sheet, and
      // the unmount destroys the window.
      GtkInspect.requestClose(win)
      check("the close button takes the sheet down", GtkInspect.windowsTitled("A sheet").isEmpty)
      check(
        "and the app was told: the sheet's own state is closed",
        button("Open sheet").nonEmpty && !GtkInspect.allTexts(root).contains("Still bound")
      )
      check(
        "and every callback the sheet registered is released",
        GtkInspect.liveCallbacks == baseline,
        s"$baseline before, ${GtkInspect.liveCallbacks} after"
      )
      check(
        "and every renderer table entry its widgets had",
        GtkInspect.rendererEntries == entriesBefore,
        s"$entriesBefore before, ${GtkInspect.rendererEntries} after"
      )
    }
    // Open and close it again, through the app this time, so the same window path runs twice.
    button("Open sheet").foreach(GtkInspect.click)
    GtkInspect
      .windowsTitled("A sheet").headOption
      .foreach(w =>
        GtkInspect
          .findAll(w)(c => GtkInspect.isButton(c) && GtkInspect.allTexts(c) == List("Close"))
          .headOption.foreach(GtkInspect.click)
      )
    check("a sheet reopens and closes from inside", GtkInspect.windowsTitled("A sheet").isEmpty)

    // The page releases below wait for pages to be freed, which happens when their transition
    // ends; without transitions that is at once, whatever the compositor is doing.
    GtkInspect.animateTransitions(false)
    val entriesAtReset = GtkInspect.rendererEntries
    val providersBefore = GtkInspect.liveCssProviders

    // Reset from one page deep. AdwNavigationView will not pop its root, so the old root
    // used to stay underneath the new one.
    check("the stack starts one page deep", GtkInspect.containerDepth == 1, GtkInspect.containerDepth.toString)
    Gallery.currentNav.foreach(_.reset(Gallery.Route.Catalogue))
    check(
      "resetting replaces the root rather than stacking a second one on it",
      GtkInspect.containerDepth == 1 && GtkInspect.pageHandles.length == 1,
      s"container ${GtkInspect.containerDepth}, live ${GtkInspect.pageHandles.length}"
    )
    check(
      "and the new root is the one on screen",
      GtkInspect.visiblePageTitle == "Thicket gallery",
      GtkInspect.visiblePageTitle
    )
    val beforeList = GtkInspect.liveCallbacks
    Gallery.currentNav.foreach(_.push(Gallery.Route.Big))
    check(
      "a push after the reset goes on top of it",
      GtkInspect.containerDepth == 2,
      GtkInspect.containerDepth.toString
    )
    when(50)(listTexts.nonEmpty) {
      check("the mounted list holds bind, unbind and teardown callbacks", GtkInspect.liveListBinders == 3)
      lazyList(beforeList, entriesAtReset, providersBefore)
    }
  }

  /** Host → Scala entry points under stress (review 2026-10-20, P0-2 and P0-3). */
  private def robustness(root: Ptr[GtkWidget]): Unit = {
    // The self-test itself runs in a `postToUi` callback, one level into Scala.
    check("the self-test runs one level into Scala", GcState.scalaDepth == 1, GcState.scalaDepth.toString)

    // A setter that emits its signal synchronously runs the renderer's trampoline inside
    // this frame. Before `guarded` counted depth, the inner exit marked the thread Unmanaged
    // with this frame still running, so a collection on another thread skipped its roots.
    // Here a worker collects continuously while the main thread drives that nested path and
    // allocates; every string it keeps must come back intact.
    val entry = GtkInspect.findAll(root)(GtkInspect.isEntry).find(e => GtkInspect.entryVisible(e))
    check("there is a plain entry to drive", entry.nonEmpty)
    entry.foreach { e =>
      val stop = AtomicBoolean(false)
      val collector = Thread(() =>
        while !stop.get() do {
          val _ = Array.fill(2048)(new Array[Byte](64))
          System.gc()
        }
      )
      collector.start()
      // Time-bound rather than a fixed count: how long one collection takes depends on the
      // heap, and a fixed count that once took a few seconds took a minute after the gallery
      // gained a 10 000-row model. Three seconds is long enough to catch the old behaviour
      // every time (signal 11 in each falsification run) and short enough to keep the step cheap.
      val deadline = System.nanoTime() + 3_000_000_000L
      val kept = mutable.ArrayBuffer.empty[String]
      var deepest = 0
      var unmanaged = 0
      var i = 0
      while System.nanoTime() < deadline do {
        GtkInspect.setEntryText(e, s"gc $i")
        deepest = deepest max GcState.scalaDepth
        if !GcState.managed then unmanaged += 1
        kept += ("kept " * 8) + i
        i += 1
      }
      stop.set(true)
      collector.join()
      println(s"[gallery] info the stress step made $i nested calls in 3 s")
      check("a nested signal leaves the thread in Scala", GcState.scalaDepth == 1, GcState.scalaDepth.toString)
      check("and never drops it out", deepest == 1, deepest.toString)
      // The deterministic half: what the GC was told. The stress around it is a smoke test —
      // whether a wrong state corrupts anything within three seconds is a matter of timing.
      check(
        "the GC was never told the thread left Scala while Scala was still running on it",
        unmanaged == 0,
        s"$unmanaged of $i nested calls left it Unmanaged"
      )
      val corrupt = kept.zipWithIndex.count(
        (
          s,
          i
        ) => s != ("kept " * 8) + i
      )
      check(s"$i strings kept across collections on another thread survive", corrupt == 0, s"$corrupt corrupt")
      check(
        "and the last write reached the app",
        GtkInspect.allTexts(root).contains(s"You typed: gc ${i - 1}"),
        GtkInspect.allTexts(root).filter(_.startsWith("You typed")).toString
      )
      GtkInspect.setEntryText(e, "")
    }

    // A handler that throws: reported, not unwound through GTK, and the app carries on.
    val reported = mutable.ArrayBuffer.empty[Throwable]
    val previous = ErrorSink.installed
    ErrorSink.install(e => reported += e)
    GtkInspect
      .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Throw from a handler"))
      .headOption.foreach(GtkInspect.click)
    ErrorSink.install(previous)
    check(
      "a handler's exception reaches ErrorSink",
      reported.map(_.getMessage).toList == List(Gallery.deliberate),
      reported.toString
    )
    check(
      "and the thread is back in the loop's hands afterwards",
      GcState.scalaDepth == 1,
      GcState.scalaDepth.toString
    )
    GtkInspect
      .findAll(root)(w => GtkInspect.isButton(w) && GtkInspect.allTexts(w) == List("Select first"))
      .headOption.foreach(GtkInspect.click)
    check(
      "and the next click still works",
      GtkInspect.allTexts(root).contains("Showing a Day"),
      GtkInspect.allTexts(root).filter(_.startsWith("Showing")).toString
    )
  }

  /** For `bin/gtk-links.sh`, which follows links to the gallery from outside: says which screens are open each time
    * they change, with the title the window shows, and quits after `left` tenths of a second.
    */
  private def tellScreens(
    last: String,
    left: Int
  ): Unit = {
    val now = Gallery.currentNav.fold("")(_.routes.now.mkString(" < "))
    if now != last then println(s"[links] $now")
    if left == 0 then GtkApp.quit(0) else GtkApp.postToUiAfter(100)(() => tellScreens(now, left - 1))
  }

  def main(args: Array[String]): Unit = {
    // The self-test answers the file chooser itself, which it can only do in-process: the portal's chooser is another
    // program. Set before GTK starts, which reads it once.
    if sys.env.contains("THICKET_GALLERY_SELFTEST") then PickerDriver.withoutPortal()
    val status = GtkApp.run("dev.thicket.gallery", width = 520, height = 760) {
      if sys.env.contains("THICKET_GALLERY_SELFTEST") then GtkApp.postToUi(() => afterEffect(200)(selfTest()))
      if sys.env.contains("THICKET_GALLERY_LINKS") then GtkApp.postToUi(() => tellScreens("", 100))
      Gallery.app(
        Gallery.logoSvg,
        services = Some(
          Services(
            storage,
            NativeSqlite.driver,
            () => GtkSecrets.open("dev.thicket.gallery"),
            device = Some(GtkDevice()),
            location = Some(Location.unavailable(noLocation)),
            motion = Some(Motion.unavailable(noMotion)),
            clipboard = Some(GtkClipboard()),
            haptics = Some(Haptics.none(noHaptics)),
            pickers = Some((pickers.photos, pickers.documents)),
            camera = Some(Camera.unavailable(noCamera)),
            share = Some(Share.unavailable(noShare)),
            cameraPreview = Some(CameraPreview.unavailable(noPreview)),
            leaving = Some(BackgroundWork.unlimited -> ScreenPrivacy.unavailable(LeavingDemo.noHiding)),
            access = Some(OwnerCheck.unavailable(AccessDemo.noOwner) -> GtkNetwork),
            notices = Some(GtkNotifications)
          )
        ),
        nativeView = NativeLabel(_)
      )
    }
    sys.exit(if sys.env.contains("THICKET_GALLERY_SELFTEST") then verdict() else status)
  }

}
