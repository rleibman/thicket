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

import thicket.renderer.WidgetKind
import thicket.renderer.apple.{AppleApp, AppleInspect, Shim}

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
    button: String => Option[Shim.Handle]
  )(
    next: () => Unit
  ): Unit = {
    val uikit = AppleApp.renderer.platform == "uikit"
    val texts = () => AppleInspect.allTexts(AppleApp.rootHandle)
    def text(prefix: String) = texts().find(_.startsWith(prefix)).getOrElse("")
    // In order on the screen: the TextField of the section before, then this section's three.
    val fields =
      AppleInspect
        .all(AppleApp.rootHandle).filter(h => AppleApp.renderer.kindOf(h).contains(WidgetKind.TextField)).slice(1, 4)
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
              area(check, button)(next)
            }
          }
        }
      }
    }
  }

  /** The TextArea section: three lines tall, whatever it holds. */
  private def area(
    check:  Check,
    button: String => Option[Shim.Handle]
  )(
    next: () => Unit
  ): Unit = {
    def text(prefix: String) = AppleInspect.allTexts(AppleApp.rootHandle).find(_.startsWith(prefix)).getOrElse("")
    def press(label: String) = button(label).foreach(AppleInspect.click)
    AppleInspect.all(AppleApp.rootHandle).find(h => AppleApp.renderer.kindOf(h).contains(WidgetKind.TextArea)) match {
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
        eventually(AppleInspect.isFocused(a)) { () =>
          AppleInspect.typeText(a, "one\ntwo\nthree")
          AppleApp.postToUiAfter(200) { () =>
            check(
              "text area: three typed lines reach the app and fit a TextArea of three, the placeholder gone",
              text("Note:") == "Note: 3 lines" && overflow <= 1 && hint.isEmpty && text("Focus:") == "Focus: note",
              state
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

}
