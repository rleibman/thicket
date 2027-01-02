# 01. Functional correctness and Scala quality

At 38a0202. Read only: nothing was compiled or run, so `confirmed` means traced through the source.
Paths are relative to `modules/`. `core/` stands for `core/shared/src/main/scala/thicket/`, and `services/` for
`services/shared/src/main/scala/thicket/`.

Format: `ID · severity · confirmed|suspected · file:line · what is wrong · when · fix`

## P0

**F-1 · P0 · confirmed · core/renderer/spi/Reconciler.scala:598-603 (`mountEntry`) · a region nested directly in a region keeps a fixed anchor, which can be a destroyed widget.**
`Slot.build(…, Some(parent), () => at)` captures the preceding handle once, at mount. Every other anchor is computed when
asked for (`precedingAnchor`), and `RegionEntry.after` is updated later but the closure never reads it. So when an entry's
body is itself a `Show`, `Switch`, `ForEach`, or a `Fragment` that starts with one, its later inserts use the old handle.
- **When:** `Column()(Show(a)(Label("A")), Show(c)(Show(b)(Label("B"))))` with a = c = true, b = false. Set `a` to false:
  A is destroyed. Set `b` to true: `insertAfter(parent, B, Some(A))`. The same happens in
  `ForEach(items, key)(i => Show(i.map(_.open))(…))` after the row before it is removed.
- **Effect:** GTK passes the freed pointer to `gtk_box_insert_child_after` (GtkRenderer.scala:1303), and Apple passes it to
  `sui_insert_after` (AppleRenderer.scala:496): use after free. Android's `indexOfChild` answers -1, so the widget jumps
  to the front. If instead a preceding region appears later, the widget lands in the wrong place on every platform.
- **Why no test sees it:** `TestRenderer.insertAfter` (core/testing/TestRenderer.scala:292) turns an unknown `after` into
  index 0. `StructuralSpec` nests regions only through a `Column`.
- **Fix:** compute the entry's anchor when asked: the last handle of the nearest earlier entry in `entries`, else the
  region's own `anchor()`. During a mount pass, when `entries` is not yet updated, use the current `previous`. Make
  `TestRenderer` throw when `after` is not a child of `parent`, and add the two cases above.

## P1

**F-2 · P1 · confirmed · core/renderer/spi/Reconciler.scala:645-669 · a throw in the append path leaves ghost rows.**
The general path has the `finally` that the last review's P1-7 asked for; the append path has none, and `entries` is only
assigned after every new row has mounted.
- **When:** rows 1-3 are shown, `items.set(Seq(1,2,3,4,99))`, and the body throws on 99. Row 4 stays on screen and is in
  no list. The next `items.set(Seq(1,2,3,4))` mounts a second 4. The first is never destroyed, not by `dispose` either.
- Also, in every path, `mountEntry` (596-605) does not dispose `childOwner` when `Slot.build` throws, so the failed row's
  effects stay live until the region's owner goes, and a `Fragment`'s already inserted children stay on screen.
- The existing test (ReconcilerFailureSpec.scala:60) uses a reorder, so it takes only the general path.
- **Fix:** commit `entries` in a `finally`, as below it; in `mountEntry`, dispose the owner and what was built, then rethrow.

**F-3 · P1 · confirmed · core/signals/Signal.scala:242-250 and Core.scala:140-177 · a change made during an effect's first run is lost.**
An effect is linked to what it read only when the run ends, and `relink` then stores each dependency's version *at that
time*. A write between the read and the end neither marks the effect nor shows up as a version difference. On later runs
the edge exists, so the same write does re-run it: the behaviour depends on whether it is the first run. A computed has
the same gap, as does a dependency read for the first time in a later run.
- **When:** `Show(model.loading)(screen)` is mounted while `loading` is true, and building `screen` calls something that
  sets `loading` to false at once (a cache hit). The body stays on screen although the signal is false, until it changes again.
- **Worse through a computed:** if the effect read `c`, computed from `a`, and then sets `a`, `c` is marked Dirty before
  the effect observes it. `markDirty` (81-87) stops at a node that is already Dirty, so every later `a.set` is lost too:
  the effect is stuck until something else happens to read `c`. `Show(model.map(_.loading))(…)` is this case.
