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

import thicket.testing.TestRenderer
import zio.test.*
import thicket.signals.Checks

import thicket.core.dsl.*
import thicket.renderer.{Capitalization, ContentHint, Icon, Keyboard, SubmitLabel, TextInput}
import thicket.renderer.spi.{Reconciler, WidgetKind}
import thicket.signals.{Owner, Var}

/** Input widgets: the first case where data flows from the widget back to the app.
  *
  * The dangerous bug here is the echo loop — the renderer writes a value, the widget reports a change, the app writes
  * it again. These tests pin the guard against it.
  */

object InputSpec extends ZIOSpecDefault {

  def spec =
    suite("Input")(
      test("a text field shows its bound value and reports edits") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val name = Var("")
        val m = Reconciler.mount(r, Column()(TextField(name, placeholder = "Name")(name.set)))
        val field = r.childrenOf(m.handle).head

        chk.eq(r.nodes(field).props("placeholder"), "Name")
        r.typeText(field, "Rob")
        chk.eq(name.now, "Rob", "the edit reached the app")
        chk.eq(r.text(field), "Rob")
        o.dispose()
        chk.result
      },
      test("`enabled` may be a signal, on a button and, with the modifier, on any control") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val ready = Var(false)
        val m = Reconciler.mount(
          r,
          Column()(
            Button("Save", enabled = ready)(()),
            IconButton(Icon.Add, "Add", enabled = ready)(()),
            TextField("")(_ => ()).enabled(ready),
            Checkbox(false)(_ => ()).enabled(false)
          )
        )
        def enabled = r.childrenOf(m.handle).map(r.nodes(_).props("enabled"))
        chk.eq(enabled, Seq("false", "false", "false", "false"))
        ready.set(true)
        chk.eq(enabled, Seq("true", "true", "true", "false"), "the signal reaches each one bound to it")
        o.dispose()
        chk.result
      },
      test("an address, a user name, a password or a code is never capitalised or corrected") {
        val exact =
          Seq(TextInput.email, TextInput(keyboard = Keyboard.Url)) ++
            Seq(
              ContentHint.Username,
              ContentHint.Password,
              ContentHint.NewPassword,
              ContentHint.OneTimeCode,
              ContentHint.EmailAddress
            ).map(h => TextInput(content = Some(h)))
        val plain = TextInput(content = Some(ContentHint.PersonName))
        assertTrue(
          exact.forall(i => i.capitalizes == Capitalization.Off && !i.correctsText),
          plain.capitalizes == Capitalization.Automatic && plain.correctsText,
          TextInput.email.copy(capitalization = Capitalization.Words).capitalizes == Capitalization.Words,
          !TextInput.verbatim.correctsText && TextInput.verbatim.capitalizes == Capitalization.Off
        )
      },
      test("Return reaches the app, and can move the focus to the next field") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val focus = Var(Option.empty[String])
        def holds(f: String)(on: Boolean): Unit =
          if on then focus.set(Some(f)) else if focus.now.contains(f) then focus.set(None)
        var sent = 0
        val m = Reconciler.mount(
          r,
          Column()(
            TextField("", input = TextInput(submit = SubmitLabel.Next))(_ => ())
              .focused(focus.map(_.contains("name")))(holds("name"))
              .onSubmit(focus.set(Some("email"))),
            TextField("", input = TextInput.email)(_ => ())
              .focused(focus.map(_.contains("email")))(holds("email"))
              .onSubmit(sent += 1)
          )
        )
        val Seq(name, email) = r.childrenOf(m.handle): @unchecked
        chk.eq(r.nodes(name).input.submit, SubmitLabel.Next)
        chk.eq(r.nodes(email).input, TextInput.email)
        chk.eq(r.focusedNow, None, "nothing takes the focus unasked")

        r.focus(name)
        chk.eq(focus.now, Some("name"), "a tap reaches the app")
        r.submit(name)
        chk.eq(r.focusedNow, Some(email), "the app moved the focus")
        chk.eq(focus.now, Some("email"), "and the field that lost it did not clear the new one")
        r.submit(email)
        chk.eq(sent, 1)
        focus.set(None)
        chk.eq(r.focusedNow, None, "the app takes the focus away")
        o.dispose()
        chk.result
      },
      test("a field can have the focus from the start") {
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val on = Var(true)
        val m = Reconciler.mount(r, Column()(TextField("")(_ => ()).focused(on)(on.set)))
        val focused = r.focusedNow
        val field = r.childrenOf(m.handle).head
        o.dispose()
        assertTrue(focused.contains(field))
      },
      test("writing the signal updates the field") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val name = Var("a")
        val m = Reconciler.mount(r, Column()(TextField(name)(name.set)))
        val field = r.childrenOf(m.handle).head

        chk.eq(r.text(field), "a")
        name.set("b")
        chk.eq(r.text(field), "b")
        o.dispose()
        chk.result
      },
      test("typing does not cause a redundant write back into the widget") {
        val chk = Checks()
        // The echo: type -> signal -> reconciler writes the same text back. The prop-dedupe in
        // the reconciler must swallow it, or a real toolkit moves the caret on every keystroke.
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val name = Var("")
        val m = Reconciler.mount(r, Column()(TextField(name)(name.set)))
        val field = r.childrenOf(m.handle).head

        // The reconciler *will* call update: from its side the signal genuinely changed, and it
        // cannot know the widget already shows "x". Suppressing the echo is the renderer's job,
        // which is why the contract requires it and why this counts writes that landed.
        val before = r.textWrites
        r.typeText(field, "x")
        chk.eq(name.now, "x")
        chk.eq(r.textWrites - before, 0, "the widget was not disturbed by the echo")
        o.dispose()
        chk.result
      },
      test("a TextArea is two-way like a field, and at least one line tall") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val note = Var("one\ntwo")
        val m = Reconciler.mount(
          r,
          Column()(
            TextArea(note, placeholder = "Notes", lines = 3, input = TextInput.verbatim)(note.set),
            TextArea("", lines = 0)(_ => ())
          )
        )
        val area = r.childrenOf(m.handle)(0)
        chk.eq(r.kind(area), WidgetKind.TextArea)
        chk.eq(r.text(area), "one\ntwo")
        chk.eq(r.childrenOf(m.handle).map(r.nodes(_).props("lines")), Seq("3", "1"))
        r.typeText(area, "one\ntwo\nthree")
        chk.eq(note.now, "one\ntwo\nthree")
        note.set("")
        chk.eq(r.text(area), "")
        o.dispose()
        chk.result
      },
      test("an app may reject or transform an edit") {
        val chk = Checks()
        // Nothing closes the loop automatically, which is what makes validation possible.
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val name = Var("")
        val m = Reconciler.mount(
          r,
          Column()(TextField(name)(v => name.set(v.filter(_.isLetter).toUpperCase)))
        )
        val field = r.childrenOf(m.handle).head

        r.typeText(field, "a1b2")
        chk.eq(name.now, "AB")
        chk.eq(r.text(field), "AB", "the widget shows the transformed value")
        o.dispose()
        chk.result
      },
      test("a checkbox binds both ways") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val done = Var(false)
        val m = Reconciler.mount(r, Column()(Checkbox(done, label = "Done")(done.set)))
        val box = r.childrenOf(m.handle).head

        chk.eq(r.nodes(box).props("checked"), "false")
        r.toggle(box)
        chk.eq(done.now, true)
        done.set(false)
        chk.eq(r.nodes(box).props("checked"), "false")
        o.dispose()
        chk.result
      },
      test("Scroll holds exactly one child") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val m = Reconciler.mount(r, Scroll(padding = 8)(Column()(Label("a"), Label("b"))))
        chk.eq(r.kind(m.handle), thicket.renderer.spi.WidgetKind.Scroll)
        chk.eq(r.childrenOf(m.handle).length, 1)
        chk.eq(r.childrenOf(r.childrenOf(m.handle).head).map(r.text), Seq("a", "b"))
        o.dispose()
        chk.result
      },
      test("Scroll defaults to vertical and carries a horizontal axis when asked") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        // The overflow answer for Row: Row itself clips, so a row too wide for the screen
        // goes inside a horizontal Scroll. See docs/11 "Two gaps this exposed".
        val down = Reconciler.mount(r, Scroll()(Label("a")))
        val across = Reconciler.mount(
          r,
          Scroll(axis = thicket.renderer.Orientation.Horizontal)(
            Row()(Label("a"), Label("b"), Label("c"), Label("d"), Label("e"))
          )
        )
        chk.eq(r.nodes(down.handle).props("axis"), "Vertical")
        chk.eq(r.nodes(across.handle).props("axis"), "Horizontal")
        chk.eq(r.childrenOf(r.childrenOf(across.handle).head).length, 5)
        o.dispose()
        chk.result
      },
      test("a form: two fields and a checkbox driving one model") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val title = Var("")
        val notes = Var("")
        val done = Var(false)
        val valid = title.map(_.trim.nonEmpty)

        val m = Reconciler.mount(
          r,
          Column(spacing = 8)(
            TextField(title, placeholder = "Title")(title.set),
            TextField(notes, placeholder = "Notes")(notes.set),
            Checkbox(done, "Done")(done.set),
            Button("Save", enabled = false)(())
          )
        )
        val kids = r.childrenOf(m.handle)

        chk.yes(!valid.now, "empty title is not valid")
        r.typeText(kids(0), "Buy milk")
        r.typeText(kids(1), "semi-skimmed")
        r.toggle(kids(2))

        chk.eq((title.now, notes.now, done.now), ("Buy milk", "semi-skimmed", true))
        chk.yes(valid.now, "a title makes it valid")
        o.dispose()
        chk.result
      }
    ) @@ TestAspect.sequential

}
