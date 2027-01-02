# 05. What the tests would not notice

Review of `review/1.0.0` at `38a0202`, 2027-01-01. From the sources only: nothing was built or run.
"Confirmed" means the check, its script and the code under it were read; it does not mean the feature is broken.
No finding changes the app-facing API. Short names used below:

- **GTK gallery** `examples/gallery/gtk/src/main/scala/example/gallery/GalleryGtk.scala`
- **Android gallery** `examples/gallery/android/scala/src/main/scala/example/gallery/android/GallerySelfTest.scala`
- **Apple gallery** `examples/gallery/apple-shared/src/main/scala/example/gallery/GallerySelfTest.scala`
- **GTK to-do** `examples/counter-gtk/src/main/scala/example/Todo.scala`
- **Android to-do** `examples/todo-android/scala/src/main/scala/example/android/SelfTest.scala`

## P1

**T-1 · P1 · confirmed · `examples/todo-android/build.sh:55-61` · the Android to-do self-test can't fail.**
With `SELFTEST=1` the script sleeps 3 s, prints the log and exits 0, whatever it holds: `FAIL` lines, no verdict, a crash.
Android to-do `:172`, `:325` and `:445` say "build.sh greps the whole log for FAIL"; it doesn't. The checks posted at `:173`,
`:327` and `:448` also run after "ALL CHECKS PASSED" is logged. This run is the only Android check of `DatePicker`,
`SegmentedControl`, `TabView`, `IconButton`, `Link`, `ZStack` and the bound `Toggle` and `Slider`.
*Check to write:* print the verdict after the posted checks; poll for it as the gallery's script does; exit 1 on no verdict, a
`FAIL`, or `FATAL EXCEPTION`. Prove it with one check inverted.

**T-2 · P1 · confirmed · `examples/gallery/android/build.sh:57-60`, `examples/todo-android/build.sh:59-61` · asked for a
self-test with no device, both scripts exit 0.** An emulator that did not start reads as a pass.
*Check to write:* with `SELFTEST` set and no device, print FAIL and exit 1, as `bin/verify-getting-started-android.sh` does.

**T-3 · P1 · confirmed · `.github/workflows/ci.yml:66-84` · no CI step runs anything on Android, or builds a release APK.**
CI compiles the Android Scala and builds the template's *debug* APK (`VARIANT` is not set, `ALLOW_NO_DEVICE: "1"`). A
renderer regression, or a class R8 removes, is found only if someone runs the gallery by hand. R8 is what the store build uses.
*Check to write:* now, `VARIANT=release` in the getting-started step and `assembleRelease` of the gallery. Then a job with an
API 36 emulator (hosted Ubuntu runners have KVM) running both self-tests, nightly if it is too slow for a PR.

**T-4 · P1 · confirmed · GTK gallery `:319-328`, GTK to-do `:160-254`; Android to-do `:241-254`, `:551-561`; Apple gallery
`:2092` · a user moving a `Toggle`, `Slider` or `Checkbox` is checked on no platform, and choosing in a `Picker` only on AppKit.**
The tests write the signal and read the control, or ask only that the control exists. If a renderer stopped connecting its
listener, every self-test would pass and the control would be dead. In particular:
- GTK `:326` "the selection is bound" is `startsWith("Chose ")`, which is true at the start.
- Apple `:2092` "clicking it flips it" asks the control, which flips itself with or without the app's handler.
- UIKit's Picker prints "not exercised" (Apple gallery `:1582`) and the run passes.

*Checks to write,* each asserting the gallery's own label, which follows the model:
- GTK: `gtk_switch_set_active`, `gtk_range_set_value`, `GtkInspect.checkClick` on the Checkbox, `gtk_drop_down_set_selected`.
- Android: `performClick` on the Switch and CheckBox; a down and an up through `dispatchTouchEvent` on the SeekBar;
  `setSelection` on the Spinner with a layout after it.
- Apple: `sui_perform_click` on the switch and the Checkbox, then the *app's* text; the slider's value set and its action sent;
  the UIKit Picker through the tapper, `app <bundle id> <label>`.

