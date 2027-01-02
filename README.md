<p align="center">
  <img src="thicket-logo.svg" width="230" alt="Thicket">
</p>

# Thicket

**Native thick-client UIs in Scala 3.** One `Element` tree, real platform widgets —
`android.view.*` on Android, UIKit/AppKit on iOS and macOS, GTK4 on Linux.

Scala 3.9 · sbt 2.1.2 · Scala Native 0.5.13 · Apache-2.0 · **0.6.0 on Maven Central, 1.0.0 on its way**

<p align="center">
  <img src="docs/screenshots/android-todo.png" width="260" alt="The demo app on Android">
</p>

---

**Using Thicket:** a guide, a cookbook of tested recipes, how to get into the stores, and how to move to 1.0 are in
[`site/`](site/_docs/index.md). `sbt site/docsSite` builds them, with the API, into a website. This README is about the project.

## Why

Scala covers the server (JVM), the browser (Laminar, Tyrian) and the command line (Scala
Native). It has **no answer for the thick client** — no way to ship a Scala app to a phone
or a desktop that looks and feels like it belongs there. Kotlin has Compose Multiplatform,
Dart has Flutter, JS has React Native, C# has MAUI, Rust has Tauri. Scala has nothing, and
that gap keeps it out of an entire class of products.

Thicket does not draw its own widgets. Every leaf of the tree is a real `GtkButton`,
`android.widget.Button` or `UIButton`, so platform fidelity is true *by construction* and
accessibility comes with the control rather than being retrofitted onto a canvas.

## Status — read this before you start

