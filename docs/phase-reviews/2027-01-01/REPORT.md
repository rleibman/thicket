# Thicket before 1.0.0-RC1: nine reviews in one

**Reviewed:** commit `38a0202`, 2027-01-01. **Inputs:** `01-functional` to `09-gtk-android-correctness` in this folder.
**Method:** I merged the findings and put them on one severity scale. For every P0 and P1 I read the cited code at `38a0202`;
"Checked" says what I found. No build, test or app was run, by me or by the reviewers, so "holds" means the code does what the finding
says, not that the failure was seen.

**Source IDs:** F=01 functional, S=02 simplicity, A=03 design and API, P=04 performance, T=05 tests, D=06 docs, U=07 test plan (its
defects only), R=08 Apple, G=09 GTK and Android. Merged items are P0-1, P1-1 and so on; P-1 with one hyphen and no digit before it
is a source ID of 04.

**Severity:** P0 is memory safety, data loss, security or a blocked release. P1 is a bug users will hit, or an API we would regret.
P2 is leaks, performance, robustness and rare bugs. P3 is cleanup.

**Tags:** [API] changes what is frozen at RC1. [L] can be done and checked on the Linux box, [M] needs the Mac, [L/M] has a part on
each, [D] needs a real phone.

Paths: `core/` is `modules/core/shared/src/main/scala/thicket/`; `gtk/`, `android/` and `renderer-apple/` are the renderers' sources.

## 1. Summary

**Not ready for RC1: 4 P0s and 35 P1s are open.** None of the P0s needs a redesign.

- **Most serious: P0-1.** A `Show` or `ForEach` directly inside another one, which is ordinary app code, can insert after a widget
  that is already freed. Two reviewers found it independently, and the test renderer hides it.
- **The other P0s:** Android deletes a damaged database, GTK keeps a stale pointer for each list it closes, and a second scene
  connection on iOS runs Scala outside the garbage collector's sight.
- **The API has 40 items marked [API].** They must be decided before RC1, since nothing app-facing can change until 2.0. Section 10
  has the 10 choices that are yours.
- **Some checks can't fail.** The Android to-do self-test passes whatever happens (P1-29), so fix that before using it to
  prove anything else.

| | P0 | P1 | P2 | P3 | Total |
|---|---|---|---|---|---|
| Merged items | 4 | 35 | 98 | 90 | **227** |

The reports have 268 numbered entries. One, A-35, is not a defect but a table of shapes for the nine new issues (section 9). The other
267 became 227 items, and a script checked that each ID is in exactly one of them.

## 2. P0

### P0-1 A region inside a region inserts after a destroyed widget [L]

- **Where:** `core/renderer/spi/Reconciler.scala:598-603` (`mountEntry`, `() => at`); `core/testing/TestRenderer.scala:280-294`.
- **What happens:** An entry's anchor is fixed when it is mounted. A `Show`, `Switch`, `ForEach` or `Fragment` directly inside another region inserts after that handle for ever. Example: `Column()(Show(a)(Label("A")), Show(c)(Show(b)(Label("B"))))` with a and c on; turn a off, then b on. GTK and Apple get a freed pointer, Android puts the widget first, and without any destroy the order is still wrong everywhere.
- **Fix:** Work out the anchor when it is asked for: the last handle of the nearest earlier entry, else the region's own `anchor()`. Updating `RegionEntry.after` is not enough. Make `TestRenderer.insertAfter` throw when `after` is not a child of `parent`; today `indexOf` gives -1 and it inserts first, which is why no test sees this.
- **Checked:** Holds. The closure captures `at`, and nothing reads `after` through it. The crash itself was not run.
- **Sources:** F-1, P-1. **Package:** 2

### P0-2 Android deletes a damaged database [L]

- **Where:** `modules/sqlite-android/…/AndroidSqlite.scala:67`.
- **What happens:** `openOrCreateDatabase(path, null)` uses Android's default error handler, which deletes the file when SQLite calls it corrupt or not a database. A damaged, half-restored or encrypted file at that path becomes an empty database without a word. The JVM and Native drivers report an error and leave the file.
- **Fix:** Pass a `DatabaseErrorHandler` that deletes nothing, and let the `SQLException` reach the caller. Say in `Sqlite`'s Scaladoc what each platform does. Test on the emulator with a file of random bytes.
- **Checked:** The `null` handler is there. That the default one deletes is Android's documented behaviour, not something I could read here. 01 had this as P2, suspected; it is data loss, so P0.
- **Sources:** G-1, F-26. **Package:** 4

### P0-3 GTK: each `LazyColumn` leaves a stale entry that another widget can inherit [L]

- **Where:** `gtk/GtkRenderer.scala:1721`, read at `:214`, `:219`, `:1505`.
- **What happens:** `setterParent(view) = whole` is keyed by the inner list view, which is not a handle, so `destroy(whole)` never removes it. A later widget allocated at that address takes the `setterParent` branch of `destroy`: `gtk_scrolled_window_set_child` on a freed overlay, and the new widget is never unparented. Opening and closing any screen with a list leaves one entry.
- **Fix:** In `destroy`, also drop the entries whose value is `handle`. Check `tableEntries` before and after unmounting a list.
- **Checked:** Holds: the sweep removes by key only. The address reuse was not run. 09 says P0, 04 says P1: see section 8.
- **Sources:** G-2, P-2. **Package:** 5

### P0-4 iOS: a second scene connection leaves the main thread outside the GC [M]

- **Where:** `templates/hello-thicket-ios/ios-app/Sources/Host.swift:37-65` and the two example hosts; `modules/core/native/…/GcState.scala:98-107`; `renderer-apple/…/AppleApp.scala:87-184`.
- **What happens:** iOS can disconnect a scene and connect a new one in the same process. `willConnectTo` then calls the start function again. The second `releaseMainThread` takes the depth from 1 to 0 in the middle of a Scala entry, and the entry's own exit takes it to -1. `enter` tests `== 0`, so every later callback runs Unmanaged, and a collection from another thread skips the main thread's roots. The app is also built a second time while `pageMounts` still holds the first one's pages under the same ids, so the screen shows the old model.
- **Fix:** Make `AppleApp.run` safe to call twice: the second call only attaches the existing pages to the new root view. Make `releaseMainThread` act once. Test: call the exported start twice and read `GcState.scalaDepth`.
- **Checked:** The code holds, step by step. That iOS does this to an iPhone app was not seen. 08 says P1; raised, because it is memory safety on a path the user doesn't control, the same reason as the one above.
- **Sources:** R-1. **Package:** 13

## 3. P1

**The API and behaviour that freeze at RC1**

### P1-1 `Screen.actions` never appears on iPhone or Mac [L/M]

- **Where:** `renderer-apple/…/AppleApp.scala:87-166`; `sui_pages_add` takes only a title.
- **What happens:** An app's "Save" in the title bar can't be reached there. `docs/12:257` says every renderer does it, and `TestScreen.tap` finds the action, so an app's tests pass.
- **Fix:** Bar buttons on iOS, a toolbar on macOS, a gallery check on each.
- **Checked:** Holds. `AppleApp` never reads `root.actions`, and the shims have no `rightBarButtonItem` or `NSToolbar`.
- **Sources:** A-1. **Package:** 18

### P1-2 A screen's title, actions and `Action.enabled` are fixed when it is built [API] [L/M]

- **Where:** `core/core/Nav.scala:37-59`; `NavHost.scala:65-71, 100-101`.
- **What happens:** "Save" can't be off until the form is valid, and a screen can't take the name of something still loading. The only way round is `nav.replace`, which throws the screen's state away. These are field types, so they can't change after RC1.
- **Fix:** `title: String | Signal[String]`, `actions: Seq[Action] | Signal[Seq[Action]]`, `enabled: Boolean | Signal[Boolean]`; `NavPage` and the hosts follow them. 01 leaves `actions` plain; take 03's version.
- **Checked:** Holds.
- **Sources:** A-2, F-9. **Package:** 18

### P1-3 A `LazyColumn` row is given to another item with its old state in it [API: behaviour] [L/M]

- **Where:** `core/renderer/spi/Reconciler.scala:439-450`; `core/core/Element.scala:113-119`.
- **What happens:** `bind` only sets the row's `Var`; `spec.key` is not used. After a scroll, a `Var` made in the row, the focus, typed text, and anything read with `item.now` outside a signal belong to the wrong item: a screen reader says the wrong name and a handler acts on the wrong row. The Scaladoc promises "same keying" as `ForEach`, and `how-it-works.md:50` that a row keeps its focus.
- **Fix:** Owner decision 1. Whatever is chosen, `TestScreen` must recycle rows, since today it mounts all of them.
- **Checked:** Holds.
- **Sources:** A-3. **Package:** 20

### P1-4 "Delete" in a row's menu can delete another item [L]

- **Where:** `core/renderer/spi/Reconciler.scala:195-203`.
- **What happens:** A swipe action chosen from a menu is looked up on `item.now`. If the list changes while the menu is open and the row is bound again, it acts on the item the row shows now. The title check doesn't help: every row has the same titles.
- **Fix:** Take the item, or its key, when the menu opens; do nothing if the row's key has changed.
- **Checked:** Holds. 09 says P2; raised, because the decision log of 2026-12-31 promises the opposite ("never on the row's new one") and the result is a wrong deletion.
- **Sources:** G-19. **Package:** 20

