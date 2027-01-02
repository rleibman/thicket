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

package thicket.tools.shim

/** The Scala ⇄ Apple ABI, described once.
  *
  * Three artefacts have to agree on every one of these functions, exactly:
  *
  *   - `shim/include/thicket_apple.h` — what sn-bindgen reads,
  *   - `shim/Sources/Shim+AppKit.swift` and `Shim+UIKit.swift` — the `@_cdecl` signatures,
  *   - `src/main/scala/.../Shim.scala` — the `@extern` bindings.
  *
  * The header and the Scala externs are generated from this (`sbt shimGen/run`); the two Swift shims are hand-written
  * and checked against it. Before that, all four were hand-written: at 34 functions, 136 places to get right. A
  * disagreement between them is not a compile error on either side: it is a silent ABI mismatch that reads a garbage
  * register at runtime, on a phone. That — not the line count — is what this description exists to remove.
  *
  * **What this does not describe.** Function *bodies*. Measured on the two shims that exist: 80 generatable signature
  * lines against 211 hand-written body lines each, and of the 34 shared functions only 7 have byte-identical bodies.
  * The bodies are real AppKit and UIKit logic — `NSImageView.imageScaling` is not `UIView.contentMode`,
  * `placeholderString` is not `placeholder` — and pretending otherwise would produce a generator that emits code nobody
  * wants. See `docs/13-phases.md` §13.3.
  */
object Abi {

  /** A C type, as it appears at this boundary.
    *
    * Deliberately small: every type here is a scalar, a pointer to a scalar, or an opaque handle. **No struct crosses
    * this boundary by value** — Scala Native returns a small struct from a `CFuncPtr` in the wrong registers, silently,
    * on both x86-64 (S4) and arm64 with a *different* wrong answer (S3). `NSRect` is flattened to four doubles and
    * sizes come back through out-parameters.
    */
  enum CType {

    case Void
    case I32
    case I64
    case F64

    /** `const char *` — a NUL-terminated string owned by the caller. */
    case Str

    /** `const uint8_t *` — always paired with a length parameter. */
    case Bytes

    /** `double *` — an out-parameter, because a returned struct is not safe here. */
    case OutF64

    /** `sui_handle`: an opaque retained view pointer. */
    case Handle

    /** The three callback shapes. The context is `int64_t`, never `void *`: callbacks cannot close over state, so each
      * carries a handle-table id, and a numeric context avoids the `Long`⇄`Ptr` laundering that S7 found throws at
      * runtime.
      */
    case VoidCb, TextCb, BoolCb

    /** The row-binding callback, and the only one that returns a value. A returned *pointer* is a single register; what
      * S4 and S3 found silently broken was a returned small struct.
      */
    case RowCb

    /** A slider's value, in the app's own units. */
    case ValueCb

    /** A small integer — the depth the platform popped a navigation stack to. */
    case IntCb

    /** A motion sample, three doubles (`thicket-motion-ios`, #120): passed as three scalars, never as a struct. */
    case Vec3Cb

  }

  /** What a type is *at the ABI*, as opposed to what it is called.
    *
    * `sui_handle` and `const uint8_t *` are different types in C and in Swift, and the same machine word in Scala
    * Native — `Ptr[Byte]` is what both bind to, and there is no `Ptr[UByte]` variant that would land in a different
    * register. So a check that demanded the Scala side distinguish them would be demanding a distinction that does not
    * exist, and would report a false positive forever.
    *
    * This is the level at which a mismatch actually costs something: an `Int32` where the other side expects an
    * `Int64`, or a scalar where it expects a pointer, links cleanly and reads the wrong register at runtime.
    */
  enum Repr { case I32, I64, F64, Pointer, FnPointer, Void }

  extension (t: CType) {

    def repr: Repr =
      t match {
        case CType.Void => Repr.Void
        case CType.I32  => Repr.I32
        case CType.I64  => Repr.I64
        case CType.F64  => Repr.F64

        case CType.Str | CType.Bytes | CType.OutF64 | CType.Handle => Repr.Pointer
        case CType.VoidCb | CType.TextCb | CType.BoolCb | CType.RowCb | CType.ValueCb | CType.IntCb | CType.Vec3Cb =>
          Repr.FnPointer
      }

  }

  import CType.*

  final case class Param(
    name: String,
    tpe:  CType
  )

  /** One function at the boundary.
    *
    * `blocking` marks a call that can park its thread in native code for a long time (`thk_http_wait`). Its Scala
    * extern is emitted with Scala Native's `@blocking`, which marks the thread Unmanaged for the call's duration, so a
    * collection started by another thread does not wait for it to come back.
    */
  final case class Fn(
    name:     String,
    ret:      CType,
    params:   List[Param],
    doc:      String = "",
    blocking: Boolean = false
  ) {

    def arity: Int = params.length

  }

  private[shim] def p(
    n: String,
    t: CType
  ) = Param(n, t)

  /** A handle-taking setter, which is most of the surface. */
  private def setter(
    name: String,
    rest: (String, CType)*
  ): Fn =
    Fn(
      name,
      Void,
      p("h", Handle) :: rest.toList.map(
        (
          n,
          t
        ) => p(n, t)
      )
    )

  /** Grouped exactly as the C header groups them, because the header is generated from this and a diff that reorders
    * everything is a diff nobody reads.
    */
  val lifecycle: List[Fn] = List(
    Fn(
      "sui_app_start",
      Void,
      List(p("width", I32), p("height", I32), p("title", Str), p("ready", VoidCb), p("ctx", I64))
    ),
    Fn("sui_root_view", Handle, Nil),
    Fn(
      "sui_on_link",
      Void,
      List(p("cb", TextCb), p("ctx", I64)),
      doc = "The user followed a link to the app. One that started the app is kept, and told at once."
    ),
    Fn(
      "sui_set_screens",
      Void,
      List(p("screens", Str)),
      doc = "The open screens, for the system to keep while the app is closed in the background. UIKit only."
    ),
    Fn(
      "sui_saved_screens",
      Str,
      Nil,
      doc = "What sui_set_screens was last given before the system closed the app; null when it starts afresh."
    ),
    Fn(
      "sui_platform",
      Str,
      Nil,
      doc = "Which toolkit this shim was built for: \"appkit\" or \"uikit\". A string that lives as\n" +
        "   long as the process, not the scratch buffer. The renderer's `platform` (#79)."
    ),
    Fn("sui_window_set_title", Void, List(p("title", Str))),
    Fn(
      "sui_resource_path",
      Str,
      List(p("path", Str)),
      doc = "Where a relative path of the app's own is: as given when it exists from the working\n" +
        "   directory, otherwise inside the app bundle's resources — the lookup ImageSource.FromFile\n" +
        "   makes. An iOS app's working directory is `/`, so its files are only in the bundle (#73)."
    ),
    Fn(
      "sui_image_decodes",
      I32,
      List(p("data", Bytes), p("length", I32)),
      doc = "1 when the platform's image class decodes these bytes (NSImage(data:), UIImage(data:)),\n" +
        "   else 0. For a host choosing a format: NSImage takes SVG on macOS 14+ but not 13 (#85)."
    )
  )

