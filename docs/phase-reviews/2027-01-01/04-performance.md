# Performance and leaks — review before 1.0.0-RC1

At `38a0202`. Read only: nothing was built, run or measured. `confirmed` means traced through the code. Sizes and
times are estimates unless they cite a measurement already in the repository.

Paths: `core` = `modules/core/shared/src/main/scala/thicket`; `gtk` = `modules/renderer-gtk/src/main/scala/thicket/renderer/gtk`;
`android` = `modules/renderer-android/src/main/scala/thicket/renderer/android`; `shim` = `modules/renderer-apple/shim/Sources`.

Budgets named below: N-01 cold start (300 ms Linux, 500 ms phones), N-02 no frame over 32 ms with 10 000 rows, N-04 60 MB.

| Severity | Count |
|---|---|
| P0 | 1 |
| P1 | 2 |
| P2 | 15 |
| P3 | 16 |

## P0

**P-1 · P0 · confirmed (the stale handle); the crash itself not run · `core/renderer/spi/Reconciler.scala:603` (`mountEntry`, `() => at`)** ·
A region gives each entry's content a fixed anchor: the handle that preceded it when it was mounted. Content with no widget of its
own (a `Show`, `ForEach` or `Fragment` directly inside a `Show` or `ForEach`) uses that anchor again each time it changes, and by then
the widget may have been destroyed. `RegionEntry.after` is updated on a reorder, but the closure does not read it.
- *Happens with:* `Column()(Show(a)(Label("x")), Show(b)(Show(c)(Label("y"))))`: `a` on, `b` on, `a` off, `c` on. Also
  `ForEach(xs)(x => Show(..)(..))`: hide the first row's content, then show the second's. Both call
  `insertAfter(parent, y, Some(destroyed))`.
- *Effect:* GTK passes a freed pointer to `gtk_box_insert_child_after`; the Apple shim does `takeUnretainedValue` on a freed view.
  Android gets `indexOfChild` = -1 and puts the widget first. Without any destroy, the order is still wrong on every platform: if `a` is
  turned on *after* `b`, `y` goes before `x`.
- *Fix:* read the anchor when it is used: a region entry's anchor should be the `lastHandle` of the nearest entry before it, else the
  region's own `anchor()`, as `precedingAnchor` does for static children. Updating `after` is not enough: an earlier sibling's content can
  change without this region running. Tests: both cases above in `StructuralSpec`, which has adjacent `Show`s only one level deep; and
  have `TestRenderer` throw on an anchor that is not a child of the parent.

## P1

**P-2 · P1 · leak confirmed, address reuse suspected · `gtk/GtkRenderer.scala:1721` (`setterParent(view) = whole`)** · The key is the
inner `GtkListView`, which is not a handle, so `destroy(whole)`, which sweeps the tables by `whole`, never removes it. Each `LazyColumn`
mounted leaves one entry with two dangling pointers.
- *Happens with:* any screen with a list, opened and closed. If a later widget is allocated at the old list view's address, its
  `destroy` (:1505) finds the entry, calls `gtk_scrolled_window_set_child` on a freed `GtkOverlay`, and does not unparent the widget: a
  use after free, and a widget that stays on screen. The value is an overlay, so that call would be wrong even while it is alive.
- *Fix:* in `destroy`, `setterParent.filterInPlace((_, p) => p != handle)` for a list, or keep the list view in a table keyed by `whole`.
  To settle the reuse: mount and unmount lists and mixed widgets in a loop under `G_DEBUG=fatal-criticals`, and check the table's size.

**P-3 · P1 · confirmed · `android/ThicketActivity.scala:274-279` (`onDestroy`)** · `rootOwner.dispose()` stops the effects, but no
page in `livePages` has its `mounted.dispose()` called, so `renderer.destroy` never runs for what is on screen.
- *Happens with:* every rotation, theme change or Back that destroys the Activity.
- *Effect:* `AndroidPlatformView.release`, documented as "called just before the view is removed, for what the view does not own itself
  (a camera session, a listener)", is never called: an app's map, player or sensor view leaks a listener, and the Activity with it, per
  rotation. An open `Alert` or `Sheet` is a `WindowLeaked`, and the static `AndroidRenderer.dateDialog` (:1407) can keep the old
  Activity. Thicket's own camera preview escapes only because its `TextureView` loses its surface when detached.
