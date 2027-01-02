# 12. Component status

**The live answer to "what is done and what is left."** Updated whenever a widget, prop or
renderer lands — unlike `docs/01`–`docs/09`, which are frozen. The target is the v1
catalogue in `docs/07` §7.10.

**Last updated:** 2026-10-20 (the whole-repo review and its fixes: counts re-measured, the
Android gallery built, Apple gaps the review found filed as #73–#79).

## 12.1 Scoreboard

| | Count |
|---|---|
| Widgets in the v1 catalogue (`docs/07` §7.10) | 32 |
| Widgets implemented on at least one renderer | **28** — the wrapping `Row` since 2027-01-01; `TextArea`, which the v1 catalogue does not list, since 2026-12-29; `RadioGroup` and `Stepper`, the §12.2a exceptions, since 2026-11-03 |
| Widgets implemented on **every** renderer that exists | **28** — the wrapping `Row` since 2027-01-01; `TextArea` since 2026-12-29; measured on all four since #45/#46, `Grid` since #62, `IconButton` since #66, `TabView` since #69, and `RadioGroup` and `Stepper` since #150 |
| Renderers | **4** (GTK4, Android, AppKit, UIKit) |
| Props in the contract | **44** — `Input`, `Lines`, `OnSubmit`, `Focused` and `OnFocusChange` since 2026-12-29 |
| Props implemented on every renderer | **44** |

**Twenty-six of the catalogue's thirty-two, and `TextArea` beside them, every one on every renderer, and measured on every one.** `RadioGroup` and `Stepper` reached AppKit and UIKit in #150. `IconButton` reached AppKit and UIKit in #66, and `TabView` in #69. `Grid` reached AppKit and UIKit in #62: gallery **58/58** on macOS and **57/57** on the iOS simulator. `Picker` (#45), `ZStack`, `SegmentedControl` and `DatePicker` (#46) were written on Linux and first run on the Mac in #45/#46, which found one crash (below the table) and is otherwise what the gallery's new checks measure: **48/48** on macOS and **47/47** on the iOS simulator. The six phase 2 widgets landed on
AppKit and UIKit in #4 and the two presented ones, `Alert` and `Sheet`, in #18; context
menus followed in #19, and the Apple hosts render `AppRoot.pages` since #25. The Apple
self-test is **87/87** on macOS and **82/82** on the iOS simulator; the five iOS does not
run are the three that choose an alert action and the two that choose a menu item from code
(UIKit offers no public way to do either), and each says so rather than passing. The
button-row overflow check is not exercised on either any more: as a page, the screen fills
the window, and five buttons fit in 480 px.

**2026-10-20, the whole-repo review** (`docs/phase-reviews/2026-10-20/`). "Every one on every
renderer" above was true of *construction*, and the review found places where a prop is
handled but not honoured. Fixed on Linux in the same PR: `Grow` along a Column on GTK and
Android, Android's Spinner selection and its `-1`, Android tab reordering, `SafeArea` padding
on Android, GTK's `Scroll(padding)` and indeterminate `ProgressBar`, and the GTK `LazyColumn`
showing stale rows after an edit. Fixed on Apple since: taps on leaf views, the UIKit
Checkbox's label and right-to-left alignment (#75), and `SafeArea` and `Scroll` padding (#76). Open, on Apple: selection when options change and `-1` (#77, since fixed), unbuilt kinds (#74,
since fixed), and the cross axis of a Row or Column — a Row that does not span its Column on
AppKit, `Grow` and a Spacer in a Column that do nothing on UIKit (#87, found by the gallery
checks #73 added, since fixed; a UIKit Row with nothing grown is #96). The Android gallery, which this
document and its README said was built, had no Gradle project until then; it now builds and
self-tests (24/24 on the `s2test` emulator).

The first nine were, deliberately, the ones that forced the contract to be right: a
tappable container, a two-way-bound field, a recycling list and a viewport between them
exercise nearly every hard part of a renderer. What is left is mostly *breadth* — and
breadth is the work, exactly as `docs/11` §11.6 predicted.

## 12.2 Widgets

Legend: **done** · **partial** (works, with a stated gap) · *blank* = not started.

| Widget | Contract | GTK4 | Android | AppKit | UIKit | Notes |
|---|---|---|---|---|---|---|
| `Column` | `WidgetKind.Column` | done | done | done | done | `GtkBox` / `LinearLayout` / `NSStackView` / `UIStackView`. Children span its width on all four (#87); on AppKit the controls drawn at their own size — buttons of every kind, checkboxes, switches, pop-ups, segmented controls, date fields, spinners — and `Image` and `Grid` keep their own width at the leading edge |
| `Row` | `WidgetKind.Row` | done | done | done | done | Clips on overflow; for that there are `wrap = true` (`WrapRow`, below) and a horizontal `Scroll`. A nested `Column` or `Row` is as tall as the Row; other children are centred (#87). Room left over goes to a grown child; with none, after the children, on all four (UIKit since #96: every stack ends in a zero-size slack view that hugs at 249) |
| `Label` | `WidgetKind.Label` | done | done | done | done | `Text` in §7.10's naming |
| `Button` | `WidgetKind.Button` | done | done | done | done | UIKit: at least 44 points each way, in the user's text size, a long title on as many lines as it needs (#180) |
| `TextField` | `WidgetKind.TextField` | done | done | done | done | Two-way bound; renderers must not disturb a widget showing the value already written. `input` says what it is for (keyboard, capitals, correction, autofill, action key), `.onSubmit` hears Return, `.focused` moves and hears the focus (2026-12-29). A desktop has no keyboard to choose: GTK passes the purpose to its input method, AppKit uses the content type only |
| `TextArea` | `WidgetKind.TextArea` | done | done | done | done | Several lines, `lines` tall in the platform's own font, scrolling past that (2026-12-29). A `GtkTextView`, an `EditText`, an `NSTextView`, a `UITextView`; GTK, AppKit and UIKit give theirs no placeholder, so the renderer draws one. Return is a new line, never `.onSubmit`. On Android a drag inside it scrolls its text before the screen |
| `Checkbox` | `WidgetKind.Checkbox` | done | done | done | done | UIKit has no checkbox: a control of the shim's own, a box in front of its words, pressed anywhere (2026-12-29; it was a `UISwitch` before, which is what a `Toggle` is) |
| `Scroll` | `WidgetKind.Scroll` | done | done | done | done | Vertical and horizontal (`Prop.Axis`) on all four. The axis is read at `create`; Apple folds it into the kind code. Makes room for a phone's keyboard and brings the focused field into view: UIKit in the shim, Android in `ThicketActivity` (2026-12-29) |
| `Divider` | `WidgetKind.Divider` | done | done | done | done | Platform's own weight and colour, never a drawn line |
| `Image` | `WidgetKind.Image` | done | done | done | done | A picture of more than 64 KB encoded is decoded on another thread and shown when it is ready; a smaller one, and any SVG file on GTK, at once (2026-12-29). GTK decodes SVG too (gdk-pixbuf, `librsvg2-common`), so the GTK apps show `docs/assets/thicket-logo.svg`; so does the macOS gallery where `NSImage` decodes SVG (macOS 14+, measured on 27; the host asks `AppleApp.decodesImage` and falls back to the PNG, #85). Android and iOS are given the PNG made from it (`bin/logo-assets.sh`). All three `ContentFit` modes measured on both Apple toolkits — `docs/screenshots/content-fit-appkit.png`. On UIKit the pictures in a Row shrink together, in proportion, and a squeezed Image is no taller than its width allows (#104; before it, the Cover and Fill pictures were laid out 0 points wide) |
| `ZStack` | `WidgetKind.ZStack` | done | done | done | done | `GtkOverlay` with every child an overlay that `measure`s / `FrameLayout` / a plain view and constraints. Last child on top; each child at its **natural size**, placed by one `Prop.StackAlignment` on the stack. Not called `Stack`: that is what `NSStackView`, `UIStackView` and `GtkStack` already mean, and none of them overlaps anything |

### Added in phase 3 — done on all four (#18 for Apple)

| Widget | Contract | GTK4 | Android | AppKit | UIKit | Notes |
|---|---|---|---|---|---|---|
| `Alert` | `WidgetKind.Alert` | done | done | done | done | `GtkAlertDialog` / `AlertDialog` / `NSAlert` / `UIAlertController`. **Presented, not inserted** — see below |
| `Sheet` | `WidgetKind.Sheet` | done | done | done | done | A modal window / `AlertDialog` with a custom view / a sheet window / a view controller in a navigation controller. Presented **and** a container |

**The first presented widget, and it changed the contract.** An alert is not a child of
anything on any of the four toolkits, and GTK says so in its types: `GtkAlertDialog` is a
`GObject`, not a `GtkWidget`, so it could not be inserted even if we wanted to. So
`WidgetKind.presented` marks such kinds and the reconciler calls `Renderer.present` /
`Renderer.dismiss` instead of `insertAfter` / `removeChild`. Without it every renderer
would need the same special case in three methods — twelve places to keep in step.

Mounting presents, unmounting dismisses: `Show(confirming)(Alert(...))` is the whole API.
That is the same mechanism `Spinner` uses, rather than a second imperative way to say it.

**`Menu` is a prop, not a widget kind — and that is the §12.2a question answered a third
time.** All four toolkits model a context menu as something a view *has*, never a sibling
you place: `NSView.menu`, `UIContextMenuInteraction`, a `GtkPopover` parented to the widget,
a `PopupMenu` anchored at the view. So it is `Prop.ContextMenu(Seq[MenuItem])` and an
`.contextMenu(...)` modifier, and it adds no node to the tree.

**`Link` is a prop as well — the §12.2a answer a sixth time, decided by the project owner on
#50.** Android and both Apple platforms model a link as "a button that opens this URL", so it
is `Prop.OpenUrl(url)`, a `.link(url)` modifier for any element, and a `Link(text, url)`
constructor that is a `Button` *without* the accent fill. On a button it takes the
platform's link look: GTK's `link` class, which is all a `GtkLinkButton` is; the theme's link
colour, underlined, on Android; a borderless `.linkColor` button on AppKit; a fill-less
`.system` `UIButton` on UIKit, which already is one. On anything else it is behaviour only.
Opening goes to `GtkUriLauncher`, an `ACTION_VIEW` intent, `NSWorkspace` and
`UIApplication.open`. A tap and a URL on the same widget both run, on every renderer.

Which gesture opens it is the platform's and deliberately not the app's: **secondary click
on GTK and AppKit, long press on Android and UIKit**. An app that hard-coded either would be
wrong on the others.

On Apple (#19) it is `NSView.menu` — AppKit opens it on secondary click with no gesture
installed, and a click on a label inside the row reaches the row's menu through the
responder chain — and a `UIContextMenuInteraction` whose delegate builds the `UIMenu` when
UIKit asks. Neither adds a subview: a row with a menu still reports exactly its two
children, and unlike GTK's popover the labels do not appear in a tree walk, both checked.
Choosing **Delete** through `NSMenu.performActionForItem(at:)` removes that row and only
that row (control: dispatching to the first item instead fails the check). UIKit has no
public way to perform a `UIAction` from code, so that check is not run on iOS and says so.

**Lifetime is measured, not assumed.** Both shims count live menu items in `init`/`deinit`.
Once the run loop turns there are exactly two per mounted row, and a removed row's two go
with it. On AppKit "once the run loop turns" matters: a destroyed view and its menu are freed
when the autorelease pool drains, so mid-way through the synchronous self-test 24 items were
alive for 5 rows, settling to 10. UIKit's interaction holds its delegate weakly; the shim
owns it, and the self-test reads menus back *through* the interaction's `delegate`. Controls,
each failing as it should: a delegate held only weakly reads as no menus at all; a source
kept past `sui_destroy`, or an `NSMenu` kept in a global, leaves the count at 24.

GTK uses a `GtkPopover` of flat buttons with the `menu` style class rather than a
`GtkPopoverMenu`. The latter is the more menu-ish widget but is driven by a `GMenuModel`
whose items address `GAction`s *by name* through an action group — an indirection that does
not fit an API where each item carries its own closure. Worth revisiting if keyboard
navigation or accessibility turns out to differ.

**`Sheet` is what proved the seam generalises.** It is presented *and* a container, so its
children mount into its handle by the ordinary `insertAfter` path while only the attachment
differs — and it needed **no reconciler change**, which is the evidence that `presented` is
a real distinction rather than a special case shaped around `Alert`.

A presented widget lives in its **own window**, which has a testing consequence worth
stating: neither host's in-process view walk can see into it. The GTK self-test and the
Android one can observe that the screen *behind* is untouched and that the subtree's signals
still drive the model, but not the presented content itself. Anything about what the sheet
*shows* is asserted at the renderer boundary in `SheetSpec`. Both renderers routed a title
only for `Alert`, so a `Sheet`'s title went nowhere — and no automated check caught it,
because none of them could see it. A screenshot did.

**On Apple the self-test does see it**, because the shim can be asked what the platform is
*showing* for a presented handle: `sui_presented_title` reads the sheet's heading (AppKit;
a sheet has no title bar, so the title is drawn as its heading rather than set on a window
nobody sees) or its navigation bar (UIKit), and the alert's own text and buttons. Whether
anything is up at all is `sui_presented_count`, the platform's answer rather than the
renderer's bookkeeping. Control: routing the title for `Alert` only — the GTK/Android bug —
fails "the sheet shows its title" with an empty string.

Two things the platforms disagree about, both resolved in favour of stating *roles* and
letting each platform place them:

- **Button order.** GTK takes an array and answers with an index, so the declared order is
  the shown order. Android has three fixed *slots* and its own conventional positions —
  which is why `docs/screenshots/android-alert.png` shows Cancel left of Drop, the reverse
  of the order the app wrote. An app that assumed its own order would be right on GTK and
  wrong on Android.
- **What dismissal means.** `Prop.OnDismiss` is for the *platform* closing the alert —
  Escape, a tap outside, a back gesture — which is not the same as the user choosing a
  cancel button. Android distinguishes them natively (`setOnCancelListener` does not fire
  for a button). GTK does not: declaring a cancel button makes Escape *activate* it. So on
  GTK a cancel action absorbs Escape, and `OnDismiss` fires only when there is no cancel
  button. Both are the platform's own behaviour, which is the point.

### Added in phase 2 — done on all four (#4)

Slice 2:

| Widget | Contract | GTK4 | Android | AppKit | UIKit | Notes |
|---|---|---|---|---|---|---|
| `Slider` | `WidgetKind.Slider` | done | done | done | done | `GtkScale` / `SeekBar`. `Prop.Value` is in the **app's units**, not a fraction |
| `Picker` | `WidgetKind.Picker` | done | done | done | done | `GtkDropDown` over a `GtkStringList` model / `Spinner` / `NSPopUpButton` / a menu-backed `UIButton` — **not** `UIPickerView`, which is a wheel. Selection is an **index**: two options may share a label, and it survives new options. `-1` is a blank on all four (D13): an empty drop-down / a leading blank entry / no item chosen / a leading blank menu element (#77) |
| `Platform` | `WidgetKind.Platform`, `Prop.View` | done | done | done | done | **Not in the v1 catalogue: the embedding point** (`docs/17` §17.3, the owner's decision 2026-11-01), for a view made by a module of its own, such as a camera preview. A `GtkPlatformView` makes a `GtkWidget*`, an `AndroidPlatformView` a `View`; the renderer holds it in a `GtkBox` / `FrameLayout`, releases it (while it is still alive) before it goes, and replaces it when the view changes. An `ApplePlatformView` makes an `NSView*`/`UIView*`, +1 retained, which the shim takes over and holds in a `PlatformHost` pinned to its edges (#145). A view with nothing for the renderer shows `<description>: not available on GTK` (or Android, AppKit, UIKit) |
| `TabView` | `WidgetKind.TabView`, `WidgetKind.Tab` | done | done | done | done | **A §12.2a exception** (#61): Android's framework tab controls are all deprecated, so its bottom bar is built from framework views. `AdwViewStack` + `AdwViewSwitcherBar` / `UITabBarController` / `NSTabViewController`. Every tab stays mounted; the selection is an index; inserting or removing tabs keeps the user on their tab and reports its new index |
| `IconButton` | `WidgetKind.IconButton` | done | done | done | done | Icon-only, so `Prop.AccessibleLabel` is required (screen reader and tooltip). `GtkButton` with a theme icon / a borderless `ImageButton` drawing bundled Material Symbols / an SF Symbol. Its own kind because Android's icon button is a different class. The 24 curated `Icon`s and the `Icon.Platform` escape hatch are #61 |
| `Grid` | `WidgetKind.Grid` | done | done | done | done | **A §12.2a exception** (#60, the project owner's decision): UIKit has no grid view. `GtkGrid` with cells placed through `GtkGridLayoutChild` / `GridLayout`'s own auto-flow / `NSGridView` / a constraint grid on UIKit. Children flow into `Prop.Columns` columns in child order; each column as wide as its widest cell |
| `Row(wrap = true)` | `WidgetKind.WrapRow` | done | done | done | done | **A §12.2a exception** (2027-01-01): a row whose children go on to another line. `GtkFlowBox` gives every line the same columns, `AdwWrapBox` needs libadwaita 1.7, and the other three have nothing, so each renderer lays it out: a `GtkCustomLayout`, a `ViewGroup`, and constraints on AppKit and UIKit. Each child keeps its own width, up to the whole line, and is centred in its line; `.grow` is ignored |
| `DatePicker` | `WidgetKind.DatePicker` | done | done | done | done | The **compact** idiom on all four: a `GtkMenuButton` opening a `GtkCalendar` / a field opening `DatePickerDialog` / a text-field `NSDatePicker` / a `.compact` `UIDatePicker`. The value is a `CalendarDate` — a day, no time, no zone — and crosses the Apple ABI as an epoch day read at midnight UTC |
| `SegmentedControl` | `WidgetKind.SegmentedControl` | done | done | done | done | **The §12.2a exception**, by the project owner's decision on #50: native only on Apple (`NSSegmentedControl` / `UISegmentedControl`). GTK gets a `linked` box of grouped `GtkToggleButton`s, Android a horizontal `RadioGroup` — each platform's own construction, not an imitation of Apple's. Same props as `Picker` |
| `RadioGroup` | `WidgetKind.RadioGroup` | done | done | done | done | **A §12.2a exception** (owner's decision 2026-11-03): `Radio` as a group, since Android's exclusion is a container and UIKit has no radio control. Grouped `GtkCheckButton`s / a vertical `RadioGroup`; the props are `Picker`'s (an index, `-1` for none). AppKit: radio `NSButton`s in one stack, which AppKit groups; UIKit: a checkmark list of rows, the exclusion the construction's (#150) |
| `Stepper` | `WidgetKind.Stepper`, `Prop.Step` | done | done | done | done | **A §12.2a exception** (owner's decision 2026-11-03): `GtkSpinButton`; Android has none, so − / value / + from framework views, the value shown to the step's precision (`Steps.format`) and + / − disabled at the bounds. AppKit and UIKit: `NSStepper` / `UIStepper` beside a label, which neither draws, showing `Steps.digits` decimals; the control clamps (#150) |
| `SecureField` | `WidgetKind.SecureField` | done | done | done | done | Entry visibility / password input type. A kind rather than a prop because `NSSecureTextField` is a separate class |

Slice 1:

| Widget | Contract | GTK4 | Android | AppKit | UIKit | Notes |
|---|---|---|---|---|---|---|
| `Toggle` | `WidgetKind.Toggle` | done | done | done | done | `GtkSwitch` / `Switch`. **No label**: only Android's has anywhere to put one, so the caption is a sibling |
| `Spacer` | `WidgetKind.Spacer` | done | done | done | done | Takes the room its siblings do not, through `Prop.Grow` |
| `ProgressBar` | `WidgetKind.ProgressBar` | done | done | done | done | `Prop.Progress`: `None` is indeterminate, which is not `Some(0.0)` |
| `Spinner` | `WidgetKind.ActivityIndicator` | done | done | done | done | No "running" prop; `Show` starts and stops it |

On Apple they are kind codes 9–14, each naming its control per toolkit in `Abi.kinds`:
`NSSwitch` / `UISwitch`, a plain view, `NSProgressIndicator` (`.bar`, `.spinning`) /
`UIProgressView` and `UIActivityIndicatorView`, `NSSlider` / `UISlider`, and
`NSSecureTextField` / a `UITextField` with `isSecureTextEntry`. **One platform gap:**
`UIProgressView` has no indeterminate mode, so `ProgressBar(None)` draws an empty bar on
UIKit. It is recorded as indeterminate and read back as such, rather than faked.

### Not started

| Group | Left to do |
|---|---|
| Layout | — |
| Controls | — (`Radio` and `Stepper` built as §12.2a exceptions, 2026-11-03; on every renderer since #150) |
| Containers | — |

`IconButton` and `Link` were held back for the same reason — one needed an icon system, the
other platform URL opening, and neither should be improvised inside a widget. Both now have
theirs: `IconButton` sits on the curated `Icon` set (#61), and `Link` is a prop — see below.

### 12.2a Two entries in §7.10 are not cross-platform widgets

`docs/07` §7.10 listed the v1 catalogue **before any renderer existed**. Phase 2 is the
first time each entry has been checked against four real toolkits, and two of them do not
survive it. Verified against the installed GTK4 headers and `android-36/android.jar`:

| Widget | GTK4 | Android | AppKit | UIKit |
|---|---|---|---|---|
| `Radio` | `GtkCheckButton` + group | `RadioGroup` — a **container**, not a property | `NSButton` radio | **no radio control at all** |
| `Stepper` | `GtkSpinButton` | **none** (`NumberPicker` is a scrolling wheel, a different control) | `NSStepper` | `UIStepper` |

Each fails on exactly one platform, for a different reason.

- **`Radio` also needs grouping the contract does not have.** Mutual exclusion is a
  relationship between siblings, and Android expresses it *structurally* — the buttons must
  be children of a `RadioGroup` — while GTK expresses it as a pointer to a sibling. Neither
  is a prop. And iOS has no radio button, so the iOS idiom is a checkmark list or a
  segmented control, which is a different widget, not a styling of this one.
- **`Stepper` has no Android equivalent**, and the Android idiom is a row of buttons the
  app composes — which the framework can already express.

**2026-11-03, the owner's decision: build both as §12.2a exceptions**, as `TabView` on Android
is: each platform's own control where it has one, a construction where it has none. `Radio` is
`RadioGroup`, a group with `Picker`'s props, shown on iOS as a checkmark list; `Stepper` is a
− / value / + row on Android. The paragraph below is the reasoning they were reclassified
with, and still why each is built the way it is.

**Consequence for the target.** "32 widgets" is not the right denominator. A widget earns a
place in the catalogue by existing on every platform we render to; one that does not is
either an app-level composition or a platform-specific escape hatch (`.platform` in
`docs/11`), and forcing it into the contract would mean two renderers faking it. `Radio` and
`Stepper` are the first two entries to be reclassified, and the question should be asked of
every remaining entry before it is built, not after.

## 12.3 Structure and behaviour (not widgets, but shipped)

| Feature | Where | Status |
|---|---|---|
| Fine-grained signals | `modules/core` | done — glitch-free, property-tested on JVM/JS/Native |
| Keyed reconciliation | `Reconciler` | done — `Show`, `Switch`, `ForEach`, `Fragment`, in-place `moveAfter` |
| Virtualised list | `LazyColumn` + `RowSource` | done — all four recycle. Materialised rows for a 10 000-row list: GTK **205**, Android **66**, AppKit **40**, UIKit **34**. Rows the platform lets go of are discarded (disposed) on GTK, Android and UIKit (#78: scrolling all 10 000 rows holds 43 on AppKit and 46 on UIKit; a UIKit memory warning frees 10 cells and their 10 rows are discarded). AppKit was measured never to free one while mounted |
| List sections | `LazyColumn(section = …)` + `RowSections` | done — `UITableView` sections, `NSTableView` group rows, `GtkListView`'s section headers (GTK 4.12), and on Android a second row type in the platform's `listSeparatorTextViewStyle`. Headings float on Apple only |
| Reloading a list | `LazyColumn(refresh = Refresh(…)(…))` | done — `UIRefreshControl`; on Android `RefreshList`, a `ListView` with the pull written here, since the platform's own is AndroidX; Ctrl+R on GTK and ⌘R on AppKit with a spinner over the list. TalkBack has it among each row's actions (`RowActions`), since the pull is written here; for VoiceOver, UIKit's own control answers its three-finger swipe (not checked on a device) |
| What can be done to a row | `LazyColumn(swipe = item => Seq(SwipeAction(…)(…)))` | done — UIKit's own swipe; on Android `RowSwipe`, written here since the platform's is AndroidX, with the same actions in the long-press menu; the row's right-click menu on GTK and AppKit, after the row's own `contextMenu`. TalkBack lists them among the row's actions; UIKit gives its own to VoiceOver (not checked on a device) |
| Screen readers | `.accessibleLabel`, `.heading`, `TextRole.Title`, `TestScreen.unnamed` | headings: GTK's `HEADING` role, `setAccessibilityHeading` (Android 9 and later), the `.header` trait on UIKit, the `AXHeading` role on AppKit. Names: checked in the gallery on all four, and by `GalleryAccessibilitySpec` on every one of its screens. A `Row`, `Column`, `ZStack`, `Grid`, `Label` or `Image` with `onTap` is a button (a control keeps its own role and keys), a container named by what is in it, and takes Tab, Enter and Space on GTK, and on AppKit when the user has keyboard navigation on. On UIKit not a container that holds a control of its own; on Android TalkBack says it can be tapped, without the word button. In a GTK list Tab stops on the row first, then on what is tappable in it |
| Large text | every label, button and field | follows the system's text size, on iOS also while the app runs. At Android's largest size the last of several buttons in a `Row` is squeezed until its words break, so give such a row `wrap = true` |
| Right-to-left | `Row`, `Grid`, `Alignment.Start` and `End` | mirrored by each toolkit. Android does it only for an app whose manifest has `android:supportsRtl="true"`. Text itself goes by its own language there: an English label in an Arabic app stays at the left. Checked in the galleries: rows, grids and gaps on Android, the alignment of labels on iOS and macOS, nothing on GTK |
| Navigation | `Nav`, `NavHost`, `AppRoot` | done — stack, title, Up and toolbar actions are native chrome, and every renderer now consumes `AppRoot.pages` so the stack stays alive: `AdwNavigationView` on GTK (#32), `UINavigationController` on iOS and a sidebar on macOS (#29), a `FrameLayout` plus `android.transition.Slide` on Android. Android deliberately avoids Fragments — `android.app.Fragment` is deprecated and the AndroidX one would be a new dependency |
| Links and saved screens | `NavHost(links = Links(write, read))` | done — an intent on Android, whose instance state keeps the screens; the scene delegate in each app's `Host.swift` on iOS, whose state restoration does; `application(_:open:)` on AppKit; `GApplication`'s `open` on GTK, which also hands a second start's link to the running app. Checked from outside the app on all four: `bin/gtk-links.sh`, `examples/gallery/macos/links.sh` and the two galleries' `build` scripts. Web addresses (`https`) are read but not checked on a device: that needs a site that names the app |
| Theming | `Theme`, `ColorRole` | partial — role → platform token, **per-subtree `Provide`**; **`Accent` reaches buttons but not `ProgressBar`**, so two accent-coloured controls render in different colours (visible in `docs/screenshots/android-catalogue.png`) |
| ZIO bridge | `modules/effect-zio` | done — `asSignal`, `launch`, `RemoteData`, `ErrorPresenter`; runs on iOS |
| App directories and preferences | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on GTK (XDG directories, `FilePreferences`), Android (internal storage, `SharedPreferences`), and macOS and iOS (Application Support, Caches and the per-user temporary directory under the bundle id, matching Foundation's on both; `FilePreferences`, 2026-10-22, #98); a value reads back as the type it was written as on all of them. `docs/16` §16.6 |
| SQLite, through plain JDBC | `modules/sqlite`, `sqlite-android` | done on GTK (`scala-native-jdbc-sqlite` 0.0.7) and Android (Thicket's driver over `android.database.sqlite`). Every driver runs the same 27 `JdbcConformance` checks: xerial on the JVM and the Android driver pass all of them. The Native driver fails exactly 7, all upstream; `JdbcConformance.knownNativeFailures` lists them. (0.0.6 failed 3 more, swallowed errors, fixed upstream in 0.0.7.) Magnum works on Native; on Android it needs a one-line upstream fix (`docs/16` §16.5). macOS and iOS (#98, 2026-10-22, measured on 0.0.6): the same driver over the system `libsqlite3`, failing the same 5 that 0.0.6 failed on Linux, on macOS (`sqliteNative`) and on the iOS simulator (gallery self-test); not yet re-measured on 0.0.7. The bundled amalgamation would cost 1.09 MiB of the iOS app. `docs/16` §16.5 |
| Secrets | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on GTK (the Secret Service through libsecret, loaded with `dlopen`, so it's optional at run time: absent, `open` says why) and Android (AES-GCM under an Android Keystore key). Both pass all 11 `SecretsConformance` checks, and a secret written on one run is read back on the next. Done on Apple too (#108): the Keychain, through a C helper Scala Native compiles. The iOS simulator uses the app's data-protection keychain, which needs the host's entitlements. An unsigned Mac binary gets the login keychain, and a rebuilt binary can't read what an earlier build stored. 11/11 conformance on macOS and the iOS simulator, stored then kept in both galleries. `modules/services/docs/secrets.md` |
| Lifecycle and permissions | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on GTK and Android (2026-10-28), Apple (2026-10-30) — `AppLifecycle.state` (Foreground while a `ThicketActivity` is started, or while the GTK window is shown and not minimised or suspended) and `onTerminate`; `Permissions` (Android's dialog, one at a time; an undeclared permission throws; GTK grants all). The gallery's Device section drives them through each host. Apple (2026-10-30, #114): `thicket-services-apple`, scene notifications on iOS and `NSApp`'s occlusion state on macOS, each service's authorisation API; a missing `Info.plist` usage string throws. `modules/services/docs/device.md` |
| Location | `modules/location`, `location-android` | done on Android (2026-10-30) — the framework's `LocationManager` (GPS for `Fine` when fine permission is granted, else network), listened to only while the app is in front; `availability` says `NeedsPermission` or why it's `Unavailable`. GTK and macOS use `Location.unavailable` (`docs/16` §16.9, decision 7). The gallery's Location section is driven with `adb emu geo fix`. iOS (2026-11-01, #118): `thicket-location-apple` over `CLLocationManager`, its delegate in `thicket-services-apple`'s Swift library; the simulator is moved with `simctl location set`. `modules/location/README.md` |
| Notifications | `modules/notifications`, `notifications-gtk`, `notifications-android`, `notifications-apple` | done on every platform (2026-12-29) — put up now or at a time to come, taken back, and the one the user opened, also if that started the app. A desktop shows those to come only while the app runs, and a Mac app needs a bundle. `modules/notifications/README.md` |
| Motion | `modules/motion`, `motion-android` | done on Android (2026-10-30) — acceleration (gravity included), rotation rate and attitude through `SensorManager`, each a `Signal` at a requested `Rate`, running only while the app is in front; a sensor the device lacks is `Unavailable`. GTK uses `Motion.unavailable`. The gallery's Motion section is driven with `adb emu sensor set`. iOS (2026-10-31, #120): `thicket-motion-ios` over `CMMotionManager` (its own Swift library), acceleration converted from g and negated to Android's sign (unmeasured: no device); the simulator has no motion hardware, so the gallery checks each sensor's `Unavailable` reason and that nothing is started. macOS uses `Motion.unavailable`. `modules/motion/README.md` |
| App lock | `modules/services`, `services-android`, `services-apple` | done on Android and Apple (2026-12-29) — `AppLock` over `OwnerCheck`: the system's prompt for a fingerprint, a face or the PIN. The galleries' self-tests type a PIN into Android's prompt and show a face to the iOS simulator's. Android 8–10's lock screen, the iPhone's passcode and the Mac's prompt are unmeasured. GTK uses `OwnerCheck.unavailable`. `modules/services/docs/lock.md` |
| Connection | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on every platform (2026-12-29) — `Network.state`: offline, or online and whether metered. `modules/services/docs/network.md` |
| Clipboard | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on GTK (`GdkClipboard`, read asynchronously) and Android (`ClipboardManager`) (2026-10-30), and on macOS and iOS (`NSPasteboard`, `UIPasteboard`, #123, 2026-10-30) — text only. The gallery copies and pastes twice, each paste showing that round's copy; on Apple `bin/verify-apple.sh` reads the last copy from outside the app. On iOS, reading text this process did not write shows "Allow Paste". `modules/services/docs/clipboard.md` |
| Leaving the app | `modules/services`, `services-android`, `services-apple` | time to finish work, and the screen kept out of the app switcher (2026-12-29): a started service and `setRecentsScreenshotEnabled` (`FLAG_SECURE` before Android 13); `beginBackgroundTask` and a cover window on iOS. A desktop gives unlimited time and hides nothing |
| Haptics | `modules/services`, `services-android`, `services-apple` | done on Android (2026-10-30) — `performHapticFeedback`, which `build.sh` finds in the system's vibrator history; GTK uses `Haptics.none`. Apple (#123, 2026-10-30): iOS's feedback generators and macOS's `NSHapticFeedbackManager` (a Force Touch trackpad); the self-test can only show the calls return — the simulator plays nothing. `modules/services/docs/haptics.md` |
| Pickers | `modules/services`, `services-gtk`, `services-android`, `services-apple` | done on GTK (`GtkFileDialog`) and Android (the photo picker, the Storage Access Framework) (2026-10-30) — `Photos.pick(limit)`, `Documents.open(types)` and `save(name, bytes)`; every picked file is copied into the app's cache and handed back as a `Path`, by callback. The gallery's self-tests answer the real pickers: `build.sh` taps Android's, the GTK test answers the in-process chooser. Apple (2026-11-02, #125): `thicket-services-apple`, its own Swift library — `PHPickerViewController` and `UIDocumentPickerViewController` on iOS, tapped in the iOS gallery by the XCUITest tapper; `NSOpenPanel` and `NSSavePanel` sheets on macOS, whose OK cannot be pressed from the app on macOS 27 (the panels are out of process), so the self-test answers an accept through the panel's own completion with a known file and cancels with the panel's own `cancel(_:)`. `modules/services/docs/pickers.md` |
| Camera capture | `modules/camera`, `camera-android` | done on Android 10+ (2026-10-30) — `Camera.capturePhoto`: the camera app's screen, the photo copied into the app's cache as a JPEG, the MediaStore entry it was written to deleted; GTK uses `Camera.unavailable`. The gallery's self-test presses the emulator camera's shutter and Done, and backs out. iOS (2026-11-02, #129): `thicket-camera-apple` over `UIImagePickerController` (its own Swift library), the photo written as a JPEG and copied into the cache; the app's `Info.plist` must declare `NSCameraUsageDescription` (else `IllegalStateException`). The iOS 27 simulator has a camera screen whose shutter takes nothing: the gallery opens it, checks one request at a time, and closes it with its X; the capture itself is unmeasured (no device). macOS uses `Camera.unavailable`. `modules/camera/README.md` |
| Camera preview | `modules/camera`, `camera-android` | done on Android 8+ (2026-11-03, `docs/17` step 2) — `CameraPreview`: Camera2 into a `TextureView` through the embedding point (`dsl.Platform`), `capture` a JPEG from the same session, `facing`, `running`; runs only while mounted and in front. The gallery's self-test runs the emulator's back camera: frames, a capture of the session's size, Home closes it, front reopens it, no front camera says so. GTK uses `CameraPreview.unavailable` (§17.8.2: later). **Apple** (2026-11-03, #148, `camera-apple`): `AVCaptureSession` with an `AVCaptureVideoPreviewLayer` in a `UIView` / `NSView`, `AVCapturePhotoOutput` for `capture`; built and its unavailable and not-permitted paths self-tested on both, and on the Mac's front camera every live check passed (2026-12-28: frames, a JPEG, stop in the background, restart). **No session has run on iOS**: the iOS 27 simulator lists no `AVCaptureDevice` (`docs/decisions.md`, 2026-12-28). `modules/camera/PREVIEW.md` |
| Share | `modules/services`, `services-android`, `services-apple` | done on Android (2026-11-01) — `Share.text` and `Share.file` through the chooser; a file is copied and served by Thicket's own `ThicketFileProvider`, read-only, with a grant for the chosen app; the app declares the provider in its manifest. GTK uses `Share.unavailable`. The gallery's self-test shares to its own share target, tapped in the real chooser. Done on macOS and iOS (#134) — `NSSharingServicePicker` and `UIActivityViewController`, a C helper, no Swift; the subject through a `UIActivityItemSource` made at run time; on iOS an XCUITest taps "Copy" in the sheet and `simctl pbpaste` reads the text; no macOS service is driven. `modules/services/docs/share.md` |
| UI-thread seam | `UiThread`, `Host.install` | done — every host installs it since 2026-10-20; before that none did, so a ZIO effect's result was written from a worker thread. The default now throws |
| Apple ABI description + consistency check | `tools/shim-gen` | done — every `sui_*` function (110 externs in `Shim.scala`) and all 26 kind codes described; `thicket_apple.h` and `Shim.scala` are generated from it (adopted 2026-09-29, #3) and checked byte-for-byte; the two Swift shims' signatures and per-platform widget choice are checked against it, on any machine. Since #90 also `thicket-http-apple`'s 12 `thk_http_*` functions (`HttpAbi`): `thicket_http.h` and `HttpShim.scala` generated, `HttpShim.swift` checked |
| HTTP on Apple | `modules/http-apple` | done on iOS and macOS (#90) — `URLSessionBackend`, an sttp `SyncBackend` over `URLSession`, because the iOS SDK has no libcurl. Its own module and Swift library, not linked by an app that does not depend on it. The self-test checks against a local server pass on the iOS simulator and on macOS, among them one caliban-client query; each is seen to fail with its feature broken. Not a widget, so not in the gallery. The checks are now `examples/http`'s, shared by every platform; the Mac re-ran them there — 14/14 on macOS and the iOS simulator (2026-10-28, #112), with `bin/verify-apple.sh` running both so Apple CI does too |
| HTTP on GTK and Android | `modules/http-gtk`, `modules/http-android` | done (2026-10-27) — sttp's own backends failed the shared checks (`CurlBackend` 6 of 12, `HttpURLConnectionBackend` 10 of 12; docs/16 §16.4), so GTK has `LibcurlBackend`, over libcurl loaded with `dlopen`, and Android `AndroidHttpBackend`, a wrapper adding cancellation (it added repeated headers too until sttp 4.1.1 sent them itself). 12 of 12 each: `examples/http/selftest.sh linux` (in CI) and the Android gallery's self-test |

## 12.4 Props

All four renderers handle all **44** props, because `Prop` is an `enum` and the match is
exhaustive under `-Werror` — a new prop breaks every renderer until it is handled, which is
the point of doing this in Scala. (This section said 22, and then thirty, after more had
been added; the enum is the count.)

**"Handled" is not "honoured."** Since #76 (2026-10-21), every prop is honoured on every
renderer. (`OnTap` on Apple leaf views and `Text` on the UIKit Checkbox were on this list
until #75; `SafeArea` and `Padding` on a `Scroll` on Apple until #76, 2026-10-21: the safe area is
now added to the padding once the view is in a window, and a scroller's padding is its content
inset, as on GTK and Android.) `Message`, `Actions`
and `OnDismiss` were unreachable on Apple until `Alert` could be presented (#18), and
`ContextMenu` until #19.
`Axis` was the last prop that was genuinely ignored on a renderer that *could* act on it,
until Forgejo **#4**.

## 12.5 Renderers

| Renderer | Module | Layout mode | Virtual rows | Runs |
|---|---|---|---|---|
| GTK4 | `renderer-gtk` | ToolkitManaged | yes (`GtkListView`) | Linux, Scala Native |
| Android | `renderer-android` | ToolkitManaged | yes (`ListView`) | Android 26+, Scala on ART |
| AppKit | `renderer-apple` | ToolkitManaged | yes (`NSTableView`) | macOS, Scala Native + Swift shim |
| UIKit | `renderer-apple` | ToolkitManaged | yes (`UITableView`) | iOS simulator, Scala Native + Swift shim |
| Win32/WinUI | — | — | — | not started |
| DOM (dev canvas) | — | — | — | not started |

**Yoga is not wired in**: every container lays out its own children the platform way, which is what
"ToolkitManaged" says in the table. S4 proved Yoga is reachable; nothing depends on it. The unused
layout half of the `Renderer` contract was removed on 2026-12-30 (decision log).

## 12.6 What this list is for

**Division of labour.** Apple work is done on the macOS laptop, so anything AppKit/UIKit is
raised as an issue rather than attempted here. Horizontal `Scroll`, **#1** (virtualised
rows), **#2** (`ContentFit.Cover`), **#3** (shim generation), **#4** (the phase 2
widgets), **#18** (`Alert`, `Sheet`), **#19** (context menus) and **#25** (`AppRoot.pages`)
are done, and so is #69 (TabView: `NSTabViewController` with its segmented control on top,
`UITabBarController` as a child controller). Open for the Mac: nothing from the review (#75–#79, #87 and #96 are fixed).
An unbuilt kind is a labelled placeholder, and a named failure under self-test (#74); since
#69 no kind is unbuilt on Apple. Everything else is built and measured on the
Linux box.

Two rules, so it stays true:

1. A widget is **done** only when it is implemented on every renderer that exists and
   exercised by a self-test or a unit test. "Compiles" is not done.
2. A gap is recorded here the day it is found, with the workaround if there is one. A gap
   that only lives in a commit message is a gap nobody can plan around.

## 12.7 Phase 0 is closed; the MVP, proposed

**Phase 0 is done.** `docs/10` declared **GO** on 2026-09-19 against the gate in `docs/08`
§8.1 (S1 ∧ S2 ∧ S3). Everything since — four renderers, keyed reconciliation, navigation,
theming, virtualisation, the ZIO bridge — is already MVP work that was never named as such.
This section names it, so there is a finish line to steer at.

**Proposed MVP (0.1): a developer outside this repository can build and ship a real app for
Android, iOS and one desktop, without reading the framework's source.**

That phrasing, rather than a feature count, because it is falsifiable: hand the repo to
someone and watch. It implies five things, roughly in dependency order.

| # | Work | Why it is on the critical path |
|---|---|---|
| 1 | **Shim generation** (Forgejo **#7**, phase 1 — *adopted 2026-09-29, GitHub #3; Swift bodies deliberately stay hand-written*) — Swift, C header and Scala externs from one widget description | The Mac measured **11.0 non-comment Swift lines per exported function**, projecting ~240 functions for the v1 catalogue and roughly **5 200 lines of Swift maintained in duplicate** across the two shims (`docs/09`). Hand-writing the remaining 23 widgets four times over is the single largest cost in the project, and generation removes most of it. A prerequisite, not an optimisation. |
| 2 | **Widget breadth** — ~20 of the 32, chosen by what a real app cannot do without | `Toggle`, `Spacer`, `Slider`, `Picker`, `ProgressBar`, `ActivityIndicator`, `Alert`, `Sheet`, `TabView`. The demo currently fakes two of these. |
| 3 | **Apple parity** — done for the catalogue; #28 is a layout fix | `LazyColumn` silently mounting 10 000 rows on iOS was the worst kind of gap: it worked in the demo and died in an app. Now 40 rows on AppKit and 34 on UIKit. |
| 4 | **Native navigation containers** and per-subtree theming | The two places the framework currently asks the app to accept something non-native. |
| 5 | **Published artefacts and a getting-started** | Without these, "an outside developer" is not a thing that can be tested. |

**Explicitly out of the MVP:** Windows, Yoga/`FrameBased` layout, the Scala.js dev canvas,
the CLI, the inspector, and the cats-effect bridge. Each is real work with no dependent
above it.

**The test for done** is the one `docs/08` M4 already proposed and this repo can now
actually run: a real client app — the meal-planner against its Caliban server — built by
someone who did not write the framework, running on all three targets.

## 12.8 How the tests are run

**zio-test, every module, every backend.** `sbt "<module><Platform>/testOnly *"` — and
`testOnly *` rather than `test`, because sbt 2's `test` is incremental and will happily run
**zero** tests and report success.

| Target | Tests |
|---|---|
| `coreJVM` / `coreNative` | 234 / 233 — the signals' 31 among them; `TestScreen`'s 13 and 12 |
| `coreJS` | 230 — no `ThreadGuardSpec`, JS has no threads |
| `effectZioJVM` / `effectZioNative` | 25 |
| `servicesJVM` / `servicesNative` | 43 — storage 14, device 15, share 5, pickers 4, secrets 2, haptics 2, clipboard 1. The fakes and the shared logic; the real services are checked in the galleries |
| `servicesGtk` | 6 — storage 4, secrets 2: without libsecret, `open` says so; with the Secret Service, the 11 conformance checks and app isolation (required on CI, which starts a keyring) |
| `servicesApple` | 8, a Mac only (`bin/verify-apple.sh`'s `services` step) — directories 4, secrets 4: the 11 checks in the login keychain, which must be unlocked, so not over ssh |
| `cameraJVM` / `cameraNative` | 5 — `FakeCamera`, `FakeCameraPreview`, and both `unavailable` |
| `locationJVM` / `locationNative` | 7 |
| `motionJVM` / `motionNative` | 5 |
| `sqliteJVM` / `sqliteNative` | 3, and 2 of `SqlText` — one runs all 27 conformance checks against the driver: every one on the JVM, all but the 7 known upstream gaps on Native |
| `httpGtk` | 5 — curl's header block and error codes, and that libcurl loads; the exchanges are `examples/http`'s 12 checks, which CI runs too |
| `httpAndroid` | 5 — on the desktop JDK: a repeated header sent twice, through a redirect too; an interrupt returns at once; errors still sttp's |
| `shimGen` | 58 — seven or more for each Swift library's ABI |
| `sbtThicket` | 13 |

Measured 2026-12-28, after the modules were merged (#171), by comparing the test names with
those before: `AppleDirsSpec`'s 4 moved to the Mac and nothing else went. `sbt checkLinux` runs them, and
so does CI. The self-tests that day: GTK gallery **154** and todo **69**; Android gallery **109** and
todo **84**; macOS gallery **247** and todo **88**; iOS simulator gallery **258** and todo **83**.

How those grew: GTK gallery **150** and todo **69**
(`bin/gtk-selftests.sh`, which also fails on any `Gtk-CRITICAL`), Android gallery **100** and
todo **84** on the `s2test` emulator (2026-10-30, the storage section's checks each included,
secrets among them, the 14 HTTP checks, the Device section's 5 on GTK and 9 on Android, and
the Location section's 1 on GTK and 7 on Android, the Motion section's 1 and 8, and the
Clipboard and haptics section's 3 and 5, the Pickers and camera section's 6 and 10, the
Share section's 1 and 4, and, 2026-11-02, the Platform section's 6 on GTK, its heading among
them, and 5 on Android, and, 2026-11-03, the RadioGroup and Stepper section's 6 and 5).
The Android gallery's `build.sh` also checks that Back runs the terminate hook. HTTP on Linux: `examples/http/selftest.sh linux`,
**12**. Apple gallery (2026-10-22, #98): macOS **174**, iOS simulator **168**,
each with six storage checks; 2026-10-27 (#108): macOS **185**, iOS simulator **179**, the two
secrets checks included; 2026-10-30 (#114): iOS simulator **191** (179 + 12, the Device section),
macOS **195** (185 + 10; 191 with the screen locked, where the lifecycle checks are skipped);
2026-10-31 (#120): iOS simulator **196** (191 + 5, the Motion section), macOS **196** (195 + 1).
2026-10-30 (#123), measured apart: macOS **188**, iOS simulator ("iPhone Air") **182**, the
Clipboard and haptics section's 3 included. The two together are not measured yet.
2026-11-01 (#118): iOS simulator **199** (191 + 8, the Location section, the listeners counted
through a wrapping provider and in `libthicketdevice.a`), macOS **192** with the screen locked
(191 + 1, location unavailable).
2026-11-02 (#125), on this branch's base: iOS simulator ("iPhone 17e") **218** (207 + 11, the
Pickers section, driven through the real pickers), macOS **209** (196 + 13), screen unlocked.
2026-11-02 (#129, `bin/verify-apple.sh "iPhone Air"`, 19/19 steps): iOS simulator **213** (main's
checks + 6, the camera: ready, the screen up, one at a time, the X twice, a shutter that takes
nothing; the Device section's camera check flipped to `Granted`), macOS **197** with the screen
locked (+ 1: the desktop has no camera screen).
The pickers and the camera were each measured on their own branch; the gallery with both has not been run yet.
2026-11-02 (#134): macOS **208**, the Share section's 8 included (**204** with the screen locked,
in `bin/verify-apple.sh`); iOS simulator ("iPhone 18 Pro") **216**, its 9 included.
Each measured on its own branch; the gallery with both sections has not been run yet.
2026-11-03 (#150, `bin/verify-apple.sh "iPhone Air"`, 20/20 steps): iOS simulator **246**, macOS
**231** with the screen locked, the RadioGroup and Stepper section's 13 included on each.
2026-11-03 (#145): macOS **228** (224 with the screen locked), iOS simulator ("iPhone 17e")
**239**, each with the Platform section's 6, its heading among them.
2026-11-03 (#148, before main's RadioGroup and Stepper): macOS **230**, iOS simulator ("iPhone 18
Pro") **245**, each with the Camera preview section's 6, its heading among them (unmounted, the
fits, the aspect, both facings; no session could run on either, so the live checks were not
reached).

Four rules the migration established:

1. **Anything touching the signal graph needs `@@ TestAspect.sequential`.** The
   dependency-tracking context is two process-global `var`s, so parallel tests corrupt each
   other. zio-test runs a suite's tests in parallel by default.
2. **Suites sharing process-global state should be one spec.** `sequential` orders tests
   within a spec and promises nothing between specs, which zio-test runs concurrently, so
   two specs both installing `UiThread` and `ThreadGuard` can interleave. `EffectZioSpec`
   holds both the bridge and the remote-screen suites for this reason.

   *Weaker evidence than the others, and worth saying so.* This was adopted to fix a flaky
   test, and it did not: the flake was rule 3 below, and it kept failing for another two
   rounds. The rule stands on its own argument rather than on that failure, and merging the
   specs costs nothing — but it is a precaution, not a diagnosis, and it was presented as a
   diagnosis once already.
3. **A test's `UiThread` must marshal, not run inline.** `install(f => f())` runs the post
   on whatever thread called it — a ZIO fibre, typically — so signal writes land off the
   test thread and a spin-wait races on memory visibility. `TestUiThread` queues and drains,
   and so does `TestScreen`, which apps use.
4. **Never compare a stringified number.** Scala.js renders `7.0` as `"7"`. `TestRenderer`
   keeps numeric props in `nums: Map[String, Double]`, not in the string map.

And the process rule behind all four: **run the cross-built modules on all three
backends.** Phase 2 shipped a test that only ever passed on the JVM.

## 12.9 Coverage

```bash
./bin/coverage.sh
```

**94.04% statement, 88.22% branch**, 2507 of 2666 statements, measured 2026-10-21.

| Package | Statement |
|---|---|
| `thicket.tools.shim` | 96.71% |
| `thicket.signals` | 91.97% |
| `thicket.core` | 91.96% |
| `thicket.effect.zio` | 91.11% |

`effect.zio` moves by a statement or two between runs (90.37% and 91.11% on the same tree);
why has not been investigated.

From 2026-09-29 until #80 the script was not measuring `signals` or `core` (0.00% and 0.35%
on `9c98d28`), and the ratchet could not have failed anyway; both are explained under the
traps below. 91.10% / 87.64% on 2026-09-29 was the last reading before that.

The ratchet is in `build.sbt` (`coverageGate`, on the root project): **93% statement and
87% branch in total, and 85% statement for every package**. It exists to stop coverage
sliding, not to be hit exactly; raise it when the real number moves up. `bin/coverage.sh`
exits non-zero when any of it fails.

### What the number does *not* cover

**The three renderers.** GTK, Android and Apple are Scala Native and ART code, exercised by
self-tests that drive the real toolkit in a real process — 119 + 69 checks on GTK and 29 + 84
on Android (2026-10-21), 179 and 173 on macOS and iOS (2026-10-23, with the storage checks). scoverage instruments none of that, so those modules contribute
nothing to the figure above and **their absence is not a gap in testing**. The number is
coverage of the effect-free core, and quoting it as "the project's coverage" would be
wrong in both directions at once.

`thicket.renderer`, in `core` since 0.6.0, is excluded too: it is pure types with no tests of
its own, and its default methods are reached through the reconciler's tests either way.

### Four traps, each of which hands you a wrong answer silently

1. **sbt 2's disk cache restores compiled classes without running the compiler.**
   `scoverage.coverage`, the metadata that maps a measurement back to a statement, is a
   compile *side effect*, not a tracked output. A cache hit gives you instrumented classes
   with no metadata, and that module **disappears from the aggregate with no error**.
   `bin/coverage.sh` passes a fresh `-Dthicket.coverageRun`, which `coverageSettings` adds to
   the compile's options, so no cache entry can match and every run compiles; it still works
   after `target/out` is deleted. Without the marker, the same run, after deleting `target/out`,
   produced no report at all. Until #80 the script cleared the machine-wide `~/.cache/sbt/v2` instead.
2. **A coverage compile erases the module's measurements, and they are not written again.**
   The Scala 3 compiler deletes `scoverage.measurements.*` in the module's data directory
   every time it compiles with coverage on, and the runtime (`scala.runtime.coverage.Invoker`)
   records each statement once per JVM, through a file it keeps open. So anything that
   recompiles a module after its tests have run, in the same sbt invocation, leaves it near
   0%. `BuildInfoOption.BuildTime` did exactly that, regenerating `BuildInfo.scala` on every
   task: it is why `signals` read 0.00% and `core` 0.35% from 2026-09-29 until #81 made the
   timestamp opt-in. Turning it back on reproduces 0.49% / 0.54%. The per-package minimum is
   what catches this — the total alone still looked plausible at 47.90%.
3. **The minimums have to be on the project that aggregates.** `coverageAggregate` checks the
   root project's own settings. Until #80 they were set on the modules and the root kept the
   plugin's `coverageFailOnMinimum := false`, so a 47.90% report exited 0.
4. **A report with no metadata at all reads `100% of 0 statements`** and passes
   `coverageFailOnMinimum` at any threshold. The script fails on a zero statement count and
   on any of the four expected packages being absent from the report.

Related: the same disk cache does not notice a *deleted* source file (`decisions.md`,
2026-09-29). It is worth suspecting early.

## 12.10 Every new component goes in the gallery, in the same change

`examples/gallery` is one screen holding every component the framework has, built for GTK,
Android, macOS and iOS. It is a conformance surface, not a showcase, and the reason it is a
rule rather than a nicety is what the test suite cannot see: `TestRenderer` answers for
every widget, so a widget that renders on GTK and does nothing at all on Android passes the
whole suite. Only a screen that uses everything, rendered by each real renderer, catches
that.

So a change that adds a component is not finished until the gallery shows it. Not a
follow-up — a catalogue entry that appears on no screen is a claim nobody has checked, and
"native everywhere" is the framework's central claim.

Three conditions, spelled out in `examples/gallery/README.md`: it sits in a labelled
section; something **observable** proves it is bound rather than merely drawn (a `Label`
echoing a `TextField`, a `ProgressBar` driven by the `Slider` above it); and the states
worth reviewing are visible at once, including the disabled ones, since a state reached only
by interaction is a state no reviewer sees.

Note what does *not* need saying here: `Prop` is an exhaustive `enum` under `-Werror`, so a
new prop breaks every renderer until each handles it. The compiler enforces that. Nothing
makes a widget *demonstrate* itself, which is why this is written down.
