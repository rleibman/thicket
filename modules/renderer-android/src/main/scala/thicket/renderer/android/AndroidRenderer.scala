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
import android.content.res.ColorStateList
import android.os.{Build, Handler, Looper}
import android.graphics.Typeface
import android.util.TypedValue
import android.view.{Gravity, View, ViewGroup, WindowInsets}
import android.app.AlertDialog
import android.content.DialogInterface
import android.text.{Editable, InputType, TextWatcher}
import android.widget.{
  AdapterView,
  ArrayAdapter,
  BaseAdapter,
  Button,
  CheckBox,
  CompoundButton,
  EditText,
  FrameLayout,
  GridLayout,
  HorizontalScrollView,
  ImageButton,
  ImageView,
  LinearLayout,
  PopupMenu,
  ProgressBar,
  RadioButton,
  RadioGroup,
  ScrollView,
  SeekBar,
  Spinner,
  Switch,
  TextView
}
import scala.collection.mutable
import thicket.core.Rgb
import thicket.renderer.*
import thicket.renderer.spi.*
import thicket.signals.ErrorSink

/** Android implementation of [[Renderer]], over `android.view.*`.
  *
  * Note the `_root_.android.R` references: this package is `thicket.renderer.android`, which shadows the platform's own
  * `android` package — the same trap `thicket.zio` had with `zio`, before it became `thicket.effect.zio`.
  *
  * Runs on the JVM: Scala compiles to bytecode, R8 dexes it, ART runs it (S2). Nothing here is Android-specific beyond
  * the widget calls — the reconciler above is the same code the GTK renderer drives.
  */
