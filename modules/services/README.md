# thicket-services

The device services an app can use without asking the user for anything first, in one library
per platform. Until 0.6.0 each was a library of its own (`thicket-clipboard`, `-device`, …);
the packages did not change (#171, [CHANGELOG](../../CHANGELOG.md)).

| Service | Package | Linux (`-gtk`) | Android (`-android`) | macOS and iOS (`-apple`) |
|---|---|---|---|---|
| [Storage](docs/storage.md) | `thicket.storage` | XDG directories | internal storage, `SharedPreferences` | Application Support, Caches |
| [Secrets](docs/secrets.md) | `thicket.secrets` | the Secret Service | the Android Keystore | the Keychain |
| [Lifecycle, permissions](docs/device.md) | `thicket.device` | `GtkApp`'s window | `ThicketActivity` | the scene or window, through Swift |
| [Clipboard](docs/clipboard.md) | `thicket.clipboard` | `GdkClipboard` | `ClipboardManager` | the general pasteboard |
| [Leaving the app](docs/leaving.md) | `thicket.device` | `BackgroundWork.unlimited`, `ScreenPrivacy.unavailable` | a started service; the switcher's blank card | a background task, a cover on iOS |
| [App lock](docs/lock.md) | `thicket.device` | `OwnerCheck.unavailable` | the system's prompt | LocalAuthentication, through Swift |
| [Connection](docs/network.md) | `thicket.device` | `GNetworkMonitor` | `ConnectivityManager` | `NWPathMonitor`, through Swift |
| [Haptics](docs/haptics.md) | `thicket.haptics` | `Haptics.none` | `performHapticFeedback` | feedback generators, the trackpad |
| [Pickers](docs/pickers.md) | `thicket.pickers` | `GtkFileDialog` | photo picker, Storage Access Framework | PhotosUI, open and save panels, through Swift |
| [Share](docs/share.md) | `thicket.share` | `Share.unavailable` | `ACTION_SEND` | the share sheet |

`thicket-services` (JVM and Native) is the API and the fakes; the platform library brings it.
Camera, location and motion are libraries of their own, because using them needs the user's
permission, and an app that never does must not have to explain it to Apple.

## What an app carries for the services it does not use

- **Code:** Scala Native links, and R8 keeps, only what is reachable.
- **Swift** (`thicket-services-apple`): `device` and `pickers` are separate static libraries in
  the jar, and a linker takes from an archive only what something refers to. The app lock and the
  connection are objects of their own in `device`: without them an app links neither
  LocalAuthentication nor Network. `ThicketMacPlugin`
  names both; an iOS host links the ones it needs from `thicketServicesApple`'s directory.
- **C on Apple:** Scala Native compiles every C file in every jar, so each helper is empty
  unless the Scala object that calls it is reachable (`@define`). Without that, an app that
  only stores files would also link Security.
- **libsecret on Linux** is opened with `dlopen` when secrets are used: never linked.
- **The renderer:** each platform library depends on its renderer, storage and secrets included
  (decision log, 2026-12-28).
