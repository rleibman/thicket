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

package example.gallery.android

import _root_.android.os.{Handler, Looper, SystemClock}
import _root_.android.util.Log
import _root_.android.view.{MotionEvent, View, ViewGroup}
import _root_.android.widget.{Button, EditText, ImageView, ListView, Spinner, TextView}
import example.gallery.{
  AccessDemo,
  ClipboardDemo,
  DeviceDemo,
  Gallery,
  LeavingDemo,
  LocationDemo,
  MotionDemo,
  NoticesDemo,
  PickersDemo,
  ShareDemo,
  StorageDemo
}
import thicket.share.android.ThicketFileProvider
import example.http.HttpChecks
import scala.collection.mutable
import sttp.client4.*
import thicket.http.android.AndroidHttpBackend
import thicket.renderer.spi.Reconciler
import thicket.core.dsl.*
import thicket.device.{AppState, Availability, Permission}
import thicket.device.android.{
  AndroidLifecycle,
  AndroidNetwork,
  AndroidOwnerCheck,
  AndroidPermissions,
  ThicketWorkService
}
import thicket.renderer.android.ThicketActivity
import thicket.renderer.android.testing.AndroidInspect
import thicket.secrets.android.AndroidSecrets
import thicket.secrets.testing.SecretsConformance
import thicket.signals.{Disposable, ErrorSink, Owner, Signal}
import thicket.location.{Accuracy, Fix, Location, LocationProvider}
import thicket.location.android.AndroidLocationProvider
import thicket.notifications.Notice
import thicket.notifications.android.AndroidNotifications
import thicket.motion.{Motion, MotionProvider, Rate, Sensor, Vec3}
import thicket.motion.android.AndroidMotionProvider
import thicket.haptics.Impact
import thicket.haptics.android.AndroidHaptics
import thicket.camera.android.AndroidCamera
import thicket.camera.preview.android.AndroidCameraPreview
import thicket.sqlite.Sqlite
import thicket.sqlite.android.AndroidSqlite
import thicket.sqlite.testing.JdbcConformance
import thicket.storage.android.AndroidStorage

/** The gallery's checks on Android, read back out of the real view tree.
  *
  * Not the GTK self-test translated line by line — the toolkits differ — but the same claims where they apply, and in
  * particular every Android fix from the 2026-10-20 review that a unit test cannot see: the Spinner's selection
  * (P1-11), Grow along a Column (P1-4), the LazyColumn re-binding its rows, an effect's result arriving through
  * `UiThread` (P0-5), a throwing handler (P0-3), and spacing that mounts in linear time (P2-7).
  *
  * Steps run one per main-loop turn, `Delay` ms apart, because a view is measured and laid out — and a Spinner reports
  * its selection — on a later turn than the one that changed it.
  */
object GallerySelfTest {

  private val Tag = "thicket"
  private val Delay = 150L
  private var failures = 0
  private var platformEntries = 0
  private val main = Handler(Looper.getMainLooper)

  private def check(
    name:   String,
    cond:   Boolean,
    detail: => String = ""
  ): Unit = {
    if !cond then failures += 1
    Log.i(Tag, s"[gallery] ${if cond then "ok  " else "FAIL"} $name")
    if !cond && detail.nonEmpty then Log.i(Tag, s"[gallery]      $detail")
  }

  private def allTexts(v: View): List[String] =
    v match {
      case e: EditText  => List(e.getText.toString)
      case g: ViewGroup => (0 until g.getChildCount).toList.flatMap(i => allTexts(g.getChildAt(i)))
      case t: TextView  => List(t.getText.toString)
      case _ => Nil
    }

  private def findAll(v: View)(p: View => Boolean): List[View] = {
    val here = if p(v) then List(v) else Nil
    v match {
      case g: ViewGroup => here ++ (0 until g.getChildCount).toList.flatMap(i => findAll(g.getChildAt(i))(p))
      case _ => here
    }
  }

  /** A step that waits, a main-loop turn at a time, until `cond` holds or `ms` have passed; the next step checks. */
  final private class Await(
    val ms:   Long,
    val cond: () => Boolean
  ) extends (() => Unit) {

    def apply(): Unit = ()

  }

  /** Asks `build.sh` to do what only the system or the user can — press Home, bring the app back, answer the permission
    * dialog — by a line in the log it is reading.
    */
  private def drive(action: String): Unit = Log.i(Tag, s"[gallery] DRIVE $action")

  /** Runs the steps in order, one main-loop turn apart. */
  private def sequence(steps: List[() => Unit]): Unit =
    steps match {
      case Nil                => ()
      case (a: Await) :: rest =>
        val deadline = SystemClock.uptimeMillis() + a.ms
        def poll(): Unit =
          if a.cond() || SystemClock.uptimeMillis() >= deadline then sequence(rest)
          else main.postDelayed(() => poll(), 50)
        main.postDelayed(() => poll(), Delay)
      case step :: rest =>
        main.postDelayed(
          () => {
            try step()
            catch { case e: Throwable => check(s"step threw $e", false) }
            sequence(rest)
          },
          Delay
        )
    }

