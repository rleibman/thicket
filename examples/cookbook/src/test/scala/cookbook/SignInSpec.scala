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
import thicket.effect.zio.UiRuntime
import thicket.testing.TestScreen
import zio.ZIO
import zio.test.*

object SignInSpec extends ZIOSpecDefault {

  private given UiRuntime[Any] = UiRuntime.default

  def spec =
    suite("sign in")(
      test("a wrong password is told, and the right one goes on") {
        var signedIn = false
        val screen = TestScreen(
          signInScreen(
            SignIn(
              (
                _,
                password
              ) => ZIO.fail("That password isn't right.").unless(password == "leeks").unit,
              () => signedIn = true
            )
          )
        )
        val offAtFirst = !screen.isEnabled("Sign in")
        screen.typeText("Email", "ann@example.com")
        screen.typeText("Password", "onions")
        screen.tap("Sign in")
        screen.waitUntil(screen.shows("That password isn't right."))
        screen.typeText("Password", "leeks")
        screen.submit("Password")
        screen.waitUntil(signedIn)
        val unnamed = screen.unnamed
        screen.close()
        assertTrue(offAtFirst, unnamed.isEmpty)
      }
    ) @@ TestAspect.sequential @@ TestAspect.withLiveClock

}
// end
