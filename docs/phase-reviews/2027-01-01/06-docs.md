# Documentation review, 2027-01-01, at 38a0202

Read against the source, not run. `Element.scala`, `Nav.scala`, `Theme.scala`, … are in
`modules/core/shared/src/main/scala/thicket/core/`.

## P1

**D-1 · P1 · confirmed · templates/hello-thicket-ios/ios-app/Sources/Host.swift:56-80, project/plugins.sbt:6** · The iOS template on
`main` does not link with the version it names. `Host.swift` calls `sui_open_link`, `sui_restore_screens` and `sui_screens`,
which are in no tag before v0.6.2 (`git grep` in v0.6.0 finds none), while `plugins.sbt` defaults to 0.6.0, the newest on
Maven Central (its `maven-metadata.xml`, read today). · Anyone who follows README "Your own project" or
`site/_docs/guide/getting-started.md` now gets undefined symbols. `bin/verify-getting-started-apple.sh` doesn't see it: it always sets
`THICKET_VERSION`, to this checkout's version or a release's. · Say in
both places to copy the template from the tag it names until RC1 is published, and move the default with RC1
(docs/14 §14.5 step 6). Run the verify script with the template's own default as well.

## P2

**D-2 · P2 · confirmed · site/_docs/guide/how-it-works.md:85, README.md:296** · "Install a theme before the app starts" has no effect on
Android. `ThicketActivity.onCreate` calls `Theme.install(theme)` (ThicketActivity.scala:86), and `theme` defaults to
`Theme.platform`. · `Theme.install` from an `Application` or any code before `onCreate`: the brand colour is silently lost. ·
Say: on Android override `theme` in the Activity; on GTK and Apple call `Theme.install` before `run`.