  def run(activity: GalleryActivity): Unit = {
    def screen: View = AndroidInspect.topPage(activity).getOrElse(activity.getWindow.getDecorView)
    def texts = allTexts(screen)
    def text(prefix: String) = texts.find(_.startsWith(prefix)).getOrElse("")
    def button(label: String) =
      findAll(screen) { case b: Button => b.getText.toString == label; case _ => false }.headOption
    def theList: Option[View] = findAll(screen)(_.isInstanceOf[ListView]).headOption

    def density = activity.getResources.getDisplayMetrics.density

    /** A finger put down on `v` at `from`, in its coordinates, moved by `by` dp in ten steps, and lifted. */
    def finger(
      v:    View,
      from: (Float, Float),
      by:   (Float, Float)
    ): Unit = {
      val start = SystemClock.uptimeMillis()
      def send(
        action: Int,
        step:   Int
      ): Unit = {
        val x = from._1 + by._1 * density * step / 10
        val y = from._2 + by._2 * density * step / 10
        val e = MotionEvent.obtain(start, start + step * 16L, action, x, y, 0)
        val _ = v.dispatchTouchEvent(e)
        e.recycle()
      }
      send(MotionEvent.ACTION_DOWN, 0)
      (1 to 10).foreach(send(MotionEvent.ACTION_MOVE, _))
      send(MotionEvent.ACTION_UP, 10)
    }

    def pull(
      v:  View,
      dp: Int
    ): Unit = finger(v, (v.getWidth / 2f, 20f), (0f, dp.toFloat))

    /** The list's own child showing `text`. */
    def rowOf(text: String): Option[View] =
      theList.collect { case l: ListView => l }.flatMap { l =>
        (0 until l.getChildCount).map(l.getChildAt).find(r => allTexts(r).contains(text))
      }
    // The Sections list's first row ends in a Row that wraps: whether its lines are all there with the padding under
    // them, and how tall it was before a tag in it got a longer text.
    var looseTall = 0
    def looseRow(): (Boolean, String) = {
      def bottom(v: View) = { val at = Array(0, 0); v.getLocationInWindow(at); at(1) + v.getHeight }
      val row = rowOf("Loose book")
      val tags = row.toList.flatMap(findAll(_) {
        case t: TextView => (Gallery.looseTags :+ Gallery.borrowedTag).contains(t.getText.toString)
        case _ => false
      })
      val lines = tags.map(bottom).distinct.length
      val under = row.fold(0)(bottom) - tags.map(bottom).maxOption.getOrElse(0)
      (
        tags.length == Gallery.looseTags.length && lines > 1 && math.abs(under - 8 * density) <= 1.5,
        s"${tags.length} tags on $lines lines, $under px under them in ${row.map(_.getHeight)}"
      )
    }
    def middle(row: View): (Float, Float) = (row.getLeft + row.getWidth / 2f, (row.getTop + row.getBottom) / 2f)
    def aside(row:  View): Int = (math.abs(row.getTranslationX) / density).round
    def offered = theList.toSeq.flatMap(AndroidInspect.swipeActions)
    def swipe(text: String): Unit = theList.foreach(l => rowOf(text).foreach(r => finger(l, middle(r), (-150f, 0f))))
    def tapAction(i: Int):   Unit =
      theList.foreach(l => AndroidInspect.swipeActionAt(l, i).foreach(at => finger(l, at, (0f, 0f))))

    def click(label:   String) = button(label).foreach(_.performClick())
    def buttons(label: String) = findAll(screen) { case b: Button => b.getText.toString == label; case _ => false }
    def label(t:       String) = findAll(screen) { case tv: TextView => tv.getText.toString == t; case _ => false }
    def spinner = findAll(screen) { case _: Spinner => true; case _ => false }.headOption.map(_.asInstanceOf[Spinner])
    // The Text input section's three fields, by their hints.
    def inputs: List[EditText] =
      List("Name", "Email", "Code").flatMap(h =>
        findAll(screen) { case e: EditText => e.getHint == h; case _ => false }.map(_.asInstanceOf[EditText])
      )
    def focusedInputs = inputs.map(_.isFocused)
    // Images with something to draw, before the large picture is asked for and as the click returns.
    def painted = findAll(screen) { case i: ImageView => i.getDrawable != null; case _ => false }.size
    var paintedBefore = 0
    var paintedEarly = 0
    // Where the keyboard starts, in the window; the window's own height when there is none.
    def keyboardTop: Int = {
      val decor = activity.getWindow.getDecorView
      decor.getHeight - Option(decor.getRootWindowInsets)
        .fold(0)(_.getInsets(_root_.android.view.WindowInsets.Type.ime()).bottom)
    }
    // The TextArea, how tall it was at first, and how much taller than it its text is.
    def area: Option[EditText] =
      findAll(screen) { case e: EditText => e.getHint == "Notes"; case _ => false }.headOption
        .map(_.asInstanceOf[EditText])
    var areaTall = 0
    def areaOverflow =
      area.fold(Int.MinValue)(e => e.getLayout.getHeight + e.getTotalPaddingTop + e.getTotalPaddingBottom - e.getHeight)
    def areaState = s"${area.map(_.getHeight)} tall, was $areaTall, text $areaOverflow over; ${text("Note:")}"
    // A finger going up by half the area's height; gives how far its text and the area itself moved.
    def drag(e: EditText): (Int, Int) = {
      def at: Array[Int] = { val p = new Array[Int](2); e.getLocationInWindow(p); p }
      val before = at
      val textBefore = e.getScrollY
      val x = before(0) + e.getWidth / 2f
      val from = before(1) + e.getHeight * 0.8f
      val start = SystemClock.uptimeMillis()
      def send(
        action: Int,
        y:      Float,
        ms:     Long
      ): Unit = {
        val m = _root_.android.view.MotionEvent.obtain(start, start + ms, action, x, y, 0)
        val _ = activity.getWindow.getDecorView.dispatchTouchEvent(m)
        m.recycle()
      }
      import _root_.android.view.MotionEvent.*
      send(ACTION_DOWN, from, 0)
      (1 to 10).foreach(i => send(ACTION_MOVE, from - e.getHeight * 0.05f * i, i * 20L))
      send(ACTION_UP, from - e.getHeight * 0.5f, 220)
      (e.getScrollY - textBefore, before(1) - at(1))
    }
    def keyboardOn(e: EditText) =
      activity
        .getSystemService(_root_.android.content.Context.INPUT_METHOD_SERVICE)
        .asInstanceOf[_root_.android.view.inputmethod.InputMethodManager].isActive(e)
    var reportsBefore = ""
    var entriesBefore = 0
    var notesBefore = -1

    // HTTP: the checks every platform's sttp backend runs (examples/http), here over AndroidHttpBackend against
    // build.sh's server, reached through `adb reverse`. On a worker after the other steps, so its load and its
    // System.gc() cannot disturb their timing; the main thread polls for it rather than blocking.
    val httpPort = activity.getIntent.getIntExtra("httptest", -1)
    val http = HttpChecks(_ => ())
    val httpWorker = new Thread(
      () => {
        val backend = AndroidHttpBackend()
        http.run(httpPort, backend, parked = backend)
      },
      "http-selftest"
    )
    if httpPort > 0 then {
      // Android refuses network on the main thread (StrictMode's NetworkOnMainThreadException), as URLSessionBackend
      // refuses it on Apple: an app that tries finds out at once, not when the network is slow.
      val refused =
        try {
          basicRequest.get(uri"http://127.0.0.1:$httpPort/hello").send(AndroidHttpBackend())
          "sent"
        } catch {
          case e: Throwable =>
            Iterator
              .iterate[Throwable](e)(_.getCause).takeWhile(_ != null).map(_.getClass.getSimpleName).mkString(" < ")
        }
      check(
        "http: a request from the main thread is refused",
        refused.contains("NetworkOnMainThreadException"),
        refused
      )
    }
    def finish(): Unit =
      Log.i(Tag, if failures == 0 then "[gallery] ALL CHECKS PASSED" else s"[gallery] $failures CHECK(S) FAILED")
    def awaitHttp(deadline: Long): Unit =
      if httpWorker.isAlive && SystemClock.uptimeMillis() < deadline then
        main.postDelayed(() => awaitHttp(deadline), 200)
      else {
        check("http: the checks finished within 30 s", !httpWorker.isAlive)
        http.all.foreach { r =>
          check(s"http: ${r.name}", r.passed, r.detail)
          if r.passed then Log.i(Tag, s"[gallery]      ${r.detail}")
        }
        finish()
      }
    Log.i(Tag, "[gallery] reading the catalogue back out of Android")
    sequence(
      List(
        () => {
          List(
            "Label — every text role",
            "Picker — a choice from a fixed list",
            "Layout — Spacer, Grow, Divider, nested Row and Column",
            "Image — the three content fits",
            "Errors — a handler that throws is reported, and the app carries on",
            "Effects — a ZIO effect, its result posted back to the UI thread"
          ).foreach(h => check(s"section is on screen: $h", texts.contains(h)))
          def isHeading(t: String) = label(t).exists(_.isAccessibilityHeading)
          check(
            "a Title and a section's title are headings to a screen reader, and other labels are not",
            isHeading("Title") && isHeading("Label — every text role") && !isHeading("Body") && !isHeading("Caption")
          )
          val secret = findAll(screen) { case e: EditText => e.getHint == "Passphrase"; case _ => false }.headOption
          val spoken = secret.map { f =>
            val info = f.createAccessibilityNodeInfo()
            (info.getHintText, info.getContentDescription)
          }
          check(
            "a field's name is given beside what is typed, not instead of it",
            spoken.contains((Gallery.secretName, null)),
            spoken.toString
          )
          // Laid out at once rather than waited for, in the place it has.
          def layOut(direction: Int): Unit = {
            screen.setLayoutDirection(direction)
            screen.measure(
              View.MeasureSpec.makeMeasureSpec(screen.getWidth, View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(screen.getHeight, View.MeasureSpec.EXACTLY)
            )
            screen.layout(screen.getLeft, screen.getTop, screen.getRight, screen.getBottom)
          }
          def placed(direction: Int): List[(Int, Int)] = {
            layOut(direction)
            List("Tap this row", "Row tapped 0 times", "A much longer label than the others", "short")
              .flatMap(label(_).take(1)).map { v =>
                val at = Array(0, 0)
                v.getLocationInWindow(at)
                (at(0), at(0) + v.getWidth)
              }
          }
          val mirrored = placed(View.LAYOUT_DIRECTION_RTL)
          val usual = placed(View.LAYOUT_DIRECTION_INHERIT)
          // The space from the first of two to the second, in the reading direction: 8 dp in this Row and this Grid.
          def gaps(
            at:  List[(Int, Int)],
            rtl: Boolean
          ) =
            at.grouped(2).collect { case List(a, b) => if rtl then a._1 - b._2 else b._1 - a._2 }.toList
          val eight = (8 * density).round
          def right(g: List[Int]) = g.size == 2 && g.forall(x => math.abs(x - eight) <= 1)
          check(
            "in a right-to-left language a Row and a Grid start at the right, with the same gaps",
            right(gaps(usual, rtl = false)) && right(gaps(mirrored, rtl = true)),
            s"$eight px apart: ${gaps(usual, rtl = false)}, then ${gaps(mirrored, rtl = true)}"
          )
          // A Row that wraps, which Android has no view of: where its children are, then from the right.
          val wraps = button(Gallery.meals.head).map(_.getParent.asInstanceOf[ViewGroup])
          def problem(rtl: Boolean) =
            wraps.fold(Option("not on screen")) { row =>
              val at = (0 until row.getChildCount)
                .map(row.getChildAt).map(v =>
                  (v.getLeft.toDouble, v.getTop.toDouble, v.getWidth.toDouble, v.getHeight.toDouble)
                )
              Gallery.wrapProblem(at, row.getWidth, row.getHeight, gap = eight, slack = 1.5, rtl)
            }
          check(
            "what does not fit in a wrapping Row goes on to another line",
            problem(rtl = false).isEmpty,
            problem(rtl = false).toString
          )
          layOut(View.LAYOUT_DIRECTION_RTL)
          check(
            "and from the right in a right-to-left language",
            problem(rtl = true).isEmpty,
            problem(rtl = true).toString
          )
          layOut(View.LAYOUT_DIRECTION_INHERIT)
          click("One more meal")
          layOut(View.LAYOUT_DIRECTION_INHERIT)
          val names = wraps.toList.flatMap(allTexts)
          check(
            "one shown later is where it is written, and the lines break anew",
            names.slice(3, 5) == List("or", Gallery.lateMeal) && problem(rtl = false).isEmpty,
            s"$names; ${problem(rtl = false)}"
          )
          click(Gallery.lateMeal)
          check("and can be pressed there", text("Chosen") == s"Chosen: ${Gallery.lateMeal}", text("Chosen"))
          click("Take it out")
          val passedOver = findAll(screen) {
            case i: ImageView => i.getImportantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO
            case _ => false
          }
          check("the one picture that is decoration is passed over", passedOver.size == 1, s"${passedOver.size}")
          check(
            "a ZIO effect's result reached the screen through UiThread",
            texts.contains(Gallery.effectResult),
            texts.filter(_.startsWith("Load")).toString
          )
        },
        // RadioGroup and Stepper (docs/12 §12.2a): Android's own radio buttons, and a stepper built from framework views
        // (Android has none), driven as the user would.
        () => {
          def radios =
            Gallery.sizes.flatMap(l =>
              findAll(screen) { case b: _root_.android.widget.RadioButton => b.getText.toString == l; case _ => false }
            )
          def checked = radios.map(_.asInstanceOf[_root_.android.widget.RadioButton].isChecked)
          val grouped = radios.headOption.map(_.getParent).exists {
            case g: _root_.android.widget.RadioGroup => g.getOrientation == _root_.android.widget.LinearLayout.VERTICAL
            case _ => false
          }
          check(
            "RadioGroup: Android's RadioButtons in a vertical RadioGroup, the model's choice checked",
            radios.length == 3 && grouped && checked == List(false, true, false) && texts.contains(
              Gallery.sizeLabel(1)
            ),
            s"${radios.length} buttons; grouped $grouped; checked $checked"
          )
          radios.lift(2).foreach(_.performClick())
          check(
            "RadioGroup: choosing another reports it, and the group unchecks the rest",
            checked == List(false, false, true) && texts.contains(Gallery.sizeLabel(2)),
            s"checked $checked; ${texts.filter(_.startsWith("Size"))}"
          )
          check(
            "Stepper: built as − / value / +, showing the value to its step's precision",
            label("2").nonEmpty && label("1.50").nonEmpty && buttons("\u2212").length == 2 && buttons("+").length == 2,
            s"− ${buttons("\u2212").length}, + ${buttons("+").length}; 2: ${label("2").length}; 1.50: ${label("1.50").length}"
          )
          buttons("+").foreach(_.performClick())
        },
        () => {
          check(
            "Stepper: + moves each a step, and the app hears it",
            texts.contains("Count: 3") && texts.contains("Amount: 1.75"),
            texts.filter(t => t.startsWith("Count") || t.startsWith("Amount")).toString
          )
          (1 to 4).foreach(_ => buttons("+").headOption.foreach(_.performClick()))
        },
        () =>
          check(
            "Stepper: it stops at its maximum, its + disabled",
            texts.contains("Count: 5") && buttons("+").headOption.exists(!_.isEnabled),
            s"${texts.filter(_.startsWith("Count"))}; + enabled ${buttons("+").headOption.map(_.isEnabled)}"
          ),
        // Text input: what Android is told each field is for, the action key through Android's own `onEditorAction`, and
        // the focus as Android has it. The keyboard itself is the system's: `isActive` says it is typing into our field.
        () => {
          val told = inputs.map(e => (e.getInputType, e.getImeOptions, Option(e.getAutofillHints).fold("")(_.mkString)))
          import _root_.android.text.InputType.*
          import _root_.android.view.inputmethod.EditorInfo.*
          val want = List(
            (TYPE_CLASS_TEXT | TYPE_TEXT_FLAG_CAP_WORDS, IME_ACTION_NEXT, "name"),
            (
              TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_EMAIL_ADDRESS | TYPE_TEXT_FLAG_NO_SUGGESTIONS,
              IME_ACTION_NEXT,
              "emailAddress"
            ),
            (TYPE_CLASS_NUMBER, IME_ACTION_SEND, "smsOTPCode")
          )
          check("text input: Android is told what each field is for", told == want, s"$told, not $want")
          check(
            "text input: a TextField is one line",
            inputs.nonEmpty && inputs.forall(_.isSingleLine),
            inputs.map(_.isSingleLine).toString
          )
          click("Focus the name")
        },
        Await(3000, () => inputs.headOption.exists(keyboardOn)),
        () => {
          check(
            "text input: the app gives a field the focus and the keyboard, and hears that it has it",
            focusedInputs == List(true, false, false) && inputs.headOption.exists(keyboardOn) && texts.contains(
              "Focus: name"
            ),
            s"$focusedInputs; ${text("Focus:")}; keyboard ${inputs.map(keyboardOn)}"
          )
          inputs.headOption.foreach(_.onEditorAction(_root_.android.view.inputmethod.EditorInfo.IME_ACTION_NEXT))
        },
        () => {
          check(
            "text input: the action key moves the focus on, and the field that lost it does not clear the new one",
            focusedInputs == List(false, true, false) && texts.contains("Focus: email"),
            s"$focusedInputs; ${text("Focus:")}"
          )
          inputs.lift(1).foreach(_.onEditorAction(_root_.android.view.inputmethod.EditorInfo.IME_ACTION_NEXT))
          inputs.lift(2).foreach(_.onEditorAction(_root_.android.view.inputmethod.EditorInfo.IME_ACTION_SEND))
        },
        () => {
          check(
            "text input: the last field's action key reaches the app once, and the focus is let go",
            texts.contains("Sent 1 times") && focusedInputs == List(false, false, false) && texts.contains(
              "Focus: none"
            ),
            s"${text("Sent")}; $focusedInputs; ${text("Focus:")}"
          )
          click("Fields on or off")
        },
        () => {
          check(
            "text input: a signal turns the fields and the button off",
            inputs.length == 3 && inputs.forall(!_.isEnabled) && button("Focus the name").exists(!_.isEnabled),
            inputs.map(_.isEnabled).toString
          )
          click("Fields on or off")
        },
        () => check("text input: and on again", inputs.length == 3 && inputs.forall(_.isEnabled)),
        // TextArea: typing through the Editable, as an input method does, and a drag through the window.
        () => {
          areaTall = area.fold(0)(_.getHeight)
          check(
            "text area: several lines, its text at the top",
            area.exists(e => !e.isSingleLine && (e.getGravity & 0x70) == 0x30) && areaTall > 0,
            areaState
          )
          click("Write a note")
        },
        Await(3000, () => area.exists(keyboardOn)),
        // The keyboard slides in; what it covers is known once it has stopped.
        Await(3000, () => keyboardTop < activity.getWindow.getDecorView.getHeight),
        () => {
          val bottom = area.fold(Int.MaxValue) { e =>
            val p = new Array[Int](2)
            e.getLocationInWindow(p)
            p(1) + e.getHeight
          }
          val window = activity.getWindow.getDecorView.getHeight
          check(
            "the keyboard comes up, and the field being typed in is above it",
            keyboardTop < window && bottom <= keyboardTop,
            s"the note ends at $bottom, the keyboard starts at $keyboardTop, the window is $window high"
          )
          area.foreach(e => { val _ = e.getText.append("one\ntwo\nthree") })
        },
        () => {
          check(
            "text area: three typed lines reach the app and fit a TextArea of three",
            texts.contains("Note: 3 lines") && areaOverflow <= 0 && texts.contains("Focus: note"),
            s"$areaState; ${text("Focus:")}"
          )
          area.foreach(e => { val _ = e.getText.append("\nfour") })
        },
        () => {
          check(
            "text area: a fourth line scrolls inside it, and it is no taller",
            texts.contains("Note: 4 lines") && areaOverflow > 0 && area.exists(_.getHeight == areaTall),
            areaState
          )
          click("Let go")
          click("Long note")
        },
        () =>
          area.foreach { e =>
            e.scrollTo(0, 0)
            val _ = e.requestRectangleOnScreen(_root_.android.graphics.Rect(0, 0, e.getWidth, e.getHeight), true)
          },
        () => {
          val moved = area.map(drag)
          check(
            "text area: a drag inside it scrolls its text, not the screen",
            area.exists(_.getText.toString == Gallery.longNote) && moved.exists(
              (
                text,
                screen
              ) => text > 0 && screen == 0
            ),
            s"(text, screen) moved by $moved; $areaState"
          )
          click("Clear note")
          click("Fields on or off")
        },
        () => {
          check(
            "text area: the app clears it, and a signal turns it off",
            area.exists(e => e.getText.length == 0 && !e.isEnabled) && texts.contains("Note: 0 lines"),
            areaState
          )
          click("Fields on or off")
        },
        // The embedding point (docs/17 §17.3): the TextView the host's view made is the one on screen, a view Android
        // has nothing for says so, and replacing the view releases the old one before it is removed.
        () => {
          def onScreen(v: View) = findAll(screen)(_ eq v).nonEmpty
          val first = NativeLabel.made.headOption
          check(
            "Platform: the TextView the host's view made is on screen, with its text",
            NativeLabel.made.length == 1 && first.exists(v =>
              onScreen(v) && allTexts(v) == List(Gallery.nativeLabelText(1))
            ),
            s"made ${NativeLabel.made.length}; on screen ${first.map(onScreen)}; texts ${first.map(allTexts)}"
          )
          val nowhere = s"${Gallery.nowhere.description}: not available on Android"
          check(
            "Platform: a view Android has nothing for says so",
            texts.contains(nowhere),
            texts.filter(_.contains("not available")).toString
          )
          {
            val entries = AndroidInspect.renderer(activity).tableEntries
            val heard = Gallery.heardFromTabsLeaving(AndroidInspect.renderer(activity))
            check("leaving a screen with tabs doesn't change the app's tab", heard == Nil, s"heard ${heard.reverse}")
            check(
              "and leaves nothing in the renderer's tables",
              AndroidInspect.renderer(activity).tableEntries == entries,
              s"$entries before, ${AndroidInspect.renderer(activity).tableEntries} after"
            )
          }
          buttons("Scoped red").collectFirst { case b: Button => b }.foreach { b =>
            val plate = b.getBackground
            check(
              "a themed button keeps Android's ripple",
              plate.isInstanceOf[_root_.android.graphics.drawable.RippleDrawable],
              plate.getClass.getSimpleName
            )
            def drawn(): (Int, Int) = {
              import _root_.android.graphics.{Bitmap, Canvas}
              val shot = Bitmap.createBitmap(b.getWidth, b.getHeight, Bitmap.Config.ARGB_8888)
              plate.draw(Canvas(shot))
              (shot.getPixel(b.getWidth / 2, b.getHeight / 2), shot.getPixel(0, 0))
            }
            val red = 0xffb03030
            val (middle, corner) = drawn()
            check(
              "and its shape, in the theme's colour",
              middle == red && corner == 0,
              s"${middle.toHexString} in the middle, ${corner.toHexString} in the corner"
            )
            val text = b.getCurrentTextColor
            b.setEnabled(false)
            val (off, _) = drawn()
            val offText = b.getCurrentTextColor
            b.setEnabled(true)
            check(
              "and looks different when it is disabled",
              off != red && offText != text && drawn()._1 == red,
              s"background ${off.toHexString}, text ${text.toHexString} then ${offText.toHexString}"
            )
          }
          platformEntries = AndroidInspect.renderer(activity).tableEntries
          click("Make the native view again")
        },
        () => {
          val first = NativeLabel.made.headOption
          val second = NativeLabel.made.lift(1)
          check(
            "Platform: a new view makes a new TextView, in the old one's place",
            NativeLabel.made.length == 2 && second.exists(v =>
              findAll(screen)(_ eq v).nonEmpty && allTexts(v) == List(Gallery.nativeLabelText(2))
            ) && !texts.contains(Gallery.nativeLabelText(1)),
            s"made ${NativeLabel.made.length}; texts ${texts.filter(_.startsWith("A native"))}"
          )
          check(
            "Platform: and the old view was released while still in the layout, then removed",
            NativeLabel.released.toList == first.toList.map(_ -> true) && first.forall(_.getParent == null),
            s"released ${NativeLabel.released.map(_._2)}; old parent now ${first.map(_.getParent)}"
          )
          check(
            "Platform: replacing the view leaves the renderer's tables as they were",
            AndroidInspect.renderer(activity).tableEntries == platformEntries,
            s"$platformEntries before, ${AndroidInspect.renderer(activity).tableEntries} after"
          )
        },
        // Device services (docs/16): SharedPreferences, the app's internal directories, and SQLite through
        // Thicket's own JDBC driver over android.database.sqlite, held to the same conformance checks as the
        // JVM's reference driver, all of which it must pass.
        () => {
          Gallery.currentStorage match {
            case None       => check("the Android host provides storage", false)
            case Some(demo) =>
              val storage = AndroidStorage(activity)
              check(
                "the launch counter is on screen and stored in SharedPreferences",
                texts.contains(s"Opened ${demo.opens} times") &&
                  storage.preferences.getLong(StorageDemo.opensKey).contains(demo.opens),
                texts.filter(_.startsWith("Opened")).toString
              )
              check(
                "the data directory is the app's private files directory",
                storage.dirs.data == activity.getFilesDir.toPath,
                storage.dirs.toString
              )
              val results = JdbcConformance.run(AndroidSqlite.driver, storage.dirs.temp.resolve("conformance"))
              check(
                s"JDBC conformance on Thicket's Android driver: all ${results.size} checks pass",
                results.size >= 17 && results.forall(_.passed),
                results.filterNot(_.passed).map(r => s"${r.name}: ${r.detail}").mkString("; ")
              )
              // getObject / setObject: what a library mapping `Any` uses. Android-only, because Scala Native's
              // java.sql has neither, so they cannot be in the shared conformance checks.
              val objects = {
                val c = Sqlite.memory()(using AndroidSqlite.driver)
                try {
                  c.createStatement().executeUpdate("create table t(i integer, r real, s text, b blob, n text)")
                  val p = c.prepareStatement("insert into t values (?, ?, ?, ?, ?)")
                  p.setObject(1, java.lang.Integer.valueOf(7))
                  p.setObject(2, java.lang.Double.valueOf(2.5))
                  p.setObject(3, "text")
                  p.setObject(4, Array[Byte](1, 2))
                  p.setObject(5, null)
                  p.executeUpdate()
                  val rs = c.createStatement().executeQuery("select * from t")
                  rs.next()
                  (1 to 5)
                    .map(rs.getObject(_)).map {
                      case b: Array[Byte] => b.toList
                      case other => other
                    }.toList
                } finally c.close()
              }
              check(
                "getObject and setObject round-trip SQLite's types on Thicket's Android driver",
                objects == List(7L, 2.5, "text", List[Byte](1, 2), null),
                objects.toString
              )
              notesBefore = demo.notes.now.toOption.getOrElse(-1)
              click("Add a note")
          }
        },
        () => (), // the insert runs on the database worker; give it a turn
        () => {
          check(
            "\"Add a note\" writes a row on the worker and the count reaches the screen",
            notesBefore >= 0 && texts.contains(StorageDemo.notesLabel(notesBefore + 1)) &&
              java.nio.file.Files.exists(activity.getFilesDir.toPath.resolve("gallery.db")),
            s"before $notesBefore; " + texts.filter(_.contains("SQLite")).toString
          )
          // Secrets: the Keystore-backed store, the same conformance checks as every other store, and the gallery's
          // token kept between runs — encrypted on disk, so the preferences file never holds it.
          val secrets = AndroidSecrets(activity)
          Gallery.currentStorage.foreach(d => Log.i(Tag, s"[gallery]      this run: ${d.secret.now}"))
          val token = secrets.get(StorageDemo.secretKey)
          val onDisk = activity
            .getSharedPreferences("thicket.secrets", android.content.Context.MODE_PRIVATE)
            .getString(StorageDemo.secretKey, "")
          check(
            "the gallery's secret is on screen as kept or stored, and reads back from the Keystore store",
            (texts.contains(StorageDemo.secretKept) || texts.contains(StorageDemo.secretStored)) &&
              token.exists(_.startsWith(StorageDemo.secretPrefix)),
            texts
              .filter(
                _.contains("ecret")
              ).toString + s"; read back ${token.map(_.take(StorageDemo.secretPrefix.length))}"
          )
          check(
            "the stored secret is ciphertext: the preferences file does not contain it",
            onDisk.nonEmpty && token.exists(t => !onDisk.contains(t)),
            s"${onDisk.length} characters on disk"
          )
          // Each ciphertext is bound to its key (GCM's associated data): copied under another key, it must not
          // decrypt as that key's secret.
          val moved = {
            val raw = activity.getSharedPreferences("thicket.secrets", android.content.Context.MODE_PRIVATE)
            raw.edit().putString("selftest.moved", onDisk).commit()
            try {
              val got = secrets.get("selftest.moved")
              s"read back ${got.map(_.take(StorageDemo.secretPrefix.length))}"
            } catch { case _: thicket.secrets.SecretsException => "refused" }
            finally secrets.delete("selftest.moved")
          }
          check("a stored secret copied under another key does not decrypt", moved == "refused", moved)
          val secretResults = SecretsConformance.run(() => AndroidSecrets(activity), "selftest.")
          check(
            s"secrets conformance on the Android Keystore store: all ${secretResults.size} checks pass",
            secretResults.size == 11 && secretResults.forall(_.passed),
            secretResults.filterNot(_.passed).map(r => s"${r.name}: ${r.detail}").mkString("; ")
          )
        },
        () => {
          // Images: the file paths resolve to the APK's assets, and the bytes decode.
          val images = findAll(screen) { case i: ImageView => i.getDrawable != null; case _ => false }
          check(
            "every image has something to draw, the asset-backed ones included",
            images.size >= 4,
            images.size.toString
          )
          paintedBefore = painted
          click("Large picture")
          paintedEarly = painted
        },
        Await(10000, () => painted == paintedBefore + 1),
        () => {
          check(
            "a large picture is decoded off the UI thread, and shown when it is ready",
            paintedEarly == paintedBefore && painted == paintedBefore + 1,
            s"$paintedBefore painted, then $paintedEarly, then $painted"
          )
          click("No large picture")
          click("Large picture")
          click("No large picture")
        },
        Await(1500, () => false),
        () =>
          check("one that is removed while it is decoded is dropped", painted == paintedBefore, s"$painted painted"),
        () => {
          // A throwing handler is reported, and the app carries on.
          val seen = mutable.ArrayBuffer.empty[Throwable]
          val previous = ErrorSink.installed
          ErrorSink.install(e => seen += e)
          click("Throw from a handler")
          ErrorSink.install(previous)
          check(
            "a handler's exception reaches ErrorSink",
            seen.map(_.getMessage).toList == List(Gallery.deliberate),
            seen.toString
          )
        },
        () => {
          // Grow along a Column's axis: a grown label has width, and a Spacer in a Column
          // has height. Android used to zero the width of every grown child.
          val grown = label("grown").headOption
          check(
            "a grown label in a Row is laid out wider than zero",
            grown.exists(_.getWidth > 0),
            grown.map(_.getWidth).toString
          )
          val top = label("top").headOption
          val bottom = label("bottom").headOption
          val four = label("four").headOption
          def endsAt(v: View): Int = {
            val at = Array(0, 0)
            v.getLocationInWindow(at)
            at(1) + v.getHeight
          }
          check(
            "a Spacer in a Column pushes the last label down to line up with its taller neighbour",
            (for b <- bottom; f <- four yield endsAt(b) == endsAt(f)).contains(true),
            s"bottom ends at ${bottom.map(endsAt)}, four at ${four.map(endsAt)}"
          )
          check(
            "and the Column is as wide as its text, which shows",
            (top ++ bottom ++ four).size == 3 && (top ++ bottom ++ four).forall(_.getWidth > 0),
            s"top ${top.map(_.getWidth)}, bottom ${bottom.map(_.getWidth)}, four ${four.map(_.getWidth)} wide"
          )
          reportsBefore = text("The picker reported")
          click("Clear")
        },
        () => {
          check("Clear shows nothing selected", texts.contains("(nothing selected)"), text("Chose"))
          check(
            "and the Spinner shows the blank placeholder, not the first option",
            spinner.exists(s => s.getSelectedItemPosition == 0 && s.getSelectedItem == ""),
            spinner.map(s => s"${s.getSelectedItemPosition}: '${s.getSelectedItem}'").toString
          )
          click("Select last")
        },
        () => {
          check("an app write selects the option", texts.contains("Chose Cherry (index 2)"), text("Chose"))
          check(
            "and the placeholder has gone",
            spinner.exists(s => s.getCount == 3 && s.getSelectedItem == "Cherry"),
            spinner.map(s => s"${s.getCount} items, '${s.getSelectedItem}'").toString
          )
          click("Swap the options")
        },
        () => {
          check("swapping the options keeps the selection", texts.contains("Chose Pea (index 2)"), text("Chose"))
          check(
            "and none of the app's writes came back as a user choice",
            text("The picker reported") == reportsBefore,
            s"$reportsBefore -> ${text("The picker reported")}"
          )
          click("Swap the options")
        },
        () => {
          // Spacing mounts in linear time: twice the children, about twice the time. It was
          // quadratic, every insert rewriting every sibling's params.
          def mountMs(n: Int): Double = {
            val o = Owner()
            given Owner = o
            val t0 = SystemClock.elapsedRealtimeNanos()
            val m = Reconciler
              .mount(AndroidInspect.renderer(activity), Column(spacing = 4)(Seq.tabulate(n)(i => Label(s"r$i"))*))
            val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            m.dispose()
            o.dispose()
            ms
          }
          val _ = mountMs(500) // warm-up
          val small = mountMs(1000)
          val large = mountMs(2000)
          Log.i(Tag, f"[gallery] info mounting 1000 spaced rows: $small%.1f ms, 2000: $large%.1f ms")
          check(
            "mounting spaced rows scales linearly (2000 rows < 3x 1000)",
            large < small * 3,
            f"$small%.1f -> $large%.1f ms"
          )
          entriesBefore = AndroidInspect.renderer(activity).tableEntries
          Gallery.currentNav.foreach(_.push(Gallery.Route.Big))
        },
        () => {
          check(
            "the big list is on top",
            AndroidInspect.pageCount(activity) == 2,
            AndroidInspect.pageCount(activity).toString
          )
          check(
            "its first row is Row 0",
            texts.contains("Row 0"),
            texts.filter(_.startsWith("Row")).take(3).toString
          )
          // The platform's own title bar, in the same window.
          val barId = activity.getResources.getIdentifier("action_bar_container", "id", "android")
          val bar = Option(activity.getWindow.getDecorView.findViewById[View](barId))
          // Where it is laid out: the page may still be sliding in, which moves it only on screen.
          def topOf(v: View): Int =
            v.getParent match {
              case p: View => v.getTop + topOf(p)
              case _ => v.getTop
            }
          val caption = findAll(screen) {
            case t: TextView => t.getText.toString.startsWith("LazyColumn")
            case _ => false
          }.headOption
          val barEnds = bar.map(b => topOf(b) + b.getHeight)
          check(
            "a page pushed later keeps its safe area: it starts below the title bar",
            barEnds.exists(_ > 0) && caption.exists(c => barEnds.exists(topOf(c) >= _)),
            s"the bar ends at $barEnds, the page's first text starts at ${caption.map(topOf)}"
          )
          click("Delete the first row")
        },
        // The list re-binds on a later layout pass, which on a slow emulator can be more than one turn away.
        Await(3000, () => texts.find(t => t.startsWith("Row ") || t.startsWith("Renamed ")).contains("Row 1")),
        () => {
          val rows = texts.filter(t => t.startsWith("Row ") || t.startsWith("Renamed "))
          check(
            "deleting row 0 re-binds the rows on screen",
            rows.headOption.contains("Row 1"),
            rows.take(3).toString
          )
          click("Rename the first row")
        },
        () => {
          val rows = texts.filter(t => t.startsWith("Row ") || t.startsWith("Renamed "))
          check(
            "an edit that keeps the count reaches the row",
            rows.headOption.contains("Renamed 1"),
            rows.take(3).toString
          )
          Gallery.currentNav.foreach(_.pop())
        },
        () => {
          check(
            "back pops to the catalogue",
            AndroidInspect.pageCount(activity) == 1,
            AndroidInspect.pageCount(activity).toString
          )
          check(
            "and the popped page's widgets leave nothing in the renderer's tables",
            AndroidInspect.renderer(activity).tableEntries == entriesBefore,
            s"$entriesBefore before the push, ${AndroidInspect.renderer(activity).tableEntries} after the pop"
          )
          Gallery.currentNav.foreach(_.push(Gallery.Route.Sections))
        },
        Await(3000, () => Gallery.sectionTexts(texts).nonEmpty),
        () => {
          val want = List("Loose book", "Shelf 1", "Book 1", "Book 2", "Book 3", "Shelf 2", "Book 4")
          val shown = Gallery.sectionTexts(texts)
          check(
            "a list with sections shows a heading before each one's rows",
            shown.startsWith(want),
            shown.take(8).toString
          )
          val (fits, state) = looseRow()
          check("a wrapping Row in a list's row has the height it needs", fits, state)
          looseTall = rowOf("Loose book").fold(0)(_.getHeight)
          click("Who has it?")
        },
        Await(3000, () => looseRow()._1 && rowOf("Loose book").exists(_.getHeight > looseTall + 10 * density)),
        () => {
          val (fits, state) = looseRow()
          check(
            "and the row grows with a text in it",
            fits && rowOf("Loose book").exists(_.getHeight > looseTall + 10 * density),
            s"was $looseTall; $state"
          )
          click("Rename the first shelf")
        },
        Await(3000, () => Gallery.sectionTexts(texts).contains("Shelf A")),
        () => {
          val shown = Gallery.sectionTexts(texts)
          check(
            "a heading follows its text",
            shown.startsWith(List("Loose book", "Shelf A", "Book 1")),
            shown.take(4).toString
          )
          click("Clear the first shelf")
        },
        Await(3000, () => !Gallery.sectionTexts(texts).contains("Shelf A")),
        () => {
          val shown = Gallery.sectionTexts(texts)
          check(
            "a section goes with its last row",
            shown.startsWith(List("Loose book", "Shelf 2", "Book 4", "Book 5", "Book 6", "Shelf 3")),
            shown.take(7).toString
          )
          val list = theList
          check("a list that is not loading shows no spinner", list.exists(l => !AndroidInspect.isRefreshing(l)))
          list.foreach(pull(_, dp = 60))
          check(
            "a short pull lets go of it: nothing is asked for",
            list.exists(l => !AndroidInspect.isRefreshing(l))
          )
          list.foreach(pull(_, dp = 220))
          check(
            "a finger pulling the list down asks the app to reload, and the spinner turns",
            list.exists(AndroidInspect.isRefreshing)
          )
        },
        Await(3000, () => Gallery.sectionTexts(texts).contains("New book 1")),
        () => {
          val shown = Gallery.sectionTexts(texts)
          check(
            "the new row arrives, and the spinner goes",
            shown.startsWith(List("New book 1", "Loose book")) && theList.exists(l => !AndroidInspect.isRefreshing(l)),
            shown.take(3).toString
          )
          check("a row with nothing to do to it stays where it is", { swipe("Loose book"); offered.isEmpty })
        },
        Await(2000, () => rowOf("Book 5").nonEmpty),
        () => swipe("Book 5"),
        Await(2000, () => rowOf("Book 5").exists(aside(_) >= 144)),
        () => {
          check(
            "a row swiped aside uncovers what can be done to it",
            offered == Seq("Remove", "Star") && rowOf("Book 5").exists(aside(_) >= 144),
            s"$offered, aside ${rowOf("Book 5").map(aside)} dp"
          )
          tapAction(1)
        },
        Await(2000, () => Gallery.sectionTexts(texts).contains("Book 5 ★")),
        () => {
          check(
            "a tap on the second does it, and the row is back in its place",
            Gallery.sectionTexts(texts).contains("Book 5 ★") && offered.isEmpty &&
              rowOf("Book 5 ★").exists(aside(_) == 0),
            Gallery.sectionTexts(texts).take(6).toString
          )
          swipe("Book 5 ★")
        },
        Await(2000, () => rowOf("Book 5 ★").exists(aside(_) >= 144)),
        () => theList.foreach(l => rowOf("Book 6").foreach(r => finger(l, middle(r), (0f, 0f)))),
        Await(2000, () => offered.isEmpty),
        () => {
          check(
            "a touch elsewhere only closes it",
            offered.isEmpty && Gallery.sectionTexts(texts).contains("Book 6")
          )
          swipe("Book 4")
        },
        Await(2000, () => rowOf("Book 4").exists(aside(_) >= 144)),
        () => tapAction(0),
        Await(2000, () => !Gallery.sectionTexts(texts).contains("Book 4")),
        () => {
          val shown = Gallery.sectionTexts(texts)
          check(
            "a tap on the first removes that row and no other",
            shown.startsWith(List("New book 1", "Loose book", "Shelf 2", "Book 5 ★", "Book 6", "Shelf 3")),
            shown.take(6).toString
          )
          def says(t: String) = rowOf(t).toSeq.flatMap(AndroidInspect.readerActions)
          check(
            "a screen reader is offered each row's actions, and reloading, which it can hardly swipe and pull for",
            says("Book 6") == Seq("Remove", "Star", "Refresh") && says("Loose book") == Seq("Refresh"),
            s"${says("Book 6")}, ${says("Loose book")}"
          )
          val starred = rowOf("Book 6").exists(AndroidInspect.doReaderAction(_, "Star"))
          val asked = rowOf("Loose book").exists(AndroidInspect.doReaderAction(_, "Refresh"))
          check("both are done when chosen", starred && asked && theList.exists(AndroidInspect.isRefreshing))
        },
        Await(3000, () => Gallery.sectionTexts(texts).contains("New book 2")),
        () => {
          val shown = Gallery.sectionTexts(texts)
          check(
            "and the list shows it",
            shown.startsWith(List("New book 2", "New book 1", "Loose book", "Shelf 2", "Book 5 ★", "Book 6 ★")),
            shown.take(6).toString
          )
          theList.foreach(l => rowOf("Book 6 ★").foreach(r => finger(l, middle(r), (0f, -40f))))
          check("a finger going up scrolls, and swipes nothing", offered.isEmpty)
          Gallery.currentNav.foreach(_.pop())
        }
      ) ++ deviceSteps(activity, () => texts, click) ++ locationSteps(activity, () => texts) ++ motionSteps(
        activity,
        () => texts
      ) ++ leavingSteps(activity, () => texts, click) ++ clipboardSteps(
        () => texts,
        click
      ) ++ pickerSteps(
        activity,
        () => texts,
        click
      ) ++
        shareSteps(() => texts, click) ++ previewSteps(activity, () => texts, click) ++
        noticeSteps(activity, () => texts, click) ++
        // After the pickers and the camera: this one takes the network away and changes the screen lock.
        accessSteps(activity, () => texts, click) ++ List(() => {
          // build.sh installs the app again after the verdict, and looks for this one.
          AndroidNotifications(activity, "Reminders")
            .schedule(Notice("kept", "Kept over an update"), System.currentTimeMillis() + 90000L)
          if httpPort > 0 then {
            httpWorker.start()
            awaitHttp(SystemClock.uptimeMillis() + 30000)
          } else {
            check("http: build.sh passed the test server's port (--ei httptest)", false)
            finish()
          }
        })
    )
  }

  /** Lifecycle and permissions (docs/16 §16.10 item 3), with `build.sh` as the user: Home sends the app to the
    * background and an `am start` brings the same Activity back; the system's permission dialog is answered "Don't
    * allow", then "Allow". `build.sh` revokes the permission before the run, so the dialog is shown each time, and
    * after the verdict it presses Back and looks for the terminate hook's line.
    */
  private def deviceSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    val notifications = "android.permission.POST_NOTIFICATIONS"
    def granted = activity.checkSelfPermission(notifications) == android.content.pm.PackageManager.PERMISSION_GRANTED
    def demo = Gallery.currentDevice
    def answer = demo.map(_.notifications.now).getOrElse("")
    var askedAt = ""
    var sawBackground = false
    val watch = Owner()
    List(
      () => {
        check("the Android host provides lifecycle and permissions", demo.isDefined)
        check(
          "the app is in the foreground, and the section says so",
          AndroidLifecycle.state.now == AppState.Foreground &&
            texts().contains(DeviceDemo.stateLabel(AppState.Foreground)) &&
            texts().contains(DeviceDemo.returnsLabel(0)),
          s"${AndroidLifecycle.state.now}; " + texts().filter(t => t.startsWith("The app") || t.startsWith("Back"))
        )
        check(
          "notifications start Denied: build.sh revoked them",
          !granted && answer == "Notifications: Denied",
          s"granted $granted; $answer"
        )
        // The microphone: the gallery declares CAMERA since the camera preview (docs/17), and nothing records sound.
        val undeclared = scala.util.Try(AndroidPermissions(activity).status(Permission.Microphone))
        check(
          "a permission the manifest does not declare throws, naming it, instead of answering Denied",
          undeclared.failed.toOption.exists(e =>
            e.isInstanceOf[IllegalStateException] && e.getMessage.contains("android.permission.RECORD_AUDIO")
          ),
          undeclared.toString
        )
        val _ = AndroidLifecycle.onTerminate(() => Log.i(Tag, "[gallery] TERMINATED: the terminate hook ran"))
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background),
      () => {
        check(
          "Home puts the app in the background, the Activity stopped but not destroyed",
          AndroidLifecycle.state.now == AppState.Background && !activity.isDestroyed &&
            texts().contains(DeviceDemo.stateLabel(AppState.Background)),
          s"${AndroidLifecycle.state.now}, destroyed ${activity.isDestroyed}"
        )
        drive("front")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Foreground),
      () => {
        check(
          "bringing it back puts the same Activity in the foreground, counted once",
          AndroidLifecycle.state.now == AppState.Foreground && ThicketActivity.current.contains(activity) &&
            texts().contains(DeviceDemo.returnsLabel(1)),
          s"${AndroidLifecycle.state.now}, same Activity ${ThicketActivity.current.contains(activity)}; " +
            texts().filter(_.startsWith("Back"))
        )
        // A dialog over the app pauses the Activity but does not stop it: the app stays in the foreground.
        Signal.effect { if AndroidLifecycle.state() == AppState.Background then sawBackground = true }(using watch)
        click("Ask for notifications")
        askedAt = answer
        drive("deny")
      },
      Await(15000, () => answer != DeviceDemo.asking),
      () => {
        check(
          "\"Don't allow\" in the system's dialog answers Denied, on screen",
          askedAt == DeviceDemo.asking && answer == "Notifications: Denied" &&
            texts().contains("Notifications: Denied") && !granted,
          s"while asking: $askedAt; then: $answer; granted $granted"
        )
        click("Ask for notifications")
        drive("allow")
      },
      Await(15000, () => answer != DeviceDemo.asking),
      () => {
        check(
          "asking again shows the dialog again, and \"Allow\" answers Granted",
          answer == "Notifications: Granted" && texts().contains("Notifications: Granted") && granted,
          s"$answer; granted $granted"
        )
        check("the app stayed in the foreground under the dialogs", !sawBackground)
        watch.dispose()
      }
    )
  }

