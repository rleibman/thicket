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

import android.animation.ValueAnimator
import android.graphics.{Canvas, Color, ColorFilter, Paint, PixelFormat, Typeface}
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.{MotionEvent, VelocityTracker, View, ViewConfiguration}
import android.widget.ListView
import thicket.signals.ErrorSink
import thicket.renderer.SwipeAction

/** Rows of `list` that can be swiped aside to uncover what can be done to them.
  *
  * The platform has no such gesture outside AndroidX. A row follows the finger towards the start of the line, and what
  * it uncovers is drawn in the list's overlay, so rows stay the plain views they were. Let go past half way, or with a
  * flick, and it stays open until an action is tapped, anything else is touched, or the list moves or changes.
  *
  * `actionsAt` is asked, by the list's own position, when a swipe begins.
  */
final private[android] class RowSwipe(
  list:      ListView,
  actionsAt: Int => Seq[SwipeAction]
) {

  /** A row that is at least partly aside. The actions are those of the item it showed when the swipe began. */
  final private class Open(
    val row:     View,
    val actions: Seq[SwipeAction]
  ) {

    val widths: Seq[Int] = actions.map(a => math.max(dp(72), text.measureText(a.title) + dp(32)).toInt)
    val full:   Int = widths.sum

  }

  private enum Touch {

    /** Not ours, or not yet known to be. */
    case Watching

    /** The row follows the finger. */
    case Dragging

    /** The finger came down beside an open row: on one of its actions, or elsewhere, which only closes it. */
    case Choosing(action: Option[Int])

  }

  private val slop = ViewConfiguration.get(list.getContext).getScaledTouchSlop
  private val text = Paint(Paint.ANTI_ALIAS_FLAG)
  text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, list.getResources.getDisplayMetrics))
  text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
  text.setTextAlign(Paint.Align.CENTER)

  private var open:  Option[Open] = None
  private var touch: Touch = Touch.Watching
  private var downX = 0f
  private var downY = 0f
  private var speed:    Option[VelocityTracker] = None
  private var settling: Option[ValueAnimator] = None

  private def dp(v: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, list.getResources.getDisplayMetrics)

  /** Which way a row opens: towards the start of the line. */
  private def way: Int = if list.getLayoutDirection == View.LAYOUT_DIRECTION_RTL then 1 else -1

  /** What an open row offers, the one nearest the edge first. */
  def titles: Seq[String] = open.toList.flatMap(_.actions.map(_.title))

  /** The middle of action `i` of the open row, in the list's own coordinates. */
  def middleOf(i: Int): Option[(Float, Float)] =
    open.filter(_ => i >= 0).filter(i < _.widths.length).map { o =>
      val (left, right) = edges(o, i)
      ((left + right) / 2f, (o.row.getTop + o.row.getBottom) / 2f)
    }

  /** Puts an open row back at once. For when the list changes or scrolls: the row's view may then show another item. */
  def close(): Unit = {
    settling.foreach(_.cancel())
    settling = None
    open.foreach { o =>
      open = None
      o.row.setTranslationX(0)
      list.getOverlay.remove(uncovered)
    }
  }

  /** Sees every touch before the list does. True when it is part of a swipe, and the list is not to have it; `take` is
    * called once, when a touch the list has already seen turns out to be one.
    */
  def touched(e: MotionEvent)(take: => Unit): Boolean =
    e.getActionMasked match {
      case MotionEvent.ACTION_DOWN =>
        downX = e.getX
        downY = e.getY
        speed.foreach(_.recycle())
        speed = Some(VelocityTracker.obtain())
        speed.foreach(_.addMovement(e))
        touch = open match {
          case Some(o) => Touch.Choosing(actionAt(o, e.getX, e.getY))
          case None    => Touch.Watching
        }
        touch != Touch.Watching
      case MotionEvent.ACTION_MOVE =>
        speed.foreach(_.addMovement(e))
        val across = (e.getX - downX) * way
        if touch == Touch.Watching && across > slop && across > 2 * math.abs(e.getY - downY) && begin() then {
          touch = Touch.Dragging
          list.getParent.requestDisallowInterceptTouchEvent(true)
          take
        }
        if touch == Touch.Dragging then open.foreach(o => moveTo(o, across - slop))
        touch != Touch.Watching
      case MotionEvent.ACTION_UP =>
        val was = touch
        touch = Touch.Watching
        val flick = speed.map { v => v.addMovement(e); v.computeCurrentVelocity(1000); v.getXVelocity * way }
        endSpeed()
        was match {
          case Touch.Watching => false
          case Touch.Dragging =>
            open.foreach { o =>
              val fast = flick.filter(v => math.abs(v) > dp(300))
              settle(o, fast.fold(math.abs(o.row.getTranslationX) > o.full / 2f)(_ > 0))
            }
            true
          case Touch.Choosing(began) =>
            open.foreach { o =>
              // As a button: the finger must come up where it went down.
              val chosen = began.filter(i => actionAt(o, e.getX, e.getY).contains(i))
              if chosen.isEmpty then settle(o, opened = false)
              else {
                close()
                chosen.foreach(i => ErrorSink.catching(())(o.actions(i).onSelect()))
              }
            }
            true
        }
      case MotionEvent.ACTION_CANCEL =>
        val was = touch
        touch = Touch.Watching
        endSpeed()
        if was != Touch.Watching then open.foreach(settle(_, opened = false))
        was != Touch.Watching
      case _ => touch != Touch.Watching
    }

  private def endSpeed(): Unit = {
    speed.foreach(_.recycle())
    speed = None
  }

  /** Finds the row under the finger and what can be done to it; false when there is nothing. */
  private def begin(): Boolean = {
    val position = list.pointToPosition(downX.toInt, downY.toInt)
    val found = for {
      row <- Option.when(position >= 0)(list.getChildAt(position - list.getFirstVisiblePosition)).filter(_ != null)
      actions = ErrorSink.catching(Seq.empty[SwipeAction])(actionsAt(position))
      if actions.nonEmpty
    } yield Open(row, actions)
    found.foreach { o =>
      open = Some(o)
      uncovered.setBounds(0, 0, list.getWidth, list.getHeight)
      list.getOverlay.add(uncovered)
    }
    found.nonEmpty
  }

  private def moveTo(
    o:    Open,
    down: Float
  ): Unit = {
    o.row.setTranslationX(math.min(math.max(0f, down), o.full.toFloat) * way)
    list.invalidate()
  }

  private def settle(
    o:      Open,
    opened: Boolean
  ): Unit = {
    settling.foreach(_.cancel())
    val target = if opened then o.full.toFloat else 0f
    val a = ValueAnimator.ofFloat(math.abs(o.row.getTranslationX), target)
    a.setDuration(150)
    a.addUpdateListener { (v: ValueAnimator) =>
      if open.contains(o) then {
        moveTo(o, v.getAnimatedValue.asInstanceOf[java.lang.Float].floatValue)
        if !opened && v.getAnimatedFraction >= 1 then close()
      }
    }
    settling = Some(a)
    a.start()
  }

  /** Where action `i` is drawn, left and right, once the row is all the way aside. */
  private def edges(
    o: Open,
    i: Int
  ): (Int, Int) = {
    val before = o.widths.take(i).sum
    if way < 0 then (o.row.getRight - before - o.widths(i), o.row.getRight - before)
    else (o.row.getLeft + before, o.row.getLeft + before + o.widths(i))
  }

  private def actionAt(
    o: Open,
    x: Float,
    y: Float
  ): Option[Int] =
    Option
      .when(y >= o.row.getTop && y < o.row.getBottom)(o.actions.indices.find { i =>
        val (left, right) = edges(o, i)
        x >= left && x < right
      }).flatten

  private def themed(
    attr:     Int,
    fallback: Int
  ): Int = {
    val a = list.getContext.obtainStyledAttributes(Array(attr))
    try a.getColor(0, fallback)
    finally a.recycle()
  }

  /** The actions beside the open row, no further than the row has moved. */
  private object uncovered extends Drawable {

    private val fill = Paint()
    private val danger = themed(_root_.android.R.attr.colorError, 0xffb3261e)
    private val plain = themed(_root_.android.R.attr.textColorSecondary, 0xff5f6368) | 0xff000000

    override def draw(canvas: Canvas): Unit =
      open.foreach { o =>
        val aside = math.abs(o.row.getTranslationX).toInt
        val (from, to) =
          if way < 0 then (o.row.getRight - aside, o.row.getRight) else (o.row.getLeft, o.row.getLeft + aside)
        val saved = canvas.save()
        val _ = canvas.clipRect(from, o.row.getTop, to, o.row.getBottom)
        o.actions.zipWithIndex.foreach {
          (
            action,
            i
          ) =>
            val (left, right) = edges(o, i)
            val colour = if action.destructive then danger else plain
            fill.setColor(colour)
            canvas.drawRect(left.toFloat, o.row.getTop.toFloat, right.toFloat, o.row.getBottom.toFloat, fill)
            text.setColor(if Color.luminance(colour) > 0.4f then Color.BLACK else Color.WHITE)
            val middle = (o.row.getTop + o.row.getBottom - text.ascent - text.descent) / 2
            canvas.drawText(action.title, (left + right) / 2f, middle, text)
        }
        canvas.restoreToCount(saved)
      }

    override def setAlpha(alpha:        Int):         Unit = ()
    override def setColorFilter(filter: ColorFilter): Unit = ()
    override def getOpacity:                          Int = PixelFormat.TRANSLUCENT

  }

}
