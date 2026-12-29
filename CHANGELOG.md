# Changelog

Earlier releases are described in [docs/14-releasing.md](docs/14-releasing.md) §14.5 and the
decision log.

## 0.6.0 (unreleased)

### Fewer libraries: change your dependencies, not your imports

70 published modules became 32 (#171). **Package names are the same.** The old names stop at
0.5.0; there are no relocation POMs, so an app that keeps an old name stays on 0.5.0 for it.
Do not mix the two: an old `thicket-clipboard` beside a new `thicket-services` puts the same
classes on the classpath twice.

| Until 0.5.0 | From 0.6.0 |
|---|---|
| `thicket-signals`, `thicket-renderer-api` | `thicket-core` |
| `thicket-storage`, `-secrets`, `-device`, `-clipboard`, `-haptics`, `-pickers`, `-share` | `thicket-services` |
| `thicket-storage-gtk`, `-secrets-gtk`, `-device-gtk`, `-clipboard-gtk`, `-pickers-gtk` | `thicket-services-gtk` |
| `thicket-storage-android`, `-secrets-android`, `-device-android`, `-clipboard-android`, `-haptics-android`, `-pickers-android`, `-share-android` | `thicket-services-android` |
| `thicket-storage-apple`, `-secrets-apple`, `-device-apple`, `-clipboard-apple`, `-haptics-apple`, `-pickers-apple`, `-share-apple` | `thicket-services-apple` |
| `thicket-camera-preview` | `thicket-camera` |
| `thicket-camera-preview-android` | `thicket-camera-android` |
| `thicket-camera-preview-apple` | `thicket-camera-apple` |

The Scala.js and Native suffixes (`_sjs1_3`, `_native0.5_3`) are as before. Unchanged: `core`,
the renderers, `effect-zio`, `http-*`, `sqlite*`, `location*`, `motion*` and `sbt-thicket`.

In `sbt-thicket`, for Apple apps:

| Until 0.5.0 | From 0.6.0 |
|---|---|
| `thicketDeviceApple`, `thicketPickersApple` | `thicketServicesApple`: one directory with both libraries |
| `thicketCameraApple` (iOS), `thicketCameraPreviewApple` | `thicketCameraApple`: one directory with both, on macOS too |
| `ThicketNativeFlags.appleDevice`, `applePickers`, `appleCameraPreview` | `ThicketNativeFlags.appleLibraries(dirs*)` |

The `.a` files and headers keep their names.

`thicket-services-gtk` and `-apple` depend on their renderer. Storage and secrets alone used
not to.

### Real iPhones

The Apple jars carry an `ios/` slice of every Swift library, and `thicketIosTarget :=
ThicketIosTarget.Device` builds for a phone (#161, #170). The hello template has been signed,
installed and launched on an iPhone 13.

### Threads

The signal graph belongs to the thread that called `Host.install`, not to the first thread that
touched a signal (#173). Apps that use `GtkApp`, `AppleApp` or `ThicketActivity` change nothing.
If you call `ThreadGuard.owningThread` yourself, call it on the UI thread.
