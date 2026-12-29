# Leaving the app

`thicket.device`, part of [`thicket-services`](../README.md): time to finish something when the
user leaves, and keeping the screen out of the app switcher.

## Time to finish: `BackgroundWork`

```scala
val hold = work.begin("save")(() => upload.cancel())
upload.start(onDone = () => hold.dispose())   // on the UI thread
```

A phone stops an app soon after it leaves the screen. Between `begin` and `dispose` it is left
running, for a while. If the time runs out first, `onExpired` is called: stop, and leave things so
that the work can be done again.

| Platform | Use | How | How long |
|---|---|---|---|
| Android | `AndroidBackgroundWork(context)` | a started service that does nothing | about a minute after the user leaves: 61 s on the API 36 emulator |
| iOS | `AppleBackgroundWork` | `UIApplication.beginBackgroundTask` | about 30 seconds; Apple promises no number |
| macOS | `AppleBackgroundWork` | `ProcessInfo.beginActivity`, against App Nap | no limit |
| GTK | `BackgroundWork.unlimited` | nothing stops the app | no limit |

- **Android needs one line in the manifest**, and no permission or notification. Without it `begin`
  throws, and says what to add:

  ```xml
  <service android:name="thicket.device.android.ThicketWorkService" android:exported="false" />
  ```
- **Begin while the app is on screen.** Android gives no time to an app already in the background:
  `onExpired` is then called at once.
- **On a desktop it does not hold off a quit.** Save on `AppState.Background` as well.
- For longer work, or work that must happen even if the app is killed, use the platform's own
  scheduler (`WorkManager`, `BGTaskScheduler`). Thicket has nothing for it.

## The app switcher: `ScreenPrivacy`

```scala
privacy.hideInSwitcher(true)
```

| Platform | Use | What happens |
|---|---|---|
| Android 13 and later | `AndroidScreenPrivacy` | the switcher shows a blank card; the user can still take screenshots |
| Android 8 to 12 | `AndroidScreenPrivacy` | `FLAG_SECURE`: the same, and screenshots and casting are refused too |
| iOS | `IosScreenPrivacy` | a blank cover whenever the app is not the one in use, a system alert included |
| macOS, GTK | `ScreenPrivacy.unavailable(reason)` | nothing |

**On Android the switcher opened straight from the app shows the live window,** content and all; the
blank card is there from the moment the user has gone anywhere else. Android has no setting for that
first look.

It is not a lock: whoever opens the app sees everything. On iOS the keyboard, if it is up, is not
under the cover.

## How it is checked

- `LeavingSpec`: several pieces of work are one request, each hears once, and none after it is done.
- **Android gallery:** the service runs while there is work and only then; the self-test ends it from
  outside, and the work hears.
- **Android, by hand** (2026-12-29, API 36 emulator): the service ended 61 s after Home and the work
  heard. The switcher's card was blank after Home with hiding on, and showed the screen with it off;
  opened straight from the app it showed the screen either way. A screenshot worked with hiding on.
- **Apple galleries:** the system's task is held while there is work and only then. On iOS the check
  posts the scene's own notifications for leaving and coming back, and counts the covers.