  /** One `sui_create` kind code, and the view each toolkit builds for it.
    *
    * This is where per-platform widget *choice* is expressed, not only per-platform naming: kind 5 is a checkbox on the
    * Mac and a captioned switch on iOS, because UIKit has no checkbox. The strings are the Swift construction each
    * shim's `case` must contain — `NSButton( checkboxWithTitle:` and `CheckboxView(` — and ConsistencySpec reads both
    * `sui_create` bodies to check it does. So a shim that quietly builds a different widget, or handles a code this
    * table does not know, fails on any machine.
    *
    * `None` is a code that is reserved and not built by that shim (write it as `Kind(code, name, None, None, why)`).
    * **What happens to one (D9, #74):** the generated `ShimKind.unbuilt` lists it, and `AppleRenderer` never sends it
    * to the shim. It builds a Column labelled "<Kind> is not built on AppKit yet" (or UIKit) instead, holding the
    * kind's children, and under a self-test it throws, so CI fails by name. Before #74 the shim's `default:` branch
    * built a plain view: a "TabView" stacked its tabs' children silently on UIKit, and on AppKit the run died with
    * "uncaught foreign exception" and no reason (#72).
    */
  final case class Kind(
    code:    Int,
    name:    String,
    appKit:  Option[String],
    uiKit:   Option[String],
    comment: String = ""
  )

  private def built(
    code:    Int,
    name:    String,
    appKit:  String,
    uiKit:   String,
    comment: String = ""
  ) = Kind(code, name, Some(appKit), Some(uiKit), comment)

  val kinds: List[Kind] = List(
    built(0, "Column", "TapView(", "StackView("),
    built(1, "Row", "TapView(", "StackView("),
    built(
      2,
      "Label",
      "LabelField(labelWithString:",
      "TextLabel(",
      "an NSTextField / UILabel that keeps its Alignment"
    ),
    built(
      3,
      "Button",
      "NSButton(title:",
      "titleButton(",
      "UIKit: a UIButton whose title wraps, at least 44 pt high"
    ),
    built(
      4,
      "TextField",
      "PlainField(string:",
      "EditField(",
      "an NSTextField / a UITextField that takes the focus once shown"
    ),
    built(
      5,
      "Checkbox",
      "NSButton(checkboxWithTitle:",
      "CheckboxView(",
      "UIKit has no checkbox: a control with a box and its words"
    ),
    built(6, "Scroll", "ScrollView(", "ScrollView(", "vertical"),
    built(7, "Divider", "NSBox(", "UIView(", "the shims' default: branch"),
    built(8, "Image", "ImageView(", "ImageView("),
    built(9, "Toggle", "NSSwitch(", "UISwitch(", "no label: the caption is a sibling"),
    built(10, "Spacer", "NSView(", "UIView(", "grows through Prop.Grow"),
    built(11, "ProgressBar", "NSProgressIndicator(", "UIProgressView("),
    built(12, "ActivityIndicator", "NSProgressIndicator(", "UIActivityIndicatorView(", "spins while mounted"),
    built(13, "Slider", "NSSlider(", "UISlider("),
    built(14, "SecureField", "MaskedField(", "EditField(", "an NSSecureTextField; isSecureTextEntry on UIKit"),
    built(15, "ScrollHorizontal", "ScrollView(", "ScrollView(", "the axis is read at create"),
    built(16, "Alert", "AlertView(", "AlertView(", "a placeholder; NSAlert / UIAlertController at present"),
    built(17, "Sheet", "SheetView(", "SheetView(", "a container; a sheet window / a presented controller"),
    built(
      18,
      "Picker",
      "NSPopUpButton(",
      "titleButton(",
      "UIKit: a menu-backed button, not UIPickerView — that is a wheel, wrong for a short list"
    ),
    built(
      19,
      "ZStack",
      "ZStackView(",
      "ZStackView(",
      "a plain view that pins each child by constraints; later subviews draw on top"
    ),
    built(
      20,
      "SegmentedControl",
      "NSSegmentedControl(",
      "UISegmentedControl(",
      "the picker's options/selection functions drive it; native on both Apple platforms"
    ),
    built(
      21,
      "DatePicker",
      "NSDatePicker(",
      "UIDatePicker(",
      "compact on both: a text field with a calendar / .compact; the date is an epoch day at UTC"
    ),
    built(
      22,
      "Grid",
      "GridView(",
      "GridView(",
      "an NSGridView, rows rebuilt in order / UIKit has none: a layout guide per column and row"
    ),
    built(
      23,
      "IconButton",
      "NSButton(",
      "UIButton(",
      "image only, an SF Symbol: borderless on AppKit, a plain configuration on UIKit"
    ),
    built(
      24,
      "TabView",
      "TabHostView(",
      "TabHostView(",
      "an NSTabViewController, segmented control on top / a UITabBarController, a child controller"
    ),
    built(
      25,
      "Tab",
      "TabPage(",
      "TabPage(",
      "one tab: holds its one child; the title and symbol go on the item"
    ),
    built(
      26,
      "RadioGroup",
      "RadioGroupView(",
      "RadioListView(",
      "radio NSButtons in one stack / UIKit has none: a checkmark list; the picker's functions drive it"
    ),
    built(
      27,
      "Stepper",
      "StepperView(",
      "StepperView(",
      "an NSStepper / a UIStepper beside a label showing the value, which neither draws"
    ),
    // 28, not 26: #150 (RadioGroup, Stepper) is being built beside this and takes the next two.
    built(
      28,
      "Platform",
      "PlatformHost(",
      "PlatformHost(",
      "holds one view made outside the shim (sui_platform_set_view), pinned to its edges"
    ),
    built(
      29,
      "TextArea",
      "TextAreaView(",
      "TextAreaView(",
      "an NSTextView in its scroll view / a UITextView; the text field's functions drive it"
    ),
    built(
      30,
      "WrapRow",
      "WrapView(",
      "WrapView(",
      "a Row that goes on to another line; neither toolkit has one"
    )
  )

