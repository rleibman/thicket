# 08 — Apple side: correctness (38a0202)

Read by inspection only; nothing was built or run. Paths are under `modules/` unless noted.
`UIKit.swift` / `AppKit.swift` = `renderer-apple/shim/Sources/Shim+….swift`.

## P1

**R-1 · P1 · confirmed (trigger suspected) · `templates/hello-thicket-ios/ios-app/Sources/Host.swift` (`willConnectTo`), `core/.../GcState.scala` (`releaseMainThread`), `renderer-apple/.../AppleApp.scala` (`run`)**
- Every host calls `thicket_*_start()` on each scene connection, and nothing makes a second call safe.
- **Input:** iOS disconnects the scene and connects a new one in the same process (system reclaim, or closing the window on iPad).
- **GC state:** the second `releaseMainThread` takes depth 1→0 and marks the thread Unmanaged while Scala is still running. The entry's own `leave` then takes it to -1. `enter` tests `== 0`, so every later callback runs Unmanaged: a collection from another thread skips the main thread's roots (use after free).
- **UI:** `pageMounts` is not empty, so pages with the same ids are not remounted into the new window.
- **Fix:** make `run` idempotent (on a second call only re-attach the existing page handles to the new root view), and make `releaseMainThread` act once. Test: call the exported start twice and check `GcState.scalaDepth`.

**R-2 · P1 · suspected (a Mac run with an Alert inside an open Sheet settles it) · `AppKit.swift` `sui_present`/`presentAlert` (~2903-2950)**
- Alerts and sheets are both begun on `appWindow()`, never on the sheet already up. AppKit queues a second sheet on a window until the first ends.
- **Input:** `Sheet` with a "Discard?" `Alert` inside (or any alert raised while a sheet is open). The alert does not show, and a sheet that closes only after the answer can never close. UIKit, GTK and Android show it on top.
- A queued sheet also has no `sheetParent`, so `sui_dismiss` (`win.sheetParent?.endSheet`) leaves it queued and it can appear after its widget is destroyed.
- **Fix:** present on the deepest `attachedSheet` of the window; dismiss through the recorded parent.

**R-3 · P1 · suspected (device or simulator: call `capturePhoto` from a sheet button that also closes the sheet) · `camera-apple/shim/camera/Sources/CameraShim.swift` `thk_cam_capture`, `services-apple/shim/pickers/Sources/PickersShim.swift` `present`**
- `current` is cleared only by the picker's own callbacks, and the camera returns 1 whether or not UIKit presented it.
- **Input A:** close a sheet (or alert) and open the camera in one handler. `presenter()` returns the controller being dismissed, UIKit drops the presentation, no delegate runs.
- **Input B:** the app closes the sheet a camera or picker was opened from. The picker goes without a callback.
- **Effect:** `current` stays set (and `AppleCamera.waiting`), so every later capture or pick answers `None` until the app is killed.
- **Fix:** give the camera the pickers' `show` wait; in both, clear `current` with an empty answer when the presented controller has gone (check `presentingViewController == nil` in the present completion and before refusing).

## P2

**R-4 · P2 · suspected (same test as R-3) · `UIKit.swift` `sui_dismiss` (~3489)**
- `nav.dismiss` on a sheet that has presented something (its own alert, a share sheet, a picker) dismisses only that child, not the sheet. The renderer then destroys the widget, and the sheet stays on screen.
- **Input:** a timer or response sets both the alert's and the sheet's flags false, or the sheet's alone.
- **Fix:** `nav.presentingViewController?.dismiss(...)`.