  /** Location (docs/16 §16.10 item 4), with `build.sh` moving the emulator: `DRIVE geo <lon> <lat>` is
    * `adb emu geo fix`, which the GPS provider reports. `build.sh` installs with every permission granted, location
    * among them.
    *
    * Android throttles location for an app in the background on its own, so a section that stops changing there would
    * pass even if Thicket kept listening. The listening itself is counted instead, through a provider that wraps the
    * real one under the real lifecycle.
    */
  private def locationSteps(
    activity: GalleryActivity,
    texts:    () => List[String]
  ): List[() => Unit] = {
    def demo = Gallery.currentLocation
    def position = demo.map(_.position.now).getOrElse("")
    val paris = LocationDemo.positionLabel(Fix(48.8584, 2.2945, None, None, 0L))
    val sydney = LocationDemo.positionLabel(Fix(-33.8568, 151.2153, None, None, 0L))
    var listening = 0
    val real = AndroidLocationProvider(activity, AndroidPermissions(activity))
    val counted = new LocationProvider {
      def availability: Availability = real.availability
      def start(
        accuracy: Accuracy,
        onFix:    Fix => Unit
      ): Disposable = {
        listening += 1
        val d = real.start(accuracy, onFix)
        var stopped = false
        () =>
          if !stopped then {
            stopped = true
            listening -= 1
            d.dispose()
          }
      }
      def last(accuracy: Accuracy): Option[Fix] = real.last(accuracy)
    }
    val probe = Owner()
    List(
      () => {
        check(
          "the Android host provides a Location, available: build.sh installs with location granted",
          demo.isDefined && texts().contains(LocationDemo.availabilityLabel(Availability.Available)),
          texts().filter(_.startsWith("Location")).toString
        )
        val _ = Location(counted, AndroidLifecycle).updates(Accuracy.Fine)(using probe)
        drive("geo 2.2945 48.8584")
      },
      Await(20000, () => position == paris),
      () => {
        check(
          "a position sent to the emulator's GPS reaches the section",
          position == paris && texts().contains(paris),
          position
        )
        check("in the foreground, Thicket listens to the provider", listening == 1, s"$listening listening")
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background),
      () => {
        check("in the background, Thicket stops listening", listening == 0, s"$listening listening")
        drive("geo 151.2153 -33.8568")
      },
      // Time for a report to arrive, were anyone listening.
      Await(3000, () => false),
      () => {
        check("and a position sent there does not reach the section", position == paris, position)
        drive("front")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Foreground),
      Await(20000, () => position == sydney),
      () => {
        check(
          "back in front, it listens again and shows where the device went meanwhile",
          listening == 1 && position == sydney && texts().contains(sydney),
          s"$listening listening; $position"
        )
        probe.dispose()
        check("disposing the owner stops it", listening == 0, s"$listening listening")
      }
    )
  }