- *Fix:* dispose each `mounted` and its owner, newest first, before `rootOwner.dispose()`. Self-test: recreate the Activity with a
  `Platform` view and an alert up; `release` called once, no leaked window in logcat.

## P2

**P-4 · P2 · confirmed · `android/*` (no call to `RowSource.discard`)** · Android is the one renderer that never discards rows, though
`docs/12-component-status.md` says it does (P2-8 of 2026-10-20, closed for GTK and UIKit only). `ListView` drops surplus scrap views
itself; their `Row`, `Owner`, effects and views stay in `VirtualRows.rows` until the list unmounts.
*Happens with:* scrolling between short and tall rows, resizing, repeated `notifyDataSetChanged` in a list that stays mounted for hours.
Threatens N-04; each leaked row also keeps its effects running. *Fix:* `setRecyclerListener` plus a sweep of rows with no parent, or
discard when `rows.size` exceeds a bound; a self-test that the count stays bounded.

**P-5 · P2 · confirmed · `gtk/Pictures.scala:51,120` · `android/Pictures.scala:81-92` · `shim/Shim+UIKit.swift:2381`** · Pictures are
decoded at their full size, whatever size they are shown at. Android only halves until the longer side is within twice the
screen's: a 4000 x 3000 photo is not reduced on a 1080 x 2400 phone, so 48 MB. *Happens with:* two 12 MP photos on screen, which alone exceed
N-04's 60 MB; a list showing five is about 240 MB, and an out-of-memory kill on a small phone. *Fix:* decode to the view's size
(`inSampleSize` from the view, `preparingThumbnail(of:)`, `gdk_pixbuf_new_from_*_at_scale`), decoding again if the view grows a lot.

**P-6 · P2 · confirmed · `gtk/Pictures.scala:59-68` · `android/Pictures.scala:44-46` · `shim/Shim+Common.swift:69-75`** · A decode that
is no longer wanted still runs: the turn is checked only after decoding. The queue is first in, first out, with two threads.
*Happens with:* a fling past about 20 large photos: the visible rows wait for every one passed (roughly 50-150 ms each), and each
waiting job holds its bytes. *Fix:* check the turn before decoding too (a thread-safe map or a cancelled flag per job); cancel in `forget`/`destroy`.

**P-7 · P2 · confirmed · `gtk/GtkRenderer.scala:1242-1257`, called at 1279, 1315, 1339, 1514** · `placeGridCells` walks the whole grid,
with four foreign calls a cell, on every insert, move, removal and destroy, so mounting or unmounting n cells is O(n²). P2-14 was fixed only on Apple.
*Starts to matter* near 500 cells; 1 000 cells is about 2 million calls for a mount and as many for an unmount, over N-02 several times.
*Fix:* place from the changed cell on, and have the reconciler dispose children last to first (`Reconciler.scala:371, 571`, `FragmentSlot`),
which makes teardown linear here and in P-8.

**P-8 · P2 · confirmed · `android/AndroidRenderer.scala:1199, 1221`** · The same on Android for removals: `applyGridSpacing(from = index)` sets the layout
params of every later cell, and teardown goes front to back: n²/2. *Starts to matter* near 500 cells. Appends are fine. *Fix:* P-7's reverse disposal.

**P-9 · P2 · confirmed · `shim/Shim+UIKit.swift:1195-1207` · `shim/Shim+AppKit.swift:833-893`** · An insert or move that is not an append
rebuilds every constraint of the grid at once; `remove` already defers that to one rebuild.
*Happens with:* `Grid()(ForEach(photos)(..), addTile)` when the photos arrive after the mount, or any sort: n rebuilds. By the repository's own
measurement of the old quadratic path (3.9 s for 1 000 cells), about 0.2 s at 200 cells and 1 s at 500. *Fix:* set `stale`, take down
once and rebuild in `updateConstraints`, as `remove` does.

