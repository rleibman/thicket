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
import thicket.core.{Action, Element, Links, Nav, NavHost, Screen}
import thicket.core.dsl.*
import thicket.renderer.AlertAction
import thicket.signals.Var

enum Route {

  case Home
  case Note(id: Int)
  case Edit(id: Int)

}

final class Notes {

  val texts = Var(Map(1 -> "Buy leeks", 2 -> "Call Ann"))

}

def notesApp(notes: Notes): NavHost[Route] = {
  val nav = Nav[Route](Route.Home)
  NavHost(
    nav,
    links = Links[Route](
      write = {
        case Route.Home     => "/"
        case Route.Note(id) => s"/note/$id"
        case Route.Edit(id) => s"/note/$id/edit"
      },
      read = {
        case "/"               => Some(Route.Home)
        case s"/note/$id/edit" => id.toIntOption.map(Route.Edit(_))
        case s"/note/$id"      => id.toIntOption.map(Route.Note(_))
        case _                 => None
      }
    )
  ) {
    case Route.Home     => Screen("Notes", listOf(notes, nav))
    case Route.Note(id) =>
      Screen(
        "Note",
        Label(notes.texts.map(_.getOrElse(id, "This note is gone."))),
        actions = Seq(Action("Edit")(nav.push(Route.Edit(id))))
      )
    case Route.Edit(id) => editor(notes, nav, id)
  }
}

private def listOf(
  notes: Notes,
  nav:   Nav[Route]
): Element =
  LazyColumn(notes.texts.map(_.toSeq.sortBy(_._1)), key = (n: (Int, String)) => n._1) { note =>
    Row(padding = 12)(Label(note.map(_._2)).grow).onTap(nav.push(Route.Note(note.now._1)))
  }

private def editor(
  notes: Notes,
  nav:   Nav[Route],
  id:    Int
): Screen = {
  val before = notes.texts.now.getOrElse(id, "")
  val draft = Var(before)
  val asking = Var(false)
  Screen(
    "Edit note",
    Column(spacing = 12, padding = 16)(
      TextArea(draft, placeholder = "Note")(draft.set),
      Show(asking)(
        Alert("Delete this note?", "This can't be undone.")(
          AlertAction("Delete", destructive = true) {
            notes.texts.update(_ - id)
            nav.reset(Route.Home)
          },
          AlertAction("Keep", cancel = true)(asking.set(false))
        )(asking.set(false)) // dismissed without choosing: the app must take it down too
      )
    ),
    actions = Seq(
      Action("Delete")(asking.set(true)),
      Action("Save") {
        notes.texts.update(_.updated(id, draft.now))
        val _ = nav.pop()
      }
    )
  )
}
// end
