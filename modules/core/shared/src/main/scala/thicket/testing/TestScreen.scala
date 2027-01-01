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

package thicket.testing

import java.util.concurrent.ConcurrentLinkedQueue
import scala.collection.mutable
import thicket.core.{AppRoot, Element, UiThread}
import thicket.renderer.CalendarDate
import thicket.renderer.spi.{Reconciler, WidgetKind}
import thicket.signals.Owner

/** A screen of your app in memory, so a test can read it and use it as a person would, with no device or window.
  *
  * {{{
  * val screen = TestScreen(profileScreen(model))
  * screen.typeText("Name", "Ann")
  * screen.tap("Save")
  * assertTrue(screen.shows("Saved"))
  * screen.close()
  * }}}
  *
  * It depends on no test library: a step that a person could not do throws an `AssertionError` that says why and lists
  * what is on the screen, and the questions ([[shows]], [[texts]], [[isChecked]]…) return plain values.
  *
  * '''Names.''' A control is found by the text on it, by its `accessibleLabel`, or, for a field, by its placeholder. A
  * switch, slider or picker has no text of its own, so give it an `accessibleLabel`, which a screen reader needs too.
  * When several controls have the name, the step fails; say which with `nth`, counting from 0.
  *
  * '''What is reachable''' is what a person could reach: with an alert or a sheet up, only that; of a `TabView`, only
  * the selected tab; and a control turned off can't be used.
  *
  * '''What it can't tell you''' is what only a platform knows: layout, scrolling, colours, the keyboard. Every row of a
  * `LazyColumn` counts as on the screen, and a `PlatformView` is empty.
  *
  * '''Threads.''' Signals belong to one thread, so use a screen from one thread and don't run such tests in parallel
  * (`TestAspect.sequential` in ZIO Test). While a screen is open it also stands in for the app's UI thread: work an
  * effect sends there runs at the next step or question, or in [[settle]] and [[waitUntil]].
  */
