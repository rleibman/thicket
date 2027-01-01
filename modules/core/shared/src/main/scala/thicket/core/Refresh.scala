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

import thicket.signals.Signal

/** How a list is reloaded by hand, for [[dsl.LazyColumn]]: a pull down on a phone, Ctrl+R or ⌘R on a computer.
  *
  * {{{
  * LazyColumn(meals, _.id, refresh = Refresh(model.loading)(model.reload()))(row)
  * }}}
  *
  * `refreshing` is what the spinner shows, so the app must make it true while it loads and false when it is done. A
  * request made while it is true is ignored.
  *
  * `title` is what TalkBack calls it among a row's actions, since pulling is hard with a screen reader on; give it in
  * your app's language.
  */
final class Refresh private (
  private[thicket] val refreshing: Signal[Boolean],
  private[thicket] val request:    Option[() => Unit],
  private[thicket] val title:      String
)

object Refresh {

  /** The list cannot be reloaded by hand. */
  val none: Refresh = new Refresh(Signal.const(false), None, "")

  def apply(
    refreshing: Signal[Boolean],
    title:      String = "Refresh"
  )(
    onRefresh: => Unit
  ): Refresh = new Refresh(refreshing, Some(() => if !refreshing.now then onRefresh), title)

}
