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

package thicket.renderer.gtk.testing

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import sn.gnome.gtk4.internal.*
import sn.gnome.gobject.internal.{GType, GTypeInstance, g_type_check_instance_is_a}
import thicket.renderer.Icon
import thicket.renderer.gtk.*

/** Reads the widget tree back out of GTK.
  *
  * Used by the demos to verify that the renderer's calls produce the intended result in a real toolkit — the unit tests
  * prove the reconciler against an in-memory renderer, which cannot catch a wrong GTK call.
  *
  * Type tests go through `g_type_check_instance_is_a`, which is GTK's own mechanism. An earlier version compared
  * `gtk_widget_get_css_name`, which is a presentation detail and does not reliably identify a widget class.
  */
object GtkInspect {

  /** The top page's content, once the window exists; the pages below it are in [[pageHandles]]. */
  def rootHandle: Ptr[GtkWidget] = GtkApp.rootHandle

  /** The header bar alone. "What chrome does this screen have" must be asked of it: the whole window also holds the
    * pages below the top one.
    */
  def headerHandle: Ptr[GtkWidget] = GtkApp.headerHandle

  /** The whole window, header bar included. */
  def windowHandle: Ptr[GtkWidget] = GtkApp.windowHandle

  /** Every mounted page's content, bottom first. */
  def pageHandles: Seq[Ptr[GtkWidget]] = GtkApp.pageHandles

  /** How many pages the navigation container itself holds. */
  def containerDepth: Int = GtkApp.containerDepth

  /** The title of the page the container shows, asked of the container. */
  def visiblePageTitle: String = GtkApp.visiblePageTitle

  /** Click a header-bar action by label. For self-tests: a real `clicked` emission on the real button, not a call to
    * the handler behind it.
    */
  def clickHeaderAction(label: String): Boolean =
    GtkApp.actionIds.keys
      .find(b => labelTexts(b).contains(label) || allTexts(b).contains(label))
      .exists { b => click(b); true }

  /** Activate a context-menu item by label, inside the given popover.
    *
    * Emits `clicked` on the real `GtkButton` the renderer built, so the item's own closure runs through the handle
    * table exactly as a user's click would — rather than the test reaching past the renderer and calling the callback
    * directly, which would prove nothing about the wiring.
    */
  def clickMenuItem(
    popover: Ptr[GtkWidget],
    label:   String
  ): Boolean =
    findAll(popover)(w => allTexts(w).contains(label) && isButton(w)).headOption
      .exists { b => click(b); true }

  /** Goes back through the container, as a swipe or its own button does. */
  def popByGesture(): Boolean = GtkApp.popByGesture()

  /** Turns the push and pop animations on or off. A popped page is freed when its animation ends, which never happens
    * while the window is not drawn.
    */
  def animateTransitions(on: Boolean): Unit = GtkApp.animateTransitions(on)

  /** The icon-theme name an [[Icon]] is drawn with. */
  def iconName(icon: Icon): String = GtkIcons.name(icon)

  /** A renderer of its own, for mounting a tree beside the app's. */
  def newRenderer(): GtkRenderer = GtkRenderer()

  private def isA(
    widget: Ptr[GtkWidget],
    tpe:    GType
  ): Boolean =
    widget != null &&
      g_type_check_instance_is_a(widget.asInstanceOf[Ptr[GTypeInstance]], tpe)
        .asInstanceOf[CInt] != 0

  /** How many stylesheets this renderer wrote that GTK could not parse. Should be zero.
    *
    * Exposed here rather than from `Handles`, which is `private[gtk]` and should stay that way: this is a question a
    * self-test asks of the toolkit, which is what `GtkInspect` is for.
    *
    * Why it is a counter and not a log grep: GTK reports bad CSS with a `Gtk-WARNING` and then carries on with whatever
    * parsed. The renderer asked for CSS nesting, which GTK4 does not support, from the day theming landed — 26 warnings
    * per run of the demo, the child rule silently discarded, and nothing failed, because the self-tests grep for
    * `Gtk-CRITICAL` (#30).
    */
  def cssParseErrors: Long = Handles.cssParseErrors

  /** Callbacks the handle table is holding right now.
    *
    * A `destroy` that forgets to release an id leaves its closure here for the life of the process, and the closure can
    * capture a whole subtree. Comparing the count across a mount-then-unmount is the cheap way to notice; `valueIds`
    * leaked from the day `Slider` landed and nothing saw it.
    */
  def liveCallbacks: Int = Handles.liveCount

