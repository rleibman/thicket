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

import thicket.core.dsl.*
import thicket.renderer.{AlertAction, CalendarDate, Icon, ImageSource, MenuItem, SwipeAction, TextRole}
import thicket.signals.{Checks, Signal, Var}
import thicket.testing.TestScreen
import zio.test.*

/** The test kit, used as an app's own tests would use it. */
object TestScreenSpec extends ZIOSpecDefault {

  /** The message of the failure `step` ends in, or "" when it doesn't fail. */
  private def failure(step: => Any): String =
    try { val _ = step; "" }
    catch { case e: AssertionError => e.getMessage }

  private def on(screen: TestScreen)(body: Checks => Unit): TestResult = {
    val chk = Checks()
    try body(chk)
    finally screen.close()
    chk.result
  }

  def spec =
    suite("TestScreen")(
      test("a form: typing, saving, and reading what it says") {
        val name = Var("")
        val saved = Var("")
        val s = TestScreen(
          Column()(
            TextField(name, placeholder = "Name")(name.set).onSubmit(saved.set(s"${name.now}, by Return")),
            Button("Save", enabled = name.map(_.nonEmpty))(saved.set(name.now)),
            Label(saved)
          )
        )
        on(s) { chk =>
          chk.eq(s.texts, Seq("Name", "Save"))
          chk.no(s.isEnabled("Save"))
          chk.yes(failure(s.tap("Save")).startsWith(""""Save" is turned off"""), failure(s.tap("Save")))
          s.typeText("Name", "Ann")
          s.tap("Save")
          chk.eq(s.texts, Seq("Ann", "Save", "Ann"))
          chk.eq(s.textIn("Name"), "Ann")
          s.submit("Name")
          chk.yes(s.shows("Ann, by Return"))
        }
      },
      test("a missing or ambiguous name says what is on the screen") {
        val gone = Var("")
        val s = TestScreen(
          Column()(Button("Delete")(gone.set("first")), Button("Delete")(gone.set("second")), Label("Milk"))
        )
        on(s) { chk =>
          chk.eq(
            failure(s.tap("Undo")),
            """there is no thing to tap "Undo". On the screen: "Delete", "Delete", "Milk""""
          )
          chk.yes(failure(s.tap("Milk")).startsWith("there is no thing to tap"), "a label is not a button")
          chk.yes(failure(s.tap("Delete")).contains("say which with nth, from 0 to 1"))
          chk.eq(gone.now, "")
          s.tap("Delete", nth = 1)
          chk.eq(gone.now, "second")
          chk.yes(failure(s.tap("Delete", nth = 2)).contains("there are 2"))
        }
      },
      test("switches, sliders, pickers and dates, by accessible label") {
        val dark = Var(false)
        val done = Var(false)
        val size = Var(0.5)
        val unit = Var(0)
        val day = Var(CalendarDate(2026, 12, 30))
        val s = TestScreen(
          Column()(
            Toggle(dark)(dark.set).accessibleLabel("Dark mode"),
            Checkbox(done, "Done")(done.set),
            Slider(size)(size.set).accessibleLabel("Size"),
            Picker(Seq("Grams", "Ounces"), unit)(unit.set).accessibleLabel("Unit"),
            DatePicker(day)(day.set).accessibleLabel("Day")
          )
        )
        on(s) { chk =>
          s.tap("Dark mode")
          s.tap("Done")
          chk.eq((dark.now, done.now, s.isChecked("Dark mode"), s.isChecked("Done")), (true, true, true, true))
          s.setValue("Size", 0.75)
          chk.eq((size.now, s.valueOf("Size")), (0.75, 0.75))
          chk.yes(failure(s.setValue("Size", 3)).contains("can't be moved to"))
          chk.eq(s.chosenIn("Unit"), Some("Grams"))
          chk.no(s.shows("Ounces"), "a closed picker shows only its choice")
          s.choose("Ounces")
          chk.eq((unit.now, s.chosenIn("Unit")), (1, Some("Ounces")))
          s.choose("Unit", "Grams")
          chk.eq(unit.now, 0)
          chk.yes(failure(s.choose("Unit", "Stones")).contains("""only "Grams", "Ounces""""))
          s.setDate("Day", CalendarDate(2027, 1, 1))
          chk.eq(day.now, CalendarDate(2027, 1, 1))
        }
      },
      test("an alert covers what is behind it, and its choices take it down") {
        val asking = Var(false)
        val items = Var(Seq("Milk"))
        val s = TestScreen(
          Column()(
            Button("Clear")(asking.set(true)),
            ForEach(items, (i: String) => i)(i => Label(i)),
            Show(asking)(
              Alert("Clear the list?", "This can't be undone.")(
                AlertAction("Clear all", destructive = true) { items.set(Nil); asking.set(false) },
                AlertAction("Keep", cancel = true)(asking.set(false))
              )(asking.set(false))
            )
          )
        )
        on(s) { chk =>
          s.tap("Clear")
          chk.eq(s.texts, Seq("Clear the list?", "This can't be undone.", "Clear all", "Keep"))
          chk.yes(failure(s.tap("Clear")).startsWith("there is no thing to tap"), "the button behind the alert")
          s.dismiss()
          chk.eq(s.texts, Seq("Clear", "Milk"))
          s.tap("Clear")
          s.tap("Clear all")
          chk.eq(s.texts, Seq("Clear"))
          chk.yes(failure(s.dismiss()).startsWith("no alert or sheet is up"))
        }
      },
      test("an alert or sheet the app forgets to take down is a failure") {
        val asking = Var(true)
        val s = TestScreen(Column()(Show(asking)(Alert("Sure?")(AlertAction("Yes")(()))())))
        on(s) { chk =>
          chk.yes(failure(s.tap("Yes")).contains("""didn't take "Sure?" down"""))
          chk.yes(failure(s.dismiss()).contains("""onDismiss didn't take "Sure?" down"""))
        }
      },
      test("only the selected tab is reachable") {
        val tab = Var(0)
        val s = TestScreen(
          TabView(tab)(tab.set)(
            Tab("Items", Icon.Home)(Label("the list")),
            Tab("Settings", Icon.Settings)(Label("prefs"))
          )
        )
        on(s) { chk =>
          chk.eq(s.texts, Seq("Items", "the list", "Settings"))
          s.tap("Settings")
          chk.eq(tab.now, 1)
          chk.eq(s.texts, Seq("Items", "Settings", "prefs"))
        }
      },
      test("rows, context menus and links") {
        val log = Var("")
        val s = TestScreen(
          Column()(
            LazyColumn(Signal.const((1 to 50).map(i => s"Row $i")), (r: String) => r)(r => Row()(Label(r))).grow,
            Row()(Label("Tap me")).onTap(log.set("row")),
            Row()(Label("Menu here")).contextMenu(
              MenuItem("Rename")(log.set("renamed")),
              MenuItem("Share", enabled = false)(log.set("shared"))
            ),
            Link("Docs", "https://example.com")
          )
        )
        on(s) { chk =>
          chk.yes(s.shows("Row 50"))
          s.tap("Tap me")
          chk.eq(log.now, "row")
          s.chooseFromMenu("Menu here", "Rename")
          chk.eq(log.now, "renamed")
          chk.yes(failure(s.chooseFromMenu("Menu here", "Share")).contains("is turned off"))
          chk.yes(failure(s.chooseFromMenu("Menu here", "Move")).contains("""only "Rename", "Share""""))
          s.tap("Docs")
          chk.eq(s.openedLinks, Seq("https://example.com"))
        }
      },
      test("a secret field reads as dots") {
        val pw = Var("")
        val s = TestScreen(SecureField(pw, placeholder = "Password")(pw.set))
        on(s) { chk =>
          s.typeText("Password", "abc")
          chk.eq(s.texts, Seq("•••"))
          chk.eq(s.textIn("Password"), "abc")
        }
      },
      test("a whole app: navigation, title, title bar actions and Back") {
        val nav = Nav[String]("home")
        val log = Var("")
        val s = TestScreen.app(
          NavHost(nav) {
            case "home" => Screen("Home", Button("Open")(nav.push("detail")))
            case other  => Screen("Detail", Label(other), actions = Seq(Action("Edit")(log.set("edit"))))
          }
        )
        on(s) { chk =>
          chk.eq((s.title, s.texts), ("Home", Seq("Open")))
          s.tap("Open")
          chk.eq((s.title, s.texts), ("Detail", Seq("detail")))
          s.tap("Edit")
          chk.eq(log.now, "edit")
          chk.yes(s.back())
          chk.eq(s.title, "Home")
          chk.no(s.back(), "a device would leave the app")
        }
      },
      test("what a row can be swiped for is in its menu, after its own") {
        val rows = Var(Seq("Soup", "Stew"))
        val log = Var("")
        val s = TestScreen(
          Column()(
            LazyColumn(
              rows,
              identity,
              swipe = r =>
                if r == "Stew" then Nil
                else Seq(SwipeAction("Delete", destructive = true)(rows.set(rows.now.filterNot(_ == r))))
            )(r => Row()(Label(r)).contextMenu(MenuItem("Rename")(log.set(r.now))))
          )
        )
        val chk = Checks()
        s.chooseFromMenu("Soup", "Rename")
        chk.eq(log.now, "Soup")
        chk.yes(failure(s.chooseFromMenu("Stew", "Delete")).contains("""only "Rename""""))
        s.chooseFromMenu("Soup", "Delete")
        chk.eq(rows.now, Seq("Stew"))
        s.close()
        chk.result
      },
      test("a list is reloaded by hand, once at a time") {
        val loading = Var(false)
        val rows = Var(Seq("one"))
        var asked = 0
        val screen = TestScreen(
          Column()(
            LazyColumn(rows, identity, refresh = Refresh(loading) { asked += 1; loading.set(true) })(r => Label(r)),
            LazyColumn(Signal.const(Seq("fixed")), identity)(r => Label(r))
          )
        )
        val before = screen.isRefreshing
        screen.refresh()
        val during = screen.isRefreshing
        screen.refresh() // still loading: ignored
        rows.set(Seq("one", "two"))
        loading.set(false)
        val after = screen.isRefreshing
        screen.refresh(showing = "two")
        val wrong = scala.util.Try(screen.refresh(showing = "fixed"))
        screen.close()
        assertTrue(!before, during, !after, asked == 2, wrong.isFailure)
      },
      test("a Title is a heading, and so is a Label that says it is") {
        val s = TestScreen(
          Column()(
            Label("Soup", style = TextRole.Title),
            Provide(Theme.platform)(Label("Ingredients", style = TextRole.Caption)).heading,
            Label("Leeks")
          )
        )
        val found = s.headings
        s.close()
        val wrong = scala.util.Try(Row()(Label("Soup")).heading)
        assertTrue(found == Seq("Soup", "Ingredients"), wrong.isFailure)
      },
      test("what a screen reader could not name is listed, with the text before it") {
        val picture = ImageSource.FromBytes(Array[Byte](1))
        val on = Var(false)
        val s = TestScreen(
          Column()(
            Label("Hide done"),
            Toggle(on)(on.set),
            Toggle(on)(on.set).accessibleLabel("Hide done"),
            TextField("")(_ => ()),
            TextField("", placeholder = "Name")(_ => ()),
            Slider(1, min = 0, max = 2)(_ => ()).accessibleLabel("Volume"),
            ProgressBar(None),
            RadioGroup(Seq("S", "M"), 0)(_ => ()),
            Image(picture),
            Image(picture).accessibleLabel(""),
            Image(picture).accessibleLabel("A leek"),
            Row()(Label("Row")).onTap(()),
            Row()(Image(picture).accessibleLabel("")).onTap(()),
            Image(picture).accessibleLabel("").onTap(())
          )
        )
        val found = s.unnamed
        s.close()
        assertTrue(
          found == Seq(
            """Toggle after "Hide done"""",
            """TextField after "Hide done"""",
            """ProgressBar after "Name"""",
            """Image after "M"""",
            """Row after "Row"""",
            """Image after "Row""""
          )
        )
      },
      test("work sent to the UI thread runs at the next question, and close puts the old one back") {
        val before = UiThread.installed
        val state = Var("Loading")
        val s = TestScreen(Label(state))
        val chk = Checks()
        UiThread.run(() => state.set("Loaded"))
        chk.eq(state.now, "Loading")
        chk.yes(s.shows("Loaded"))
        s.close()
        chk.yes(UiThread.installed eq before)
        chk.result
      }
    ) @@ TestAspect.sequential

}
