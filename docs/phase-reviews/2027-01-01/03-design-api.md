# 03. Design and the app-facing API

Repo at 38a0202. By reading only; nothing was built or run. `core/…` is
`modules/core/shared/src/main/scala/thicket/…`. **[API]** = changes the app-facing API, so before RC1 or not until 2.0.

**The rule behind several findings.** MiMa compares bytecode (`build.sbt:167-178`). From RC1:

- **Can be added later:** new functions, modifiers and enum cases; an overload taking a `Signal` where there was a plain
  value; a parameter at the *end* of a `dsl` function, if an overload without defaults keeps the old signature
  (*suspected*: try it once with `-Dthicket.compatibleWith` before relying on it).
- **Can't:** a field's type, a parameter's name or order, an abstract method on a trait an app implements, and, without
  hand-written forwarders, a new field on a case class.

## P1

- **A-1** · P1 · confirmed · `modules/renderer-apple/src/main/scala/thicket/renderer/apple/AppleApp.scala:87-163` ·
  **`Screen.actions` is never shown on iPhone or Mac.** The host reads `pages`, `title` and `savedScreens`, never
  `root.actions`; the shims' `sui_pages_add` takes only a title, and no `rightBarButtonItem` or `NSToolbar` exists. ·
  Any app with actions: the cookbook's "Save" (`examples/cookbook/…/Screens.scala:98-103`) can't be reached there.
  `docs/12:257` says done on every renderer, `TestScreen.tap` finds them, and no Apple gallery check looks. · Bar
  buttons on iOS, a toolbar on macOS, a gallery check, and a Mac issue. I would hold RC1 for it.
- **A-2** · P1 · confirmed · `core/core/Nav.scala:37-58`, `core/core/NavHost.scala:100-101` · **A screen's title, its
  actions and `Action.enabled` are fixed when the screen is built.** · "Save" can't be off until the form is valid, and a
  recipe's screen can't be titled with a name that is loaded or edited; the only way round is `nav.replace`, which
  rebuilds the screen. `Button` and `Tab` take signals for the same things. · `title: String | Signal[String]`,
  `actions: Seq[Action] | Signal[Seq[Action]]`, `enabled: Boolean | Signal[Boolean]`; `NavPage` and every host follow
  them. These are field types, so never again after RC1. Best done with A-1. · [API]
- **A-3** · P1 · confirmed · `core/renderer/spi/Reconciler.scala:439-470`, `core/core/Element.scala:115` · **A
  `LazyColumn` row is reused for another item with everything that was not a signal still in it.** `bind` only sets the
  row's `Var`; `spec.key` is not used on this path. · After a scroll: `accessibleLabel(item.now.name)` or
  `IconButton(Icon.Delete, s"Delete ${item.now.name}")` names the wrong row to a screen reader; a `Var` made in the row
  (open or closed), the focus and typed text move to another item; a handler with `val m = item.now` above it acts on the
  wrong item. The scaladoc says "semantically identical to ForEach — same keying", and `how-it-works.md` says a row
  keeps its focus and text. No renderer-independent test covers it, and `TestScreen` mounts every row, so it can't show
  it. · Either reuse a row only for its own key, or rebuild the body when the key changes (slower scrolling), or keep it
  and say so in both documents, with A-4 done and `TestScreen` recycling. The owner's choice; behaviour freezes too. ·
  [API]
