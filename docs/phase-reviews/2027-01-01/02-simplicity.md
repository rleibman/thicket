# Simplicity review, 2027-01-01

At `38a0202`. Read only: nothing was compiled or run, so every line saving is an estimate, and every
fix to a Swift file needs the Mac. Line counts are of source, without generated files.

No P0 or P1. Findings that change the app-facing API, so before RC1 or not until 2.0: S-3 (partly), S-4, S-5.

## P2

**S-1** · P2 · confirmed · `examples/todo-android/build.sh:52-57` · The todo self-test on Android cannot fail. With `SELFTEST=1` the script sleeps 3 s, prints the log and exits 0, whatever the log says: a `FAIL` line, a crash, or no verdict at all. · Any failing or slow run; `CLAUDE.md` lists the command as a check. The gallery's copy of the same script (`examples/gallery/android/build.sh:219-233`) waits for the verdict and gates on it. · Share the build, install and wait-for-verdict part between the two scripts (about 35 lines go), and gate on `ALL CHECKS PASSED`.

**S-2** · P2 · confirmed · `examples/gallery/android/scala/src/main/scala/example/gallery/android/GallerySelfTest.scala:323-330` · The Android self-test checks 6 section headings of the gallery's 38. GTK (`GalleryGtk.scala:226-249`) and Apple (`apple-shared/.../GallerySelfTest.scala:139-162`) check 29, each from its own copy of the list. Storage, Device, Location, Motion, Leaving, App lock, Notifications, Clipboard, Pickers and Share are in none of the lists. · A section that disappears on Android, or any of those ten anywhere, passes unless another check looks for its content. · `Gallery.sections: Seq[String]`, used by `section(...)` (`Gallery.scala:377`) and by all three tests. About −65 lines.

**S-3** · P2 · duplication confirmed, fix suspected · `templates/hello-thicket-ios/ios-app/Sources/Host.swift`, `examples/gallery/ios/ios-app/Sources/Host.swift`, `examples/todo-apple/ios/ios-app/Sources/Host.swift` (85-88 lines each) · Same code bar the comments and the entry symbol. It holds the scene set-up, `sui_set_root_view`, `sui_restore_screens`, `sui_open_link` and `sui_screens`, so every app author gets a copy of Thicket's link and restoration plumbing. · After 1.0 a fix to it never reaches an existing app, and those `sui_*` functions become an app-facing contract that no compatibility check covers. · Put the scene delegate in `libthicketapple.a` and leave the host `@main`, the runtime start and the start symbol, about 25 lines. `decisions.md` (2026-12-31) keeps it in the app "because the scene delegate cannot be in Scala's library"; the Swift library, which every iOS app links already, is not considered there. To settle on the Mac: that a delegate class in a static library is found. About −180 lines. · [API]

## P3: app-facing, before RC1

**S-4** · P3 · confirmed · `modules/core/shared/src/main/scala/thicket/testing/TestRenderer.scala:156` · `liveRowCount` has no use, tests included, and is public in `thicket.testing`. · Frozen at RC1. · Delete. −1. · [API]

**S-5** · P3 · confirmed · `modules/services-android/.../AndroidPickers.scala:129`, `AndroidOwner.scala:116`, `AndroidDevice.scala:96`, `modules/camera-android/.../AndroidCamera.scala:156` · Four public `RequestCode` vals. · They freeze an implementation detail; S-16 would remove three. · `private[thicket]`, unless they are meant as "do not use these": then one documented range says it better. · [API]

**S-6** · P3 · confirmed · `modules/core/shared/src/main/scala/thicket/core/Element.scala:466-476, 646-656` · Two Scaladoc comments in a row. The first at 466 is `Picker`'s, but stands above `RadioGroup`; `Picker` (531) has none. `Toggle`'s first comment is lost the same way. · Scaladoc keeps only the last. The `Toggle` one is P3-8 of 2026-10-20, still there. · Move the first, merge the second. Same slip in `examples/gallery/gtk/.../GalleryGtk.scala`, above `largePictureChecks`.

## P3: dead code

**S-7** · P3 · confirmed · `Shim+UIKit.swift:3267-3273`, `Shim+AppKit.swift:2774-2780`, `tools/shim-gen/.../Abi.scala:505` · `sui_set_frame` has no Scala caller, but it is **not** without callers: `shim/Tests/FitHarness+UIKit.swift:64` and `FitHarness+AppKit.swift:102` use it. · A shipped C entry kept for a test. · Let the harnesses set `frame` on the view themselves, then delete both functions and the ABI entry. About −20 with the generated lines.

