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

package thicket.renderer.android

import android.content.Context
import android.graphics.{Bitmap, BitmapFactory}
import android.os.{Handler, Looper}
import android.widget.ImageView
import java.util.concurrent.{ExecutorService, Executors}
import scala.util.Using
import thicket.renderer.ImageSource

/** What an Image shows. A picture larger than [[ImageSource.decodedAtOnce]] is decoded on a thread of its own. */
final private[android] class Pictures(context: Context) {

  /** The number of the last picture set on each view: one that is decoded after another was set is dropped. */
  private val turns = scala.collection.mutable.Map.empty[ImageView, Long]
  private var turn = 0L

  def set(
    view:   ImageView,
    source: Option[ImageSource]
  ): Unit = {
    turn += 1
    val mine = turn
    turns(view) = mine
    source match {
      case None                                                     => view.setImageDrawable(null)
      case Some(large) if length(large) > ImageSource.decodedAtOnce =>
        Pictures.worker.execute { () =>
          val bitmap = decode(large)
          val _ = Pictures.main.post(() => if turns.get(view).contains(mine) then bitmap.foreach(view.setImageBitmap))
        }
      case Some(small) => view.setImageBitmap(decode(small).orNull)
    }
  }

  def forget(view: ImageView): Unit = turns -= view

  private def length(source: ImageSource): Long =
    source match {
      case ImageSource.FromBytes(data) => data.length
      case ImageSource.FromFile(path)  =>
        val file = java.io.File(path)
        if file.exists then file.length else asset(path)(_.available.toLong).getOrElse(0L)
    }

  /** A file first, then the APK's assets at the same relative path: an APK has no filesystem path, so a relative one
    * could only ever load nothing (review 2026-10-20, R-M10). Assets are where an app ships its images.
    */
  private def decode(source: ImageSource): Option[Bitmap] =
    source match {
      case ImageSource.FromBytes(data) =>
        fitted(o => Option(BitmapFactory.decodeByteArray(data, 0, data.length, o)))
      case ImageSource.FromFile(path) if java.io.File(path).exists =>
        fitted(o => Option(BitmapFactory.decodeFile(path, o)))
      case ImageSource.FromFile(path) =>
        fitted(o => asset(path)(BitmapFactory.decodeStream(_, null, o)).flatMap(Option(_)))
    }

  private def asset[A](path: String)(read: java.io.InputStream => A): Option[A] =
    Using(context.getAssets.open(path.stripPrefix("/")))(read).toOption

  /** Decodes at the picture's own size, or at a half, a quarter… of it when it is far larger than the screen: Android
    * refuses to draw a bitmap of more than 100 MB, which a phone's own camera can make.
    */
  private def fitted(decode: BitmapFactory.Options => Option[Bitmap]): Option[Bitmap] = {
    val bounds = BitmapFactory.Options()
    bounds.inJustDecodeBounds = true
    val _ = decode(bounds)
    val metrics = context.getResources.getDisplayMetrics
    val most = 2 * math.max(metrics.widthPixels, metrics.heightPixels)
    val options = BitmapFactory.Options()
    options.inSampleSize =
      Iterator.iterate(1)(_ * 2).find(n => math.max(bounds.outWidth, bounds.outHeight) / n <= most).getOrElse(1)
    decode(options)
  }

}

private[android] object Pictures {

  private val main = Handler(Looper.getMainLooper)

  /** Two at a time: a screen of photos should not take every core from the UI. */
  lazy private val worker: ExecutorService = Executors.newFixedThreadPool(
    2,
    (r: Runnable) => {
      val t = Thread(r, "thicket-pictures")
      t.setDaemon(true)
      t
    }
  )

}
