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

package thicket.sqlite

/** The little that has to be known about SQL as text. */
private[thicket] object SqlText {

  // Comments, quoted text in SQLite's four ways, words, and anything else a character at a time.
  private val token =
    """(?s)--[^\n]*|/\*.*?(?:\*/|\z)|'[^']*'|"[^"]*"|`[^`]*`|\[[^\]]*\]|[A-Za-z_][A-Za-z_0-9$]*|\s+|.""".r

  /** Whether another statement follows the first. A trigger's body has semicolons of its own, and ends at `; END`. */
  def hasSecondStatement(sql: String): Boolean = {
    val semicolon = sql.indexOf(';')
    // Nearly every statement is done here.
    semicolon >= 0 && sql.substring(semicolon + 1).exists(!_.isWhitespace) && {
      val tokens = token
        .findAllIn(sql).filterNot(t => t.isBlank || t.startsWith("--") || t.startsWith("/*"))
        .map(_.toLowerCase(java.util.Locale.ROOT)).toVector.dropWhile(_ == ";")
      val end =
        if isTrigger(tokens) then
          tokens.indexOfSlice(Seq(";", "end", ";")) match {
            case -1 => -1
            case i  => i + 2
          }
        else tokens.indexOf(";")
      end >= 0 && tokens.drop(end).exists(_ != ";")
    }
  }

  private def isTrigger(tokens: Vector[String]): Boolean =
    tokens.take(6).filterNot(Set("explain", "query", "plan", "temp", "temporary")).startsWith(Seq("create", "trigger"))

}