final class TestScreen private (
  content: Owner ?=> Either[AppRoot, Element]
) {

  import TestScreen.*

  private val posted = new ConcurrentLinkedQueue[() => Unit]()
  private val uiThreadBefore = UiThread.installed
  UiThread.install(f => { val _ = posted.add(f) })

  private val renderer = TestRenderer()
  private val owner = Owner()

  private val (root, mounted) = {
    given Owner = owner
    val built = content
    (built.left.toOption, Reconciler.mount(renderer, built.fold(_.element, identity)))
  }

  // -- questions --------------------------------------------------------------

  /** Every text a person could read now, in reading order: labels, buttons, what fields hold (or their placeholder
    * while empty), options, tab titles. A `SecureField` reads as dots.
    */
  def texts: Seq[String] = {
    settle()
    reachable.flatMap(words).filter(_.nonEmpty)
  }

  /** Whether `text` is one of [[texts]], whole. For a part of one, `texts.exists(_.contains(…))`. */
  def shows(text: String): Boolean = texts.contains(text)

  /** What a text field holds. A `SecureField` answers with the real text. */
  def textIn(field: String): String = textIn(field, OnlyOne)
  def textIn(
    field: String,
    nth:   Int
  ): String = renderer.text(find("field", field, nth)(isField))

  /** Whether a check box or switch is on. */
  def isChecked(name: String): Boolean = isChecked(name, OnlyOne)
  def isChecked(
    name: String,
    nth:  Int
  ): Boolean = checkedAt(find("check box or switch", name, nth)(isCheckable))

  /** Whether a control can be used. */
  def isEnabled(name: String): Boolean = isEnabled(name, OnlyOne)
  def isEnabled(
    name: String,
    nth:  Int
  ): Boolean = {
    settle()
    one(
      "control",
      name,
      nth,
      targets(name) ++ named(name)(isControl).map(h => Target(name, enabledAt(h), () => ()))
    ).enabled
  }

  /** The value of a slider or stepper. */
  def valueOf(name: String): Double = renderer.nodes(find("slider or stepper", name, OnlyOne)(isRange)).nums("value")

  /** The option chosen in a picker, radio group or segmented control; none when its selection is outside its options.
    */
  def chosenIn(name: String): Option[String] = {
    val n = renderer.nodes(find("picker", name, OnlyOne)(isChoice))
    n.nums.get("selected").flatMap(i => n.options.lift(i.toInt))
  }

  /** The title in the platform's bar. Empty for a screen that was not built from an `AppRoot`. */
  def title: String = {
    settle()
    root.fold("")(_.title.now)
  }

  /** The headings, in reading order: what a person using a screen reader can jump between. */
  def headings: Seq[String] = {
    settle()
    reachable.filter(h => renderer.nodes(h).props.contains("heading")).map(renderer.text)
  }

  /** Every control and image a screen reader could say nothing useful about, each as its kind and the text before it.
    * Give them an `accessibleLabel`, empty for an image that is only decoration.
    *
    * {{{
    * assertTrue(screen.unnamed.isEmpty)
    * }}}
    *
    * Like the other questions, it is about what is on screen now, so ask it on each screen.
    */
  def unnamed: Seq[String] = {
    settle()
    val seen = reachable
    seen.zipWithIndex.collect {
      case (h, i) if needsName(h) && !hasName(h) =>
        val kind = renderer.kind(h).toString
        val before = seen.take(i).reverseIterator.flatMap(words(_).reverseIterator).find(_.nonEmpty)
        before.fold(kind)(t => s"""$kind after "$t"""")
    }
  }

  /** What a person acts on or has to be told of, and which does not say by itself what it is for. The options of a
    * radio group or a segmented control do.
    */
  private def needsName(h: Int): Boolean =
    renderer.kind(h) match {
      case WidgetKind.Button | WidgetKind.Tab | WidgetKind.Image | WidgetKind.ProgressBar | WidgetKind.Picker => true
      case _                                                                                                  =>
        isField(h) || isCheckable(h) || isRange(h) || renderer.kind(h) == WidgetKind.DatePicker ||
        renderer.nodes(h).onTap.isDefined
    }

  private def hasName(h: Int): Boolean = {
    val n = renderer.nodes(h)
    // Something to tap is not only decoration, whatever its label says.
    val decoration = n.kind == WidgetKind.Image && n.onTap.isEmpty && n.props.get("label").exists(_.isBlank)
    // A row with `onTap` is announced by what is in it.
    decoration || (names(h) ++ under(h).drop(1).flatMap(k => names(k) ++ words(k))).exists(_.trim.nonEmpty)
  }

  /** Every address a tapped link would have opened, oldest first. */
  def openedLinks: Seq[String] = opened.toSeq
  private val opened = mutable.ArrayBuffer.empty[String]

  // -- what a person does -------------------------------------------------------

  /** Taps a button, link, tab, check box, switch, an alert's choice, an action in the title bar, or anything with
    * `onTap`.
    */
  def tap(name: String): Unit = tap(name, OnlyOne)
  def tap(
    name: String,
    nth:  Int
  ): Unit = {
    settle()
    val target = one("thing to tap", name, nth, targets(name))
    if !target.enabled then fail(s""""$name" is turned off""")
    target.act()
    settle()
  }

  /** Replaces what a field holds with `text`, as typing over it does. */
  def typeText(
    field: String,
    text:  String
  ): Unit = typeText(field, text, OnlyOne)
  def typeText(
    field: String,
    text:  String,
    nth:   Int
  ): Unit = {
    val h = usable("field", field, nth)(isField)
    renderer.focus(h)
    renderer.typeText(h, text)
    settle()
  }

  /** Return, or the keyboard's action button, in a field. */
  def submit(field: String): Unit = submit(field, OnlyOne)
  def submit(
    field: String,
    nth:   Int
  ): Unit = {
    val h = usable("field", field, nth)(isField)
    renderer.focus(h)
    renderer.submit(h)
    settle()
  }

  /** Chooses `option` in the one picker, radio group or segmented control that offers it. */
  def choose(option: String): Unit = {
    settle()
    choose(option, one("picker offering", option, OnlyOne, reachable.filter(h => isChoice(h) && offers(h, option))))
  }

  /** Chooses `option` in the picker, radio group or segmented control called `name`. */
  def choose(
    name:   String,
    option: String
  ): Unit = {
    val h = find("picker", name, OnlyOne)(isChoice)
    if !offers(h, option) then fail(s""""$name" doesn't offer "$option", only ${quoted(renderer.nodes(h).options)}""")
    choose(option, h)
  }

  private def choose(
    option: String,
    h:      Int
  ): Unit = {
    if !enabledAt(h) then fail(s"""the picker offering "$option" is turned off""")
    val n = renderer.nodes(h)
    val i = n.options.indexOf(option)
    n.nums("selected") = i.toDouble
    n.onSelect.foreach(_(i))
    settle()
  }

  /** Moves a slider or stepper to `value`, which must be within its bounds. */
  def setValue(
    name:  String,
    value: Double
  ): Unit = {
    val n = renderer.nodes(usable("slider or stepper", name, OnlyOne)(isRange))
    val (lo, hi) = (n.nums("rangeMin"), n.nums("rangeMax"))
    if value < lo || value > hi then fail(s""""$name" goes from $lo to $hi, so it can't be moved to $value""")
    n.nums("value") = value
    n.onValueChange.foreach(_(value))
    settle()
  }

  /** Chooses a date in a `DatePicker`. */
  def setDate(
    name: String,
    date: CalendarDate
  ): Unit = {
    val h = usable("date picker", name, OnlyOne)(renderer.kind(_) == WidgetKind.DatePicker)
    val n = renderer.nodes(h)
    n.props("date") = date.toString
    n.onDateChange.foreach(_(date))
    settle()
  }

  /** Reloads the list on screen by hand: a pull down on a phone, Ctrl+R or ⌘R on a computer. `showing` picks the list
    * with that text in it, when there are several.
    */
  def refresh(showing: String = ""): Unit = {
    settle()
    lists.filter(h => showing.isEmpty || under(h).flatMap(words).contains(showing)) match {
      case Seq(h) => renderer.nodes(h).onRefresh.foreach(_())
      case found  =>
        val which = if showing.isEmpty then "" else s""" showing "$showing""""
        fail(s"wanted one list to refresh$which, and there are ${found.length}")
    }
    settle()
  }

  /** Whether any list on screen shows that it is loading. */
  def isRefreshing: Boolean = {
    settle()
    lists.exists(h => renderer.nodes(h).props.get("refreshing").contains("true"))
  }

  private def lists = reachable.filter(h => renderer.nodes(h).onRefresh.nonEmpty)

  /** Opens the context menu of whatever shows `on` (a right click, or a long press) and chooses `item`. */
  def chooseFromMenu(
    on:   String,
    item: String
  ): Unit = {
    settle()
    val h = one(
      "thing with a context menu",
      on,
      OnlyOne,
      reachable.filter(h => renderer.nodes(h).menu.nonEmpty && (names(h) ++ under(h).flatMap(words)).contains(on))
    )
    val menu = renderer.nodes(h).menu
    menu.find(_.label == item) match {
      case None                  => fail(s"""the menu of "$on" has no "$item", only ${quoted(menu.map(_.label))}""")
      case Some(i) if !i.enabled => fail(s""""$item" in the menu of "$on" is turned off""")
      case Some(i)               => i.onSelect()
    }
    settle()
  }

  /** Dismisses the alert or sheet in front without choosing anything: Escape, the back gesture, a tap outside.
    *
    * Fails if the app doesn't take it down in answer. On a device it is gone from the display by then, and an app that
    * still counts it as shown can never show it again.
    */
  def dismiss(): Unit = {
    settle()
    front match {
      case None    => fail("no alert or sheet is up")
      case Some(h) =>
        renderer.nodes(h).onDismiss.foreach(_())
        mustBeGone(h, "onDismiss")
    }
  }

  /** The platform's Back: dismisses what is in front, or else leaves the current screen. False when there was nowhere
    * to go, where a device would leave the app.
    */
  def back(): Boolean = {
    settle()
    if front.isDefined then {
      dismiss()
      true
    } else {
      val went = root.exists(_.back())
      settle()
      went
    }
  }

  /** Follows a link to the app, as from a web page or a message. False when the app has no screen for it. */
  def follow(link: String): Boolean = {
    settle()
    val opened = root.exists(_.open(link))
    settle()
    opened
  }

  // -- effects ------------------------------------------------------------------

  /** Runs what effects have sent to the UI thread so far. Every step and question does this first. */
  def settle(): Unit = {
    var f = posted.poll()
    while f != null do {
      f()
      f = posted.poll()
    }
  }

  /** Waits for `condition`, running what effects send to the UI thread meanwhile, and fails after `timeoutMillis`.
    *
    * It blocks the thread it is called on, so not on Scala.js.
    */
  def waitUntil(
    condition:     => Boolean,
    timeoutMillis: Long = 3000
  ): Unit = {
    val deadline = System.currentTimeMillis() + timeoutMillis
    settle()
    while !condition do {
      if System.currentTimeMillis() >= deadline then
        fail(s"what the test waited for didn't happen in $timeoutMillis ms")
      Pause.briefly()
      settle()
    }
  }

  /** Takes the screen down, stopping everything it started. */
  def close(): Unit = {
    mounted.dispose()
    owner.dispose()
    UiThread.install(uiThreadBefore)
  }

  // -- finding things -----------------------------------------------------------

  /** The alert or sheet on top. */
  private def front: Option[Int] = renderer.presentedNow.lastOption

  private def reachable: Seq[Int] =
    front.fold(mounted.handles.filterNot(renderer.kind(_).presented))(Seq(_)).flatMap(under)

  /** `h` and everything in it, without the tabs that aren't selected. */
  private def under(h: Int): Seq[Int] = {
    val n = renderer.nodes(h)
    val inside =
      if n.kind == WidgetKind.TabView then {
        val selected = n.nums.getOrElse("selected", 0.0).toInt
        n.children.toSeq.zipWithIndex.flatMap {
          case (tab, i) if i == selected => under(tab)
          case (tab, _)                  => Seq(tab)
        }
      } else n.children.toSeq.flatMap(under)
    h +: inside
  }

  private def words(h: Int): Seq[String] = {
    val n = renderer.nodes(h)
    val text = renderer.text(h)
    n.kind match {
      case WidgetKind.SecureField if text.nonEmpty => Seq("•" * text.length)
      case _ if isField(h) && text.isEmpty         => n.props.get("placeholder").toSeq
      case WidgetKind.Alert                        =>
        Seq(text, n.props.getOrElse("message", "")) ++ n.actions.map(_.label)
      case WidgetKind.Picker =>
        n.nums.get("selected").flatMap(i => n.options.lift(i.toInt)).toSeq
      case WidgetKind.RadioGroup | WidgetKind.SegmentedControl => n.options
      case _                                                   => Seq(text)
    }
  }

  /** What a control may be called: the text on it, its accessible label, a field's placeholder. */
  private def names(h: Int): Seq[String] = {
    val n = renderer.nodes(h)
    val own = if isField(h) then n.props.get("placeholder") else Some(renderer.text(h))
    (own.toSeq ++ n.props.get("label")).filter(_.nonEmpty)
  }

  private def isField(h: Int): Boolean =
    renderer.kind(h) match {
      case WidgetKind.TextField | WidgetKind.SecureField | WidgetKind.TextArea => true
      case _                                                                   => false
    }

  private def isCheckable(h: Int): Boolean =
    renderer.kind(h) == WidgetKind.Checkbox || renderer.kind(h) == WidgetKind.Toggle

  private def isRange(h: Int): Boolean =
    renderer.kind(h) == WidgetKind.Slider || renderer.kind(h) == WidgetKind.Stepper

  private def isChoice(h: Int): Boolean =
    renderer.kind(h) match {
      case WidgetKind.Picker | WidgetKind.RadioGroup | WidgetKind.SegmentedControl => true
      case _                                                                       => false
    }

  /** The controls [[targets]] doesn't cover. */
  private def isControl(h: Int): Boolean =
    isField(h) || isRange(h) || isChoice(h) || renderer.kind(h) == WidgetKind.DatePicker

  private def offers(
    h:      Int,
    option: String
  ): Boolean = renderer.nodes(h).options.contains(option)

  private def enabledAt(h: Int): Boolean = !renderer.nodes(h).props.get("enabled").contains("false")

  private def checkedAt(h: Int): Boolean = renderer.nodes(h).props.get("checked").contains("true")

  private def named(name: String)(is: Int => Boolean): Seq[Int] =
    reachable.filter(h => is(h) && names(h).contains(name))

  /** Everything called `name` that a tap does something to. */
  private def targets(name: String): Seq[Target] = {
    val choices = front.toSeq.flatMap { h =>
      renderer.nodes(h).actions.filter(_.label == name).map { a =>
        Target(
          name,
          enabled = true,
          () => {
            a.onSelect()
            mustBeGone(h, s""""$name"""")
          }
        )
      }
    }
    val bar =
      if front.isDefined then Nil
      else root.toSeq.flatMap(_.actions.now).filter(_.label == name).map(a => Target(name, a.enabled, () => a.onTap()))
    val widgets = reachable.flatMap { h =>
      val n = renderer.nodes(h)
      // A row with `onTap` has no text of its own: it is called by what is in it.
      val called = if n.children.nonEmpty && n.onTap.isDefined then names(h) ++ under(h).flatMap(words) else names(h)
      if !called.contains(name) then None
      else tapOn(h).map(act => Target(name, enabledAt(h), act))
    }
    bar ++ choices ++ widgets
  }

  private def tapOn(h: Int): Option[() => Unit] = {
    val n = renderer.nodes(h)
    if isCheckable(h) then Some(() => renderer.toggle(h))
    else if n.kind == WidgetKind.Tab then
      for {
        view <- reachable.find(v => renderer.childrenOf(v).contains(h))
      } yield () => {
        val i = renderer.childrenOf(view).indexOf(h)
        renderer.nodes(view).nums("selected") = i.toDouble
        renderer.nodes(view).onSelect.foreach(_(i))
      }
    else
      n.onTap
        .map(_ => () => renderer.tap(h))
        .orElse(n.props.get("url").map(url => () => { val _ = opened += url }))
  }

  private def find(
    what: String,
    name: String,
    nth:  Int
  )(
    is: Int => Boolean
  ): Int = {
    settle()
    one(what, name, nth, named(name)(is))
  }

  private def usable(
    what: String,
    name: String,
    nth:  Int
  )(
    is: Int => Boolean
  ): Int = {
    val h = find(what, name, nth)(is)
    if !enabledAt(h) then fail(s""""$name" is turned off""")
    h
  }

  private def one[A](
    what:  String,
    name:  String,
    nth:   Int,
    found: Seq[A]
  ): A =
    found match {
      case Seq()                       => fail(s"""there is no $what "$name"""")
      case Seq(only) if nth == OnlyOne => only
      case several if nth == OnlyOne   =>
        fail(s"""there are ${several.length} of $what "$name": say which with nth, from 0 to ${several.length - 1}""")
      case several =>
        several.lift(nth).getOrElse(fail(s"""there is no $what "$name" number $nth: there are ${several.length}"""))
    }

  private def mustBeGone(
    h:    Int,
    what: String
  ): Unit = {
    settle()
    if renderer.presentedNow.contains(h) then
      fail(
        s"""$what didn't take "${renderer.text(h)}" down. A device has closed it, and it can't be shown again """ +
          "until the signal that shows it has been false"
      )
  }

  private def quoted(texts: Seq[String]): String = texts.map(t => s""""$t"""").mkString(", ")

  private def fail(why: String): Nothing =
    throw new AssertionError(s"$why. On the screen: ${quoted(reachable.flatMap(words).filter(_.nonEmpty))}")

}

object TestScreen {

  /** Shows `content`, which is built with an `Owner` that [[TestScreen.close]] disposes. */
  def apply(content: Owner ?=> Element): TestScreen = new TestScreen(Right(content))

  /** Shows a whole app, whose navigation, title and title bar actions work too. */
  def app(root: Owner ?=> AppRoot): TestScreen = new TestScreen(Left(root))

  /** For `nth`: there must be only one. */
  private val OnlyOne = -1

  final private case class Target(
    name:    String,
    enabled: Boolean,
    act:     () => Unit
  )

}
