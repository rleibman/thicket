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
import thicket.signals.{Checks, Var}
import thicket.testing.TestScreen
import zio.test.*

/** `TestScreen.waitUntil`, which needs a second thread, so not on Scala.js. */
object TestScreenWaitSpec extends ZIOSpecDefault {

  def spec =
    suite("TestScreen.waitUntil")(
      test("sees work another thread sends to the UI thread, and gives up when there is none") {
        val chk = Checks()
        val state = Var("Loading")
        val s = TestScreen(Label(state))
        val load = new Thread(() => {
          Thread.sleep(50)
          UiThread.run(() => state.set("Loaded"))
        })
        load.start()
        s.waitUntil(s.shows("Loaded"))
        val gaveUp =
          try { s.waitUntil(s.shows("Never"), timeoutMillis = 20); "" }
          catch { case e: AssertionError => e.getMessage }
        chk.eq(gaveUp, """what the test waited for didn't happen in 20 ms. On the screen: "Loaded"""")
        load.join()
        s.close()
        chk.result
      }
    )

}
