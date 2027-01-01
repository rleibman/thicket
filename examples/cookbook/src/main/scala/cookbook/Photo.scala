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
import java.nio.file.{Files, Path, StandardCopyOption}
import thicket.core.Element
import thicket.core.dsl.*
import thicket.pickers.Photos
import thicket.renderer.ImageSource
import thicket.signals.Var
import thicket.storage.AppDirs

def photoScreen(
  photos: Photos,
  dirs:   AppDirs
): Element = {
  val chosen = Var(Option.empty[Path])

  // What the picker hands over is a copy in the cache, which the system may empty: move it to keep it.
  def keep(picked: Path): Unit = {
    val kept = dirs.data.resolve(picked.getFileName.toString)
    chosen.set(Some(Files.move(picked, kept, StandardCopyOption.REPLACE_EXISTING)))
  }

  Column(spacing = 12, padding = 16)(
    Switch(chosen) {
      case Some(path) => Image(ImageSource.FromFile(path.toString)).accessibleLabel("The photo you chose")
      case None       => Label("No photo yet.")
    },
    Button("Choose a photo")(photos.pick()(_.headOption.foreach(keep)))
  )
}
// end