**S-8** · P3 · confirmed · `examples/shared/shared/src/main/scala/example/TodoUi.scala` (94 lines) · Nothing refers to it; the apps use `TodoApp`, which has its own copy of the model. · — · Delete, and correct `docs/11-what-it-looks-like.md:144`, which says it is what the renderers mount. −94.

**S-9** · P3 · confirmed · `examples/todo-apple/shared/src/main/scala/example/PostProbe.scala` (142 lines), `TodoMac.scala:31`, `TodoIos.scala:42` · A diagnostic reached only by setting `THICKET_POSTTEST` by hand; no script or workflow does. Its result is in `decisions.md`. Raised as D5 on 2026-10-20. · — · Delete. About −150.

**S-10** · P3 · confirmed · `modules/services-apple/.../Keychain.scala:79-80` (`errSecInteractionNotAllowed`, `errSecInvalidOwnerEdit`), `tools/shim-gen/.../Abi.scala:137` (`Fn.arity`) · Unused. · — · Delete. −3.

**S-11** · P3 · suspected · `tools/shim-gen/.../Emit.scala:607-625`, `Main.scala:93-98` · `--scaffold` writes `fatalError` bodies for the renderer's surface only, whose shims are long written. Its only other user is a round-trip test (`GenerateSpec.scala:77`). The six later surfaces cannot use it. · — · Delete, or make it work for every surface with S-20. The owner can say whether a third toolkit will want it. About −40.

## P3: duplication in the core and renderers

**S-12** · P3 · confirmed · `Element.scala:477-492, 531-543, 578-590` · `RadioGroup`, `Picker` and `SegmentedControl` have the same body bar the kind, and the "plain value or `Signal`" match is written out again in `Checkbox`, `Toggle`, `Slider`, `Stepper` and `DatePicker`. P3-8 of 2026-10-20, with two more widgets since. · — · One private `choice(kind, …)` and one private `attr(value)(Prop.X(_))`, as `text(value)` does for strings. Signatures stay. About −60.

**S-13** · P3 · confirmed (identical checksums) · `modules/core/{jvm,native}`: `ThreadGuardPlatform.scala` (37), `testing/Pause.scala` (24), test `ThreadGuardSpec.scala` (81); `modules/sqlite/{jvm,native}`: `SqliteDataSource.scala` (57) · Byte-identical pairs. · A fix made to one side only. · `SqliteDataSource` goes to `sqlite/shared`, which has only those two platforms. The core three need a JVM-and-Native source directory, since JS differs. About −200.

**S-14** · P3 · confirmed · `GtkRenderer.scala:39-60, 1525`, `AppleRenderer.scala:36-54, 544`, `AndroidRenderer.scala:71-91, 1241` · The per-handle table registry and its sweep, three times. Callback ids are still released by a hand-kept list: `AppleRenderer.scala:521-539` has 15 such lines, GTK its own list. · A new id table left out of the list leaks its closure, the shape of the five leaks in P3-1. · `HandleTables[H]` in `thicket.renderer.spi`, with a `perHandleId(release)` table that releases on sweep. About −60. The release order on destroy must stay as it is.

**S-15** · P3 · confirmed · `GtkRenderer.scala:424-432, 505-527, 616-628, 655-667, 683-695`, `GtkTabs.scala:236-241`; `suppress += h … suppress -= h` 11 times in `GtkRenderer`, 3 in `GtkTabs`, 6 in `AndroidRenderer` · The same "replace the closure, or register, bind and connect" block per control, and the same bracket by hand. · A `suppress -=` skipped by an exception leaves that control deaf to the user. · `muting(handle) { … }` with `try/finally`, and `bindValued(ids, handle, signal)(read)(f)`. About −50.

**S-16** · P3 · confirmed · `AndroidPickers.scala:185-210`, `AndroidCamera.scala:150-180`, `AndroidOwner.scala:115-140` · "One request waiting for its activity result" three times: a code, a `pending` slot, a `ThicketActivity.listen`, take and clear. `AndroidCamera.declaresCamera` (145) also repeats `Declared.names` (`AndroidOwner.scala:217`). · — · `private[thicket]` `OneResult(code)` and `Declared`, both in `renderer-android`, which both modules depend on. About −50.

**S-17** · P3 · confirmed · `GtkApp.scala:258-348`, `ThicketActivity.scala:142-180`, `AppleApp.scala:135-165` · The diff of the page stack (mount new ids, drop dead ones, find the top) written in each host; on Apple over tuples read as `_._2…`. P3-3 of 2026-10-20 proposed one; not done. · — · A small `PageStack[H]` in the spi holding owner and mount per id; each host keeps its own show and animate. About −50.