### P1-5 No signal where sibling functions take one [API] [L]

- **Where:** `core/core/Element.scala:282-286, 354-357, 917, 927`.
- **What happens:** `accessibleLabel`, `IconButton`'s icon and label, and `contextMenu` are plain values; so are `Checkbox`'s label, `placeholder`, `Link`'s address, `Sheet`'s title and the bounds of `Slider` and `Stepper`. A play/pause button must be rebuilt at every press, which loses the focus.
- **Fix:** `A | Signal[A]` for at least the first three. The renderers already take those props in `update`.
- **Checked:** Holds for the signatures. An overload could come later, at the price of two shapes for one function.
- **Sources:** A-4. **Package:** 19

### P1-6 `Button(role: ColorRole)` is the wrong type, and `Danger` does nothing by default [API] [L/M]

- **Where:** `core/core/Element.scala:225-243`; `core/core/Theme.scala:80-88`.
- **What happens:** With the platform's theme, `Danger` resolves to `None`, so nothing is drawn as destructive, though the Scaladoc promises it. `role = ColorRole.Surface` compiles and means nothing.
- **Fix:** `ButtonRole` (`Normal`, `Prominent`, `Destructive`), mapped to each platform's own style, with the theme's colour on top if there is one.
- **Checked:** Holds.
- **Sources:** A-6. **Package:** 19

### P1-7 `Icon.Platform` has no room for Windows [API] [L]

- **Where:** `core/renderer/Values.scala:177-181`.
- **What happens:** It has three required names. A fourth, for 1.1.0, breaks every app that built one.
- **Fix:** `Icon.platform(fallback = Icon.Star).gtk("…").apple("…").android("…")`.
- **Checked:** Holds.
- **Sources:** A-7. **Package:** 17

### P1-8 The types most sure to grow are open case classes [API] [L]

- **Where:** `core/core/Nav.scala:37, 50`; `core/renderer/Values.scala:108, 324, 341, 360`; `Notifications.scala:32`; `Location.scala:23`; `Device.scala:113`.
- **What happens:** `TextInput`, `Screen`, `Action`, `MenuItem`, `AlertAction`, `SwipeAction`, `Notice`, `Fix` and `Device`. A new field changes the constructor, `apply` and `copy`, which MiMa will refuse in 1.x; #228 adds one now. The four with a handler also compare equal when only the handler differs, which `Reconciler.scala:200` works round.
- **Fix:** Owner decision 4. Final classes with a private constructor, an `apply` and `with…` methods, as `Links` and `Refresh` are.
- **Checked:** Holds.
- **Sources:** A-8, F-8, F-34. **Package:** 17

### P1-9 Self-test hooks and plumbing are public on the promised side [API] [L/M]

- **Where:** `build.sbt:172-177` leaves out only `spi` and the renderers' `testing` packages. 03 lists the names.
- **What happens:** Nested `object testing`s, `…ForTests` methods, `RequestCode`s, `toFix`, `SharedDir` and others would be frozen for 1.x.
- **Fix:** Plumbing to `private[thicket]`; the rest to `thicket.<service>.<platform>.testing` packages, left out as the renderers' are, and named in `docs/14` and `promise.md`.
- **Checked:** Holds, and there are six more: `object testing` in `AndroidCameraPreview`, `AppleCamera`, `AppleCameraPreview`, `IosMotionProvider`, `AppleNotifications` and `GtkNotifications`, all public.
- **Sources:** A-9, S-5. **Package:** 23

### P1-10 A failed save looks like a cancelled one [API] [L/M]

- **Where:** `modules/services/shared/…/Pickers.scala:56-65`; `GtkPickers.scala:95`, `AndroidPickers.scala:100-105`, `ApplePickers.scala:86-87, 199`.
- **What happens:** `Documents.save` answers `None` for both, and the exception is dropped. A full disk loses the user's export and the app can't say so. Files that `pick` and `open` couldn't copy are left out in silence.
- **Fix:** Owner decision 3. An enum: `Saved(name)`, `Cancelled`, `Failed(reason)`.
- **Checked:** Holds. The Scaladoc says so openly; the decision of 2026-10-30 doesn't discuss it.
- **Sources:** F-7. **Package:** 22

### P1-11 `Share.file`: a race on Android, a frozen screen on Apple, and no way to report a failure [API] [L/M]

- **Where:** `AndroidShare.scala:177-202`; `AppleShare.scala:60-72`; `Share.scala:38`.
- **What happens:** The contract says the original may change or go after the call. Android copies it later, on a worker, inside a `Try` whose result is dropped: delete the file after the call and no share sheet appears. Apple keeps the contract by copying on the main thread, which 04 puts at a visible freeze from about 20 MB.
- **Fix:** Owner decision 3. Copy on a worker everywhere, and answer a callback once the copy is made or has failed.
- **Checked:** Holds on both platforms. The freeze is 04's estimate.
- **Sources:** F-6, G-20, P-14. **Package:** 22

### P1-12 Turning an Android phone loses the app's state, and any photo or file it was waiting for [API] [L] [D]

- **Where:** `android/ThicketActivity.scala:53, 81-118, 274-279`; `AndroidCamera.scala:163`; `AndroidPickers.scala:134`; the Android template.
- **What happens:** Each new Activity calls `createApp` again. Only the screens are kept, and only with `Links`. A picker's or camera's answer goes to the old screen's `Var`s, so a photo taken sideways is lost. The template's counter goes back to 0, and no guide says why.
- **Fix:** Owner decision 2.
- **Checked:** Holds. No manifest in the repository has `configChanges`. 07 has the lost state alone as P2 and the lost answer as P1; they are one cause, so P1.
- **Sources:** G-5, U-3, U-5. **Package:** 21

### P1-13 `Attitude` means different things on the two phones [API: behaviour] [M] [D]

- **Where:** `modules/motion/…/Motion.scala:31-33`; `motion-ios/shim/Sources/MotionShim.swift:59-66`; `AndroidMotion.scala:70`.
- **What happens:** iOS passes Core Motion's values on as they come. Pitch and yaw should have the opposite sign to Android's, and iOS's yaw is zero where updates began, not at north as the shared Scaladoc says. A sign can't change after RC1.
- **Fix:** Owner decision 9. Steps M-03 and M-06 of 07 settle the signs.
- **Checked:** The raw pass-through and the yaw's zero hold (`IosMotion.scala:32-33` says it itself). The signs need two phones.
- **Sources:** U-2, F-44. **Package:** 26

**Bugs**

### P1-14 A change made during an effect's first run is lost [API: behaviour] [L]

- **Where:** `core/signals/Core.scala:81-87, 119-177`; `Signal.scala:242-250`.
- **What happens:** An effect is linked to what it read only when the run ends, and takes each version at that moment. So if `Show(model.loading)(screen)` builds a screen that sets `loading` to false at once, the screen stays. Through a computed it is worse: the computed stays Dirty, `markDirty` stops there, and the effect hears nothing more.
- **Fix:** Record the version when a source is read; after `relink`, mark the node dirty if any source has moved on. Do P2-24 with it: an effect that keeps changing what it reads would then hang on its first run. This changes when app effects run, so before RC1.
- **Checked:** Holds, both cases.
- **Sources:** F-3. **Package:** 3

### P1-15 A row that throws in the append path leaves ghost rows [L]

- **Where:** `core/renderer/spi/Reconciler.scala:652-669`, `mountEntry` 589-606.
- **What happens:** Rows 1-3 are shown, then `Seq(1, 2, 3, 4, 99)` and the body throws on 99. Row 4 is on screen but in no list: the next update mounts a second one, and the first is never destroyed. `mountEntry` also keeps the failed row's owner. The last review's P1-7 fixed only the general path.
- **Fix:** Commit `entries` in a `finally`, as the general path does; in `mountEntry`, dispose what was built and rethrow.
- **Checked:** Holds.
- **Sources:** F-2. **Package:** 2

### P1-16 A row added after an empty last row goes to the front [L]

- **Where:** `core/renderer/spi/Reconciler.scala:658`.
- **What happens:** The append path starts after the last entry's widget. If that entry has none (a hidden `Show`), it falls back to what precedes the whole region, and stays wrong.
- **Fix:** Start from `lastHandle.orElse(anchor())`.
- **Checked:** Holds.
- **Sources:** F-47. **Package:** 2

### P1-17 Rows of a `LazyColumn` inside `Provide` lose the theme [L]

- **Where:** `core/renderer/spi/Reconciler.scala:451-458`, against `:553, 603`.
- **What happens:** Rows are built when the toolkit asks for them, after `Provide` has returned. `RegionSlot` keeps the declared theme; `VirtualRows` doesn't. `TestScreen` has no virtual rows, so tests pass. 04 saw it too, in a note without a number.
- **Fix:** Keep `Theme.active` in `VirtualRows` and build rows under it; a `ProvideSpec` case with `virtualising = true`.
- **Checked:** Holds. Found by three reviewers.
- **Sources:** F-4, A-5. **Package:** 2