  /** The `sui_create` comment in the header, generated from [[kinds]] so the header cannot describe a different set of
    * codes from the one Scala sends.
    */
  private def kindDoc: String = {
    def show(v: Option[String]) = v.fold("-")(c => if c.endsWith("(") then s"$c)" else s"$c)")
    val rows = kinds.map { k =>
      val note = if k.comment.isEmpty then "" else s"  ${k.comment}"
      f"     ${k.code}%2d ${k.name}%-18s ${show(k.appKit)}%-30s ${show(k.uiKit)}%-16s$note".stripTrailing
    }
    ("kind: the view each toolkit builds. A different *widget* per platform is chosen here," ::
      "   not only a different name. Generated from Abi.kinds; ConsistencySpec checks both" ::
      "   shims' sui_create build what this says." ::
      "" ::
      rows).mkString("\n")
  }

  val construction: List[Fn] = List(
    Fn("sui_create", Handle, List(p("kind", I32)), doc = kindDoc),
    Fn("sui_destroy", Void, List(p("h", Handle)))
  )

  val properties: List[Fn] = List(
    setter("sui_set_text", "text"        -> Str),
    setter("sui_set_placeholder", "text" -> Str),
    setter(
      "sui_set_text_input",
      "keyboard"    -> I32,
      "capitalizes" -> I32,
      "corrects"    -> I32,
      "content"     -> I32,
      "submit"      -> I32
    ).copy(doc =
      "What a text field is for; the ordinals of Scala's enums.\n" +
        "   keyboard: 0 Text, 1 Number, 2 Decimal, 3 Phone, 4 Email, 5 Url\n" +
        "   capitalizes: 0 Automatic, 1 Off, 2 Words, 3 Sentences, 4 Characters\n" +
        "   content: 0 none, 1 Username, 2 Password, 3 NewPassword, 4 OneTimeCode, 5 EmailAddress,\n" +
        "   6 PhoneNumber, 7 PersonName, 8 StreetAddress, 9 PostalCode\n" +
        "   submit: 0 Automatic, 1 Done, 2 Go, 3 Next, 4 Search, 5 Send"
    ),
    setter("sui_set_focused", "on" -> I32).copy(
      doc = "Gives a text field the keyboard focus, once it is in a window if it is not yet, or takes it away."
    ),
    Fn("sui_is_focused", I32, List(p("h", Handle))),
    setter("sui_set_checked", "on" -> I32),
    Fn("sui_get_checked", I32, List(p("h", Handle))),
    setter("sui_set_enabled", "on" -> I32),
    setter("sui_set_spacing", "dp" -> I32),
    setter("sui_set_padding", "dp" -> I32),
    setter("sui_set_grid_columns", "count" -> I32).copy(
      doc = "How many columns a Grid's cells flow into: cell i at row i / count, column i % count."
    ),
    setter("sui_set_symbol", "name" -> Str).copy(
      doc = "An SF Symbol by name. One the SDK lacks leaves no image, which sui_get_symbol reports."
    ),
    setter("sui_set_accessible_label", "text" -> Str).copy(
      doc = "What VoiceOver announces, and the tooltip: toolTip on AppKit, a UIToolTipInteraction on UIKit. " +
        "Blank: decoration, which VoiceOver passes over."
    ),
    setter("sui_set_heading").copy(doc = "Makes a label a heading, for VoiceOver's rotor."),
    setter("sui_set_text_role", "role" -> I32).copy(doc = "role: 0 Title, 1 Body, 2 Caption"),
    setter("sui_set_text_emphasis", "emphasis" -> I32)
      .copy(doc = "emphasis: 0 Normal, 1 Secondary"),
    setter("sui_set_grow", "on" -> I32),
    setter("sui_set_align", "align" -> I32).copy(doc = "align: 0 Start, 1 Center, 2 End"),
    setter("sui_set_tint", "has" -> I32, "r" -> I32, "g" -> I32, "b" -> I32).copy(
      doc = "Colour is passed as three components plus a \"set\" flag rather than a struct:\n" +
        "   `None` means \"leave it to the platform\", which is not the same as black."
    ),
    setter("sui_set_fill", "has"         -> I32, "r"        -> I32, "g" -> I32, "b" -> I32),
    setter("sui_set_image_file", "path"  -> Str),
    setter("sui_set_image_bytes", "data" -> Bytes, "length" -> I32),
    setter("sui_clear_image"),
    setter("sui_set_content_fit", "fit" -> I32).copy(doc = "fit: 0 Contain, 1 Cover, 2 Fill"),
    setter("sui_set_safe_area", "edges" -> I32).copy(
      doc = "edges: a bitmask - 1 Top, 2 Bottom, 4 Leading, 8 Trailing. A mask rather than\n" +
        "   four flags because an app usually wants all of them or one of them, and a single\n" +
        "   int keeps it one call. 0 means honour none, which is how an app opts out again."
    ),
    setter("sui_set_progress", "has" -> I32, "fraction" -> F64).copy(
      doc = "has 0 means indeterminate, which is deliberately not the same as a fraction of 0.0.\n" +
        "   The fraction is 0.0-1.0; the shim scales it for NSProgressIndicator's 0-100."
    ),
    setter("sui_set_range", "min" -> F64, "max" -> F64)
      .copy(doc = "A slider's bounds, in the app's own units. Always arrives before sui_set_value."),
    setter("sui_set_value", "value" -> F64).copy(
      doc = "A slider's value, in the app's own units. Written only when it differs, so an\n" +
        "   app writing back what the user dragged to does not fight the drag."
    )
  )

  val events: List[Fn] = List(
    setter("sui_on_tap", "cb"         -> VoidCb, "ctx" -> I64),
    setter("sui_on_text_change", "cb" -> TextCb, "ctx" -> I64),
    setter("sui_on_submit", "cb" -> VoidCb, "ctx" -> I64).copy(doc = "Return, in a text field."),
    setter("sui_on_focus_change", "cb" -> BoolCb, "ctx" -> I64)
      .copy(doc = "A text field got the focus (1) or lost it (0), whoever moved it."),
    setter("sui_on_checked_change", "cb" -> BoolCb, "ctx"  -> I64),
    setter("sui_on_value_change", "cb"   -> ValueCb, "ctx" -> I64)
  )

