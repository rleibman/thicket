---
title: The App Store
---
# The App Store

**What has been tried:** signing, installing and using an app on an iPhone with a free account. **What has not:** sending
a Thicket app to TestFlight or the App Store. The steps below for that are put together from Apple's own pages and tools,
read on 1 January 2027. If you are the first, please
[say how it went](https://github.com/rleibman/thicket/issues).

## On your own iPhone

A free Apple account is enough, and the app works for 7 days. Follow the
[template's README](https://github.com/rleibman/thicket/blob/main/templates/hello-thicket-ios/README.md): it ends in

```bash
THICKET_SIGN_IDENTITY='Apple Development: …' THICKET_PROFILE=… THICKET_BUNDLE_ID=com.example.recipes \
THICKET_DEVICE='My iPhone' ios-app/build-app.sh --device
```

## For other people

You need the paid Apple Developer Program. Then there are four things to add to what the template does.

### 1. What the app says about itself

In `ios-app/Info.plist`:

- **`CFBundleIdentifier`:** your own. It can't change later.
- **`CFBundleShortVersionString`** is what people see, and **`CFBundleVersion`** must grow with each upload.
- **A sentence for each permission,** in the user's words, such as `NSCameraUsageDescription`. iOS stops an app that asks
  without one. The template's README has the list.
- **An icon.** Put it in an asset catalog and compile that with Xcode's `actool`. The store refuses an app without one.

### 2. A privacy manifest

Apple wants a reason for using certain system functions, in a file called `PrivacyInfo.xcprivacy` in the app. Thicket is
linked into your app's own program, so the app declares them:

| Your app | Declares |
|---|---|
| only shows screens | nothing for Thicket |
| keeps files, settings or a database | file timestamps: `NSPrivacyAccessedAPICategoryFileTimestamp`, reason `C617.1` (files in the app's own folder) |

That was measured on the two example apps: the to-do app contains none of those functions, and the gallery, which uses
every service, contains the `stat` family and no other. Your own code or another library may add some, so look:

```bash
nm -u HelloThicket.app/HelloThicket | grep -E '_(stat|fstat|lstat|fstatat|statfs|fstatfs|mach_absolute_time)$|NSUserDefaults'
```

### 3. Sign it for the store

Build with an **Apple Distribution** certificate and an **App Store** profile for your app, both made at
developer.apple.com, in place of the development ones. Apple takes apps built with Xcode 26 or later, and from April 2027
only those built with Xcode 27 ([Apple's page](https://developer.apple.com/news/upcoming-requirements/)).

### 4. Send it

An `.ipa` is the signed app in a folder called `Payload`, zipped:

```bash
mkdir -p build/Payload && cp -R build/HelloThicket.app build/Payload/
(cd build && zip -qry HelloThicket.ipa Payload)
xcrun altool --validate-app build/HelloThicket.ipa --platform ios --api-key KEY --api-issuer ISSUER
```

`--validate-app` says what Apple would refuse, without sending anything. When it is content, `--upload-package` sends it
(`man altool` has the rest), or use Apple's Transporter app. It then appears in App Store Connect, under TestFlight.

**If you would rather use Xcode's own Archive button,** make an app project in Xcode with `Host.swift` and its bridging
header, and link the three libraries that `build-app.sh` links. Xcode then does parts 1, 3 and 4.
