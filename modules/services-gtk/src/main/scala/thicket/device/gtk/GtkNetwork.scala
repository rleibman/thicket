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

package thicket.device.gtk

import scala.scalanative.unsafe.*
import thicket.core.GcState
import thicket.device.*
import thicket.signals.{Signal, Var}

/** The connection, from GIO's `GNetworkMonitor`: NetworkManager's word where that runs, else whether the kernel has a
  * route out. Metered is what NetworkManager says it is; without it, never. Process-wide; first use on the UI thread.
  */
object GtkNetwork extends Network {

  // Not in the bindings.
  @extern
  private object gio {

    def g_network_monitor_get_default():                             Ptr[Byte] = extern
    def g_network_monitor_get_network_available(monitor: Ptr[Byte]): CInt = extern
    def g_network_monitor_get_network_metered(monitor:   Ptr[Byte]): CInt = extern

    def g_signal_connect_data(
      instance:    Ptr[Byte],
      signal:      CString,
      handler:     CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Byte], Unit],
      data:        Ptr[Byte],
      destroyData: Ptr[Byte],
      flags:       CInt
    ): CUnsignedLong = extern

  }

  private def read(monitor: Ptr[Byte]): Connection =
    if gio.g_network_monitor_get_network_available(monitor) == 0 then Connection.Offline
    else Connection.Online(metered = gio.g_network_monitor_get_network_metered(monitor) != 0)

  private val changed: CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Byte], Unit] =
    CFuncPtr3.fromScalaFunction(
      (
        monitor: Ptr[Byte],
        _:       Ptr[Byte],
        _:       Ptr[Byte]
      ) => GcState.guarded(current.set(read(monitor)))
    )

  lazy private val current: Var[Connection] = {
    val monitor = gio.g_network_monitor_get_default()
    val v = Var(read(monitor))
    // Not "network-changed": where NetworkManager runs, its monitor changes these two and never sends that.
    val _ = gio.g_signal_connect_data(monitor, c"notify::network-available", changed, null, null, 0)
    val _ = gio.g_signal_connect_data(monitor, c"notify::network-metered", changed, null, null, 0)
    v
  }

  def state: Signal[Connection] = current

}