| | |
|---|---|
| Works today | Linux/GTK4, Android, macOS and iOS — the same app on all four. On a real iPhone too, tried on an iPhone 13 |
| Widgets | **26 of 32** as widgets, all 26 measured on every renderer (`TabView` reached AppKit and UIKit in [#69](https://github.com/rleibman/thicket/issues/69); `RadioGroup` and `Stepper`, built as §12.2a exceptions, in [#150](https://github.com/rleibman/thicket/issues/150): radio `NSButton`s and an iOS checkmark list, `NSStepper` and `UIStepper`). **32 of 32** covered, counting the six the framework provides another way (SafeArea and Link as props, List as `LazyColumn`, NavigationStack as `Nav`, Menu as a context-menu prop, Toolbar as screen actions) → [docs/12](docs/12-component-status.md) |
| Navigation | Native container on all four: `AdwNavigationView`, a `FrameLayout` + `Slide`, `UINavigationController`, a macOS sidebar. Back gesture and title bar are the platform's own |
| Theming | By role, scoped to a subtree with `Provide` |
| Published artefacts | **0.6.0 on Maven Central** (2026-12-29), group `net.leibman`, 32 modules: the framework, every renderer and device service, and the `sbt-thicket` plugin with `ThicketAndroidPlugin`. What changed in each release: [CHANGELOG](CHANGELOG.md). [docs/14](docs/14-releasing.md) |
| API stability | **None yet.** Expect breaking changes until 1.0.0, each listed in the [CHANGELOG](CHANGELOG.md). What 1.0 will promise: [docs/14](docs/14-releasing.md) §14.2 |
| Windows | Not started. Planned for 1.1.0, not 1.0.0 ([docs/13](docs/13-phases.md) §13.6) |

The parts that exist are finished on all four platforms rather than sketched on one: each widget is on every renderer, with
a self-test on each host that reads the tree back out of the real toolkit. Where a prop is handled but not yet honoured on a
platform, docs/12 §12.4 says which.

An app can be built from outside this repo,
from Maven Central alone, on GTK, Android, macOS and the iOS simulator —
`bin/verify-getting-started.sh`, `bin/verify-getting-started-android.sh` (on the emulator)
and `bin/verify-getting-started-apple.sh` check exactly that, by building a template outside
the repo against the released artefacts and running it. On an iPhone, the template
built from this repository with `thicketIosTarget := Device` has been installed and used
(iPhone 13, #161). Device builds need 0.6.0 or newer.

## Getting started

### Prerequisites

| For | You need |
|---|---|
| Everything | JDK 21+, [sbt 2](https://www.scala-sbt.org/) (`cs install sbt`), [coursier](https://get-coursier.io/) |
| Linux desktop | the apt packages below |
| Android | Android SDK (platform 36 + build-tools), an emulator or device |
| macOS / iOS | Xcode, on a Mac — see [spikes/MAC-SETUP.md](spikes/MAC-SETUP.md) |

### Linux

```bash
sudo apt install clang libunwind-dev pkg-config libgtk-4-dev libadwaita-1-dev librsvg2-common
```

| Package | Needed for | Verified against |
|---|---|---|
| `clang` | Scala Native compiles and links through it | 21.1.6 |
| `libunwind-dev` | Scala Native's unwinder — the runtime will not link without it | 1.8.3 |
| `pkg-config` | the build runs `pkg-config --cflags gtk4 libadwaita-1` and the matching `--libs` to get the compile and link flags, so a missing `pkg-config` fails the *build*, not just the link — and says which packages to install | 2.5.1 |
| `libgtk-4-dev` | the GTK4 renderer | 4.22.4 |
| `libadwaita-1-dev` | `AdwNavigationView`, for native navigation containers. GTK core has no equivalent — `GtkStack` gives transitions but no back-gesture semantics | 1.9.1 |
| `libidn2-dev` | only for HTTP: sttp-model links libidn2 for host names (`thicket-http-gtk` loads libcurl itself at run time) | 2.3.8 |
| `librsvg2-common` | gdk-pixbuf's SVG loader: GTK draws an `Image` from an SVG file or SVG bytes through it, as the gallery and todo apps do with the logo. Usually already present with a desktop | 2.61.3 |
| `python3` | `bin/coverage.sh` reads the scoverage report with it | any 3.x |

The `-dev` packages are the point: the runtime libraries alone are not enough, because
Scala Native compiles against the C headers.

Everything else is fetched by coursier and needs nothing installed. `bin/logo-assets.sh`,
which regenerates the logo's PNGs and app SVG from `thicket-logo.svg`, also needs Inkscape 1.x.

### Run the demo in one command

```bash
git clone git@github.com:rleibman/thicket.git
cd thicket
sbt --error counterGtk/nativeLink
./target/out/native0.5/scala-3.9.0/counter-gtk/counter-gtk
```

That is the Todo demo: a bound text field, a checkbox, keyed list rows, navigation, and a
10 000-row virtualised list. The first `nativeLink` takes a few minutes; after that it is
seconds.

For Android, with an emulator running:

```bash
./examples/todo-android/build.sh   # builds the Scala, hands the JAR to Gradle, installs, launches
```

### Or see every component at once

```bash
sbt --error galleryGtk/nativeLink
./target/out/native0.5/scala-3.9.0/gallery-gtk/gallery-gtk
```

`examples/gallery` is one screen holding every component the framework has, built for all
four platforms. It is a conformance surface rather than a showcase: `TestRenderer` answers
for every widget, so a widget that renders on GTK and does nothing at all on Android would
pass the whole unit-test suite. Only a screen that uses everything, rendered by each real
toolkit, catches that — which is why adding a component without adding it here is treated as
an incomplete change ([docs/12](docs/12-component-status.md) §12.10).

`THICKET_GALLERY_SELFTEST=1` makes it read the tree back out of the toolkit and print
pass/fail per component.

### Your first app

This is `examples/counter-gtk/src/main/scala/example/Counter.scala` in full — the smallest
complete Thicket app, and it compiles:

```scala
package example

import thicket.core.AppRoot
import thicket.core.dsl.*
import thicket.renderer.gtk.GtkApp
import thicket.signals.Var

object Counter {

  def main(args: Array[String]): Unit = {
    val _ = GtkApp.run("dev.thicket.counter", 380, 220) {
      val count = Var(0)

      AppRoot(
        "Thicket counter",
        Column(spacing = 16, padding = 24)(
          Label(count.map(n => s"Count: $n")),
          Row(spacing = 8)(
            Button("−")(count.update(_ - 1)),
            Button("+")(count.update(_ + 1)),
            Button("Reset")(count.set(0))
          )
        )
      )
    }
  }
}
```

Point `counterGtk`'s `Compile / mainClass` at `example.Counter` in `build.sbt`, then
`nativeLink` and run it as above.

### Your own project, outside this repo

`templates/hello-thicket` is a complete standalone sbt project — copy it anywhere:

```bash
cp -r templates/hello-thicket ~/my-app && cd ~/my-app
sbt nativeLink && ./target/out/native0.5/scala-3.9.0/hello-thicket/hello-thicket
```

It depends on published artefacts rather than on this repo: by default the latest release on
Maven Central, `0.6.0`. To build it against this checkout instead, publish locally first and
name that version:

```bash
cd /path/to/thicket && sbt 'coreNative/publishLocal; rendererGtk/publishLocal; sbtThicket/publishLocal'
cd ~/my-app && THICKET_VERSION=<the version sbt printed> sbt nativeLink
```

The whole of the build configuration is one plugin:

```scala
// project/plugins.sbt
addSbtPlugin("net.leibman" % "sbt-thicket" % thicketVersion)

// build.sbt
lazy val app = project.in(file(".")).enablePlugins(ThicketGtkPlugin)
```

`ThicketGtkPlugin` brings `sbt-scala-native`, adds `thicket-core` and `thicket-renderer-gtk`
at its own version, and sets the GTK `nativeConfig` — the `pkg-config` compile and link
flags, `LTO.none`, `Mode.debug`, `GC.immix`. Before it existed an app copied about a dozen
lines of that out of Thicket's own `build.sbt`, and got a link failure with nothing pointing
at the cause if it got the GC wrong. The flags are not a second copy: `build.sbt` and the
plugin compile the same source file. See
[tools/sbt-thicket/README.md](tools/sbt-thicket/README.md).

If you would rather name the artefacts yourself, the suffixes are explicit because **sbt 2
has no `%%%`**:

```scala
libraryDependencies ++= Seq(
  "net.leibman" % "thicket-core_native0.5_3"         % thicketVersion,
  "net.leibman" % "thicket-renderer-gtk_native0.5_3" % thicketVersion
)
```

**On Apple** the plugin also carries the Swift shim: `thicket-renderer-apple`'s jar contains
`libthicketapple.a` for macOS, the iOS simulator and iPhones (since 0.6.0), and the plugin unpacks it from the
resolved jar, so nothing has to be cloned or built (#41).

- **macOS** — `enablePlugins(ThicketMacPlugin)`. A plain binary, like GTK's:
  [templates/hello-thicket-macos](templates/hello-thicket-macos).
- **iOS simulator** — `enablePlugins(ThicketIosPlugin)` builds the Scala half as a static
  library; iOS needs a Swift host that owns `main`, so the template is a directory with one:
  [templates/hello-thicket-ios](templates/hello-thicket-ios), run with
  `ios-app/build-app.sh`. For an iPhone, see the template's README.

`./bin/verify-getting-started-apple.sh` checks both on a Mac.

**On Android** sbt compiles the Scala and the app's own Gradle project packages it, because
Gradle's Scala plugin cannot be applied to an Android module (`docs/18`).
[templates/hello-thicket-android](templates/hello-thicket-android) is the sbt project plus an
`android/` Gradle project that is yours to change, with the three settings Scala needs on
Android already in it:

```bash
cp -r templates/hello-thicket-android ~/my-android-app && cd ~/my-android-app
sbt thicketApk          # a debug APK; thicketApkRelease for the R8-shrunk one
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

`enablePlugins(ThicketAndroidPlugin)` adds `thicket-renderer-android`, `-release 17` and the
SDK's `android.jar` for compiling (from `ANDROID_HOME`), and `thicketApk` copies the app's
jars into `android/app/libs` before running Gradle, which needs a non-EA JDK 17+
(`JAVA_HOME`). `./bin/verify-getting-started-android.sh` builds it outside the repo, installs
it on the emulator, and taps the button. `ThicketAndroidPlugin` is in releases from 0.3.0 on;
against this checkout, use the local publish above with `rendererAndroid/publishLocal` added.

`./bin/verify-getting-started.sh` checks all of the above still works, by building the
template outside the repo against a fresh local publish. See
[docs/14-releasing.md](docs/14-releasing.md) for versions and the compatibility policy.

**What is going on.** `count` is a `Var` — a signal. `count.map(...)` is a derived view, not
a subscription, so it needs no lifetime management. `Label` takes either a `String` or a
`Signal[String]`; given a signal, a change re-renders that one label and nothing else. There
is no `setState`, no virtual-DOM diff of the whole app, and no effect type in sight.

### The three concepts

**1. Signals.** Fine-grained reactivity — push-mark, pull-validate, glitch-free, with an
equality cutoff. A change touches only the widgets that actually read it.

```scala
val items = Var(List.empty[Item])
val done  = items.map(_.count(_.done))   // a derived view: no Owner, no disposal
val label = Signal.computed(s"${done()} of ${items().size} done")   // memoised, scoped
```

**2. Elements.** A description of the UI, not the UI itself. Structure that changes over
time is explicit, so the reconciler knows what to do with it:

```scala
Show(model.isEmpty)(Label("Nothing left to do."))            // conditional subtree
Switch(route)(r => screenFor(r))                             // one of N
ForEach(items, key = (i: Item) => i.id) { item => ... }      // keyed; reorders in place
LazyColumn(items, key = (i: Item) => i.id) { item => ... }   // virtualised: only visible rows exist
LazyColumn(meals, _.id, section = _.day) { meal => ... }     // the same, under headings
LazyColumn(meals, _.id, refresh = Refresh(loading)(reload())) { meal => ... } // pull down, or Ctrl+R / ⌘R
LazyColumn(meals, _.id, swipe = meal => Seq(SwipeAction("Delete")(delete(meal)))) { meal => ... } // or a right click
```

**3. Effects at the edges.** The core is synchronous and effect-free. ZIO arrives through a
bridge, so a ZIO service layer drives the UI without the widget API knowing about `F[_]`:

```scala
val user: Signal[RemoteData[Throwable, User]] = fetchUser(id).asSignal
Switch(user) {
  case RemoteData.Loading   => Label("Loading…")
  case RemoteData.Failed(e) => Label(s"Failed: ${e.getMessage}")
  case RemoteData.Done(u)   => Label(u.name)
}
```

A cats-effect bridge is planned; the core needs no change to accept one.

### Theming

Name a *role*, not a colour. Roles map to each platform's own tokens, so dark mode and the
user's accessibility contrast settings keep working:

```scala
Theme.install(Theme.platform.withColor(ColorRole.Accent, Rgb(0x2E, 0x6F, 0x40)))
```

There is deliberately no way to say "grey #767676". A theme that pushes its own palette at
every platform is how cross-platform apps come to look like none of them.

### Running the same app on another platform

The app is a function; each host mounts it.

```scala
// Linux
GtkApp.run("dev.example.app", 460, 440) { MyApp(model) }

// Android: extend ThicketActivity, which mounts the pages and applies title, Up, menu and Back
class MainActivity extends ThicketActivity {
  protected def createApp(saved: Option[Bundle])(using Owner) = TodoApp(model)
}
```

`examples/shared/TodoApp.scala` knows nothing about any platform; `counter-gtk`,
`todo-android` and `todo-apple` each mount it in a handful of lines. That is the whole
porting story.

### Links to your app, and keeping its place

Give `NavHost` an address for each screen, and a link opens the app there, whether or not it is running:

```scala
NavHost(nav, links = Links[Route](
  write = { case Route.Home => "/"; case Route.Recipe(id) => s"/recipe/$id" },
  read  = {
    case "/"             => Some(Route.Home)
    case s"/recipe/$id" => Some(Route.Recipe(id))
    case _               => None
  }
))(screenFor)
```

`myapp://recipe/7` and `https://example.com/recipe/7` are both read as `/recipe/7`. The screen opens on top of what
the user was doing, and Back returns there. A link that `read` answers with `None` changes nothing.

The same addresses keep the user's place: when Android or iOS closes the app in the background, it opens again with the
same screens in the same order. Half-typed text and the scroll position are not kept. On Linux and Mac an app starts
at its first screen.

Each platform is told which links are the app's in its own file:

| | |
|---|---|
| Android | In `AndroidManifest.xml`, `android:launchMode="singleTop"` on the activity, and an `<intent-filter>` with `VIEW`, `DEFAULT`, `BROWSABLE` and `<data android:scheme="myapp" />` |
| iOS | `CFBundleURLTypes` in `Info.plist` for links, and `<bundle id>.screens` in its `NSUserActivityTypes` to keep the place. `Host.swift` passes both on; an app made before 1.0 copies the new lines from [the template's](templates/hello-thicket-ios/ios-app/Sources/Host.swift) and its bridging header |
| macOS | `CFBundleURLTypes` in the app bundle's `Info.plist` |
| Linux | In the `.desktop` file, `Exec=myapp %u` and `MimeType=x-scheme-handler/myapp;` |

A test follows a link with `screen.follow("myapp://recipe/7")` on a `TestScreen.app`.

### Testing a screen

`TestScreen` holds a screen in memory, and a test reads and uses it as a person would. It is in
`thicket-core`, needs no device or window, and works with any test library:

```scala
import thicket.testing.TestScreen

val screen = TestScreen(profileScreen(model))
screen.typeText("Name", "Ann")       // a field, by its placeholder
screen.tap("Save")                   // a button, by its text
assert(screen.shows("Saved"))
screen.close()
```

A step a person couldn't do, such as tapping a button that is turned off or behind an alert, fails
and lists what is on the screen. A switch or slider has no text of its own, so it is found by its
`accessibleLabel`. `TestScreen.app(navHost)` tests a whole app, with its title, title bar actions and
Back. For something that loads in the background, `screen.waitUntil(screen.shows("Loaded"))`.

Signals belong to one thread, so don't run these tests in parallel with each other. Layout, colours
and the keyboard are the platform's, and only a device or a window shows those.

### Screen readers

The controls are the platform's own, so TalkBack, VoiceOver and Orca already know what each one is. Your app says what
each is *for*:

```scala
Label("Ingredients", style = TextRole.Caption).heading           // people jump from heading to heading; a Title is one already
Toggle(model.hideDone)(model.hideDone.set).accessibleLabel("Hide completed")
Image(photo).accessibleLabel("The finished soup")
Image(flourish).accessibleLabel("")                              // decoration: passed over
```

A container, `Label` or `Image` that has `onTap` is a button to a screen reader, and on a desktop to the keyboard: a
tappable `Row` is announced by the text in it. A control, such as a field, a slider or a toggle, keeps its own role and
keys. On iPhone a tappable container that also holds a button or a field is read part by part instead, or what
it holds could not be reached.

Buttons and check boxes are announced by their text, and a text field by its placeholder unless it has an
`accessibleLabel`. A test finds what was forgotten on the screen it shows:

```scala
assert(screen.unnamed.isEmpty)       // else, for example: Toggle after "Hide completed"
```

## What it measured

Not asserted — measured, with the method recorded in
[docs/10](docs/10-phase-0-findings.md) (the to-do app's figures in §10.9) and the spike reports.

| | |
|---|---|
| To-do app's size, iPhone | **3.6 MB**, in the smallest release build |
| To-do app's size, Android | **276 KB** release APK |
| Start-up, Android emulator | 829 ms, against 775 ms for much the same screen in plain Java |
| Start-up, Linux | 432 ms, against 361 ms for much the same screen in C with libadwaita |
| Start-up, iPhone simulator | 425 ms for the first prototype, vs React Native 702 ms |
| Signal update | 77 / 219 / 419 ns per node (JVM / Native / JS), budget 1 000 ns |
| Mount 10 000 rows | ~56 ms; single-row update ~1.5 ms |
| 10 000-row list | ~66 live views on Android, ~205 on GTK |

## Project layout

```
modules/
  core/              signals, the renderer contract, element tree, reconciler, navigation, theming (JVM / JS / Native)
  effect-zio/        the ZIO bridge
  services/          storage, secrets, lifecycle and permissions, app lock, connection, clipboard, haptics, pickers, share;
                     services-gtk/, services-android/, services-apple/
  camera/            a photo from the camera screen, and a live preview in the app's layout; camera-android/, camera-apple/
  location/          the device's position; location-android/, location-apple/ (GTK: Location.unavailable)
  notifications/     the app's own notifications, now or later; notifications-gtk/, -android/, -apple/
  motion/            acceleration, rotation rate, attitude; motion-android/, motion-ios/ (GTK, macOS: Motion.unavailable)
  sqlite/            SQLite through plain JDBC; sqlite-android/ (a JDBC driver), Native via a library
  renderer-gtk/      GTK4           (Scala Native)
  renderer-android/  android.view   (Scala on ART)
  renderer-apple/    AppKit + UIKit (Scala Native + Swift shim)
  http-apple/        an sttp backend over URLSession, for iOS (no libcurl) and macOS
  http-gtk/          an sttp backend over libcurl, for GTK (in place of sttp's CurlBackend)
  http-android/      sttp's HttpURLConnectionBackend, with cancellation
examples/
  shared/            TodoApp — the platform-free demo every host mounts
  counter-gtk/       the todo app on GTK (the name predates it)
  todo-android/  todo-apple/
  gallery/           every component on one screen, for every platform, with self-tests
  cookbook/          the recipes the documentation site shows, with their tests
  http/              the same HTTP checks against a local server for every platform's backend
                     (Linux and Apple hosts here; Android's run in the gallery's self-test)
tools/               shim-gen (the Apple ABI), sbt-thicket (the published plugin)
bin/                 checks: GTK self-tests, getting-started, coverage, the Mac's verify-apple
site/                the documentation site for app developers: guide, cookbook, stores
docs/                the plan, the findings, the living status, phase reviews
spikes/              phase 0's briefs and reports (the code is at commit 8eccd90)
```

Writing a renderer means implementing one trait, `Renderer`: creating, updating, inserting,
moving, removing and destroying widgets, presenting the ones that float (`Alert`, `Sheet`),
a virtualising list and posting to the UI thread.
It has absorbed four structurally different toolkits; when it grows, every renderer breaks
until it is handled, which is the point:
[`modules/core`](modules/core/shared/src/main/scala/thicket/renderer/spi/Renderer.scala).

## Development

```bash
sbt --error checkLinux      # every test on every backend, format, headers, every renderer and example compiled
bin/gtk-selftests.sh        # both GTK self-tests; fails on a failed check or any Gtk-CRITICAL
SELFTEST=1 examples/gallery/android/build.sh   # the gallery on an Android device or emulator, HTTP checks included
sbt --error httpLinux/nativeLink && examples/http/selftest.sh linux   # the HTTP checks over thicket-http-gtk
SELFTEST=1 examples/todo-android/build.sh
```

`checkLinux` is what CI runs (`.github/workflows/ci.yml`), with the GTK self-tests under
xvfb; the Apple self-tests run on a self-hosted Mac (`apple.yml`). Counts as of 2026-12-28:
core 207 (signals included), effect-zio 25, services 36, location 7, motion 5, camera 5 and
sqlite 3 per backend, services-gtk 6, http-gtk 5, http-android 5, shim-gen 58, sbt-thicket 13,
and on a Mac services-apple 8. Self-test checks: GTK 154 + 69, Android 109 + 84, macOS 247 + 88,
iOS 258 + 83, and the HTTP checks on Linux 12.

Coverage over the JVM-tested modules:

```bash
./bin/coverage.sh          # 95.05% statement, 87.21% branch on 2026-12-28; exits non-zero below the ratchet
```

It forces a real compile on every run, without touching the machine-wide sbt cache, and it
fails if any module's measurements went missing — see `docs/12` §12.9. The figure covers the
effect-free core; the three renderers are exercised by self-tests that drive the real
toolkit, which no coverage tool instruments.

Three things that will bite you:

- **`sbt test` is incremental on sbt 2** and will run *zero* tests and report success.
  Always `testOnly *`.
- **The renderers and examples are not in the root aggregate**, so `sbt testFull` works on
  a fresh clone. They are aggregated by `platforms` instead: `sbt platforms/Test/compile`
  type-checks all of them on Linux, the Apple apps included (run
  `modules/renderer-android/setup.sh` first). Root `scalafmtAll` and `headerCheckAll` reach
  into `platforms` too. `sbt checkLinux` is what CI runs. Linking an Apple app needs a Mac.
- **The heap is set in `.jvmopts` (4G).** At sbt's default 1G, `testFull` runs out of memory
  compiling the JS and Native tests in parallel.
- **Braces, not significant indentation.** `-no-indent` is on; the compiler rejects it.

Apple work is done on a macOS laptop and raised as issues rather than attempted elsewhere.

## Roadmap

1.0.0 is next: the last checks are on real phones, then a whole review, and a release candidate runs in a real app for
some weeks first. What is done so far is under **Unreleased** in the [CHANGELOG](CHANGELOG.md). Windows follows in 1.1.0. How
it got here is in [docs/13-phases.md](docs/13-phases.md).

## Documents

| # | File | Contents |
|---|---|---|
| 12 | [docs/12-component-status.md](docs/12-component-status.md) | **Start here.** Done vs left, per widget and per renderer |
| 13 | [docs/13-phases.md](docs/13-phases.md) | Phases, branches, PRs, exit criteria |
| 14 | [docs/14-releasing.md](docs/14-releasing.md) | Versions from tags, `early-semver`, what a consumer needs, how to cut a release |
| 15 | [docs/15-icon-system.md](docs/15-icon-system.md) | The icon system: the design, and where what was built differs |
| 16 | [docs/16-device-services.md](docs/16-device-services.md) | Device services — location, motion, camera, files, storage, HTTP: what Thicket provides, what libraries cover, the plan |
| 17 | [docs/17-camera-preview.md](docs/17-camera-preview.md) | The live camera preview, and the embedding point it needed: a platform view inside the tree |
| 18 | [docs/18-android-getting-started.md](docs/18-android-getting-started.md) | An Android app outside this repository: the template and the plugin |
| 11 | [docs/11-what-it-looks-like.md](docs/11-what-it-looks-like.md) | The design ideas, and the gap each one exposed |
| 10 | [docs/10-phase-0-findings.md](docs/10-phase-0-findings.md) | Every phase-0 measurement and the GO decision |
| — | [docs/decisions.md](docs/decisions.md) | Versions, tooling, the dated decision log |
| — | [docs/screenshots/](docs/screenshots/) | What it looks like, read critically |
| 1–9 | [docs/](docs/) | The original plan: vision, landscape, requirements, architecture options, technical design, roadmap, open questions |

Docs 11–15 and every README are living; `decisions.md`, 09 and 10 take dated additions;
01–08 are frozen background, and facts marked **[unverified]** there are claims a spike had
not yet settled (decision log, 2026-10-20). Whole-repository reviews are in
[docs/phase-reviews/](docs/phase-reviews/README.md).

## Contributing

Early, and the most useful contribution is a widget or a renderer. Before starting:

1. Read [docs/12](docs/12-component-status.md) so you are not duplicating work, and
   [docs/decisions.md](docs/decisions.md) for the binding choices.
2. A widget is **done** only when every existing renderer implements it *and* a test
   exercises it. "Compiles" is not done.
3. Measure. Every claim in these docs is a number with a method; a PR that says "works"
   without one will come back.

## Licence

Apache-2.0. See [LICENSE](LICENSE).
