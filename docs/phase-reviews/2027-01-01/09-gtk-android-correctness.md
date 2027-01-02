# Review 09: correctness of the GTK and Android side (2027-01-01, at 38a0202)

Read-only review. Nothing was built or run, apart from listing D8's backports and `javap` on `android.jar`.
`confirmed` means traced in the code (a platform's documented behaviour is named where the finding rests on it).
`suspected` says what would settle it.

Paths: `gtk/` = `modules/renderer-gtk/src/main/scala/thicket/renderer/gtk/`,
`android/` = `modules/renderer-android/src/main/scala/thicket/renderer/android/`.

## P0

**G-1 · P0 · confirmed · modules/sqlite-android/src/main/scala/thicket/sqlite/android/AndroidSqlite.scala:67**
`openOrCreateDatabase(path, null)` gets Android's `DefaultDatabaseErrorHandler`, which **deletes the database file** when SQLite reports it corrupt or "not a database".
Input: a damaged file, a partly restored copy, or a non-database (or encrypted) file at that path. The user's data is silently replaced by an empty database; xerial and the Native driver throw.
Fix: pass a `DatabaseErrorHandler` that deletes nothing and let the `SQLException` reach the caller.

**G-2 · P0 · confirmed (path traced; the crash needs the allocator to reuse an address) · gtk/GtkRenderer.scala:1721**
`createVirtualList` records `setterParent(view) = whole`. `view` is not a handle, so `destroy(whole)` removes only entries keyed by `whole`: the entry keyed by `view` outlives the list.
A later widget allocated at `view`'s address takes the `setterParent` branch of `destroy`: `gtk_scrolled_window_set_child` on the freed `whole`, and the new widget is never unparented. A new Scroll at `whole`'s address gets the freed `view` from `scrollChildOf`.
Input: mount and unmount a LazyColumn, then keep building widgets.
Fix: in `destroy`, also drop `setterParent` entries whose value is `handle`. Check with `tableEntries` before and after unmounting a list.

## P1

**G-3 · P1 · confirmed · gtk/GtkRenderer.scala:177 (cases at 791-798)**
`Tint` and `Fill` each call `gtk_css_provider_load_from_string` on the widget's one provider, which clears what was loaded before (GTK's documentation). The last one wins.
Input: any theme with an Accent colour (`examples/counter-gtk`). `Button` sends `Fill` then `Tint(OnAccent)`, so the brand background is lost and the on-accent text colour lands on the platform's button, often unreadable. `cssParseErrors` can't see it.
Fix: keep the declarations per handle and load them together. Add a check that a themed button's sheet has both.

**G-4 · P1 · confirmed · android/AndroidTabs.scala:232,253; gtk/GtkTabs.scala:203**
Unmounting a TabView disposes its tabs one at a time (`WidgetSlot.dispose` does children first). Each removal of the shown or an earlier tab reports through `onSelect`.
Input: tabs A, B, C with `selected = 2`; pop the screen or flip the `Show` around it. `onSelect` fires with 1, then 0, and an app-level `selected` Var ends at 0.
Fix: drop the TabView's `onSelect` before its children go (a renderer can't tell teardown from removal, so either the reconciler says so, or `onSelect` only reports removals while the view stays mounted). Check the Apple renderer too.

**G-5 · P1 · confirmed · android/ThicketActivity.scala:53,274; templates/hello-thicket-android/android/app/src/main/AndroidManifest.xml · [API]**
Any recreation (rotation, dark mode, font size, locale) calls `createApp` again. No manifest declares `configChanges`, nothing retains the model, and no guide says to. The template's counter is a local in `createApp`, and the todo example's `model` is an Activity field: both reset on rotation.
Callbacks in flight (picker, camera app, permission, owner check) are delivered to the dead screen's Vars, so a photo taken while the camera app rotates the phone is lost.
Fix before 1.0, as it shapes the host's API: build the app once per process (or retain it across configuration changes) and remount it on the new Activity. At the least, handle `configChanges` in the templates and document where state must live.