  val tree: List[Fn] = List(
    Fn("sui_insert_after", Void, List(p("parent", Handle), p("child", Handle), p("after", Handle))),
    Fn("sui_remove_child", Void, List(p("parent", Handle), p("child", Handle)))
  )

  val layout: List[Fn] = List(
    Fn(
      "sui_measure",
      Void,
      List(
        p("h", Handle),
        p("maxW", F64),
        p("maxH", F64),
        p("outMinW", OutF64),
        p("outMinH", OutF64),
        p("outNatW", OutF64),
        p("outNatH", OutF64)
      ),
      doc = "Out-parameters, not a returned NSSize: see the header comment. maxW/maxH are\n" +
        "   NaN for \"unconstrained\"."
    ),
    Fn(
      "sui_set_frame",
      Void,
      List(p("h", Handle), p("x", F64), p("y", F64), p("w", F64), p("height", F64))
    )
  )

  val threading: List[Fn] = List(
    Fn("sui_run_on_main", Void, List(p("cb", VoidCb), p("ctx", I64))),
    Fn(
      "sui_run_on_main_after",
      Void,
      List(p("delay_ms", I32), p("cb", VoidCb), p("ctx", I64)),
      doc = "The same, after at least `delay_ms`. For waiting on the platform a frame at a time\n" +
        "   rather than spinning the run loop with sui_run_on_main."
    )
  )

  /** The one place control is inverted: everywhere else Scala builds a tree and the shim obeys, but a table asks for
    * the row it is about to show and recycles the ones it is not. Mirrors `GtkSignalListItemFactory`'s bind callback
    * and `BaseAdapter.getView`.
    */
  val virtualRows: List[Fn] = List(
    Fn(
      "sui_create_table",
      Handle,
      List(p("cb", RowCb), p("ctx", I64)),
      doc = "An NSTableView / UITableView inside its scroller. `cb` is called for each row" + "\n" +
        "   that becomes visible, with a recycled view or NULL. It is called with index -1 and a" + "\n" +
        "   row view when the table has let go of that view for good: RowSource.discard. NULL back."
    ),
    Fn(
      "sui_table_reload",
      Void,
      List(p("h", Handle), p("count", I32)),
      doc = "The new row count, from RowSource.onInvalidate. The sections are those added with" + "\n" +
        "   sui_table_add_section since the last call; none added, none shown."
    ),
    Fn(
      "sui_table_add_section",
      Void,
      List(p("h", Handle), p("title", Str), p("start", I32)),
      doc = "One section of the next sui_table_reload, in order: its heading, and the number of its" + "\n" +
        "   first row. A blank title has no heading. Rows are numbered without headings throughout."
    ),
    Fn(
      "sui_table_materialised",
      I32,
      List(p("h", Handle)),
      doc = "How many row views the table has been handed that it did not already hold: every row" + "\n" +
        "   built, ever. The measurement that says virtualisation is working, so it is part of" + "\n" +
        "   the ABI rather than the self-test."
    ),
    Fn(
      "sui_table_discarded",
      I32,
      List(p("h", Handle)),
      doc = "How many of those row views the table has handed back through `cb` with index -1." + "\n" +
        "   Built minus discarded is what the table still holds, and must stay bounded."
    ),
    Fn(
      "sui_table_scroll_to",
      Void,
      List(p("h", Handle), p("row", I32)),
      doc = "Scrolls row `row` into view at once, without animation, and lays the table out, so the" + "\n" +
        "   rows it needs are bound before this returns. For the self-test's long scroll."
    ),
    Fn(
      "sui_post_memory_warning",
      I32,
      Nil,
      doc = "Tells the app memory is short, as the system would: UIKit's memory-warning notification," + "\n" +
        "   which has a table free the cells in its reuse queue. 0 where the platform has no such" + "\n" +
        "   notice (AppKit). For the self-test that shows a freed row is discarded."
    ),
    Fn(
      "sui_table_live",
      I32,
      Nil,
      doc = "How many table sources the shim still owns. Falls back to zero once every" + "\n" +
        "   virtual list is destroyed; the measurement that says destroying one frees it."
    ),
    Fn(
      "sui_table_row_view",
      Handle,
      List(p("h", Handle), p("row", I32)),
      doc = "The view the table is showing for `row` now, or NULL when that row is not on screen." + "\n" +
        "   The platform's answer, so a table that kept a stale row after its data changed shows it."
    ),
    setter("sui_table_on_actions", "cb" -> IntCb, "ctx" -> I64).copy(
      doc =
        "A row is about to be swiped aside: its number. Answered with one sui_table_add_action for each thing" + "\n" +
          "   that can be done to it, before returning. AppKit never asks: a right-click menu does this there."
    ),
    setter("sui_table_add_action", "title" -> Str, "destructive" -> I32, "cb" -> VoidCb, "ctx" -> I64).copy(
      doc = "The first is the one nearest the edge."
    ),
    Fn(
      "sui_table_swipe",
      I32,
      List(p("h", Handle), p("row", I32), p("action", I32)),
      doc = "Asks the table's delegate what swiping `row` uncovers, as UIKit does, and chooses `action`: 1 if there" +
        "\n" + "   is one. -1 chooses nothing and answers how many there are. For the self-test."
    ),
    setter("sui_on_refresh", "cb" -> VoidCb, "ctx" -> I64).copy(
      doc = "The user asked for a table to be reloaded: UIKit's pull, or Cmd+R while its window is in front."
    ),
    setter("sui_set_refreshing", "on" -> I32).copy(doc = "Shows or hides a table's own spinner."),
    Fn(
      "sui_is_refreshing",
      I32,
      List(p("h", Handle)),
      doc = "Whether the table's spinner is turning now, as the platform reports it. For the self-test."
    ),
    Fn(
      "sui_refresh",
      I32,
      List(p("h", Handle)),
      doc = "Asks for a reload as the user does: the refresh control's own event, or a Cmd+R sent through the" + "\n" +
        "   window. 0 when nothing took it. For the self-test."
    ),
    Fn(
      "sui_table_heading_view",
      Handle,
      List(p("h", Handle), p("section", I32)),
      doc = "The label the table is showing for section `section` now, or NULL when it has no heading" + "\n" +
        "   on screen. For the self-test."
    )
  )

