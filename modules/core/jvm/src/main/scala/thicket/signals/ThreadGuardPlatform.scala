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

package thicket.signals

private[signals] object ThreadGuardPlatform {

  /** The owner is fixed here, not at the first check: a worker's early write would otherwise take the graph, and the UI
    * thread's own writes would throw from then on (#173).
    */
  def owningThread: ThreadGuard = {
    val owner = Thread.currentThread()
    op => {
      val current = Thread.currentThread()
      if current ne owner then
        throw new IllegalStateException(
          s"$op was called on thread '${current.getName}' but the signal graph is owned by " +
            s"'${owner.getName}'. Signals are single-threaded; marshal onto the UI thread " +
            "(see docs/07 §7.7)."
        )
    }
  }

}