**D-3 · P2 · confirmed · site/_docs/guide/how-it-works.md:99, cookbook/*.md** · No page says where a `UiRuntime` comes from. The guide's
sample and three recipes (sign-in, meals, server) need `using UiRuntime[Any]`; `UiRuntime.default` and
`UiRuntime.fromLayer` are named only in Scaladoc and the specs (`private given UiRuntime[Any] = UiRuntime.default`). · A
newcomer who copies a recipe gets "no given instance". · Show the `given` line in "Effects", and that Android calls
`shutdown()` in `onDestroy` for a runtime made from a layer.

**D-4 · P2 · confirmed · site/_docs/guide/services.md:26, getting-started.md:64** · No page shows how to add a library or lay out a
cross-platform build. There is no `libraryDependencies` line in `site/`, and sbt 2 has no `%%%`, so the suffixes (`_3`,
`_native0.5_3`) can't be guessed. "`examples/` is laid out that way" points at a build that depends on projects, not
artefacts. · Adding `thicket-services-*`, `-effect-zio` or `-sqlite` to a template. · A table of dependency lines for each
platform, and a small three-project `build.sbt`.

**D-5 · P2 · confirmed · site/_docs/guide/services.md:26, templates/hello-thicket-ios/README.md** · On iOS a dependency is not enough:
`build-app.sh` links only `libthicketapple.a` and the Scala archive, so an app that uses `thicket-services-apple`, `-camera-apple`,
`-motion-ios` or `-http-apple` has undefined symbols until its slice is added to the `swiftc` line. The template's README says
so in half a sentence, without the command; the guide doesn't say it. · Give the steps (`sbt 'print thicketServicesApple'`, then
`<dir>/$SLICE/libthicketdevice.a`).

**D-6 · P2 · confirmed · site/_docs/guide/moving-to-1.0.md:20** · The row on imports is wrong for two of its five names: in 0.6.0 `Reconciler`
and `Host` were in `thicket.core`, not `thicket.renderer` (v0.6.0 `core/Reconciler.scala`, `core/UiThread.scala:58`). `Mounted`, also
from `thicket.core`, is missing, and so are `RowSource`, `SvgPath`, `TabSelection` and `MaterialSymbols`. · An app or self-test
searching for the import it has. · Two rows, one for each old package.

**D-7 · P2 · confirmed · site/_docs/guide/moving-to-1.0.md:13-24** · Breaks that the changelog lists and this page doesn't, or that
neither does:
- `PickedFiles`, `SharedFiles`, `StringPreferences`, `AndroidPreferences`, `AppleDirs`, `XdgDirs` are no longer public (CHANGELOG:98-101).
- What moved from `GtkApp`, `AppleApp` and `ThicketActivity` to the `testing` packages (CHANGELOG:102-105).
- `Renderer.layoutMode`, `measure` and `setFrame` are gone.
- **In neither:** `ThicketActivity`'s `root`, `renderer` and `container` were `protected`, so open to every app's Activity, and are now
  `private[thicket]` (v0.6.0 against ThicketActivity.scala). `GtkApp.headerHandle`, `windowHandle`, `clickHeaderAction` and others are
  behind the changelog's "…".

**D-8 · P2 · confirmed · templates/hello-thicket-ios/ios-app/build-app.sh:77, README.md:43** · `THICKET_BUNDLE_ID` replaces
`CFBundleIdentifier` but not `NSUserActivityTypes`, which stays `dev.thicket.hello.screens`, while `Host.swift` builds the
activity from the real bundle id. README:347 and moving-to-1.0:17 both say the two must match. · Every phone build made as
the README says: the app doesn't keep its place. · Replace it in the script, or tell the reader to edit both.

**D-9 · P2 · confirmed · Element.scala:412 (`Alert`)** · The Scaladoc says `onDismiss` fires on Escape and is not the cancel button. On GTK
and Mac, an alert with a `cancel = true` action answers Escape by *choosing that action*, and `onDismiss` does not run
(GtkRenderer.scala:1585-1601; Shim+AppKit.swift:2917-2924). docs/12 §12.2 says so for GTK only. · An app that tells "declined" from
"looked away" is wrong on both desktops. · Put the difference in the Scaladoc, and the Mac in docs/12.

**D-10 · P2 · confirmed · TestScreen.scala:41, 549** · "When several controls have the name, the step fails; say which with `nth`" is
untrue of `valueOf`, `chosenIn`, both `choose`, `setValue`, `setDate` and `chooseFromMenu` (115-300), which take no `nth`, though their
failure message tells the reader to use it. · Two sliders with one name. · Add the overloads before RC1, or narrow the
sentence and the message. [API]

**D-11 · P2 · confirmed · Element.scala:466-475, 531** · `dsl.Picker` has no Scaladoc. Its text, with the meaning of `-1`, sits above
`RadioGroup`'s own, where Scaladoc drops it. `TabView`, `SegmentedControl` and `RadioGroup` all refer the reader to `Picker`.
`Toggle` (646) has two blocks as well and loses its first. · Move the block; join `Toggle`'s two.

**D-12 · P2 · confirmed · modules/core/shared/src/main/scala/thicket/renderer/Values.scala:28** · `ImageSource.FromFile` has no Scaladoc, and
it differs by platform: a relative path is tried in the working directory, then in the APK's assets on Android (Pictures.scala:62) and in the
bundle on Apple (`AppleApp.resourcePath`), but nowhere else on GTK. SVG draws on GTK, and on macOS 14 and later, not on Android or
iOS (docs/12 `Image`). · An SVG or a relative path that works on Linux shows nothing on a phone. · Document both.

**D-13 · P2 · confirmed · README.md:79, site/_docs/guide/getting-started.md:22, publish/desktop.md:23** · No page for app developers gives the
oldest system that works. List sections brought a direct call to `gtk_list_view_set_header_factory` (GtkRenderer.scala:1756), so GTK 4.12 is now
needed (docs/decisions.md:135); nothing tells the developer, the changelog included. The others are Android 8 (`minSdk 26`), iOS 17
and macOS 13. · A build or a start on an older distribution fails with a symbol name. · One table in getting-started, and a
changelog line for GTK.

**D-14 · P2 · confirmed · site/_docs/cookbook/server.md:12-14** · The table leaves out what each backend needs to build or ship:
- **Android:** `-dontwarn java.net.http.HttpTimeoutException` in `scala3.pro` for a release build. The gallery has it, the template's file doesn't.
- **Linux:** `libidn2-dev`.
- **Mac:** libidn2 on the machine; `modules/http-apple/README.md` says a binary linked to Homebrew's does not start on a Mac without
  it. `publish/desktop.md` should say so too.

**D-15 · P2 · confirmed · site/_docs/publish/iphone.md:23-65** · The App Store steps never leave the debug build: `ThicketNativeFlags.ios` sets
`Mode.debug` and `LTO.none` (ThicketNativeFlags.scala:187), and only the desktop page says how to change it. docs/decisions.md:2918 gives the
shipping configuration: `releaseFast`, `LTO.full` and `-lc++` at the final link, which `build-app.sh` does not pass. · Anyone who
follows the page uploads a debug build. · Add it as a step, with the `swiftc` change.

**D-16 · P2 · confirmed · modules/services/docs/storage.md:19** · The sample for all platforms calls `java.nio.file.Files.writeString`, which this
repository avoids because "Android's ART has no Java 11 Files API" (SharedFiles.scala:41, and the gallery's ShareDemo.scala:46). · Copied into an
Android app: `NoSuchMethodError`. · Use `Files.write(path, text.getBytes("UTF-8"))`, and qualify "works on every platform" here and in
`AppDirs`' Scaladoc.

**D-17 · P2 · confirmed · NavHost.scala:24-28** · `NavHost`'s Scaladoc says only the top screen is mounted, that popping rebuilds the one
below, and that native containers are still to come. Every host uses `pages` and keeps the whole stack mounted (docs/12 "Navigation";
`GtkApp`, `AppleApp`, `ThicketActivity`). · A reader saves state by hand, or counts on a screen being rebuilt. · Say that screens stay alive until popped.

## P3

**D-18 · P3 · confirmed · CHANGELOG.md:177** · "If you wrote your own renderer" is incomplete. Since 0.6.0 `Prop` gained eight cases, not five
(`OnRefresh`, `Refreshing` and `Heading` are missing), `WidgetKind` two (`WrapRow`), `RowSource` gained `sections` and `actions`, and `Renderer`
`rowActionsInMenu`.

**D-19 · P3 · confirmed · docs/12-component-status.md:7, 18-20, 278, 284** · Stale: "Last updated: 2026-10-20"; 44 props, three times (the
enum has 47); "110 externs" and "26 kind codes" (now 166 and 31; `tools/shim-gen/README.md:7` has the same); the paragraph under the table
counts 26 widgets and `TextArea`, without the wrapping `Row` that the table counts.

**D-20 · P3 · confirmed · docs/11-what-it-looks-like.md:204, 240, 277, 432-436** · A living document that says: native navigation containers did
not land; there is no `SafeArea`; `Provide` is missing; there is no wrapping; a `Fragment` row is rejected. All are built (the
last in #219: Reconciler.scala:146). `docs/screenshots/README.md:9` also says `Row` does not wrap. · Correct them, or mark §11.4-11.11 as a
dated snapshot, as §11.4 is.

**D-21 · P3 · confirmed · Element.scala:117, 700; UiThread.scala:46; Nav.scala:43** · Small stale Scaladoc: "a row must have a single root widget"; a
horizontal `Scroll` as the only answer to a wide `Row`; `[[Host.install]]`, which doesn't resolve since `Host` moved to `spi`; `Action` described for
GTK and Android only.

**D-22 · P3 · confirmed · Element.scala:684 (`ProgressBar`), Theme.scala:55** · Differences that only docs/12 mentions: `ProgressBar(None)` draws an
empty, still bar on iPhone, so "indeterminate" looks like 0%; `ColorRole.Accent` colours buttons but not `ProgressBar`.

**D-23 · P3 · confirmed · app-facing names without Scaladoc** · `.padding` (Element.scala:919); `Nav.push`, `current`, `depth`, `canGoBack`;
`AppRoot.title`, `canGoBack`, `actions`; `Theme.withColor`, `get`, `active`; the `ColorRole` cases but `OnAccent`; `TextRole`, `Emphasis`, `Alignment`,
`Orientation`; `UiThread.run`; `RemoteData.map`, `toOption`; `Signal.zip`, `Var.apply`, `Var.update`; `Refresh.apply`; `Preferences`' getters and
setters; `Motion.acceleration`, `rotationRate`, `attitude` (units are only on `Sensor`); `LibcurlBackend`, `URLSessionBackend` and
`AndroidHttpBackend` companions.

**D-24 · P3 · confirmed · Nav.scala:125** · `restore(rs)` doesn't say that the list is top first. `AppRoot.savedScreens` and `restoreScreens` are bottom first,
so passing one to the other builds the stack upside down.

**D-25 · P3 · confirmed · Scaladoc throughout** · About 26 comment lines in the app-facing API (counted by `grep`, a few on private members) refer to internal papers ("review 2026-10-20, P1-4",
"§7.3", "docs/05 S-02"). They are published on the documentation site, where they lead nowhere. · Keep them in `//` comments.

**D-26 · P3 · confirmed · site/_docs/publish/iphone.md:49, 63, 72** · The `mkdir` commands need `cd ios-app` first and the `nm` one `cd ios-app/build`
(the app is in `ios-app/build/`; the script is run from the project). "Link the three libraries that `build-app.sh` links": it links two.

**D-27 · P3 · suspected · site/_docs/publish/iphone.md:23** · The store also checks keys that Xcode adds to `Info.plist` (`DTXcode`, `DTSDKName`,
`DTPlatformVersion`, …); the script adds only `DTPlatformName`. · `altool --validate-app` on such a build would settle it.

**D-28 · P3 · confirmed · site/_docs/publish/desktop.md:6-16** · `LTO.full` is given for GTK too, but the plugin's own comment says LTO across
GTK's headers "is not something this has been built against" (ThicketNativeFlags.scala:61), and I found no record of it in docs or `build.sbt`. The
page's "what has not been tried" doesn't include it. · Try it, or say so.

**D-29 · P3 · confirmed · site/_docs/guide/how-it-works.md:46** · The sample puts a `LazyColumn` in a `Column` without `.grow`, and the text below
says to give it `.grow`.

**D-30 · P3 · confirmed · site/_docs/guide/moving-to-1.0.md:17** · "Copy `Host.swift`" overwrites the app's own entry symbol with
`thicket_hello_start`, in the header too, and any changes the app made. · Say to keep the name, or to copy only the new lines, as the README does.

**D-31 · P3 · confirmed · site/_docs/guide/getting-started.md:6, 23; publish/android.md:31; README.md:94** · Small gaps: no `git clone` before
`cp -r templates/…`; `keytool` writes to `~/keys`, which may not exist; README clones over ssh, which needs a GitHub key.

**D-32 · P3 · confirmed · CHANGELOG.md, docs/14-releasing.md:251** · Tags `v0.6.1` and `v0.6.2` exist and neither was published; no document
mentions them. 0.4.0, in the same position, has an entry. · One line each.

**D-33 · P3 · confirmed · docs/14-releasing.md:138-145, 224, 235** · §14.3 still opens its Apple part with "there is no Apple plugin". A release now
costs 37 artefacts and 592 files, not 32 and 512: `thicket-notifications` adds five. §14.5 has no step for the changelog heading, the version in the
README, or publishing the site.

**D-34 · P3 · confirmed · tools/sbt-thicket/README.md:60, modules/renderer-apple/README.md:125, 188, docs/13-phases.md:36, 82, modules/camera/PREVIEW.md:13** ·
Stale Apple facts: "never yet run" on a device, "nothing has been signed" and "still open: iOS device builds" (run on an iPhone 13, 2026-12-28);
the UIKit checkbox as a `UISwitch`; Apple issues "open now" as of 2026-10-20; no `ios/` slice listed for `libthicketpreview.a`.

**D-35 · P3 · confirmed · README.md:38, 316, 468, 485-488** · "26 of 32" widgets without `TextArea` and the wrapping `Row` (docs/12: 28); test counts
of 2026-12-28 (core 207; docs/12 has 234); `examples/shared/TodoApp.scala` is at `examples/shared/shared/src/main/scala/example/` (also in the
October review); "three things" that are four; "always `testOnly *`" beside a `testFull` that does the same.

## Not looked at

- Nothing was built or run: no sample compiled, no template linked, no site made. D-1, D-5 and D-8 are from tracing the source.
- Store rules, prices and dates on the publish pages were not checked against Google's or Apple's pages.
- docs/15, docs/16-18, `examples/gallery/README.md` and the "How it is checked" parts of the module READMEs were read quickly, and their measured
  numbers not checked. docs/01-08, 09, 10 and `spikes/` were not read.
- Links between files: a script checked relative links, links to this repository on GitHub, and anchors, and found none broken. Other
  web links were not followed. `[[…]]` links in Scaladoc were checked only where I read them.
- Scaladoc inside the `testing` inspectors and `thicket.renderer.spi`.