**S-18** · P3 · confirmed · `AppleRenderer.scala:275-283` · `Prop.Align` spells out `alignCode` (177) again, and `if v then 1 else 0` is written about a dozen times in the module. P3-5 of 2026-10-20. · — · Call `alignCode`; a `flag(b)` beside it. −7.

## P3: duplication in the shims and their generator

**S-19** · P3 · confirmed · `Shim+UIKit.swift` and `Shim+AppKit.swift` · About 30 `@_cdecl` functions are the same text in both files. Examples, UIKit/AppKit: `sui_on_tap` 2463/1982, `sui_on_value_change` 2502/2024, `sui_table_reload` 3108/2610, `sui_table_materialised` to `live` 3183-3211/2679-2708, `sui_run_on_main` 3277/2784, `sui_on_dismiss` 3539/3015, `sui_pages_begin` 3799/3287, and one run of 33 lines, 4205-4255/3634-3683. Two layout classes differ nearly only in type names: `WrapView` 1396-1517/934-1050 and `ZStackView` 1074-1140/690-758; `TabPage` and `PlatformHost` too. · They stay double because `ConsistencySpec` looks for entry points only in the toolkit files (`Shim+Common.swift:7`): the test decides the layout. · Have the spec read `Shim+Common.swift` with each toolkit file, add `typealias PlatformView` in each, and move them. About −330.

**S-20** · P3 · confirmed · `Shim+UIKit.swift:551, 561-577, 594-610` · `PressableView` and `StackView` have the same four accessibility overrides word for word, and `accessibilityActivate` appears in four classes. · A VoiceOver fix made in one. · They cannot share a superclass, so two free functions, `pressableTraits(_:super:)` and `activatePressable(_:)`, for the bodies. About −15. Also split the joined line at 561.

**S-21** · P3 · confirmed · `tools/shim-gen/.../Emit.scala:84-580` · Header and externs are a pair of functions for each of seven surfaces, with the emit loop and trailer copied in each; `Main` lists them again. · An eighth surface copies about 60 lines. · A `Surface(prefix, groups, headerText, externsText)` value in each `*Abi`, one `header(s)` and one `externs(s)`. About −120. The output must stay identical, which `--check` shows.

**S-22** · P3 · confirmed · `tools/shim-gen/src/test/.../{Http,Device,Motion,Pickers,Camera,Preview}ConsistencySpec.scala` (614 lines) · The same six tests with names changed, and they have drifted: each overlap test checks a different set of the others (`HttpConsistencySpec:86` the renderer only, `MotionConsistencySpec:89` three surfaces). · Two surfaces that share a symbol can pass the spec of one of them. · One spec over S-21's list, overlap checked for every pair. About −400.

## P3: duplication in the service modules

**S-23** · P3 · confirmed · `modules/http-gtk/.../LibcurlBackend.scala:258-310`, `modules/http-apple/.../URLSessionBackend.scala:214-266` · `bodyBytes`, `readAll`, the header-line parsing and the timeout conversion are the same but for the class name in messages. · — · One source directory compiled into both, as the gallery does for its Apple sources. About −70.

**S-24** · P3 · confirmed · `AppleShare.scala:89`, `AppleClipboard.scala:42, 71`, `AppleSecrets.scala:71, 215`, `AppleApp.scala:74`, `URLSessionBackend.scala:92, 146`, `LibcurlBackend.scala:111, 196` · A byte-by-byte copy loop between `Array[Byte]` and `Ptr[Byte]`, ten times. · — · One `NativeBytes` with `toArray` and `copyTo`, over `memcpy`. About −40.

**S-25** · P3 · confirmed · `AppleSecrets.scala:51-61, 94-104, 118-128` · The same nest of `withBytes(service)` and `withBytes(key)` around each keychain call. · — · `withItem(key)((s, sLen, k, kLen) => …)`. About −30.

**S-26** · P3 · confirmed · `AndroidPickers.scala:176`, `ApplePickers.scala:212`, `GtkPickers.scala:228`; by hand in `AndroidCamera`, `AndroidShare`, `AppleCamera.scala:92` · `onWorker` (a daemon thread, then deliver on the UI thread) three times, and three more without the name. · — · One in `services/shared`, taking the post function. About −35.

**S-27** · P3 · confirmed · `AppleRenderer.scala:102`, `URLSessionBackend.scala:175` · The list of self-test environment variables twice, and the two differ: only the second has `THICKET_HTTPTEST`. · — · One `private[thicket]` value both can see. −3.

## P3: duplication in the self-tests

**S-28** · P3 · confirmed · `examples/gallery/apple-shared/.../Gallery{Share,Preview,Device,Location,Camera,Motion,Picker,Platform,TextInput}Checks.scala`, `GallerySelfTest.scala:70` · `type Check`, `eventually` and `drive` copied per file. `GalleryPickerChecks.scala:52` has lost the flush the others do after `drive`. · With output to a pipe, a drive line not flushed is seen late by the script waiting for it (suspected; another print may flush it). · One `GallerySupport`. About −95.

