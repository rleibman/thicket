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
import android.widget.LinearLayout

/** A Row: a horizontal `LinearLayout` in which a Column or another Row is as tall as the whole of it, as on every other
  * platform (#87), so that a Spacer in a Column has room to push what is under it down.
  *
  * Stretched after measuring rather than with `MATCH_PARENT`: beside children of their own height, `LinearLayout` takes
  * its height from those alone, and would cut a taller Column off.
  */
final private[android] class RowView(context: Context) extends LinearLayout(context) {

  setOrientation(LinearLayout.HORIZONTAL)

  /** A Column or a Row; not a control that happens to be built on a `LinearLayout`, such as a `RadioGroup`. */
  private def stretches(v: View): Boolean =
    v.getVisibility != View.GONE && (v.isInstanceOf[RowView] || v.getClass == classOf[LinearLayout])

  override protected def onMeasure(
    widthSpec:  Int,
    heightSpec: Int
  ): Unit = {
    super.onMeasure(widthSpec, heightSpec)
    val room = getMeasuredHeight - getPaddingTop - getPaddingBottom
    var i = 0
    while i < getChildCount do {
      val child = getChildAt(i)
      if stretches(child) && child.getMeasuredHeight < room then
        child.measure(
          MeasureSpec.makeMeasureSpec(child.getMeasuredWidth, MeasureSpec.EXACTLY),
          MeasureSpec.makeMeasureSpec(room, MeasureSpec.EXACTLY)
        )
      i += 1
    }
  }

}