  /** Widgets shown *over* the app rather than attached to it (`WidgetKind.presented`). The handle is created and
    * configured like any other, and its children mount into it by the ordinary path; only the attachment differs.
    */
  val presentation: List[Fn] = List(
    setter("sui_present").copy(doc = "Shows an Alert or a Sheet over the app. Called after its children are mounted."),
    setter("sui_dismiss").copy(
      doc = "Takes it down because the app asked. Never reported through sui_on_dismiss, which is\n" +
        "   for the platform closing it. Does not release the handle: sui_destroy does."
    ),
    setter("sui_set_message", "text" -> Str).copy(doc = "An alert's secondary text."),
    setter("sui_alert_clear_actions"),
    setter("sui_alert_add_action", "label" -> Str, "role" -> I32, "cb" -> VoidCb, "ctx" -> I64).copy(
      doc = "role: 0 plain, 1 destructive, 2 cancel. Roles, not styling: each platform decides what\n" +
        "   they look like and where they go."
    ),
    setter("sui_on_dismiss", "cb" -> VoidCb, "ctx" -> I64)
      .copy(doc = "The platform closed it without a choice: Escape, a swipe down.")
  )

  /** A `Picker`'s choices.
    *
    * Clear-then-add-each, which is how an alert's actions already cross, rather than a second convention for passing a
    * sequence over the boundary. The selection is an **index**: two options may share a label, and every toolkit's
    * selection API is index-based underneath.
    *
    * `sui_get_selected` exists so a self-test can read the selection back out of the real control instead of trusting
    * the setter — the same reason `sui_get_checked` does.
    */
  val picker: List[Fn] = List(
    setter("sui_picker_clear_options"),
    setter("sui_picker_add_option", "label" -> Str),
    setter("sui_set_selected", "index" -> I32)
      .copy(doc = "-1 for no selection. On a TabView, -1 or an index past the end leaves the tab shown."),
    Fn("sui_get_selected", I32, List(p("h", Handle))),
    setter("sui_on_select", "cb" -> IntCb, "ctx" -> I64)
      .copy(doc =
        "The index the user chose. Never fired for the app's own selection, nor a TabView's insert or remove."
      )
  )

  /** A `Stepper`'s step (#150). Its value, bounds and change callback are the slider's (`sui_set_value`,
    * `sui_set_range`, `sui_get_value`, `sui_on_value_change`), and its options-free shape is why it needs only this.
    *
    * `digits` is `thicket.renderer.spi.Steps.digits(by)`, computed in Scala so that the label beside the control shows
    * the value to the precision every renderer uses, rather than a Swift copy of the rule.
    */
  val stepper: List[Fn] = List(
    setter("sui_set_lines", "count" -> I32)
      .copy(doc = "How many lines of its own font a TextArea is tall. Longer text scrolls inside it."),
    setter("sui_set_step", "by" -> F64, "digits" -> I32)
      .copy(doc = "How far one press moves a Stepper, and the decimals its label shows. Before sui_set_value."),
    Fn(
      "sui_step",
      I32,
      List(p("h", Handle), p("forward", I32)),
      doc = "Presses a Stepper's + (forward 1) or - (0) through the control, as a user would: the\n" +
        "   control moves and clamps its value and sends its action. 0 when `h` is not a Stepper."
    )
  )

  /** A `ZStack`'s placement of its children, on both axes. `0` start, `1` centre, `2` end — the order of the contract's
    * `Alignment`, and leading/trailing rather than left/right so a right-to-left layout mirrors it.
    *
    * On the stack rather than on each child, because that is where the contract puts it: the shim keeps it and applies
    * it to every child inserted later.
    */
  val zstack: List[Fn] = List(
    setter("sui_set_stack_alignment", "horizontal" -> I32, "vertical" -> I32)
  )

  /** The embedding point (`docs/17` §17.3, #145): a `Platform` host shows one view that code outside the shim made — a
    * camera preview's `-apple` module, the gallery's own label. The view crosses as an `NSView *` / `UIView *` with one
    * retain the caller owns (`Unmanaged.passRetained` in Swift, `[[NSTextField alloc] init…]` in C); this call takes
    * that retain over, so the caller does not release it. The host pins the view to its four edges, so the view is
    * sized by the host's frame, like any leaf, and measured by its own constraints and intrinsic size.
    *
    * Replacing or clearing removes the old view from the host and drops the host's reference, which frees it unless
    * someone else holds one. `AppleRenderer` calls `ApplePlatformView.release` *before* this, while the old view is
    * still in the host and alive.
    */
  val platformViews: List[Fn] = List(
    setter("sui_platform_set_view", "view" -> Handle).copy(
      doc = "Shows `view` in a Platform host, replacing what it showed. `view` is +1 retained and\n" +
        "   this takes the retain over; NULL empties the host. sui_set_text on a host shows that\n" +
        "   text in a label of the host's own instead (a view with nothing for this toolkit)."
    )
  )

  /** A `DatePicker`'s date, as an **epoch day**: days since 1970-01-01. A day, not an instant — the shims read it at
    * midnight UTC in a picker whose time zone is UTC, so it is the same day in any calendar the locale shows and in any
    * zone the device is in. `sui_get_date` reads it back out of the control, for the self-test.
    */
  val dates: List[Fn] = List(
    setter("sui_set_date", "epochDay" -> I32),
    Fn("sui_get_date", I32, List(p("h", Handle))),
    setter("sui_on_date_change", "cb" -> IntCb, "ctx" -> I64)
      .copy(doc = "The epoch day the user chose.")
  )

  /** A link: activating the view opens `url` with `NSWorkspace` / `UIApplication.open`. A property of a view, not a
    * kind — on a button it also takes the platform's link look, on anything else it is behaviour only, like a tap. The
    * shim dispatches a tap to both the app's handler and the URL, so neither displaces the other.
    */
  val links: List[Fn] = List(
    setter("sui_set_open_url", "url" -> Str)
  )

  /** A context menu is something a view *has* (`NSView.menu`, `UIContextMenuInteraction`), so it is set on the view's
    * own handle and adds nothing to the tree. Items are data — a label, an enabled flag and a callback each — like an
    * alert's actions. Which gesture opens it is the platform's business, so nothing here names one.
    */
  val contextMenus: List[Fn] = List(
    setter("sui_menu_clear").copy(doc = "Removes the view's menu items. A view with none has no menu."),
    setter("sui_menu_add_item", "label" -> Str, "enabled" -> I32, "cb" -> VoidCb, "ctx" -> I64)
      .copy(doc = "Appends one item. Order is the order given.")
  )

