# hello-thicket-ios

The Scala half (`src/`) is a static library; the Swift host (`ios-app/Sources`) owns `main`.
`ios-app/build-app.sh` builds both and links them.

```bash
ios-app/build-app.sh 'iPhone 17'   # the iOS simulator: build, install, launch
ios-app/build-app.sh --device      # an iPhone: build (and sign, install, launch: see below)
```

## Simulator or iPhone

One setting, `thicketIosTarget`, chooses what `sbt nativeLink` builds for:
`ThicketIosTarget.Simulator` (the default) or `ThicketIosTarget.Device`. The script's
`--device` sets it for one run. The host then links the matching slice of each Swift library:
`ios-sim/` or `ios/` under the directory `sbt 'print thicketAppleShim'` names. An app that
adds a module with its own Swift library (`thicket-services-apple`, `-http-apple`, ...) links
that library's slice too.

Device builds need a Thicket release newer than 0.5.0 (or a `publishLocal` of this
repository): earlier jars carry no `ios/` slice.

## Signing for an iPhone

Run on an iPhone 13 (iOS 27.3.1) with a free account, 2026-12-28. An iPhone installs only a
signed app with a provisioning profile.

1. In Xcode, Settings → Accounts, sign in with an Apple account (a free one gives a "Personal
   Team"). Connect the iPhone, trust the Mac, and turn on Settings → Privacy & Security →
   Developer Mode on the phone.
2. Get a profile for your own bundle id (ids are unique across Apple, so not
   `dev.thicket.hello`): in Xcode make a new iOS App project with that bundle id, choose your
   team with *Automatically manage signing*, and run it on the phone once. Xcode writes the
   profile to `~/Library/Developer/Xcode/UserData/Provisioning Profiles/`.
3. Find the identity's name with `security find-identity -v -p codesigning`, and the phone's
   with `xcrun devicectl list devices`.
4. Build, sign, install and launch, in Terminal on the Mac itself: over ssh the login keychain is
   locked and `codesign` fails with `errSecInternalComponent`.

   ```bash
   THICKET_SIGN_IDENTITY='Apple Development: you@example.com (XXXXXXXXXX)' \
   THICKET_PROFILE="$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles/<uuid>.mobileprovision" \
   THICKET_BUNDLE_ID=com.example.hello \
   THICKET_DEVICE='My iPhone' \
   ios-app/build-app.sh --device
   ```

5. With a free account, trust the developer on the phone (Settings → General → VPN & Device
   Management) before the first launch. A free profile expires after 7 days.

The script takes the entitlements from the profile (`application-identifier`, the team and
`get-task-allow`). This app needs no capability of its own.

## `Info.plist` usage strings

This app needs none. iOS ends an app, or ignores the request, when the string for a
permission it asks for is missing from `ios-app/Info.plist`:

| The app uses | Key |
|---|---|
| the camera (`thicket-camera`, camera permission) | `NSCameraUsageDescription` |
| the microphone permission | `NSMicrophoneUsageDescription` |
| location | `NSLocationWhenInUseUsageDescription` |
