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
import thicket.core.Element
import thicket.core.dsl.*
import thicket.signals.Var
import thicket.storage.Preferences

/** A setting is read once, when the app starts, and written each time the user changes it. */
final class Settings(saved: Preferences) {

  val sizes: Seq[String] = Seq("2 people", "4 people", "6 people")

  val hideDone = Var(saved.getBoolean("hideDone").getOrElse(false))
  val size = Var(saved.getLong("size").fold(0)(_.toInt).max(0).min(sizes.size - 1))

  def setHideDone(on: Boolean): Unit = {
    hideDone.set(on)
    saved.putBoolean("hideDone", on)
  }

  def setSize(index: Int): Unit = {
    size.set(index)
    saved.putLong("size", index)
  }

}

def settingsScreen(settings: Settings): Element =
  Column(spacing = 16, padding = 16)(
    Row(spacing = 12)(
      Label("Hide what is done").grow,
      Toggle(settings.hideDone)(settings.setHideDone).accessibleLabel("Hide what is done")
    ),
    Row(spacing = 12)(
      Label("Cook for").grow,
      Picker(settings.sizes, settings.size)(settings.setSize).accessibleLabel("Cook for")
    )
  )
// end