  /** Navigation is host chrome, not a widget kind (`AppRoot.pages`): the shim is told the live stack, bottom first, and
    * each page's already-mounted content, and renders it the platform's way — a `UINavigationController` on iOS, a
    * sidebar on macOS. When the *platform* pops (a swipe, a back button, a sidebar selection) it reports the new depth,
    * so the app's `Nav` and the platform's stack never diverge.
    */
  val navigation: List[Fn] = List(
    Fn(
      "sui_pages_begin",
      Void,
      Nil,
      doc = "Starts describing the stack. Nothing changes on screen until sui_pages_commit."
    ),
    Fn(
      "sui_pages_add",
      Void,
      List(p("id", I64), p("content", Handle), p("title", Str)),
      doc = "The next page up. `id` is stable for as long as the page is on the stack, and so is its\n" +
        "   `content`, which stays mounted while it is covered."
    ),
    Fn("sui_pages_commit", Void, Nil, doc = "Makes the platform's stack match what was described."),
    Fn(
      "sui_on_pages_popped",
      Void,
      List(p("cb", IntCb), p("ctx", I64)),
      doc = "The platform popped the stack itself, to the depth given. Never called for a change\n" +
        "   the app made through sui_pages_commit."
    )
  )

  val inspection: List[Fn] = List(
    Fn("sui_child_count", I32, List(p("h", Handle))),
    Fn("sui_child_at", Handle, List(p("h", Handle), p("index", I32))),
    Fn(
      "sui_get_text",
      Str,
      List(p("h", Handle)),
      doc = "Returns NULL when the view carries no text. The buffer is owned by the shim and\n" +
        "   valid until the next call, so Scala must copy before calling again."
    ),
    Fn("sui_is_text_bearing", I32, List(p("h", Handle))),
    Fn(
      "sui_class_name",
      Str,
      List(p("h", Handle)),
      doc = "The platform class of the view, e.g. NSSwitch. What the platform built, not what\n" +
        "   the renderer asked for. Same buffer rule as sui_get_text."
    ),
    Fn(
      "sui_get_progress",
      F64,
      List(p("h", Handle)),
      doc = "A determinate fraction 0.0-1.0; -1 when indeterminate (a spinner, or a bar given\n" +
        "   no fraction); -2 when the view shows no progress at all."
    ),
    Fn("sui_get_value", F64, List(p("h", Handle)), doc = "A slider's value, in the app's own units."),
    Fn(
      "sui_get_text_input",
      Str,
      List(p("h", Handle)),
      doc = "What the platform has been told a text field is for, read back from the view. UIKit: keyboard,\n" +
        "   capitalisation, correction and return key as UIKit's own numbers, then the content type.\n" +
        "   AppKit: the content type alone. \"-\" for no content type."
    ),
    Fn(
      "sui_perform_return",
      Void,
      List(p("h", Handle)),
      doc = "Return, in the text field that has the focus, by the way the key itself takes. For the self-tests."
    ),
    Fn(
      "sui_type_text",
      Void,
      List(p("h", Handle), p("text", Str)),
      doc = "Types `text` at the caret of a TextArea, as the keyboard does. For the self-tests."
    ),
    Fn(
      "sui_area_overflow",
      F64,
      List(p("h", Handle)),
      doc = "How much taller a TextArea's text is than the room it is shown in; 0 or less when it all fits.\n" +
        "   -1e9 when `h` is not a TextArea."
    ),
    Fn(
      "sui_area_hint",
      Str,
      List(p("h", Handle)),
      doc = "The placeholder a TextArea is showing now; null while it holds text, or when it has none."
    ),
    Fn("sui_is_enabled", I32, List(p("h", Handle)), doc = "Whether a control can be used, from the view."),
    Fn("sui_is_secure", I32, List(p("h", Handle)), doc = "1 when the field masks what is typed into it."),
    Fn(
      "sui_has_image",
      I32,
      List(p("h", Handle)),
      doc = "1 when an image view holds a decoded image, 0 when it shows nothing, -1 when `h` is not\n" +
        "   an image view. The difference between a picture and an empty frame of the right size."
    ),
    Fn(
      "sui_image_size",
      I32,
      List(p("h", Handle), p("outWidth", OutF64), p("outHeight", OutF64)),
      doc = "The size, in points, of the image an image view holds: NSImage.size, UIImage.size. 1 and\n" +
        "   the size when it holds one, 0 when it holds none or `h` is not an image view. Tells\n" +
        "   which of two files of one picture is drawn: the logo's SVG and PNG differ in size (#85)."
    ),
    Fn(
      "sui_get_content_fit",
      I32,
      List(p("h", Handle)),
      doc = "The fit an image view draws with, as sui_set_content_fit takes it: 0 contain, 1 cover,\n" +
        "   2 fill. -1 when `h` is not an image view."
    ),
    Fn(
      "sui_get_align",
      I32,
      List(p("h", Handle)),
      doc = "A text view's horizontal text alignment, as sui_set_align takes it: 0 leading, 1 centre,\n" +
        "   2 trailing. -1 when `h` carries no text alignment."
    ),
    Fn(
      "sui_scroll_offset",
      F64,
      List(p("h", Handle)),
      doc = "How far a vertical scroller's visible area is from the top of its content, in points:\n" +
        "   0 when it shows the top. -1 when `h` is not a scroller."
    ),
    Fn(
      "sui_is_presented",
      I32,
      List(p("h", Handle)),
      doc = "1 while an Alert or Sheet is on screen, as the platform reports it."
    ),
    Fn(
      "sui_presented_title",
      Str,
      List(p("h", Handle)),
      doc = "The title the platform is *showing* for a presented widget, read from the alert or the\n" +
        "   sheet's own chrome rather than from what the renderer was told. NULL when not presented."
    ),
    Fn("sui_presented_message", Str, List(p("h", Handle)), doc = "An alert's secondary text, as shown."),
    Fn(
      "sui_menu_item_count",
      I32,
      List(p("h", Handle)),
      doc = "How many items the platform's menu for this view holds; 0 when it has none."
    ),
    Fn("sui_menu_item_label", Str, List(p("h", Handle), p("index", I32))),
    Fn(
      "sui_option_count",
      I32,
      List(p("h", Handle)),
      doc = "How many options a Picker or SegmentedControl holds, as the platform's control has them;\n" +
        "   for a TabView, the items in its tab bar."
    ),
    Fn("sui_option_label", Str, List(p("h", Handle), p("index", I32))),
    Fn(
      "sui_shown_option",
      Str,
      List(p("h", Handle)),
      doc = "The option a Picker or SegmentedControl *shows* as chosen, read from what the control\n" +
        "   draws (the pop-up's title, the selected segment); \"\" when it shows none (D13, #77)."
    ),
    Fn(
      "sui_choose",
      I32,
      List(p("h", Handle), p("index", I32)),
      doc = "Chooses option `index` through the control's own action, as a user would. 0 where the\n" +
        "   platform offers no way to do that from code (UIKit's menu-backed Picker). A TabView's\n" +
        "   item is chosen through its tab bar."
    ),
    Fn(
      "sui_option_symbol",
      Str,
      List(p("h", Handle), p("index", I32)),
      doc = "The SF Symbol a TabView's bar shows for item `index`, or NULL when it shows none that\n" +
        "   resolved."
    ),
    Fn(
      "sui_tab_shown",
      Handle,
      List(p("h", Handle)),
      doc = "The Tab a TabView's controller has on screen: its selected item's view, and only while\n" +
        "   that view is in the window. NULL when none is."
    ),
    Fn(
      "sui_choose_date",
      I32,
      List(p("h", Handle), p("epochDay", I32)),
      doc = "Sets a DatePicker's day through the control's own action, as a user's choice would."
    ),
    Fn(
      "sui_get_frame",
      Void,
      List(p("h", Handle), p("outX", OutF64), p("outY", OutF64), p("outW", OutF64), p("outH", OutF64)),
      doc = "A view's alignment rect — what Auto Layout positions — in its window, top-left origin."
    ),
    Fn("sui_symbol_exists", I32, List(p("name", Str)), doc = "1 when the SDK has an SF Symbol of this name."),
    Fn(
      "sui_get_symbol",
      Str,
      List(p("h", Handle)),
      doc = "The SF Symbol a view shows, or NULL when its name did not resolve or it holds no image."
    ),
    Fn(
      "sui_get_accessible_label",
      Str,
      List(p("h", Handle)),
      doc = "The label VoiceOver reads, from the view."
    ),
    Fn(
      "sui_is_heading",
      I32,
      List(p("h", Handle)),
      doc = "Whether VoiceOver counts the view as a heading, or the section header it is in."
    ),
    Fn(
      "sui_is_button",
      I32,
      List(p("h", Handle)),
      doc = "Whether VoiceOver takes the view itself as a button."
    ),
    Fn(
      "sui_perform_accessibility_press",
      I32,
      List(p("h", Handle)),
      doc = "Presses the view as VoiceOver does. 0 when it leaves the press to a touch in its middle."
    ),
    Fn(
      "sui_press_space",
      I32,
      List(p("h", Handle)),
      doc = "AppKit: Space, given to a tappable view as if it had the focus. UIKit: 0. For the self-tests."
    ),
    Fn("sui_is_read", I32, List(p("h", Handle)), doc = "Whether VoiceOver stops on the view itself."),
    Fn("sui_get_tooltip", Str, List(p("h", Handle)), doc = "The tooltip the platform shows, from the view."),
    Fn(
      "sui_painted_fraction",
      F64,
      List(p("h", Handle)),
      doc = "The share of a view's pixels that are painted when the platform draws it into a bitmap;\n" +
        "   -1 when it has no size. An icon button whose symbol drew nothing reads 0."
    ),
    Fn(
      "sui_grid_cell",
      I32,
      List(p("h", Handle), p("child", Handle), p("outRow", OutF64), p("outColumn", OutF64)),
      doc = "Where a Grid has placed a child: the NSGridView's own row and column on AppKit, the\n" +
        "   construction's on UIKit. 0 when the child is not one of its cells."
    ),
    Fn(
      "sui_height_constraint_count",
      I32,
      List(p("h", Handle)),
      doc = "How many active constraints, the renderer's own, are on a view's height — held by the\n" +
        "   view or any ancestor. A horizontal Scroll has exactly one (#76)."
    ),
    Fn(
      "sui_get_insets",
      Void,
      List(p("h", Handle), p("outTop", OutF64), p("outLeft", OutF64), p("outBottom", OutF64), p("outRight", OutF64)),
      doc = "The insets the platform holds for a container: a stack's edge insets or layout margins,\n" +
        "   a Grid's, a Scroll's content insets. Padding plus any safe area. Zeros for anything else."
    ),
    Fn(
      "sui_get_safe_area",
      Void,
      List(p("h", Handle), p("outTop", OutF64), p("outLeft", OutF64), p("outBottom", OutF64), p("outRight", OutF64)),
      doc = "A view's `safeAreaInsets`, as the platform reports them now."
    ),
    Fn(
      "sui_set_keyboard",
      Void,
      List(p("height", F64)),
      doc = "Test only, UIKit: says a keyboard `height` high has come up at the bottom of the screen, as the\n" +
        "   system says it, or with 0 that it has gone. A simulator with the Mac's keyboard shows none."
    ),
    Fn(
      "sui_keyboard_covers",
      F64,
      List(p("h", Handle)),
      doc = "How much of a view's lower end the keyboard is over. 0 on AppKit."
    ),
    Fn(
      "sui_set_text_size",
      Void,
      List(p("largest", I32)),
      doc = "Test only, UIKit: the app's window at the largest accessibility text size (1), or at the user's own (0)."
    ),
    Fn(
      "sui_title_cut",
      F64,
      List(p("h", Handle)),
      doc = "How much taller a button's title is than the button; 0 or less when all of it shows. 0 on AppKit."
    ),
    Fn(
      "sui_set_extra_safe_area",
      Void,
      List(p("top", F64), p("left", F64), p("bottom", F64), p("right", F64)),
      doc = "Test only: adds safe area to the root — `additionalSafeAreaInsets` on the root view\n" +
        "   (AppKit) or its view controller (UIKit) — so a self-test can watch the insets arrive."
    ),
    Fn(
      "sui_send_mouse",
      I32,
      List(p("h", Handle), p("kind", I32), p("x", F64), p("y", F64)),
      doc = "AppKit: sends a left-button event through the window at (x, y) in `h`, top-left origin:\n" +
        "   kind 0 down, 1 dragged, 2 up. UIKit: 0, there is no public way to synthesise a touch."
    ),
    Fn(
      "sui_record_opened_urls",
      Void,
      List(p("on", I32)),
      doc = "1: a Link records the URL it would open instead of opening it, so a test can check it\n" +
        "   without launching a browser. 0: open for real again."
    ),
    Fn("sui_opened_url_count", I32, Nil),
    Fn("sui_opened_url", Str, List(p("index", I32))),
    Fn(
      "sui_foundation_directory",
      Str,
      List(p("which", I32)),
      doc = "Test only: what Foundation reports, for a self-test to hold thicket-services-apple's own\n" +
        "   paths against. 0 `FileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask)`,\n" +
        "   1 the same for `.cachesDirectory`, 2 `NSTemporaryDirectory()`, 3 `Bundle.main.bundleIdentifier`\n" +
        "   (null when the executable has no bundle). Null for any other code."
    ),
    Fn("sui_pages_depth", I32, Nil, doc = "How many pages the platform's own stack holds."),
    Fn(
      "sui_page_title",
      Str,
      List(p("index", I32)),
      doc = "The title the platform shows for page `index`, bottom first: the navigation item's\n" +
        "   on iOS, the sidebar entry's on macOS."
    ),
    Fn("sui_pages_shown", I32, Nil, doc = "The index of the page on screen, bottom first."),
    Fn(
      "sui_pages_back_offered",
      I32,
      Nil,
      doc = "1 when the platform's own chrome offers going back: a back button, or a sidebar to choose from."
    ),
    Fn(
      "sui_pages_back",
      I32,
      Nil,
      doc = "Goes back one page through the platform's own path — popping the navigation controller,\n" +
        "   selecting the previous sidebar entry — exactly as a user would."
    ),
    Fn(
      "sui_menu_live",
      I32,
      Nil,
      doc = "How many menu items the shim still holds, counted as they are freed. Falls by a\n" +
        "   row's items when the row is destroyed, or the menu leaked with its view."
    ),
    Fn(
      "sui_menu_activate",
      I32,
      List(p("h", Handle), p("index", I32)),
      doc = "Chooses item `index` through the platform's own menu path. 0 where the platform offers\n" +
        "   no way to do that from code (UIKit), rather than a simulation that would pass."
    ),
    Fn(
      "sui_presented_count",
      I32,
      Nil,
      doc = "How many things the platform has presented over the app right now — sheets attached to\n" +
        "   the window, or the chain of presented view controllers. The platform's answer, so a\n" +
        "   widget the renderer believes it dismissed but UIKit is still showing counts."
    ),
    Fn("sui_alert_action_count", I32, List(p("h", Handle))),
    Fn(
      "sui_alert_action_label",
      Str,
      List(p("h", Handle), p("index", I32)),
      doc = "In the order the platform holds them, which need not be the order declared."
    ),
    Fn(
      "sui_perform_click",
      I32,
      List(p("h", Handle)),
      doc = "Clicks a button the way a user would, through the control's own action. 0 if not a button.\n" +
        "   A UIKit Checkbox is flipped through its switch's value-changed event."
    ),
    Fn(
      "sui_perform_tap",
      I32,
      List(p("h", Handle)),
      doc = "Taps any view at its centre, after scrolling it into sight and checking a touch there\n" +
        "   would reach it: AppKit sends a mouse-down and mouse-up through the window; UIKit, which\n" +
        "   cannot synthesise a touch, runs the view's tap recogniser once it agrees to begin.\n" +
        "   0 when the view could not be tapped."
    ),
    Fn(
      "sui_set_layout_direction",
      Void,
      List(p("h", Handle), p("rtl", I32)),
      doc = "Forces a view's layout direction, as a right-to-left locale sets it for the whole app,\n" +
        "   so a test can measure what it does under it. 1 right-to-left, 0 back to inherited."
    ),
    Fn(
      "sui_pin_width",
      Void,
      List(p("h", Handle), p("width", F64)),
      doc = "Pins a view's width for a measurement — an AppKit Column hugs its children, so a short\n" +
        "   label has no room to show its alignment. Negative takes the pin off."
    ),
    Fn(
      "sui_ink_span",
      I32,
      List(p("h", Handle), p("outLeft", OutF64), p("outRight", OutF64)),
      doc = "Where a drawn view's painted pixels sit across it: the first and last painted column\n" +
        "   as fractions of its width. 0 when nothing is painted."
    ),
    Fn(
      "sui_alert_choose",
      I32,
      List(p("h", Handle), p("index", I32)),
      doc = "Chooses action `index` through the platform's own response path. 0 where the platform\n" +
        "   offers no way to do that from code (UIKit), rather than a simulation that would pass."
    )
  )

