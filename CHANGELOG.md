# Changelog

What changes for someone building an app on Thicket, newest first. Every change that such a person
would notice adds a line under **Unreleased**, in the same PR. How each release was made and
checked is in [docs/14-releasing.md](docs/14-releasing.md) §14.5; why things are as they are, in
[docs/decisions.md](docs/decisions.md).

## Unreleased (1.0.0)

### Documentation

- **A guide, a cookbook and the way into the stores** are in [`site/`](site/_docs/index.md), with
  [what to change when moving from 0.6](site/_docs/guide/moving-to-1.0.md).

### Testing your screens

- **`thicket.testing.TestScreen`,** in `thicket-core`: a screen in memory that a test reads and uses as a person
  would (`typeText`, `tap`, `choose`, `shows`), with no device or window and any test library. `TestScreen.app` does
  the same for a whole app, with its navigation and title bar ([README](README.md#testing-a-screen)).

### Less to write

- **`effect.launchThen(result => …)`,** in `thicket-effect-zio`, runs an effect and hands its result over on the UI
  thread, where it may change signals. It used to take a `UiThread.run` by hand.
- **A `Show`, `Switch`, `ForEach` or `Fragment` can be a whole screen,** or a row of a list. It used to fail when it was
  shown, and needed a `Column` around it.

### Lists

- **Section headings:** `LazyColumn(meals, _.id, section = _.day)` puts a heading wherever that text changes, drawn
  the platform's own way. On iPhone and Mac the heading stays at the top while its rows scroll. Items whose section
  is blank are under none.
- **Reloading by hand:** `refresh = Refresh(model.loading)(model.reload())` on a `LazyColumn`. On a phone the list is
  pulled down; on Linux and Mac it is Ctrl+R or ⌘R. The spinner shows for as long as `model.loading` is true. In a
  test, `TestScreen.refresh()` asks for it and `isRefreshing` says whether it shows.
- **Swiping a row aside:** `swipe = meal => Seq(SwipeAction("Delete", destructive = true)(model.delete(meal)))` on a
  `LazyColumn`. On Linux and Mac the same actions are in the row's right-click menu, and on Android in its long-press
  menu too. In a test, `TestScreen.chooseFromMenu` chooses one.
- **On iPhone, a row grows when a text in it gets longer.** It kept the height it was first shown with, and the text
  was cut.

### Screen readers

- **Headings:** a `Label` in the `Title` style is now one to a screen reader, so people can jump to it, and
  `Label("Ingredients", style = TextRole.Caption).heading` makes one of a smaller label. A list's section headings
  are too. Nothing looks different.
- **`TestScreen.unnamed`** lists every control and image a screen reader could say nothing useful about, so a test can
  ask for none: `assert(screen.unnamed.isEmpty)`. `TestScreen.headings` lists the headings.
- **A text field without an `accessibleLabel`** is announced by its placeholder on every platform.
- **`accessibleLabel("")` on an `Image`** says it is only decoration, and a screen reader passes over it. On iPhone an
  image with a label is now announced; VoiceOver used to skip it.
- **On Android, TalkBack offers a row's swipe actions and reloading** in its actions menu. Reloading is called
  "Refresh" there; `Refresh(loading, title = "Actualizar")(…)` gives it a name in your app's language.
- **A tappable `Row`, `Column`, `ZStack`, `Grid`, `Label` or `Image` is a button:** it is announced as one on iPhone,
  Mac and Linux, a container by the text in it. A control with `onTap`, such as a field or a slider, stays what it is.
  On Linux Tab stops on it and Enter or Space taps it; on a Mac too, for people who have keyboard navigation on.
  Before, it could only be clicked. On Android nothing changes: TalkBack already says it can be tapped.
- **On Android, a field's `accessibleLabel`** no longer hides what was typed from TalkBack.

### Large text and right-to-left

- **`Row(wrap = true)`** goes on to another line where its children don't fit. It is for buttons and tags, which at a
  large text size were squeezed or cut.
- **On Android, right-to-left languages need `android:supportsRtl="true"`** on `<application>` in `AndroidManifest.xml`.
  Without it Android lays every app out left to right. New apps have it; add it to an app made before 1.0.
  With it, the gaps in a `Row` and a `Grid` are mirrored too.
- **On iPhone, labels and text fields follow the text size** while the app is open, as buttons already did, and a text
  field uses the system's body text size.
- **On iPhone, a label aligned to the start follows a direction that changes while the app runs** (#215). It stayed on
  the left, while one aligned to the end moved.

### Fixed everywhere

- **A `Show`, `Switch` or `ForEach` directly inside another one** could show its content in the wrong place, or crash
  the app on Linux, iPhone and Mac, when what came before it had gone.
- **A row added to a `ForEach` after one that shows nothing** went to the top. It goes to the end.
- **A row that fails while it is being added** no longer leaves parts of itself on the screen.
- **The rows of a `LazyColumn` inside `Provide`** use that theme. They had the app's.

### Fixed on Linux

- **SQLite, on iPhone and Mac too:** a connection that writes while another does waits for it, up to three seconds. It
  failed at once.
- **Leaving a screen with a `LazyColumn`** left a reference to it behind, which could crash the app later.

### Fixed on Android

- **A damaged SQLite database is no longer deleted.** Android does so by itself, and the app went on with an empty one.
  Opening or reading it now throws an `SQLException`, as on the other platforms, and the file stays as it is.
- **SQLite:** a `WITH … INSERT` given to `execute` is run; it did nothing and said it had worked. A script of several
  statements is refused, where only the first ran. `execute` takes a `PRAGMA` that answers. After a commit that fails the
  connection still works, and a query run again no longer keeps the memory of the one before. With auto-commit off, a
  connection that isn't doing anything no longer locks the others out.
- **A `Column` with a `Spacer` in it, inside a `Row`,** had no width, so nothing in it showed.
- **A `Column` inside a `Row` is as tall as the `Row`,** as on the other platforms, so a `Spacer` in it pushes what
  follows down to the bottom.

### Links and keeping your place

- **Links open your app at the right screen:** `NavHost(nav, links = Links(write, read))` gives each screen an address,
  such as `/recipe/7`. The screen opens over what the user was doing, and Back returns there. Each app also names its
  links in its manifest or `Info.plist` ([README](README.md#links-to-your-app-and-keeping-its-place)).
- **Your place is kept:** with those addresses, an app that Android or iOS closed in the background opens again with the
  same screens in the same order. On iOS an existing app needs the new lines in `Host.swift`, its bridging header and
  `Info.plist`; without them it works as before.
- **On Linux, starting an app that is already running** brings its window to the front. It used to open a second window.

### The API that 1.0 promises

- **The renderer contract is in a package of its own,** `thicket.renderer.spi`: `Prop`, `WidgetKind`,
  `Renderer`, `RowSource`, `Reconciler`, `Mounted`, `Host` and the renderers' helpers. It may change in a
  minor release; everything else public stays compatible through 1.x
  ([docs/14](docs/14-releasing.md) §14.2). An app that only builds screens changes nothing: `Icon`,
  `TextRole`, `TextInput` and the rest of what the `dsl` takes stay in `thicket.renderer`.
- **Gone:** `Renderer.layoutMode`, `measure` and `setFrame` with their types, which the framework never called, and
  `thicket.renderer.Rgb`, a second copy of `thicket.core.Rgb`.
- **No longer public:** the cases of `Element`, and `Attr`. Build elements with the `dsl`.
- **No longer public: the renderers' own parts** (`GtkRenderer`, `AndroidRenderer`, `AppleRenderer`, `Shim`,
  `Handles` and the like), the classes behind `AndroidSqlite.driver`, and `PickedFiles`, `SharedFiles`,
  `StringPreferences`, `AndroidPreferences`, `AppleDirs` and `XdgDirs`. An app starts from `GtkApp`, `AppleApp` or
  `ThicketActivity`, as before.
- **For self-tests:** `GtkInspect` and `AppleInspect` are in `thicket.renderer.gtk.testing` and
  `thicket.renderer.apple.testing`, with a new `AndroidInspect` in `thicket.renderer.android.testing`. What only tests
  used on `GtkApp`, `AppleApp` and `ThicketActivity` (`rootHandle`, `pageHandles`, `topPage`, …) is there too. These
  three packages may change in a minor release.

### Text fields

- **What a field is for:** `TextField` and `SecureField` take `input = TextInput(…)`: the keyboard, what
  is capitalised, whether it is corrected, what the platform may fill in, and the word on the action
  key. `TextInput.email` and `TextInput.verbatim` are ready made. Addresses, user names, passwords
  and codes are never capitalised or corrected.
- **Return:** `.onSubmit { … }`. On a phone the keyboard then goes away, unless the focus moved to
  another field.
- **Focus:** `.focused(signal)(onChange)` moves the keyboard focus and hears where it goes.
- **Several lines:** `TextArea(note, placeholder = "Notes", lines = 3)(note.set)` is as tall as the lines
  asked for and scrolls past them. Return makes a new line; `input`, `.focused` and `.enabled` work as on
  a `TextField`.
- **Changed on Android:** a `TextField` is one line, as on every other platform. It used to accept
  line breaks.

### Controls

- **`enabled` may be a signal** on `Button` and `IconButton`, and `.enabled(…)` turns any other control
  on and off. A `RadioGroup` or `SegmentedControl` on Android, and a `RadioGroup` or `Stepper` on
  Apple, now turn off with everything in them.

### On a phone

- **Fixed on Android:** a live camera preview starts again after another app took the camera. It stayed frozen when the
  user opened the camera screen over it and went straight back (#184).
- **Fixed on iPhone:** a page opened while the one before it was still sliding away was closed again.
- **Fixed on Android:** `.safeArea()` works on a page opened later, and on anything shown later. It was drawn under
  the title bar.
- **The keyboard no longer covers what you type.** On iPhone, a `Scroll`, a `LazyColumn` or a `TextArea`
  makes room for it and the field with the focus is scrolled into view; a drag down onto the keyboard
  puts it away. On Android the screen ends where the keyboard starts, for an app on `ThicketActivity`.
- **Changed on iPhone:** a `Checkbox` is a box to tick with its words beside it, pressed anywhere, not
  a switch. A `Toggle` is still the switch.
- **Changed on iPhone:** a `Button` and a `Picker` are at least 44 points each way, follow the text size
  the user chose, and take the lines a long title needs (#180).

### Notifications

- **The app's own notifications**, in a library of their own, `thicket-notifications`, with one for each
  platform: `show(Notice("tea", "Tea is ready"))`, `schedule(notice, atMillis)`, `cancel`, and
  `onOpen(id => …)` for the one the user opened, which also hears the tap that started the app. On a
  phone those to come outlive the app and a restart. What to declare is in
  `modules/notifications/README.md`.

### Leaving the app

- **Time to finish:** `BackgroundWork.begin("save")(onExpired)` keeps a phone from stopping the app in the
  middle of a save or an upload: about 30 seconds on iOS, about a minute on Android, which needs one
  line in the manifest and no permission.
- **The app switcher:** `ScreenPrivacy.hideInSwitcher(true)` keeps the screen's content out of it, on iOS
  and Android. On Android, opened straight from the app, it still shows the live screen.

### The app lock and the connection

- **An app lock:** `AppLock` opens for whoever passes the phone's own check, and locks again when the app
  has been out of sight for a while. `OwnerCheck.ask` is that check alone: a fingerprint, a face or the
  PIN. Android needs `USE_BIOMETRIC` in the manifest, iOS `NSFaceIDUsageDescription`. Not on GTK.
- **The connection:** `Network.state` is a signal: offline, or online and whether the data is metered.
  Android needs `ACCESS_NETWORK_STATE` in the manifest.

### Images

- **A large picture no longer holds up the screen.** Over 64 KB of encoded data it is decoded on another
  thread and shown when it is ready; a smaller one is there at once, as before. An array given to
  `ImageSource.FromBytes` must not be changed afterwards.
- **On Android, a picture far larger than the screen** is decoded at a half or a quarter of its size, which
  Android would otherwise refuse to draw.

### If you wrote your own renderer

`Prop` has five new cases: `Input`, `Lines`, `OnSubmit`, `Focused` and `OnFocusChange`. `WidgetKind` has
one: `TextArea`.

## 0.6.0 (2026-12-29)

### Fewer libraries: change your dependencies, not your imports

70 published modules became 32 (#171). **Package names are the same.** The old names stop at
0.5.0; there are no relocation POMs, so an app that keeps an old name stays on 0.5.0 for it.
Do not mix the two: an old `thicket-clipboard` beside a new `thicket-services` puts the same
classes on the classpath twice.

| Until 0.5.0 | From 0.6.0 |
|---|---|
| `thicket-signals`, `thicket-renderer-api` | `thicket-core` |
| `thicket-storage`, `-secrets`, `-device`, `-clipboard`, `-haptics`, `-pickers`, `-share` | `thicket-services` |
| `thicket-storage-gtk`, `-secrets-gtk`, `-device-gtk`, `-clipboard-gtk`, `-pickers-gtk` | `thicket-services-gtk` |
| `thicket-storage-android`, `-secrets-android`, `-device-android`, `-clipboard-android`, `-haptics-android`, `-pickers-android`, `-share-android` | `thicket-services-android` |
| `thicket-storage-apple`, `-secrets-apple`, `-device-apple`, `-clipboard-apple`, `-haptics-apple`, `-pickers-apple`, `-share-apple` | `thicket-services-apple` |
| `thicket-camera-preview` | `thicket-camera` |
| `thicket-camera-preview-android` | `thicket-camera-android` |
| `thicket-camera-preview-apple` | `thicket-camera-apple` |

The Scala.js and Native suffixes (`_sjs1_3`, `_native0.5_3`) are as before. Unchanged: `core`,
the renderers, `effect-zio`, `http-*`, `sqlite*`, `location*`, `motion*` and `sbt-thicket`.

In `sbt-thicket`, for Apple apps:

| Until 0.5.0 | From 0.6.0 |
|---|---|
| `thicketDeviceApple`, `thicketPickersApple` | `thicketServicesApple`: one directory with both libraries |
| `thicketCameraApple` (iOS), `thicketCameraPreviewApple` | `thicketCameraApple`: one directory with both, on macOS too |
| `ThicketNativeFlags.appleDevice`, `applePickers`, `appleCameraPreview` | `ThicketNativeFlags.appleLibraries(dirs*)` |

The `.a` files and headers keep their names.

`thicket-services-gtk` and `-apple` depend on their renderer. Storage and secrets alone used
not to.

### Real iPhones

The Apple jars carry an `ios/` slice of every Swift library, and `thicketIosTarget :=
ThicketIosTarget.Device` builds for a phone (#161, #170). The hello template has been signed,
installed and used on an iPhone 13.

### Threads

The signal graph belongs to the thread that called `Host.install`, not to the first thread that
touched a signal (#173). Apps that use `GtkApp`, `AppleApp` or `ThicketActivity` change nothing.
If you call `ThreadGuard.owningThread` yourself, call it on the UI thread.

### Camera

The camera preview has run on a real camera on Apple, a Mac's (#148). Not yet on an iPhone's.

## 0.5.0 (2026-12-28)

Newer versions of everything underneath; Thicket's own API does not change.

- **Built with** sbt 2.1.2, Scala Native 0.5.13, ZIO 2.1.27, sttp 4.1.6, the Android Gradle Plugin
  9.5.3 and JDK 25. `sbt-thicket` still loads in sbt 2.0.x.
- **Stay on ZIO 2.1.27 for Android:** 2.1.28 calls `Runtime.version()`, which Android lacks.
- `AndroidHttpBackend` no longer adds repeated headers itself: sttp sends them since 4.1.1.
- Known fault: the Apple jars carry Swift libraries for the simulator only. Fixed in 0.6.0.

## 0.4.0 (2026-12-27, tagged only)

Never published to Maven Central; its changes are in 0.5.0.

- `CameraPreview.captureBytes` answers with the JPEG itself, for an app that encrypts a photo before
  storing it. On Android the photo is never in a file; elsewhere it goes through one, deleted at once.
- `AndroidCameraPreview(maxPhotoPixels = …)` takes photos larger than the preview. The default is the
  preview's own size, as before.

## 0.3.0 (2026-12-01)

Everything here is additive.

- **Camera preview on iOS and macOS:** the new `thicket-camera-preview-apple` (#158).
- **Android apps outside this repository:** `ThicketAndroidPlugin` in `sbt-thicket`, with `thicketApk`
  and `thicketApkRelease`, and the `templates/hello-thicket-android` starting point (#164).
- Fixed on Apple (#159): a `Platform` view showed "not available" instead of its view, and the
  Stepper's label dropped trailing zeros.

## Before 0.3.0

0.2.0 (2026-11-09) was the first release on Maven Central. 0.1.0 (2026-10-04) was a tag only.