**P-10 · P2 · provider count confirmed, cost suspected · `gtk/GtkRenderer.scala:142-178` (`applyCss`)** · P2-1's leak is fixed, but there is
still one display-wide CSS provider per themed widget. Adding, loading or removing one invalidates styles for the display, and a style lookup
goes through all of them. *Happens with:* a `Provide(theme)` over a screen with some 300 labels and buttons, or a theme switch.
*Fix:* one provider and class per distinct declaration, counted; themed widgets usually share two or three. *Settles it:* time a mount of 300 and 1 000
tinted labels.

**P-11 · P2 · confirmed · `gtk/GtkRenderer.scala:1566, 1594, 1618`** · `presentAlert` unrefs neither the `GtkAlertDialog` nor the
`GCancellable`, both of which it owns. One of each leaks per alert shown. Small, but never returned. *Fix:* unref the dialog after
`gtk_alert_dialog_choose` (it holds its own reference while up), and the cancellable when its entry leaves `alertCancel`.

**P-12 · P2 · confirmed · `core/signals/Core.scala:163-167` (`relink`)** · When dependencies change, every old one is looked up with
`ArrayBuffer.contains`: O(old x new). *Happens with:* one computed or effect that reads a `Var` per row ("3 of 5 000 done") when a row
is added or removed. *Starts to matter* near 2 000 dependencies; at 5 000, 12-25 million comparisons, 25-50 ms, over N-02. *Fix:* an identity
set for `fresh` above some 32 entries.

**P-13 · P2 · confirmed · `modules/services-apple/shim/device/Sources/DeviceShim.swift` (`notificationStatus`) ·
`modules/notifications-apple/.../AppleNotifications.scala:65`** · Asking for the notification permission blocks the calling thread on a semaphore
for up to 5 s, and `Notifications.availability` is to be called from the UI thread. The comment there says the first read after a boot passed 5 s
on 3 of 7 simulator boots. *Happens with:* a settings screen shown soon after the phone starts: frozen UI, then the wrong answer `Denied`. Every
later call is a round trip too. *Fix:* keep the last status, refreshed at start, on foreground and after a request; wait only if there is none, and for far less.

**P-14 · P2 · confirmed · `modules/services-apple/.../share/apple/AppleShare.scala` (`file`)** · The file is copied, and the old copies pruned, on the
calling thread, which must be the main one. Android does it on a worker. *Happens with:* sharing a video or an export: a
visible freeze from about 20 MB, seconds at 500 MB. *Fix:* copy on a worker and show the sheet on return; the "no window" error must then
be checked first. Do it before RC1: afterwards, the sheet showing later than the call is a change of behaviour. [API: behaviour only]

**P-15 · P2 · confirmed · `modules/camera-apple/shim/camera/Sources/CameraShim.swift` (`Answer.write`)** · `jpegData(compressionQuality:)` and the
atomic write run in the picker's delegate call on the main thread: about 100-300 ms for 12 MP, more for 48 MP, just before the dismiss animation.
*Happens with:* every photo taken. *Fix:* encode and write on a background queue, then dismiss and answer on the main one.

**P-16 · P2 · confirmed · `modules/services/.../pickers/PickedFiles.scala` · `AndroidCameraPreview.scala` (`answer`) · `PreviewShim.swift` (`PhotoAnswer`)** ·
Files under `<cache>/picked` and `<cache>/thicket-preview` are never deleted. `pickers.md:25` says "the cache is the system's to clear", which is true on phones but not on Linux. `SharedFiles` prunes its own.
*Happens with:* each pick or photo: 3-10 MB, a video hundreds. On Linux `~/.cache/<app>` only grows. *Fix:* prune at the first pick of a process what is older than,
say, a week, and give that lifetime in `pickers.md` and the camera README before RC1: it is part of what the returned `Path` means. [API: documented lifetime]

