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

package thicket.renderer.spi

/** Where the lines of a [[WidgetKind.WrapRow]] break, for the renderers that lay it out themselves.
  *
  * Each child takes its natural width, or `room` if it is wider. It goes on the line being filled if it fits there
  * after `spacing`, and starts the next one if not. An empty line never comes out of it: a child too wide for any line
  * has one to itself.
  */
private[thicket] object WrapLines {

  /** The children on each line, as ranges of indices. */
  def of(
    widths:  IndexedSeq[Int],
    spacing: Int,
    room:    Int
  ): Vector[Range] = {
    val lines = Vector.newBuilder[Range]
    var first = 0
    var used = 0
    widths.indices.foreach { i =>
      val width = widths(i) min room
      // In Long: `room` may be Int.MaxValue, for "as wide as it likes".
      if i > first && used.toLong + spacing + width > room then {
        lines += (first until i)
        first = i
        used = width
      } else used = if i == first then width else used + spacing + width
    }
    if widths.nonEmpty then lines += (first until widths.length)
    lines.result()
  }

}