**R-5 · P2 · suspected · `services-apple/src/main/resources/scala-native/thicket_share.c` `topController`/`present`**
- No `isBeingDismissed` or transition check, which the picker code records UIKit needs (#125).
- **Input:** `share.text` from an alert action, or right after closing a sheet. Nothing appears, and no `IllegalStateException` is thrown because `present` returned 1.
- **Fix:** skip controllers being dismissed and present after the transition.

**R-6 · P2 · suspected (pick "Save Image" on a device) · `services-apple/.../share/apple/AppleShare.scala:28-41`**
- Sharing an image file offers "Save Image", which needs `NSPhotoLibraryAddUsageDescription`; iOS ends an app without it. The key appears nowhere in the repository, and the scaladoc says "No grant is needed".
- **Fix:** name the key in the scaladoc, `site/_docs/publish/iphone.md` and the gallery's usage strings, or exclude `UIActivityTypeSaveToCameraRoll` when it is absent.

**R-7 · P2 · confirmed · `UIKit.swift:48-49`, `sui_destroy` (~2055)**
- `pickerOptions` and `pickerSelected` are never removed.
- **Input:** any unmounted `Picker` (rows, `Show`, navigation) leaks its titles. A new button at a reused address inherits the old selection, which `Prop.Options` reads as `keep`; with no later `Selected` it shows the dead picker's choice.
- **Fix:** remove both in `sui_destroy`.

**R-8 · P2 · confirmed mechanism, visual effect suspected · `renderer-apple/.../AppleApp.scala` `showPages`, `UIKit.swift` `applyDesired`**
- "Only after the platform has let go of them" is false on UIKit: `sui_pages_commit` starts an animated pop, returns, and Scala at once destroys the popped page's views.
- **Input:** `Nav` back from code. The page slides away blank.
- **Fix:** dispose removed pages from the transition's completion.

**R-9 · P2 · suspected (a 6-tab `TabView` on an iPhone) · `UIKit.swift` `TabHostView` (~1596-1720)**
- With more than five tabs `UITabBarController` adds "More". Choosing a tab from its list calls no `didSelect`, and choosing More reports nothing (`selected` is -1).
- **Effect:** `OnSelect` never fires for the overflow tabs, and `AppleTabs.settle` does not know which one the user is on.
- **Fix:** observe `moreNavigationController`, or document and enforce the limit (app-facing behaviour, so before RC1).

## P3

**R-10 · P3 · suspected · `UIKit.swift` `RowCell.layOutEarly` (~3060)** · It lays the cell out at its current height (44) before the table has measured it. A row with required heights over 44 (a `RadioGroup`: `RadioRow` has a required `>= 44` each) then logs unsatisfiable constraints, and UIKit may drop one for good. Only once the app has any wrapping `Row`. Fix: pin the row's `contentView.bottomAnchor` at priority 999.

**R-11 · P3 · confirmed · `renderer-apple/shim/Sources/Shim+Common.swift` `decodePicture`** · A large picture that fails to decode "leaves what was there": in a recycled row that is another item's picture, kept; even a good one shows the previous item's until decoded. Fix: clear the view when the source changes.

**R-12 · P3 · confirmed · `AppleApp.resourcePath` → `sui_resource_path` → `scratch`** · The scratch buffer is unsynchronised and main-thread only by its own comment; the scaladoc invites reading files, typically on a worker. A concurrent main-thread read-back or `sui_screens` can overwrite it, or free it on growth. Fix: say "main thread" or give this call its own buffer.

**R-13 · P3 · confirmed · `http-apple/.../URLSessionBackend.scala` `exchange`, `HttpShim.swift` `thk_http_send`** · Headers cross as one `\n`-joined string, so a value containing a newline becomes a second header (untrusted data in a header value). Fix: reject CR/LF in names and values.

**R-14 · P3 · confirmed · `sui_pin_width`, both shims** · `sui_destroy` does not clear `widthPins`/`heldFills`; unpinning a reused address re-activates a constraint between views that may no longer share an ancestor (an Objective-C exception). Test-only entry point.

## Not looked at

- `testing/AppleInspect.scala`, the FitHarness tests, `Idn2.swift`, `AppleIcons.scala`, build-shim scripts, `examples/ios-host/tapper`.
- Most inspection-only `sui_*` read-backs; the AppKit shim's control construction, Grid, ZStack, padding and scroller layout; UIKit `GridView`.
- Signatures: the callback typedefs, `TextInput` array lengths and the services' callback types were checked by eye; `Abi.scala` was not compared function by function with the Swift (the consistency specs do that).
- The cross-platform `AppLock` logic; `DeviceShim` location accuracy; anything needing Xcode. Layout and constraint behaviour of `WrapView` and the AppKit `snug` constraint were read and no fault found, but not measured.
