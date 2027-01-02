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

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8

/** The address of each screen, for [[NavHost]]: what a link to the app opens, and how the screens a phone closed in the
  * background are written down and found again.
  *
  * {{{
  * NavHost(nav, links = Links(
  *   write = { case Home => "/"; case Recipe(id) => s"/recipe/\$id" },
  *   read  = { case "/" => Some(Home); case s"/recipe/\$id" => Some(Recipe(id)); case _ => None }
  * ))(screenFor)
  * }}}
  *
  * `read` is given the path of the link, whatever its beginning: `https://example.com/recipe/5` and `myapp://recipe/5`
  * are both `/recipe/5`. A query stays on it, as it was sent. None means the app has no such screen, and nothing opens.
  * A link may come from anyone, so `read` should check what it is given.
  */
final class Links[R] private (
  private[core] val write: Option[R => String],
  private[core] val read:  String => Option[R]
)

object Links {

  def apply[R](
    write: R => String,
    read:  String => Option[R]
  ): Links[R] = new Links(Some(write), read)

  /** No screen has an address. */
  private[core] def none[R]: Links[R] = new Links(None, _ => None)

  private val Address = """([a-zA-Z][a-zA-Z0-9+.\-]*):(//)?([^#]*)(?:#.*)?""".r

  /** The path and query of `link`. A web address starts with the site's name, which is not part of it; an app's own
    * scheme has none, so there the first word is already the path.
    */
  private[thicket] def pathOf(link: String): String = {
    val rest = link match {
      case Address(scheme, slashes, after) if slashes != null && scheme.toLowerCase.matches("https?") =>
        after.dropWhile(c => c != '/' && c != '?')
      case Address(_, _, after) => after
      case path                 => path.takeWhile(_ != '#')
    }
    val (path, query) = rest.span(_ != '?')
    "/" + decoded(path).dropWhile(_ == '/') + query
  }

  /** `%C3%A9` as `é`. Anything that is not such a code is left as it is. */
  private def decoded(s: String): String =
    if !s.contains('%') then s
    else {
      val in = s.getBytes(UTF_8)
      val out = ByteBuffer.allocate(in.length)
      var i = 0
      while i < in.length do {
        val code =
          if in(i) == '%' && i + 2 < in.length then {
            val (high, low) = (Character.digit(in(i + 1).toChar, 16), Character.digit(in(i + 2).toChar, 16))
            if high >= 0 && low >= 0 then high * 16 + low else -1
          } else -1
        if code >= 0 then { val _ = out.put(code.toByte); i += 3 }
        else { val _ = out.put(in(i)); i += 1 }
      }
      String(out.array, 0, out.position, UTF_8)
    }

}