### P1-18 Android: an exception in posted app code ends the process [L]

- **Where:** `android/ThicketActivity.scala:85, 205, 341`; no `ErrorSink` in `services-android`, `camera-android`, `location-android`, `motion-android`, `notifications-android`.
- **What happens:** Everything ZIO delivers, every picker, permission and camera answer, and every position arrives with nothing to catch what the app's code throws. On GTK and Apple the same error is reported and the app goes on, as `ErrorSink`'s Scaladoc promises.
- **Fix:** Catch in the poster, in `tell` and in the two result callbacks; one shared `post` helper for the service modules.
- **Checked:** Holds. One more: a toolbar action's `onTap()` at `:205` is bare as well.
- **Sources:** F-5. **Package:** 8

### P1-19 Android: nothing on screen is released when the Activity goes [L]

- **Where:** `android/ThicketActivity.scala:274-279`.
- **What happens:** `onDestroy` disposes the owner but no page's `Mounted`, so `renderer.destroy` never runs. At each rotation an app's own `AndroidPlatformView` keeps its listener, and the Activity with it; an open alert or sheet is a leaked window.
- **Fix:** Dispose each page, newest first, before `rootOwner.dispose()`. Self-test: recreate the Activity with a `Platform` view and an alert up.
- **Checked:** Holds. 04 says P1, 09 P2. P1: `release` is a documented promise, broken at every rotation.
- **Sources:** P-3, G-10. **Package:** 8

### P1-20 GTK: a themed button loses its background [L]

- **Where:** `gtk/GtkRenderer.scala:142-178, 791-798`.
- **What happens:** `Fill` and `Tint` each load the widget's only CSS provider, which drops what it held. With any Accent colour a button gets the text colour meant for the brand's background, on the platform's background.
- **Fix:** Keep a widget's declarations and load them together. Check that a themed button's sheet has both.
- **Checked:** Holds: `Button` sends `Fill`, then `Tint`.
- **Sources:** G-3. **Package:** 6

### P1-21 Taking a `TabView` down changes the app's selected tab [L/M]

- **Where:** `android/AndroidTabs.scala:199-208, 243-262`; `gtk/GtkTabs.scala:61-67, 194-204`; `core/…/Reconciler.scala:368-377`.
- **What happens:** Children are destroyed first, and each removal is reported. Tabs A, B, C with `selected = 2`: leave the screen, and `onSelect` fires with 1, then 0.
- **Fix:** The renderer can't tell a removal from a teardown: let the reconciler say so, or drop `onSelect` before the children go.
- **Checked:** Holds, and on Apple too: `AppleTabs.destroy` goes through the same `remove` and `settle` (`:92-140`).
- **Sources:** G-4. **Package:** 5

### P1-22 Android 8 to 10: a change in the GPS's state ends the app [L]

- **Where:** `modules/location-android/…/AndroidLocation.scala:63-68`.
- **What happens:** The listener lacks `onStatusChanged`, abstract before API 30, so the system's call is an `AbstractMethodError`. The app's `minSdk` is 26, and only API 36 is tested.
- **Fix:** Override it with `()`.
- **Checked:** Holds: the two sibling methods are overridden with a comment saying exactly this. Not run.
- **Sources:** G-6. **Package:** 9

### P1-23 GTK: a tap on a row inside a tappable card fires both [L]

- **Where:** `gtk/GtkRenderer.scala:1161-1163`.
- **What happens:** The click gesture never claims the event, so the outer one should see it too. Android fires only the inner one.
- **Fix:** `gtk_gesture_set_state(gesture, CLAIMED)` when it is handled; a self-test that counts both.
- **Checked:** The call is in no file of the renderer. That both fire is GTK's documented behaviour and was not run.
- **Sources:** G-7. **Package:** 7

### P1-24 The camera preview stays black after the user allows the camera [L/M] [D]

- **Where:** `AppleCameraPreview.scala:82-94`; `AndroidCameraPreview.scala:102-114`.
- **What happens:** It starts on a mount, a change of facing or a return to the front. Granting the permission is none of these, so a first-time user sees black until they leave the app and return.
- **Fix:** Try again when `Permissions.request(Camera)` answers Granted.
- **Checked:** Holds on both. The gallery's own check notes it and works round it.
- **Sources:** U-1. **Package:** 16

### P1-25 Mac: an alert raised from an open sheet doesn't show [M]

- **Where:** `Shim+AppKit.swift:2901-2986`.
- **What happens:** Alerts and sheets always begin on the app's window. AppKit queues a second one until the first ends, so "Discard changes?" inside a sheet can never be answered.
- **Fix:** Present on the deepest `attachedSheet`; dismiss through the recorded parent.
- **Checked:** The code holds. The queueing needs a Mac run.
- **Sources:** R-2. **Package:** 14

### P1-26 iPhone: after one dropped camera or picker, every later one answers "nothing" [M]

- **Where:** `CameraShim.swift:64-103`; `PickersShim.swift:142-225`.
- **What happens:** The camera reports success without checking that UIKit showed it, and only the picker's own callbacks clear `current`. Open the camera from a sheet that closes in the same handler, or close the sheet a picker was opened from, and the slot stays taken until the app is killed.
- **Fix:** Give the camera the wait the pickers have; in both, clear `current` with an empty answer when the presented controller has gone.
- **Checked:** Holds for the camera. The pickers already wait for a transition (`show`), so they are open only to the second case. Needs a simulator run.
- **Sources:** R-3. **Package:** 14

### P1-27 GTK: a redirect can make the HTTP backend read a local file [L]

- **Where:** `modules/http-gtk/…/LibcurlBackend.scala:97-100, 223`.
- **What happens:** No protocol is refused. Redirects are followed by sttp, not by curl, so curl's own rule about where a redirect may go doesn't apply, and a server's `Location: file:///…` reaches curl.
- **Fix:** `CURLOPT_PROTOCOLS_STR = "http,https"`.
- **Checked:** The option is not set, and `apply` wraps the backend in `FollowRedirectsBackend`. Whether sttp refuses such an address first was not checked. 09 says P2; raised because a remote server can cause it. Not P0: the content goes to the app, not to the server.
- **Sources:** G-15. **Package:** 10

### P1-28 The iOS template doesn't link with the version it names [L/M]

- **Where:** `templates/hello-thicket-ios/ios-app/Sources/Host.swift:54-80`; `project/plugins.sbt:6`.
- **What happens:** `Host.swift` calls `sui_open_link`, `sui_restore_screens` and `sui_screens`; the default version is 0.6.0, which has none of them. Anyone who follows the README today gets undefined symbols.
- **Fix:** Now: tell the reader to copy the template from the tag it names. With RC1: move the default, and run the verify script with the template's own default too.
- **Checked:** Holds: the symbols are in v0.6.2 and not in v0.6.0 or v0.6.1. What Maven Central has was not checked again.
- **Sources:** D-1. **Package:** 11

**Tests and tools**

### P1-29 The Android to-do self-test can't fail [L]

- **Where:** `examples/todo-android/build.sh:55-61`.
- **What happens:** It sleeps 3 s, prints the log and exits 0, whatever the log says. It is the only Android check of `DatePicker`, `SegmentedControl`, `TabView` and others.
- **Fix:** Wait for the verdict as the gallery's script does, print it after the posted checks, and share that part of the two scripts. Prove it with one check inverted.
- **Checked:** Holds. 02 says P2; P1, because `CLAUDE.md` lists it as a check and other findings would be proved with it.
- **Sources:** T-1, S-1. **Package:** 1

### P1-30 Asked for a self-test with no device, both Android scripts pass [L]

- **Where:** `examples/gallery/android/build.sh:57-60`; `examples/todo-android/build.sh:59-61`.
- **What happens:** An emulator that didn't start reads as a pass.
- **Fix:** With `SELFTEST` set and no device, print FAIL and exit 1.
- **Checked:** Holds.
- **Sources:** T-2. **Package:** 1

### P1-31 CI runs nothing on Android and builds no release APK [L]

- **Where:** `.github/workflows/ci.yml:78-84`.
- **What happens:** Only the template's debug APK is built. A class that R8 removes, or a broken renderer, is found only by hand.
- **Fix:** Now: `VARIANT=release`, and the gallery's `assembleRelease`. Then a nightly job with an API 36 emulator.
- **Checked:** Holds.
- **Sources:** T-3. **Package:** 1

### P1-32 No self-test moves a `Toggle`, `Slider` or `Checkbox` as a user does [L/M]

- **Where:** `GalleryGtk.scala:319-328`; `Todo.scala:160-254`; Android `SelfTest.scala:241-254, 551-561`; Apple `GallerySelfTest.scala:1576-1582, 2091-2092`.
- **What happens:** The tests write the signal and read the control. If a renderer stopped listening, every run would pass. Choosing in a `Picker` is checked only on AppKit, and GTK's "the selection is bound" is true from the start.
- **Fix:** Drive the control, then assert the app's own label. 05 gives the call for each platform.
- **Checked:** Holds at the lines cited.
- **Sources:** T-4. **Package:** 29

