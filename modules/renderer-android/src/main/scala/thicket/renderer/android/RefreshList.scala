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
import android.graphics.{Canvas, ColorFilter, Paint, PixelFormat}
import android.graphics.drawable.{Animatable, Drawable, GradientDrawable, LayerDrawable}
import android.util.TypedValue
import android.view.{MotionEvent, View, ViewConfiguration}
import android.widget.{ListView, ProgressBar}
import thicket.signals.ErrorSink
import thicket.renderer.SwipeAction

/** A `ListView` that can be pulled down to reload it, and whose rows can be swiped aside ([[RowSwipe]]).
  *
  * The platform has no such gesture of its own — `SwipeRefreshLayout` is AndroidX — so this is that one's behaviour:
  * from the top of the list, a disc with the platform's spinner follows the finger at half its speed, and letting go
  * far enough down asks for a reload. The disc is drawn in the view's overlay, so the list is still one plain view.
  */
final private[android] class RefreshList(
  context:   Context,
  actionsAt: Int => Seq[SwipeAction]
) extends ListView(context) {

  private[android] val swipe = RowSwipe(this, actionsAt)

  /** Asked for by the pull. Until it is set, this is a plain `ListView`. */
  private var request:    Option[() => Unit] = None
  private var refreshing: Boolean = false
  private var title = ""

  /** Where the pull began, while there may be one: the finger's height when the list was last seen at its top. */
  private var from: Option[Float] = None

  /** How far down the disc's lower edge is, in pixels; 0 when it is not shown. */
  private var shown = 0f

  private def dp(v: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources.getDisplayMetrics)

  private val size = dp(40).toInt
  private val far = dp(64)
  private val slop = ViewConfiguration.get(context).getScaledTouchSlop

  // Made when first needed: most lists are never pulled.
  lazy private val spinner: Drawable = ProgressBar(context).getIndeterminateDrawable.mutate()
  lazy private val disc:    Drawable = {
    val colours = TypedValue()
    context.getTheme.resolveAttribute(_root_.android.R.attr.colorBackgroundFloating, colours, true)
    val plate = GradientDrawable()
    plate.setShape(GradientDrawable.OVAL)
    plate.setColor(colours.data)
    // What a shadow would say, which an overlay cannot draw.
    plate.setStroke(math.max(1, dp(1).toInt), 0x33808080)
    val all = LayerDrawable(Array[Drawable](plate, spinner, arc))
    val inset = dp(8).toInt
    all.setLayerInset(1, inset, inset, inset, inset)
    all.setLayerInset(2, inset, inset, inset, inset)
    all
  }

  /** What the disc shows under the finger, since the spinner draws nothing until it turns: a ring that closes as the
    * list nears the point where letting go reloads it.
    */
  private object arc extends Drawable {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.setStyle(Paint.Style.STROKE)
    paint.setStrokeWidth(dp(2.5f))
    paint.setStrokeCap(Paint.Cap.ROUND)
    private val colours = context.obtainStyledAttributes(Array(_root_.android.R.attr.colorControlActivated))
    paint.setColor(colours.getColor(0, 0xff808080))
    colours.recycle()

    override def draw(canvas: Canvas): Unit =
      if !refreshing then {
        val edge = dp(3)
        val b = getBounds
        canvas.drawArc(
          b.left + edge,
          b.top + edge,
          b.right - edge,
          b.bottom - edge,
          -90,
          330 * math.min(1f, shown / far),
          false,
          paint
        )
      }

    override def setAlpha(alpha:        Int):         Unit = paint.setAlpha(alpha)
    override def setColorFilter(filter: ColorFilter): Unit = { val _ = paint.setColorFilter(filter) }
    override def getOpacity:                          Int = PixelFormat.TRANSLUCENT

  }

  /** What pulling and swiping do, for the row `view` shows. */
  private val forScreenReader = RowActions { view =>
    val position = getPositionForView(view)
    val row = if position < 0 then Nil else ErrorSink.catching(Seq.empty[SwipeAction])(actionsAt(position))
    row.map(a => a.title -> (() => ErrorSink.catching(())(a.onSelect()))) ++
      request.filter(_ => !refreshing && title.nonEmpty).map(title -> _)
  }

  def offerActions(row: View): Unit = row.setAccessibilityDelegate(forScreenReader)

  def onRefresh(title: String)(f: () => Unit): Unit = {
    request = Some(f)
    this.title = title
    // Android 12 stretches the list when it is pulled past its top, which is the same gesture.
    setOverScrollMode(View.OVER_SCROLL_NEVER)
  }

  def setRefreshing(on: Boolean): Unit = {
    refreshing = on
    settle()
  }

  /** Whether the spinner shows and turns. */
  private[android] def isSpinning: Boolean = refreshing && shown > 0

  /** The disc where it belongs when no finger holds it. */
  private def settle(): Unit = {
    show(if refreshing then far else 0f)
    spinner match {
      case a: Animatable => if refreshing then a.start() else a.stop()
      case _ => ()
    }
  }

  private def show(down: Float): Unit =
    if down != shown then {
      if shown == 0 then getOverlay.add(disc)
      shown = down
      if down == 0 then getOverlay.remove(disc) else place()
    }

  private def place(): Unit = {
    val left = (getWidth - size) / 2
    val top = shown.toInt - size
    disc.setBounds(left, top, left + size, top + size)
    // Faint until letting go would reload.
    disc.setAlpha(if shown >= far then 255 else (80 + 100 * shown / far).toInt)
    invalidate()
  }

  override protected def onSizeChanged(
    w:    Int,
    h:    Int,
    oldW: Int,
    oldH: Int
  ): Unit = {
    super.onSizeChanged(w, h, oldW, oldH)
    if shown > 0 then place()
  }

  // Watched on the way in, and never taken: a row may have the finger to begin with, and the list goes on scrolling
  // as it would.
  override def dispatchTouchEvent(e: MotionEvent): Boolean =
    swipe.touched(e) {
      // It has seen the finger come down, and must not go on to press the row or pull the list.
      from = None
      settle()
      val cancel = MotionEvent.obtain(e)
      cancel.setAction(MotionEvent.ACTION_CANCEL)
      val _ = super.dispatchTouchEvent(cancel)
      cancel.recycle()
    } || pullOrScroll(e)

  override protected def onScrollChanged(
    l:    Int,
    t:    Int,
    oldL: Int,
    oldT: Int
  ): Unit = {
    super.onScrollChanged(l, t, oldL, oldT)
    swipe.close()
  }

  private def pullOrScroll(e: MotionEvent): Boolean = {
    if request.nonEmpty && !refreshing then
      e.getActionMasked match {
        case MotionEvent.ACTION_DOWN => from = if atTop then Some(e.getY) else None
        case MotionEvent.ACTION_MOVE =>
          if !atTop then {
            from = None
            show(0)
          } else {
            val start = from.getOrElse(e.getY)
            from = Some(start)
            val pulled = e.getY - start - slop
            if pulled > 0 then getParent.requestDisallowInterceptTouchEvent(true)
            show(math.min(math.max(0f, pulled / 2), far * 1.5f))
          }
        case MotionEvent.ACTION_UP =>
          val enough = from.nonEmpty && shown >= far
          from = None
          if enough then request.foreach(_())
          // The app has said by now whether it is loading; if it is not, there is nothing to wait for.
          settle()
        case MotionEvent.ACTION_CANCEL =>
          from = None
          settle()
        case _ => ()
      }
    super.dispatchTouchEvent(e)
  }

  private def atTop: Boolean = !canScrollVertically(-1)

}
