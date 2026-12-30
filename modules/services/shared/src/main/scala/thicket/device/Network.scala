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

package thicket.device

import thicket.signals.Signal

/** What the device is connected to. */
enum Connection {

  /** No network. */
  case Offline

  /** A network, or a VPN over one.
    *
    * @param metered
    *   the user may be paying for the data, or has asked apps to use less of it: put off what is large and can wait
    */
  case Online(metered: Boolean)

  def isOnline: Boolean = this != Offline

}

/** The device's connection, followed.
  *
  * Online means there is a network to try, not that a server answers: a hotel's sign-in page and a router without the
  * internet are online. So try the request and handle its failure; use this to say why nothing is loading, to try again
  * when it changes, and to put off a large download.
  */
trait Network {

  /** Now, and as it changes. Changes on the UI thread. */
  def state: Signal[Connection]

}