### P1-33 An `Alert` is never seen to appear on GTK or Android [L]

- **Where:** `Todo.scala:477-499`; Android `SelfTest.scala:647-668`.
- **What happens:** The signal goes true and false, and the check asks that the screen behind is intact. That passes with an empty `present`.
- **Fix:** Find the dialog, read it, press each button, and dismiss it with Escape or Back.
- **Checked:** Holds.
- **Sources:** T-5. **Package:** 29

### P1-34 An Android `Sheet` is never looked into [L]

- **Where:** Android `SelfTest.scala:617-645`.
- **What happens:** "The sheet's bound field" sets the model directly. Back on a sheet is unchecked.
- **Fix:** Type into the sheet's own field, go back, and open it again.
- **Checked:** Holds.
- **Sources:** T-6. **Package:** 29

### P1-35 The gallery can't be built for, or checked on, an iPhone [M] [D]

- **Where:** `examples/gallery/ios/ios-app/build-app.sh:16`; `examples/ios-host/run-ios-app.sh:120`; `build.sbt:323`.
- **What happens:** The scripts are for the simulator, and no button in the gallery asks for the camera, so the preview and "Take a photo" never get past the permission.
- **Fix:** `--device`, as the template has it, and a button that asks. Not the framework, but it blocks every check by hand on a phone.
- **Checked:** Holds.
- **Sources:** U-4. **Package:** 12

## 4. P2

The source reports have the detail and the proposed tests. "Pkg" is the work package in section 9.

### The app-facing API

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-1 | One idea, four shapes: `label` or `title`, `onSelect` or `onTap`, and no `destructive` on `MenuItem`, so a swipe's "Delete" looks ordinary in a menu (`Values.scala:324-367`, `Nav.scala:50`). Use one set of names. | [API] [L] | A-10 | 17 |
| P2-2 | `PermissionStatus.Denied` means both "not asked" and "refused for good" (`Device.scala:62-78`). Add `NotAsked`, and a way to open the app's settings. A fourth case later breaks every match. | [API] [L/M] | A-11 | 24 |
| P2-3 | `Unavailable(reason)` is English text that the guide shows to users (`Device.scala:99-110`). Add a cause the app can match on. | [API] [L/M] | A-12 | 24 |
| P2-4 | `UiRuntime[R]` is invariant, so an app with a `UiRuntime[Db]` can't call `SubscriptionRef.asSignal` (`UiRuntime.scala:29`). Make it `UiRuntime[+R]`. | [API] [L] | A-13, F-16 | 25 |
| P2-5 | `AppRoot` is a public trait made for hosts: `title0`, no `actions` for a one-screen app, hosts' members in the open (`AppRoot.scala:28-87`). Add `AppRoot(screen)`, seal it, hide the rest. | [API] [L] | A-14 | 23 |
| P2-6 | Host wiring on the promised side: `UiThread.install`, `ThreadGuard`, most of `GcState`. Move it to `spi` or hide it. | [API] [L] | A-15 | 23 |
| P2-7 | `LocationProvider`, `MotionProvider` and the `…PlatformView`s are contracts for platform code, promised to apps; the GTK one names a 0.x binding's type. Owner decision 7. | [API] [L] | A-16 | 23 |
| P2-8 | Getting a service differs by platform for no reason: objects beside classes, `Either` or not, `Ios…` beside `Apple…`, `appId` or `bundleId`. One pattern. | [API] [L/M] | A-17 | 25 |
| P2-9 | `Haptics.none` is `unavailable` everywhere else; `Photos` and `Documents` have neither (`Haptics.scala:49`). | [API] [L] | A-18 | 25 |
| P2-10 | Three stores, three sets of verbs: `get/set/delete`, `getString/putString/remove`, `get/set`. | [API] [L] | A-19 | 25 |
| P2-11 | A length of time is a `FiniteDuration`, a `Long` or an `Int`, depending on the function. Use `FiniteDuration`. | [API] [L] | A-20 | 25 |
| P2-12 | `UiThread.run`, `onTerminate` and `begin` want `() => …` where every handler in the `dsl` is by-name. | [API] [L] | A-21 | 25 |
| P2-13 | The fakes can't grow or can't say "unavailable", and `BackgroundWork` and `ScreenPrivacy` have none. Small record types, and a settable `availability` in each. | [API] [L] | A-22 | 25 |
| P2-14 | `GtkApp.run(id, …)` and `AppleApp.run(title, …)` differ in their first argument, and neither takes a theme. `run(appId, width, height, theme)` on both. | [API] [L/M] | A-23 | 23 |
| P2-15 | `Theme`'s Scaladoc promises light and dark colours "if the app supplies both", and there is no way to (`Theme.scala:72-74`). Add `withColor(role, light, dark)`, or take the sentence out. | [API] [L/M] | A-24 | 27 |
| P2-16 | `Slider` accepts `min > max`, NaN and infinity, which `Stepper` refuses (`Element.scala:446-467`). The same `require`s. 01 says P3; P2, because refusing them later would break apps. | [API: behaviour] [L] | A-25, F-32 | 19 |
| P2-17 | `TestScreen`'s message says to use `nth`, which `valueOf`, `chosenIn`, `choose`, `setValue`, `setDate` and `chooseFromMenu` don't take (`TestScreen.scala:41, 115-300, 549`). Add it. 03 also finds `WidgetKind` names in `unnamed`'s answers. | [API] [L] | A-33, D-10 | 25 |
| P2-18 | `TestScreen` installs no `ThreadGuard`, so a `Var` set from a fiber passes the test and throws on a device; if the mount throws, its poster is never put back (`TestScreen.scala:59-70`). | [API: behaviour] [L] | F-11 | 25 |
| P2-19 | `Location.current` listens until it gets a fix: across screens, in the background, with no limit (`Location.scala:124-147`). Take an `Owner`, and stop in the background or after a stated time. | [API] [L] | F-22 | 24 |
| P2-20 | Three copies of `Host.swift` hold Thicket's own link and restore code, so a fix never reaches an app that copied it. Owner decision 6. | [API] [M] | S-3 | 13 |

### Core and signals

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-21 | Only `Var.set` checks the thread. `batch`, `computed.now`, effects and `Owner.dispose` from a worker corrupt the graph in silence (`ThreadGuard.scala`, `Signal.scala:104, 208, 232`). | [L] | F-10 | 3 |
| P2-22 | A computed whose owner is gone gives its old value for ever if it was read before, and the current one if not (`Signal.scala:208-224`). | [L] | F-12 | 3 |
| P2-23 | An effect disposed during its own run is subscribed again by `relink`, and leaks (`Core.scala:119-138`). | [L] | F-13 | 3 |
| P2-24 | An effect that changes what it reads hangs the app with no message (`Core.scala:251-264`). Count the runs per flush and throw. Do it with P1-14. | [L] | F-14 | 3 |
| P2-25 | With no host installed, ZIO's bridge fails on a fiber nobody joins and the screen stays at `Loading` (`syntax.scala:48-84`). Send it to `ErrorSink`. | [L] | F-15 | 3 |
| P2-26 | `UiRuntime`'s shutdown hook is never removed, so each rotation keeps one for the life of the process (`UiRuntime.scala:66-72`). | [L] | F-17 | 3 |
| P2-27 | `relink` compares every old dependency with every new one; from about 2 000 dependencies it drops frames (`Core.scala:163-167`). Use an identity set. | [L] | P-12 | 3 |
| P2-28 | Mounting or unmounting n cells of a `Grid` on GTK, and removing them on Android, is O(n²); it shows near 500 cells (`GtkRenderer.scala:1242-1257`, `AndroidRenderer.scala:1199, 1221`). Place from the changed cell on, and dispose children last to first. | [L] | P-7, P-8 | 5 |