  /** The app's renderer, for mounting a tree beside the app's. */
  def renderer: GtkRenderer = GtkApp.liveRenderer

  /** Entries across the renderer's per-handle tables; must come back down when widgets are destroyed. */
  def rendererEntries: Int = GtkApp.liveRenderer.tableEntries

  /** The stylesheet for the colours an app gave a widget, if it gave any. */
  def colourSheet(widget: Ptr[GtkWidget]): Option[String] = GtkApp.liveRenderer.colourSheetOf(widget)

  /** CSS providers on the display, one for each set of colours in use; it must fall when themed widgets go. */
  def liveCssProviders: Int = Handles.cssProvidersLive.get()

  /** Bind, unbind and teardown callbacks held for mounted LazyColumns — three each, and two more for one with headings.
    */
  def liveListBinders: Int = Handles.listBinderCount

  /** Whether the pointer still refers to a live `GtkWidget`.
    *
    * On a toolkit where a container owns its children, freeing a container frees its descendants, so a renderer can be
    * handed a pointer the toolkit has already reclaimed.
    */
  def isLabel(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_label_get_type())

  /** Whether a screen reader counts it as a heading. */
  def isHeading(widget: Ptr[GtkWidget]): Boolean =
    gtk_accessible_get_accessible_role(widget.asInstanceOf[Ptr[GtkAccessible]]) ==
      GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_HEADING

  /** Whether a screen reader is told that `widget` is a button, and Tab stops on it. */
  def isPressable(widget: Ptr[GtkWidget]): Boolean =
    gtk_accessible_get_accessible_role(widget.asInstanceOf[Ptr[GtkAccessible]]) ==
      GtkAccessibleRole.GTK_ACCESSIBLE_ROLE_BUTTON && gtk_widget_get_focusable(widget).asInstanceOf[CInt] != 0

  def parent(widget: Ptr[GtkWidget]): Ptr[GtkWidget] = gtk_widget_get_parent(widget)

  def focus(widget: Ptr[GtkWidget]): Boolean = gtk_widget_grab_focus(widget).asInstanceOf[CInt] != 0

  def isEntry(widget:   Ptr[GtkWidget]): Boolean = isA(widget, gtk_entry_get_type())
  def isSwitch(widget:  Ptr[GtkWidget]): Boolean = isA(widget, gtk_switch_get_type())
  def isSpinner(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_spinner_get_type())

  def isProgressBar(widget: Ptr[GtkWidget]): Boolean =
    isA(widget, gtk_progress_bar_get_type())

  def isScale(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_scale_get_type())

  /** A context menu's popover. Parented to its widget but not in the parent box's child list, so it is reachable by
    * walking and invisible to a child count — which is the distinction a `ContextMenu` prop is meant to have.
    */
  def isPopover(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_popover_get_type())

  def isPicture(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_picture_get_type())

  /** (hexpand, vexpand) as GTK has them. */
  def expands(widget: Ptr[GtkWidget]): (Boolean, Boolean) =
    (gtk_widget_get_hexpand(widget).asInstanceOf[CInt] != 0, gtk_widget_get_vexpand(widget).asInstanceOf[CInt] != 0)

  /** The widget's start margin, which is where padding lands on GTK. */
  def marginStart(widget: Ptr[GtkWidget]): Int = gtk_widget_get_margin_start(widget)

  /** A label's horizontal alignment, 0.0 to 1.0. */
  def labelXAlign(widget: Ptr[GtkWidget]): Float = gtk_label_get_xalign(widget.asInstanceOf[Ptr[GtkLabel]])

  /** Repeating timers the renderer is running — an indeterminate progress bar holds one. */
  def liveTimers: Int = Handles.repeatingCount

  /** The picture's content fit, by name, and whether it has something to paint. */
  def pictureState(widget: Ptr[GtkWidget]): (String, Boolean) = {
    val p = widget.asInstanceOf[Ptr[GtkPicture]]
    val fit = gtk_picture_get_content_fit(p) match {
      case GtkContentFit.GTK_CONTENT_FIT_CONTAIN    => "Contain"
      case GtkContentFit.GTK_CONTENT_FIT_COVER      => "Cover"
      case GtkContentFit.GTK_CONTENT_FIT_FILL       => "Fill"
      case GtkContentFit.GTK_CONTENT_FIT_SCALE_DOWN => "ScaleDown"
      case _                                        => "?"
    }
    (fit, gtk_picture_get_paintable(p) != null)
  }