- It contradicts `Var.set`'s doc: "Effects that depend on it run before this returns".
- **Fix:** record the version when the source is tracked, and after `relink` mark the node dirty (and schedule an effect)
  if any source has moved on. Do it before 1.0: it changes when app effects run.

**F-4 · P1 · confirmed · core/renderer/spi/Reconciler.scala:452-458 (`VirtualRows.bind`) · a `LazyColumn` inside `Provide` loses the theme.**
Roles become colours when an element is built, and a row is built when the toolkit asks for it, long after `Provide`
returned. `RegionSlot` captures `declaredTheme` for this reason (553, 603); `VirtualRows` does not.
- **When:** `Provide(red)(LazyColumn(…)(i => Button(…)(…)))` on any renderer with virtual rows: rows get the app's theme.
  Rows bound during the mount itself would be themed, so one list can show both. The non-virtual fallback is right,
  and it is what `TestScreen` uses, so an app's tests pass. `ProvideSpec` has no `LazyColumn` case.
- **Fix:** capture `Theme.active` in `VirtualRows` and wrap the build in `Theme.withActive`.

**F-5 · P1 · confirmed · renderer-android/…/ThicketActivity.scala:85 · on Android an exception in posted app code kills the process; on GTK and Apple it is reported.**
`Host.install(f => main.post(() => f()))` has no `ErrorSink.catching`, unlike GTK's `Handles.idle` (`GcState.guarded`)
and Android's own `runOnUiThread` (AndroidRenderer.scala:1396). Everything the ZIO bridge delivers comes this way:
`launchThen`'s `done`, `ErrorPresenter.show`, and any effect re-run by `asSignal`.
- The Android service modules have no barrier either: no file in `services-android`, `camera-android`, `location-android`,
  `motion-android` or `notifications-android` mentions `ErrorSink`. So an app's `onResult` in the pickers, permissions,
  owner check, clipboard and camera, and effects run by a position, a sample or `AndroidNetwork`, can all end the process.
- `ErrorSink`'s doc promises that "every such boundary catches instead and reports here".
- **Fix:** wrap the poster in `ThicketActivity`, `ThicketActivity.tell` and the two result callbacks, and give the
  service modules one shared `post` helper that catches.

**F-6 · P1 · confirmed · services-android/…/share/android/AndroidShare.scala:186-200 · the shared file is copied after the call returns, and a failure is silent.**
`Share.file` says the original "may change or go after the call", and `docs/share.md` says "at once". On Android the copy
is made on a worker thread; on Apple it is made before returning.
- **When:** write a report to a temporary file, `share.file(…)`, delete it. If the delete wins, `shared.put` throws inside
  `Try`, the result is dropped, and no share sheet appears. If the file is rewritten instead, the wrong content is shared.
- **Fix:** open or copy the file before returning, as Apple does, and send any failure to `ErrorSink`.

**F-7 · P1 · confirmed · services/pickers/Pickers.scala:56-65 · a failed save looks the same as a cancelled one · [API]**
`Documents.save` answers `None` for both, so an app cannot say "your file was not saved". Disk full, or a provider that
refuses, loses the user's export in silence: GtkPickers.scala:95, AndroidPickers.scala:100-105 and ApplePickers.scala:86-87,
199 all drop the exception with `Try(…).toOption`. `docs/pickers.md:27` mentions only the cancel.
- The same for `pick` and `open`: a file that could not be copied is left out of the list with no word.
- **Fix, before RC1:** answer an enum (`Saved(name)`, `Cancelled`, `Failed(reason)`). At the least, report to `ErrorSink`.

**F-8 · P1 · confirmed · core/core/Nav.scala:37-59, core/renderer/Values.scala:108-114, 324-369, notifications/…/Notifications.scala:32, location/…/Location.scala:23 · public case classes cannot gain a field in 1.x · [API]**
`Screen`, `Action`, `MenuItem`, `AlertAction`, `SwipeAction`, `TextInput`, `Notice`, `Fix` and `Device` are plain case
classes. A new field changes `apply`, `copy`, `unapply` and the constructor, which docs/14 §14.2 promises not to do and
MiMa will refuse. These are the types most likely to grow: a notification's sound or actions, an icon on an action or a
menu item, a screen's subtitle, a fix's speed.
- I found no entry about it in `docs/decisions.md`.
- **Fix:** for those expected to grow, a private constructor, `apply` with defaults in the companion, and `withX` methods,
  as `Links` and `Refresh` are already built. Later fields are then new `withX` methods or overloads.