**P-17 · P2 · confirmed, cost suspected · `modules/notifications-android/.../AndroidNotifications.scala` (constructor: `checkManifest`, `rearm(app)`)** · Constructing it in
`createApp`, as an app does, re-arms every kept notice on the UI thread, each with a `PendingIntent` and an alarm call to the system server; and again at each rotation.
*Starts to matter* near 100 scheduled notices: about 100-300 ms of N-01's 500. *Fix:* once per process, on a worker.

**P-18 · P2 · confirmed, cost suspected · `shim/Shim+UIKit.swift:1398, 1422, 3060-3064, 3092`** · `WrapView.made` is set by the first wrapping `Row` the app ever creates
and never cleared, so from then on every bind of every row of every list does an extra full `layoutIfNeeded`, rows without a wrapping `Row` included. A row that has one
is laid out early, then again by the table, and `WrapView` changes its height constraint inside that layout, which with `selfSizingInvalidation = .enabledIncludingConstraints` may have the
table measure it once more. It converges (only real changes are written), so no endless loop was found.
*Happens with:* one chip row on any screen, then flinging a list of heavy rows: threatens N-02 on older phones. *Fix:* lay out early only if this row's tree has a `WrapView`
(a flag set on the hosting row by `WrapView.didMoveToSuperview`, or found once per built row). *Settles it:* the 10 000-row fling before and after a wrapping `Row` has been created.

## P3

