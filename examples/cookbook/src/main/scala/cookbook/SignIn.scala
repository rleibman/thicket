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

package cookbook

// show
import thicket.core.{Element, UiThread}
import thicket.core.dsl.*
import thicket.effect.zio.*
import thicket.renderer.{ContentHint, SubmitLabel, TextInput, TextRole}
import thicket.signals.{Owner, Signal, Var}
import zio.IO

/** `check` answers with what to tell the user when it refuses. */
final class SignIn(
  check:      (String, String) => IO[String, Unit],
  onSignedIn: () => Unit
)(using
  UiRuntime[Any],
  Owner
) {

  val email = Var("")
  val password = Var("")
  val busy = Var(false)
  val problem = Var("")

  val ready: Signal[Boolean] =
    Signal.computed(email().contains('@') && password().nonEmpty && !busy())

  def signIn(): Unit =
    if ready.now then {
      busy.set(true)
      problem.set("")
      check(email.now, password.now).either
        .map(answer => UiThread.run(() => finished(answer))) // signals are changed on the UI thread only
        .launch
    }

  private def finished(answer: Either[String, Unit]): Unit = {
    busy.set(false)
    answer.fold(problem.set, _ => onSignedIn())
  }

}

def signInScreen(model: SignIn): Element = {
  val inPassword = Var(false)
  Column(spacing = 12, padding = 16)(
    Label("Sign in", style = TextRole.Title),
    TextField(model.email, placeholder = "Email", input = TextInput.email.copy(submit = SubmitLabel.Next))(
      model.email.set
    ).onSubmit(inPassword.set(true)),
    SecureField(
      model.password,
      placeholder = "Password",
      input = TextInput(content = Some(ContentHint.Password), submit = SubmitLabel.Go)
    )(model.password.set).focused(inPassword)(inPassword.set).onSubmit(model.signIn()),
    Show(model.problem.map(_.nonEmpty))(Label(model.problem)),
    Button(model.busy.map(if _ then "Signing in…" else "Sign in"), enabled = model.ready)(model.signIn())
  )
}
// end