**F-9 · P1 · confirmed · core/core/Nav.scala:37-54 · a screen's title and its actions' `enabled` are fixed when it is built · [API]**
`title: String` and `enabled: Boolean`, while every control in the `dsl` takes `| Signal[…]`. `NavHost` builds a `Screen`
once per entry (NavHost.scala:65-71), so nothing can change them afterwards.
- **When:** a Save in the title bar that should be off until the form is valid, or a title that is the name of something
  still loading. The only way is `nav.replace`, which throws away the screen's state.
- The hosts already follow `AppRoot.title` and `actions` as signals, so only these two types stand in the way.
- **Fix, before RC1:** `String | Signal[String]` and `Boolean | Signal[Boolean]`. Changing the types later breaks binaries.

**F-47 · P1 · confirmed · core/renderer/spi/Reconciler.scala:658 · a row appended after an empty last row goes to the front.**
The append path starts from `entries.lastOption.flatMap(_.slot.lastHandle).orElse(anchor())`: if the last entry has no
widget, it skips all the other rows and uses what precedes the whole region.
- **When:** `ForEach(items, key)(i => Show(i.map(_.visible))(…))` shows rows 1 and 2, the last item 3 is hidden, and item 4
  is added: 4 appears above 1. It stays there: the same-keys path moves nothing.
- **Fix:** start from `lastHandle.orElse(anchor())`, the region's own `lastHandle`, which walks back over empty entries.
  (Numbered last because it was added last.)

## P2

**F-10 · P2 · confirmed · core/signals/ThreadGuard.scala, Signal.scala:104, 208, 232 · only `Var.set` checks the thread.**
`Signal.batch` from a worker changes `Runtime.batchDepth`, and its `finally` can flush the UI's pending effects on that
worker, even when the `set` inside it has thrown. `computed.now` on a worker recomputes and relinks the graph. Creating
or disposing an effect or an `Owner` is not checked either.
Fix: check in `batched`, `flush`, `Computed.updateIfNecessary`, effect creation and `Owner.dispose`. `Var.now` can stay free.

**F-11 · P2 · confirmed · core/testing/TestScreen.scala:59-61 · `TestScreen` installs a UI-thread poster but no `ThreadGuard` · [API]**
Code that sets a `Var` straight from a fiber passes its test and throws on every device, which is the mistake the guard
exists for. Fix: install `ThreadGuard.owningThread` and restore the old one in `close`. Later it would break users' tests.
Also, if `content` or the mount throws (66-70), the poster is never put back, and later tests inherit it.

**F-12 · P2 · confirmed · core/signals/Signal.scala:208-224 · a computed whose owner is gone answers differently depending on whether it was read before.**
Never read: `fn` is evaluated, so the value is current. Read once: the cached value is returned for ever, and `apply()`
subscribes to a node that will never change. When: a callback that outlives its screen reads `total.now` and gets an old
total. Fix: evaluate `fn` in both cases (`if disposed then …`). `FailureSpec.scala:107` covers only the first.

**F-13 · P2 · confirmed · core/signals/Core.scala:119-138, 192-202 · an effect disposed during its own run is subscribed again.**
`dispose` unlinks it, then `relink` at the end of the run adds it back to its sources. It never runs, but each source
holds it, and what it captured, for the source's life. When: an effect's first run sets the signal that shows its own
screen, so the region disposes the effect's owner before the run ends. Fix: in `relink`, if `disposed`, do nothing.

**F-14 · P2 · confirmed · core/signals/Core.scala:251-264 · an effect that keeps changing what it reads hangs the app.**
`while pending.nonEmpty` has no limit, so `effect { n.set(n() + 1) }` freezes the UI from its second run, with no message.
Fixing F-3 makes that the first run. Fix: count runs per flush and throw an error that says so past a large number.
A computed that reads itself is also unguarded: it gets its old value, or `()` cast to `A` on the first run.

