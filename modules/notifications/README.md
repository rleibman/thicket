# thicket-notifications

Notifications the app itself puts up, now or at a time to come. Nothing comes from a server.

| Module | Platform | From |
|---|---|---|
| `thicket-notifications` | JVM, Native | the API: `Notifications`, `Notice`; `Notifications.unavailable(reason)`; `testing.FakeNotifications` |
| `thicket-notifications-android` | Android | `AndroidNotifications(context, channelName)`: `NotificationManager`, and `AlarmManager` for those to come |
| `thicket-notifications-apple` | iOS, macOS | `AppleNotifications`: `UNUserNotificationCenter`; the Swift is in `thicket-services-apple`'s `libthicketdevice.a` |
| `thicket-notifications-gtk` | Linux | `GtkNotifications`: `GApplication` and the desktop's own service |

```scala
def screen(notices: Notifications, permissions: Permissions)(using owner: Owner): Element = {
  owner.own(notices.onOpen(id => goTo(id)))   // as the app starts
  notices.availability match {
    case Availability.NeedsPermission(p) => Button("Remind me")(permissions.request(p)(_ => ()))
    case Availability.Available          =>
      Button("Remind me")(notices.schedule(Notice("tea", "Tea is ready"), System.currentTimeMillis() + 300000))
    case Availability.Unavailable(why)   => Label(why)
  }
}
```

- **The id** is the app's own and is never shown. Another notice with the same id takes the place of the
  first, and `cancel(id)` takes it down or takes it back.
- **`onOpen`** hears the id of the one the user opened. The tap that started the app is kept for the first
  to listen, so listen as the app starts, not on a later screen.
- **A time is a moment,** not a time of day: a change of time zone does not move it.

## Android

In `AndroidManifest.xml`, or `AndroidNotifications` throws saying what is missing:

```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
<application ...>
  <meta-data android:name="thicket.notifications.icon" android:resource="@drawable/ic_notice" />
  <activity android:name="thicket.notifications.android.ThicketNoticeActivity" android:exported="false"
            android:theme="@android:style/Theme.NoDisplay" android:taskAffinity="" android:excludeFromRecents="true" />
  <receiver android:name="thicket.notifications.android.ThicketNoticeReceiver" android:exported="false">
    <intent-filter>
      <action android:name="android.intent.action.BOOT_COMPLETED" />
      <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
    </intent-filter>
  </receiver>
```

- **The icon** is drawn in one colour, from its shape alone. Without that line it is the app's own, which
  is often a plain square.
- **When:** within ten minutes after the time asked for, later if the phone lies unused. An app that
  declares `USE_EXACT_ALARM` gets them at the time; Google Play allows that only to alarm clocks and
  calendars.
- **On a locked phone** whose owner hides what is private, `Notice.lockScreen` is shown instead, or only
  that there is something.
- Those to come are kept in the app's preferences, words included, and are set again after a restart or
  an update. **Force stop** in the settings holds them back until the app is
  next opened; those whose time passed are shown then.
- The user can change or silence them under `channelName` in the phone's settings. All are in one channel.

## iOS and macOS

- Nothing to declare. iOS asks the user once; after a refusal only Settings can change it.
- The system keeps those to come, but only the 64 nearest.
- An app that uses `AppleNotifications` is the notification centre's delegate from before `main`: iOS tells
  the tap that started an app to nobody who comes later. So the app should not set its own.
- `cancelAll` takes down every notification of the app, also those it made without Thicket.
- A macOS executable outside an app bundle has none; `availability` says so and nothing else happens.

## Linux

- GNOME shows them only for an app with an installed `.desktop` file named after its application id.
- Those to come are shown only while the app runs, and are lost when it quits.