final private[thicket] class AndroidRenderer(context: Context) extends Renderer {

  type Handle = View

  private val SliderSteps = 1000

  // Every per-view table is made through these, which register it; `destroy` sweeps them all.
  // Keyed by View, an entry left behind keeps the View — and through it the Activity — alive
  // for the renderer's lifetime, and one was left behind in four tables before this (review
  // 2026-10-20, P3-1, P2-4). A dialog that is showing is dismissed explicitly first.
  private val perViewMaps = mutable.ArrayBuffer.empty[mutable.Map[? <: View, ?]]
  private val perViewSets = mutable.ArrayBuffer.empty[mutable.Set[View]]

  private def perView[K <: View, V]: mutable.Map[K, V] = {
    val m = mutable.Map.empty[K, V]
    perViewMaps += m
    m
  }

  private def perViewSet: mutable.Set[View] = {
    val s = mutable.Set.empty[View]
    perViewSets += s
    s
  }

  /** Entries across every per-view table. For the self-tests: it must come back down when widgets go. */
  def tableEntries: Int = perViewMaps.map(_.size).sum + perViewSets.map(_.size).sum

  private val kinds = perView[View, WidgetKind]

  /** True while the renderer writes a value in, so the widget's own change listener can tell an app-driven update from
    * a user edit. Without it, a signal bound to a text field loops: write -> listener -> signal -> write.
    */
  private val suppress = perViewSet

  /** A slider's app-facing bounds, kept per widget because `SeekBar` has none: it counts integer steps, and the
    * renderer converts.
    */
  private val ranges = perView[View, (Double, Double)]

  // An Alert's state, keyed by its placeholder handle. Held here rather than on the View
  // because the View is a stand-in: the real object is the Dialog, and it does not exist
  // until `present`.
  private val alertTitle = perView[View, String]
  private val alertMessage = perView[View, String]
  private val alertActions = perView[View, Seq[AlertAction]]
  private val alertDismiss = perView[View, () => Unit]
  private val alertShowing = perView[View, AlertDialog]
  private val sheetShowing = perView[View, AlertDialog]
  private val mainHandler = Handler(Looper.getMainLooper)

  /** Resolve a theme attribute, so colours and backgrounds come from the user's theme rather than from values we
    * invent. This is what makes dark mode work for free.
    */
  private def themeAttr(attr: Int): TypedValue = {
    val tv = TypedValue()
    context.getTheme.resolveAttribute(attr, tv, true)
    tv
  }

  private def argb(c: Rgb): Int =
    (0xff << 24) | (c.r << 16) | (c.g << 8) | c.b

  private def dp(v: Int): Int =
    (v * context.getResources.getDisplayMetrics.density).toInt

  def platform: String = "android"

  def create(
    kind:  WidgetKind,
    props: Seq[Prop]
  ): Handle = {
    val view: View = kind match {
      case WidgetKind.Column =>
        val l = LinearLayout(context)
        l.setOrientation(LinearLayout.VERTICAL)
        l
      case WidgetKind.Row =>
        RowView(context)
      case WidgetKind.Label     => TextView(context)
      case WidgetKind.Button    => Button(context)
      case WidgetKind.TextField => EditText(context)
      case WidgetKind.Checkbox  => CheckBox(context)
      // A CompoundButton exactly as CheckBox is, so Checked and OnCheckedChange need no
      // special case below: only the drawable differs, which is the whole point of Toggle
      // being a separate kind rather than a style flag.
      case WidgetKind.Toggle => Switch(context)

      // An Alert is presented, never attached (WidgetKind.presented), so this View exists
      // only to be a handle the renderer can key its dialog off. It is never added to any
      // parent and never drawn.
      case WidgetKind.Alert => View(context)

      // The sheet's content container. The Dialog that carries it is built in `present`.
      case WidgetKind.Sheet =>
        val l = LinearLayout(context)
        l.setOrientation(LinearLayout.VERTICAL)
        l

      case WidgetKind.SecureField =>
        val e = EditText(context)
        // The same EditText; only the input type differs. AppKit is the renderer that
        // needs a separate class, which is why this is a widget kind and not a prop.
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
        e

      case WidgetKind.TextArea => TextInputs.area(context)

      case WidgetKind.Slider => SeekBar(context)

      // FrameLayout is exactly the contract: children drawn in order, each at its own size
      // and placed by its gravity, the layout as large as the largest of them.
      case WidgetKind.ZStack => FrameLayout(context)
      // The framework's own one-of-a-few control. Android has no segmented control outside
      // Material Components (a dependency this project does not take), and a horizontal
      // RadioGroup is what the platform itself offers for "choose one, all visible": real
      // mutual exclusion, and TalkBack announces each as "radio button, 2 of 3".
      // A field that opens the platform's DatePickerDialog, which is how an Android form asks
      // for a date. Spinner-styled, so it reads as "tap to choose" rather than as a command;
      // the inline DatePicker widget is a whole calendar, and no form puts one in a row.
      // GridLayout auto-places children that carry no row/column spec, in child order, which
      // is the contract's flow: addView at an index is the whole of inserting a cell.
      case WidgetKind.Grid => GridLayout(context)

      case WidgetKind.WrapRow => WrapView(context)

      case WidgetKind.TabView => tabs.createTabView()
      case WidgetKind.Tab     => tabs.createTab()

      // A FrameLayout holding the view's own View; the view comes with Prop.View.
      case WidgetKind.Platform => platformViews.create()

      // An ImageButton on the borderless ripple: Android's icon button, as in a toolbar.
      case WidgetKind.IconButton =>
        val b = ImageButton(context)
        b.setBackgroundResource(themeAttr(_root_.android.R.attr.selectableItemBackgroundBorderless).resourceId)
        b

      case WidgetKind.DatePicker =>
        val b = Button(context, null, _root_.android.R.attr.spinnerStyle)
        b.setAllCaps(false)
        b

      case WidgetKind.SegmentedControl =>
        val g = RadioGroup(context)
        g.setOrientation(LinearLayout.HORIZONTAL)
        g

      // The same RadioGroup the segmented control is, in a column: Android's own radio buttons. Its props are the
      // segmented control's (`handle.isInstanceOf[RadioGroup]`).
      case WidgetKind.RadioGroup =>
        val g = RadioGroup(context)
        g.setOrientation(LinearLayout.VERTICAL)
        g

      // Android has no stepper (§12.2a): − / value / + from framework views.
      case WidgetKind.Stepper => StepperView(context)

      case WidgetKind.Picker =>
        val s = Spinner(context)
        // simple_spinner_dropdown_item, not simple_spinner_item: the latter is the *closed*
        // row's layout and renders the open list unreadably on a dark theme.
        s.setAdapter(
          new ArrayAdapter[String](
            context,
            _root_.android.R.layout.simple_spinner_dropdown_item,
            new java.util.ArrayList[String]()
          )
        )
        s

      case WidgetKind.Spacer =>
        // Its parent's own params, as a label gets: as wide as its Column. With a width of 0 instead, a Column inside a
        // Row had none either, because Android sizes one to children that fill it only when all of them do. And a
        // Space, not a View, which takes all the room it is offered.
        _root_.android.widget.Space(context)

      // The style is fixed at construction on Android — a horizontal bar and a circular
      // spinner are the same class with different styles, and the style cannot be changed
      // afterwards, which is why these are two widget kinds and not one with a prop.
      case WidgetKind.ProgressBar =>
        ProgressBar(context, null, _root_.android.R.attr.progressBarStyleHorizontal)

      case WidgetKind.ActivityIndicator =>
        val p = ProgressBar(context, null, _root_.android.R.attr.progressBarStyleLarge)
        p.setIndeterminate(true)
        p

      case WidgetKind.Scroll =>
        // The two directions are different classes on Android, which is why the contract
        // says the axis is read at create and never at update.
        val horizontal = props.exists {
          case Prop.Axis(Orientation.Horizontal) => true
          case _                                 => false
        }
        if horizontal then HorizontalScrollView(context) else ScrollView(context)
      case WidgetKind.Image   => ImageView(context)
      case WidgetKind.Divider =>
        val v = View(context)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)))
        v.setLayoutParams(lp)
        // `listDivider` is a *drawable* attribute, not a colour: reading `TypedValue.data`
        // as a colour silently yields an invisible line.
        v.setBackgroundResource(themeAttr(_root_.android.R.attr.listDivider).resourceId)
        v
    }
    kinds(view) = kind
    update(view, props)
    view
  }

  def update(
    handle: Handle,
    patch:  Seq[Prop]
  ): Unit =
    patch.foreach {
      case Prop.Text(v) if tabs.isTab(handle) => tabs.setTitle(handle, v)

      case Prop.Text(v) =>
        handle match {
          case e: EditText =>
            // Only write when it differs, or the caret jumps to the end on every keystroke
            // as the app writes back what the user just typed.
            if e.getText.toString != v then {
              suppress += handle
              e.setText(v)
              e.setSelection(v.length)
              suppress -= handle
            }
          case t: TextView => t.setText(v)
          // An Alert's title arrives as Prop.Text on its placeholder View.
          // Both presented kinds take their title as Prop.Text on the placeholder. This
          // read Alert only, so a Sheet's title silently went nowhere — invisible to the
          // self-tests, which never looked at it, and obvious the moment one was on screen.
          case _ if kinds.get(handle).exists(k => k == WidgetKind.Alert || k == WidgetKind.Sheet) =>
            alertTitle(handle) = v
          case _ => ()
        }

      case Prop.Placeholder(v) =>
        handle match {
          case e: EditText => e.setHint(v)
          case _ => ()
        }

      case Prop.OnTextChange(f) =>
        handle match {
          case e: EditText =>
            // One watcher per field: a re-applied handler replaces the last, where it used to
            // add a second and report every keystroke twice (review 2026-10-20, P2-24).
            watchers.remove(e).foreach(e.removeTextChangedListener)
            val watcher = new TextWatcher {
              def beforeTextChanged(
                s: CharSequence,
                a: Int,
                b: Int,
                c: Int
              ): Unit = ()
              def onTextChanged(
                s: CharSequence,
                a: Int,
                b: Int,
                c: Int
              ):                                 Unit = ()
              def afterTextChanged(s: Editable): Unit =
                if !suppress.contains(handle) then appCallback(f(s.toString))
            }
            watchers(e) = watcher
            e.addTextChangedListener(watcher)
          case _ => ()
        }

      case Prop.Input(input) =>
        handle match {
          case e: EditText => TextInputs.apply(e, input, kinds.getOrElse(e, WidgetKind.TextField))
          case _ => ()
        }

      case Prop.Lines(count) =>
        handle match {
          case e: EditText => e.setLines(count)
          case _ => ()
        }

      case Prop.OnSubmit(f) =>
        handle match {
          case e: EditText if !kinds.get(e).contains(WidgetKind.TextArea) => TextInputs.onSubmit(e)(appCallback(f()))
          case _ => ()
        }

      case Prop.OnFocusChange(f) =>
        handle match {
          case e: EditText =>
            e.setOnFocusChangeListener {
              (
                _:  View,
                on: Boolean
              ) =>
                appCallback(f(on))
            }
          case _ => ()
        }

      case Prop.Focused(on) =>
        handle match {
          case e: EditText => if on then TextInputs.focus(e) else TextInputs.unfocus(e)
          case _ => ()
        }

      case Prop.Checked(v) =>
        handle match {
          case c: CompoundButton =>
            if c.isChecked != v then {
              suppress += handle
              c.setChecked(v)
              suppress -= handle
            }
          case _ => ()
        }

      case Prop.OnCheckedChange(f) =>
        handle match {
          case c: CompoundButton =>
            c.setOnCheckedChangeListener {
              (
                _:       CompoundButton,
                checked: Boolean
              ) =>
                if !suppress.contains(handle) then appCallback(f(checked))
            }
          case _ => ()
        }

      case Prop.Style(role) =>
        handle match {
          case t: TextView =>
            val (sp, bold) = role match {
              case TextRole.Title   => (24f, true)
              case TextRole.Body    => (16f, false)
              case TextRole.Caption => (13f, false)
            }
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            t.setTypeface(null, if bold then Typeface.BOLD else Typeface.NORMAL)
          case _ => ()
        }

      case Prop.Grow(v) =>
        grows(handle) = v
        applyGrow(handle)

      case Prop.Tint(color) =>
        // `None` means "leave it to the platform", so the emphasis handling below keeps
        // using the theme attribute. Only an explicit override sets a literal colour.
        color.foreach { c =>
          handle match {
            // Disabled, it looks as the platform's own do, and so does its background.
            case b: Button   => b.setTextColor(whileEnabled(argb(c), disabledOf(b.getTextColors)))
            case t: TextView => t.setTextColor(argb(c))
            case _ => ()
          }
        }

      case Prop.Fill(color) =>
        color.foreach { c =>
          handle match {
            // Tinted, not replaced: the background is also the button's shape, its margin and its ripple.
            case b: Button =>
              val own = themeAttr(_root_.android.R.attr.colorButtonNormal)
              val disabled =
                if own.resourceId != 0 then disabledOf(context.getColorStateList(own.resourceId)) else own.data
              b.setBackgroundTintList(whileEnabled(argb(c), disabled))
            case v => v.setBackgroundColor(argb(c))
          }
        }

      case Prop.Picture(source) =>
        handle match {
          case iv: ImageView => pictures.set(iv, source)
          case _ => ()
        }

      case Prop.Fit(fit) =>
        handle match {
          case iv: ImageView =>
            iv.setScaleType(fit match {
              case ContentFit.Contain => ImageView.ScaleType.FIT_CENTER
              case ContentFit.Cover   => ImageView.ScaleType.CENTER_CROP
              case ContentFit.Fill    => ImageView.ScaleType.FIT_XY
            })
          case _ => ()
        }

      case Prop.TextEmphasis(level) =>
        handle match {
          case t: TextView =>
            val attr = level match {
              case Emphasis.Secondary => _root_.android.R.attr.textColorSecondary
              case Emphasis.Normal    => _root_.android.R.attr.textColorPrimary
            }
            val tv = themeAttr(attr)
            t.setTextColor(context.getResources.getColor(tv.resourceId, context.getTheme))
          case _ => ()
        }

      case Prop.Align(a) =>
        handle match {
          case t: TextView =>
            t.setGravity(a match {
              case Alignment.Start  => Gravity.START
              case Alignment.Center => Gravity.CENTER_HORIZONTAL
              case Alignment.End    => Gravity.END
            })
          case _ => ()
        }

      case Prop.OnTap(f) =>
        appTaps(handle) = f
        connectTap(handle)
        // Something tappable should look tappable: a container picks up the platform's
        // own ripple. Buttons already have theirs, and an ImageButton has the borderless one,
        // which this would replace with a bounded box.
        handle match {
          case _: Button      => ()
          case _: ImageButton => ()
          case v =>
            v.setBackgroundResource(themeAttr(_root_.android.R.attr.selectableItemBackground).resourceId)
        }

      // Android has no link button; a link is text in the theme's link colour, underlined,
      // that opens the URL — which is what Linkify makes of one inside a TextView. On a
      // Button that means dropping the button's raised background for the borderless ripple,
      // so it reads as a link rather than as a command. Anything else keeps its look.
      case Prop.OpenUrl(url) =>
        links(handle) = url
        connectTap(handle)
        handle match {
          case b: Button =>
            b.setBackgroundResource(themeAttr(_root_.android.R.attr.selectableItemBackground).resourceId)
            b.setAllCaps(false)
            b.setTextColor(context.getColorStateList(themeAttr(_root_.android.R.attr.textColorLink).resourceId))
            b.setPaintFlags(b.getPaintFlags | _root_.android.graphics.Paint.UNDERLINE_TEXT_FLAG)
          case v =>
            v.setBackgroundResource(themeAttr(_root_.android.R.attr.selectableItemBackground).resourceId)
        }

      case Prop.OnRefresh(f, title) =>
        handle match {
          case l: RefreshList => l.onRefresh(title)(() => appCallback(f()))
          case _ => ()
        }

      case Prop.Refreshing(on) =>
        handle match {
          case l: RefreshList => l.setRefreshing(on)
          case _ => ()
        }

      case Prop.Enabled(v) =>
        handle.setEnabled(v)
        // An ImageButton does not dim its own image when disabled; 38% is the platform's
        // disabled emphasis.
        handle match {
          case b: ImageButton => b.setImageAlpha(if v then 255 else 97)
          // Disabling a ViewGroup leaves its children on, and the buttons are what is pressed.
          case g: RadioGroup => enableOptions(g)
          case _ => ()
        }

      case Prop.Glyph(icon) if tabs.isTab(handle) => tabs.setIcon(handle, icon)

      case Prop.Glyph(icon) =>
        handle match {
          case b: ImageButton => b.setImageDrawable(iconDrawable(icon))
          case _ => ()
        }

      // A screen reader reads contentDescription; the tooltip is what a long press or a mouse
      // hover shows on API 26+.
      case Prop.AccessibleLabel(text) if text.isBlank =>
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)

      case Prop.AccessibleLabel(text) =>
        handle match {
          // On a field, a contentDescription is read instead of what was typed.
          case e: EditText => e.setAccessibilityDelegate(FieldName(text))
          case _ => handle.setContentDescription(text)
        }
        handle.setTooltipText(text)

      case Prop.Heading => if Build.VERSION.SDK_INT >= Build.VERSION_CODES.P then handle.setAccessibilityHeading(true)

      // Create-only: honouring a change would mean swapping ScrollView for
      // HorizontalScrollView under a live subtree. See Prop.Axis.
      case Prop.Axis(_) => ()

      // A SeekBar is integral, so the renderer owns the conversion — it is the only side
      // that knows its own resolution. 1000 steps rather than 100 so a fraction does not
      // quantise visibly on a wide control.
      case Prop.Step(by) =>
        handle match {
          case s: StepperView => s.setStep(by)
          case _ => ()
        }

      case Prop.Range(min, max) =>
        handle match {
          case s: StepperView => s.setRange(min, max)
          case s: SeekBar     =>
            ranges(s) = (min, max)
            s.setMax(SliderSteps)
          case _ => ()
        }

      case Prop.Value(v) =>
        handle match {
          case s: StepperView => if s.value != v then s.setValue(v)
          case s: SeekBar     =>
            val (min, max) = ranges.getOrElse(s, (0.0, 1.0))
            val span = if max - min == 0.0 then 1.0 else max - min
            val steps = (((v - min) / span) * SliderSteps).round.toInt
            val clamped = math.max(0, math.min(SliderSteps, steps))
            // Same rule as the text field: writing unconditionally fights the user's drag.
            if s.getProgress != clamped then {
              suppress += s
              s.setProgress(clamped)
              suppress -= s
            }
          case _ => ()
        }

      case Prop.View(view) => platformViews.setView(handle, view)

      case Prop.SafeArea(edges) =>
        // The framework's version of what the demo's Activity used to do by hand (docs/05
        // F-02). targetSdk 35+ forces edge-to-edge, so without this a screen draws behind
        // the status bar and its first row is simply invisible.
        safeAreas += handle
        if Build.VERSION.SDK_INT >= Build.VERSION_CODES.R then {
          handle.setOnApplyWindowInsetsListener {
            (
              v:      View,
              insets: WindowInsets
            ) =>
              val bars = insets.getInsets(WindowInsets.Type.systemBars())
              // Leading/Trailing, not left/right: under an RTL locale the leading edge is the
              // right-hand one, and `getLayoutDirection` is how Android says which.
              val rtl = v.getLayoutDirection == View.LAYOUT_DIRECTION_RTL
              val leading = if rtl then Edge.Trailing else Edge.Leading
              val trailing = if rtl then Edge.Leading else Edge.Trailing
              // On top of the app's own padding, which it used to replace (review 2026-10-20,
              // P1-18): `Column(padding = 16).safeArea()` lost its 16 on every edge.
              val base = basePadding.getOrElse(v, 0)
              v.setPadding(
                base + (if edges.contains(leading) then bars.left else 0),
                base + (if edges.contains(Edge.Top) then bars.top else 0),
                base + (if edges.contains(trailing) then bars.right else 0),
                base + (if edges.contains(Edge.Bottom) then bars.bottom else 0)
              )
              insets
          }
          // `requestApplyInsets()` on a DETACHED view is a no-op, and a prop is applied
          // before the reconciler inserts the view — so asking here achieved nothing and the
          // listener never fired at all. The window's insets had already been dispatched by
          // the time this view existed, and nothing dispatches them again.
          //
          // So ask once the view is actually in the hierarchy. Measured: without this the
          // listener is never called, which the self-test's inset check is what caught.
          if handle.isAttachedToWindow then askForInsets(handle)
          else
            handle.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener {

              def onViewAttachedToWindow(v: View): Unit = askForInsets(v)

              def onViewDetachedFromWindow(v: View): Unit = ()

            })
        }

      case Prop.DateValue(date) =>
        dates(handle) = date
        handle match {
          case b: Button => b.setText(formatDate(date))
          case _ => ()
        }

      case Prop.OnDateChange(f) =>
        dateChanged(handle) = f
        handle.setOnClickListener((_: View) => openDateDialog(handle))

      case Prop.Selected(index) if tabs.isTabView(handle) => tabs.select(handle, index)
      case Prop.OnSelect(f) if tabs.isTabView(handle)     => tabs.onSelect(handle, f)

      case Prop.Options(values) if handle.isInstanceOf[RadioGroup] =>
        val g = handle.asInstanceOf[RadioGroup]
        suppress += handle
        g.removeAllViews()
        values.foreach { label =>
          val b = RadioButton(context)
          // A RadioGroup tracks its choice by view id, so each segment needs a real one.
          b.setId(View.generateViewId())
          b.setText(label)
          g.addView(b)
        }
        enableOptions(g)
        suppress -= handle
        // The index survives a change of options, as on GTK.
        selectSegment(g, segmentIndex.getOrElse(g, -1))

      case Prop.Selected(index) if handle.isInstanceOf[RadioGroup] =>
        selectSegment(handle.asInstanceOf[RadioGroup], index)

      case Prop.OnSelect(f) if handle.isInstanceOf[RadioGroup] =>
        val g = handle.asInstanceOf[RadioGroup]
        g.setOnCheckedChangeListener {
          (
            group:     RadioGroup,
            checkedId: Int
          ) =>
            // -1 is clearCheck(), which only the app does.
            if checkedId != -1 && !suppress.contains(group) then {
              val i = group.indexOfChild(group.findViewById[View](checkedId))
              segmentIndex(group) = i
              appCallback(f(i))
            }
        }

      case Prop.Options(values) =>
        handle match {
          case s: Spinner =>
            spinnerOptions(s) = values
            renderSpinner(s)
          case _ => ()
        }

      case Prop.Selected(index) =>
        handle match {
          case s: Spinner =>
            spinnerWanted(s) = index
            renderSpinner(s)
          case _ => ()
        }

      case Prop.StackAlignment(h, v) =>
        handle match {
          case f: FrameLayout =>
            stackGravity(f) = gravity(h, v)
            var i = 0
            while i < f.getChildCount do {
              placeInStack(f, f.getChildAt(i))
              i += 1
            }
          case _ => ()
        }

      case Prop.OnSelect(f) =>
        handle match {
          case s: Spinner =>
            s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener {

              def onItemSelected(
                parent:   AdapterView[?],
                view:     View,
                position: Int,
                id:       Long
              ): Unit = {
                // Spinner reports selections *later*, from a layout pass, so a flag set around
                // the app's own write is long cleared by then: every app write came back as a
                // user choice, and Selected(-1) became 0 at the first layout (review
                // 2026-10-20, P1-11). So what is reported is compared with what the app
                // asked for instead, and only a difference is the user's.
                val index = position - spinnerOffset(s)
                if index >= 0 && index != spinnerWanted.getOrElse(s, -1) then {
                  spinnerWanted(s) = index
                  appCallback(f(index))
                }
              }

              def onNothingSelected(parent: AdapterView[?]): Unit = ()

            })
          case _ => ()
        }

      case Prop.OnValueChange(f) =>
        handle match {
          case s: StepperView => s.setOnValueChange(v => appCallback(f(v)))
          case s: SeekBar     =>
            s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener {
              def onProgressChanged(
                bar:      SeekBar,
                progress: Int,
                fromUser: Boolean
              ): Unit = {
                if !suppress.contains(bar) then {
                  val (min, max) = ranges.getOrElse(bar, (0.0, 1.0))
                  appCallback(f(min + (progress.toDouble / SliderSteps) * (max - min)))
                }
              }
              def onStartTrackingTouch(bar: SeekBar): Unit = ()
              def onStopTrackingTouch(bar:  SeekBar): Unit = ()
            })
          case _ => ()
        }

      case Prop.Message(v) => alertMessage(handle) = v

      case Prop.OnDismiss(f) => alertDismiss(handle) = f

      case Prop.Actions(as) => alertActions(handle) = as

      case Prop.ContextMenu(items) if items.isEmpty =>
        handle.setOnLongClickListener(null)
        handle.setLongClickable(false)

      case Prop.ContextMenu(items) =>
        // Long press, which is Android's gesture for this — not right-click, which the
        // desktop renderers use. The app says "this widget has a menu" and each platform
        // decides how it is summoned.
        handle.setOnLongClickListener { (v: View) =>
          val menu = PopupMenu(context, v)
          items.zipWithIndex.foreach {
            (
              item,
              i
            ) =>
              val mi = menu.getMenu.add(_root_.android.view.Menu.NONE, i, i, item.label)
              mi.setEnabled(item.enabled)
          }
          // `_root_.` because this file's own package is `thicket.renderer.android`, so a bare
          // `android.view` resolves to the wrong thing — the same trap as `_root_.android.R`.
          menu.setOnMenuItemClickListener { (mi: _root_.android.view.MenuItem) =>
            items.lift(mi.getItemId) match {
              case Some(item) => appCallback(item.onSelect()); true
              case None       => false
            }
          }
          menu.show()
          true
        }

      case Prop.Progress(value) =>
        handle match {
          case p: ProgressBar =>
            value match {
              case Some(f) =>
                p.setIndeterminate(false)
                // Android's ProgressBar is integral; 0-1000 rather than 0-100 so a
                // fraction does not quantise visibly on a wide bar.
                p.setMax(1000)
                p.setProgress((math.max(0.0, math.min(1.0, f)) * 1000).toInt)
              case None => p.setIndeterminate(true)
            }
          case _ => ()
        }

      case Prop.Padding(v) =>
        val p = dp(v)
        basePadding(handle) = p
        // With a safe area, the insets listener owns the padding: it adds the insets to this.
        if safeAreas.contains(handle) then askForInsets(handle)
        else handle.setPadding(p, p, p, p)

      case Prop.Spacing(v) =>
        handle match {
          case l: LinearLayout =>
            spacing(l) = dp(v)
            applySpacing(l)
          case g: GridLayout =>
            gridSpacing(g) = dp(v)
            applyGridSpacing(g)
          case w: WrapView => w.spacing = dp(v)
          case _ => ()
        }

      case Prop.Columns(count) =>
        handle match {
          case g: GridLayout =>
            g.setColumnCount(count)
            applyGridSpacing(g)
          case _ => ()
        }
    }

  private val spacing = perView[LinearLayout, Int]

  private val gridSpacing = perView[GridLayout, Int]

  /** GridLayout has no spacing either, so the gap is a margin on each cell that is not first in its row or column.
    * Which cells those are depends on every index, so it is recomputed whenever the children change, as for
    * LinearLayout.
    */
  private def applyGridSpacing(
    g:    GridLayout,
    from: Int = 0
  ): Unit = {
    val gap = gridSpacing.getOrElse(g, 0)
    val columns = math.max(1, g.getColumnCount)
    var i = from max 0
    while i < g.getChildCount do {
      val child = g.getChildAt(i)
      child.getLayoutParams match {
        case lp: GridLayout.LayoutParams =>
          val start = if i % columns == 0 then 0 else gap
          val top = if i / columns == 0 then 0 else gap
          // Only a change is written: every write is a requestLayout.
          if lp.getMarginStart != start || lp.topMargin != top then {
            lp.setMarginStart(start)
            lp.topMargin = top
            child.setLayoutParams(lp)
          }
        case _ => ()
      }
      i += 1
    }
  }

  /** `LinearLayout` has no spacing property, so gaps are child margins. They have to be recomputed whenever the
    * children change, because "which child is first" changes.
    */
  /** Children `from` until `until`, or all of them.
    *
    * A child's leading gap depends only on whether it is first, so inserting at `i` changes children `i` and `i + 1` at
    * most, and removing at `i` changes only the child that moves into `i`. Recomputing every child on every change —
    * and writing its params, which is a requestLayout each — made mounting a list O(n²) (review 2026-10-20, P2-7).
    */
  private def applySpacing(
    l:     LinearLayout,
    from:  Int = 0,
    until: Int = Int.MaxValue
  ): Unit = {
    val gap = spacing.getOrElse(l, 0)
    val horizontal = l.getOrientation == LinearLayout.HORIZONTAL
    var i = from max 0
    val end = until min l.getChildCount
    while i < end do {
      val child = l.getChildAt(i)
      val lead = if i == 0 then 0 else gap
      child.getLayoutParams match {
        case p: LinearLayout.LayoutParams =>
          val current = if horizontal then p.getMarginStart else p.topMargin
          if current != lead then {
            if horizontal then p.setMarginStart(lead) else p.topMargin = lead
            child.setLayoutParams(p)
          }
        case _ =>
          val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
          if horizontal then p.setMarginStart(lead) else p.topMargin = lead
          child.setLayoutParams(p)
      }
      i += 1
    }
  }

  private val dates = perView[View, CalendarDate]
  private val dateChanged = perView[View, CalendarDate => Unit]

  /** The user's medium date format, at UTC: a [[CalendarDate]] is a day, and formatting midnight UTC in any other zone
    * would show the day before for everyone west of Greenwich.
    */
  private def formatDate(date: CalendarDate): String = {
    val f = _root_.android.text.format.DateFormat.getMediumDateFormat(context)
    f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"))
    f.format(java.util.Date(date.toEpochDay.toLong * 86400000L))
  }

  private def openDateDialog(field: View): Unit = {
    val d = dates.getOrElse(field, CalendarDate(2000, 1, 1))
    // Android's month counts from 0; the contract's from 1.
    val dialog = _root_.android.app.DatePickerDialog(
      context,
      (
        _:   _root_.android.widget.DatePicker,
        y:   Int,
        m:   Int,
        day: Int
      ) => {
        val chosen = CalendarDate(y, m + 1, day)
        dates(field) = chosen
        field match {
          case b: Button => b.setText(formatDate(chosen))
          case _ => ()
        }
        appCallback(dateChanged.get(field).foreach(_(chosen)))
      },
      d.year,
      d.month - 1,
      d.day
    )
    dialog.setOnDismissListener((_: DialogInterface) => AndroidRenderer.dateDialog = None)
    AndroidRenderer.dateDialog = Some(dialog)
    dialog.show()
  }

  private val disabledState = Array(-_root_.android.R.attr.state_enabled)

  private def disabledOf(colours: ColorStateList): Int =
    colours.getColorForState(disabledState, colours.getDefaultColor)

  private def whileEnabled(
    colour:   Int,
    disabled: Int
  ): ColorStateList = ColorStateList(Array(disabledState, Array.empty[Int]), Array(disabled, colour))

  /** A theme colour attribute as a colour, whether the theme gives it as a resource or a literal. */
  private def colourAttr(attr: Int): Int = {
    val tv = themeAttr(attr)
    if tv.resourceId != 0 then context.getColorStateList(tv.resourceId).getDefaultColor else tv.data
  }

  /** TabView and Tab, kept in their own class; see `AndroidTabs`. */
  lazy private val tabs = AndroidTabs(context, dp, colourAttr, iconDrawable, [V] => () => perView[View, V])

  private val platformViews = AndroidPlatformViews(context, perView)

  /** A curated icon from the bundled Material Symbols artwork, in the theme's control colour; a platform icon from the
    * app's own drawables, by name.
    */
  private def iconDrawable(icon: Icon): _root_.android.graphics.drawable.Drawable =
    MaterialSymbols.pathFor(icon) match {
      case Some(d) =>
        IconDrawable(d, dp(24), colourAttr(_root_.android.R.attr.colorControlNormal))
      case None =>
        val name = icon match {
          case Icon.Platform(_, _, android) => android
          case other                        => other.toString
        }
        val id = context.getResources.getIdentifier(name, "drawable", context.getPackageName)
        if id == 0 then throw IllegalArgumentException(s"no drawable named '$name' in ${context.getPackageName}")
        context.getDrawable(id)
    }

  private def enableOptions(g: RadioGroup): Unit =
    (0 until g.getChildCount).foreach(i => g.getChildAt(i).setEnabled(g.isEnabled))

  /** Each segmented control's chosen index, kept here because its RadioButtons are rebuilt when the options change. */
  private val segmentIndex = perView[RadioGroup, Int]

  private def selectSegment(
    g:     RadioGroup,
    index: Int
  ): Unit = {
    segmentIndex(g) = index
    // check() and clearCheck() both call the listener; an app's own write is not a choice.
    suppress += g
    if index >= 0 && index < g.getChildCount then g.check(g.getChildAt(index).getId) else g.clearCheck()
    suppress -= g
  }

  /** What a tap on each view does: the app's own handler and, separately, the URL it opens. A view has one click
    * listener, so keeping them apart and dispatching both is what stops `.link(url)` on a tappable row from replacing
    * the tap, or the tap the link.
    */
  private val appTaps = perView[View, () => Unit]
  private val links = perView[View, String]

  /** Setting a listener replaces the previous one, so repeated updates cannot stack handlers — the same property the
    * GTK renderer gets from one connected signal.
    */
  private def connectTap(handle: View): Unit =
    handle.setOnClickListener { (_: View) =>
      appCallback {
        appTaps.get(handle).foreach(_())
        links.get(handle).foreach(url => AndroidRenderer.urlOpener(context, url))
      }
    }

  /** Widgets that set Grow, either way; their own padding; which of them carry a safe area. */
  private val grows = perView[View, Boolean]
  private val basePadding = perView[View, Int]
  private val safeAreas = perViewSet

  /** The insets last given to the pages, for a view among them; `None` for one in a window of its own, such as a
    * Sheet's. Set by [[ThicketActivity]].
    */
  private[android] var pageInsets: View => Option[WindowInsets] = _ => None

  /** Have a safe area told its insets.
    *
    * `requestApplyInsets` alone is not enough below a title bar: the platform's `ActionBarOverlayLayout` passes insets
    * on to the content only when they differ from the last ones. So a page pushed later, or a view shown later, asked
    * and was never answered, and was drawn under the bar.
    */
  private def askForInsets(v: View): Unit =
    pageInsets(v) match {
      case Some(insets) => v.dispatchApplyWindowInsets(insets)
      case None         => v.requestApplyInsets()
    }

  /** Grow is "along the parent's main axis", so it waits for a parent. It used to be applied at create time, always as
    * `width = 0`: a grown child of a *vertical* Column was zero pixels wide, and the ZStack and Grid guards tested a
    * parent that did not exist yet (review 2026-10-20, P1-4). A ZStack has no main axis and a Grid two, and both keep
    * their own params, so there it is ignored.
    */
  private def applyGrow(child: View): Unit =
    grows.get(child).foreach { on =>
      child.getParent match {
        case l: LinearLayout if !isZStack(l) =>
          val horizontal = l.getOrientation == LinearLayout.HORIZONTAL
          val lp = child.getLayoutParams match {
            case p: LinearLayout.LayoutParams => p
            case _ =>
              LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
          }
          lp.weight = if on then 1f else 0f
          val main = if on then 0 else ViewGroup.LayoutParams.WRAP_CONTENT
          if horizontal then lp.width = main else lp.height = main
          child.setLayoutParams(lp)
        case _ => ()
      }
    }

  /** A Spinner's options, the selection the app last asked for, and whether a blank placeholder leads the list.
    *
    * Android cannot show "nothing selected" — INVALID_POSITION is a read value, not something to set — so while the
    * selection is -1 a blank entry leads the list and is the one shown, as GTK's drop-down shows an empty button and
    * Apple's a blank title (D13). It goes as soon as the user, or the app, picks a real one.
    */
  private val watchers = perView[EditText, TextWatcher]
  private val pictures = Pictures(context)

  private val spinnerOptions = perView[Spinner, Seq[String]]
  private val spinnerWanted = perView[Spinner, Int]
  private def spinnerOffset(s: Spinner):      Int = if spinnerPlaceholder(s) then 1 else 0
  private def spinnerPlaceholder(s: Spinner): Boolean = {
    val i = spinnerWanted.getOrElse(s, -1)
    i < 0 || i >= spinnerOptions.getOrElse(s, Nil).length
  }

  private def renderSpinner(s: Spinner): Unit = {
    val shown = (if spinnerPlaceholder(s) then Seq("") else Nil) ++ spinnerOptions.getOrElse(s, Nil)
    val a = s.getAdapter.asInstanceOf[ArrayAdapter[String]]
    if (0 until a.getCount).map(a.getItem) != shown then {
      a.clear()
      shown.foreach(a.add)
      a.notifyDataSetChanged()
    }
    val position = spinnerWanted.getOrElse(s, -1) max -1
    val target = if spinnerPlaceholder(s) then 0 else position
    if s.getSelectedItemPosition != target then s.setSelection(target, false)
  }

  /** Each ZStack's gravity, so a child inserted later is placed like the ones already there. */
  private val stackGravity = perView[FrameLayout, Int]

  /** Asked of `kinds`, not of the class: a ScrollView is a FrameLayout too, and so is the navigation container. */
  private def isZStack(v: View): Boolean = kinds.get(v).contains(WidgetKind.ZStack)

  private def gravity(
    h: Alignment,
    v: Alignment
  ): Int = {
    // START and END rather than LEFT and RIGHT, so a right-to-left locale mirrors it.
    val x = h match {
      case Alignment.Start  => Gravity.START
      case Alignment.Center => Gravity.CENTER_HORIZONTAL
      case Alignment.End    => Gravity.END
    }
    val y = v match {
      case Alignment.Start  => Gravity.TOP
      case Alignment.Center => Gravity.CENTER_VERTICAL
      case Alignment.End    => Gravity.BOTTOM
    }
    x | y
  }

  /** A FrameLayout places each child by that child's own `gravity`, so the stack's alignment is written onto each. */
  private def placeInStack(
    stack: FrameLayout,
    child: View
  ): Unit =
    stackGravity.get(stack).foreach { g =>
      // addView has already converted whatever the child carried into FrameLayout's own
      // params, keeping its size and margins; only the gravity is ours to set.
      val lp = child.getLayoutParams.asInstanceOf[FrameLayout.LayoutParams]
      lp.gravity = g
      child.setLayoutParams(lp)
    }

  def insertAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit = {
    if tabs.isTabView(parent) then {
      tabs.insertAfter(parent, child.asInstanceOf[FrameLayout], after)
      return
    }
    if kinds.get(parent).contains(WidgetKind.Tab) then {
      tabs.setContent(parent.asInstanceOf[FrameLayout], child)
      return
    }
    if kinds.get(parent).contains(WidgetKind.Scroll) then {
      // A scroll view holds one child, so "insert" is "set". Typed as ViewGroup, not
      // ScrollView: a horizontal Scroll is a HorizontalScrollView and the two share no
      // subclass below FrameLayout.
      val sv = parent.asInstanceOf[ViewGroup]
      sv.removeAllViews()
      sv.addView(child)
      return
    }
    val vg = parent.asInstanceOf[ViewGroup]
    // `indexOfChild` is a linear scan, and mounting a list is n appends, so checking the
    // tail first is the difference between O(n) and O(n^2).
    val count = vg.getChildCount
    val index = after match {
      case None                                                  => 0
      case Some(a) if count > 0 && vg.getChildAt(count - 1) == a => count
      case Some(a)                                               => vg.indexOfChild(a) + 1
    }
    // A view that carries no params of its own is given the parent's defaults, and
    // FrameLayout's are MATCH_PARENT both ways where LinearLayout's are WRAP_CONTENT — so
    // without this every plain child of a ZStack is stretched to fill it. The self-test
    // caught it as a spinner measuring exactly the size of the picture it sat on.
    if isZStack(vg) && child.getLayoutParams == null then
      child.setLayoutParams(
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
      )
    // Index order is drawing order in a FrameLayout, so placing the child by its preceding
    // sibling is also what puts it at the right depth.
    vg.addView(child, index)
    applyGrow(child)
    vg match {
      case g: GridLayout                 => applyGridSpacing(g, from = index)
      case l: LinearLayout               => applySpacing(l, from = index, until = index + 2)
      case f: FrameLayout if isZStack(f) => placeInStack(f, child)
      case _ => ()
    }
  }

  /** A tab reorders in place. The contract's default — remove, then insert — took the tab away first, so the user was
    * moved off it and the app told of a selection change that never happened (review 2026-10-20, P1-12).
    * `AndroidTabs.insertAfter` already places a tab that is in the view, keeping the user on theirs.
    */
  override def moveAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit =
    if tabs.isTabView(parent) then tabs.insertAfter(parent, child.asInstanceOf[FrameLayout], after)
    else {
      removeChild(parent, child)
      insertAfter(parent, child, after)
    }

  def removeChild(
    parent: Handle,
    child:  Handle
  ): Unit = {
    if tabs.isTabView(parent) then {
      tabs.remove(parent, child)
      return
    }
    val vg = parent.asInstanceOf[ViewGroup]
    val index = vg.indexOfChild(child)
    vg.removeView(child)
    vg match {
      case g: GridLayout   => applyGridSpacing(g, from = index)
      case l: LinearLayout => applySpacing(l, from = index, until = index + 1)
      case _ => ()
    }
  }

  def destroy(handle: Handle): Unit = {
    // A Tab is in its TabView's content area and has an item in its bar; both go.
    tabs.destroy(handle)
    // A Platform view's own release runs while it is still in the layout.
    platformViews.destroy(handle)
    // Removing the focused view takes its focus: a field that is going away does not report that.
    handle.setOnFocusChangeListener(null)
    handle.getParent match {
      // A LazyColumn's row: the ListView owns its children and recycles them, and refuses
      // removeView outright — so disposing a list page used to throw from here (found by the
      // gallery's Android self-test, popping its big list). The row is released, not detached.
      case _:  _root_.android.widget.AdapterView[?] => ()
      case vg: ViewGroup                            =>
        val index = vg.indexOfChild(handle)
        vg.removeView(handle)
        vg match {
          case g: GridLayout   => applyGridSpacing(g, from = index)
          case l: LinearLayout => applySpacing(l, from = index, until = index + 1)
          case _ => ()
        }
      case _ => ()
    }
    // AdapterView (the LazyColumn's ListView) refuses setOnClickListener even to clear it, and
    // never had one set.
    handle match {
      case _: _root_.android.widget.AdapterView[?] => ()
      case v => v.setOnClickListener(null)
    }
    alertShowing.get(handle).foreach(_.dismiss())
    sheetShowing.get(handle).foreach(_.dismiss())
    handle match {
      case e:  EditText  => watchers.get(e).foreach(e.removeTextChangedListener)
      case iv: ImageView => pictures.forget(iv)
      case _ => ()
    }
    // Everything else keyed by this view, in every table.
    perViewMaps.foreach(_.asInstanceOf[mutable.Map[View, ?]].remove(handle))
    perViewSets.foreach(_ -= handle)
  }

  /** `ListView` materialises only the rows on screen and recycles the rest, which is the whole point of `LazyColumn`.
    * It is the platform's own widget — no AndroidX dependency.
    */
  override def supportsVirtualRows: Boolean = true

  /** Uses the platform `android.app.AlertDialog`, not AndroidX's.
    *
    * The class carries a deprecation flag in android-36's bytecode, though scalac does not warn on it. Taking the
    * AndroidX dependency to get the undeprecated one would add a library this renderer otherwise does not need, for a
    * dialog the platform still draws correctly — and the reason this APK is 165 KB is that it depends on nothing.
    * Revisit if it is ever actually removed rather than merely discouraged.
    */
  override def present(handle: View): Unit =
    if kinds.get(handle).contains(WidgetKind.Sheet) then presentSheet(handle)
    else presentAlert(handle)

  /** Built on `AlertDialog.Builder().setView(...)`, not a plain `Dialog`.
    *
    * A plain `Dialog` reserves a title band under the current themes and then draws nothing in it — a blank strip above
    * the content, whether or not `setTitle` is called, before or after `setContentView`. `AlertDialog` renders the
    * title properly and handles the content's padding and insets, and taking a custom view is what its `setView` is
    * for. It is the Android idiom for a modal with your own content; the plain `Dialog` is the lower-level thing
    * underneath it.
    */
  private def presentSheet(handle: View): Unit = {
    val b = AlertDialog.Builder(context)
    alertTitle.get(handle).filter(_.nonEmpty).foreach(b.setTitle)
    b.setView(handle)
    // Back gesture and tapping outside, which is what OnDismiss means. Not fired by
    // `dismiss()`, so an app-initiated take-down stays distinguishable.
    alertDismiss.get(handle).foreach(f => b.setOnCancelListener((_: DialogInterface) => appCallback(f())))
    val d = b.create()
    sheetShowing(handle) = d
    d.show()
  }

  private def presentAlert(handle: View): Unit = {
    val b = AlertDialog.Builder(context)
    alertTitle.get(handle).foreach(b.setTitle)
    alertMessage.get(handle).filter(_.nonEmpty).foreach(b.setMessage)

    // Android has three button *slots*, not a list, and their on-screen order is fixed by
    // the platform rather than by the order given. So the roles decide the slot: cancel
    // goes to NEGATIVE, the first non-cancel to POSITIVE, and a third to NEUTRAL. An app
    // that assumed its own order would be wrong here and right everywhere else.
    val actions = alertActions.getOrElse(handle, Nil)
    val cancel = actions.find(_.cancel)
    val rest = actions.filterNot(_.cancel)

    def listener(a: AlertAction): DialogInterface.OnClickListener =
      (
        _: DialogInterface,
        _: Int
      ) => appCallback(a.onSelect())

    rest.headOption.foreach(a => b.setPositiveButton(a.label, listener(a)))
    cancel.foreach(a => b.setNegativeButton(a.label, listener(a)))
    rest.drop(1).headOption.foreach(a => b.setNeutralButton(a.label, listener(a)))

    // Dismissal without a choice: back gesture or a tap outside. `setOnCancelListener`
    // fires for exactly those and not for a button, which is the distinction Prop.OnDismiss
    // exists to preserve.
    alertDismiss.get(handle).foreach(f => b.setOnCancelListener((_: DialogInterface) => appCallback(f())))

    val d = b.create()
    alertShowing(handle) = d
    d.show()
  }

  override def dismiss(handle: View): Unit = {
    alertShowing.remove(handle).foreach(_.dismiss())
    sheetShowing.remove(handle).foreach { d =>
      d.dismiss()
      // setContentView parented this view inside the dialog's window. Detach it, or the
      // reconciler's destroy runs against a view the dialog still owns.
      handle.getParent match {
        case g: ViewGroup => g.removeView(handle)
        case _ => ()
      }
    }
  }

  override def createVirtualList(source: RowSource[View]): View = {
    val list = RefreshList(context, place => source.sections.at(place).fold(_ => Nil, source.actions))

    // Rows and headings are one list of places here.
    def sections = source.sections

    val adapter = new BaseAdapter {
      def getCount:          Int = sections.placeCount
      def getItem(i:   Int): Object = Integer.valueOf(i)
      def getItemId(i: Int): Long = i.toLong

      override def getView(
        position:    Int,
        convertView: View,
        parent:      ViewGroup
      ): View =
        ErrorSink.catching(View(context))(sections.at(position) match {
          // Handing `convertView` back to the framework is what turns a scroll into a few
          // property writes: it re-binds that row's signal rather than building widgets.
          case Right(row) =>
            val view = source.bind(row, Option(convertView))
            list.offerActions(view)
            view
          case Left(title) =>
            val heading = convertView match {
              case t: TextView => t
              case _ => listHeading()
            }
            heading.setText(title)
            heading
        })

      // ListView keeps the two kinds apart when it recycles, so a row is never handed a
      // heading's view to re-bind.
      override def getViewTypeCount:        Int = 2
      override def getItemViewType(i: Int): Int = if sections.at(i).isLeft then 1 else 0
      // A heading is not a row: the list draws no divider beside it, and does not press it.
      override def areAllItemsEnabled: Boolean = !sections.nonEmpty
      override def isEnabled(i: Int):  Boolean = sections.at(i).isRight
    }

    list.setAdapter(adapter)
    // The platform draws its own dividers here, so rows need not supply them.
    source.onInvalidate { () =>
      list.swipe.close()
      adapter.notifyDataSetChanged()
    }
    list
  }

  /** A list's section heading, in the platform's own style for one. */
  private def listHeading(): TextView = {
    val t = TextView(context, null, _root_.android.R.attr.listSeparatorTextViewStyle)
    // The style writes in capitals and starts further in than the rows; the text is the app's, and lines up with them.
    t.setAllCaps(false)
    t.setPaddingRelative(0, t.getPaddingTop, t.getPaddingEnd, t.getPaddingBottom)
    // A screen reader can then jump from heading to heading.
    if Build.VERSION.SDK_INT >= Build.VERSION_CODES.P then t.setAccessibilityHeading(true)
    t
  }

  /** Every call into app code from a listener goes through here: an exception escaping an Android listener kills the
    * process, so it is reported to `ErrorSink` instead (review 2026-10-20, P0-3).
    */
  inline private def appCallback(inline body: Unit): Unit = ErrorSink.catching(())(body)

  def runOnUiThread(f: () => Unit): Unit =
    if Looper.myLooper eq Looper.getMainLooper then appCallback(f())
    else {
      val _ = mainHandler.post(() => appCallback(f()))
    }

}