**G-6 · P1 · confirmed override is missing (crash not run) · modules/location-android/src/main/scala/thicket/location/android/AndroidLocation.scala:63**
The `LocationListener` does not implement `onStatusChanged`. It is a default method only from API 30, and minSdk is 26.
Input: Android 8-10, when a provider's status changes (GPS losing or regaining a fix): `AbstractMethodError`, the app dies. Only API 36 is tested.
Fix: override it with `()`. Settle on an API 26-29 emulator.

**G-7 · P1 · suspected · gtk/GtkRenderer.scala:1161**
A tap on a plain widget is a `GtkGestureClick` that never claims the sequence, so a tappable row inside a tappable card (or a `.link` label in a tappable row) should fire both. Android fires only the inner one.
Settle: a self-test that clicks the inner of two nested tappables and counts both. Fix: `gtk_gesture_set_state(gesture, CLAIMED)` when handling it.

## P2

**G-8 · P2 · suspected · gtk/GtkRenderer.scala:1161**
`GtkGestureClick::released` is also emitted when the pointer has left the widget, so press on a row, drag off and release still taps it. `GtkButton` and Android do not.
Settle by hand. Fix: check the x/y with `gtk_widget_contains`.

**G-9 · P2 · confirmed · gtk/GtkRenderer.scala:1566,1594**
Each presented alert leaks its `GtkAlertDialog` and its `GCancellable`: neither is ever unreffed.
Fix: unref both once `choose` has its own references, keeping one on the cancellable until `destroy`.

**G-10 · P2 · confirmed · android/ThicketActivity.scala:274**
`onDestroy` disposes `rootOwner` but no `Mounted`, so the renderer's `destroy`/`dismiss` never run. An open Alert, Sheet or date dialog is a leaked window on rotation, and `AndroidPlatformView.release` is never called for an app's own view.
Fix: dispose each page's `Mounted` in `onDestroy`.

**G-11 · P2 · confirmed (Android 12+ behaviour) · android/ThicketActivity.scala:215**
The back callback is always registered and calls `finish()` at the root. Since Android 12 the system only moves a launcher's root task to the back, so this app loses its state and cold-starts, and there is no back-to-home animation.
Fix: register only while `canGoBack`, unregister otherwise.

**G-12 · P2 · suspected · android/AndroidRenderer.scala:1327**
Nothing ever calls `source.discard` on Android. `ListView` prunes its scrap heap (for example when a filtered list shrinks), and the pruned rows stay in `VirtualRows.rows` with their effects running, so each filter/clear cycle adds more.
Settle: count `rows` over repeated filtering. Fix: keep one's own pool, or discard rows the ListView has detached and no longer holds.

**G-13 · P2 · confirmed (documented Android behaviour) · AndroidSqlite.scala:243,304**
`compileStatement` compiles only the first statement of a string and ignores the rest. A schema script `create table a(...); create table b(...)` creates only `a`, with no error.
Fix: refuse a non-empty tail, or split and run each; add the case to `JdbcConformance`.

**G-14 · P2 · confirmed · AndroidSqlite.scala:289,435**
Anything starting with `with` is run as a query, and Android's cursor is lazy: `execute("WITH x AS (...) DELETE FROM t ...")` returns true and deletes nothing.
Fix: look at the verb after the CTEs, or step the cursor once inside `execute`.

**G-15 · P2 · confirmed · modules/http-gtk/src/main/scala/thicket/http/gtk/LibcurlBackend.scala:99**
No protocol restriction on libcurl. A `file:` (or `dict:`, `gopher:`) URI, from the caller or from a server's `Location` followed by sttp's `FollowRedirectsBackend`, is handed to curl, which will read local files.
Fix: `CURLOPT_PROTOCOLS_STR = "http,https"`.

**G-16 · P2 · confirmed · modules/camera-android/src/main/scala/thicket/camera/preview/android/AndroidCameraPreview.scala:150**
`capturing = Some(wanted)` is set before `createCaptureRequest`/`request.set`, outside the `Try`. If the camera has just disconnected, that throws, `onResult` is never called and every later capture answers nothing until a restart of the preview.
Fix: put the whole request inside the `Try`.

**G-17 · P2 · suspected · AndroidCameraPreview.scala:274,355**
Camera2 callbacks call `createCaptureSession`, `createCaptureRequest` and `setRepeatingRequest` on the main looper with no catch. A `CameraAccessException` there (camera taken mid-open) kills the app.
Fix: wrap them and `stop` with the reason.