### Services, storage and network

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-29 | One byte that isn't UTF-8 in the preferences file stops the app at start-up, on GTK, macOS and iOS; the Scaladoc promises otherwise and the test tries only a line with no `=` (`FilePreferences.scala:54-67`). | [L] | F-18, T-25 | 28 |
| P2-30 | On a full disk `put` throws into a click handler after memory has changed, so memory and disk disagree (`FilePreferences.scala:38-81`). Choose one behaviour, document it, test it. | [L] | F-19, T-26 | 28 |
| P2-31 | A failing Android Keystore throws `ProviderException` or `IOException`, not the promised `SecretsException` (`AndroidSecrets.scala:71-117`). | [L] | F-20 | 28 |
| P2-32 | Android's camera preview calls Camera2 outside a `Try` on the main looper: a camera lost at that moment ends the app, or leaves `capturing` set so that no later capture answers (`AndroidCameraPreview.scala:150-153, 274, 333-375`). | [L] | F-21, G-16, G-17 | 16 |
| P2-33 | Android SQLite takes `WITH … INSERT/UPDATE/DELETE` for a query: `execute` says true and writes nothing. `PRAGMA journal_mode = WAL` throws (`AndroidSqlite.scala:254-291, 434-443`). | [L] | F-23, G-14 | 4 |
| P2-34 | Android SQLite runs only the first statement of a script and says nothing about the rest (`AndroidSqlite.scala:243, 304`). Refuse the tail, or run it. | [L] | G-13 | 4 |
| P2-35 | After a failed commit the Android connection is in no transaction but thinks it is (`AndroidSqlite.scala:106-132`). | [L] | F-24 | 4 |
| P2-36 | Running an Android statement again leaks the cursor before it; getters by label search the column names for each value (`AndroidSqlite.scala:228-233, 416-420`). 04 says P3; the leak is P2. | [L] | F-25, P-33 | 4 |
| P2-37 | No busy timeout on Native, so two writers get "database is locked" at once (suspected; `NativeSqlite.scala:31-35`). `PRAGMA busy_timeout = 3000`. | [L] | F-27 | 4 |
| P2-38 | `AndroidClipboard` holds the Activity, and answers a copied image with its `content://` address instead of `None` (`AndroidClipboard.scala:29-46`). | [L] | F-28 | 8 |
| P2-39 | A line break in a header's value adds a header, on GTK and Apple (`LibcurlBackend.scala:118`, `URLSessionBackend.scala:88`; whether sttp refuses it first is open). Refuse CR and LF. Both say P3; P2, because the value may come from outside. | [L/M] | F-40, R-13 | 10 |
| P2-40 | Asking iOS for the notification permission can block the UI for 5 s, then answer `Denied` (`DeviceShim.swift`, `AppleNotifications.scala:65`). Keep the last status. | [M] | P-13 | 24 |
| P2-41 | The iPhone camera encodes and writes the photo on the main thread, 100-300 ms each (`CameraShim.swift:42-61`). | [M] | P-15 | 16 |
| P2-42 | Picked files and preview photos are never deleted; on Linux nothing ever clears them. Prune as `SharedFiles` does, and document how long a returned `Path` lives, before RC1. | [API: behaviour] [L] | P-16, F-43, G-24 | 28 |
| P2-43 | Making `AndroidNotifications` sets every kept notice again on the UI thread, at each rotation (cost suspected). | [L] | P-17 | 8 |
| P2-44 | `ThicketFileProvider.reads`, a test hook, grows for the life of every shipped app (`AndroidShare.scala:127-149`). Record only under a self-test. | [L] | A-26, G-25 | 23 |
| P2-45 | A share from an alert's button, or right after a sheet closes, may show nothing and report nothing (suspected; `thicket_share.c`). | [M] | R-5 | 14 |
| P2-46 | "Save Image" in the iPhone's share sheet needs a usage string that nothing mentions; without it iOS ends the app (suspected; `AppleShare.scala:28-41`). | [M] [D] | R-6 | 22 |