  /** Motion (docs/16 §16.10 item 4), with `build.sh` setting the emulator's sensors: `DRIVE accel x:y:z` and
    * `DRIVE gyro x:y:z` are `adb emu sensor set`. The attitude is Android's fusion of the others and can't be set, so
    * it is only checked to arrive.
    *
    * Android stops sensor events to an app in the background by itself, as it throttles location, so the listening is
    * counted through a provider wrapping the real one, under the real lifecycle.
    */
  private def motionSteps(
    activity: GalleryActivity,
    texts:    () => List[String]
  ): List[() => Unit] = {
    def demo = Gallery.currentMotion
    def acceleration = demo.map(_.acceleration.now).getOrElse("")
    def rotation = demo.map(_.rotationRate.now).getOrElse("")
    def attitude = demo.map(_.attitude.now).getOrElse("")
    val pushed = MotionDemo.accelerationLabel(Vec3(1, 2, 9.5))
    val turning = MotionDemo.rotationLabel(Vec3(0.1, 0.2, 0.3))
    var listening = 0
    val real = AndroidMotionProvider(activity)
    val counted = new MotionProvider {
      def availability(sensor: Sensor): Availability = real.availability(sensor)
      def start(
        sensor:   Sensor,
        rate:     Rate,
        onSample: Vec3 => Unit
      ): Disposable = {
        listening += 1
        val d = real.start(sensor, rate, onSample)
        var stopped = false
        () =>
          if !stopped then {
            stopped = true
            listening -= 1
            d.dispose()
          }
      }
    }
    val probe = Owner()
    List(
      () => {
        val all = MotionDemo.sensorsLabel(Sensor.values.toList.map(_ -> Availability.Available))
        check(
          "the Android host provides Motion, and the emulator has all three sensors",
          demo.isDefined && texts().contains(all),
          texts().filter(_.startsWith("Sensors")).toString
        )
        val _ = Motion(counted, AndroidLifecycle).acceleration()(using probe)
        drive("accel 1:2:9.5")
      },
      Await(10000, () => acceleration == pushed),
      () => {
        check("an acceleration set on the emulator reaches the section", texts().contains(pushed), acceleration)
        drive("gyro 0.1:0.2:0.3")
      },
      Await(10000, () => rotation == turning),
      Await(10000, () => attitude != MotionDemo.noAttitude),
      () => {
        check("a rotation rate set on the emulator reaches the section", texts().contains(turning), rotation)
        check("the fused attitude arrives", attitude.startsWith("Attitude: roll"), attitude)
        check("in the foreground, Thicket listens to the sensor", listening == 1, s"$listening listening")
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background),
      () => {
        check("in the background, Thicket stops listening", listening == 0, s"$listening listening")
        drive("front")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Foreground),
      () => {
        check("back in front, it listens again", listening == 1, s"$listening listening")
        probe.dispose()
        check("disposing the owner stops it", listening == 0, s"$listening listening")
        drive("gyro 0:0:0")
      }
    )
  }