  /** `doc`, when set, is emitted as a comment under the group's rule in the header. */
  final case class Group(
    title: String,
    fns:   List[Fn],
    doc:   String = ""
  )

  val groups: List[Group] = List(
    Group("lifecycle", lifecycle),
    Group("widget construction", construction),
    Group("properties", properties),
    Group("events", events),
    Group("tree", tree),
    Group("layout", layout),
    Group("threading", threading),
    Group(
      "virtual rows",
      virtualRows,
      doc = "The one place control is inverted: everywhere else Scala builds a tree and the shim" + "\n" +
        "   obeys, but a table asks for the row it is about to show and recycles the ones it is not."
    ),
    Group("presentation", presentation),
    Group("context menus", contextMenus),
    Group("picker", picker),
    Group("stepper", stepper),
    Group("zstack", zstack),
    Group("platform views", platformViews),
    Group("dates", dates),
    Group("links", links),
    Group("navigation", navigation),
    Group("inspection, for the self-test", inspection)
  )

  val all: List[Fn] = groups.flatMap(_.fns)

  /** Exported by a shim but deliberately **not** in this ABI.
    *
    * `sui_set_root_view` is called by the iOS host's Swift, never by Scala: on iOS the Swift side owns `@main` because
    * a `UIScene` delegate cannot live in the static archive Scala Native produces, so it hands its root view *in*
    * rather than asking for one. It therefore belongs in neither the C header nor `Shim.scala`, and the consistency
    * check must not report it as drift.
    */
  val swiftOnly: Set[String] = Set("sui_set_root_view", "sui_open_link", "sui_restore_screens", "sui_screens")

}