- **A-4** · P1 · confirmed · `core/core/Element.scala:282, 354, 917, 927` · **No signal where siblings take one:**
  `accessibleLabel`, `IconButton`'s icon and label, `contextMenu`'s items, `Checkbox`'s label, `placeholder`, `Link`'s
  `url`, `Sheet`'s title, `Slider`'s and `Stepper`'s bounds. · A Play/Pause or star button must be rebuilt with `Switch`
  on every press, which loses the focus (#223); in a list A-3 makes the label wrong. The renderers already take
  `Glyph`, `AccessibleLabel` and `ContextMenu` in `update`. · Widen to `A | Signal[A]`; at least the first three.
  Overloads could come later, but two shapes of one function is what we would live with. · [API]
- **A-5** · P1 · confirmed · `core/renderer/spi/Reconciler.scala:439-465` · **Rows of a `LazyColumn` inside `Provide`
  lose the theme.** `RegionSlot` keeps `declaredTheme` and restores it; `VirtualRows.bind` does not, and the toolkit
  binds rows after `Provide` has returned. · `Provide(red)(LazyColumn(…)(i => Button(…)…))`: every row bound later gets
  the app-wide colours. `ProvideSpec` has no `LazyColumn`. · Capture `Theme.active` in `VirtualRows`, wrap the
  `Slot.build` in `bind` with `Theme.withActive`, and test it with `virtualising = true`.
- **A-6** · P1 · confirmed · `core/core/Element.scala:222-242` · **`Button(role: ColorRole)` is the wrong type, and
  `Danger` does nothing by default.** · With the platform's theme `tintOf(Danger)` is `None`, so `Prop.Fill(None)` is
  sent and no renderer draws anything destructive; the scaladoc promises "the platform's accent or destructive styling".
  `role = ColorRole.Surface` and `OnAccent` also compile. There is no way to ask for a quieter or a main button. · A
  `ButtonRole` enum (`Normal`, `Prominent`, `Destructive`) in `thicket.renderer`, mapped to `destructive-action`,
  `.destructive` and so on; the theme's colour on top if there is one. · [API]
- **A-7** · P1 · confirmed · `core/renderer/Values.scala:177-181` · **`Icon.Platform(gtk, sfSymbol, androidDrawable)`
  has no room for Windows, which is 1.1.0.** · A fourth field breaks every app that built one, by source and by
  binary. · A value made by steps: `Icon.platform(fallback = Icon.Star).gtk("…").apple("…").android("…")`, or
  parameters that are all optional on a class with a private constructor. · [API]
- **A-8** · P1 · confirmed · `core/renderer/Values.scala:108, 324, 341, 360`, `core/core/Nav.scala:37, 50`,
  `modules/notifications/…/Notifications.scala:32`, `modules/location/…/Location.scala:23`,
  `modules/services/…/device/Device.scala:113` · **The types most sure to grow are open case classes:** `TextInput` (#228
  adds a field now), `Screen`, `Action` (an icon), `MenuItem` (destructive, icon), `AlertAction`, `SwipeAction`, `Notice`
  (sound, group), `Fix` (speed, heading), `Device`. · Each new field changes the constructor, `apply` and `copy`, and
  breaks patterns. Also: a callback in the second list is not part of `==`, so two `MenuItem`s with different handlers
  are equal, which `Reconciler.scala:200` already works round. · Follow `Refresh` and `Links`: a final class with a
  private constructor and `apply`, no `copy` or extractor; `with…` methods as `Theme.withColor` has. Leave `Rgb`,
  `CalendarDate`, `Vec3`, `Attitude` and `AppDirs`. · [API]
- **A-9** · P1 · confirmed · `build.sbt:172-177` and the files below · **Self-test hooks and platform internals are public
  in the modules, on the stable side.** The #198 clean-up covered the renderers; the filters leave out only
  `thicket.renderer.*.testing`. · [API]
  - *Nested `object testing`:* `AppleDevice`, `AppleBackgroundWork`, `IosScreenPrivacy`, `AppleNetwork`,
    `ApplePickers`, `AppleShare`.
  - *For checks:* `AndroidCamera(onSwept)`, `AndroidCameraPreview.sizesForTests`, `AppleClipboard.changeCount`,
    `AppleSecrets.keychain`, `URLSessionBackend.liveRequests`, `ThicketFileProvider.reads`, `SecretsConformance`,
    `JdbcConformance` (with `knownNativeFailures`, which changes with the driver).
  - *Plumbing:* the `RequestCode`s, `AndroidPermissions.systemNames`, `AndroidHaptics.perform` and `constant`,
    `AndroidNotifications.Channel` and `NoticeId`, `AndroidMotionProvider.androidType` and `delay`,
    `IosMotionProvider.g`, `acceleration` and `interval`, `AndroidLocationProvider.toFix`, `AppleShare.SharedDir`,
    `ThicketFileProvider.directory`.
  - **Fix:** plumbing `private[thicket]`; the rest to `thicket.<service>.<platform>.testing` packages, excluded as the
    renderers' are. `docs/14` and `promise.md` then name them.

## P2: the API

- **A-10** · P2 · confirmed · `core/renderer/Values.scala:324-367`, `core/core/Nav.scala:50` · One idea, four types
  that differ for no reason: `label` in three and `title` in `SwipeAction`; `onSelect()` in three and `onTap()` in
  `Action`; `destructive` missing from `MenuItem`, so a swipe's "Delete" stops being destructive in the desktop's menu
  (`Reconciler.scala:202`); `enabled` in two. · `label`, `onSelect`, `destructive` and `enabled` on all but the alert.
  `SwipeAction` has not been released, so its rename is free. · [API]
- **A-11** · P2 · confirmed · `modules/services/…/device/Device.scala:62-78` · `PermissionStatus.Denied` is both "not asked
  yet" and "refused for good", so an app can't choose between "Allow" and "Open Settings", and `NeedsPermission` leaves
  a button that does nothing. Our own self-test needed the difference (`AppleDevice.testing.notYetAsked`). A fourth case
  later breaks every exhaustive match. · Add `NotAsked` (on Android kept by Thicket, since the system doesn't say), and
  a way to open the app's settings. · [API]
- **A-12** · P2 · confirmed · `modules/services/…/device/Device.scala:99-110` · `Unavailable(reason: String)` is English, and
  the scaladoc and guide show it to the user (`Label(why)`). The app can't translate it, nor tell "location is turned
  off" (can be fixed) from "no such hardware" (can't) except by its text. · Add a cause the app can match on
  (`Unsupported`, `TurnedOff`, `NotSetUp`, `Busy`), and call the text a developer's. · [API]
- **A-13** · P2 · confirmed · `modules/effect-zio/…/UiRuntime.scala:29` · `UiRuntime[R]` is invariant, where
  `zio.Runtime[+R]` is not. `SubscriptionRef.asSignal` asks for `UiRuntime[Any]`, so an app whose only given is
  `UiRuntime[Db]` doesn't compile; nor does passing it to a screen like the cookbook's `(using UiRuntime[Any], Owner)`. ·
  `UiRuntime[+R]`: `R` only appears in allowed places (`Runtime[R]`, `ZIO[R, …]` as an argument). · [API]
- **A-14** · P2 · confirmed · `core/core/AppRoot.scala:28-87` · `AppRoot` is a public trait made for hosts, and apps build
  one: `AppRoot(title0 = …)` is a parameter name nobody wants for years; there are no `actions` for an app of one
  screen; and `element`, `pages`, `savedScreens` and `NavPage` are the hosts' own. Of the hosts none reads `element`;
  `TestScreen` does, so it tests another path than the one that ships. · `AppRoot(screen: Screen)` beside
  `AppRoot(title, content)`; seal the trait and make the hosts' members `private[thicket]`. · [API]
- **A-15** · P2 · confirmed · `core/core/UiThread.scala:37-53`, `core/signals/ThreadGuard.scala`,
  `modules/core/native/…/GcState.scala:49` · Host wiring on the stable side: `UiThread.install`, `installed` and
  `notInstalled`, `ThreadGuard` whole, and `GcState`'s `releaseMainThread`, `reacquireMainThread`, `scalaDepth` and
  `managed`. Apps need `UiThread.run`, and `GcState.guarded` if they write C callbacks. · Move the rest to `spi` (`Host`
  is there), or make it `private[thicket]`. · [API]
- **A-16** · P2 · confirmed · `modules/location/…/Location.scala:84`, `modules/motion/…/Motion.scala:88`,
  `GtkPlatformView.scala:30`, `ApplePlatformView.scala:43`, `AndroidPlatformView.scala:30` · Contracts for platform
  code, promised to apps. `MotionProvider` passes an attitude as a `Vec3`. A new method on either provider breaks its
  implementers, and `GtkPlatformView` names `sn.gnome`'s `Ptr[GtkWidget]`, so the promise also covers a 0.x binding
  library. · Providers to an `spi` package with the same terms as the renderer's; say in `docs/14` that the GTK type
  follows the binding. Also say there whether apps may implement the service traits (`Share`, `Haptics`…): if so, none
  of them can gain an abstract method. · [API]
- **A-17** · P2 · confirmed · service constructors · Getting one service differs by platform for no reason an app can see:
  `AndroidHaptics` is an object and `AppleHaptics()` is not; `AppleOwnerCheck` and `AndroidOwnerCheck(context)`;
  `GtkSecrets.open` and `AppleSecrets.open` give `Either`, `AndroidSecrets(context)` doesn't; `IosScreenPrivacy` and
  `IosMotion` beside fourteen `Apple…`; `GtkStorage(appId)`, `AppleStorage(bundleId)`, `AppleSecrets.open(service)` for
  one value. · `X(…)` for all, `open` with `Either` on all three for secrets, one prefix, `appId`. · [API]
- **A-18** · P2 · confirmed · `modules/services/…/haptics/Haptics.scala:49` · `Haptics.none(reason)` is `unavailable(reason)` in
  Location, Motion, Camera, CameraPreview, Share, Notifications, ScreenPrivacy and OwnerCheck. `Photos` and `Documents`
  have neither, though they have `availability`. · Rename it and add the two. · [API]
- **A-19** · P2 · confirmed · `Secrets.scala:30-44`, `Storage.scala:57-85`, `Clipboard.scala:24-32` · Three stores, three sets
  of verbs: `get/set/delete`, `getString/putString/remove`, `get/set`. · `get…/set…/remove` in all. · [API]
- **A-20** · P2 · confirmed · `Lock.scala:92`, `TestScreen.scala:373`, `GtkApp.scala:138`,
  `LibcurlBackend.scala:221` · Time is `FiniteDuration` in `AppLock`, `Long` milliseconds in `waitUntil`, and `Int`
  milliseconds in `postToUiAfter` and `pollMs`. · `FiniteDuration` for every length; epoch milliseconds for a moment
  are fine, as Native has no `java.time`. · [API]
- **A-21** · P2 · confirmed · `UiThread.scala:53`, `Device.scala:48`, `Leaving.scala:45` · `UiThread.run(() => …)`,
  `onTerminate(() => …)` and `begin(name)(() => …)` want a function; every handler in the `dsl` is by-name, which the log
  of 2026-09-30 gave as the reason to change `Action`. · By-name in all three. · [API]
- **A-22** · P2 · confirmed · `RecordingHaptics.scala:29`, `RecordingShare.scala:28`, `Fakes.scala`, `FakePickers.scala`,
  `FakeCamera.scala`, `FakeNotifications.scala:25` · The fakes can't grow or don't say enough: `Option[Impact]` has no
  place for a third kind of tap (iOS's success and error); `Either[String, (Path, String)]` drops the subject; `allowed`
  is an `Availability` in one and a `Boolean` in another; `FakePhotos`, `FakeDocuments`, `FakeCamera`, `RecordingShare`
  and `RecordingHaptics` are always `Available`, so a test can't reach the other branches. None for `BackgroundWork` or
  `ScreenPrivacy`. · Small record types, and `var availability: Availability` in each. · [API]
- **A-23** · P2 · confirmed · `GtkApp.scala:450-456`, `AppleApp.scala:168-173` · `GtkApp.run(id, width, height): Int` and
  `AppleApp.run(title, width, height): Unit`: the same look, another first argument. Apple's title is replaced at once
  by `AppRoot.title` (`:117`); GTK's own scaladoc still shows `run("id", "Title")`. Android has a `theme` to override
  and these two have none. · `run(appId, width, height, theme = Theme.platform)` on both. · [API]
- **A-24** · P2 · confirmed · `core/core/Theme.scala:72-74` · The scaladoc says that an app's colour follows light and dark
  only if "the app supplies both", and there is no way to supply both, nor to know which is on. · A second set,
  `Theme.platform.withColor(role, light, dark)`, or take the sentence out and plan it with A-35's signal. As `Theme` is
  a case class, settle its shape now (A-8). · [API]
- **A-25** · P2 · confirmed · `core/core/Element.scala:446-467` · `Slider` checks none of what `Stepper` does: `min > max`, NaN
  and infinite bounds pass to each toolkit, which answers in its own way. Their default ranges differ too (0–1, 0–100).
  · The same `require`s. Throwing where it did not is a change of behaviour, so now. · [API]

## P2 and P3: behaviour and structure

- **A-26** · P2 · confirmed · `modules/services-android/…/AndroidShare.scala:126-149` · `ThicketFileProvider` appends every read
  to a public, never emptied buffer, in production: it grows for the life of the process and keeps who read what. ·
  Record only under self-test (see A-9).
- **A-27** · P2 · confirmed · `GtkTabs.scala:39-55`, `GtkRenderer.scala:60` · The pattern of the last review is still
  in `GtkTabs`: nine maps by handle, released by hand in `destroy` (`:246`), and outside `tableEntries`, so the leak check
  can't see them (Apple adds `tabs.entries`). `AndroidTabs` has five, also outside `tableEntries`. The maps in the
  renderers themselves are registered and swept. No leak found today. · One `TabState` per handle, or `perHandle`, and
  count them.
- **A-28** · P3 · confirmed · `GtkApp.scala:264`, `ThicketActivity.scala:143`, `AppleApp.scala:140` · Keeping a mounted
  page per entry (mount under a child owner, drop what left, dispose both) is written three times, and its rules were
  learned one host at a time (the untracked mount, P1-9). · A `MountedPages[H]` in `spi`.
- **A-29** · P3 · confirmed · `modules/sqlite/{jvm,native}/…/SqliteDataSource.scala`, `SharedFiles.safeName`,
  `PickedFiles.safeName` · The first two files are identical; the functions nearly. · A shared JVM and Native source
  folder; one `safeName(name, fallback)`.
- **A-30** · P3 · confirmed · `core/renderer/spi/Reconciler.scala:20`, `core/core/Element.scala:36` · `thicket.core` and
  `thicket.renderer.spi` import each other (`Attr` holds `Prop`; the reconciler uses `dsl` and `Theme`), and `UiThread`
  is in one and `Host` in the other. One module, so nothing breaks. Modules otherwise point the right way: services to
  `core`, platform modules to the shared one, none back. · Leave it.
- **A-31** · P3 · confirmed · `core/core/Element.scala:466-477, 646-657`, `core/renderer/Values.scala:88, 147, 290, 320, 335` ·
  `Picker`'s documentation is on `RadioGroup`, so `Picker` has none; `Toggle` has two comments, of which one is lost. Seven
  stable types explain themselves by a link into `spi`. · Move them; explain in place.
- **A-32** · P3 · confirmed · `core/core/Element.scala:936, 955, 973` · `.heading` on anything but a `Label` throws, while
  `.onSubmit` on a `TextArea` and `.focused` on a `Label` are silently ignored. · Throw in the same way, before RC1. ·
  [API]
- **A-33** · P3 · confirmed · `core/testing/TestScreen.scala:115-119, 145, 225-275` · `nth` works for half the steps:
  not `valueOf`, `chosenIn`, `setValue`, `setDate`, `choose` or `chooseFromMenu`. `setDate` has no question to match.
  `unnamed` answers in `WidgetKind`'s names, which may change in a minor release. All but the last can be added later. ·
  [API]
- **A-34** · P3 · confirmed · smaller names, cheap now and never again · [API]
  - `AppLock.turn(on, reason)` → `setEnabled`; `forget()` → `turnOffUnasked()`; `askByItself` → `askOnReturn`.
  - `asSignal` on a ZIO gives `RemoteData`, on a stream a bare value, and `asRemoteSignal` is the stream's `RemoteData`:
    `asRemoteSignal` for both.
  - `RemoteData(signal)(view)` is `Switch(signal)(view)` under another name: take it out.
  - `Rate.Normal`, `UI`, `Game` are Android's words: `Slow`, `Medium`, `Fast`.
  - `TabView(…)(tabs: Element*)` accepts a `Label` as a tab; what each renderer does is *suspected* to differ.
    `require` a `Tab`, or something that makes them.
  - `ImageSource.FromFile(path: String)` needs `.toString` after every picker and camera, which give `Path` (Scala.js has
    no `Path`, hence the `String`): an overload for JVM and Native can come later.
- **Missing beside what exists, and can wait, as they only add:** a delayed `UiThread` call for shared code; `Show` with a
  plain `Boolean` and `ForEach` with a plain `Seq`; cross-axis alignment for `Row` and `Column`; `maxLines` on `Label`; a
  time picker; `mapError` and `getOrElse` on `RemoteData`; `Notices` with a sound.

**The `spi` line holds.** No public signature in `dsl`, `thicket.core`, signals, `thicket.testing`, `thicket-effect-zio` or a
service names a type from `thicket.renderer.spi`. `Attr`, `Element`'s cases and `withAttr` are `private[thicket]`. What
crosses it is documentation (A-31), strings (A-33), and host code on the wrong side (A-9, A-14, A-15, A-16).

## A-35: #222 to #230, a shape for each

Three rules from what is there: what an element *is* is a modifier taking `A | Signal[A]`; what the app must answer has a
second list with `onChange`; what the phone does is a trait with `availability`, `unavailable(reason)` and a fake.

| Issue | Shape | Conflict or care |
|---|---|---|
| #222 announce | `ScreenReader.announce(text: String, interrupt: Boolean = false)` in `thicket.core`, by-host as `UiThread.run` is; `.liveRegion` on a `Label`, which throws elsewhere as `.heading` does. `TestScreen.announced: Seq[String]`, like `openedLinks` | A global, unlike the services: needed from any code, and only the host can do it. `TestScreen` must put the old one back in `close()`, as with `UiThread`. `Announce.say` names a verb twice |
| #223 reader focus | `.readerFocused(value: Signal[Boolean])(onChange: Boolean => Unit)`, as `.focused`. `TestScreen.readerFocus: Option[String]` | "Give it to the one with the same key" can't work in a `LazyColumn` while rows are reused without their key: settle A-3 first. GTK has no reader focus apart from the keyboard's: say so |
| #224 expanded | `.expanded(value: Boolean \| Signal[Boolean])`, `.selected(…)` the same; `Disclosure(title: String \| Signal[String], open: Boolean \| Signal[Boolean])(onChange: Boolean => Unit)(content: => Element)` | The issue's `Disclosure(title, open)(content)` has no `onChange`, so the app could not refuse, unlike every other control. In a list, a `Var` for "open" made in the row moves to another item (A-3) |
| #225 tab height | no API | A Mac issue |
| #226 no screenshots | `ScreenPrivacy.blockCapture(block: Boolean)` and `captureAvailability: Availability` | One `availability` can't speak for two abilities; `Motion.availability(sensor)` is the precedent. Before Android 13 both use `FLAG_SECURE`: `hideInSwitcher(false)` must not undo `blockCapture(true)`. An abstract method, so before RC1 |
| #227 screen on | `trait ScreenAwake { def availability: Availability; def hold(): Disposable }` in `thicket.device`, `ScreenAwake.unavailable(reason)`, `FakeScreenAwake.held: Int` | Not a global object, as the issue has it. Kept across an Android rotation. Apps will ask for `hold` with an `Owner`: say `owner.own(awake.hold())` |
| #228 private typing | `TextInput(learns: Boolean = true)` beside `corrects: Boolean = true`, with `learnsText` settled for `exact` text as `correctsText` is | `privately` is an adverb among nouns and verbs. It adds a field to a case class: with A-8, before RC1. Changes nothing on GTK and macOS: say so. iOS's refusal is for the whole app, in `Host.swift`, so the field can't promise it |
| #229 text size | `Display.textScale: Signal[Double]` in `thicket.core`, set by the host; `TestScreen.setTextScale(1.5)` | Not `Device.textScale`: `Device` is a case class the host hands over, so a field breaks it, and every screen would need one passed in. `Display` leaves room for `isDark` (A-24) and the locale; there is no dark-mode signal today, though the issue speaks of one |
| #230 8 MB stacks | no API | On iOS `Host.swift` has to set it, before `ScalaNativeInit()`; `AppleApp` runs after that. On macOS there is no such file, so whether `AppleApp` is early enough is *suspected*: check with a deep recursion on a new thread |

## Not looked at

- Nothing was compiled: A-13, and the forwarder in "the rule behind several findings", are from reading the types.
- The Swift shims beyond searching for A-1; the http modules' behaviour; `AndroidSqlite`'s JDBC class; `sbt-thicket`'s
  settings and the templates, which apps also live with.
- The renderers' drawing code, except where a finding led there. I did not check every `Prop` on every platform for
  silent differences; the renderer reviews have that.
