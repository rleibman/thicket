---
title: Moving from 0.6 to 1.0
---
# Moving from 0.6 to 1.0

Most apps change their version and compile. Work down the list, and skip what you don't use. Everything that is new is
in the [changelog](https://github.com/rleibman/thicket/blob/main/CHANGELOG.md).

**From 0.5 or older,** first change the names of the libraries, as 70 became 32: the table is in the changelog, under
0.6.0.

## Change these

| If your app… | Then |
|---|---|
| is on Android | add `android:supportsRtl="true"` to `<application>` in the manifest, or Arabic and Hebrew are laid out left to right |
| is on iPhone | copy `Host.swift` and its bridging header from [the template](https://github.com/rleibman/thicket/tree/main/templates/hello-thicket-ios/ios-app), and add `<your bundle id>.screens` to `NSUserActivityTypes` in `Info.plist`. Without them it works as before, but links don't open screens and the app doesn't keep its place |
| uses a `TextField` for several lines on Android | use `TextArea`: a `TextField` is now one line everywhere |
| changes an array after giving it to `ImageSource.FromBytes` | give it a copy |
| imports `Prop`, `WidgetKind`, `Renderer`, `Reconciler` or `Host` from `thicket.renderer` | import them from `thicket.renderer.spi`. That package may change in any minor release |
| uses `thicket.renderer.Rgb` | use `thicket.core.Rgb` |
| builds `Element` cases or an `Attr` by hand | use the `dsl` |
| uses `GtkInspect` or `AppleInspect` in a self-test | import them from `thicket.renderer.gtk.testing` and `thicket.renderer.apple.testing` |
| names a renderer's own class, such as `AndroidRenderer` | start from `GtkApp`, `AppleApp` or `ThicketActivity` |

## Look at these

They look or behave differently without a change from you:

- **iPhone:** a `Checkbox` is a box to tick, no longer a switch. Use `Toggle` for a switch.
- **iPhone:** buttons are at least 44 points high and follow the user's text size, so a full screen may be longer.
- **The keyboard** no longer covers the field being typed in. Take out any space you added for it.
- **A `Label` in the `Title` style** is now a heading to a screen reader.
- **Something with `onTap`** is now a button to a screen reader, and can be reached with the keyboard.
- **Linux:** starting an app that is already running brings its window to the front.
- **Signals from a background thread:** more of it fails at once, where it used to go wrong later. Besides changing a
  signal, that is `Signal.batch`, reading a `computed`, and disposing an `Owner`. Use `UiThread.run`.
- **An effect that changes a signal it reads** runs again the first time too. It used to do so only from its second run.

## Take these out

If you wrote one of these yourself, there is now one in Thicket: text fields with the right keyboard (`TextInput`), moving
the focus (`.focused`), several lines (`TextArea`), an app lock (`AppLock`), whether there is a connection (`Network`),
time to finish a save (`BackgroundWork`), hiding the app in the switcher (`ScreenPrivacy`), notifications
(`thicket-notifications`), and section headings, pulling down and swiping in a `LazyColumn`.