**F-15 · P2 · confirmed · effect-zio/shared/…/syntax.scala:48-84, core/core/UiThread.scala:30-41 · "no host installed" is silent from ZIO.**
`notInstalled` throws so that "a host that forgets now finds out at the first post". From the bridge the throw happens
inside the handler given to `foldCause`, on a fiber nobody joins. The fiber dies, ZIO by default logs that only at Debug (from memory, not checked), and the
screen stays at `Loading`: what P0-5 of the last review described. Fix: catch in `onUi` and send it to `ErrorSink`.

**F-16 · P2 · confirmed · effect-zio/shared/…/syntax.scala:239-242, UiRuntime.scala:29 · `SubscriptionRef.asSignal` needs a `UiRuntime[Any]` · [API]**
`UiRuntime[R]` is invariant, so an app whose given is `UiRuntime[AppEnv]` cannot call it without a second given.
Fix: `final class UiRuntime[+R]`. `zio.Runtime` is covariant, and `R` appears only in `fork`'s `ZIO[R, …]` parameter.

**F-17 · P2 · confirmed · effect-zio/shared/…/UiRuntime.scala:66-72 · the shutdown hook is never removed.**
The doc tells an Activity to own a runtime and call `shutdown()` in `onDestroy`. The hook still holds the released
runtime and its services, so each rotation adds one for the life of the process. Fix: remove the hook in `release`,
ignoring the `IllegalStateException` thrown while the JVM is shutting down.

**F-18 · P2 · confirmed · services/storage/FilePreferences.scala:54-67 · an unreadable file stops the app at start-up.**
`splitLine` promises "fewer values, not an exception at startup", but `Files.readAllLines(file, UTF_8)` throws
`MalformedInputException` on one bad byte, and `IOException` if the file can't be read. Used on GTK, macOS and iOS.
Fix: decode with replacement, and on `IOException` report and start empty, keeping the old file under another name.

**F-19 · P2 · confirmed · services/storage/FilePreferences.scala:38-49, 69-81 · `put` and `remove` throw on a full disk.**
An `IOException` reaches a click handler after memory has already changed. `Preferences` does not say so, and Android's
never throws. Fix: say in the trait what happens, and make both the same: report to `ErrorSink`, or document the throw.

**F-20 · P2 · confirmed · secrets/android/AndroidSecrets.scala:71, 88-117 (services-android) · Keystore failures escape as other exceptions.**
`crypto` catches only `GeneralSecurityException`. The Android Keystore also throws `java.security.ProviderException`, a
`RuntimeException`, when the keystore service fails or a key cannot be made, and `store.load` can throw `IOException`.
`Secrets` promises `SecretsException`. Fix: catch those two as well.

**F-21 · P2 · confirmed · camera-android/…/AndroidCameraPreview.scala:151-153, 333, 358-360, 375 · camera calls outside `Try` can crash the app.**
`createCaptureRequest`, `getCameraCharacteristics`, `setRepeatingRequest` and `createCaptureSession` throw
`CameraAccessException` or `IllegalStateException` if the camera went away just before, and run on the main looper with
nothing to catch them. In `take`, `capturing` is already set, so if something does catch it, every later capture answers
nothing until the next stop. Fix: put each block in `Try`; on failure `stop(…)`, or `finishCapture()` in `take`.

**F-22 · P2 · confirmed · location/…/Location.scala:124-147 · `Location.current` keeps the GPS on in the background · [API]**
`updates` follows the app's lifecycle and an `Owner`. `current` does neither: with no fix (indoors), it listens until the
app disposes the result, across screens and in the background, and no time limit is offered. Fix: take `(using Owner)`,
and stop in the background, or answer `None` after a stated time.

**F-23 · P2 · confirmed · sqlite-android/…/AndroidSqlite.scala:254-261, 289-291, 434-443 · `execute` guesses wrongly what returns rows.**
- `WITH … INSERT/UPDATE/DELETE` is treated as a query. A cursor runs only when it is read, so `execute` answers true and
  **nothing is written**.
