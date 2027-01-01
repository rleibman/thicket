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

package thicket.renderer.gtk

import scala.scalanative.unsafe.*
import sn.gnome.gtk4.internal.*

/** What a screen reader is told of a widget, beyond what GTK tells it by itself. */
private[gtk] object Accessible {

  @extern
  private object gobject {

    def g_object_set(
      target: Ptr[Byte],
      first:  CString,
      rest:   Any*
    ): Unit = extern

  }

  def setName(
    widget: Ptr[GtkWidget],
    name:   String
  ): Unit =
    Zone(
      gtk_accessible_update_property(
        widget.asInstanceOf[Ptr[GtkAccessible]],
        GtkAccessibleProperty.GTK_ACCESSIBLE_PROPERTY_LABEL,
        toCString(name),
        -1
      )
    )

  def makeHeading(widget: Ptr[GtkWidget]): Unit = setRole(widget, GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_HEADING)

  /** Decoration, which a screen reader passes over. The role and not the "hidden" state, with which a picture was
    * measured to be read all the same.
    */
  def hide(widget: Ptr[GtkWidget]): Unit = setRole(widget, GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_NONE)

  /** Something to press: read by its name or, without one, by what is in it. A heading stays one. */
  def makeButton(
    widget: Ptr[GtkWidget],
    link:   Boolean
  ): Unit =
    if gtk_accessible_get_accessible_role(widget.asInstanceOf[Ptr[GtkAccessible]]) !=
        GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_HEADING
    then
      setRole(
        widget,
        if link then GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_LINK else GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_BUTTON
      )

  /** GTK takes a widget's role only until it is first shown. */
  private def setRole(
    widget: Ptr[GtkWidget],
    role:   GtkAccessibleRole
  ): Unit = gobject.g_object_set(widget.asInstanceOf[Ptr[Byte]], c"accessible-role", role.value.toInt, null)

}