**T-5 · P1 · confirmed · GTK to-do `:477-499`, Android to-do `:647-668` · an `Alert` is never shown to appear on GTK or Android.**
Both set the signal true then false in one turn and check that the screen *behind* is intact and nothing was chosen. That
passes with `present` empty. The title, message, buttons, a button's action and `onDismiss` are unchecked there, and neither
gallery opens the Alert. It is a confirmation before deleting, in most apps.
*Checks to write:* GTK: find the dialog's window in the toplevel list, read its texts, press each button, then Escape for
`onDismiss`. Android: an `AndroidInspect.alert` beside `dateDialog`, `getButton(...).performClick()`, and a `DRIVE back`;
each then asserts the choice label and that the dialog has gone.

**T-6 · P1 · confirmed · Android to-do `:617-645` · an Android `Sheet` is never looked into either.** "The sheet's bound field
drives the same model" calls `model.draft.set` and never touches the sheet, so it passes with no sheet (GTK to-do `:440-475`
is the same, but the GTK gallery's `presentedAndNav` does cover GTK). Back on an Android sheet, which must set the app's
signal to false, is unchecked.
*Check to write:* in the Android gallery: open the sheet, find its field in the dialog's own view tree, type, read the model;
`DRIVE back`; the sheet is gone, the signal false, and opening again works.

## P2: checks that pass with the feature broken

**T-7 · P2 · confirmed · Apple gallery `:1009`, fix in `modules/renderer-apple/shim/Sources/Shim+UIKit.swift:3060` · the
iPhone wrapping Row (known).** The check runs after `eventually(3000)(inOrder)` and more turns. By then the row has been laid out, the
`WrapView` has its lines, and `selfSizingInvalidation = .enabledIncludingConstraints` has had the table measure again. It reads
the settled height; `layOutEarly` only changes the *first* one.
*Check to write:* record what the table gave the row first. In `TableSource`, `tableView(_:willDisplay:forRowAt:)` stores
`cell.frame.height` for a row the first time it is shown; expose it as `sui_table_first_height(table, row)` and
`AppleInspect.firstHeight`. Assert `firstHeight(0)` is within 1 of the settled height, and that it is over one line. Without
`layOutEarly` it should be the one-line height. Not run: delete line 2969's call once to prove it fails. If it does not,
compare `contentSize.height` right after `reloadData(); layoutIfNeeded()` with its value a second later.

**T-8 · P2 · confirmed · Apple gallery `:1007`, `:1012`, fix in `Shim+AppKit.swift:2505-2511` · the Mac's `snug` row (known).**
On AppKit `wraps` is true by definition and `grown` doesn't ask for growth, because the window is wide and nothing wraps. So
neither the wrapping nor the constraint is tested.
*Check to write:* narrow the window to about 340 points before Sections is pushed (or pin the table's width, as
`AppleInspect.pinWidth` does), and drop both AppKit exceptions: more than one line, 8 under the tags, and growth after "Who has
it?". Then **shrink**: a gallery button that takes the borrowed tag away, and the row returns to `before`. Shrinking is what
`snug` is for, and no platform checks it. Also widen the window again: fewer lines, and a lower row.

**T-9 · P2 · suspected · Android to-do `:610-615` · the context menu check is always true.** It asks that *some* view is
long-clickable. An `EditText` is, by `TextView`'s constructor, and the screen has several. To settle: log the class of what
matches. The comment's "real gesture … driven from adb in the build script" does not exist.
*Check to write:* `performLongClick` on the row that has the menu, then tap the item in the popup with `tap_ui`, and assert the
app's effect. The same for a `LazyColumn` row's menu.

**T-10 · P2 · confirmed · `bin/gtk-selftests.sh:31` · the fault count misses most GLib criticals.** The pattern has `Gtk-CRITICAL`
and `GLib-CRITICAL`, which do not match `GLib-GObject-CRITICAL` (the usual sign of use after free), `Gdk-CRITICAL`,
`Adwaita-CRITICAL` or `GLib-GIO-CRITICAL`, nor any warning. `bin/gtk-links.sh` looks for `CRITICAL|WARNING`.
*Fix:* match `-CRITICAL`, and `Gtk-WARNING` with a short list of allowed lines. Prove it with `g_object_unref` of a stale pointer.

**T-11 · P2 · confirmed · `examples/gallery/android/build.sh:229-233`, `bin/verify-apple.sh:118-127` · an exception in a callback
fails only the GTK run.** `ErrorSink` prints "uncaught exception in a callback" and goes on. Android's and Apple's scripts look
at the verdict only, so a handler that throws outside a checked step is a pass. The same goes for Auto Layout's "Unable to
simultaneously satisfy constraints" on Apple.
*Check to write:* a collecting `ErrorSink` for the whole self-test, and a last check that it holds only the one the Errors
section makes on purpose. In the Apple scripts, fail on "Unable to simultaneously satisfy".