  def scaleValue(widget: Ptr[GtkWidget]): Double =
    gtk_range_get_value(widget.asInstanceOf[Ptr[GtkRange]])

  /** False for a `SecureField`: the characters are there but GTK does not draw them. */
  def entryVisible(widget: Ptr[GtkWidget]): Boolean =
    gtk_entry_get_visibility(widget.asInstanceOf[Ptr[GtkEntry]]).asInstanceOf[CInt] != 0

  /** What GTK's input method is told a text field is for: its purpose and its hints, as GTK's own numbers. */
  def entryInput(widget: Ptr[GtkWidget]): (Long, Long) = {
    val e = widget.asInstanceOf[Ptr[GtkEntry]]
    (
      gtk_entry_get_input_purpose(e).asInstanceOf[CUnsignedInt].toLong,
      gtk_entry_get_input_hints(e).asInstanceOf[CUnsignedInt].toLong
    )
  }

  /** Runs the action behind keyboard shortcut `keys` — `<Control>r` — of `widget` or anything in it, as GTK does when
    * the keys are pressed. False when none is there or it was refused. GTK 4 has no public way to make a key event, so
    * the route from the keyboard to here is GTK's own and not covered.
    */
  def pressShortcut(
    widget: Ptr[GtkWidget],
    keys:   String
  ): Boolean = {
    import sn.gnome.gio.internal.{GListModel, g_list_model_get_item, g_list_model_get_n_items}
    def items(model: Ptr[GListModel]): List[Ptr[Byte]] = {
      val n = g_list_model_get_n_items(model).asInstanceOf[UInt].toInt
      (0 until n).toList
        .map(i =>
          g_list_model_get_item(model, i.toUInt.asInstanceOf[sn.gnome.glib.internal.guint]).asInstanceOf[Ptr[Byte]]
        )
    }
    val shortcuts = for {
      w          <- findAll(widget)(_ => true)
      controller <- items(gtk_widget_observe_controllers(w))
      if isA(controller.asInstanceOf[Ptr[GtkWidget]], gtk_shortcut_controller_get_type())
      item <- items(controller.asInstanceOf[Ptr[GListModel]])
      shortcut = item.asInstanceOf[Ptr[GtkShortcut]]
      if fromCString(gtk_shortcut_trigger_to_string(gtk_shortcut_get_trigger(shortcut))) == keys
    } yield (w, shortcut)
    shortcuts.exists { case (w, shortcut) =>
      gtk_shortcut_action_activate(
        gtk_shortcut_get_action(shortcut),
        GtkShortcutActionFlags.GTK_SHORTCUT_ACTION_EXCLUSIVE,
        w,
        null
      ).asInstanceOf[CInt] != 0
    }
  }

  /** Whether a spinner shows and turns in `widget`. */
  def isSpinning(widget: Ptr[GtkWidget]): Boolean =
    findAll(widget)(w => isA(w, gtk_spinner_get_type())).exists(w =>
      isMapped(w) && gtk_spinner_get_spinning(w.asInstanceOf[Ptr[GtkSpinner]]).asInstanceOf[CInt] != 0
    )

  /** Whether it is really drawn: visible itself, and in nothing hidden. */
  def isMapped(widget: Ptr[GtkWidget]): Boolean = gtk_widget_get_mapped(widget).asInstanceOf[CInt] != 0

  def isVisible(widget: Ptr[GtkWidget]): Boolean = gtk_widget_get_visible(widget).asInstanceOf[CInt] != 0

  /** A TextArea's `GtkTextView`. */
  def isTextView(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_text_view_get_type())

  def areaText(view: Ptr[GtkWidget]): String = TextAreas.read(view.asInstanceOf[Ptr[GtkTextView]])

  /** Types at the caret. */
  def typeText(
    view: Ptr[GtkWidget],
    text: String
  ): Unit =
    Zone(
      gtk_text_buffer_insert_at_cursor(
        gtk_text_view_get_buffer(view.asInstanceOf[Ptr[GtkTextView]]),
        toCString(text),
        -1
      )
    )

  /** How tall a TextArea is, and how much taller than that its text is. */
  def areaHeight(view: Ptr[GtkWidget]): (Int, Double) = {
    val v = gtk_scrollable_get_vadjustment(view.asInstanceOf[Ptr[GtkScrollable]])
    (gtk_widget_get_height(view), gtk_adjustment_get_upper(v) - gtk_adjustment_get_page_size(v))
  }

