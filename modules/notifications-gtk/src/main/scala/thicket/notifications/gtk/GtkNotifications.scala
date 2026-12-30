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

package thicket.notifications.gtk

import scala.scalanative.unsafe.*
import thicket.core.GcState
import thicket.device.Availability
import thicket.notifications.*
import thicket.renderer.gtk.GtkApp
import thicket.signals.Disposable

/** The app's notifications on Linux, through `GApplication`: the desktop's own service shows them. Inside `GtkApp.run`.
  *
  * GNOME shows them only for an app it knows: a `.desktop` file named after the application id
  * (`dev.thicket.gallery.desktop`) must be installed. Nobody is asked for a permission.
  *
  * Linux keeps none for later, so one scheduled is shown only if the app is running then, and is lost when it quits.
  */
object GtkNotifications extends Notifications {

  // Not in the bindings.
  @extern
  private object gio {

    def g_notification_new(title: CString): Ptr[Byte] = extern
    def g_notification_set_body(
      n:    Ptr[Byte],
      body: CString
    ): Unit = extern
    def g_notification_set_default_action_and_target_value(
      n:      Ptr[Byte],
      action: CString,
      target: Ptr[Byte]
    ): Unit = extern
    def g_application_send_notification(
      app: Ptr[Byte],
      id:  CString,
      n:   Ptr[Byte]
    ): Unit = extern
    def g_application_withdraw_notification(
      app: Ptr[Byte],
      id:  CString
    ):                                    Unit = extern
    def g_variant_new_string(s: CString): Ptr[Byte] = extern
    def g_variant_get_string(
      v:      Ptr[Byte],
      length: Ptr[CSize]
    ):                                     CString = extern
    def g_variant_type_new(s:  CString):   Ptr[Byte] = extern
    def g_variant_type_free(t: Ptr[Byte]): Unit = extern
    def g_simple_action_new(
      name:      CString,
      parameter: Ptr[Byte]
    ): Ptr[Byte] = extern
    def g_action_map_add_action(
      map:    Ptr[Byte],
      action: Ptr[Byte]
    ): Unit = extern
    def g_action_group_activate_action(
      group:     Ptr[Byte],
      name:      CString,
      parameter: Ptr[Byte]
    ):                                Unit = extern
    def g_object_unref(o: Ptr[Byte]): Unit = extern
    def g_signal_connect_data(
      instance:    Ptr[Byte],
      signal:      CString,
      handler:     CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Byte], Unit],
      data:        Ptr[Byte],
      destroyData: Ptr[Byte],
      flags:       CInt
    ): CUnsignedLong = extern

  }

  private val inbox = Opened(GtkApp.postToUi)
  private val later = WhileRunning(
    () => System.currentTimeMillis(),
    (
      ms,
      f
    ) => GtkApp.postToUiAfter(ms)(f),
    send
  )

  /** Those sent, so that all of them can be taken down. */
  private val sent = scala.collection.mutable.Set.empty[String]

  private val activated: CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Byte], Unit] =
    CFuncPtr3.fromScalaFunction(
      (
        _:      Ptr[Byte],
        target: Ptr[Byte],
        _:      Ptr[Byte]
      ) =>
        GcState.guarded {
          val id = fromCString(gio.g_variant_get_string(target, null))
          sent -= id
          GtkApp.present()
          inbox.opened(id)
        }
    )

  private def app: Ptr[Byte] = GtkApp.applicationHandle

  /** The action a notification carries: how the desktop says it was opened. */
  lazy private val action: Unit = {
    val string = gio.g_variant_type_new(c"s")
    val a = gio.g_simple_action_new(c"thicket-notice", string)
    gio.g_variant_type_free(string)
    val _ = gio.g_signal_connect_data(a, c"activate", activated, null, null, 0)
    gio.g_action_map_add_action(app, a)
    gio.g_object_unref(a)
  }

  def availability: Availability = Availability.Available

  def show(notice: Notice): Unit = {
    later.cancel(notice.id)
    send(notice)
  }

  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit = later.schedule(notice, atMillis)

  def cancel(id: String): Unit = {
    later.cancel(id)
    sent -= id
    Zone(gio.g_application_withdraw_notification(app, toCString(id)))
  }

  def cancelAll(): Unit = {
    later.cancelAll()
    sent.toList.foreach(cancel)
  }

  def onOpen(f: String => Unit): Disposable = {
    val _ = action
    inbox.listen(f)
  }

  private def send(notice: Notice): Unit =
    Zone {
      action
      val n = gio.g_notification_new(toCString(notice.title))
      if notice.body.nonEmpty then gio.g_notification_set_body(n, toCString(notice.body))
      gio.g_notification_set_default_action_and_target_value(
        n,
        c"app.thicket-notice",
        gio.g_variant_new_string(toCString(notice.id))
      )
      gio.g_application_send_notification(app, toCString(notice.id), n)
      gio.g_object_unref(n)
      sent += notice.id
    }

  /** For self-tests: what the desktop does when the user opens one. */
  object testing {

    def open(id: String): Unit =
      Zone(gio.g_action_group_activate_action(app, c"thicket-notice", gio.g_variant_new_string(toCString(id))))

    def waiting: Int = later.size

  }

}