### Renderers

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-47 | GTK: press on a row, drag off and let go, and it is still tapped (suspected; `GtkRenderer.scala:1161`). | [L] | G-8 | 7 |
| P2-48 | GTK: each alert leaks its dialog and its cancellable (`GtkRenderer.scala:1566, 1594`). | [L] | G-9, P-11 | 5 |
| P2-49 | GTK: a field whose `onChange` changes the text may put the caret at the start (suspected; `GtkRenderer.scala:401`). | [L] | G-21 | 7 |
| P2-50 | GTK: one display-wide CSS provider per themed widget; cost at 300 widgets suspected (`GtkRenderer.scala:142-178`). One per distinct style. Same code as P1-20. | [L] | P-10 | 6 |
| P2-51 | `GtkTabs` keeps nine maps released by hand, outside the leak count; `AndroidTabs` five. The shape of the last review's five leaks. No leak found today. | [L] | A-27 | 5 |
| P2-52 | Android never discards a list's surplus rows: they stay, with their effects running, until the list goes. No call to `discard` exists there, though docs/12 says it does (P2-8 of 2026-10-20, closed for GTK and UIKit only). | [L] | P-4, G-12 | 20 |
| P2-53 | Android 12 and later: Back at the first screen ends the app instead of putting it behind (`ThicketActivity.scala:210-217`). Register the callback only while `canGoBack`. | [L] | G-11 | 8 |
| P2-54 | Android: a themed button is a flat rectangle, without a ripple, and looks the same when off (`AndroidRenderer.scala:426`). | [L] | G-18 | 6 |
| P2-55 | Pictures are decoded at full size on every platform; a list with five photos can take 240 MB (04's estimate). | [L/M] | P-5 | 33 |
| P2-56 | A picture no longer wanted is still decoded, so after a fling the visible rows wait. | [L/M] | P-6 | 33 |
| P2-57 | An insert that isn't at the end rebuilds all of an Apple `Grid`'s constraints each time: about 1 s at 500 cells (estimate). | [M] | P-9 | 33 |
| P2-58 | After the first wrapping `Row` anywhere, every row of every iPhone list is laid out twice (cost suspected; `Shim+UIKit.swift:1398, 3060`). | [M] | P-18 | 33 |
| P2-59 | `pickerOptions` and `pickerSelected` are never removed on iPhone, and a new `Picker` at the same address shows the dead one's choice (`Shim+UIKit.swift:48-49`). 04 says P3; the wrong choice makes it P2. | [M] | R-7, P-19 | 15 |
| P2-60 | iPhone: closing a sheet that has an alert or picker over it closes only that one (suspected; `sui_dismiss`). | [M] | R-4 | 14 |
| P2-61 | iPhone: Back from code destroys the page before it has slid away, so it goes blank (`AppleApp.scala:153-163`). | [M] | R-8 | 14 |
| P2-62 | iPhone: with more than five tabs, those under "More" never report (suspected). Support it, or refuse a sixth; either way before RC1. | [API: behaviour] [M] | R-9 | 15 |

### Tests

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-63 | The Android gallery checks 6 of 38 section titles and none of some fifteen widgets; GTK and Apple each keep their own list of 29. One shared list, and GTK's checks on Android. | [L] | T-19, S-2 | 29 |
| P2-64 | The iPhone wrapping-row check passes without the fix: it reads the settled height. Record the first one. | [M] | T-7 | 30 |
| P2-65 | The Mac's wrapping-row check never wraps. Narrow the window, and check that the row shrinks too. | [M] | T-8 | 30 |
| P2-66 | Android's context-menu check looks always true (suspected): any text field is long-clickable. | [L] | T-9 | 29 |
| P2-67 | `gtk-selftests.sh` doesn't count `GLib-GObject-CRITICAL`, the usual sign of use after free. Needed to prove P0-1 and P0-3. | [L] | T-10 | 1 |
| P2-68 | An exception in a callback fails only the GTK run. | [L/M] | T-11 | 29 |
| P2-69 | Checks inside `headOption.foreach` vanish when the widget isn't found. Compare the count with an expected one. | [L/M] | T-12 | 1 |
| P2-70 | On a locked Mac the lifecycle checks are skipped and the run passes. | [M] | T-13 | 30 |
| P2-71 | `macos/links.sh` doesn't look at how the app ends. | [M] | T-14 | 30 |
| P2-72 | Both Android scripts can install an old debug APK in place of the one just built. | [L] | T-15 | 1 |
| P2-73 | Dark mode is promised and checked nowhere. | [L/M] | T-16 | 29 |
| P2-74 | Large text is checked only on iPhone. | [L] | T-17 | 29 |
| P2-75 | Right-to-left is checked on Android's Row and Grid; elsewhere only on the wrapping Row. | [L/M] | T-18 | 29 |
| P2-76 | No check turns an Android phone. Needed for P1-12 and P1-19. | [L] | T-20 | 21 |
| P2-77 | Hiding the screen in Android's switcher is pressed and not checked. | [L] | T-21 | 29 |
| P2-78 | That a secret outlives the app is checked only on the Mac. | [L] | T-22 | 29 |
| P2-79 | No HTTPS request is made on any platform. | [L/M] | T-23 | 10 |
| P2-80 | Notices set again after a phone restarts are never exercised. | [L] | T-24 | 29 |
| P2-81 | The pickers' failures, and asking twice, are untested. Goes with P1-10. | [L/M] | T-27 | 22 |
| P2-82 | Losing a permission while running is untested. | [L] | T-28 | 24 |
| P2-83 | A response cut short, and a body that isn't text, are untested on every backend. | [L/M] | T-29 | 10 |

### Documentation and examples

| # | Finding | Tags | Sources | Pkg |
|---|---|---|---|---|
| P2-84 | "Install a theme before the app starts" does nothing on Android; override `theme` there. | [L] | D-2 | 31 |
| P2-85 | No page says where a `UiRuntime` comes from, and three recipes need one. | [L] | D-3 | 31 |
| P2-86 | No page shows a dependency line or a cross-platform build. | [L] | D-4 | 31 |
| P2-87 | No page says how to link the service libraries into an iOS app. | [L/M] | D-5 | 31 |
| P2-88 | moving-to-1.0: the row on imports is wrong for two of five names and lacks others. | [L] | D-6 | 31 |
| P2-89 | moving-to-1.0 leaves out breaks that the changelog has, and some that neither has. | [L] | D-7 | 31 |
| P2-90 | `THICKET_BUNDLE_ID` doesn't change `NSUserActivityTypes`, so a phone build doesn't keep its place. | [M] | D-8 | 13 |
| P2-91 | Escape on a desktop alert chooses the cancel action and `onDismiss` doesn't run; the Scaladoc says the reverse. | [L] | D-9 | 31 |
| P2-92 | `ImageSource.FromFile` has no Scaladoc, and relative paths and SVG differ by platform. | [L] | D-12 | 31 |
| P2-93 | The oldest supported systems are nowhere for app developers; GTK now needs 4.12. | [L] | D-13 | 31 |
| P2-94 | The HTTP page leaves out what each backend needs to build or ship. | [L] | D-14 | 31 |
| P2-95 | The App Store steps upload a debug build. | [L/M] | D-15 | 31 |
| P2-96 | The storage sample calls `Files.writeString`, which this repository avoids elsewhere because Android lacks it. | [L] | D-16 | 9 |
| P2-97 | `NavHost`'s Scaladoc says only the top screen is mounted; all of them are. | [L] | D-17 | 31 |
| P2-98 | The to-do and gallery examples call `InputStream.readAllBytes`, API 33: they crash at start on Android 8 to 12, with `minSdk` 26. 09 says P3; raised, because new users copy it. | [L] | G-27 | 9 |

## 5. P3

- **P3-1** Error handling: a flush that fails hides the error of the `batch` that caused it; use `addSuppressed`. (F-29)
- **P3-2** `Owner.scoped` and `root` leak their owner if the body throws. (F-30)
- **P3-3** `Picker`'s Scaladoc sits on `RadioGroup`, `Toggle` has two (P3-8 of 2026-10-20, still there), and seven stable types explain themselves through `spi`. (F-31, S-6, A-31, D-11)
- **P3-4** [API: behaviour] `Links` decodes `%2F` and `%3F` before `read` sees the path. Before RC1. (F-33)
- **P3-5** effect-zio drops a defect that comes beside a typed failure. (F-35)
- **P3-6** `PermissionQueue`: a throw from `ask` strands the requests behind it. (F-36)
- **P3-7** Android pickers and owner check: `pending` stays set if the start throws something unexpected. Matters once P1-18 is fixed. (F-37)
- **P3-8** [API: behaviour] Blocking HTTP on the UI thread throws on Android, warns on Apple and freezes GTK. One rule, before RC1. (F-38)
- **P3-9** GTK HTTP: a header with an empty value is not sent. (F-39)
- **P3-10** Android SQLite: a prepared statement lacks `getUpdateCount` and `getMoreResults`. (F-41)
- **P3-11** Identical JVM and Native files (`SqliteDataSource`, `ThreadGuardPlatform`, `Pause`), and two near-identical `safeName`s. (F-42, S-13, A-29)
- **P3-12** [API: behaviour] The fakes answer inside the call, the real services later. Settle before RC1. (F-45)
- **P3-13** Android preferences copy the whole map at every read; each permission status reads the manifest again. (F-46, P-32)
- **P3-14** [API] `TestRenderer.liveRowCount` is public and unused: delete it. (S-4)
- **P3-15** `sui_set_frame` is kept only for a test harness. (S-7)
- **P3-16** `TodoUi.scala` is unused. (S-8)
- **P3-17** `PostProbe.scala` is a finished diagnostic (D5 of 2026-10-20). (S-9)
- **P3-18** Three unused definitions in `Keychain` and `Abi`. (S-10)
- **P3-19** shim-gen's `--scaffold` fits only the finished surface. (S-11)
- **P3-20** `RadioGroup`, `Picker` and `SegmentedControl` share one body; "value or signal" is written out five times. (S-12)
- **P3-21** Three copies of the per-handle tables; callback ids are still released by hand. (S-14)
- **P3-22** The `suppress +=`/`-=` bracket is written by hand 20 times; an exception inside leaves a control deaf. (S-15)
- **P3-23** "One request waiting for its result" is written three times on Android. (S-16)
- **P3-24** The page-stack diff is written three times (P3-3 of 2026-10-20). (S-17, A-28)
- **P3-25** `AppleRenderer` spells out `alignCode` again. (S-18)
- **P3-26** About 30 functions are the same in both Apple shims. (S-19)
- **P3-27** Four accessibility overrides are copied between two UIKit classes. (S-20)
- **P3-28** shim-gen repeats its emit loop for seven surfaces. (S-21)
- **P3-29** Six consistency specs have drifted apart, so two surfaces could share a symbol unseen. (S-22)
- **P3-30** The GTK and Apple HTTP backends copy body and header parsing. (S-23)
- **P3-31** A byte-copy loop, ten times. (S-24)
- **P3-32** The same `withBytes` nest around each keychain call. (S-25)
- **P3-33** `onWorker`, six times. (S-26)
- **P3-34** The list of self-test variables twice, and the two differ. (S-27)
- **P3-35** `eventually` and `drive` copied per Apple check file; one lost its flush. (S-28)
- **P3-36** The self-test report is written seven times (P3-13 of 2026-10-20). (S-29)
- **P3-37** Counting providers, once per platform. (S-30)
- **P3-38** The to-do's model checks are copied between platforms. (S-31)
- **P3-39** Seven `build-shim.sh` with the same target table. (S-32)
- **P3-40** Three projects repeat what `swiftLibraries` does. (S-33)
- **P3-41** `-release 17` in 16 places (P3-14 of 2026-10-20). (S-34)
- **P3-42** Reading the version out of sbt, five times. (S-35)
- **P3-43** A "library there?" block per library in the iOS gallery's script. (S-36)
- **P3-44** `core` and `spi` import each other. Leave it, as 03 says. (A-30)
- **P3-45** [API: behaviour] `.heading` on the wrong widget throws; `.onSubmit` and `.focused` are ignored. Throw in all, before RC1. (A-32)
- **P3-46** [API] Smaller names: `AppLock.turn`, `asSignal`/`asRemoteSignal`, `RemoteData(signal)(view)`, `Rate`, and `TabView` taking any `Element`. (A-34)
- **P3-47** UIKit tabs measure every page twice at each layout. (P-20)
- **P3-48** `WrapView` teardown is O(n²) on Apple. (P-21)
- **P3-49** The first use of `Network.state` can wait 250 ms on the main thread. (P-22)
- **P3-50** GTK builds a menu for every row, though few are opened. (P-23)
- **P3-51** Small pictures are decoded again at every bind. (P-24)
- **P3-52** `LazyColumn` runs `section` for every row at each change. (P-25)
- **P3-53** `ForEach` allocates a tuple per item before its fast path. (P-26)
- **P3-54** Each effect allocates an observer set that stays empty. (P-27)
- **P3-55** GTK's `destroy` removes a handle from about 45 tables. (P-28)
- **P3-56** GTK's list model allocates an empty C string per row. (P-29)
- **P3-57** GTK's `TextArea` copies the whole text twice per key. (P-30)
- **P3-58** The preferences file is rewritten at every set, unchanged values too. (P-31)
- **P3-59** GTK HTTP opens a connection per request. (P-34)
- **P3-60** Laying an iPhone row out early can break a required height (suspected). Same code as P2-58. (R-10)
- **P3-61** Apple: a picture that fails to decode leaves the row's previous one. (R-11)
- **P3-62** `AppleApp.resourcePath` uses a shared buffer and says it may be called from a worker. (R-12)
- **P3-63** `sui_pin_width`'s tables outlive their view; test-only. (R-14)
- **P3-64** GTK: a `Sheet` may not close with Escape (suspected). (G-22)
- **P3-65** Android: a date dialog stays up when its field goes. (G-23)
- **P3-66** `thicketAndroidJars` deletes the app author's own jars in `app/libs`. (G-26)
- **P3-67** Fixed waits and single timings in the self-tests. (T-30)
- **P3-68** Android: the toolbar action is called directly, and no link is opened for real. (T-31)
- **P3-69** iPhone: no finger drives pull-to-refresh or a swipe. (T-32)
- **P3-70** Nobody has seen `compatibility` fail. Try it once before RC1. (T-33)
- **P3-71** Coverage is by hand, and only for three modules. (T-34)
- **P3-72** `docs.yml` passes that step when there is no site. (T-35)
- **P3-73** Changelog: "if you wrote your own renderer" is incomplete. (D-18)
- **P3-74** docs/12: stale date and counts. (D-19)
- **P3-75** docs/11 says that several built things don't exist. (D-20)
- **P3-76** Four small stale Scaladocs. (D-21)
- **P3-77** Two platform differences that only docs/12 mentions. (D-22)
- **P3-78** Public names without Scaladoc. (D-23)
- **P3-79** `Nav.restore` doesn't say that the list is top first. (D-24)
- **P3-80** Published Scaladoc points to internal papers. (D-25)
- **P3-81** iPhone publishing page: wrong folders, and two libraries, not three. (D-26)
- **P3-82** `Info.plist` keys the store may want (suspected). (D-27)
- **P3-83** `LTO.full` is advised for GTK and was never tried. (D-28)
- **P3-84** A sample's `LazyColumn` lacks the `.grow` that the text asks for. (D-29)
- **P3-85** "Copy `Host.swift`" overwrites the app's own entry symbol. (D-30)
- **P3-86** Small gaps in getting started and the Android page. (D-31)
- **P3-87** v0.6.1 and v0.6.2 are tagged, unpublished and mentioned nowhere. (D-32)
- **P3-88** docs/14: stale plugin line and file counts, missing release steps. (D-33)
- **P3-89** Stale Apple facts in five READMEs. (D-34)
- **P3-90** README: stale counts and a wrong path. (D-35)

## 6. Patterns

1. **Something is captured once and used much later.** The anchor of a nested region (P0-1), the theme of a list's rows (P1-17),
   the item behind a menu (P1-4), a dependency's version (P1-14), a screen's title (P1-2). The fix has one shape: ask when it is
   needed, or keep what was true when it was declared.
2. **The test renderer is kinder than the platforms.** It accepts a dead anchor (P0-1), mounts every row (P1-3, P1-17), finds
   actions that Apple doesn't show (P1-1), and lets a fiber set a `Var` (P2-18). The last review said the same. Making it strict is
   the cheapest protection here, and after RC1 a stricter `TestScreen` would break users' tests.
3. **Tables keyed by a raw address.** P0-3 and P2-59 are the same mistake on two platforms: an entry outlives its widget and the next
   one at that address inherits it. The last review's sweep helps only for keys that are handles and tables that are registered
   (P2-51, P3-21).
4. **The Android Activity's life.** What is on screen isn't released (P1-19), what the app made is thrown away (P1-12), and smaller
   things collect at each rotation (P2-26, P2-43, P2-38). No test turns the phone (P2-76).
5. **Failures nobody hears of.** Saving (P1-10), sharing (P1-11), the camera (P1-26), SQLite's second statement (P2-34) and its
   `WITH … DELETE` (P2-33). On Android the opposite happens as well: an error that should be reported ends the app (P1-18).
6. **Checks that pass with the feature broken.** P1-29, P1-30, P1-32, P1-33, P1-34, P2-64, P2-65, P2-66. Each new check should be seen to
   fail once.
7. **`minSdk` 26 is claimed and never run.** P1-22, P2-98 and P2-96 are all calls that old versions lack.
8. **`Host.swift` is copied into every app.** P0-4, P2-20, P1-28, P2-90, P3-85, #228 and #230 all change it.
9. **Fixed on one platform or path, left on another.** Since 2026-10-20: the throwing row (P1-15), discarding rows (P2-52) and the
   `Grid`'s n² (P2-28).

## 7. Gaps in this review

- **Nothing was run.** Most of the new P0s and P1s in core can be shown by a short JVM test, which should come first in each fix.
- **Suspected, and needing a run:** P0-3's address reuse, P1-23, P1-25, P1-26, and the signs in P1-13.
- **Not read closely by anyone:** the `testing` inspectors, `IconDrawable`, `UnsupportedJdbc`, and much of the AppKit shim's layout.

## 8. Contradictions, and what I decided

| Topic | Disagreement | Decision |
|---|---|---|
| The GTK `setterParent` entry (P0-3) | 09: P0. 04: P1, as the address reuse is unproven | **P0.** Any screen with a list leaves the entry, and only the allocator decides whether it becomes a use after free. The fix is one line |
| Rotation loses state (P1-12) | 09: P1. 07: P2, documentation | **P1.** It also loses a photo or file in flight, and the fix changes how long `createApp`'s result lives, which freezes at RC1 |
| Nothing released in `onDestroy` (P1-19) | 04: P1. 09: P2 | **P1.** It breaks a documented promise at every rotation |
| The damaged database (P0-2) | 09: P0, confirmed. 01: P2, suspected | **P0.** Data loss, and the default handler's behaviour is documented |
| The second scene (P0-4) | 08: P1 | **P0,** by the same rule as P0-3 |
| `Share.file` (P1-11) | 01: copy before returning, as Apple does. 04: copy on a worker, as Android does | **Neither alone.** The first freezes the screen, the second breaks the contract. A callback when the copy is made settles both |
| A row's menu (P1-4) | 09: P2. The decision log promises it can't happen | **P1** |
| `file:` addresses (P1-27) | 09: P2 | **P1,** as a remote server can cause it |
| Self-tests that can't fail (P1-29) | 02: P2, and "no P0 or P1". 05: P1 | **P1** |
| `Screen.actions` as a signal (P1-2) | 03: yes. 01: only title and `enabled` | **Yes.** It costs nothing more now and can't be added later |
| `Host.swift` (P2-20) | The log of 2026-12-31 keeps it in the app because Scala's library can't hold a scene delegate. 02: the Swift library can | **New evidence,** so it is worth deciding again |
| `core` and `spi` import each other (P3-44) | 03 reports it and says to leave it | **Leave it** |

## 9. Work packages

Each is meant to be one PR, in this order. Groups A and B can go on side by side, one on each machine. "After" names packages that
come first; D1 to D10 are the decisions in section 10.

| # | Package | Tags | Items | New issues | After | Note |
|---|---|---|---|---|---|---|
| | **A. Correctness, no decision needed** | | | | | |
| 1 | Self-tests that can fail | [L] | P1-29, P1-30, P2-67, P2-69, P2-72, P1-31 |  |  | First: later packages are proved with these. P1-31 here is the release APK only; the nightly emulator can follow. |
| 2 | Lists and regions | [L] | P0-1, P1-15, P1-16, P1-17 |  |  | One file, one cause: entries and anchors. Includes the strict `TestRenderer`. |
| 3 | Signals | [L] | P1-14, P2-24, P2-21, P2-22, P2-23, P2-25, P2-26, P3-1, P3-2, P2-27, P3-54, P3-5 |  |  | P2-24 goes in with P1-14. |
| 4 | SQLite | [L] | P0-2, P2-33, P2-34, P2-35, P2-36, P2-37, P3-10 |  |  |  |
| 5 | GTK memory, tabs and teardown | [L/M] | P0-3, P1-21, P2-48, P2-51, P2-28 |  | 1, 2 | P2-28's last-to-first disposal and P1-21 change the same loop, so together. |
| 6 | Themed buttons | [L] | P1-20, P2-54, P2-50 |  | 1 |  |
| 7 | GTK input | [L] | P1-23, P2-47, P2-49, P3-64 |  | 1 |  |
| 8 | Android host: errors and teardown | [L] | P1-18, P1-19, P2-53, P3-6, P3-7, P3-65, P2-38, P2-43 |  | 1 |  |
| 9 | Older Android | [L] | P1-22, P2-98, P2-96 |  | D8, 1 | The fixes need no decision; D8 says how they are checked. |
| 10 | HTTP | [L/M] | P1-27, P2-39, P3-8, P3-9, P2-79, P2-83 |  |  |  |
| 11 | The iOS template, today | [L] | P1-28 |  |  | A note in two documents. The default version moves with RC1. |
| | **B. The Mac** | | | | | |
| 12 | Gallery on an iPhone | [M] | P1-35 |  |  | Blocks every [D] check on the iPhone. |
| 13 | `Host.swift` and the iOS start | [M] | P0-4, P2-20, P2-90, P3-85 | #230, iOS half of #228 | D6 | All of these change the file that every app copies, so once. |
| 14 | Presenting on Apple | [M] | P1-25, P1-26, P2-60, P2-45, P2-61 |  |  |  |
| 15 | Apple tabs and controls | [M] | P2-62, P2-59 | #225 | 5 |  |
| 16 | Camera | [L/M] [D] | P1-24, P2-32, P2-41 |  | 12 |  |
| | **C. The API, before it freezes** | | | | | |
| 17 | Types that can grow | [L] | P1-8, P1-7, P2-1 | Android half of #228 | D4 | Before the other API packages, which use these types. |
| 18 | Live titles and actions, and actions on Apple | [L/M] | P1-2, P1-1 |  | D10, 17 |  |
| 19 | Signals in the `dsl`, and button roles | [L/M] | P1-5, P1-6, P2-16, P3-45, P3-20 | #224 | 6, 17 | Without #224's `Disclosure` inside a list until package 20 is in. |
| 20 | Rows of a `LazyColumn` | [L/M] | P1-3, P1-4, P2-52 | #223 | D1, 2 | #223 can't find "the one with the same key" until P1-3 is settled. |
| 21 | Android app lifetime | [L] [D] | P1-12, P2-76 |  | D2, 8 |  |
| 22 | Results from saving and sharing | [L/M] | P1-10, P1-11, P2-81, P2-46 |  | D3, 14 | P2-45's presentation fix comes first. |
| 23 | What is public | [L/M] | P1-9, P2-5, P2-6, P2-7, P2-14, P3-14, P2-44, P3-62 |  | D7, 18 |  |
| 24 | Services: permissions and states | [L/M] | P2-2, P2-3, P2-19, P2-40, P2-82 | #226, #227 | D5 | #226 adds an abstract method, so not later. |
| 25 | Services: names and fakes | [L/M] | P2-4, P2-8, P2-9, P2-10, P2-11, P2-12, P2-13, P3-46, P3-12, P2-18, P2-17 |  | D5, 22, 24 | Large but mechanical; split by module if the diff is too long. |
| 26 | Motion | [M] [D] | P1-13 |  | D9, 12 | Measure first. |
| 27 | Screen reader and display | [L/M] | P2-15 | #222, #229 | 23 | P2-15's light and dark colours and #229 both need the host's display settings. |
| 28 | Stored files | [L] | P2-29, P2-30, P2-31, P2-42, P3-58, P3-4 |  |  |  |
| | **D. Proof and release** | | | | | |
| 29 | What the self-tests leave out, Linux | [L] | P1-32, P1-33, P1-34, P2-63, P2-66, P2-68, P2-74, P2-77, P2-78, P2-80, P2-73, P2-75 |  | 1, 6 | Two PRs: P1-32 to P1-34 first, before RC1; the rest may follow. |
| 30 | What the self-tests leave out, Apple | [M] | P2-64, P2-65, P2-70, P2-71 |  |  | With the Apple halves of P1-32, P2-68, P2-69, P2-73 and P2-75. |
| 31 | Guides and Scaladoc | [L] | P2-84, P2-85, P2-86, P2-87, P2-88, P2-89, P2-91, P2-92, P2-93, P2-94, P2-95, P2-97, P3-3, P3-79 |  | 17-28 | Last but one: the API packages change what these say. |
| 32 | Rehearse RC1 | [L/M] | P3-70, P3-87, P3-88, P3-73 |  | all above | Break one method on purpose and see `compatibility` fail. Then the checks by hand of 07. |
| | **E. After RC1** | | | | | |
| 33 | Pictures and lists | [L/M] | P2-55, P2-56, P3-51, P3-61, P2-57, P2-58, P3-60 |  |  | Measure before and after. |

**Cleanup after RC1, as several small PRs:** the 61 P3s in no package above: P3-11, P3-13, P3-15, P3-16, P3-17, P3-18, P3-19, P3-21, P3-22, P3-23, P3-24, P3-25, P3-26, P3-27, P3-28, P3-29, P3-30, P3-31, P3-32, P3-33, P3-34, P3-35, P3-36, P3-37, P3-38, P3-39, P3-40, P3-41, P3-42, P3-43, P3-44, P3-47, P3-48, P3-49, P3-50, P3-52, P3-53, P3-55, P3-56, P3-57, P3-59, P3-63, P3-66, P3-67, P3-68, P3-69, P3-71, P3-72, P3-74, P3-75, P3-76, P3-77, P3-78, P3-80, P3-81, P3-82, P3-83, P3-84, P3-86, P3-89, P3-90. The duplication in the shims and
the build is most of it. None changes the app-facing API.

**What blocks what:**

- Package 1 before every Android package, or their self-tests prove nothing.
- Package 12 before every check by hand on the iPhone, so before 16 and 26 can be finished.
- Package 17 before 18, 19 and the Android half of #228: they change the same types.
- Package 20 before #223 and before a `Disclosure` is used in a list (#224).
- Package 8 before 21: an app that outlives its Activity needs its old pages released.
- Package 32 is last, and then the checks by hand of 07.

**The nine new issues** (shapes from A-35 in 03):

| Issue | Package | Shape, and what to watch |
|---|---|---|
| #222 announce | 27 | `ScreenReader.announce(text, interrupt)` and `.liveRegion` on a `Label`; `TestScreen.announced` |
| #223 reader focus | 20 | `.readerFocused(signal)(onChange)`. Depends on D1. GTK has no reader focus of its own: say so |
| #224 expanded | 19 | `.expanded`, `.selected`, and `Disclosure(title, open)(onChange)(content)`; the issue's version lacks `onChange` |
| #225 tab height | 15 | No API. A Mac fix and a gallery check |
| #226 no screenshots | 24 | `ScreenPrivacy.blockCapture` with its own `captureAvailability`. An abstract method, so before RC1 |
| #227 screen on | 24 | `trait ScreenAwake` in the services, with a fake; not a global object |
| #228 private typing | 17, and 13 for iOS | `TextInput(learns = …)`. Adds a field, so it goes with P1-8 |
| #229 text size | 27 | `Display.textScale: Signal[Double]`, set by the host; not on `Device`, which is a case class |
| #230 8 MB stacks | 13 | No API. Set before `ScalaNativeInit()`; whether `AppleApp` is early enough on the Mac is to be checked |

## 10. Decisions for the owner

**D1. May a `LazyColumn` row be given to another item? (P1-3)**

(a) Build the row's content again when its key changes. Scrolling costs more. (b) Keep the reuse and say so in both documents; apps must put everything in signals.

*Recommended:* (a), if the fling over 10 000 rows still keeps every frame under 32 ms, and (b) if not. It is what the Scaladoc already promises. A slow row can be seen and made faster in 1.x; a wrong row is silent, and going from (b) to (a) later would change apps.

**D2. How long does an Android app live? (P1-12)**

(a) Call `createApp` once per process and put the app on each new Activity. (b) Keep it per Activity, add `configChanges` to the templates, and write a guide about where state must live.

*Recommended:* (a), after package 8. It fixes the lost state and the lost photo together, and the life of the `Owner` given to `createApp` can't change after RC1. With (b), every app has to get it right by itself. To watch: services made with the Activity as their context would hold it.

**D3. How do saving and sharing report a failure? (P1-10, P1-11)**

(a) `Documents.save` answers `Saved`, `Cancelled` or `Failed(reason)`, and `Share.file` gets a callback. (b) Leave the signatures and send failures to `ErrorSink`.

*Recommended:* (a). Only the app can tell its user that the export was lost, and the callback also says when the original may be deleted.

**D4. How can the public types grow in 1.x? (P1-8, P1-7)**

(a) Final classes with `with…` methods for the nine types, and `Icon.platform` made by steps. (b) Leave them as case classes, and keep new fields for 2.0.

*Recommended:* (a). #228 and Windows in 1.1.0 already need it. Apps lose `copy` and pattern matching on these types.

**D5. How much renaming before RC1? (P2-1 to P2-14, P3-46)**

(a) All of it. (b) Only what changes meaning: P2-2, P2-3 and P2-1. (c) None.

*Recommended:* (a). Each is small, moving-to-1.0 already asks apps to change, and the next chance is 2.0. If time is short, (b).

**D6. Does the iOS scene code move into Thicket's Swift library? (P2-20, P0-4)**

(a) Move it, leaving the host about 25 lines. (b) Keep it in `Host.swift`, as the log of 2026-12-31 says.

*Recommended:* (a), once the Mac shows that a scene delegate in a static library is found. Otherwise P0-4, #230 and every later fix reach only the apps that copy the file again. If it isn't found, (b).

**D7. Does the promise cover platform contracts? (P2-7)**

(a) Move the location and motion providers to an `spi` package, say that the GTK view type follows its binding, and say that apps may not implement the service traits. (b) Promise all of it.

*Recommended:* (a). With (b), no service could gain a method in 1.x. Tests have the fakes, so apps lose little.

**D8. Is Android 8 really the oldest version? (P1-22, P2-98, P2-96)**

(a) Keep `minSdk` 26 and run both self-tests once on an API 26 emulator before RC1. (b) Raise `minSdk` to what is tested.

*Recommended:* (a). The three known faults are small, and raising it later is easier than lowering it. It needs your permission to install the emulator image.

**D9. Should the iPhone's `Attitude` follow Android's signs? (P1-13)**

(a) Convert on iOS, and say that yaw's zero differs. (b) Document two conventions.

*Recommended:* (a), after steps M-03 and M-06 on both phones. One type should mean one thing, and the shared Scaladoc already promises Android's.

**D10. Does RC1 wait for toolbar actions on Apple? (P1-1)**

(a) Wait. (b) Ship RC1 without them and document it.

*Recommended:* (a). docs/12 says it works, `TestScreen` agrees, and an app's "Save" can't be reached. The type change in P1-2 must be in RC1 anyway.

## 11. Counts by report

Findings as each report numbered them, at the severity each has here. A merged item counts once for every ID in it.

| Report | P0 | P1 | P2 | P3 | Total |
|---|---|---|---|---|---|
| 01 functional (F) | 2 | 11 | 21 | 13 | 47 |
| 02 simplicity (S) | 0 | 2 | 2 | 32 | 36 |
| 03 design and API (A) | 0 | 9 | 19 | 6 | 34 |
| 04 performance (P) | 2 | 2 | 16 | 14 | 34 |
| 05 tests (T) | 0 | 6 | 23 | 6 | 35 |
| 06 docs (D) | 0 | 1 | 15 | 19 | 35 |
| 07 test plan (U) | 0 | 5 | 0 | 0 | 5 |
| 08 Apple (R) | 1 | 2 | 7 | 4 | 14 |
| 09 GTK and Android (G) | 2 | 9 | 13 | 3 | 27 |
| **All** | 7 | 47 | 116 | 97 | **267** |

P2 by area: the app-facing API 20, core and signals 8, services, storage and network 18, renderers 16, tests 21, documentation and examples 15.