  /** An entry's hint, shown while it is empty. */
  def placeholder(widget: Ptr[GtkWidget]): String = {
    val s = gtk_entry_get_placeholder_text(widget.asInstanceOf[Ptr[GtkEntry]])
    if s == null then "" else fromCString(s)
  }

  /** Whether the window's keyboard focus is on `widget` or inside it. */
  def hasFocus(widget: Ptr[GtkWidget]): Boolean = {
    val root = gtk_widget_get_root(widget)
    val focus = if root == null then null else gtk_root_get_focus(root)
    focus != null && (focus == widget || gtk_widget_is_ancestor(focus, widget).asInstanceOf[CInt] != 0)
  }

  /** Return in a text field: "activate" on the GtkText inside the entry, which is where the key arrives. */
  def activate(entry: Ptr[GtkWidget]): Unit =
    Zone(
      sn.gnome.gobject.internal.g_signal_emit_by_name(
        gtk_editable_get_delegate(entry.asInstanceOf[Ptr[GtkEditable]]).asInstanceOf[sn.gnome.glib.internal.gpointer],
        toCString("activate").asInstanceOf[Ptr[sn.gnome.glib.internal.gchar]]
      )
    )

  /** Whether the user can use it: on itself, and so is everything around it. */
  def isSensitive(widget: Ptr[GtkWidget]): Boolean = gtk_widget_is_sensitive(widget).asInstanceOf[CInt] != 0

  /** Every descendant for which `p` holds, in tree order. */
  def findAll(widget: Ptr[GtkWidget])(p: Ptr[GtkWidget] => Boolean): List[Ptr[GtkWidget]] = {
    val here = if p(widget) then List(widget) else Nil
    here ++ children(widget).flatMap(c => findAll(c)(p))
  }

  /** What the switch actually shows, read back out of GTK rather than out of the signal that drove it — which is the
    * only way to know the renderer wrote it.
    */
  def switchActive(widget: Ptr[GtkWidget]): Boolean =
    gtk_switch_get_active(widget.asInstanceOf[Ptr[GtkSwitch]]).asInstanceOf[CInt] != 0

  def progressFraction(widget: Ptr[GtkWidget]): Double =
    gtk_progress_bar_get_fraction(widget.asInstanceOf[Ptr[GtkProgressBar]])

  /** Direct children of `widget`, in GTK's own order. */
  def children(widget: Ptr[GtkWidget]): List[Ptr[GtkWidget]] = {
    val out = scala.collection.mutable.ListBuffer.empty[Ptr[GtkWidget]]
    var child = gtk_widget_get_first_child(widget)
    while (child != null) {
      out += child
      child = gtk_widget_get_next_sibling(child)
    }
    out.toList
  }

  /** The width GTK would give `widget` if nothing constrained it.
    *
    * A horizontal scroller is doing its job exactly when its own natural width is far below its content's: the content
    * overflows, and the viewport asks for a fraction of it rather than forcing the window wider or clipping the
    * surplus.
    */
  def naturalWidth(widget: Ptr[GtkWidget]): Int = natural(widget, GtkOrientation.GTK_ORIENTATION_HORIZONTAL)

  def naturalHeight(widget: Ptr[GtkWidget]): Int = natural(widget, GtkOrientation.GTK_ORIENTATION_VERTICAL)

  private def natural(
    widget: Ptr[GtkWidget],
    axis:   GtkOrientation
  ): Int = {
    val zone = scala.scalanative.unsafe.Zone.open()
    try {
      given Zone = zone
      val min = alloc[CInt](1)
      val nat = alloc[CInt](1)
      gtk_widget_measure(widget, axis, -1, min, nat, null, null)
      !nat
    } finally zone.close()
  }

  /** Route every link opened from here on into the returned buffer instead of to the desktop.
    *
    * A self-test that clicks a link must not launch a browser on the machine it runs on, so this records what *would*
    * have opened. It proves the click reaches the URL; that `GtkUriLauncher` then opens it is the platform's half, and
    * is not exercised by any self-test.
    */
  def interceptUrls(): scala.collection.mutable.Buffer[String] = {
    val opened = scala.collection.mutable.Buffer.empty[String]
    UrlOpener.replace(
      (
        url,
        _
      ) => opened += url
    )
    opened
  }

