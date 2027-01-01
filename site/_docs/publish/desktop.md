---
title: Linux and Mac
---
# Linux and Mac

**What has been tried:** running the program that `sbt nativeLink` makes. **What has not:** the packages below for an app
made with Thicket. They are what each platform asks of any program, and Thicket adds nothing of its own to them.

## A release build

The template builds fast and runs slower. For the program you give to people, in `build.sbt`:

```scala sc:nocompile
import scala.scalanative.build.*

nativeConfig ~= (_.withMode(Mode.releaseFast).withLTO(LTO.full))
```

It takes minutes rather than seconds.

## Linux

The program needs GTK 4 and libadwaita, which a GNOME desktop has. As a Debian package it depends on `libgtk-4-1` and
`libadwaita-1-0`; as a Flatpak, on `org.gnome.Platform`.

Install a `.desktop` file named after the id you gave `GtkApp.run`. GNOME shows the app's name and its notifications only
with one:

```ini
# ~/.local/share/applications/com.example.recipes.desktop
[Desktop Entry]
Type=Application
Name=Recipes
Exec=/opt/recipes/recipes %u
Icon=com.example.recipes
MimeType=x-scheme-handler/recipes;
```

The last line is for [links to your app](../cookbook/screens.md).

## Mac

`sbt nativeLink` makes a bare program. People expect an app:

```
Recipes.app/Contents/Info.plist
Recipes.app/Contents/MacOS/Recipes
Recipes.app/Contents/Resources/Recipes.icns
```

`Info.plist` needs at least `CFBundleIdentifier`, `CFBundleExecutable`, `CFBundleName`, `CFBundlePackageType` (`APPL`) and
the two versions. Notifications, links and the Keychain need the bundle.

To give it to others without a warning, sign it with a **Developer ID Application** certificate from the paid Apple
Developer Program, and have Apple check it:

```bash
codesign --force --options runtime --timestamp --sign 'Developer ID Application: …' Recipes.app
ditto -c -k --keepParent Recipes.app Recipes.zip
xcrun notarytool submit Recipes.zip --keychain-profile my-profile --wait
xcrun stapler staple Recipes.app
```
