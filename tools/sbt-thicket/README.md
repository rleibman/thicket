# sbt-thicket

The link settings a Thicket app needs, published instead of copied.

```scala
// project/plugins.sbt
addSbtPlugin("net.leibman" % "sbt-thicket" % "<version>")

// build.sbt
lazy val app = project.in(file(".")).enablePlugins(ThicketGtkPlugin)
```

`ScalaNativePlugin` is a dependency of this plugin, so an app no longer adds it itself, and
`enablePlugins(ThicketGtkPlugin)` enables it too. Before this existed, a GTK app copied
twelve lines of `nativeConfig` out of Thicket's own `build.sbt` — the `pkg-config` flags,
the GC, the LTO and the mode — and got a link failure with nothing pointing at the cause if
it got the GC wrong (#40).

## One definition, compiled twice

`shared/src/main/scala/thicket/sbt/ThicketNativeFlags.scala` is the only copy of the flags.
It is compiled into this plugin, and **also** into Thicket's own meta-build, which adds that
directory to `Compile / unmanagedSourceDirectories` in `project/build.sbt`. So
`build.sbt`'s `gtkNativeSettings` and this plugin's `thicketGtkSettings` are the same bytes
calling the same method; there is no second copy to keep in step.

The cost: the meta-build will not load if that path goes stale, and anything the shared file
references must be on both compile classpaths — sbt and Scala Native's `tools` are the whole
of it. The circular alternative, Thicket's build depending on the published plugin, would
need a plugin release before the renderer could build at all.

`project/build.sbt` refuses to load the build if `build.sbt` grows its own `pkg-config` or
`xcrun` command line again, or stops calling `ThicketNativeFlags`. That check started as a
zio-test suite reading `build.sbt`, and it did not work: sbt reported "No tests to run" for
every subsequent edit, because a build file is not one of a test's inputs — the guard ran
once and then silently stopped guarding. At build load it runs every time, and a failure
stops the load. `SharedFlagsSpec` keeps the part a test is good at: what the flags are.

## Apple: `ThicketMacPlugin` and `ThicketIosPlugin`

An Apple app needs more than flags: the renderer's `sui_*` functions are Swift, in
`libthicketapple.a`, which Thicket builds with a shell script. So Thicket's build puts the
shim in the published `thicket-renderer-apple` jar — the slices (`macos`, `ios-sim`, and `ios` for an iPhone) and
the headers, under `thicket-apple/`, built at package time — and these plugins unpack it
from the resolved jar (#41). Nothing has to be cloned or built.

```scala
lazy val app = project.in(file(".")).enablePlugins(ThicketMacPlugin)   // macOS: a binary
lazy val app = project.in(file(".")).enablePlugins(ThicketIosPlugin)   // iOS: a static library
```

- **`ThicketMacPlugin`** adds `thicket-core` and `thicket-renderer-apple` and links the
  unpacked shim with `ThicketNativeFlags.apple`.
- **`ThicketIosPlugin`** links a static library with `ThicketNativeFlags.ios`. iOS needs a
  Swift host that owns `main`, which links that library, the shim and itself; the template
  in `templates/hello-thicket-ios` carries one, and `ios-app/build-app.sh` does the link.
- **`thicketIosTarget`** (#161): `ThicketIosTarget.Simulator` (the default) or
  `ThicketIosTarget.Device`. It chooses the static library's triple and SDK; the host links the
  matching slice (`ios-sim/` or `ios/`) of each Swift library, and signs a device build
  (`templates/hello-thicket-ios/README.md`). Linked for a device, never yet run on one.
- **`thicketAppleShim`** unpacks the shim and returns where it went. In sbt 2 a project's
  `target` is below `target/out/`, so ask (`sbt 'print thicketAppleShim'`) rather than assume.

- **`thicketHttpApple`** (#90): when the app depends on `thicket-http-apple`, both plugins
  unpack its Swift library (`macos/`, `ios-sim/` and `ios/libthickethttp.a`, `include/`) from that
  jar and return the directory; `ThicketMacPlugin` also links it, through
  `ThicketNativeFlags.appleHttp`. An app without the dependency gets `None` and links
  nothing. On iOS the host's link takes `ios-sim/libthickethttp.a` or `ios/libthickethttp.a`. Not yet run by a
  template outside the repository: the in-repo self-test (`examples/http`) links the
  library by path with the same `appleHttp` flags.
- **`thicketDeviceApple`** (#114): the same for `thicket-device-apple` (`libthicketdevice.a`,
  `include/thicket_device.h`), linked on macOS through `ThicketNativeFlags.appleDevice`. Not
  yet run by a template either: the gallery links it by path with those flags.
- **`thicketMotionIos`** (#120): `ThicketIosPlugin` only, for `thicket-motion-ios`
  (`ios-sim/libthicketmotion.a` or `ios/libthicketmotion.a`, `include/thicket_motion.h`); the host's link takes the
  library. macOS has no `CMMotionManager` and uses `Motion.unavailable`. Not yet run by a
  template: the iOS gallery links it by path.
- **`thicketPickersApple`** (#125): both plugins, for `thicket-pickers-apple`
  (`libthicketpickers.a`, `include/thicket_pickers.h`), linked on macOS through
  `ThicketNativeFlags.applePickers`; on iOS the host's link takes `ios-sim/libthicketpickers.a` or `ios/libthicketpickers.a`.
  Not yet run by a template: the galleries link it by path.
- **`thicketCameraApple`** (#129): the same, `ThicketIosPlugin` only, for `thicket-camera-apple`
  (`ios-sim/libthicketcamera.a` or `ios/libthicketcamera.a`, `include/thicket_camera.h`). macOS has no camera screen and
  uses `Camera.unavailable`. Not yet run by a template: the iOS gallery links it by path.
- **`thicketCameraPreviewApple`** (#148): both plugins, for `thicket-camera-preview-apple`
  (`libthicketpreview.a`, `include/thicket_preview.h`), linked on macOS through
  `ThicketNativeFlags.appleCameraPreview`; on iOS the host's link takes
  `ios-sim/libthicketpreview.a` or `ios/libthicketpreview.a`. Either app needs `NSCameraUsageDescription`; a macOS executable
  run outside an app bundle can embed an `Info.plist` with `ThicketNativeFlags.appleInfoPlist`.
  Not yet run by a template: the galleries link it by path.

Both were first run by `bin/verify-getting-started-apple.sh`, which publishes locally, copies
the two templates outside the repository and builds and runs them: the macOS app owns a window
titled "Hello Thicket" after 10 s, and the iOS app is still running in the simulator after 10 s.

## Android: `ThicketAndroidPlugin`

```scala
lazy val app = project.in(file(".")).enablePlugins(ThicketAndroidPlugin)
```

The one platform where this plugin does not produce the app. Gradle's `scala` plugin cannot be
applied to an Android module: it applies `JavaPlugin`, which collides with AGP's
configurations (measured in phase 0, S2). And nothing but Gradle packages an Android app well.
So sbt compiles, and the app's own Gradle project packages (`docs/18`, option A).

- **Dependencies:** `thicket-renderer-android` at the plugin's own version.
- **Compiling:** `-release 17` (Scala 3.9's lowest Java output version). The SDK's
  `android.jar` goes on the compile classpath only, taken from `thicketAndroidSdk`
  (`ANDROID_HOME`, else `ANDROID_SDK_ROOT`, else the platform's default location) and
  `thicketAndroidPlatform` (`android-36`). The device has the real one, so it is never copied.
- **`exportJars`:** the app's own classes reach Gradle as a jar, like everything else.
- **`thicketAndroidJars`:** writes the runtime classpath, Scala library included, into
  `thicketGradleProject/app/libs`. It first deletes the jars a previous build left there.
- **`thicketApk` / `thicketApkRelease`:** run that, then `gradlew assembleDebug` or
  `assembleRelease` with `thicketGradleJavaHome` (`JAVA_HOME`; AGP refuses an EA JDK), and
  return the APK.

The Gradle project is not generated. It comes with
[`templates/hello-thicket-android`](../../templates/hello-thicket-android) and belongs to the
app from then on. It carries the three settings S2 found Scala needs on Android:
`android.enableR8.fullMode=false`, the `*$lzy*` keep rule, and the `**/*.tasty` packaging
exclusion.

`bin/verify-getting-started-android.sh` builds the template outside the repo, installs it on
the emulator, and reads the screen with `uiautomator`. The counter must read "Clicked 0
times", and a tap on the button must make it "Clicked 1 times".
- Measured 2026-11-12: debug 3 320 274 bytes; release (`VARIANT=release`) 182 026 bytes. Both
  pass.
- Without `.safeArea()` on the template's root, the check fails: Android 15+ draws edge to
  edge, so the title bar sat over the button and took the tap.