**S-29** · P3 · confirmed · `GalleryGtk.scala:57-68`, Apple `GallerySelfTest.scala:52-63`, Android `GallerySelfTest.scala:85`, `Todo.scala:57-69`, `AppleSelfTest.scala:54-66`, `LazyProbe.scala:44-51`, todo-android `SelfTest.scala:48` · `check`, the failure count and the verdict line, seven times. The scripts grep that exact text. P3-13 of 2026-10-20. · — · `SelfTestReport(tag, print)` in `examples/shared`. About −70.

**S-30** · P3 · confirmed · `GalleryMotionChecks.scala:100` and Android `GallerySelfTest.scala:1288`; `GalleryLocationChecks.scala:104` and Android `1205` · The counting `MotionProvider` and `LocationProvider` wrappers, once per platform. · — · Into the gallery's shared sources. About −35.

**S-31** · P3 · confirmed · `examples/counter-gtk/.../Todo.scala:73-123` and `examples/todo-apple/shared/.../AppleSelfTest.scala:77-127`; `Todo.scala:456-473` and todo-android `SelfTest.scala:626-643` · The model and navigation checks, which touch no toolkit, copied (41 and 18 lines). · — · Shared steps that take the texts on screen as a function. About −60.

## P3: build and scripts

**S-32** · P3 · confirmed · the seven `build-shim.sh`: `modules/{http-apple,motion-ios,renderer-apple}/shim`, `services-apple/shim/{device,pickers}`, `camera-apple/shim/{camera,preview}` (392 lines) · The same target table, `swiftc` call and `ar`. · A new deployment target is an edit in seven files; one missed builds a library for another minimum. · One sourced file with `build_lib <name> <sources…>`. About −230.

**S-33** · P3 · confirmed · `build.sbt`: `rendererApple` (359), `httpApple` (446), `motionIos` (717) against `swiftLibraries` (518) · Three projects write out by hand the packaging that `swiftLibraries` does for `servicesApple` and `cameraApple`. · — · Give it the shim's directory as a parameter and use it for all five. About −45. Compare the jars' contents before and after.

**S-34** · P3 · confirmed · `build.sbt`, throughout · `-release 17` in about 16 places; `.jvmSettings(libraryDependencies ++= zioTestJvm, …).nativeSettings(…)` the same for `services`, `location`, `notifications`, `motion` and `camera`. P3-14 of 2026-10-20, with more projects now. · A module that forgets `-release 17` compiles against newer JDK APIs, which Android may not have. · A `jvm17` setting and a `serviceApi(name, description)` helper. About −60.

**S-35** · P3 · confirmed · `bin/verify-getting-started.sh:50`, `-android.sh:63`, `-apple.sh:67-73`, `examples/gallery/android/build.sh:26`, `examples/todo-android/build.sh:27` · Reading the version out of sbt, with the escape stripping, five times; the "a released version: Maven Central only" part three times. Raised as E2 on 2026-10-20. · — · A sourced `bin/lib.sh`. About −45.

**S-36** · P3 · confirmed · `examples/gallery/ios/ios-app/build-app.sh:21-61` · The "is this library there, else say which script builds it" block once per library. · — · A loop over name and path. −8.

## Totals

About 2,700 lines, if all of it were done. The largest: S-22 (400), S-19 (330), S-32 (230), S-13 (200), S-3 (180), S-9 (150), S-21 (120). S-1 and S-2 are worth doing for what they stop hiding, not for the lines.

## Looked at, and not a finding

- `sui_open_link`, `sui_restore_screens` and `sui_screens` have no Scala caller: `Host.swift` calls them. `idn2_*` is called by sttp-model.
- Public names used only by tests or not at all but ordinary API: `dsl.Empty` (`Element.scala:886`; nothing uses it, tests included), `Nav.popTo`, `RemoteData.isLoading`, `TestScreen.chosenIn`.
- `build-app.sh` kept apart in the template, and `Sources/` per app: settled. S-3 is about what is in the file.

## Not looked at

- The bodies of the two toolkit shims were compared by script, not read in full; "the same text" comes from that comparison.
- `GtkTabs`, `GtkInspect`, most of `AndroidRenderer`, `Reconciler`, `effect-zio`, `tools/sbt-thicket`, the C helper files, and the insides of the notifications, location and camera preview modules: only what the clone and caller searches showed.
- The core test suites, `site/` and the cookbook, for duplication.
- Whether any shared helper above would slow the renderers' hot paths.
