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

import thicket.testing.TestScreen
import zio.test.*

/** What an app's own test can ask of every screen: that a screen reader can name all there is on it. */
object GalleryAccessibilitySpec extends ZIOSpecDefault {

  private def on[A](body: TestScreen => A): A = {
    val screen = TestScreen.app(Gallery.app())
    try body(screen)
    finally screen.close()
  }

  def spec =
    suite("the gallery, to a screen reader")(
      test("every control has a name, on every screen") {
        val found = on { screen =>
          Seq("/", "/big", "/sections", "/book/7").flatMap { path =>
            val _ = screen.follow(s"${Gallery.scheme}:/$path")
            screen.unnamed.map(path -> _)
          }
        }
        assertTrue(found.isEmpty)
      },
      test("every section's title is a heading") {
        val headings = on(_.headings)
        assertTrue(headings.contains("Title"), headings.count(_ != "Title") >= 20)
      }
    ) @@ TestAspect.sequential

}
