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
import thicket.renderer.spi.Reconciler
import thicket.renderer.Orientation
import thicket.renderer.spi.WidgetKind
import thicket.renderer.apple.AppleApp
import thicket.renderer.apple.testing.AppleInspect
import thicket.signals.{Owner, Var}

/** The Text input section on Apple: what each field tells the platform it is for, read back from the view; Return by
  * the way the key takes; and the focus as the platform has it.
  */
object GalleryTextInputChecks {

  type Check = (String, Boolean, String) => Unit

  private def eventually(cond: => Boolean)(k: () => Unit): Unit = {
    val deadline = System.nanoTime() + 3000 * 1000000L
    def loop(): Unit =
      if cond || System.nanoTime() > deadline then k()
      else AppleApp.postToUiAfter(16)(() => loop())
    loop()
  }

  def run(
    check:  Check,
    button: String => Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit = {
    val uikit = AppleInspect.renderer.platform == "uikit"
    val texts = () => AppleInspect.allTexts(AppleInspect.rootHandle)
    def text(prefix: String) = texts().find(_.startsWith(prefix)).getOrElse("")
    // In order on the screen: the TextField of the section before, then this section's three.
    val fields =
      AppleInspect
        .all(AppleInspect.rootHandle).filter(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.TextField)).slice(
          1, 4
        )
    def focused = fields.map(AppleInspect.isFocused)
    def state = s"$focused; ${text("Focus:")}; ${text("Sent")}"
    def press(label: String) = button(label).foreach(AppleInspect.click)

    // UIKit's numbers: keyboards default 0, e-mail 7, number pad 4; capitals none 0, words 1; correction default 0, no 1;
    // return keys next 4, send 7.
    val told = fields.map(AppleInspect.textInput)
    val want =
      if uikit then List("0 1 0 4 name", "7 0 1 4 email", "4 0 1 7 one-time-code")
      else List("name", "email", "one-time-code")
    check(
      "text input: the platform is told what each field is for",
      told.length == 3 && told.zip(want).forall {
        (
          t,
          w
        ) =>
          // AppKit's constants have a prefix of their own ("NSTextContentTypeName"), and its email and name are macOS 14's.
          if uikit then t == w else t.toLowerCase.replaceAll("[^a-z]", "").contains(w.replaceAll("[^a-z]", ""))
      },
      told.toString
    )

    press("Focus the name")
    eventually(focused.headOption.contains(true)) { () =>
      check(
        "text input: the app gives a field the focus, and hears that it has it",
        focused == List(true, false, false) && text("Focus:") == "Focus: name",
        state
      )
      fields.headOption.foreach(AppleInspect.pressReturn)
      eventually(focused.lift(1).contains(true)) { () =>
        check(
          "text input: Return moves the focus on, and the field that lost it does not clear the new one",
          focused == List(false, true, false) && text("Focus:") == "Focus: email",
          state
        )
        fields.lift(1).foreach(AppleInspect.pressReturn)
        eventually(focused.lift(2).contains(true)) { () =>
          fields.lift(2).foreach(AppleInspect.pressReturn)
          eventually(text("Sent") == "Sent 1 times") { () =>
            // A phone puts its keyboard away; a Mac leaves the focus where it is.
            check(
              "text input: Return in the last field reaches the app once",
              text("Sent") == "Sent 1 times" && focused == List(false, false, !uikit) &&
                text("Focus:") == (if uikit then "Focus: none" else "Focus: code"),
              state
            )
            press("Let go")
            eventually(!focused.contains(true)) { () =>
              check(
                "text input: the app takes the focus away",
                focused == List(false, false, false) && text("Focus:") == "Focus: none",
                state
              )
              press("Fields on or off")
              def controls = button("Focus the name").toList ++ fields
              check(
                "text input: a signal turns the fields and the button off",
                controls.length == 4 && controls.forall(!AppleInspect.isEnabled(_)),
                controls.map(AppleInspect.isEnabled).toString
              )
              press("Fields on or off")
              check(
                "text input: and on again",
                controls.forall(AppleInspect.isEnabled),
                controls.map(AppleInspect.isEnabled).toString
              )
              area(check, button)(() =>
                largePicture(check, button)(() => if uikit then phone(check, button)(next) else next())
              )
            }
          }
        }
      }
    }
  }

