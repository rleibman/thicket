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

import java.util.concurrent.{ExecutorService, Executors}
import scala.collection.mutable
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import sn.gnome.gdk4.internal.{GdkPaintable, GdkTexture}
import sn.gnome.glib.internal.{GBytes, g_bytes_new, g_bytes_unref, gconstpointer, gpointer, gsize}
import sn.gnome.gobject.internal.g_object_unref
import sn.gnome.gtk4.internal.*
import thicket.renderer.ImageSource

/** What an Image shows. A picture larger than [[ImageSource.decodedAtOnce]] is decoded on a thread of its own. */
final private[gtk] class Pictures {

  /** The number of the last picture set on each widget: one that is decoded after another was set is dropped. */
  private val turns = mutable.Map.empty[Ptr[GtkWidget], Long]
  private var turn = 0L

  def size: Int = turns.size

  def set(
    handle: Ptr[GtkWidget],
    source: Option[ImageSource]
  ): Unit = {
    turn += 1
    val mine = turn
    turns(handle) = mine
    val picture = handle.asInstanceOf[Ptr[GtkPicture]]
    source match {
      case None                             => gtk_picture_set_paintable(picture, null)
      case Some(ImageSource.FromFile(path)) =>
        // An SVG stays with GtkPicture, which draws it at the size it is shown.
        if java.io.File(path).length > ImageSource.decodedAtOnce && !path.toLowerCase.endsWith(".svg") then
          later(handle, mine)(Zone(Pictures.decoding.gdk_texture_new_from_filename(toCString(path), null)))
        else Zone(gtk_picture_set_filename(picture, toCString(path)))
      case Some(ImageSource.FromBytes(data)) =>
        if data.length > ImageSource.decodedAtOnce then later(handle, mine)(Pictures.decode(data))
        else if data.nonEmpty then show(picture, Pictures.decode(data))
    }
  }

  private def later(
    handle: Ptr[GtkWidget],
    mine:   Long
  )(
    decode: => Ptr[GdkTexture]
  ): Unit =
    Pictures.worker.execute { () =>
      val texture = decode
      GtkApp.postToUi { () =>
        if turns.get(handle).contains(mine) then show(handle.asInstanceOf[Ptr[GtkPicture]], texture)
        else if texture != null then g_object_unref(texture.asInstanceOf[gpointer])
      }
    }

  /** The picture takes its own reference; ours goes. A picture that cannot be decoded leaves what was there. */
  private def show(
    picture: Ptr[GtkPicture],
    texture: Ptr[GdkTexture]
  ): Unit =
    if texture != null then {
      gtk_picture_set_paintable(picture, texture.asInstanceOf[Ptr[GdkPaintable]])
      g_object_unref(texture.asInstanceOf[gpointer])
    }

  def destroy(handle: Ptr[GtkWidget]): Unit = turns -= handle

}

private[gtk] object Pictures {

  /** GTK's own decoders, which it documents as safe on any thread. Declared here as blocking, which the bindings do
    * not: without it a collection on any other thread, the UI's too, waits for the whole decode.
    */
  @extern
  object decoding {

    @blocking def gdk_texture_new_from_bytes(
      bytes: Ptr[GBytes],
      error: Ptr[Byte]
    ): Ptr[GdkTexture] = extern

    @blocking def gdk_texture_new_from_filename(
      path:  CString,
      error: Ptr[Byte]
    ): Ptr[GdkTexture] = extern

  }

  /** Two at a time: a screen of photos should not take every core from the UI. Daemons, so they never keep an app up.
    */
  lazy private val worker: ExecutorService = Executors.newFixedThreadPool(
    2,
    (r: Runnable) => {
      val t = Thread(r, "thicket-pictures")
      t.setDaemon(true)
      t
    }
  )

  private def decode(data: Array[Byte]): Ptr[GdkTexture] = {
    val bytes = g_bytes_new(data.at(0).asInstanceOf[gconstpointer], data.length.toUSize.asInstanceOf[gsize])
    val texture = decoding.gdk_texture_new_from_bytes(bytes, null)
    g_bytes_unref(bytes)
    texture
  }

}