**T-12 · P2 · confirmed · all self-tests · nothing says how many checks should have run.** Many checks sit inside
`headOption.foreach` or `lastOption.foreach`, so if the widget isn't found they vanish and "ALL CHECKS PASSED" still follows.
With nothing before them to say the widget is there: GTK gallery `:662` (padded Scroll), Apple gallery `:2279` (padded Scroll)
and `:2346` ("Tap this row", the only test of a container's tap).
*Check to write:* an expected number per platform, next to the script that runs it, compared with the `ok` lines: fewer is a
failure. And a presence check before each `foreach`.

**T-13 · P2 · confirmed · `GalleryDeviceChecks.scala:291-299` (`apple-shared`), `bin/verify-apple.sh` · on a Mac with its screen
locked, the lifecycle checks are skipped and the run is a PASS.** The reason is printed in the log, not in the summary. A runner
is often locked, so the hide, unhide and minimise checks may never run in CI.
*Fix:* repeat `SKIP` and "not exercised" lines in the summary, with a count; let `apple.yml` fail on a skip it did not expect.

**T-14 · P2 · confirmed · `examples/gallery/macos/links.sh`, last loop · how the app ends is not looked at.** After up to 20 s it
exits with the links' own status; a crash on quitting, or a complaint on stderr, passes. `bin/gtk-links.sh` does look.
*Fix:* `open` started it, so there is no status to take: fail if it is still running after the 20 s, if `$dir/err` holds
"uncaught" or "Unhandled signal", or if a new crash report appeared, as `bin/verify-getting-started-apple.sh` checks.

**T-15 · P2 · confirmed · both Android `build.sh`, `ls …/apk/*/*.apk | head -1` (`:54`; `:45`) · the APK tested may be an old one.**
`debug` sorts before `release`, so after any `./build.sh assembleDebug`, every later run builds the release APK and then
installs the stale debug one.
*Fix:* take the folder from the variant asked for, and delete `outputs/apk` first.

## P2: promised, and checked on some platforms or none

**T-16 · P2 · confirmed · `README.md:292`, `site/_docs/guide/how-it-works.md` ("in light and dark") · dark mode is checked nowhere.**
No test, script or shim mentions it. A role read once as a colour would stay light.
*Checks to write:* Android `cmd uimode night yes`, GTK `adw_style_manager_set_color_scheme(FORCE_DARK)`, Apple
`overrideUserInterfaceStyle` and `NSApp.appearance`: a secondary Label and an installed Accent before and after, and the
contrast of text with what is under it.

**T-17 · P2 · confirmed · `docs/12:255`, `site/_docs/guide/accessibility.md` · large text is checked only on iPhone.** docs/12 says
what happens at Android's largest size, and `wrap = true` is the advice for it; no script sets `font_scale`.
*Checks to write:* Android: `settings put system font_scale 2.0`, relaunch with a flag, then: no Button's text is cut, the
wrapping Row has more lines, a `TextArea` still has its `lines`. Put it back in the script's trap, as the PIN is.
GTK: `gtk-xft-dpi` doubled, and the same.

**T-18 · P2 · confirmed · `docs/12:256`, `site/_docs/guide/accessibility.md` ("mirror by themselves") · on GTK only the wrapping Row
is checked right-to-left, and on Apple only it and a Label's alignment.** Android checks a Row and a Grid (Android gallery `:375`).
*Check to write:* the Android one on the others: `GtkInspect.rightToLeft` and the forced direction the Apple gallery already has,
around the Layout section's Row and the Grid, asserting that the first child ends at the right edge and the gaps are equal.

**T-19 · P2 · confirmed · Android gallery, whole file · the Android gallery leaves out what the others check.** It asks for 6
section titles (`:324-329`) of about 29. It has nothing on `DatePicker`, `SegmentedControl`, `TabView`, `IconButton`, `Link`,
`ZStack`, `Grid` inserts, `Image` fits, `Checkbox`, `Toggle`, `Slider`, `ProgressBar`, `Alert`, `Sheet` or a context menu. Some are in
the to-do, which cannot fail (T-1). Inserting and reordering tabs, which the 2026-10-20 review fixed on Android, is in neither.
*Check to write:* the section list from the shared gallery, as GTK does (`:242`), and GTK's check for each widget above.

**T-20 · P2 · confirmed · no test in `examples/` · rotation and other re-creation on Android are not checked.** Only process death is
(`build.sh:287` on). A rotation destroys the Activity while the app's state lives: owners, a sheet or alert that is up, a picker
waiting for its answer, the camera preview.
*Check to write:* `settings put system user_rotation 1` with Sections pushed, a field half typed and the sheet open. The same
screen is on top, `liveCount` is back where it was, and the sheet is there once.

**T-21 · P2 · confirmed · Android gallery, `leavingSteps`; `modules/services/docs/leaving.md` · hiding the screen in the switcher is
pressed and not checked on Android.** The docs say "by hand". It is a privacy promise.
*Check to write:* after Home with hiding on, `screencap` of the switcher (or `dumpsys activity recents`) and compare the card with
the one made with hiding off. At the least, read back what the app set on its window and Activity.

**T-22 · P2 · confirmed · GTK gallery and Android gallery `:718`; only `bin/verify-apple.sh:132-152` runs twice · a secret that
outlives the app is asserted only on the Mac.** GTK and Android accept "kept or stored", so a store that forgets on exit
passes. In CI the keyring is new each time, so it is always "stored".
*Check to write:* run the GTK gallery twice inside one `bin/with-keyring.sh`, and start the Android one again after `force-stop`. The
second run must say "kept".

**T-23 · P2 · confirmed · `examples/http/server.py:28`, `HttpChecks.scala` · no HTTPS request is made on any platform.** All
checks use plain HTTP on loopback; real apps use HTTPS. A libcurl without its certificate store, R8 removing something TLS needs,
or a backend that accepts a bad certificate would not be seen.
*Check to write:* a second port with a certificate made for the run: the request must be refused, and the error must be sttp's,
not a hang. A good certificate needs a trusted root: for GTK, `CURL_CA_BUNDLE` if the backend honours it; otherwise one real
host, in a run kept apart from CI.

**T-24 · P2 · confirmed · `modules/notifications-android/…/AndroidNotifications.scala:292` · setting notifications again after a
restart of the phone is never exercised.** The script covers an update of the app; `BOOT_COMPLETED` shares the branch but not the
conditions: the phone is locked and the app has not been opened.
*Check to write:* `adb reboot` in a longer run, wait for `sys.boot_completed`, and the notification comes at its time. The
broadcast cannot be faked without root.

## P2: failure paths with no test

**T-25 · P2 · confirmed · `modules/services/shared/src/main/scala/thicket/storage/FilePreferences.scala:57` · one bad byte in the
preferences file stops the app, and the test for a broken file doesn't see it.** `Files.readAllLines(file, UTF_8)` throws
`MalformedInputException` on bytes that are not UTF-8, in the constructor, so at start-up. The Scaladoc says a hand-edited file
"degrades to fewer values, not an exception at startup". `PreferencesSpec:108` tries only a line with no `=`. GTK, macOS and iOS
use this file.
*Test to write:* write `"a=s:1\n"`, the bytes `FF FE`, and `"\nb=s:2\n"`; both keys are read. *Fix:* decode with
`new String(bytes, UTF_8)`, which replaces.

**T-26 · P2 · confirmed · the same file, `write` and `save` · a failed save is not tested, and memory and disk then disagree.**
`values(key)` is set before `save()`; on a full disk or a read-only folder `save` throws, `getString` gives the new value until
the app ends, and it is gone at the next start.
*Test to write:* a folder made read-only: `put` throws, the old file is whole, and `get` gives the old value. That last part fails
today, unless the choice is to keep the new one; then say so in the Scaladoc.

**T-27 · P2 · confirmed · `GtkPickers.scala`, `AndroidPickers.scala:140-155`, `ApplePickers.scala:80-95` · the pickers' failures are
untested.** A save that cannot be written answers `None` by its Scaladoc; a file that cannot be read is dropped from the
answer; a second picker while one is up answers empty at once; on Android there may be no app to answer. Only a cancel is
checked. A mistake here is an app that waits for ever.
*Checks to write:* in the GTK gallery: save into a `chmod 555` folder, open a file with mode 000, and ask twice. Each answers
once, within 2 s, on the UI thread. On Android, ask twice.

**T-28 · P2 · confirmed · `modules/location`, `modules/camera`, `modules/motion` specs · losing a permission while running is
untested.** `LocationSpec` covers "unavailable, then available", not the other way, and `CameraPreviewSpec` no failure to start.
On Android taking a permission away ends the process; on iOS and macOS it can change while the app runs, and another app can
take the camera.
*Tests to write:* `FakeLocationProvider` goes unavailable between two returns to the front: no start, and a position that says so.
`FakeCamera`'s preview fails to start: `running` is false, the reason is on screen, `capture` answers `None`.

**T-29 · P2 · confirmed · `HttpChecks.scala:85-234` · a response cut short, and a body that is not text, are not checked on any
backend.** There is a reset before the answer, but not a connection closed at half of the `Content-Length`: a backend that
returns the half as a success would give an app a broken file.
*Check to write:* `/short` in `server.py` announces 1 000 bytes and sends 500: a `ReadException`. `/bytes` sends all 256 values,
read as a byte array and compared.

## P3

**T-30 · P3 · confirmed · Android gallery `:138-141`, `:703`, `:865`; `build.sh` `to_downloads`, `back`, `:211`; `bin/gtk-links.sh` ·
fixed waits and single timings.** A turn is 150 ms, and "Add a note" gives a worker's database insert one of them. The ratio "2 000
rows under three times 1 000" is one sample on Android, and the best of three on Apple. The script gives 180 loops, and the
in-app waits can add up to more on a loaded machine; then there is no verdict.
*Fix:* `awaitUntil` in place of one turn, the best of three, and a script limit counted from the last new line.

**T-31 · P3 · confirmed · Android to-do `:593`, `:494-510` · the toolbar's action is called as `onTap()`, and links stop at the
interceptor.** An options menu that didn't dispatch would pass, as would an opener that does nothing. URL openers are intercepted
on every platform.
*Checks to write:* `tap_ui 'content-desc="Add"'`, as the gallery does for its dialogs; one link opened for real, with
`dumpsys activity` naming the browser.

**T-32 · P3 · confirmed · commit `38a0202`; UIKit list · the finger on iPhone is not driven** for pulling a list down or swiping a row:
the test calls the delegate and runs its answer.
*Check to write:* two forms in the tapper: `cells[label].swipeLeft()` then a tap on the action, and a press and drag from the first
cell. The second tap also covers the alert's action and the menu's item, which print "not exercised" today.

**T-33 · P3 · confirmed · `build.sbt:147-170`, `:1274` · `compatibility` compares nothing until `compatibleWith` is set.**
Deliberate, and guarded after RC1 by `baselineIsSet`. But nobody will have seen it fail on a real break before it is relied on.
*Check to do once, before RC1:* publish RC1 locally, remove one `dsl` method, and run
`sbt -Dthicket.compatibleWith=<version> compatibility`: it must fail, naming the method. Then the same with a change only to
TASTy, such as an `inline` def's parameter, which MiMa does not see.

**T-34 · P3 · confirmed · `bin/coverage.sh`, `ci.yml` · coverage is run by hand, and only for core, effect-zio and the shim
generator.** The services, location, motion, notifications, camera and sqlite modules run on the JVM too and have no figure.
*Fix:* add those modules, and run it weekly with a lower limit.

**T-35 · P3 · confirmed · `docs.yml`, `find … | head -1` · finding no site is not an error at that step.** It gives an empty
path and the step passes. Whether the upload then refuses it was not tried.
*Fix:* `[ -f "$dir/index.html" ] || exit 1`.

## The two known gaps, in short

- **iPhone wrapping Row:** T-7. Record the height at the row's first `willDisplay` and compare it with the settled one.
- **Mac `snug`:** T-8. Narrow the window so the tags wrap, drop the two AppKit exceptions, and check that the row shrinks.

## Not looked at

- Nothing was run: no check was seen to pass or fail, and none of the proposed ones was tried. T-7's depends on UIKit
  doing what the shim's comments say.
- The bodies of the core, signals and effect-zio unit tests were not reviewed test by test: names and a sample only. The services'
  specs were read by name, and `FilePreferences` and the pickers in full.
- `GalleryMotionChecks`, `GalleryCameraChecks`, `GalleryPreviewChecks`, `GalleryShareChecks`, `GalleryLocationChecks` and
  `GalleryPickerChecks` on Apple, and the cookbook's specs, were not read line by line. Nor were the `sbt-thicket` and
  `shim-gen` tests.
- `bin/release.sh` and the three getting-started scripts were read. No gap was found beyond T-3.
- Android's own source was not at hand, so T-9 stays suspected.
