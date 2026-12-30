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

import thicket.core.UiThread

/** What every host does once, on the UI thread, before it mounts anything. */
object Host {

  /** Binds the signal graph to the calling thread — a stray cross-thread write then fails loudly instead of corrupting
    * the graph (docs/05 A-06) — and routes everything posted through [[UiThread]] onto it with `post`.
    *
    * One call rather than two, because the two are one decision: the thread `ThreadGuard` accepts must be the thread
    * `post` delivers to. Hosts used to install only the guard.
    */
  def install(post: (() => Unit) => Unit): Unit = {
    thicket.signals.ThreadGuard.install(thicket.signals.ThreadGuard.owningThread)
    UiThread.install(post)
  }

}