- `PRAGMA journal_mode = WAL` is treated as an update, and Android throws because it returns a row.
Fix: for `WITH`, look for the main verb (or `DatabaseUtils`' result plus a scan at depth 0); send `PRAGMA` and `EXPLAIN`
to the query path and read the first row there.

**F-24 · P2 · confirmed · sqlite-android/…/AndroidSqlite.scala:106-132 · after a failed commit the connection is in no transaction but believes it is.**
If `endTransaction` throws (a deferred foreign key), `beginTransaction` is skipped and `autoCommit` stays false. Later
writes commit one by one, and the caller's `rollback()` throws `IllegalStateException`, which `jdbc` (44-49) does not
translate. Fix: begin again in a `finally`, guard with `db.inTransaction`, and translate `IllegalStateException`.

**F-25 · P2 · confirmed · sqlite-android/…/AndroidSqlite.scala:228-233, 416-420 · running a statement again leaks the cursor before it.**
JDBC closes the current `ResultSet` on re-execution; here `current` is overwritten. A prepared query in a loop keeps one
open cursor, and its window, per pass until the GC. Fix: close `current` first in every `execute*`.

**F-26 · P2 · suspected · sqlite-android/…/AndroidSqlite.scala:67 · a damaged database is deleted without a word.**
`openOrCreateDatabase(path, null)` uses Android's default error handler, which deletes the file on corruption. Native and
the JVM report an error and leave the file. This is from what I know of Android, not from its source; to settle, open a
file of random bytes on the emulator. Fix: pass a `DatabaseErrorHandler` that does not delete, so the error reaches
the caller, and say in `Sqlite`'s doc what each platform does.

**F-27 · P2 · suspected · sqlite/native/…/NativeSqlite.scala:31-35, sqlite/shared/…/Sqlite.scala:74-81 · no busy timeout on Native.**
`dataSource` opens a connection per use, so two fibers can write at once. SQLite then fails immediately with "database is
locked" unless a timeout is set; Android and xerial set one by default. In the 0.0.7 driver jar, only the C bindings
mention "busy". To settle: two connections writing at once in `NativeConformanceSpec`.
Fix: run `PRAGMA busy_timeout = 3000` on each new connection.

**F-28 · P2 · confirmed · services-android/…/clipboard/android/AndroidClipboard.scala:29-46 · holds the Activity, and answers text for an image.**
`context` is used in `get`, so it becomes a field and keeps a closed Activity alive if the clipboard is kept in a
process-wide object. Its siblings keep only the application context. And `coerceToText` turns a copied image into its
`content://` address, or reads the provider on the UI thread, where the contract says `None`.
Fix: use the application context, and `getItemAt(0).getText`.

## P3

**F-29 · P3 · confirmed · core/signals/Core.scala:232-239 · a failing flush hides the error that caused it.** If `batch`'s body
throws and the flush in `finally` throws too, the first is lost. Fix: `addSuppressed`.

**F-30 · P3 · confirmed · core/signals/Owner.scala:94-104 · `scoped` and `root` leak their owner if the body throws.** With `root`
the caller has no reference left to dispose it by. Fix: dispose and rethrow.

**F-31 · P3 · confirmed · core/core/Element.scala:466-476, 646-656 · two docs are on the wrong function.** `Picker`'s is above
`RadioGroup`'s, so `Picker` (531) has none; `Toggle` has two, of which Scaladoc keeps the last. The Toggle one is P3-8 of
the last review, back or never fixed.

**F-32 · P3 · confirmed · core/core/Element.scala:446-464 · `Slider` accepts bounds that `Stepper` refuses.** `min > max`, NaN and
infinity go straight to the toolkit. Fix: the same `require`s. [API] in behaviour: refusing them later would break apps.

**F-33 · P3 · confirmed · core/core/Links.scala:56-64 · `%2F` and `%3F` are decoded before `read` sees the path.** `/recipe/a%2Fb`
arrives as `/recipe/a/b`, and `%3F` starts a query. Ids holding either can't be told apart. Fix: leave those two encoded, and say so.

**F-34 · P3 · confirmed · core/renderer/Values.scala:324-369, core/core/Nav.scala:50-59 · equality ignores the handler.** Two
`MenuItem`s, `AlertAction`s, `SwipeAction`s or `Action`s with one label and different bodies are equal, so a `Var` holding
them ignores the second. The reconciler works around it at Reconciler.scala:200-202. Goes away with F-8's plain classes.

**F-35 · P3 · confirmed · effect-zio/shared/…/syntax.scala:101-107, 144-150, 217-223 · a defect beside a typed failure is dropped.**
`failureOption` wins, so a finalizer that dies after a `fail` is reported nowhere. Fix: also report when `cause.defects` is non-empty.

**F-36 · P3 · confirmed · services/device/PermissionQueue.scala:56-66 · a throw from `ask` strands the requests behind it** until
somebody asks again. Fix: go on to the next one before rethrowing.

**F-37 · P3 · confirmed · services-android/…/pickers/android/AndroidPickers.scala:147-153, and AndroidOwner.scala:58-69 · `pending`
stays set if the start throws anything but `ActivityNotFoundException`.** Every later pick, or owner check, then answers
empty for the life of the process. (The owner check throws on the main looper, so today F-5 ends the process first; once
that is fixed, it answers false from then on.) Fix: clear it on any `NonFatal`.

**F-38 · P3 · confirmed · http-gtk/…/LibcurlBackend.scala:41-42, 76 · nothing refuses the UI thread.** Android throws, Apple prints
a warning (and throws in self-tests), GTK freezes in silence. Fix: one rule for the three, before 1.0.

**F-39 · P3 · confirmed · http-gtk/…/LibcurlBackend.scala:118-121 · a header with an empty value is not sent.** To curl,
`X-Foo: ` means "remove this header"; an empty one is written `X-Foo;`. Fix: use that form when the value is empty.

**F-40 · P3 · suspected · http-gtk/…/LibcurlBackend.scala:118, http-apple/…/URLSessionBackend.scala:88 · a line break in a header value
adds a header.** Values are joined into lines unchecked. To settle: whether sttp or `URLSession` refuses one first.
Fix: refuse CR and LF.

**F-41 · P3 · confirmed · sqlite-android/…/AndroidSqlite.scala:298-460 · the prepared statement lacks `getUpdateCount` and
`getMoreResults`.** The plain statement has both (264-265); here they throw `SQLFeatureNotSupportedException`
(UnsupportedJdbc.scala:167-168), so the usual `execute()` then `getUpdateCount()` fails.

**F-42 · P3 · confirmed · sqlite/jvm and sqlite/native, SqliteDataSource.scala · the two files are identical.** Keep one in `shared`,
or a comment saying why it can't be (the `Wrapper` linking note suggests a reason).

**F-43 · P3 · confirmed · services/pickers/PickedFiles.scala:26-41, AndroidCameraPreview.scala:438-440 · copies are never cleaned up.**
`SharedFiles` prunes after a day; picked files and preview photos stay until the app deletes them, and no system empties
`~/.cache` on Linux. Fix: prune, or say plainly in `Photos`, `Documents` and `CameraPreview` that the app must delete them.

**F-44 · P3 · confirmed · motion/…/Motion.scala:31-33 · `Attitude`'s doc is not true on iOS.** It says yaw is zero facing north; on iOS
it is zero wherever updates began (IosMotion.scala:32-33). Fix: say so on the shared type, where an app reads it.

**F-45 · P3 · confirmed · services/…/testing, MemoryClipboard.scala:28, Fakes.scala:53-60, FakePickers.scala:32-35, FakeCamera.scala:30 ·
the fakes answer inside the call, the real ones later.** Code that depends on the order passes its test and fails on a
device. Fix: answer through `UiThread.run` when one is installed. [API] in behaviour.

**F-46 · P3 · confirmed · services-android/…/storage/android/AndroidStorage.scala:61-63 · every read copies all the preferences**
(`getAll`). Fix: `getString` in a `try` for `ClassCastException`.

## Not looked at

- **The renderers' own code**, except the lines cited and what they call: `renderer-gtk`, `renderer-apple`, `renderer-android`.
- **Swift and C:** the shims, `thicket_curl.c`, `thicket_share.c`, `thicket_pasteboard.c`, and whether their callbacks
  arrive on the thread the Scala side expects.
- **Scala Native GC states** around foreign calls (`GcState`, the two private copies in `http-gtk` and `services-gtk`): read, not analysed.
- **`MaterialSymbols`, most of `UnsupportedJdbc`, `JdbcConformance`, `SecretsConformance`, `Prop` and `WidgetKind`:** skimmed or skipped.
- **Tests** were searched for coverage of each finding, not reviewed. `examples/`, `site/`, `tools/` and `templates/` were not read.
- **Nothing was run.** F-1 to F-4, F-12 to F-14 and F-47 can each be shown by a short test on the JVM.