  /** Emit a button's "clicked" signal, as a real click does — through the handler GTK has connected, not by calling
    * ours. On a `GtkToggleButton` that is what toggles it.
    *
    * Not `gtk_widget_activate`, which on a button plays the pressed animation and emits "clicked" about 250 ms *later*:
    * a check that reads straight afterwards sees nothing.
    */
  def click(widget: Ptr[GtkWidget]): Unit =
    Zone(
      sn.gnome.gobject.internal.g_signal_emit_by_name(
        widget.asInstanceOf[sn.gnome.glib.internal.gpointer],
        toCString("clicked").asInstanceOf[Ptr[sn.gnome.glib.internal.gchar]]
      )
    )

  /** Every top-level window titled `title`: a presented sheet is one, outside the main window's tree. */
  def windowsTitled(title: String): List[Ptr[GtkWidget]] = {
    val model = gtk_window_get_toplevels().asInstanceOf[Ptr[sn.gnome.gio.internal.GListModel]]
    val n = sn.gnome.gio.internal.g_list_model_get_n_items(model).asInstanceOf[scala.scalanative.unsigned.UInt].toInt
    (0 until n).toList.flatMap { i =>
      val w = sn.gnome.gio.internal
        .g_list_model_get_item(model, i.toUInt.asInstanceOf[sn.gnome.glib.internal.guint])
        .asInstanceOf[Ptr[GtkWidget]]
      // get_item returns a new reference; the toplevels list keeps its own.
      sn.gnome.gobject.internal.g_object_unref(w.asInstanceOf[sn.gnome.glib.internal.gpointer])
      val t = gtk_window_get_title(w.asInstanceOf[Ptr[GtkWindow]])
      if t != null && fromCString(t.asInstanceOf[CString]) == title && gtk_widget_get_visible(w).asInstanceOf[CInt] != 0
      then List(w)
      else Nil
    }
  }

  /** Asks a window to close the way its close button does: GTK emits close-request, and whatever handles it decides. */
  def requestClose(window: Ptr[GtkWidget]): Unit = gtk_window_close(window.asInstanceOf[Ptr[GtkWindow]])

  /** Sets an entry's text the way the renderer does, with `gtk_editable_set_text`. GTK emits "changed" before this
    * returns, so the renderer's handler runs *inside* the caller's Scala frame — the nested host → Scala entry that
    * `GcState.guarded` must survive.
    */
  def setEntryText(
    widget: Ptr[GtkWidget],
    text:   String
  ): Unit =
    Zone(gtk_editable_set_text(widget.asInstanceOf[Ptr[GtkEditable]], toCString(text)))

  def hasCssClass(
    widget: Ptr[GtkWidget],
    name:   String
  ): Boolean =
    Zone(gtk_widget_has_css_class(widget, toCString(name)).asInstanceOf[CInt] != 0)

  def isToggleButton(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_toggle_button_get_type())

  def toggleActive(widget: Ptr[GtkWidget]): Boolean =
    gtk_toggle_button_get_active(widget.asInstanceOf[Ptr[GtkToggleButton]]).asInstanceOf[CInt] != 0

  def isCheckButton(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_check_button_get_type())

  def checkActive(widget: Ptr[GtkWidget]): Boolean =
    gtk_check_button_get_active(widget.asInstanceOf[Ptr[GtkCheckButton]]).asInstanceOf[CInt] != 0

  /** What a user's click does to a check button: makes it active, which in a group deactivates the others. */
  def checkClick(widget: Ptr[GtkWidget]): Unit =
    gtk_check_button_set_active(widget.asInstanceOf[Ptr[GtkCheckButton]], Handles.gbool(true))

  def isSpinButton(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_spin_button_get_type())

  def spinValue(widget: Ptr[GtkWidget]): Double = gtk_spin_button_get_value(widget.asInstanceOf[Ptr[GtkSpinButton]])

  /** The text the spin button shows. */
  def spinText(widget: Ptr[GtkWidget]): String =
    fromCString(gtk_editable_get_text(widget.asInstanceOf[Ptr[GtkEditable]]))

  /** What its + (`forward`) or − does: one step, through GTK's own spin. */
  def spinStep(
    widget:  Ptr[GtkWidget],
    forward: Boolean
  ): Unit =
    gtk_spin_button_spin(
      widget.asInstanceOf[Ptr[GtkSpinButton]],
      if forward then GtkSpinType.GTK_SPIN_STEP_FORWARD else GtkSpinType.GTK_SPIN_STEP_BACKWARD,
      0.0
    )

