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
import thicket.core.{Element, Refresh, UiThread}
import thicket.core.dsl.*
import thicket.effect.zio.*
import thicket.renderer.{Emphasis, SwipeAction}
import thicket.signals.{Owner, Signal, Var}
import zio.IO

final case class Meal(
  id:   Int,
  name: String,
  day:  String
)

final class Meals(
  fetch:  IO[String, Seq[Meal]],
  delete: Meal => IO[String, Unit]
)(using
  UiRuntime[Any],
  Owner
) {

  val all = Var(Seq.empty[Meal])
  val loading = Var(false)
  val problem = Var("")

  val isEmpty: Signal[Boolean] = Signal.computed(all().isEmpty && !loading() && problem().isEmpty)

  def reload(): Unit = {
    loading.set(true)
    fetch.either
      .map(answer =>
        UiThread.run { () =>
          loading.set(false)
          problem.set(answer.left.getOrElse(""))
          answer.foreach(all.set) // after a failure the old list stays
        }
      )
      .launch
  }

  /** The row goes at once, and comes back before those it stood before if the server refuses. */
  def remove(meal: Meal): Unit = {
    val below = all.now.dropWhile(_.id != meal.id).drop(1).map(_.id).toSet
    all.update(_.filterNot(_.id == meal.id))
    delete(meal).launch(
      using summon,
      summon,
      ErrorPresenter { why =>
        all.update { now => // others may have gone meanwhile, so only this one is put back
          val (above, rest) = now.filterNot(_.id == meal.id).span(m => !below(m.id))
          (above :+ meal) ++ rest
        }
        problem.set(why)
      }
    )
  }

}

def mealsScreen(model: Meals)(open: Meal => Unit): Element =
  Column(padding = 16)(
    Show(model.problem.map(_.nonEmpty))(
      Row(spacing = 8)(Label(model.problem).grow, Button("Try again")(model.reload()))
    ),
    Show(model.isEmpty)(Label("No meals planned yet.", emphasis = Emphasis.Secondary)),
    LazyColumn(
      model.all,
      key = (m: Meal) => m.id,
      section = (m: Meal) => m.day,
      refresh = Refresh(model.loading)(model.reload()),
      swipe = (m: Meal) => Seq(SwipeAction("Delete", destructive = true)(model.remove(m)))
    )(meal => Row(padding = 12)(Label(meal.map(_.name)).grow).onTap(open(meal.now))).grow
  )
// end