private[thicket] object AndroidRenderer {

  /** The date dialog on screen, if any. A dialog is not in any view tree, so this is the only way a self-test can find
    * the one a field opened and choose a date in it — which is the user's own path, through the platform's buttons. Set
    * when one is shown, cleared when it is dismissed; nothing else should touch it.
    */
  @volatile var dateDialog: Option[_root_.android.app.DatePickerDialog] = None

  /** How a link is opened: an `ACTION_VIEW` intent, which goes to the default browser for `https:` and to whatever app
    * claims the scheme otherwise.
    *
    * Replaceable for one reason: a self-test that clicks a link must not leave the app for a browser half-way through.
    * Nothing else should touch it.
    */
  @volatile var urlOpener: (Context, String) => Unit = {
    (
      context,
      url
    ) =>
      val intent = _root_.android.content.Intent(
        _root_.android.content.Intent.ACTION_VIEW,
        _root_.android.net.Uri.parse(url)
      )
      // Started from a View's context, which need not be an Activity; without NEW_TASK that
      // throws rather than opening anything.
      if !context.isInstanceOf[_root_.android.app.Activity] then
        intent.addFlags(_root_.android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
      try context.startActivity(intent)
      catch {
        // Nothing installed handles the scheme. There is nothing the app could do about it,
        // so it is logged rather than thrown into a click handler.
        case _: _root_.android.content.ActivityNotFoundException =>
          val _ = _root_.android.util.Log.w("thicket", s"no app opens $url")
      }
  }

}
