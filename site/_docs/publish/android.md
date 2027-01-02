---
title: Google Play
---
# Google Play

An Android app outside this repository has a Gradle project in `android/`, and what the store asks for is done there.

**What has been tried:** the key and the signed bundle below, on the template, and release APKs on an emulator. **What has
not:** an upload to the Play Console.

The store's own rules below were read on 1 January 2027. They change, so check them too.

## Before the first upload

In `android/app/build.gradle.kts`:

- **`applicationId`:** your own, such as `com.example.recipes`. It can never change once the app is in the store.
- **`versionCode`:** one more for every upload. `versionName` is what people see.
- **`targetSdk`:** the template's 36 is what Play asks of a new app and of an update since 31 August 2026
  ([Google's page](https://support.google.com/googleplay/android-developer/answer/11926878)).

And in `android/app/src/main/AndroidManifest.xml`, the app's name (`android:label`), its icon (`android:icon`, which the
template has not), and the permissions it uses and no others.

## Your key

Android only updates an app that is signed with the same key as before. The template signs with a test key that everyone
has, so make your own, once:

```bash
keytool -genkeypair -v -keystore ~/keys/my-app.p12 -storetype PKCS12 -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

**Keep the file and its password somewhere safe, and out of git.** With Play App Signing, which every new app uses,
Google holds the key that phones check and this one only proves that an upload is yours: if you lose it, Google can
replace it.

Say where it is in `~/.gradle/gradle.properties`, which is yours and not the project's:

```properties
myAppKeystore=/home/me/keys/my-app.p12
myAppKeystorePassword=…
```

and use it in `android/app/build.gradle.kts`:

```kotlin
android {
  signingConfigs {
    create("upload") {
      storeFile     = file(providers.gradleProperty("myAppKeystore").get())
      storePassword = providers.gradleProperty("myAppKeystorePassword").get()
      keyAlias      = "upload"
      keyPassword   = storePassword
    }
  }
  buildTypes {
    release {
      // … what the template has, and instead of the debug key:
      signingConfig = signingConfigs.getByName("upload")
    }
  }
}
```

## Build what you upload

Play takes a bundle, an `.aab`, and makes the APK for each phone from it:

```bash
sbt thicketApkRelease                        # fills android/app/libs, and makes an APK to try
cd android && ./gradlew bundleRelease
ls app/build/outputs/bundle/release/app-release.aab
```

**Try the release APK on a phone first:** `adb install -r app/build/outputs/apk/release/app-release.apk`. R8 takes out what
it thinks nobody uses, so a release can fail where a debug build works. If something is missing, keep it with a line in
`scala3.pro`.

## In the Play Console

1. Make the app, and answer its questions: privacy policy, what data the app keeps, who it is for.
2. Upload the bundle to **internal testing** and install it from there. That is the real thing, from the store.
3. **A personal account made after 13 November 2023** must first run a closed test with at least 12 people for 14 days in
   a row ([Google's page](https://support.google.com/googleplay/android-developer/answer/14151465)). Start that early.
4. Then ask for production.
