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

package thicket.renderer.android.testing

import android.app.DatePickerDialog
import android.content.Context
import android.view.View
import thicket.renderer.android.*

/** What a self-test asks of the Android renderer and cannot read from the view tree itself. */
object AndroidInspect {

  /** The view of the page on top, once there is one. */
  def topPage(activity: ThicketActivity): Option[View] = activity.topPage

  /** How many pages are mounted. */
  def pageCount(activity: ThicketActivity): Int = activity.pageCount

  /** The view every page is in, the ones below the top included. */
  def container(activity: ThicketActivity): View = activity.container

  /** The Activity's renderer, for mounting a tree beside the app's. */
  def renderer(activity: ThicketActivity): AndroidRenderer = activity.renderer

  /** The date dialog on screen, if any: a dialog is in no view tree. */
  def dateDialog: Option[DatePickerDialog] = AndroidRenderer.dateDialog

  /** What the row swiped aside in `list` offers, the one nearest the edge first; empty when none is. */
  def swipeActions(list: View): Seq[String] =
    list match {
      case l: RefreshList => l.swipe.titles
      case _ => Nil
    }

  /** Where a finger would tap action `i` of the row swiped aside, in the list's own coordinates. */
  def swipeActionAt(
    list: View,
    i:    Int
  ): Option[(Float, Float)] =
    list match {
      case l: RefreshList => l.swipe.middleOf(i)
      case _ => None
    }

  /** What a screen reader offers to do with `view`, beyond what Android offers for every view. */
  def readerActions(view: View): Seq[String] = {
    val all = view.createAccessibilityNodeInfo().getActionList
    (0 until all.size).map(all.get).filter(_.getId >= RowActions.FirstId).map(_.getLabel.toString)
  }

  /** Does the one of [[readerActions]] called `title`, as a screen reader does. */
  def doReaderAction(
    view:  View,
    title: String
  ): Boolean = {
    val i = readerActions(view).indexOf(title)
    i >= 0 && view.performAccessibilityAction(RowActions.FirstId + i, null)
  }

  /** Whether a list shows its spinner. */
  def isRefreshing(list: View): Boolean =
    list match {
      case l: RefreshList => l.isSpinning
      case _ => false
    }

  /** Hands every link `body` opens to `opened` instead of to a browser. */
  def interceptingUrls[A](opened: String => Unit)(body: => A): A = {
    val real = AndroidRenderer.urlOpener
    AndroidRenderer.urlOpener = (
      _:   Context,
      url: String
    ) => opened(url)
    try body
    finally AndroidRenderer.urlOpener = real
  }

}
