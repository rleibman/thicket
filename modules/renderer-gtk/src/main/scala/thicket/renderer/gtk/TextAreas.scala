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

import scala.collection.mutable
import scala.scalanative.unsafe.*
import sn.gnome.gtk4.internal.*
import sn.gnome.pango.internal.pango_layout_get_pixel_size

/** The TextAreas on screen: a `GtkTextView` in a framed scroller, under an overlay that holds the placeholder, which a
  * `GtkTextView` has not. The overlay is the handle.
  */
final private[gtk] class TextAreas {

  final private case class Area(
    view:     Ptr[GtkTextView],
    scroller: Ptr[GtkScrolledWindow],
    hint:     Ptr[GtkWidget],
    changed:  Long
  )

  private val areas = mutable.Map.empty[Ptr[GtkWidget], Area]

  /** Between the frame and the text, on every side. */
  private val margin = 8

  def size: Int = areas.size

  def has(handle: Ptr[GtkWidget]): Boolean = areas.contains(handle)

  def view(handle: Ptr[GtkWidget]): Ptr[GtkWidget] = areas(handle).view.asInstanceOf[Ptr[GtkWidget]]

  def buffer(handle: Ptr[GtkWidget]): Ptr[GtkTextBuffer] = gtk_text_view_get_buffer(areas(handle).view)

  def create(): Ptr[GtkWidget] = {
    val overlay = gtk_overlay_new()
    val scrolled = gtk_scrolled_window_new()
    val scroller = scrolled.asInstanceOf[Ptr[GtkScrolledWindow]]
    val text = gtk_text_view_new()
    val view = text.asInstanceOf[Ptr[GtkTextView]]
    gtk_scrolled_window_set_has_frame(scroller, Handles.gbool(true))
    // Lines wrap, so there is nothing to scroll to sideways.
    gtk_scrolled_window_set_policy(scroller, GtkPolicyType.GTK_POLICY_NEVER, GtkPolicyType.GTK_POLICY_AUTOMATIC)
    gtk_text_view_set_wrap_mode(view, GtkWrapMode.GTK_WRAP_WORD_CHAR)
    // Tab goes to the next control, as from any other field in a form.
    gtk_text_view_set_accepts_tab(view, Handles.gbool(false))
    gtk_text_view_set_left_margin(view, margin)
    gtk_text_view_set_right_margin(view, margin)
    gtk_text_view_set_top_margin(view, margin)
    gtk_text_view_set_bottom_margin(view, margin)
    gtk_scrolled_window_set_child(scroller, text)
    gtk_overlay_set_child(overlay.asInstanceOf[Ptr[GtkOverlay]], scrolled)

    val hint = Zone(gtk_label_new(toCString("")))
    Zone(gtk_widget_add_css_class(hint, toCString("dim-label")))
    gtk_widget_set_halign(hint, GtkAlign.GTK_ALIGN_START)
    gtk_widget_set_valign(hint, GtkAlign.GTK_ALIGN_START)
    // One more than the text's own margin: the frame.
    gtk_widget_set_margin_start(hint, margin + 1)
    gtk_widget_set_margin_top(hint, margin + 1)
    gtk_widget_set_can_target(hint, Handles.gbool(false))
    gtk_overlay_add_overlay(overlay.asInstanceOf[Ptr[GtkOverlay]], hint)

    val changed = Handles.register(() => showHint(overlay))
    areas(overlay) = Area(view, scroller, hint, changed)
    Handles.connect(gtk_text_view_get_buffer(view), "changed", Handles.clickedPtr, changed)
    overlay
  }

  private def showHint(handle: Ptr[GtkWidget]): Unit =
    areas.get(handle).foreach { a =>
      val empty = gtk_text_buffer_get_char_count(gtk_text_view_get_buffer(a.view)) == 0
      gtk_widget_set_visible(a.hint, Handles.gbool(empty))
    }

  def text(handle: Ptr[GtkWidget]): String = TextAreas.read(areas(handle).view)

  def setText(
    handle: Ptr[GtkWidget],
    value:  String
  ): Unit = Zone(gtk_text_buffer_set_text(buffer(handle), toCString(value), -1))

  def setPlaceholder(
    handle: Ptr[GtkWidget],
    value:  String
  ): Unit = {
    val hint = areas(handle).hint
    Zone(gtk_label_set_text(hint.asInstanceOf[Ptr[GtkLabel]], toCString(value)))
    // A screen reader hears it from the text view, as it does from a GtkEntry.
    Zone(
      gtk_accessible_update_property(
        view(handle).asInstanceOf[Ptr[GtkAccessible]],
        GtkAccessibleProperty.GTK_ACCESSIBLE_PROPERTY_PLACEHOLDER,
        toCString(value),
        -1
      )
    )
  }

  /** As tall as `count` lines in the view's own font. Longer text scrolls: the scroller's natural height is not its
    * content's.
    */
  def setLines(
    handle: Ptr[GtkWidget],
    count:  Int
  ): Unit = {
    val a = areas(handle)
    val height = stackalloc[CInt]()
    val layout = Zone(gtk_widget_create_pango_layout(a.view.asInstanceOf[Ptr[GtkWidget]], toCString("X")))
    pango_layout_get_pixel_size(layout, null, height)
    sn.gnome.gobject.internal.g_object_unref(layout.asInstanceOf[sn.gnome.glib.internal.gpointer])
    gtk_scrolled_window_set_min_content_height(a.scroller, count * !height + 2 * margin)
  }

  def destroy(handle: Ptr[GtkWidget]): Unit = areas.remove(handle).foreach(a => Handles.release(a.changed))

}

private[gtk] object TextAreas {

  /** Everything in the view. GTK gives a copy, which is the caller's to free. */
  def read(view: Ptr[GtkTextView]): String = {
    val buffer = gtk_text_view_get_buffer(view)
    val start = stackalloc[GtkTextIter]()
    val end = stackalloc[GtkTextIter]()
    gtk_text_buffer_get_bounds(buffer, start, end)
    val copy = gtk_text_buffer_get_text(buffer, start, end, Handles.gbool(true))
    if copy == null then ""
    else {
      val s = fromCString(copy)
      sn.gnome.glib.internal.g_free(copy.asInstanceOf[sn.gnome.glib.internal.gpointer])
      s
    }
  }

}
