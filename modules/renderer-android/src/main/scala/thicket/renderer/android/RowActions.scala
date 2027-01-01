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

import android.os.Bundle
import android.view.View
import android.view.View.AccessibilityDelegate
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction

/** What a finger does to a list by pulling or swiping, for people who use a screen reader: TalkBack lists these in the
  * menu of the row it is on. Each is a title and what it does, asked for afresh each time, since a row's view is used
  * for one item after another.
  */
final private[android] class RowActions(actionsOf: View => Seq[(String, () => Unit)]) extends AccessibilityDelegate {

  override def onInitializeAccessibilityNodeInfo(
    host: View,
    info: AccessibilityNodeInfo
  ): Unit = {
    super.onInitializeAccessibilityNodeInfo(host, info)
    actionsOf(host).zipWithIndex.foreach { case ((title, _), i) =>
      info.addAction(AccessibilityAction(RowActions.FirstId + i, title))
    }
  }

  override def performAccessibilityAction(
    host:   View,
    action: Int,
    args:   Bundle
  ): Boolean = {
    val i = action - RowActions.FirstId
    if i < 0 || i >= RowActions.Most then super.performAccessibilityAction(host, action, args)
    else
      actionsOf(host).lift(i) match {
        case Some((_, act)) =>
          act()
          true
        case None => false
      }
  }

}

private[android] object RowActions {

  /** Beside the ids Android gives resources: its own are in 0x01, an app's in 0x7f. */
  val FirstId: Int = 0x7e000000
  private val Most = 1000

}

/** A field's name, given as its hint: TalkBack reads it with what was typed. */
final private[android] class FieldName(name: String) extends AccessibilityDelegate {

  override def onInitializeAccessibilityNodeInfo(
    host: View,
    info: AccessibilityNodeInfo
  ): Unit = {
    super.onInitializeAccessibilityNodeInfo(host, info)
    info.setHintText(name)
  }

}