  /** The TextArea section: three lines tall, whatever it holds. */
  private def area(
    check:  Check,
    button: String => Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit = {
    def text(prefix: String) = AppleInspect.allTexts(AppleInspect.rootHandle).find(_.startsWith(prefix)).getOrElse("")
    def press(label: String) = button(label).foreach(AppleInspect.click)
    AppleInspect
      .all(AppleInspect.rootHandle).find(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.TextArea)) match {
      case None =>
        check("text area: it is on screen", false, "no TextArea")
        next()
      case Some(a) =>
        def tall = AppleInspect.frame(a)._4
        def overflow = AppleInspect.areaOverflow(a)
        def hint = AppleInspect.areaHint(a)
        def state =
          s"$tall tall, text $overflow over; hint $hint; ${text("Note:")}; ${text("Focus:")}; focus ${AppleInspect.isFocused(a)}"
        val height = tall
        check("text area: its placeholder shows while it is empty", hint.contains("Notes") && height > 0, state)
        press("Write a note")
        // Once in a while it has no focus here (#191), so a failure says what the focus did, and when.
        val pressed = System.nanoTime()
        var heard = List.empty[(Long, String)]
        def hear(): Unit = {
          val now = s"${text("Focus:")}, focus ${AppleInspect.isFocused(a)}"
          if !heard.headOption.exists(_._2 == now) then heard ::= ((System.nanoTime() - pressed) / 1000000, now)
        }
        hear()
        eventually { hear(); AppleInspect.isFocused(a) } { () =>
          AppleInspect.typeText(a, "one\ntwo\nthree")
          AppleApp.postToUiAfter(200) { () =>
            check(
              "text area: three typed lines reach the app and fit a TextArea of three, the placeholder gone",
              text("Note:") == "Note: 3 lines" && overflow <= 1 && hint.isEmpty && text("Focus:") == "Focus: note",
              s"$state; after the press: ${heard.reverse
                  .map(
                    (
                      ms,
                      what
                    ) => s"$ms ms $what"
                  ).mkString("; ")}"
            )
            // Return by the way the key takes: a new line here, not a submit.
            AppleInspect.typeText(a, "\n")
            AppleInspect.typeText(a, "four")
            AppleApp.postToUiAfter(200) { () =>
              check(
                "text area: a fourth line scrolls inside it, and it is no taller",
                text("Note:") == "Note: 4 lines" && overflow > 1 && tall == height,
                s"$state; was $height tall"
              )
              press("Long note")
              val written = AppleInspect.text(a)
              press("Clear note")
              check(
                "text area: the app writes it and clears it, and the placeholder is back",
                written.contains(Gallery.longNote) && AppleInspect.text(a).forall(_.isEmpty) &&
                  hint.contains("Notes") && text("Note:") == "Note: 0 lines",
                s"${written.map(_.length)} characters; $state"
              )
              press("Let go")
              press("Fields on or off")
              val on = AppleInspect.isEnabled(a)
              press("Fields on or off")
              eventually(!AppleInspect.isFocused(a)) { () =>
                check(
                  "text area: a signal turns it off and on, and the app takes its focus",
                  !on && AppleInspect.isEnabled(a) && !AppleInspect.isFocused(a) && text("Focus:") == "Focus: none",
                  s"on while off: $on; $state"
                )
                next()
              }
            }
          }
        }
    }
  }

  /** What a phone needs of a form: room for the keyboard, a box to tick, and buttons a finger can hit (#180). */
  private def phone(
    check:  Check,
    button: String => Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit = {
    def all = AppleInspect.all(AppleInspect.rootHandle)
    def ofKind(k: WidgetKind) = all.filter(h => AppleInspect.renderer.kindOf(h).contains(k))
    def tall(h:   AppleInspect.Handle) = AppleInspect.frame(h)._4

    val boxes = ofKind(WidgetKind.Checkbox)
    val classes = boxes.flatMap(AppleInspect.all).map(AppleInspect.className)
    check(
      "a Checkbox is a box to tick, not a switch, and high enough for a finger",
      boxes.nonEmpty && !classes.contains("UISwitch") && boxes.forall(tall(_) >= 43.9),
      s"$classes; ${boxes.map(tall)}"
    )

    // 43.9: a layout's sums come out a hair under.
    val pressed = ofKind(WidgetKind.Button) ++ ofKind(WidgetKind.Picker)
    val small = pressed.filter(h => tall(h) < 43.9 || AppleInspect.frame(h)._3 < 43.9)
    check(
      "every Button and Picker is at least 44 points each way",
      pressed.length > 5 && small.isEmpty,
      s"${pressed.length} of them; too small: ${small.map(h => AppleInspect.text(h) -> AppleInspect.frame(h))}"
    )
    val long = button(Gallery.longTitle)
    val before = long.fold(0.0)(tall)
    val screenNow = AppleInspect.all(AppleInspect.rootHandle)
    def labelled(text: String) =
      screenNow.find(h =>
        AppleInspect.renderer.kindOf(h).contains(WidgetKind.Label) && AppleInspect.text(h).contains(text)
      )
    // A label of each size, and a field, each with its height before.
    val texts = (List("Title", "Body", "Caption").map(t => t -> labelled(t)) :+
      ("a field" -> screenNow.find(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.TextField)))).map {
      (
        name,
        h
      ) => (name, h, h.fold(0.0)(tall))
    }
    AppleInspect.largestText(true)
    AppleApp.postToUiAfter(300) { () =>
      val (large, cut) = (long.fold(0.0)(tall), long.fold(99.0)(AppleInspect.titleCut))
      check(
        "at the largest text size a long title takes the lines it needs, none of it cut",
        large > 2 * before && cut <= 0.5,
        s"$before tall, then $large; $cut cut"
      )
      val grown = texts.map { case (name, h, was) => (name, was, h.fold(0.0)(tall)) }
      check(
        "labels and fields follow the text size too, while the app runs",
        grown.forall { case (_, was, now) => was > 0 && now > 1.3 * was },
        grown.map { case (name, was, now) => f"$name $was%.0f to $now%.0f" }.mkString(", ")
      )
      AppleInspect.largestText(false)
      AppleApp.postToUiAfter(300)(() => keyboard(check, button)(next))
    }
  }

  private def keyboard(
    check:  Check,
    button: String => Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit = {
    def bottom(h: AppleInspect.Handle) = AppleInspect.insets(h)._3
    val screen =
      AppleInspect.all(AppleInspect.rootHandle).find(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.Scroll))
    val area =
      AppleInspect.all(AppleInspect.rootHandle).find(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.TextArea))
    AppleInspect.keyboard(0)
    val room = screen.fold(0.0)(bottom)
    button("Write a note").foreach(AppleInspect.click)
    AppleApp.postToUiAfter(600) { () =>
      // Taller than any iPhone's, so that the note is under it wherever the screen was.
      AppleInspect.keyboard(500)
      AppleApp.postToUiAfter(100) { () =>
        val (covered, made) = (area.fold(99.0)(AppleInspect.keyboardCovers), screen.fold(0.0)(bottom))
        check(
          "the keyboard comes up: the screen makes room for it, and the field being typed in is above it",
          covered == 0 && made >= 500 && area.exists(AppleInspect.isFocused),
          s"$covered of the note covered; room at the end $room, then $made"
        )
        button("Let go").foreach(AppleInspect.click)
        AppleInspect.keyboard(0)
        AppleApp.postToUiAfter(600) { () =>
          val after = screen.fold(0.0)(bottom)
          check("the keyboard goes: so does the room", after == room && after < 500, s"$room, then $after")
          sideways(check, screen)(next)
        }
      }
    }
  }

  /** A field inside a sideways Scroll at the end of the screen, put there for this check: it is the screen's own Scroll
    * that has the room and has to move, not the one next to the field.
    */
  private def sideways(
    check:  Check,
    screen: Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit =
    screen.flatMap(AppleInspect.children(_).headOption) match {
      case None =>
        check("the screen has a Scroll with something in it", false, "")
        next()
      case Some(column) =>
        val renderer = AppleInspect.renderer
        val owner = Owner()
        given Owner = owner
        val focus = Var(false)
        val row = Reconciler.mount(
          renderer,
          Scroll(axis = Orientation.Horizontal)(TextField(Var(""))(_ => ()).focused(focus)(focus.set))
        )
        renderer.insertAfter(column, row.handle, AppleInspect.children(column).lastOption)
        val field = AppleInspect.all(row.handle).find(h => renderer.kindOf(h).contains(WidgetKind.TextField))
        AppleApp.postToUiAfter(300) { () =>
          focus.set(true)
          AppleApp.postToUiAfter(600) { () =>
            AppleInspect.keyboard(500)
            AppleApp.postToUiAfter(100) { () =>
              val covered = field.fold(99.0)(AppleInspect.keyboardCovers)
              check(
                "a field in a sideways Scroll inside the screen's is above the keyboard too",
                covered == 0 && field.exists(AppleInspect.isFocused),
                s"$covered of it covered; focused ${field.map(AppleInspect.isFocused)}"
              )
              focus.set(false)
              AppleInspect.keyboard(0)
              renderer.removeChild(column, row.handle)
              row.dispose()
              owner.dispose()
              AppleApp.postToUiAfter(300)(next)
            }
          }
        }
    }

  /** A 9 MB picture: not there when the button returns, which is what decoding it elsewhere means, and there soon. */
  private def largePicture(
    check:  Check,
    button: String => Option[AppleInspect.Handle]
  )(
    next: () => Unit
  ): Unit = {
    def press(label: String) = button(label).foreach(AppleInspect.click)
    def images =
      AppleInspect
        .all(AppleInspect.rootHandle).filter(h => AppleInspect.renderer.kindOf(h).contains(WidgetKind.Image))
        .map(h => AppleInspect.hasImage(h).contains(true))
    val before = images
    press("Large picture")
    val early = images
    eventually(images.count(identity) == before.length + 1) { () =>
      check(
        "a large picture is decoded off the UI thread, and shown when it is ready",
        early.length == before.length + 1 && early.count(identity) == before.length &&
          images.count(identity) == before.length + 1,
        s"$before, then $early, then $images"
      )
      press("No large picture")
      press("Large picture")
      press("No large picture")
      AppleApp.postToUiAfter(1500) { () =>
        check("one that is removed while it is decoded is dropped", images == before, images.toString)
        next()
      }
    }
  }

}