  def isMenuButton(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_menu_button_get_type())

  def menuButtonLabel(widget: Ptr[GtkWidget]): String = {
    val l = gtk_menu_button_get_label(widget.asInstanceOf[Ptr[GtkMenuButton]])
    if l == null then "" else fromCString(l)
  }

  /** A `DatePicker`'s calendar: the child of its menu button's popover, which is not in the widget tree a walk from the
    * root sees until it is opened.
    */
  def calendarOf(menuButton: Ptr[GtkWidget]): Option[Ptr[GtkWidget]] = {
    val popover = gtk_menu_button_get_popover(menuButton.asInstanceOf[Ptr[GtkMenuButton]])
    if popover == null then None
    else Option(gtk_popover_get_child(popover)).filter(c => isA(c, gtk_calendar_get_type()))
  }

  /** The date the calendar shows, as (year, month 1-12, day). */
  def calendarDate(calendar: Ptr[GtkWidget]): (Int, Int, Int) = {
    val c = calendar.asInstanceOf[Ptr[GtkCalendar]]
    (gtk_calendar_get_year(c), gtk_calendar_get_month(c) + 1, gtk_calendar_get_day(c))
  }

  /** Choose a day as a click on it does: move the calendar there and emit "day-selected", which is the signal a click
    * on a day emits — so the renderer's own handler is what reports it.
    */
  def chooseDay(
    calendar: Ptr[GtkWidget],
    year:     Int,
    month:    Int,
    day:      Int
  ): Unit = {
    val c = calendar.asInstanceOf[Ptr[GtkCalendar]]
    gtk_calendar_set_day(c, 1)
    gtk_calendar_set_year(c, year)
    gtk_calendar_set_month(c, month - 1)
    gtk_calendar_set_day(c, day)
    Zone(
      sn.gnome.gobject.internal.g_signal_emit_by_name(
        calendar.asInstanceOf[sn.gnome.glib.internal.gpointer],
        toCString("day-selected").asInstanceOf[Ptr[sn.gnome.glib.internal.gchar]]
      )
    )
  }

  def isButton(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_button_get_type())

  def isGrid(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_grid_get_type())

  /** A `TabView`'s stack. */
  def isViewStack(widget: Ptr[GtkWidget]): Boolean =
    isA(widget, sn.gnome.adwaita.internal.adw_view_stack_get_type())

  /** A `TabView`'s switcher bar, whose buttons are what a user clicks. */
  def isViewSwitcherBar(widget: Ptr[GtkWidget]): Boolean =
    isA(widget, sn.gnome.adwaita.internal.adw_view_switcher_bar_get_type())

  /** Each page of a stack as (title, icon name, page widget), in the stack's own order. */
  def stackPages(stack: Ptr[GtkWidget]): List[(String, String, Ptr[GtkWidget])] =
    children(stack).map { child =>
      val page = sn.gnome.adwaita.internal.adw_view_stack_get_page(
        stack.asInstanceOf[Ptr[sn.gnome.adwaita.internal.AdwViewStack]],
        child
      )
      def str(c: CString) = if c == null then "" else fromCString(c)
      (
        str(sn.gnome.adwaita.internal.adw_view_stack_page_get_title(page).asInstanceOf[CString]),
        str(sn.gnome.adwaita.internal.adw_view_stack_page_get_icon_name(page).asInstanceOf[CString]),
        child
      )
    }

  def visiblePage(stack: Ptr[GtkWidget]): Ptr[GtkWidget] =
    sn.gnome.adwaita.internal.adw_view_stack_get_visible_child(
      stack.asInstanceOf[Ptr[sn.gnome.adwaita.internal.AdwViewStack]]
    )

  /** The icon name a button shows, or "" for none. */
  def buttonIconName(widget: Ptr[GtkWidget]): String = {
    val n = gtk_button_get_icon_name(widget.asInstanceOf[Ptr[GtkButton]])
    if n == null then "" else fromCString(n)
  }

  def tooltip(widget: Ptr[GtkWidget]): String = {
    val t = gtk_widget_get_tooltip_text(widget)
    if t == null then "" else fromCString(t)
  }