  /** The clipboard and haptics (docs/16 §16.10 item 5). "Copy" then "Paste", twice, through the system's
    * `ClipboardManager`: each paste must show that round's copy. Haptics are played through `performHapticFeedback`,
    * whose answer says whether the system played them.
    */
  /** The Leaving section: the service runs while there is work and only then, and Android ending it is the time being
    * up. That the picture in the app switcher is blank can't be read from inside: `modules/services/docs/leaving.md`.
    */
  /** The App lock and connection section, with `build.sh` as the user: aeroplane mode, a PIN set for the run, and that
    * PIN typed into the system's own prompt, or the prompt cancelled.
    */
  private def accessSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    val owner = AndroidOwnerCheck(activity)
    def says(t: String) = texts().contains(t)
    def connected = AndroidNetwork(activity).state.now
    def seen = texts().filter(t => List("Lock:", "Answer:", "Connection:", "Owner:").exists(t.startsWith)).toString
    def open:   Boolean = says(AccessDemo.lockLabel(on = true, locked = false)) && says(AccessDemo.secret)
    def locked: Boolean = says(AccessDemo.lockLabel(on = true, locked = true)) && !says(AccessDemo.secret)
    def off:    Boolean = says(AccessDemo.lockLabel(on = false, locked = false)) && says(AccessDemo.secret)
    List(
      () => {
        check(
          "the emulator has a network, and the section says so",
          connected.isOnline && says(AccessDemo.connectionLabel(connected)),
          seen
        )
        drive("network-off")
      },
      Await(20000, () => !connected.isOnline),
      () => {
        check("aeroplane mode: the section says there is no connection", says("Connection: none"), seen)
        drive("network-on")
      },
      Await(40000, () => connected.isOnline),
      () => {
        check("and that it is back", connected.isOnline && says(AccessDemo.connectionLabel(connected)), seen)
        click("Lock on")
      },
      Await(3000, () => says(AccessDemo.no)),
      () => {
        check(
          "a phone with no screen lock has nobody to ask for: the lock stays off",
          owner.availability != Availability.Available && says(AccessDemo.no) && off,
          s"${owner.availability}; $seen"
        )
        drive("pin-set")
      },
      Await(20000, () => owner.availability == Availability.Available),
      () => {
        click("Lock on")
        drive("pin-cancel")
      },
      Await(30000, () => says(AccessDemo.no)),
      () => {
        check("the system's prompt cancelled: the lock stays off", says(AccessDemo.no) && off, seen)
        click("Lock on")
        drive("pin")
      },
      Await(30000, () => says(AccessDemo.yes)),
      () => {
        check("the PIN given: the lock is on, and open for who gave it", says(AccessDemo.yes) && open, seen)
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background),
      () => drive("front"),
      Await(10000, () => AndroidLifecycle.state.now == AppState.Foreground),
      () => {
        check("left and back: locked, and what it hides is not on screen", locked, seen)
        // Nothing is pressed: the prompt build.sh answers is the one the lock asks for by itself.
        drive("pin")
      },
      Await(30000, () => open),
      () => {
        check("it asked by itself, and the PIN opened it", open, seen)
        click("Lock off")
        drive("pin")
      },
      Await(30000, () => off),
      () => {
        check("turned off, once the owner said so", says(AccessDemo.yes) && off, seen)
        drive("pin-clear")
      },
      Await(20000, () => owner.availability != Availability.Available)
    )
  }

  /** The Notifications section, with `build.sh` as the user, who opens one from the shade. What is up is read back from
    * Android itself. The permission was given in the Device section.
    */
  private def noticeSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    val manager = activity.getSystemService(classOf[_root_.android.app.NotificationManager])
    def says(t: String) = texts().contains(t)
    def up =
      manager.getActiveNotifications.toList
        .filter(_.getId == AndroidNotifications.NoticeId).map(n => n.getTag -> n.getNotification)
    def title(n: _root_.android.app.Notification) =
      Option(n).fold("")(_.extras.getString(_root_.android.app.Notification.EXTRA_TITLE))
    def titles =
      up.map(
        (
          id,
          n
        ) => id -> title(n)
      )
    def seen = s"$titles; ${texts().filter(t => t.startsWith("Notifying:") || t.startsWith("Opened:"))}"
    var asked = 0L
    List(
      () => {
        check("nothing was opened before", says(NoticesDemo.noneOpened), seen)
        click("Notify now")
      },
      Await(5000, () => up.nonEmpty),
      () => {
        check(
          "a notification is up, and a locked phone shows its other words",
          titles == List(NoticesDemo.now.id -> NoticesDemo.now.title) &&
            up.map(
              (
                _,
                n
              ) => title(n.publicVersion)
            ) == NoticesDemo.now.lockScreen.toList && says("Notifying: allowed"),
          seen
        )
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background),
      () => drive(s"open-notice ${NoticesDemo.now.title}"),
      Await(40000, () => says(NoticesDemo.openedLabel(NoticesDemo.now.id))),
      Await(10000, () => AndroidLifecycle.state.now == AppState.Foreground),
      Await(5000, () => up.isEmpty),
      () => {
        check(
          "opened from the shade: this screen is back in front, hears which, and the notification is gone",
          says(NoticesDemo.openedLabel(NoticesDemo.now.id)) && up.isEmpty &&
            AndroidLifecycle.state.now == AppState.Foreground && ThicketActivity.current.contains(activity),
          seen
        )
        click("Notify in 5 s")
        click("Take them down")
      },
      Await(7000, () => up.nonEmpty),
      () => {
        check("one taken back before its time is not shown", up.isEmpty, seen)
        asked = System.currentTimeMillis()
        click("Notify in 5 s")
      },
      Await(20000, () => up.nonEmpty),
      () => {
        val ms = System.currentTimeMillis() - asked
        check(
          "one asked for later is up at its time",
          titles == List(NoticesDemo.later.id -> NoticesDemo.later.title) && ms >= NoticesDemo.laterMs,
          s"$ms ms; $seen"
        )
        click("Take them down")
      },
      Await(5000, () => up.isEmpty),
      () => check("and taken down", up.isEmpty, seen)
    )
  }

  private def leavingSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    val service = _root_.android.content.Intent(activity, classOf[ThicketWorkService])
    // Deprecated for looking at other apps; it still answers for one's own.
    @scala.annotation.nowarn("cat=deprecation")
    def running: Boolean =
      activity
        .getSystemService(classOf[_root_.android.app.ActivityManager]).getRunningServices(Int.MaxValue)
        .toArray.exists {
          case i: _root_.android.app.ActivityManager.RunningServiceInfo =>
            i.service.getClassName == classOf[ThicketWorkService].getName
          case _ => false
        }
    List(
      () => click("Start the work"),
      Await(3000, () => running),
      () => {
        check("work under way: Thicket's service is running", running && texts().contains(LeavingDemo.running))
        click("Finish the work")
      },
      Await(3000, () => !running),
      () => {
        check("work finished: the service is gone", !running && texts().contains(LeavingDemo.finished))
        click("Start the work")
      },
      Await(3000, () => running),
      () => { val _ = activity.stopService(service) },
      Await(3000, () => texts().contains(LeavingDemo.expired)),
      () => {
        check(
          "the service ended by someone else: the work hears that its time is up",
          texts().contains(LeavingDemo.expired),
          texts().filter(_.startsWith("Work")).toString
        )
        click("Hide in the switcher")
        click("Show in the switcher")
      }
    )
  }

  private def clipboardSteps(
    texts: () => List[String],
    click: String => Unit
  ): List[() => Unit] = {
    def demo = Gallery.currentClipboard
    def pasted = demo.map(_.pasted.now).getOrElse("")
    def expected = ClipboardDemo.pastedLabel(demo.flatMap(_.lastCopied))
    var before = ""
    def round(n: Int): List[() => Unit] =
      List(
        () => {
          before = pasted
          click("Copy")
          click("Paste")
        },
        Await(5000, () => pasted != before),
        () =>
          check(
            s"copy $n, then paste: the clipboard gives back that copy",
            demo.flatMap(_.lastCopied).exists(_.endsWith(s"copy $n")) && texts().contains(expected),
            s"copied ${demo.flatMap(_.lastCopied)}; $pasted"
          )
      )
    List(() => check("the Android host provides a clipboard and haptics", demo.isDefined)) ++ round(1) ++ round(2) ++
      List(() => {
        check(
          "haptics are available, and the section says so",
          texts().contains(ClipboardDemo.hapticsLabel(Availability.Available))
        )
        val played = AndroidHaptics.perform(AndroidHaptics.constant(Impact.Medium))
        check("a tap is played: performHapticFeedback answers true", played)
        click("Tap")
      })
  }

  /** The pickers (docs/16 §16.10 item 5), with `build.sh` as the user in the system's own pickers: it put the gallery's
    * logo in the media store and a text file in Downloads, and taps them when asked (`DRIVE pick-photo`, `open-doc`,
    * `save-doc`, `back`). Each pick must come back as a copy in the app's cache holding the original's bytes; after the
    * run, `build.sh` reads the saved document back from Downloads.
    */
  private def pickerSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    def demo = Gallery.currentPickers
    def photo = demo.map(_.photo.now).getOrElse("")
    def document = demo.map(_.document.now).getOrElse("")
    def saved = demo.map(_.saved.now).getOrElse("")
    def taken = demo.map(_.taken.now).getOrElse("")
    var planted: List[String] = Nil
    var swept:   Option[Int] = None
    def inCache(p: java.nio.file.Path) = p.startsWith(activity.getCacheDir.toPath)
    def bytes(p:   java.nio.file.Path) = java.nio.file.Files.readAllBytes(p).toList
    lazy val logo = {
      val in = activity.getAssets.open(Gallery.logo)
      try in.readAllBytes().toList
      finally in.close()
    }
    var before = ""
    List(
      () => {
        check("the Android host provides the pickers", demo.isDefined)
        click("Pick a photo")
        drive("pick-photo")
      },
      Await(20000, () => photo != PickersDemo.nothing("Photo")),
      () => {
        val got = demo.toList.flatMap(_.lastPhotos)
        check(
          "the photo picker hands back the picked photo, copied into the app's cache, byte for byte",
          got.size == 1 && got.forall(inCache) && got.headOption.map(bytes).contains(logo) &&
            // The photo picker names the copy by its own media id, not the original file name.
            texts().contains(PickersDemo.pickedLabel("Photo", got)),
          s"$photo; $got"
        )
        before = photo
        click("Pick a photo")
        drive("back")
      },
      Await(20000, () => photo != before),
      () => {
        check("cancelling the photo picker answers nothing", photo == "Photo: cancelled", photo)
        click("Open a document")
        drive("open-doc")
      },
      Await(20000, () => document != PickersDemo.nothing("Document")),
      () => {
        val got = demo.toList.flatMap(_.lastDocuments)
        check(
          "the document picker hands back the picked file, copied into the app's cache, byte for byte",
          got.size == 1 && got.forall(inCache) &&
            got.headOption.map(bytes).contains("a test document\n".getBytes("UTF-8").toList) &&
            document == "Document: thicket-test.txt (16 bytes)",
          s"$document; $got"
        )
        click("Save a document")
        drive("save-doc")
      },
      Await(20000, () => saved != PickersDemo.notSaved),
      () => {
        check(
          "saving a document answers the name it was saved under",
          saved == PickersDemo.savedLabel(Some(PickersDemo.savedName)),
          saved
        )
        check("the camera is ready", taken == PickersDemo.cameraLabel(Availability.Available), taken)
        click("Take a photo")
        drive("photo")
      },
      Await(30000, () => demo.flatMap(_.lastTaken).isDefined),
      () => {
        val photo = demo.flatMap(_.lastTaken).flatten
        val jpeg = photo.map(p => java.nio.file.Files.readAllBytes(p).take(3).toList)
        check(
          "the camera app's photo comes back as a JPEG in the app's cache",
          photo.exists(inCache) && jpeg.contains(List[Byte](-1, -40, -1)) && photo.exists(p => bytes(p).size > 1000),
          s"$taken; $photo; starts $jpeg"
        )
        check(
          "and the MediaStore entry it was written to is gone",
          AndroidCameraChecks.leftover(activity).isEmpty,
          AndroidCameraChecks.leftover(activity).toString
        )
        demo.foreach(_.lastTaken = None)
        click("Take a photo")
        drive("back")
      },
      Await(30000, () => demo.flatMap(_.lastTaken).isDefined),
      () => {
        check(
          "backing out of the camera answers no photo, and leaves no entry",
          demo.flatMap(_.lastTaken).contains(None) && AndroidCameraChecks.leftover(activity).isEmpty,
          s"$taken; ${AndroidCameraChecks.leftover(activity)}"
        )
        // An entry left by a run Android killed while the camera app was in front: a new AndroidCamera removes it.
        AndroidCameraChecks.plantLeftover(activity)
        planted = AndroidCameraChecks.leftover(activity)
        // One sweep: the constructor's, whose count comes back through onSwept.
        val _ = AndroidCamera(activity, onSwept = n => swept = Some(n))
      },
      Await(10000, () => swept.isDefined),
      () =>
        check(
          "an entry left by an earlier run is swept when the camera is created",
          planted.size == 1 && swept.contains(1) && AndroidCameraChecks.leftover(activity).isEmpty,
          s"planted $planted; swept $swept; left ${AndroidCameraChecks.leftover(activity)}"
        )
    )
  }

  /** Share (docs/16 §16.10 item 5), with the gallery on both ends: it shares through the system's chooser, `build.sh`
    * taps the gallery's own share target there (`DRIVE share-pick`), and that target, [[ShareTargetActivity]], reads
    * what it was given, the file through the grant Thicket's provider served it under.
    */
  /** The camera preview (docs/17 §17.6): Camera2 into a TextureView, from the emulator's back camera (a rendered scene,
    * `hw.camera.back = emulated`); the s2test AVD has no front camera. Frames arrive and change, a capture is a JPEG of
    * the preview's size, Home closes the camera and coming back opens it again, and a camera that is not there says so.
    */
  private def previewSteps(
    activity: GalleryActivity,
    texts:    () => List[String],
    click:    String => Unit
  ): List[() => Unit] = {
    def demo = Gallery.currentPreview
    def preview = demo.map(_.preview).collect { case p: AndroidCameraPreview => p }
    def running = preview.exists(_.running.now)
    def frames = preview.map(_.testing.framesShown).getOrElse(0)
    def open = preview.map(_.testing.devicesOpen).getOrElse(-1)
    def sample(): Option[Array[Int]] =
      preview.flatMap(_.testing.textureView).flatMap(t => Option(t.getBitmap(32, 32))).map { b =>
        val px = new Array[Int](32 * 32)
        b.getPixels(px, 0, 32, 0, 0, 32, 32)
        px
      }
    var first: Option[Array[Int]] = None
    var framesBefore = 0
    var bytes: Option[Option[Array[Byte]]] = None
    var filesBefore = Set.empty[String]
    // The back camera opened from beside the preview, as another app would: Android gives it to whoever asks last. Our
    // own camera screen does that to it, and a user who backs out of that at once never stops this app (#184).
    var taken:        Option[android.hardware.camera2.CameraDevice] = None
    def takeCamera(): Unit = {
      val m = activity.getSystemService(classOf[android.hardware.camera2.CameraManager])
      m.openCamera(
        m.getCameraIdList
          .find(id =>
            m.getCameraCharacteristics(id)
              .get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
              .intValue == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK
          ).get,
        new android.hardware.camera2.CameraDevice.StateCallback {
          def onOpened(c:       android.hardware.camera2.CameraDevice): Unit = taken = Some(c)
          def onDisconnected(c: android.hardware.camera2.CameraDevice): Unit = c.close()
          def onError(
            c:     android.hardware.camera2.CameraDevice,
            error: Int
          ): Unit = c.close()
        },
        Handler(Looper.getMainLooper)
      )
    }
    // Every file under the app's cache, by name: a photo kept in memory adds none.
    def cached: Set[String] = {
      val all = java.nio.file.Files.walk(activity.getCacheDir.toPath)
      try all.toArray.map(_.toString).toSet
      finally all.close()
    }
    List(
      () => {
        // A TextureView gets its surface when it is drawn: bring the section on screen.
        preview.flatMap(_.testing.textureView).foreach { t =>
          val _ = t.requestRectangleOnScreen(android.graphics.Rect(0, 0, t.getWidth, t.getHeight), true)
        }
      },
      Await(15000, () => running && frames > 5),
      () => {
        check(
          "Preview: the Android host's preview is available and running, the back camera open",
          preview.exists(_.availability == Availability.Available) && running && open == 1,
          s"${preview.map(_.availability)}; running $running; devices open $open; ${texts().filter(_.startsWith("Preview"))}"
        )
        first = sample()
        framesBefore = frames
      },
      Await(1500, () => false),
      () => {
        val second = sample()
        val differ = (first, second) match {
          case (Some(a), Some(b)) => a.indices.count(i => a(i) != b(i))
          case _                  => -1
        }
        val distinct = second.map(_.distinct.length).getOrElse(0)
        check(
          "Preview: frames keep arriving, and the picture is not blank",
          frames > framesBefore && distinct > 8,
          s"frames $framesBefore then $frames; $distinct distinct colours in a 32x32 sample; $differ pixels changed in 1.5 s"
        )
        click("Take from the preview")
      },
      Await(10000, () => demo.exists(_.lastPhoto.now.isDefined)),
      () => {
        val photo = demo.flatMap(_.lastPhoto.now).flatten
        val bounds = photo.map { p =>
          val o = android.graphics.BitmapFactory.Options()
          o.inJustDecodeBounds = true
          val _ = android.graphics.BitmapFactory.decodeFile(p.toString, o)
          (o.outWidth, o.outHeight)
        }
        val size = preview
          .flatMap(_.testing.sizes).map(
            (
              _,
              j
            ) => (j.getWidth, j.getHeight)
          )
        check(
          "Preview: a capture is a JPEG in the app's cache, the size the preview runs at",
          photo.exists(p => p.startsWith(activity.getCacheDir.toPath) && java.nio.file.Files.size(p) > 1000) &&
            bounds.isDefined && size.exists(s => bounds.contains(s) || bounds.contains(s.swap)),
          s"$photo; decoded $bounds; preview/JPEG size $size"
        )
        filesBefore = cached
        preview.foreach(_.captureBytes(b => bytes = Some(b)))
      },
      Await(10000, () => bytes.isDefined),
      () => {
        val decoded = bytes.flatten.map(b => android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length))
        val added = cached -- filesBefore
        check(
          "Preview: a photo as bytes is a JPEG, and no file is left or made for it",
          decoded.exists(b => b != null && b.getWidth > 100) && added.isEmpty,
          s"${bytes.flatten.map(_.length)} bytes; decoded ${decoded
              .map(b => if b == null then "nothing" else s"${b.getWidth}x${b.getHeight}")}; files added: $added"
        )
        def sizes(all: (Int, Int)*) =
          all.toList.map(
            (
              w,
              h
            ) => android.util.Size(w, h)
          )
        val offered = sizes((4000, 3000), (4000, 2250), (3264, 2448), (3264, 1836), (1920, 1080), (1280, 720))
        val shown = sizes((1920, 1080), (1440, 1080), (1280, 720))
        def chosen(most: Long) = AndroidCameraPreview.sizesForTests.chooseSizes(shown, offered, most)
        check(
          "Preview: a photo may be larger than the preview, in its shape and within the most asked for",
          chosen(AndroidCameraPreview.PreviewPixels) == (
            android.util.Size(1920, 1080),
            android.util.Size(1920, 1080)
          ) &&
            chosen(8000000L) == (android.util.Size(1920, 1080), android.util.Size(3264, 1836)),
          s"${chosen(AndroidCameraPreview.PreviewPixels)}, ${chosen(8000000L)}"
        )
        drive("home")
      },
      Await(10000, () => AndroidLifecycle.state.now == AppState.Background && open == 0),
      () => {
        // Android also takes the camera from a background app, and destroys the texture with the stopped window: the
        // first reason is what shows the preview's own lifecycle closed it, before either.
        val reasons = preview.map(_.testing.stopReasons).getOrElse(Nil)
        check(
          "Preview: in the background the camera is closed, by the preview's own lifecycle first",
          !running && open == 0 && reasons.lastOption.contains("background"),
          s"running $running; devices open $open; stops $reasons"
        )
        framesBefore = frames
        drive("front")
      },
      Await(15000, () => running && frames > framesBefore + 5),
      () => {
        check(
          "Preview: back in front it opens the camera again, and frames arrive",
          running && open == 1 && frames > framesBefore,
          s"running $running; devices open $open; frames $framesBefore then $frames"
        )
        click("Flip the camera")
      },
      Await(5000, () => !running && open == 0),
      () => {
        check(
          "Preview: a camera the device does not have says so, and nothing runs",
          preview.exists(_.availability == Availability.Unavailable("no front camera")) && !running && open == 0 &&
            texts().exists(_.contains("unavailable (no front camera)")),
          s"${preview.map(_.availability)}; running $running; open $open; ${texts().filter(_.startsWith("Preview"))}"
        )
        click("Flip the camera")
      },
      Await(15000, () => running),
      () => {
        check(
          "Preview: flipping back opens the back camera again",
          running && open == 1,
          s"running $running; devices open $open"
        )
        takeCamera()
      },
      Await(10000, () => taken.isDefined && !running),
      () => {
        check(
          "Preview: a camera taken by someone else stops it",
          taken.isDefined && !running && preview.exists(_.testing.stopReasons.lastOption.contains("disconnected")),
          s"taken ${taken.isDefined}; running $running; stops ${preview.map(_.testing.stopReasons)}"
        )
        framesBefore = frames
        taken.foreach(_.close())
      },
      Await(10000, () => running && frames > framesBefore + 5),
      () =>
        check(
          "Preview: and given back, it starts again by itself",
          running && open == 1 && frames > framesBefore + 5,
          s"running $running; devices open $open; frames $framesBefore then $frames"
        )
    )
  }

  private def shareSteps(
    texts: () => List[String],
    click: String => Unit
  ): List[() => Unit] = {
    def received = ShareInbox.received
    List(
      () => {
        check(
          "the Android host provides share, available",
          texts().contains(ShareDemo.availabilityLabel(Availability.Available)),
          texts().filter(_.startsWith("Share")).toString
        )
        ShareInbox.received = None
        click("Share text")
        drive("share-pick")
      },
      Await(20000, () => received.isDefined),
      () => {
        check(
          "shared text reaches the app chosen in the share sheet",
          received.flatMap(_.text).contains(ShareDemo.text),
          received.toString
        )
        ShareInbox.received = None
        ThicketFileProvider.reads.synchronized(ThicketFileProvider.reads.clear())
        click("Share a file")
        drive("share-pick")
      },
      Await(20000, () => received.isDefined),
      () => {
        val file = received.flatMap(_.file)
        check(
          "a shared file reaches the chosen app through Thicket's provider: its name, type and bytes",
          file.contains((ShareDemo.fileName, "text/plain", ShareDemo.fileText.getBytes("UTF-8").toList)),
          s"$received; provider reads ${ThicketFileProvider.reads.synchronized(ThicketFileProvider.reads.toList)}"
        )
        // The inbox is inside the gallery, which reads its own provider without a grant: another app's read is what
        // shows the grant works. The share sheet (com.android.intentresolver) reads the file's name for its preview.
        val reads = ThicketFileProvider.reads.synchronized(ThicketFileProvider.reads.toList)
        check(
          "another app, the share sheet, read the file through the grant",
          reads.exists(r => !r.startsWith("dev.thicket.gallery:") && r.contains(ShareDemo.fileName)),
          reads.toString
        )
      }
    )
  }

}

/** What the camera checks look for in the MediaStore: entries Thicket created for a photo (`thicket-<time>.jpg`) and
  * did not delete.
  */
private object AndroidCameraChecks {

  def leftover(activity: GalleryActivity): List[String] = {
    val c = activity.getContentResolver.query(
      android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
      Array(android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
      null,
      null,
      null
    )
    try {
      val names = scala.collection.mutable.ListBuffer.empty[String]
      while c != null && c.moveToNext() do names += c.getString(0)
      names.toList.filter(n => n != null && n.startsWith("thicket-") && n.endsWith(".jpg"))
    } finally if c != null then c.close()
  }

  /** An entry like the ones `AndroidCamera` makes, as if a run had been killed before the camera answered. */
  def plantLeftover(activity: GalleryActivity): Unit = {
    val values = android.content.ContentValues()
    values.put(
      android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
      s"thicket-${System.currentTimeMillis()}.jpg"
    )
    values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
    val uri = activity.getContentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    val out = activity.getContentResolver.openOutputStream(uri)
    try out.write(Array[Byte](-1, -40, -1, -32))
    finally out.close()
  }

}
