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

package thicket.renderer.gtk

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import scala.collection.mutable
import thicket.core.Rgb
import thicket.renderer.*
import thicket.renderer.spi.*
import sn.gnome.gdk4.internal.{GdkDisplay, GdkModifierType}
import sn.gnome.gtk4.internal.*
import sn.gnome.gobject.internal.*
import sn.gnome.glib.internal.{GDestroyNotify, g_free, gchar, gpointer}
import sn.gnome.glib.internal.{GSourceFunc, g_idle_add}
import sn.gnome.gio.internal.{GAsyncReadyCallback, GCancellable, g_cancellable_cancel, g_cancellable_new}
import sn.gnome.gio.internal.{GListModel, GListStore, g_list_model_get_item, g_list_model_get_n_items}
import sn.gnome.gio.internal.{g_list_store_append, g_list_store_new, g_list_store_splice}

/** GTK4 implementation of [[Renderer]]. */
final private[thicket] class GtkRenderer extends Renderer {

  type Handle = Ptr[GtkWidget]

  // Every per-handle table is made through these, which register it; `destroy` then sweeps
  // all of them. They used to be thirty separate maps each released by hand in `destroy`,
  // and four reviewers found five leaks of that one shape — a table someone forgot (review
  // 2026-10-20, P3-1). Entries that hold a native resource or a callback id are still
  // released explicitly in `destroy`, before the sweep; plain data needs nothing.
  private val perHandleMaps = mutable.ArrayBuffer.empty[mutable.Map[Ptr[GtkWidget], ?]]
  private val perHandleSets = mutable.ArrayBuffer.empty[mutable.Set[Ptr[GtkWidget]]]

  private def perHandle[V]: mutable.Map[Ptr[GtkWidget], V] = {
    val m = mutable.Map.empty[Ptr[GtkWidget], V]
    perHandleMaps += m
    m
  }

  private def perHandleSet: mutable.Set[Ptr[GtkWidget]] = {
    val s = mutable.Set.empty[Ptr[GtkWidget]]
    perHandleSets += s
    s
  }

  /** Entries across every per-handle table. For the self-tests: it must come back down when widgets go. */
  def tableEntries: Int = perHandleMaps.map(_.size).sum + perHandleSets.map(_.size).sum + textAreas.size + pictures.size

  private val kinds = perHandle[WidgetKind]
  private val tapIds = perHandle[Long]
  private val editIds = perHandle[Long]
  private val toggleIds = perHandle[Long]
  private val selectIds = perHandle[Long]
  private val valueIds = perHandle[Long]
  private val submitIds = perHandle[Long]

  /** The app's focus handler, and the ids of the two signals that reach it. */
  private val focusIds = perHandle[(Long, Long)]

  /** The "map" handler of a field that was asked to take the focus before it was on screen. */
  private val focusOnMap = perHandle[Long]
  private val wantsFocus = perHandleSet
  private val textAreas = new TextAreas
  private val pictures = new Pictures

  // An Alert's state, keyed by its placeholder handle. The GtkAlertDialog itself does not
  // exist until `present`, because GtkAlertDialog is a GObject and cannot be a Handle.
  private val alertTitle = perHandle[String]
  private val alertDetail = perHandle[String]
  private val alertActions = perHandle[Seq[AlertAction]]
  private val alertDismiss = perHandle[() => Unit]

  /** The cancellable behind a showing alert. Cancelling it is the only way GTK offers to take one down without the user
    * choosing, so `dismiss` needs it — and it also tells the response callback apart from a user dismissal, since both
    * arrive as index -1.
    */
  private val alertCancel = perHandle[Ptr[GCancellable]]

  /** The modal window carrying a showing sheet, and the close-request callback id. */
  private val sheetWindow = perHandle[Ptr[GtkWindow]]
  private val sheetCloseId = perHandle[Long]

  /** A widget's context-menu popover and the callback ids behind its items, so `destroy` can unparent the popover and
    * release them rather than leaking one per menu.
    */
  private val menuPopover = perHandle[Ptr[GtkWidget]]
  private val menuIds = perHandle[mutable.ArrayBuffer[Long]]
  private val menuGesture = perHandle[Ptr[GtkEventController]]

  /** True while the renderer is writing a value into a widget, so the widget's own change signal can tell an app-driven
    * update from a user edit and stay silent for the former. Without this, binding a signal to a text field is an
    * infinite loop.
    */
  private val suppress = perHandleSet

  /** Children attached through a *setter* rather than through a container's child list.
    *
    * `gtk_scrolled_window_set_child` wraps its child in an internal `GtkViewport`, and the scrolled window keeps its
    * own pointer to it. Detaching that child with the generic `gtk_widget_unparent` — which is what its *actual*
    * parent, the viewport, would want — leaves the scrolled window's pointer dangling, and disposing it then unparents
    * freed memory: `gtk_widget_unparent: assertion 'GTK_IS_WIDGET (widget)' failed`.
    *
    * The rule this encodes: **a widget attached through a setter must be detached through that setter.**
    */
  private val setterParent = perHandle[Ptr[GtkWidget]]

  /** The colours an app gave a widget; `None` leaves that one to the user's GTK theme. */
  final private case class Colours(
    fill: Option[Rgb] = None,
    text: Option[Rgb] = None
  ) {

    /** The text colour for the children is a *separate flat rule*, so a button's own `GtkLabel` gets it: GTK4's parser
      * has no `&` selector, and given a nested rule it warns and drops the rest of the block (#30).
      */
    def css(cls: String): String = {
      val colour = text.fold("")(c => s"color: ${hex(c)};")
      val background = fill.fold("")(c => s"background-image: none; background-color: ${hex(c)};")
      s".$cls { $background $colour }" + (if colour.isEmpty then "" else s" .$cls > * { $colour }")
    }

  }

  /** GTK has no per-widget colour setter, so colours become a small stylesheet for a generated class. The widgets with
    * the same colours share it. One that the app gave none has no class either, and keeps following the user's theme.
    */
  final private class ColourSheet(
    val cls:      String,
    val provider: Ptr[GtkCssProvider]
  ) {

    var users = 0

  }

  private val colourSheets = mutable.Map.empty[Colours, ColourSheet]
  private val coloursAsked = perHandle[Colours]
  private val coloursShown = perHandle[Colours]
  private var nextCssClass = 0

  private def askColours(handle: Ptr[GtkWidget])(change: Colours => Colours): Unit = {
    val asked = change(coloursAsked.getOrElse(handle, Colours()))
    if asked == Colours() then { val _ = coloursAsked.remove(handle) }
    else coloursAsked(handle) = asked
  }

  /** Give the widget the sheet for the colours asked of it. After a whole patch, not for each prop: a button's fill and
    * text colour are two props, and the sheet for the first alone would be made only to be thrown away.
    */
  private def showColours(handle: Ptr[GtkWidget]): Unit = {
    val asked = coloursAsked.get(handle)
    val shown = coloursShown.get(handle)
    if asked != shown then {
      asked.foreach { c =>
        val sheet = colourSheets.getOrElseUpdate(c, newColourSheet(c, gtk_widget_get_display(handle)))
        sheet.users += 1
        coloursShown(handle) = c
        Zone(gtk_widget_add_css_class(handle, toCString(sheet.cls)))
      }
      shown.foreach { c =>
        Zone(gtk_widget_remove_css_class(handle, toCString(colourSheets(c).cls)))
        leaveColourSheet(c, gtk_widget_get_display(handle))
      }
      if asked.isEmpty then { val _ = coloursShown.remove(handle) }
    }
  }

  private def newColourSheet(
    colours: Colours,
    display: Ptr[GdkDisplay]
  ): ColourSheet = {
    nextCssClass += 1
    val sheet = ColourSheet(s"sui-$nextCssClass", gtk_css_provider_new())
    gtk_style_context_add_provider_for_display(
      display,
      sheet.provider.asInstanceOf[Ptr[GtkStyleProvider]],
      600.toUInt.asInstanceOf[sn.gnome.glib.internal.guint] // above the theme, below user CSS
    )
    Handles.cssProvidersLive.incrementAndGet()
    // A stylesheet this renderer generates is always a bug if it does not parse, and GTK's own response is a stderr
    // warning nobody reads.
    Handles.connect(sheet.provider, "parsing-error", Handles.cssParsingErrorPtr, 0L)
    Zone(gtk_css_provider_load_from_string(sheet.provider, toCString(colours.css(sheet.cls))))
    sheet
  }

  /** The last widget to leave takes the sheet off the display: left there, GTK would match it on every restyle. */
  private def leaveColourSheet(
    colours: Colours,
    display: Ptr[GdkDisplay]
  ): Unit =
    colourSheets.get(colours).foreach { sheet =>
      sheet.users -= 1
      if sheet.users == 0 then {
        colourSheets.remove(colours)
        gtk_style_context_remove_provider_for_display(display, sheet.provider.asInstanceOf[Ptr[GtkStyleProvider]])
        g_object_unref(sheet.provider.asInstanceOf[gpointer])
        Handles.cssProvidersLive.decrementAndGet()
      }
    }

  /** The stylesheet a widget's colours came to, if it has any. For the self-tests. */
  def colourSheetOf(handle: Ptr[GtkWidget]): Option[String] =
    coloursShown.get(handle).flatMap(colourSheets.get).map { sheet =>
      val css = gtk_css_provider_to_string(sheet.provider)
      val text = fromCString(css.asInstanceOf[CString])
      g_free(css.asInstanceOf[gpointer])
      text
    }

  /** Widgets with `Grow(true)`, and the padding each asked for. */
  // Only widgets that set Grow, either way: one that never mentioned it keeps whatever expand
  // flags it was created with (a LazyColumn's scroller fills its column by default).
  private val grows = perHandle[Boolean]

  /** The selection the app last asked a drop-down for, put back when its options are replaced. */
  private val pickerWanted = perHandle[Int]
  private val ownPadding = perHandle[Int]

  /** Indeterminate progress bars whose pulse timer is running. Leaving the set stops the timer. */
  private val pulsing = perHandleSet

  /** Grow is "along the parent's main axis", so it can only be applied once the widget has a parent. It used to be
    * `hexpand` and nothing else, so a `Spacer()` in a Column — or a grown list — did not grow at all (review
    * 2026-10-20, P1-4). Expanding on the cross axis instead would propagate up and stretch the parent the wrong way.
    */
  private def applyGrow(handle: Ptr[GtkWidget]): Unit =
    grows.get(handle).foreach { on =>
      val parent = gtk_widget_get_parent(handle)
      if parent != null && kinds.get(parent).exists(isLinear) then {
        val vertical = gtk_orientable_get_orientation(parent.asInstanceOf[Ptr[GtkOrientable]]) ==
          GtkOrientation.GTK_ORIENTATION_VERTICAL
        gtk_widget_set_vexpand(handle, Handles.gbool(on && vertical))
        gtk_widget_set_hexpand(handle, Handles.gbool(on && !vertical))
      } else if !on then {
        gtk_widget_set_vexpand(handle, Handles.gbool(false))
        gtk_widget_set_hexpand(handle, Handles.gbool(false))
      }
    }

  private def isLinear(k: WidgetKind): Boolean = k == WidgetKind.Column || k == WidgetKind.Row

  private def scrollChildOf(scroll: Ptr[GtkWidget]): Option[Ptr[GtkWidget]] =
    setterParent.collectFirst { case (child, p) if p == scroll => child }

  /** A widget's margins: its own padding, plus its scroller's when it is a scroller's content. */
  private def applyMargins(handle: Ptr[GtkWidget]): Unit = {
    val dp = ownPadding.getOrElse(handle, 0) + setterParent.get(handle).flatMap(ownPadding.get).getOrElse(0)
    gtk_widget_set_margin_top(handle, dp)
    gtk_widget_set_margin_bottom(handle, dp)
    gtk_widget_set_margin_start(handle, dp)
    gtk_widget_set_margin_end(handle, dp)
  }

  def platform: String = "gtk4"

  private def isSwitch(handle: Handle): Boolean =
    kinds.get(handle).contains(WidgetKind.Toggle)

  /** Both text kinds are a `GtkEntry` underneath, so everything but construction is shared. */
  private def isEntryKind(handle: Handle): Boolean =
    kinds.get(handle).exists(k => k == WidgetKind.TextField || k == WidgetKind.SecureField)

  def create(
    kind:  WidgetKind,
    props: Seq[Prop]
  ): Handle = {
    val w = Zone {
      kind match {
        case WidgetKind.Column    => gtk_box_new(GtkOrientation.GTK_ORIENTATION_VERTICAL, 0)
        case WidgetKind.Row       => gtk_box_new(GtkOrientation.GTK_ORIENTATION_HORIZONTAL, 0)
        case WidgetKind.Label     => gtk_label_new(toCString(""))
        case WidgetKind.Button    => gtk_button_new_with_label(toCString(""))
        case WidgetKind.TextField => gtk_entry_new()

        // The same GtkEntry, with the characters hidden. GTK needs no separate class here
        // — AppKit does, which is why SecureField is a widget kind rather than a prop.
        case WidgetKind.SecureField =>
          val e = gtk_entry_new()
          gtk_entry_set_visibility(e.asInstanceOf[Ptr[GtkEntry]], Handles.gbool(false))
          e

        case WidgetKind.TextArea => textAreas.create()

        // Range is sent as a prop immediately afterwards; these are placeholder bounds so
        // the widget exists in a valid state. The step is a hundredth of the default
        // range, which is what a keyboard arrow moves.
        case WidgetKind.Slider =>
          gtk_scale_new_with_range(GtkOrientation.GTK_ORIENTATION_HORIZONTAL, 0.0, 1.0, 0.01)
        case WidgetKind.Checkbox => gtk_check_button_new()

        // A GtkOverlay with no main child. Its main child is the one widget that sizes the
        // overlay, and a ZStack has no such child — it is as large as the largest of them —
        // so every child is an overlay with `measure` set, which is GTK's own way of saying
        // "count this one when sizing".
        case WidgetKind.ZStack => gtk_overlay_new()
        // A row of grouped GtkToggleButtons in a box with the `linked` class: the segmented
        // control GNOME apps drew before AdwToggleGroup, and still the one any GTK 4 has.
        // Not AdwToggleGroup: the pinned bindings predate it, and linking its symbols would
        // stop every thicket GTK app starting on libadwaita < 1.7 (Ubuntu 24.04 ships 1.5).
        // GNOME's date field: a menu button showing the date, whose popover holds a
        // GtkCalendar. GTK has no compact date picker of its own, and an inline calendar is
        // not what a form puts in a row.
        // Cells are placed by position, and re-placed whenever the children change; see
        // `placeGridCells`.
        case WidgetKind.Grid => gtk_grid_new()

        case WidgetKind.WrapRow => WrapLayout.create()

        // A GtkButton showing an icon name, which is exactly what GTK's own icon buttons are;
        // the name is set by Prop.Glyph.
        case WidgetKind.IconButton => gtk_button_new()

        case WidgetKind.TabView => tabs.createTabView()
        case WidgetKind.Tab     => tabs.createTab()

        // A box holding the view's own widget; the widget comes with Prop.View.
        case WidgetKind.Platform => platformViews.create()

        // GtkCheckButtons in a column, grouped: GTK's radio buttons. Built and grouped with the options, as the
        // segmented control's toggle buttons are (`setSegments`).
        case WidgetKind.RadioGroup => gtk_box_new(GtkOrientation.GTK_ORIENTATION_VERTICAL, 4)

        // GNOME's stepper: a number entry with − and + beside it. Range, step and value arrive as props.
        case WidgetKind.Stepper =>
          val sb = gtk_spin_button_new_with_range(0.0, 100.0, 1.0)
          gtk_spin_button_set_numeric(sb.asInstanceOf[Ptr[GtkSpinButton]], Handles.gbool(true))
          sb

        case WidgetKind.DatePicker =>
          val button = gtk_menu_button_new()
          val calendar = gtk_calendar_new()
          val popover = gtk_popover_new()
          gtk_popover_set_child(popover.asInstanceOf[Ptr[GtkPopover]], calendar)
          gtk_menu_button_set_popover(button.asInstanceOf[Ptr[GtkMenuButton]], popover)
          calendars(button) = calendar
          button
        case WidgetKind.SegmentedControl =>
          val box = gtk_box_new(GtkOrientation.GTK_ORIENTATION_HORIZONTAL, 0)
          gtk_widget_add_css_class(box, toCString("linked"))
          box
        case WidgetKind.Picker =>
          // A GtkStringList model rather than gtk_drop_down_new_from_strings: the options are
          // a prop and can change, and a model can be refilled in place where a
          // NULL-terminated array has to be rebuilt and re-handed every time.
          val model = gtk_string_list_new(null)
          gtk_drop_down_new(model.asInstanceOf[Ptr[sn.gnome.gio.internal.GListModel]], null)
        case WidgetKind.Scroll =>
          val sw = gtk_scrolled_window_new()
          // Policy is the whole of the axis on GTK: a scrolled window scrolls both ways
          // by default, and NEVER on the cross axis is what makes it give its natural
          // size there instead of shrinking to nothing.
          val horizontal = props.exists {
            case Prop.Axis(Orientation.Horizontal) => true
            case _                                 => false
          }
          if horizontal then
            gtk_scrolled_window_set_policy(
              sw.asInstanceOf[Ptr[GtkScrolledWindow]],
              GtkPolicyType.GTK_POLICY_AUTOMATIC,
              GtkPolicyType.GTK_POLICY_NEVER
            )
          else
            gtk_scrolled_window_set_policy(
              sw.asInstanceOf[Ptr[GtkScrolledWindow]],
              GtkPolicyType.GTK_POLICY_NEVER,
              GtkPolicyType.GTK_POLICY_AUTOMATIC
            )
          sw
        case WidgetKind.Divider =>
          gtk_separator_new(GtkOrientation.GTK_ORIENTATION_HORIZONTAL)
        case WidgetKind.Image  => gtk_picture_new()
        case WidgetKind.Toggle => gtk_switch_new()

        // An empty box, not a label: a zero-length label still asks for a line's height,
        // which makes a Spacer in a Row quietly taller than the row needs to be.
        case WidgetKind.Spacer => gtk_box_new(GtkOrientation.GTK_ORIENTATION_HORIZONTAL, 0)

        // A placeholder widget, never shown: an Alert is presented (WidgetKind.presented)
        // and GtkAlertDialog is a GObject rather than a GtkWidget, so it cannot be a
        // handle. The dialog itself is built in `present`.
        // The sheet's *content* container. The modal window that carries it does not
        // exist until `present`, the same split Alert uses.
        case WidgetKind.Sheet => ownedPlaceholder()

        case WidgetKind.Alert => ownedPlaceholder()

        case WidgetKind.ProgressBar => gtk_progress_bar_new()

        case WidgetKind.ActivityIndicator =>
          val s = gtk_spinner_new()
          // GtkSpinner does not spin until it is told to, and it spins for as long as it
          // exists — which is the contract: `Show(loading)` is what stops it.
          gtk_spinner_start(s.asInstanceOf[Ptr[GtkSpinner]])
          s
      }
    }
    kinds(w) = kind
    update(w, props)
    w
  }

  def update(
    handle: Handle,
    patch:  Seq[Prop]
  ): Unit = {
    applyProps(handle, patch)
    showColours(handle)
  }

  private def applyProps(
    handle: Handle,
    patch:  Seq[Prop]
  ): Unit =
    patch.foreach {
      case Prop.Text(v) =>
        Zone {
          kinds.get(handle) match {
            case Some(WidgetKind.Label) =>
              gtk_label_set_text(handle.asInstanceOf[Ptr[GtkLabel]], toCString(v))
            case Some(WidgetKind.Button) =>
              gtk_button_set_label(handle.asInstanceOf[Ptr[GtkButton]], toCString(v))
            case Some(WidgetKind.Checkbox) =>
              gtk_check_button_set_label(handle.asInstanceOf[Ptr[GtkCheckButton]], toCString(v))
            case Some(WidgetKind.Tab) => tabs.setTitle(handle, v)
            // An Alert's title arrives as Prop.Text on its placeholder handle.
            case Some(WidgetKind.Alert) | Some(WidgetKind.Sheet)           => alertTitle(handle) = v
            case Some(WidgetKind.TextField) | Some(WidgetKind.SecureField) =>
              // Only write when the value actually differs. Setting the text unconditionally
              // would move the caret to the end on every keystroke, because the app writes
              // back what the user just typed.
              val editable = handle.asInstanceOf[Ptr[GtkEditable]]
              val current = gtk_editable_get_text(editable)
              val existing = if current == null then "" else fromCString(current)
              if existing != v then {
                suppress += handle
                gtk_editable_set_text(editable, toCString(v))
                suppress -= handle
              }
            case Some(WidgetKind.TextArea) =>
              if textAreas.text(handle) != v then {
                suppress += handle
                textAreas.setText(handle, v)
                suppress -= handle
              }
            case _ => ()
          }
        }

      case Prop.Placeholder(v) =>
        if isEntryKind(handle) then
          Zone(gtk_entry_set_placeholder_text(handle.asInstanceOf[Ptr[GtkEntry]], toCString(v)))
        else if textAreas.has(handle) then textAreas.setPlaceholder(handle, v)
        // Its name too, until an AccessibleLabel, which always comes later, gives it another.
        if v.nonEmpty then Accessible.setName(focusTarget(handle), v)

      case Prop.Lines(count) => if textAreas.has(handle) then textAreas.setLines(handle, count)

      case Prop.OnTextChange(f) =>
        editIds.get(handle) match {
          case Some(id) => Handles.replaceValued(id, s => f(s))
          case None     =>
            val id = Handles.registerValued(s => f(s))
            editIds(handle) = id
            Handles.bindTextSource(id, () => readText(handle), () => suppress.contains(handle))
            val source = if textAreas.has(handle) then textAreas.buffer(handle) else handle
            Handles.connect(source, "changed", Handles.changedPtr, id)
        }

      case Prop.Input(input) if isEntryKind(handle) || textAreas.has(handle) => applyInput(handle, input)
      case Prop.Input(_)                                                     => ()

      case Prop.OnSubmit(f) =>
        submitIds.get(handle) match {
          case Some(id)                    => Handles.replace(id, f)
          case None if isEntryKind(handle) =>
            val id = Handles.register(f)
            submitIds(handle) = id
            Handles.connect(handle, "activate", Handles.clickedPtr, id)
          case None => ()
        }

      case Prop.OnFocusChange(f) =>
        focusIds.get(handle) match {
          case Some((got, lost)) =>
            Handles.replace(got, () => f(true))
            Handles.replace(lost, () => f(false))
          case None =>
            // A controller, not `notify::has-focus`: the focus is on the GtkText inside a GtkEntry, never on the entry.
            // The widget owns the controller, as it does its gestures.
            val controller = gtk_event_controller_focus_new()
            val got = Handles.register(() => f(true))
            val lost = Handles.register(() => f(false))
            focusIds(handle) = (got, lost)
            Handles.connect(controller, "enter", Handles.clickedPtr, got)
            Handles.connect(controller, "leave", Handles.clickedPtr, lost)
            gtk_widget_add_controller(handle, controller)
        }

      case Prop.Focused(true) =>
        if gtk_widget_get_mapped(handle).asInstanceOf[CInt] != 0 then {
          val _ = gtk_widget_grab_focus(focusTarget(handle))
        } else {
          wantsFocus += handle
          if !focusOnMap.contains(handle) then {
            val id = Handles.register { () =>
              if wantsFocus.contains(handle) then {
                wantsFocus -= handle
                val _ = gtk_widget_grab_focus(focusTarget(handle))
              }
            }
            focusOnMap(handle) = id
            Handles.connect(handle, "map", Handles.clickedPtr, id)
          }
        }

      case Prop.Focused(false) =>
        wantsFocus -= handle
        if holdsFocus(handle) then gtk_root_set_focus(gtk_widget_get_root(handle), null)

      case Prop.Checked(v) =>
        if isSwitch(handle) then {
          val sw = handle.asInstanceOf[Ptr[GtkSwitch]]
          val active = gtk_switch_get_active(sw).asInstanceOf[CInt] != 0
          if active != v then {
            suppress += handle
            gtk_switch_set_active(sw, Handles.gbool(v))
            suppress -= handle
          }
        } else if kinds.get(handle).contains(WidgetKind.Checkbox) then {
          val button = handle.asInstanceOf[Ptr[GtkCheckButton]]
          val active = gtk_check_button_get_active(button).asInstanceOf[CInt] != 0
          if active != v then {
            suppress += handle
            gtk_check_button_set_active(button, Handles.gbool(v))
            suppress -= handle
          }
        }

      case Prop.OnCheckedChange(f) =>
        toggleIds.get(handle) match {
          case Some(id) => Handles.replaceValued(id, s => f(s == "true"))
          case None     =>
            val id = Handles.registerValued(s => f(s == "true"))
            toggleIds(handle) = id
            val sw = isSwitch(handle)
            Handles.bindTextSource(
              id,
              () =>
                if sw then gtk_switch_get_active(handle.asInstanceOf[Ptr[GtkSwitch]]).asInstanceOf[CInt] != 0
                else
                  gtk_check_button_get_active(handle.asInstanceOf[Ptr[GtkCheckButton]])
                    .asInstanceOf[CInt] != 0
              ,
              () => suppress.contains(handle)
            )
            // A check button emits "toggled"; a switch has no such signal and reports
            // through GObject's property notification instead, which carries an extra
            // GParamSpec argument and so needs the 3-argument trampoline.
            if sw then Handles.connect(handle, "notify::active", Handles.notifiedPtr, id)
            else Handles.connect(handle, "toggled", Handles.changedPtr, id)
        }

      case Prop.View(view) => platformViews.setView(handle, view)

      case Prop.SafeArea(_) =>
        // Nothing to do, and that is the correct answer rather than a gap. GTK4 has no
        // safe-area concept because a desktop window has no notch, no status bar over it and
        // no home indicator: its safe area *is* the whole window, so the right inset is zero.
        // Contrast a control GTK genuinely lacks, where the honest options are to imitate it
        // or to decline — see §12.2a.
        ()

      case Prop.DateValue(date) => showDate(handle, date)

      case Prop.OnDateChange(f) =>
        dateChanged(handle) = f
        if !dateIds.contains(handle) then
          calendars.get(handle).foreach { calendar =>
            val id = Handles.register(() => dateChosen(handle, calendar))
            dateIds(handle) = id
            Zone {
              // (GtkCalendar*, gpointer), the same shape as "clicked".
              Handles.connect(calendar, "day-selected", Handles.clickedPtr, id)
            }
          }

      case Prop.Selected(index) if tabs.isTabView(handle) => tabs.select(handle, index)
      case Prop.OnSelect(f) if tabs.isTabView(handle)     => tabs.onSelect(handle, f)

      case Prop.Options(values) if isSegmented(handle) => setSegments(handle, values)
      case Prop.Selected(index) if isSegmented(handle) => selectSegment(handle, index)
      case Prop.OnSelect(f) if isSegmented(handle)     => segmentChosen(handle) = f

      case Prop.Options(values) =>
        // Refill the model in place. GtkStringList has no "clear", so splice removes the old
        // range and inserts the new one in a single step; a remove-all-then-append loop
        // would emit a change per item and make the drop-down flicker.
        val model = gtk_drop_down_get_model(handle.asInstanceOf[Ptr[GtkDropDown]])
        val list = model.asInstanceOf[Ptr[GtkStringList]]
        val existing = toInt(sn.gnome.gio.internal.g_list_model_get_n_items(model))
        //
        // Suppressed, and the app's selection put back afterwards. On GTK 4.14 (Ubuntu 24.04,
        // CI) replacing the items with nothing selected makes the drop-down select item 0 by
        // itself and report it through notify::selected as if the user had chosen it (review
        // 2026-10-20, P1-10). GTK 4.22 on the Linux box does not — which is why this was first measured
        // as unnecessary; the gallery's swap check caught it on CI's GTK (4.14.5).
        suppress += handle
        Zone {
          // NULL-terminated, which is what splice wants for "the strings to insert".
          val arr = alloc[CString]((values.length + 1).toUInt)
          values.zipWithIndex.foreach {
            (
              s,
              i
            ) => arr(i) = toCString(s)
          }
          arr(values.length) = null
          gtk_string_list_splice(list, toGuint(0), toGuint(existing), arr)
        }
        val wanted = pickerWanted.getOrElse(handle, -1)
        gtk_drop_down_set_selected(
          handle.asInstanceOf[Ptr[GtkDropDown]],
          if wanted < 0 || wanted >= values.length then toGuint(-1) else toGuint(wanted)
        )
        suppress -= handle

      case Prop.Selected(index) =>
        // GTK_INVALID_LIST_POSITION for "nothing selected", which is unsigned -1 rather than
        // a negative index: handing it a raw -1 would select item 4294967295 and crash.
        val pos = if index < 0 then toGuint(-1) else toGuint(index)
        val dd = handle.asInstanceOf[Ptr[GtkDropDown]]
        pickerWanted(handle) = index
        // Guarded like the switch and the check button: writing the selection fires
        // notify::selected, which would report the app's own write back to it as a user
        // choice and, with a Var behind it, loop.
        if toInt(gtk_drop_down_get_selected(dd)) != index then {
          suppress += handle
          gtk_drop_down_set_selected(dd, pos)
          suppress -= handle
        }

      case Prop.StackAlignment(h, v) =>
        stackAlignment(handle) = (gtkAlign(h), gtkAlign(v))
        var c = gtk_widget_get_first_child(handle)
        while c != null do {
          alignInStack(handle, c)
          c = gtk_widget_get_next_sibling(c)
        }

      case Prop.OnSelect(f) =>
        selectIds.get(handle) match {
          case Some(id) => Handles.replaceValued(id, s => f(s.toInt))
          case None     =>
            val id = Handles.registerValued(s => f(s.toInt))
            selectIds(handle) = id
            Handles.bindTextSource(
              id,
              () => toInt(gtk_drop_down_get_selected(handle.asInstanceOf[Ptr[GtkDropDown]])),
              () => suppress.contains(handle)
            )
            Zone {
              // Like GtkSwitch, a drop-down reports through GObject property notification
              // rather than a signal of its own, so this needs the 3-argument trampoline.
              Handles.connect(handle, "notify::selected", Handles.notifiedPtr, id)
            }
        }

      case Prop.Range(min, max) if isStepper(handle) =>
        suppress += handle
        gtk_spin_button_set_range(handle.asInstanceOf[Ptr[GtkSpinButton]], min, max)
        suppress -= handle

      case Prop.Step(by) =>
        if isStepper(handle) then {
          val sb = handle.asInstanceOf[Ptr[GtkSpinButton]]
          gtk_spin_button_set_increments(sb, by, by * 10)
          gtk_spin_button_set_digits(sb, toGuint(Steps.digits(by)))
        }

      case Prop.Value(v) if isStepper(handle) =>
        val sb = handle.asInstanceOf[Ptr[GtkSpinButton]]
        // As for the slider: a write of the value the user just made would fight them.
        if gtk_spin_button_get_value(sb) != v then {
          suppress += handle
          gtk_spin_button_set_value(sb, v)
          suppress -= handle
        }

      case Prop.OnValueChange(f) if isStepper(handle) =>
        valueIds.get(handle) match {
          case Some(id) => Handles.replaceValued(id, s => f(s.toDouble))
          case None     =>
            val id = Handles.registerValued(s => f(s.toDouble))
            valueIds(handle) = id
            Handles.bindTextSource(
              id,
              () => gtk_spin_button_get_value(handle.asInstanceOf[Ptr[GtkSpinButton]]),
              () => suppress.contains(handle)
            )
            Handles.connect(handle, "value-changed", Handles.changedPtr, id)
        }

      case Prop.Range(min, max) =>
        gtk_range_set_range(handle.asInstanceOf[Ptr[GtkRange]], min, max)

      case Prop.Value(v) =>
        val range = handle.asInstanceOf[Ptr[GtkRange]]
        val current = gtk_range_get_value(range)
        // Same rule as the text field: writing unconditionally fights the user's drag,
        // because the app writes back the value the drag just produced.
        if current != v then {
          suppress += handle
          gtk_range_set_value(range, v)
          suppress -= handle
        }

      case Prop.OnValueChange(f) =>
        valueIds.get(handle) match {
          case Some(id) => Handles.replaceValued(id, s => f(s.toDouble))
          case None     =>
            val id = Handles.registerValued(s => f(s.toDouble))
            valueIds(handle) = id
            Handles.bindTextSource(
              id,
              () => gtk_range_get_value(handle.asInstanceOf[Ptr[GtkRange]]),
              () => suppress.contains(handle)
            )
            Handles.connect(handle, "value-changed", Handles.changedPtr, id)
        }

      case Prop.Progress(value) =>
        val bar = handle.asInstanceOf[Ptr[GtkProgressBar]]
        value match {
          case Some(f) =>
            pulsing -= handle
            gtk_progress_bar_set_fraction(bar, math.max(0.0, math.min(1.0, f)))
          case None =>
            // GTK has no "indeterminate" flag: an indeterminate bar is one that is pulsed, and
            // the contract says it animates — which is what tells it apart from 0. It used to
            // pulse once (review 2026-10-20, P2-26). A timer per indeterminate bar, which stops
            // itself once the bar is determinate again or destroyed.
            gtk_progress_bar_pulse(bar)
            if !pulsing.contains(handle) then {
              pulsing += handle
              Handles.every(100) { () =>
                val alive = pulsing.contains(handle)
                if alive then gtk_progress_bar_pulse(bar)
                alive
              }
            }
        }

      case Prop.OnTap(f) =>
        appTaps(handle) = f
        connectTap(handle)

      // GtkLinkButton is a GtkButton with the `link` style class and a URI to launch, so a
      // Button that carries a URL *is* one, drawn by the theme exactly as GTK's own is. On
      // anything else the URL is behaviour only, like OnTap.
      case Prop.OpenUrl(url) =>
        links(handle) = url
        if kinds.get(handle).contains(WidgetKind.Button) then Zone(gtk_widget_add_css_class(handle, toCString("link")))
        connectTap(handle)

      case Prop.ContextMenu(items) if items.isEmpty => clearMenu(handle)

      case Prop.ContextMenu(items) =>
        // A GtkPopover of buttons, not a GtkPopoverMenu. The latter is the more "menu-ish"
        // widget, but it is driven by a GMenuModel whose items address GActions by *name*
        // through an action group — an indirection that does not fit an API where each item
        // carries its own closure. A popover with the `menu` style class gets Adwaita's
        // menu appearance without inventing an action-name namespace. Worth revisiting if
        // keyboard navigation or accessibility differs in practice.
        //
        // A new menu replaces the old one — popover, item handlers and gesture. Each apply used
        // to add another popover and another right-click gesture, so a reactive menu opened
        // every version of itself at once (review 2026-10-20, P2-24).
        clearMenu(handle)
        val popover = gtk_popover_new()
        val box = gtk_box_new(GtkOrientation.GTK_ORIENTATION_VERTICAL, 0)
        Zone {
          gtk_widget_add_css_class(popover, toCString("menu"))
          gtk_popover_set_has_arrow(popover.asInstanceOf[Ptr[GtkPopover]], Handles.gbool(false))
        }

        items.foreach { item =>
          val button = Zone(gtk_button_new_with_label(toCString(item.label)))
          Zone(gtk_widget_add_css_class(button, toCString("flat")))
          gtk_widget_set_sensitive(button, Handles.gbool(item.enabled))
          val itemId = Handles.register { () =>
            gtk_popover_popdown(popover.asInstanceOf[Ptr[GtkPopover]])
            item.onSelect()
          }
          menuIds.getOrElseUpdate(handle, mutable.ArrayBuffer.empty) += itemId
          Handles.connect(button, "clicked", Handles.clickedPtr, itemId)
          gtk_box_append(box.asInstanceOf[Ptr[GtkBox]], button)
        }

        gtk_popover_set_child(popover.asInstanceOf[Ptr[GtkPopover]], box)
        gtk_widget_set_parent(popover, handle)
        menuPopover(handle) = popover

        // Secondary click, which is the desktop gesture — Android uses long press. Button 3
        // rather than any button, or an ordinary left click would open the menu too.
        val gesture = gtk_gesture_click_new()
        gtk_gesture_single_set_button(gesture.asInstanceOf[Ptr[GtkGestureSingle]], toGuint(3))
        val openId = Handles.register(() => gtk_popover_popup(popover.asInstanceOf[Ptr[GtkPopover]]))
        menuIds.getOrElseUpdate(handle, mutable.ArrayBuffer.empty) += openId
        Handles.connect(gesture, "pressed", Handles.releasedPtr, openId)
        gtk_widget_add_controller(handle, gesture.asInstanceOf[Ptr[GtkEventController]])
        menuGesture(handle) = gesture.asInstanceOf[Ptr[GtkEventController]]

      case Prop.Style(role) =>
        // GTK's own type scale, via the style classes Adwaita defines, rather than a pixel
        // size chosen by us.
        Zone {
          List("title-1", "body", "caption").foreach(c => gtk_widget_remove_css_class(handle, toCString(c)))
          val cls = role match {
            case TextRole.Title   => "title-1"
            case TextRole.Body    => "body"
            case TextRole.Caption => "caption"
          }
          gtk_widget_add_css_class(handle, toCString(cls))
        }

      case Prop.Tint(color) =>
        // `None` means "leave it to the platform" — deliberately not "use black".
        askColours(handle)(_.copy(text = color))

      case Prop.Fill(color) =>
        askColours(handle)(_.copy(fill = color))

      case Prop.Picture(source) => pictures.set(handle, source)

      case Prop.Fit(fit) =>
        gtk_picture_set_content_fit(
          handle.asInstanceOf[Ptr[GtkPicture]],
          fit match {
            case ContentFit.Contain => GtkContentFit.GTK_CONTENT_FIT_CONTAIN
            case ContentFit.Cover   => GtkContentFit.GTK_CONTENT_FIT_COVER
            case ContentFit.Fill    => GtkContentFit.GTK_CONTENT_FIT_FILL
          }
        )

      case Prop.TextEmphasis(level) =>
        // "dim-label" is GTK's own secondary-foreground class, so it follows the user's
        // theme and contrast settings instead of a colour we picked.
        Zone {
          level match {
            case Emphasis.Secondary => gtk_widget_add_css_class(handle, toCString("dim-label"))
            case Emphasis.Normal    => gtk_widget_remove_css_class(handle, toCString("dim-label"))
          }
        }

      case Prop.Grow(v) =>
        grows(handle) = v
        applyGrow(handle)

      case Prop.Align(a) =>
        if kinds.get(handle).contains(WidgetKind.Label) then {
          val x = a match {
            case Alignment.Start  => 0.0f
            case Alignment.Center => 0.5f
            case Alignment.End    => 1.0f
          }
          gtk_label_set_xalign(handle.asInstanceOf[Ptr[GtkLabel]], x)
        }

      case Prop.Spacing(dp) =>
        if kinds.get(handle).exists(k => k == WidgetKind.Column || k == WidgetKind.Row) then
          gtk_box_set_spacing(handle.asInstanceOf[Ptr[GtkBox]], dp)
        else if kinds.get(handle).contains(WidgetKind.WrapRow) then WrapLayout.setSpacing(handle, dp)
        else if isGrid(handle) then {
          gtk_grid_set_row_spacing(handle.asInstanceOf[Ptr[GtkGrid]], toGuint(dp))
          gtk_grid_set_column_spacing(handle.asInstanceOf[Ptr[GtkGrid]], toGuint(dp))
        }

      case Prop.Glyph(icon) if kinds.get(handle).contains(WidgetKind.Tab) => tabs.setIcon(handle, icon)

      case Prop.Glyph(icon) =>
        if kinds.get(handle).contains(WidgetKind.IconButton) then
          Zone(gtk_button_set_icon_name(handle.asInstanceOf[Ptr[GtkButton]], toCString(GtkIcons.name(icon))))

      // Both the accessible name and the tooltip: GNOME shows a tooltip on every icon-only
      // button, and a screen reader reads the label rather than the icon's file name.
      // Something to tap is read all the same, and `TestScreen.unnamed` finds that it has no name.
      case Prop.AccessibleLabel(text) if text.isBlank => if !tapIds.contains(handle) then Accessible.hide(handle)

      case Prop.AccessibleLabel(text) =>
        Zone(gtk_widget_set_tooltip_text(handle, toCString(text)))
        Accessible.setName(focusTarget(handle), text)

      case Prop.Heading => Accessible.makeHeading(handle)

      case Prop.Columns(count) =>
        gridColumns(handle) = count
        placeGridCells(handle, from = gtk_widget_get_first_child(handle))

      case Prop.Padding(dp) =>
        ownPadding(handle) = dp
        if kinds.get(handle).contains(WidgetKind.Scroll) then
          // A scroller's padding insets its *content*, as on Android and Apple: it goes on the
          // child, and scrolls with it. It used to be a margin on the scrolled window itself,
          // outside the scrolling area (review 2026-10-20, P2-26).
          scrollChildOf(handle).foreach(applyMargins)
        else applyMargins(handle)

      case Prop.OnRefresh(f, _) =>
        // Ctrl+R, wherever in the window the focus is. No button: a desktop app that wants one has its own toolbar.
        refreshIds.get(handle) match {
          case Some(id) => Handles.replace(id, f)
          case None     =>
            val id = Handles.register(f)
            refreshIds(handle) = id
            val keys = gtk_shortcut_controller_new()
            gtk_shortcut_controller_set_scope(
              keys.asInstanceOf[Ptr[GtkShortcutController]],
              GtkShortcutScope.GTK_SHORTCUT_SCOPE_GLOBAL
            )
            gtk_shortcut_controller_add_shortcut(
              keys.asInstanceOf[Ptr[GtkShortcutController]],
              gtk_shortcut_new(
                gtk_keyval_trigger_new(toGuint('r'.toInt), GdkModifierType.GDK_CONTROL_MASK),
                gtk_callback_action_new(
                  Handles.shortcutFunc,
                  Handles.idToPointer(id),
                  null.asInstanceOf[GDestroyNotify]
                )
              )
            )
            gtk_widget_add_controller(handle, keys)
        }

      case Prop.Refreshing(on) =>
        refreshSpinners.get(handle).foreach { spinner =>
          gtk_spinner_set_spinning(spinner.asInstanceOf[Ptr[GtkSpinner]], Handles.gbool(on))
          gtk_widget_set_visible(spinner, Handles.gbool(on))
        }

      case Prop.Enabled(v) =>
        gtk_widget_set_sensitive(handle, (if v then 1 else 0).asInstanceOf[sn.gnome.glib.internal.gboolean])

      // Create-only: the contract says a renderer may ignore a later axis change, and
      // re-policying a live scroller mid-scroll is worse than ignoring it.
      case Prop.Axis(_) => ()

      case Prop.Message(v)   => alertDetail(handle) = v
      case Prop.Actions(as)  => alertActions(handle) = as
      case Prop.OnDismiss(f) => alertDismiss(handle) = f
    }

  /** Each ZStack's alignment, so a child inserted later is placed like the ones already there. */
  private val stackAlignment = perHandle[(GtkAlign, GtkAlign)]

  private def gtkAlign(a: Alignment): GtkAlign =
    a match {
      // START and END, not LEFT and RIGHT: GTK flips them under a right-to-left locale,
      // which is what Start and End mean everywhere else in the contract.
      case Alignment.Start  => GtkAlign.GTK_ALIGN_START
      case Alignment.Center => GtkAlign.GTK_ALIGN_CENTER
      case Alignment.End    => GtkAlign.GTK_ALIGN_END
    }

  /** A GtkOverlay places an overlay child by that child's own halign/valign, so the stack's alignment is written onto
    * each child. Nothing else in this renderer sets either, so there is nothing of the child's to overwrite.
    */
  private def alignInStack(
    stack: Handle,
    child: Handle
  ): Unit =
    stackAlignment.get(stack).foreach {
      (
        h,
        v
      ) =>
        gtk_widget_set_halign(child, h)
        gtk_widget_set_valign(child, v)
    }

  // -- DatePicker ------------------------------------------------------------

  private val calendars = perHandle[Ptr[GtkWidget]]
  private val dateIds = perHandle[Long]
  private val dateChanged = perHandle[CalendarDate => Unit]

  private def showDate(
    button: Handle,
    date:   CalendarDate
  ): Unit =
    calendars.get(button).foreach { c =>
      val calendar = c.asInstanceOf[Ptr[GtkCalendar]]
      // Day 1 first: moving from the 31st to a 30-day month would otherwise pass through a
      // day that does not exist. GtkCalendar's month counts from 0.
      suppress += button
      gtk_calendar_set_day(calendar, 1)
      gtk_calendar_set_year(calendar, date.year)
      gtk_calendar_set_month(calendar, date.month - 1)
      gtk_calendar_set_day(calendar, date.day)
      suppress -= button
      Zone(gtk_menu_button_set_label(button.asInstanceOf[Ptr[GtkMenuButton]], toCString(formatDate(date))))
    }

  /** The locale's own date format (`%x`), from glib, so the button reads as dates do on this desktop. At midnight UTC
    * on a UTC date-time: the date is a calendar day, and no zone may move it.
    */
  private def formatDate(date: CalendarDate): String =
    Zone {
      import sn.gnome.glib.internal.{gdouble, gint}
      val dt = sn.gnome.glib.internal
        .g_date_time_new_utc(gint(date.year), gint(date.month), gint(date.day), gint(0), gint(0), gdouble(0.0))
      val f = sn.gnome.glib.internal.g_date_time_format(dt, toCString("%x").asInstanceOf[Ptr[gchar]])
      sn.gnome.glib.internal.g_date_time_unref(dt)
      val out = fromCString(f.asInstanceOf[CString])
      sn.gnome.glib.internal.g_free(f.asInstanceOf[gpointer])
      out
    }

  /** "day-selected" also fires when the app moves the calendar, so the suppress guard is what keeps an app's write from
    * being reported back as a choice.
    */
  private def dateChosen(
    button: Handle,
    c:      Ptr[GtkWidget]
  ): Unit =
    if !suppress.contains(button) then {
      val calendar = c.asInstanceOf[Ptr[GtkCalendar]]
      val chosen = CalendarDate(
        gtk_calendar_get_year(calendar),
        gtk_calendar_get_month(calendar) + 1,
        gtk_calendar_get_day(calendar)
      )
      Zone(gtk_menu_button_set_label(button.asInstanceOf[Ptr[GtkMenuButton]], toCString(formatDate(chosen))))
      dateChanged.get(button).foreach(_(chosen))
    }

  // -- SegmentedControl ------------------------------------------------------
  //
  // The selection lives here, not in the buttons: the buttons are rebuilt whenever the
  // options change, and the index has to survive that. Each button's "toggled" handler is
  // its own Handles id, released when the buttons are replaced and when the control goes.

  private val segments = perHandle[Vector[(Ptr[GtkWidget], Long)]]
  private val segmentIndex = perHandle[Int]
  private val segmentChosen = perHandle[Int => Unit]

  /** A SegmentedControl's toggle buttons and a RadioGroup's check buttons are the same thing to the renderer: a box of
    * grouped buttons, one per option, with the selection kept here.
    */
  private def isSegmented(handle: Handle): Boolean =
    kinds.get(handle).exists(k => k == WidgetKind.SegmentedControl || k == WidgetKind.RadioGroup)

  private def isRadio(handle: Handle): Boolean = kinds.get(handle).contains(WidgetKind.RadioGroup)

  private def isStepper(handle: Handle): Boolean = kinds.get(handle).contains(WidgetKind.Stepper)

  private def choiceActive(
    control: Handle,
    b:       Ptr[GtkWidget]
  ): Boolean =
    if isRadio(control) then gtk_check_button_get_active(b.asInstanceOf[Ptr[GtkCheckButton]]).asInstanceOf[CInt] != 0
    else gtk_toggle_button_get_active(b.asInstanceOf[Ptr[GtkToggleButton]]).asInstanceOf[CInt] != 0

  private def setChoiceActive(
    control: Handle,
    b:       Ptr[GtkWidget],
    on:      Boolean
  ): Unit =
    if isRadio(control) then gtk_check_button_set_active(b.asInstanceOf[Ptr[GtkCheckButton]], Handles.gbool(on))
    else gtk_toggle_button_set_active(b.asInstanceOf[Ptr[GtkToggleButton]], Handles.gbool(on))

  private def setSegments(
    control: Handle,
    values:  Seq[String]
  ): Unit = {
    releaseSegments(control)
    val built = values.zipWithIndex.map {
      (
        label,
        i
      ) =>
        val b = Zone(
          if isRadio(control) then gtk_check_button_new_with_label(toCString(label))
          else gtk_toggle_button_new_with_label(toCString(label))
        )
        // Grouped to the first, which is what makes them mutually exclusive: GTK deactivates
        // the old one when a new one is pressed.
        val id = Handles.register { () =>
          // "toggled" fires for the button going off as well as the one coming on; only the
          // one coming on is a choice, and only when the user made it.
          if choiceActive(control, b) && !suppress.contains(control) then {
            segmentIndex(control) = i
            segmentChosen.get(control).foreach(_(i))
          }
        }
        Handles.connect(b, "toggled", Handles.clickedPtr, id)
        (b, id)
    }.toVector
    built.headOption.foreach {
      (
        first,
        _
      ) =>
        built.drop(1).foreach {
          (
            b,
            _
          ) =>
            if isRadio(control) then
              gtk_check_button_set_group(b.asInstanceOf[Ptr[GtkCheckButton]], first.asInstanceOf[Ptr[GtkCheckButton]])
            else
              gtk_toggle_button_set_group(
                b.asInstanceOf[Ptr[GtkToggleButton]],
                first.asInstanceOf[Ptr[GtkToggleButton]]
              )
        }
    }
    built.foreach(
      (
        b,
        _
      ) => gtk_box_append(control.asInstanceOf[Ptr[GtkBox]], b)
    )
    segments(control) = built
    // The index survives a change of options; re-applying it is what keeps "Week" chosen
    // when the list is refilled, or clears it when the list got shorter.
    selectSegment(control, segmentIndex.getOrElse(control, -1))
  }

  private def selectSegment(
    control: Handle,
    index:   Int
  ): Unit = {
    val buttons = segments.getOrElse(control, Vector.empty)
    segmentIndex(control) = index
    // Writing `active` fires "toggled", which would report the app's own write back to it
    // as a user choice — and with a Var behind it, loop. Guarded as the switch is.
    suppress += control
    if index >= 0 && index < buttons.length then setChoiceActive(control, buttons(index)._1, true)
    else
      // -1, or past the end: nothing chosen. A GTK toggle group allows none active.
      buttons.foreach(
        (
          b,
          _
        ) => setChoiceActive(control, b, false)
      )
    suppress -= control
  }

  /** Disconnect nothing — the buttons are freed with the box — but release each button's handler, which the table would
    * otherwise keep, with its closure, forever.
    */
  private def releaseSegments(control: Handle): Unit =
    segments
      .remove(control).foreach(_.foreach {
        (
          b,
          id
        ) =>
          Handles.release(id)
          gtk_box_remove(control.asInstanceOf[Ptr[GtkBox]], b)
      })

  /** What a tap on each widget does: the app's own handler and, separately, the URL it opens. Kept apart and dispatched
    * from one connection, so `.link(url)` on a row that is also tappable runs both instead of whichever was applied
    * last.
    */
  private val appTaps = perHandle[() => Unit]
  private val links = perHandle[String]

  private def fireTap(handle: Handle): Unit = {
    appTaps.get(handle).foreach(_())
    links.get(handle).foreach(url => UrlOpener.open(url, handle))
  }

  /** Connect the platform's tap signal once per widget. Re-applying a prop changes what the maps hold, never how many
    * handlers are connected, so repeated property updates cannot stack them.
    */
  private def connectTap(handle: Handle): Unit = {
    if !tapIds.contains(handle) then {
      val id = Handles.register(() => fireTap(handle))
      tapIds(handle) = id
      if kinds.get(handle).exists(k => k == WidgetKind.Button || k == WidgetKind.IconButton) then
        Handles.connect(handle, "clicked", Handles.clickedPtr, id)
      else {
        // Something tappable should look tappable, so the row picks up the platform's
        // own activatable styling and pointer cursor rather than us drawing anything.
        Zone {
          gtk_widget_add_css_class(handle, toCString("activatable"))
          gtk_widget_set_cursor_from_name(handle, toCString("pointer"))
        }
        // A GtkBox emits no "clicked": taps on plain containers come from an event
        // controller, which is how GTK4 does input on arbitrary widgets.
        val gesture = gtk_gesture_click_new()
        Handles.connect(gesture, "released", Handles.releasedPtr, id)
        gtk_widget_add_controller(handle, gesture.asInstanceOf[Ptr[GtkEventController]])
        if kinds.get(handle).exists(pressable) then pressWithKeys(handle, id)
      }
    }
    // Each time: a link that is given a tap as well becomes a button.
    if kinds.get(handle).exists(pressable) then
      Accessible.makeButton(handle, link = links.contains(handle) && !appTaps.contains(handle))
  }

  /** What is a button once it can be tapped. A control keeps its own role and its own keys. */
  private val pressable: Set[WidgetKind] =
    Set(
      WidgetKind.Row,
      WidgetKind.Column,
      WidgetKind.ZStack,
      WidgetKind.Grid,
      WidgetKind.WrapRow,
      WidgetKind.Label,
      WidgetKind.Image
    )

  /** The theme draws the focus on its own controls only. One sheet for every tappable widget, made on the first. */
  private var focusRingMade = false

  private def focusRing(handle: Handle): Unit =
    if !focusRingMade then {
      focusRingMade = true
      val provider = gtk_css_provider_new()
      Zone(
        gtk_css_provider_load_from_string(
          provider,
          c".thicket-pressable:focus-visible { outline: 2px solid alpha(currentColor, 0.5); outline-offset: 1px; }"
        )
      )
      gtk_style_context_add_provider_for_display(
        gtk_widget_get_display(handle),
        provider.asInstanceOf[Ptr[GtkStyleProvider]],
        600.toUInt.asInstanceOf[sn.gnome.glib.internal.guint]
      )
    }

  /** Tab stops on `handle`, and Enter and Space do what a click does. */
  private def pressWithKeys(
    handle: Handle,
    id:     Long
  ): Unit = {
    gtk_widget_set_focusable(handle, Handles.gbool(true))
    focusRing(handle)
    Zone(gtk_widget_add_css_class(handle, toCString("thicket-pressable")))
    val keys = gtk_shortcut_controller_new()
    // GDK's key values: Return, the keypad's Enter, and Space.
    Seq(0xff0d, 0xff8d, 0x20).foreach { key =>
      gtk_shortcut_controller_add_shortcut(
        keys.asInstanceOf[Ptr[GtkShortcutController]],
        gtk_shortcut_new(
          gtk_keyval_trigger_new(toGuint(key), GdkModifierType.GDK_NO_MODIFIER_MASK),
          gtk_callback_action_new(
            Handles.ownKeyFunc,
            Handles.idToPointer(id),
            null.asInstanceOf[GDestroyNotify]
          )
        )
      )
    }
    gtk_widget_add_controller(handle, keys)
  }

  // -- Grid ------------------------------------------------------------------

  private val gridColumns = perHandle[Int]

  private def isGrid(handle: Handle): Boolean = kinds.get(handle).contains(WidgetKind.Grid)

  /** Put the cells from `from` on where their index says: row `i / columns`, column `i % columns`. Those before it are
    * in their places already; placing them all for each one added made a grid of n cells take n² steps.
    *
    * The order is the grid's own child order, which `insertAfter` and `moveAfter` keep right, so a cell inserted in the
    * middle moves every later one along. Re-placed through each child's `GtkGridLayoutChild` rather than by removing
    * and re-attaching it: `gtk_grid_remove` drops the grid's reference, which frees the child.
    */
  private def placeGridCells(
    grid: Handle,
    from: Handle
  ): Unit = {
    val columns = gridColumns.getOrElse(grid, 1)
    val layout = gtk_widget_get_layout_manager(grid)
    def cellOf(child: Handle) =
      gtk_layout_manager_get_layout_child(layout, child).asInstanceOf[Ptr[GtkGridLayoutChild]]
    var child = from
    val before = if from == null then null else gtk_widget_get_prev_sibling(from)
    var i =
      if before == null then 0
      else {
        val cell = cellOf(before)
        gtk_grid_layout_child_get_row(cell) * columns + gtk_grid_layout_child_get_column(cell) + 1
      }
    while child != null do {
      val cell = cellOf(child)
      gtk_grid_layout_child_set_row(cell, i / columns)
      gtk_grid_layout_child_set_column(cell, i % columns)
      child = gtk_widget_get_next_sibling(child)
      i += 1
    }
  }

  /** TabView and Tab, kept in their own class; see `GtkTabs`. */
  private val tabs = GtkTabs(suppress, [V] => () => perHandle[V])

  private val platformViews = GtkPlatformViews(perHandle)

  def insertAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit = {
    if tabs.isTabView(parent) then {
      tabs.insertAfter(parent, child, after)
      return
    }
    if kinds.get(parent).contains(WidgetKind.Tab) then {
      tabs.setContent(parent, child)
      return
    }
    if isGrid(parent) then {
      // Attached anywhere, then moved to its place in the child order, which is what
      // `placeGridCells` reads positions from.
      gtk_grid_attach(parent.asInstanceOf[Ptr[GtkGrid]], child, 0, 0, 1, 1)
      gtk_widget_insert_after(child, parent, after.orNull)
      placeGridCells(parent, from = child)
      return
    }
    if kinds.get(parent).contains(WidgetKind.ZStack) then {
      val overlay = parent.asInstanceOf[Ptr[GtkOverlay]]
      gtk_overlay_add_overlay(overlay, child)
      gtk_overlay_set_measure_overlay(overlay, child, Handles.gbool(true))
      // add_overlay always appends, i.e. on top. Paint order is child order, so a child that
      // belongs underneath — an underlay shown after the content — is moved to its place.
      gtk_widget_insert_after(child, parent, after.orNull)
      alignInStack(parent, child)
      return
    }
    if kinds.get(parent).contains(WidgetKind.Scroll) then {
      // A scrolled window holds one child, so "insert" is "set".
      gtk_scrolled_window_set_child(parent.asInstanceOf[Ptr[GtkScrolledWindow]], child)
      setterParent(child) = parent
      applyMargins(child)
      return
    }
    val box = parent.asInstanceOf[Ptr[GtkBox]]
    after match {
      case None    => gtk_box_prepend(box, child)
      case Some(a) => gtk_box_insert_child_after(box, child, a)
    }
    applyGrow(child)
  }

  def removeChild(
    parent: Handle,
    child:  Handle
  ): Unit =
    if tabs.isTabView(parent) then tabs.remove(parent, child)
    else if kinds.get(parent).contains(WidgetKind.Tab) then gtk_box_remove(parent.asInstanceOf[Ptr[GtkBox]], child)
    else if isGrid(parent) then {
      val next = gtk_widget_get_next_sibling(child)
      gtk_grid_remove(parent.asInstanceOf[Ptr[GtkGrid]], child)
      placeGridCells(parent, from = next)
    } else if kinds.get(parent).contains(WidgetKind.ZStack) then
      gtk_overlay_remove_overlay(parent.asInstanceOf[Ptr[GtkOverlay]], child)
    else if kinds.get(parent).contains(WidgetKind.Scroll) then {
      gtk_scrolled_window_set_child(parent.asInstanceOf[Ptr[GtkScrolledWindow]], null)
      val _ = setterParent.remove(child)
    } else gtk_box_remove(parent.asInstanceOf[Ptr[GtkBox]], child)

  /** GTK can reorder in place, so override the contract's remove+insert default: a detach/attach cycle would drop focus
    * and restart any running animation.
    */
  override def moveAfter(
    parent: Handle,
    child:  Handle,
    after:  Option[Handle]
  ): Unit = {
    if tabs.isTabView(parent) then {
      tabs.insertAfter(parent, child, after)
      return
    }
    // In a ZStack this is a change of paint order, and the widget's sibling position is all
    // GTK uses for that — so it is a reorder, the same as in a box.
    if kinds.get(parent).contains(WidgetKind.ZStack) || isGrid(parent) then {
      gtk_widget_insert_after(child, parent, after.orNull)
      if isGrid(parent) then placeGridCells(parent, from = gtk_widget_get_first_child(parent))
      return
    }
    val box = parent.asInstanceOf[Ptr[GtkBox]]
    after match {
      case None    => gtk_box_reorder_child_after(box, child, null)
      case Some(a) => gtk_box_reorder_child_after(box, child, a)
    }
  }

  private def readText(handle: Handle): String =
    if textAreas.has(handle) then textAreas.text(handle) else readEntry(handle)

  private def readEntry(handle: Handle): String = {
    val t = gtk_editable_get_text(handle.asInstanceOf[Ptr[GtkEditable]])
    if t == null then "" else fromCString(t)
  }

  /** glib's `guint` and `gboolean` are *opaque* aliases of unsigned/CInt, so `asInstanceOf[CInt]` on one compiles and
    * then throws `ClassCastException` at runtime. Going through the unsigned type is the only safe route.
    */
  private def toInt(u: sn.gnome.glib.internal.guint): Int =
    u.asInstanceOf[scala.scalanative.unsigned.UInt].toInt

  private def toGuint(i: Int): sn.gnome.glib.internal.guint =
    i.toUInt.asInstanceOf[sn.gnome.glib.internal.guint]

  private def hex(c: Rgb): String = f"#${c.r}%02x${c.g}%02x${c.b}%02x"

  /** A presented widget's handle: an Alert's placeholder, a Sheet's content box. Neither is ever inserted into a
    * parent, so nothing would sink the floating reference GTK hands out — or release it. Sinking it here makes the
    * renderer the owner, and `destroy` lets go (review 2026-10-20, P2-3).
    */
  private def ownedPlaceholder(): Ptr[GtkWidget] = {
    val box = gtk_box_new(GtkOrientation.GTK_ORIENTATION_VERTICAL, 0)
    val _ = g_object_ref_sink(box.asInstanceOf[gpointer])
    box
  }

  /** The widget that takes the keyboard: a TextArea's is inside its scroller. */
  private def focusTarget(handle: Handle): Handle =
    if textAreas.has(handle) then textAreas.view(handle) else handle

  /** Whether the keyboard focus is on `handle` or inside it: a GtkEntry's is on the GtkText it holds. */
  private def holdsFocus(handle: Handle): Boolean = {
    val root = gtk_widget_get_root(handle)
    val focus = if root == null then null else gtk_root_get_focus(root)
    focus != null && (focus == handle || gtk_widget_is_ancestor(focus, handle).asInstanceOf[CInt] != 0)
  }

  /** What a field is for, as GTK tells an input method. GTK has no action key to name and nothing that fills fields in,
    * so `submit` does nothing and `content` matters only through [[TextInput.exact]].
    */
  private def applyInput(
    handle: Handle,
    input:  TextInput
  ): Unit = {
    val secure = kinds.get(handle).contains(WidgetKind.SecureField)
    val purpose =
      input.keyboard match {
        case Keyboard.Number if secure => GtkInputPurpose.GTK_INPUT_PURPOSE_PIN
        case _ if secure               => GtkInputPurpose.GTK_INPUT_PURPOSE_PASSWORD
        case Keyboard.Text             => GtkInputPurpose.GTK_INPUT_PURPOSE_FREE_FORM
        case Keyboard.Number           => GtkInputPurpose.GTK_INPUT_PURPOSE_DIGITS
        case Keyboard.Decimal          => GtkInputPurpose.GTK_INPUT_PURPOSE_NUMBER
        case Keyboard.Phone            => GtkInputPurpose.GTK_INPUT_PURPOSE_PHONE
        case Keyboard.Email            => GtkInputPurpose.GTK_INPUT_PURPOSE_EMAIL
        case Keyboard.Url              => GtkInputPurpose.GTK_INPUT_PURPOSE_URL
      }
    val capitals = input.capitalizes match {
      // Not GTK_INPUT_HINT_LOWERCASE for Off: that asks for capitals the user types to be made small.
      case Capitalization.Automatic | Capitalization.Off => GtkInputHints.GTK_INPUT_HINT_NONE
      case Capitalization.Words                          => GtkInputHints.GTK_INPUT_HINT_UPPERCASE_WORDS
      case Capitalization.Sentences                      => GtkInputHints.GTK_INPUT_HINT_UPPERCASE_SENTENCES
      case Capitalization.Characters                     => GtkInputHints.GTK_INPUT_HINT_UPPERCASE_CHARS
    }
    val spelling =
      if input.correctsText then GtkInputHints.GTK_INPUT_HINT_NONE else GtkInputHints.GTK_INPUT_HINT_NO_SPELLCHECK
    if textAreas.has(handle) then {
      val view = textAreas.view(handle).asInstanceOf[Ptr[GtkTextView]]
      gtk_text_view_set_input_purpose(view, purpose)
      gtk_text_view_set_input_hints(view, capitals | spelling)
    } else {
      val entry = handle.asInstanceOf[Ptr[GtkEntry]]
      gtk_entry_set_input_purpose(entry, purpose)
      gtk_entry_set_input_hints(entry, capitals | spelling)
    }
  }

  def destroy(handle: Handle): Unit = {
    // Before the focus is taken off it just below: a field that is going away does not report that it lost it.
    focusIds.get(handle).foreach {
      (
        got,
        lost
      ) =>
        Handles.release(got)
        Handles.release(lost)
    }
    textAreas.destroy(handle)
    pictures.destroy(handle)
    // Before anything is freed: a focused text widget must be released by GTK's input
    // method first, or a Wayland race leaves it pointing at freed memory (#56).
    WaylandFocus.releaseBeforeDestroy(handle)
    val presented = kinds.get(handle).exists(k => k == WidgetKind.Alert || k == WidgetKind.Sheet)

    // What holds a callback id or a native resource is released here; plain data goes in the
    // sweep at the end. `Handles.liveCount` and the self-tests' callback counts are what
    // catch a release missing from this list.
    for table <- Seq(
        tapIds,
        editIds,
        submitIds,
        refreshIds,
        focusOnMap,
        toggleIds,
        valueIds,
        selectIds,
        dateIds,
        sheetCloseId
      )
    do table.get(handle).foreach(Handles.release)
    segments
      .get(handle).foreach(
        _.foreach(
          (
            _,
            id
          ) => Handles.release(id)
        )
      )
    virtualBinders.get(handle).foreach(_.foreach(Handles.release))
    menuIds.get(handle).foreach(_.foreach(Handles.release))
    alertCancel.get(handle).foreach(cancelAlert)
    coloursShown.get(handle).foreach(leaveColourSheet(_, gtk_widget_get_display(handle)))
    // A popover is parented to its widget, so it must be unparented before the widget
    // goes — GTK4 frees a widget's children with it, and the popover is not in the child
    // list the box knows about.
    menuPopover.get(handle).foreach(gtk_widget_unparent)
    // The view's own release runs while its widget is still alive: unparenting the box frees it.
    platformViews.destroy(handle)

    // GTK4: a widget is owned by its parent, and unparenting drops that reference, which
    // frees it. `g_object_unref` here is wrong — GTK says so out loud: "has a parent GtkBox
    // during dispose... Did you call g_object_unref() instead of gtk_widget_unparent()?".
    sheetWindow.get(handle) match {
      // A sheet's content is attached through `gtk_window_set_child`, so it is detached
      // the same way — the rule the Scroll case already encodes. That call also drops the
      // window's reference, which is the only one, so it *is* the release: doing it in
      // `dismiss` instead would free the widget before the reconciler destroyed it, and
      // `destroy` would then run `gtk_widget_get_parent` on freed memory. It did, and GTK
      // said so: "assertion 'GTK_IS_WIDGET (widget)' failed".
      case Some(win) =>
        gtk_window_set_child(win, null)
        gtk_window_destroy(win)
      case None if tabs.destroy(handle) => ()
      case None                         =>
        setterParent.get(handle) match {
          case Some(scroll) =>
            gtk_scrolled_window_set_child(scroll.asInstanceOf[Ptr[GtkScrolledWindow]], null)
          case None =>
            val parent = gtk_widget_get_parent(handle)
            if parent != null then {
              val next = gtk_widget_get_next_sibling(handle)
              gtk_widget_unparent(handle)
              // Destroying detaches without going through removeChild, and every cell after
              // this one has to move up a place.
              if isGrid(parent) then placeGridCells(parent, from = next)
            }
        }
    }
    // The reference `ownedPlaceholder` sank. For a sheet the window's own reference went
    // with `gtk_window_set_child(win, null)` above, so this is the last one.
    if presented then g_object_unref(handle.asInstanceOf[gpointer])
    if rowRefs.contains(handle) then g_object_unref(handle.asInstanceOf[gpointer])

    // Everything keyed by this handle, in every table. The handle is a raw pointer, so an
    // entry left behind would be found again by whatever GTK allocates at that address next.
    val wasScroll = kinds.get(handle).contains(WidgetKind.Scroll)
    perHandleMaps.foreach(_.remove(handle))
    perHandleSets.foreach(_ -= handle)
    // And what was in it: a LazyColumn's own view is no handle, so nothing destroys it by name.
    if wasScroll then
      setterParent.filterInPlace(
        (
          _,
          scroll
        ) => scroll != handle
      )
  }

  override def present(handle: Handle): Unit =
    if kinds.get(handle).contains(WidgetKind.Sheet) then presentSheet(handle)
    else presentAlert(handle)

  private def presentSheet(handle: Handle): Unit =
    Zone {
      val win = gtk_window_new().asInstanceOf[Ptr[GtkWindow]]
      gtk_window_set_modal(win, Handles.gbool(true))
      gtk_window_set_transient_for(win, GtkApp.window)
      alertTitle.get(handle).filter(_.nonEmpty).foreach(t => gtk_window_set_title(win, toCString(t)))
      gtk_window_set_child(win, handle)

      // The window manager's close button and Escape both arrive as close-request. The close
      // is **vetoed** and reported: the app owns the signal that mounted this, so it is the
      // app that takes it down, and the unmount then destroys the window through `destroy`.
      //
      // It used to let GTK close the window and forget it, so the unmount that `OnDismiss`
      // starts took the plain-widget path in `destroy` and unparented the content from a
      // window GTK was about to finalise with a pointer to it — the gallery's sheet, closed
      // by its own close button (review 2026-10-20, P0-4, D10).
      val id = Handles.register(() => alertDismiss.get(handle).foreach(_()))
      sheetCloseId(handle) = id
      Handles.connect(win, "close-request", Handles.closeRequestPtr, id)

      sheetWindow(handle) = win
      gtk_window_present(win)
    }

  private def presentAlert(handle: Handle): Unit =
    Zone {
      val actions = alertActions.getOrElse(handle, Nil)
      // An empty format, not "%s" and not null. `gtk_alert_dialog_new` is printf-style
      // variadic: "%s" declares a conversion with no argument pushed, so g_strdup_vprintf
      // reads a register that was never set — undefined behaviour that happens to work.
      // `null` is not the fix; GTK hands the format straight to g_strdup_vprintf and
      // segfaults. An empty string declares no conversions, so nothing is read, and the
      // message it produces is overwritten by set_message on the next line anyway.
      val dialog = gtk_alert_dialog_new(toCString(""))

      gtk_alert_dialog_set_message(dialog, toCString(alertTitle.getOrElse(handle, "")))
      alertDetail.get(handle).filter(_.nonEmpty).foreach { d =>
        gtk_alert_dialog_set_detail(dialog, toCString(d))
      }

      // GTK takes the labels as one NULL-terminated array and answers with an index, so the
      // order given is the order shown — unlike Android, which has three fixed slots.
      if actions.nonEmpty then {
        val labels = alloc[CString](actions.length + 1)
        actions.zipWithIndex.foreach(
          (
            a,
            i
          ) => labels(i) = toCString(a.label)
        )
        labels(actions.length) = null
        gtk_alert_dialog_set_buttons(dialog, labels)
        // Escape and the window-close button both activate the cancel button when one is
        // declared, which is why a cancel action arrives as a *choice* here and as a
        // dismissal on Android. Declaring it is what makes Escape do the expected thing.
        actions.indexWhere(_.cancel) match {
          case -1 => ()
          case i  => gtk_alert_dialog_set_cancel_button(dialog, i)
        }
      }

      val cancellable = g_cancellable_new()
      alertCancel(handle) = cancellable

      val dismissed = alertDismiss.get(handle)
      val id = Handles.registerChosen { index =>
        // -1 is "no choice": either our own `dismiss` cancelled it, or GTK closed it without
        // a cancel button to activate. The first is not the app's business; the second is
        // exactly what OnDismiss is for.
        if index >= 0 && index < actions.length then actions(index).onSelect()
        else if alertCancel.contains(handle) then dismissed.foreach(_())
      }

      gtk_alert_dialog_choose(
        dialog,
        GtkApp.window,
        cancellable,
        GAsyncReadyCallback.fromPtr(Handles.alertChosenPtr),
        Handles.idToPointer(id)
      )
      // GTK holds its own reference until it has answered; this one was ours, and every alert used to leave its behind.
      g_object_unref(dialog.asInstanceOf[gpointer])
    }

  private def cancelAlert(cancellable: Ptr[GCancellable]): Unit = {
    g_cancellable_cancel(cancellable)
    g_object_unref(cancellable.asInstanceOf[gpointer])
  }

  override def dismiss(handle: Handle): Unit = {
    // Removing it first is what tells the response callback this was us rather than the
    // user, so OnDismiss does not fire for a dismissal the app itself asked for.
    alertCancel.remove(handle).foreach(cancelAlert)

    // Only hide it. Tearing the window down here would free the content with it, and the
    // reconciler destroys the content immediately afterwards — `destroy` owns that, above.
    sheetWindow
      .get(handle).foreach(win => gtk_widget_set_visible(win.asInstanceOf[Ptr[GtkWidget]], Handles.gbool(false)))
    sheetCloseId.remove(handle).foreach(Handles.release)
  }

  /** GTK4's `GtkListView` materialises only the rows on screen, the same as Android's `ListView`. This is `RowSource`'s
    * second implementation, and the contract needed no changes to accommodate it — which is the first evidence it is an
    * abstraction rather than a description of Android.
    */
  private def clearMenu(handle: Handle): Unit = {
    menuPopover.remove(handle).foreach(gtk_widget_unparent)
    menuIds.remove(handle).foreach(_.foreach(Handles.release))
    menuGesture.remove(handle).foreach(g => gtk_widget_remove_controller(handle, g))
  }

  override def supportsVirtualRows: Boolean = true

  override def createVirtualList(source: RowSource[Ptr[GtkWidget]]): Ptr[GtkWidget] = {
    // GtkListView wants a GListModel. A GtkStringList of placeholders is the cheapest one
    // available from these bindings: it gives the view a row count, and the strings are
    // never displayed — the factory below supplies the actual widgets. One string list per
    // section, flattened into one: GtkFlattenListModel tells the view where sections begin.
    val parts = g_list_store_new(gtk_string_list_get_type())
    val model = gtk_flatten_list_model_new(parts.asInstanceOf[Ptr[GListModel]])

    val factory = gtk_signal_list_item_factory_new()

    // The list items currently bound to a row: what is on screen, plus GTK's small buffer.
    // GtkListView re-binds a position only when the model hands it a different item object,
    // and the placeholders never change — so when the data does, these are re-bound here.
    val bound = mutable.Set.empty[Ptr[GtkListItem]]
    def bindItem(listItem: Ptr[GtkListItem]): Unit = {
      val position = toInt(gtk_list_item_get_position(listItem))
      if position >= 0 && position < source.count then {
        // Whatever this list item last held is the recycled handle.
        val recycled = Option(gtk_list_item_get_child(listItem)).filter(_ != null)
        val child = source.bind(position, recycled)
        if !recycled.contains(child) then {
          // A reference of the renderer's own: GTK frees a list item's child with the item,
          // whenever it decides to, and the source keeps the row until it is discarded — so
          // the widget must outlive the item. `destroy` lets go.
          if rowRefs.add(child) then {
            val _ = g_object_ref(child.asInstanceOf[gpointer])
          }
          gtk_list_item_set_child(listItem, child)
        }
        bound += listItem
      }
    }
    val binderId = Handles.registerListBinder(item => bindItem(item.asInstanceOf[Ptr[GtkListItem]]))
    val unbinderId = Handles.registerListBinder(item => bound -= item.asInstanceOf[Ptr[GtkListItem]])
    // GtkListView destroys list items it no longer needs, and their child with them. The row
    // has to be handed back first: `RowSource.discard` disposes its slot and owner, and without
    // it the source kept every row it ever bound — the effects running, and the widgets as
    // pointers to memory GTK had freed, which the list's own dispose then walked (review
    // 2026-10-20, P2-8). The child is detached here with a reference held, so `destroy` sees it
    // unparented and GTK's teardown finds no child to free.
    val teardownId = Handles.registerListBinder { item =>
      val listItem = item.asInstanceOf[Ptr[GtkListItem]]
      bound -= listItem
      val child = gtk_list_item_get_child(listItem)
      if child != null then {
        gtk_list_item_set_child(listItem, null)
        source.discard(child)
      }
    }
    Zone {
      for (signal, id) <- Seq("bind" -> binderId, "unbind" -> unbinderId, "teardown" -> teardownId) do
        Handles.connect(factory, signal, Handles.listBindPtr, id)
    }

    val selection = gtk_no_selection_new(model.asInstanceOf[Ptr[GListModel]])
    val view = gtk_list_view_new(selection.asInstanceOf[Ptr[GtkSelectionModel]], factory)
    gtk_list_view_set_show_separators(view.asInstanceOf[Ptr[GtkListView]], Handles.gbool(true))

    // A list only virtualises inside something that scrolls.
    val scroller = gtk_scrolled_window_new()
    gtk_scrolled_window_set_policy(
      scroller.asInstanceOf[Ptr[GtkScrolledWindow]],
      GtkPolicyType.GTK_POLICY_NEVER,
      GtkPolicyType.GTK_POLICY_AUTOMATIC
    )
    gtk_scrolled_window_set_child(scroller.asInstanceOf[Ptr[GtkScrolledWindow]], view)

    // The list, and over it the spinner that says it is loading.
    val whole = gtk_overlay_new()
    gtk_overlay_set_child(whole.asInstanceOf[Ptr[GtkOverlay]], scroller)
    val spinner = gtk_spinner_new()
    gtk_widget_set_size_request(spinner, 32, 32)
    gtk_widget_set_halign(spinner, GtkAlign.GTK_ALIGN_CENTER)
    gtk_widget_set_valign(spinner, GtkAlign.GTK_ALIGN_START)
    gtk_widget_set_margin_top(spinner, 8)
    // It takes no clicks from the row under it.
    gtk_widget_set_can_target(spinner, Handles.gbool(false))
    gtk_widget_set_visible(spinner, Handles.gbool(false))
    gtk_overlay_add_overlay(whole.asInstanceOf[Ptr[GtkOverlay]], spinner)
    refreshSpinners(whole) = spinner
    gtk_widget_set_vexpand(whole, Handles.gbool(true))
    kinds(whole) = WidgetKind.Scroll
    setterParent(view) = whole

    virtualBinders(whole) = Seq(binderId, unbinderId, teardownId)

    // The headings on screen, re-titled when the data changes for the reason rows are re-bound.
    val headings = mutable.Set.empty[Ptr[GtkListHeader]]
    def bindHeading(header: Ptr[GtkListHeader]): Unit = {
      val title = source.sections.sectionOf(toInt(gtk_list_header_get_start(header))).fold("")(_.title)
      val label = Option(gtk_list_header_get_child(header)).getOrElse {
        val l = gtk_label_new(null)
        Zone(gtk_widget_add_css_class(l, c"heading"))
        Accessible.makeHeading(l)
        gtk_widget_set_halign(l, GtkAlign.GTK_ALIGN_START)
        gtk_list_header_set_child(header, l)
        l
      }
      Zone(gtk_label_set_text(label.asInstanceOf[Ptr[GtkLabel]], toCString(title)))
      // The header's own widget, with its padding: a section without a title takes no room.
      Option(gtk_widget_get_parent(label)).foreach(gtk_widget_set_visible(_, Handles.gbool(title.nonEmpty)))
      headings += header
    }
    var headed = false
    // Only a list with headings has the factory, so one without keeps nothing more alive.
    def setHeaded(now: Boolean): Unit =
      if now != headed then {
        headed = now
        if now then {
          val bindId = Handles.registerListBinder(h => bindHeading(h.asInstanceOf[Ptr[GtkListHeader]]))
          val unbindId = Handles.registerListBinder(h => headings -= h.asInstanceOf[Ptr[GtkListHeader]])
          virtualBinders(whole) = virtualBinders(whole) ++ Seq(bindId, unbindId)
          val headerFactory = gtk_signal_list_item_factory_new()
          Zone {
            Handles.connect(headerFactory, "bind", Handles.listBindPtr, bindId)
            Handles.connect(headerFactory, "unbind", Handles.listBindPtr, unbindId)
          }
          gtk_list_view_set_header_factory(view.asInstanceOf[Ptr[GtkListView]], headerFactory)
          // The view has its own reference now, unlike `gtk_list_view_new`, which takes ours.
          g_object_unref(headerFactory.asInstanceOf[gpointer])
        } else {
          gtk_list_view_set_header_factory(view.asInstanceOf[Ptr[GtkListView]], null)
          headings.clear()
          val (rows, headers) = virtualBinders(whole).splitAt(3)
          headers.foreach(Handles.release)
          virtualBinders(whole) = rows
        }
      }

    def sync(): Unit = {
      val sections = source.sections
      syncSections(parts, sections)
      setHeaded(sections.nonEmpty)
    }
    sync()
    // The count first — GTK unbinds whatever fell off the end — then every row still bound is
    // re-bound to whatever its position now holds. It used to do only the first, so an edit
    // that kept the count, or a delete above the rows on screen, left them showing old data
    // (review 2026-10-20, P1-3). O(rows bound), not O(rows).
    source.onInvalidate { () =>
      sync()
      bound.toList.foreach(bindItem)
      headings.toList.foreach(bindHeading)
    }
    whole
  }

  /** Rows the renderer holds a reference on, so they survive GTK freeing the list item that showed them. */
  private val rowRefs = perHandleSet

  private val refreshIds = perHandle[Long]

  /** The spinner over each list. */
  private val refreshSpinners = perHandle[Ptr[GtkWidget]]

  /** The bind callback behind each list. It holds the `RowSource`, and through it every item, so a list that is not
    * released here keeps its whole data set alive after unmounting (review 2026-10-20, P2-2).
    */
  private val virtualBinders = perHandle[Seq[Long]]

  /** One string list per section, each as long as its section. Sections are matched by position: what a row or a
    * heading shows is re-bound after every change anyway, so only the lengths matter.
    */
  private def syncSections(
    parts:    Ptr[GListStore],
    sections: RowSections
  ): Unit = {
    val starts = if sections.sections.isEmpty then IndexedSeq(0) else sections.sections.map(_.start)
    val lengths = starts
      .zip(starts.drop(1) :+ sections.rowCount).map(
        (
          from,
          until
        ) => until - from
      )
    val asModel = parts.asInstanceOf[Ptr[GListModel]]
    val had = toInt(g_list_model_get_n_items(asModel))
    if had > lengths.length then
      g_list_store_splice(parts, toGuint(lengths.length), toGuint(had - lengths.length), null, toGuint(0))
    lengths.zipWithIndex.foreach {
      (
        length,
        i
      ) =>
        if i < had then {
          val part = g_list_model_get_item(asModel, toGuint(i))
          syncModel(part.asInstanceOf[Ptr[GtkStringList]], length)
          g_object_unref(part)
        } else {
          val part = gtk_string_list_new(null)
          syncModel(part, length)
          g_list_store_append(parts, part.asInstanceOf[gpointer])
          g_object_unref(part.asInstanceOf[gpointer])
        }
    }
  }

  /** Make the model's length match the data. The strings are placeholders; only the count matters, because the factory
    * supplies every widget.
    */
  private def syncModel(
    model: Ptr[GtkStringList],
    count: Int
  ): Unit = {
    val current = toInt(
      g_list_model_get_n_items(
        model.asInstanceOf[Ptr[GListModel]]
      )
    )
    if count > current then
      Zone {
        val additions = alloc[CString](count - current + 1)
        var i = 0
        while (i < count - current) { additions(i) = toCString(""); i += 1 }
        additions(count - current) = null
        gtk_string_list_splice(model, toGuint(current), toGuint(0), additions)
      }
    else if count < current then gtk_string_list_splice(model, toGuint(count), toGuint(current - count), null)
  }

  def runOnUiThread(f: () => Unit): Unit = {
    val id = Handles.register(f)
    val _ = g_idle_add(GSourceFunc(Handles.idle), Handles.idToPointer(id))
  }

}
