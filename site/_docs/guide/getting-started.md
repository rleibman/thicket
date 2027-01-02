---
title: Your first app
---
# Your first app

Each platform has a template: a small project of its own that takes Thicket from Maven Central. Copy the one you want
out of [the repository](https://github.com/rleibman/thicket/tree/main/templates). All of them need JDK 21 or later and
[sbt 2](https://www.scala-sbt.org/).

| For | Copy | You also need | Build and run |
|---|---|---|---|
| Linux | `templates/hello-thicket` | the packages below | `sbt nativeLink`, then the program it names |
| Android | `templates/hello-thicket-android` | the Android SDK (platform 36), and a phone or emulator | `sbt thicketApk`, then `adb install` |
| Mac | `templates/hello-thicket-macos` | Xcode | `sbt nativeLink`, then the program it names |
| iPhone | `templates/hello-thicket-ios` | Xcode, on a Mac | `ios-app/build-app.sh` |

The first build takes some minutes; the next ones take seconds.

## Linux

```bash
sudo apt install clang libunwind-dev pkg-config libgtk-4-dev libadwaita-1-dev librsvg2-common
cp -r templates/hello-thicket ~/my-app && cd ~/my-app
sbt nativeLink
./target/out/native0.5/scala-3.9.0/hello-thicket/hello-thicket
```

## Android

```bash
cp -r templates/hello-thicket-android ~/my-app && cd ~/my-app
export ANDROID_HOME=~/Android/Sdk
sbt thicketApk
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

sbt compiles the Scala, and the Gradle project in `android/` packages it. That project is yours: the app's name, icon
and permissions are there.

## iPhone

```bash
cp -r templates/hello-thicket-ios ~/my-app && cd ~/my-app
ios-app/build-app.sh 'iPhone 17'
```

That runs it in the simulator. For a real iPhone, follow the template's own `README.md`: a free Apple account is enough
to try it.

## One app, several platforms

The app itself is a function that names no platform. Each platform has a few lines that start it:

```scala sc:nocompile
// Linux
@main def run(): Unit = { val _ = GtkApp.run("com.example.myapp", 460, 640)(myApp()) }

// Android
class MainActivity extends ThicketActivity {
  protected def createApp(saved: Option[Bundle])(using Owner) = myApp()
}
```

Keep the app in a project of its own, compiled for the JVM (Android) and for Scala Native (the others), with a small
project for each platform. `examples/` in the repository is laid out that way.
