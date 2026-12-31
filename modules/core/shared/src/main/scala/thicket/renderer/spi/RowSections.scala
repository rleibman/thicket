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

/** One stretch of a list: the rows from `start` up to the next section's. A blank `title` has no heading. */
final case class RowSection(
  title: String,
  start: Int
)

/** Where a list's headings are.
  *
  * Some toolkits have sections of their own and need only [[sections]]. The others show one flat list of places, of
  * which some are headings and the rest are rows: [[placeCount]] and [[at]] are that list.
  */
final class RowSections private (
  val sections: IndexedSeq[RowSection],
  /** How many rows there are, headings not counted. */
  val rowCount: Int
) {

  private val headed: Array[RowSection] = sections.filter(_.title.nonEmpty).toArray

  // Where each heading is in the flat list: after the rows before it and the headings before it.
  private val headingPlaces: Array[Int] = headed.zipWithIndex.map { case (s, i) => s.start + i }

  /** Whether there is any heading at all. */
  def nonEmpty: Boolean = headed.nonEmpty

  /** Rows and headings together. */
  def placeCount: Int = rowCount + headed.length

  /** What is at `place` in the flat list: a heading's title, or a row's number. O(log headings). */
  def at(place: Int): Either[String, Int] = {
    val i = java.util.Arrays.binarySearch(headingPlaces, place)
    if i >= 0 then Left(headed(i).title)
    else Right(place - (-i - 1))
  }

  /** The section row `row` is in, if the list has sections. */
  def sectionOf(row: Int): Option[RowSection] =
    if sections.isEmpty then None
    else {
      val i = sections.lastIndexWhere(_.start <= row)
      if i < 0 then None else Some(sections(i))
    }

}

object RowSections {

  /** `rowCount` rows and no headings. */
  def flat(rowCount: Int): RowSections = new RowSections(IndexedSeq.empty, rowCount)

  /** One section wherever the title differs from the row before; none at all when every title is blank. */
  private[thicket] def of(titles: Iterable[String]): RowSections = {
    val found = IndexedSeq.newBuilder[RowSection]
    var last: Option[String] = None
    var row = 0
    titles.foreach { t =>
      if !last.contains(t) then {
        found += RowSection(t, row)
        last = Some(t)
      }
      row += 1
    }
    val sections = found.result()
    new RowSections(if sections.exists(_.title.nonEmpty) then sections else IndexedSeq.empty, row)
  }

}
