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
import sn.gnome.gobject.internal.*
import sn.gnome.gtk4.internal.*
import thicket.core.GcState
import thicket.renderer.spi.WrapLines

/** A Row that wraps: a `GtkBox` whose layout manager is ours.
  *
  * GTK's own are `GtkFlowBox`, which gives every line the same columns, and libadwaita's `AdwWrapBox`, which is not in
  * the 1.5 that Ubuntu 24.04 has. Linking that one would stop every app from starting there.
  */
private[gtk] object WrapLayout {

  private val spacingKey = c"thicket-spacing"

  def create(): Ptr[GtkWidget] = {
    val box = gtk_box_new(GtkOrientation.GTK_ORIENTATION_HORIZONTAL, 0)
    gtk_widget_set_layout_manager(
      box,
      gtk_custom_layout_new(
        GtkCustomRequestModeFunc(mode),
        GtkCustomMeasureFunc(measure),
        GtkCustomAllocateFunc(allocate)
      )
    )
    box
  }

  /** Kept on the widget, where the callbacks, which can hold nothing of their own, find it. */
  def setSpacing(
    box: Ptr[GtkWidget],
    dp:  Int
  ): Unit = {
    g_object_set_data(box.asInstanceOf[Ptr[GObject]], spacingKey.asInstanceOf, Handles.idToPointer(dp.toLong))
    gtk_widget_queue_resize(box)
  }

  private def spacing(box: Ptr[GtkWidget]): Int =
    g_object_get_data(box.asInstanceOf[Ptr[GObject]], spacingKey.asInstanceOf).asInstanceOf[Ptr[Byte]].toLong.toInt

  private def shown(box: Ptr[GtkWidget]): Vector[Ptr[GtkWidget]] =
    Iterator
      .iterate(gtk_widget_get_first_child(box))(gtk_widget_get_next_sibling(_))
      .takeWhile(_ != null).filter(gtk_widget_should_layout(_).asInstanceOf[CInt] != 0).toVector

  /** The least and the natural size of `w` along one side, given the other (-1 for any). */
  private def sizes(
    w:           Ptr[GtkWidget],
    orientation: GtkOrientation,
    other:       Int
  ): (Int, Int) = {
    val least = stackalloc[CInt]()
    val natural = stackalloc[CInt]()
    gtk_widget_measure(w, orientation, other, least, natural, null, null)
    (!least, !natural)
  }

  final private case class Placed(
    widget: Ptr[GtkWidget],
    width:  Int,
    height: Int
  )

  private def lines(
    box:  Ptr[GtkWidget],
    room: Int
  ): Vector[IndexedSeq[Placed]] = {
    val placed = shown(box).map { w =>
      val (least, natural) = sizes(w, GtkOrientation.GTK_ORIENTATION_HORIZONTAL, -1)
      val width = least max (natural min room)
      Placed(w, width, sizes(w, GtkOrientation.GTK_ORIENTATION_VERTICAL, width)._2)
    }
    WrapLines.of(placed.map(_.width), spacing(box), room).map(_.map(placed))
  }

  private val mode: CFuncPtr1[Ptr[GtkWidget], GtkSizeRequestMode] =
    CFuncPtr1.fromScalaFunction((_: Ptr[GtkWidget]) => GtkSizeRequestMode.GTK_SIZE_REQUEST_HEIGHT_FOR_WIDTH)

  private val measure
    : CFuncPtr7[Ptr[GtkWidget], GtkOrientation, CInt, Ptr[CInt], Ptr[CInt], Ptr[CInt], Ptr[CInt], Unit] =
    CFuncPtr7.fromScalaFunction {
      (
        box:         Ptr[GtkWidget],
        orientation: GtkOrientation,
        other:       CInt,
        least:       Ptr[CInt],
        natural:     Ptr[CInt],
        _:           Ptr[CInt],
        _:           Ptr[CInt]
      ) =>
        GcState.guarded {
          if orientation == GtkOrientation.GTK_ORIENTATION_HORIZONTAL then {
            val widths = shown(box).map(sizes(_, GtkOrientation.GTK_ORIENTATION_HORIZONTAL, -1))
            !least = widths.map(_._1).maxOption.getOrElse(0)
            !natural = widths.map(_._2).sum + spacing(box) * ((widths.length - 1) max 0)
          } else {
            val all = lines(box, if other < 0 then Int.MaxValue else other)
            val height = all.map(_.map(_.height).max).sum + spacing(box) * ((all.length - 1) max 0)
            !least = height
            !natural = height
          }
        }
    }

  private val allocate: CFuncPtr4[Ptr[GtkWidget], CInt, CInt, CInt, Unit] =
    CFuncPtr4.fromScalaFunction {
      (
        box:   Ptr[GtkWidget],
        width: CInt,
        _:     CInt,
        _:     CInt
      ) =>
        GcState.guarded {
          val gap = spacing(box)
          val mirrored = gtk_widget_get_direction(box) == GtkTextDirection.GTK_TEXT_DIR_RTL
          val at = stackalloc[GtkAllocation]()
          var y = 0
          lines(box, width).foreach { line =>
            val tall = line.map(_.height).max
            var x = 0
            line.foreach { p =>
              (!at).x = if mirrored then width - x - p.width else x
              (!at).y = y + (tall - p.height) / 2
              (!at).width = p.width
              (!at).height = p.height
              gtk_widget_size_allocate(p.widget, at, -1)
              x += p.width + gap
            }
            y += tall + gap
          }
        }
    }

}
