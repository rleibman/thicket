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
              next()
            }
          }
        }
      }
    }
  }

}