- **P-19 · P3 · confirmed · `shim/Shim+UIKit.swift:48-49, 2055-2092`** · `pickerOptions` and `pickerSelected` are not removed in `sui_destroy`, though every other table is. Each menu `Picker` leaks its titles; one allocated at an old address and given no selection shows the old one's. *Fix:* two `removeValue` lines.
- **P-20 · P3 · confirmed · `shim/Shim+UIKit.swift:1702-1724`** · `TabHostView.refit` measures every page twice (height, then width, from two identical `systemLayoutSizeFitting` calls) on every `layoutSubviews` and every tab insert. Matters with about five tabs of a few hundred views. *Fix:* one call per page; refit from `layoutSubviews` only when the width or safe area changed.
- **P-21 · P3 · confirmed · `shim/Shim+UIKit.swift` and `Shim+AppKit.swift` (`WrapView`)** · Inserts and removals search the items and deactivate constraints one child at a time, so teardown is O(n²), as the grid's was (0.5 s for 1 000). Matters only with several hundred children. The GTK and Android versions are fine.
- **P-22 · P3 · confirmed · `modules/services-apple/shim/device/Sources/NetworkShim.swift` (`thk_dev_network_start`)** · The first use of `Network.state` waits up to 250 ms on the main thread. Usually a few ms, but it is at start, against N-01. *Fix:* wait 20-50 ms; the update corrects it.
- **P-23 · P3 · confirmed · `gtk/GtkRenderer.scala:744`** · A row's swipe actions become a popover, box and buttons built with every row, though few are opened; the same for any `ContextMenu`. Roughly doubles the widgets of a simple row. *Fix:* build it at the first right click.
- **P-24 · P3 · confirmed · `gtk/Pictures.scala`, `android/Pictures.scala`, `shim/Shim+Common.swift:69`** · Pictures up to 64 KB are decoded on the UI thread at every bind, with no cache: the same avatar in 20 rows is decoded 20 times, and again on scrolling back. 64 KB can also hold a very large flat image. *Fix:* a small cache by source, or the limit on pixels (the header gives them).
- **P-25 · P3 · confirmed · `core/renderer/spi/Reconciler.scala:432-435`** · `setItems` runs the app's `section` for all rows at each change of the list. At 10 000 rows with a date format in it, tens of ms per edit, over N-02. *Fix:* reuse the title of an item that is `eq` to the one before at that place; say in the ScalaDoc that it must be cheap.
- **P-26 · P3 · confirmed · `core/renderer/spi/Reconciler.scala:519`** · `ForEach` allocates a tuple per item at each change, before the fast path that exists to allocate nothing. About 10 000 objects a keystroke for a 10 000-item `ForEach`. *Fix:* compare keys against the items directly.
- **P-27 · P3 · confirmed · `core/signals/Signal.scala:233`** · Each `Effect` allocates an observer set that is always empty. Some 100-200 B for every reactive attribute on screen. *Fix:* one shared empty set.
- **P-28 · P3 · confirmed · `gtk/GtkRenderer.scala:1531-1532`** · `destroy` removes the handle from about 45 tables (about 25 on Android), whatever the widget had. Tens of ms to drop 10 000 widgets. *Fix:* one record per handle; worth it only with other work there.
- **P-29 · P3 · confirmed · `gtk/GtkRenderer.scala:1839-1857`** · `syncModel` allocates a C string for each new row, all empty. 10 000 allocations when a large list arrives. *Fix:* `c""`.
- **P-30 · P3 · confirmed · `gtk/TextAreas.scala`** · Each keystroke copies the whole text twice (read, and compared on the way back). About 10 ms at 1 MB. *Fix:* skip the write-back when the value is the one just reported.
- **P-31 · P3 · confirmed · `modules/services/.../FilePreferences.scala` (`write`)** · The file is rewritten on the calling thread at every set, the same value included. With a slider or a window size bound to a preference, a file write per event. *Fix:* return if unchanged; write once per turn, and at exit.
- **P-32 · P3 · confirmed · `modules/services-android/.../AndroidStorage.scala` (`read`), `AndroidDevice.scala` (`status`), `AndroidOwner.scala` (`Declared.names`)** · One preference read copies the whole map (`getAll`); each permission status reads the package's manifest from the system server, though it cannot change. Matters when asked per row or in an effect. *Fix:* `prefs.getString` with a `ClassCastException` caught; a `lazy val` for the declared names.
- **P-33 · P3 · confirmed · `modules/sqlite-android/.../AndroidSqlite.scala` (`findColumn`, `executeQuery`)** · A getter by label searches the column names for each value: 10 columns x 10 000 rows is half a million name lookups. And a second `executeQuery` on a statement drops the first cursor without closing it, where JDBC closes it: a native window held until the GC. *Fix:* a label map per result set; close `current` first.
- **P-34 · P3 · confirmed · `modules/http-gtk/.../LibcurlBackend.scala`** · Each request opens its own connection (documented): a TCP and TLS handshake each, about 50-200 ms for a list of thumbnails from one host. *Fix, later:* a pool of multi handles, or a shared connection cache. No change to the API.

## Outside my area, seen on the way

- **confirmed · `core/renderer/spi/Reconciler.scala:452-458`** · `VirtualRows.bind` builds rows long after the mount, with `Theme.active` as it is then, not the theme of the `Provide` around the list. `RegionSlot` keeps `declaredTheme` for this reason. Rows of a `LazyColumn` in a `Provide(theme)` lose that theme on roles resolved when they are built. P1 or P2 for whoever owns core.

## Not looked at, and not verified

- Nothing was run: no profile, no heap dump, no sanitizer. P-1's crash, P-2's address reuse and the costs in P-10, P-17 and P-18 want a run.
- AppKit: the sheet window, `PagesSidebar` and menus were only skimmed; likewise UIKit's menus and page stack (`sui_pages_*`).
- The C helpers `thicket_share.c`, `thicket_pasteboard.c` and `thicket_keychain.c`; `sn-gnome`, sttp and the SQLite driver for Scala Native.
- `AppleSecrets`, `AppleStorage`, `AppleLocation`, `IosMotion` and the MaterialSymbols data, beyond their interfaces. `testing` modules, examples, build scripts, generated files.
- Memory and start-up were not measured again; the figures in `docs/` were taken as they stand.