  /** Whether the icon theme in use can draw `name` — asked of the theme, not of a list, so a name that the user's theme
    * lacks fails here rather than drawing GTK's missing-image icon.
    */
  def themeHasIcon(
    widget: Ptr[GtkWidget],
    name:   String
  ): Boolean =
    Zone(
      gtk_icon_theme_has_icon(gtk_icon_theme_get_for_display(gtk_widget_get_display(widget)), toCString(name))
        .asInstanceOf[CInt] != 0
    )

  /** Where a `Grid` put a cell, as (column, row), read back from GTK rather than computed. */
  def gridCell(
    grid:  Ptr[GtkWidget],
    child: Ptr[GtkWidget]
  ): (Int, Int) = {
    val zone = scala.scalanative.unsafe.Zone.open()
    try {
      given Zone = zone
      val col = alloc[CInt](1)
      val row = alloc[CInt](1)
      gtk_grid_query_child(grid.asInstanceOf[Ptr[GtkGrid]], child, col, row, null, null)
      (!col, !row)
    } finally zone.close()
  }

  /** A `ZStack`, or the overlay a `TextArea` shows its placeholder in. */
  /** `look` with `widget` laid out right to left, at once and at the size it has; then it is put back. */
  def rightToLeft[A](widget: Ptr[GtkWidget])(look: => A): A = {
    def lay(direction: GtkTextDirection): Unit = {
      gtk_widget_set_direction(widget, direction)
      gtk_widget_allocate(widget, gtk_widget_get_width(widget), gtk_widget_get_height(widget), -1, null)
    }
    lay(GtkTextDirection.GTK_TEXT_DIR_RTL)
    try look
    finally {
      lay(GtkTextDirection.GTK_TEXT_DIR_NONE)
      gtk_widget_queue_allocate(gtk_widget_get_parent(widget))
    }
  }

  /** Where `child` is in `parent`: x, y, width and height. */
  def boundsIn(
    parent: Ptr[GtkWidget],
    child:  Ptr[GtkWidget]
  ): (Double, Double, Double, Double) = {
    val r = stackalloc[sn.gnome.graphene.internal.graphene_rect_t]()
    val _ = gtk_widget_compute_bounds(child, parent, r)
    val f = r.asInstanceOf[Ptr[Float]]
    (f(0).toDouble, f(1).toDouble, f(2).toDouble, f(3).toDouble)
  }

  def isOverlay(widget: Ptr[GtkWidget]): Boolean = isA(widget, gtk_overlay_get_type())

  /** Where a ZStack placed `widget`, as the contract's names for it, horizontal then vertical. */
  def placement(widget: Ptr[GtkWidget]): (String, String) = {
    def name(a: GtkAlign): String =
      if a == GtkAlign.GTK_ALIGN_START then "Start"
      else if a == GtkAlign.GTK_ALIGN_CENTER then "Center"
      else if a == GtkAlign.GTK_ALIGN_END then "End"
      else "other"
    (name(gtk_widget_get_halign(widget)), name(gtk_widget_get_valign(widget)))
  }

  /** The first descendant that is a `GtkScrolledWindow`, in tree order. */
  def findScroller(widget: Ptr[GtkWidget]): Option[Ptr[GtkWidget]] =
    if isA(widget, gtk_scrolled_window_get_type()) then Some(widget)
    else children(widget).view.flatMap(findScroller).headOption

  /** Every piece of text in the subtree, in tree order: label text, the label of a button (which GTK nests as a child
    * `GtkLabel`), and the contents of a text entry.
    *
    * Entries are checked *before* recursing: a `GtkEntry` has internal children of its own, and walking into them would
    * report its private structure instead of its value.
    */
  def allTexts(widget: Ptr[GtkWidget]): List[String] =
    if isEntry(widget) then {
      val t = gtk_editable_get_text(widget.asInstanceOf[Ptr[GtkEditable]])
      if t == null then Nil else List(fromCString(t))
    } else {
      val kids = children(widget)
      if kids.nonEmpty then kids.flatMap(allTexts)
      else if isLabel(widget) then {
        val t = gtk_label_get_text(widget.asInstanceOf[Ptr[GtkLabel]])
        if t == null then Nil else List(fromCString(t))
      } else Nil
    }

  /** Label text of each direct child that is a label, in order. */
  def labelTexts(widget: Ptr[GtkWidget]): List[String] =
    children(widget).filter(isLabel).flatMap { c =>
      val t = gtk_label_get_text(c.asInstanceOf[Ptr[GtkLabel]])
      if t == null then None else Some(fromCString(t))
    }

}
