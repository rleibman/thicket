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
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import thicket.renderer.spi.WrapLines

/** A Row that wraps. Android's own views have none: `FlexboxLayout` and `Flow` come with libraries this project does
  * not take.
  */
final private[android] class WrapView(context: Context) extends ViewGroup(context) {

  private var gap = 0

  def spacing_=(px: Int): Unit =
    if gap != px then {
      gap = px
      requestLayout()
    }
  def spacing: Int = gap

  private def shown: IndexedSeq[View] =
    (0 until getChildCount).map(getChildAt).filter(_.getVisibility != View.GONE)

  private def lines(
    views: IndexedSeq[View],
    room:  Int
  ): Vector[IndexedSeq[View]] =
    WrapLines.of(views.map(_.getMeasuredWidth), gap, room).map(_.map(views))

  override protected def onMeasure(
    widthSpec:  Int,
    heightSpec: Int
  ): Unit = {
    val across = getPaddingLeft + getPaddingRight
    val views = shown
    val room =
      if MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED then Int.MaxValue
      else (MeasureSpec.getSize(widthSpec) - across) max 0
    val childWidth =
      if room == Int.MaxValue then MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
      else MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST)
    views.foreach(_.measure(childWidth, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)))
    val all = lines(views, room)
    val width = all.map(line => line.map(_.getMeasuredWidth).sum + gap * (line.length - 1)).maxOption.getOrElse(0)
    val height = all.map(_.map(_.getMeasuredHeight).max).sum + gap * ((all.length - 1) max 0)
    setMeasuredDimension(
      View.resolveSize(width + across, widthSpec),
      View.resolveSize(height + getPaddingTop + getPaddingBottom, heightSpec)
    )
  }

  override protected def onLayout(
    changed: Boolean,
    left:    Int,
    top:     Int,
    right:   Int,
    bottom:  Int
  ): Unit = {
    val width = right - left
    val mirrored = getLayoutDirection == View.LAYOUT_DIRECTION_RTL
    var y = getPaddingTop
    lines(shown, width - getPaddingLeft - getPaddingRight).foreach { line =>
      val tall = line.map(_.getMeasuredHeight).max
      var x = if mirrored then getPaddingRight else getPaddingLeft
      line.foreach { v =>
        val (w, h) = (v.getMeasuredWidth, v.getMeasuredHeight)
        val l = if mirrored then width - x - w else x
        val t = y + (tall - h) / 2
        v.layout(l, t, l + w, t + h)
        x += w + gap
      }
      y += tall + gap
    }
  }

  override def shouldDelayChildPressedState(): Boolean = false

}