**G-18 · P2 · confirmed · android/AndroidRenderer.scala:426**
`Fill` is `setBackgroundColor`, which replaces a Button's drawable: a themed button is a flat rectangle with no ripple, and (with `Tint` fixing the text colour) looks the same disabled as enabled. The todo example shows it.
Fix: `setBackgroundTintList` with a disabled state, and a state list for the text colour.

**G-19 · P2 · confirmed · modules/core/shared/src/main/scala/thicket/renderer/spi/Reconciler.scala:202 (found through Android's menus)**
A swipe action chosen from a row's menu is looked up on `item.now`. Android's `PopupMenu` stays open when the list changes and the row is rebound, so "Delete" then deletes whatever item the recycled row shows now. The title check does not help: every row has the same titles.
Fix: capture the item (or its key) when the menu is opened, and do nothing if the row's key differs.

**G-20 · P2 · confirmed · modules/services-android/src/main/scala/thicket/share/android/AndroidShare.scala:189 · [API]**
`Share.file` swallows every failure inside a `Try` on a thread: a missing file or full disk shows no sheet and the app never hears. `file(path, mimeType): Unit` can't report it after 1.0.
Fix: add a result callback now, or at least report to `ErrorSink`.

**G-21 · P2 · suspected · gtk/GtkRenderer.scala:401**
`gtk_editable_set_text` leaves the caret at 0. An app that writes back a transformed value (upper case, digits only) may see the caret jump to the start, where Android puts it at the end. `GtkText`'s typing path may restore it.
Settle: type into a field whose `onChange` upper-cases. Fix: save and restore the position.

## P3

**G-22 · P3 · suspected · gtk/GtkRenderer.scala:1533**
A plain `GtkWindow` has no Escape binding, though the comment says Escape arrives as `close-request`; a Sheet may only close by its title-bar button. Settle with a key press; add a shortcut.

**G-23 · P3 · confirmed · android/AndroidRenderer.scala:921**
The `DatePickerDialog` is not dismissed when its field is destroyed (a navigation under it), so it stays over the next screen.

**G-24 · P3 · confirmed · modules/services/shared/src/main/scala/thicket/pickers/PickedFiles.scala; AndroidCameraPreview.scala:438**
`picked/` and `thicket-preview/` are never pruned (`SharedFiles` is): full-size copies of the user's photos and documents pile up in the cache, and on GTK nothing ever clears it.

**G-25 · P3 · confirmed · AndroidShare.scala:149**
`ThicketFileProvider.reads`, a self-test hook, grows for the life of the process in shipped apps, one entry per query or open.

**G-26 · P3 · confirmed · tools/sbt-thicket/src/main/scala/thicket/sbt/ThicketAndroidPlugin.scala:98**
`thicketAndroidJars` deletes every `*.jar` in `app/libs`, including one the app's author put there. Use a directory of its own, or say so in the README.

**G-27 · P3 · confirmed · examples/todo-android/scala/src/main/scala/example/android/MainActivity.scala:66**
`InputStream.readAllBytes` is API 33 and D8 does not backport it; minSdk is 26, and `NoSuchMethodError` is not the `IOException` caught. The example new users copy crashes at start on Android 8-12. The gallery has the same call.

## Looked at and found sound

Handles and signal-handler release on `destroy`; `GcState` around GTK callbacks (except `WrapLayout`'s trivial `mode`); `WrapLayout`/`WrapView` measure and RTL layout; `RowSwipe` and `RefreshList` state across data changes; the permission queue; the file provider's path checks and manifest export flags; notification `PendingIntent`s; AES-GCM use in `AndroidSecrets`.

## Not looked at

`gtk/testing/GtkInspect.scala`, `android/testing/AndroidInspect.scala`, `IconDrawable.scala`; `UnsupportedJdbc.scala` (generated) and `gen-unsupported.py`; the Apple parts of `sbt-thicket` and most of `ThicketNativeFlags`; the modules' tests; most of the gallery's Android host. No behaviour was observed on a device or desktop.
