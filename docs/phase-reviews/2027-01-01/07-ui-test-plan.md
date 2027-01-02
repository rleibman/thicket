# Checks by hand before 1.0.0-RC1

Written from the source at 38a0202; nothing was run. It leaves out what the gallery and to-do self-tests, `macos/links.sh`
and `gtk-links.sh` already prove, and repeats one of their checks only where they used a simulator, an emulator or a stand-in
and a real device may answer differently.

**Who:** **P** a person. **C** Claude, over a cable or on that machine, with nobody there. **C+P** Claude sets it up, a person
does or watches the last part. Each step is one action and one thing to look for. Write down the device, the OS version and
what you saw for each failure.

**Before RC1:** part 1, part 2, A-01 to A-09 and part 6. Part 6 is almost all Claude's. Parts are in order of risk, and so,
roughly, are the steps in each: with little time, go from the top and stop when it runs out. The rest can be done while RC1 is in use.

## Summary

| Part | Steps | P | C | C+P |
|---|---|---|---|---|
| 1. iPhone | 27 | 26 | 0 | 1 |
| 2. Motion, both phones | 9 | 9 | 0 | 0 |
| 3. Android phone | 18 | 13 | 2 | 3 |
| 4. VoiceOver, iPhone | 8 | 8 | 0 | 0 |
| 4. TalkBack, Android | 7 | 7 | 0 | 0 |
| 4. Largest text | 5 | 3 | 2 | 0 |
| 4. Right to left | 4 | 2 | 1 | 1 |
| 5. Linux | 8 | 7 | 0 | 1 |
| 5. Mac | 6 | 5 | 0 | 1 |
| 6. Measurements | 10 | 1 | 8 | 1 |
| If time is left | 3 | 2 | 0 | 1 |
| **Total** | **105** | **83** | **13** | **9** |

The self-tests have never run on a real phone. The iPhone carries the most risk: only the hello template has run on one.

## Before starting

Claude does these, except where it says a person.

1. **The gallery on the iPhone cannot be built or given the camera today: U-4.** Fix that first: every iPhone step but the
   to-do app's needs the gallery, and the to-do app's script is for the simulator only as well.
2. **Signing (a person, once).** `codesign` fails over ssh, so the signing command is run in Terminal on the Mac. A free
   account's profile lasts 7 days: do every iPhone step within them. Trust the developer on the phone: Settings → General →
   VPN & Device Management.
3. **iPhone builds.** The gallery for parts 1, 2 and 4. For part 6, the to-do app and the gallery in `releaseFast` + `LTO.full`;
   the figures in `docs/10` §10.9 are from such builds, and a debug build says nothing about start-up.
4. **Android phone.** `adb devices`, then `ANDROID_SERIAL=<phone> examples/gallery/android/build.sh` and the same for
   `examples/todo-android/build.sh`. Both are release builds, and every permission is granted at the install.
   **Never with `SELFTEST=1` on a phone someone uses:** it sets and clears a PIN and turns on aeroplane mode.
5. **Accounts and data.** None. Each phone needs a screen lock with a face or finger enrolled. Turn auto-rotate on for A-01 and A-09.
6. **Put back at the end:** text size, screen reader, the Android language and rotation lock.

"Section X" below is a heading in the gallery's first screen. **Sections** and **Big list** are in its toolbar or its ⋮ menu.

## Part 1: iPhone 13, by hand

| # | Who | Do | Look for |
|---|---|---|---|
| I-01 | P | Open the gallery from its icon and scroll to the end | Every section has content, and the app does not close |
| I-02 | P | In **Camera preview**, allow the camera when asked | A live picture within about 2 s, without leaving the app (U-1 says it will not come) |
| I-03 | P | Hold the phone upright and look at the preview | The picture is upright and not stretched: a round thing is round |
| I-04 | P | Tap **Take from the preview** | "Photo from the preview: preview-….jpg" |
| I-05 | P | Tap **Flip the camera** | The front camera's picture, mirrored as in a mirror |
| I-06 | P | In **Pickers and the camera**, tap **Take a photo**, shoot, tap **Use Photo** | "Camera: took N bytes", N above 100 000 |
| I-07 | P | Scroll back to **Camera preview** | The preview moves again. The camera screen took the camera from it, and only Android has code for that (#184) |
| I-08 | P | In **App lock**, tap **Lock on** and look at the phone | Face ID asks once, then "Lock: on, open" |
| I-09 | P | Go to the home screen, cover the front camera, open the gallery again | "Seen only while the lock is off or open" is not shown, not even for a moment |
| I-10 | P | Uncover the camera and try again when Face ID offers | "Lock: on, open", and it does not ask a second time |
| I-11 | P | Turn the lock off, allow notifications in **Device**, tap **Notify in 5 s** and swipe the gallery away at once | "Tea is ready" appears with the app closed |
| I-12 | P | Tap that notification | The gallery starts and says "Opened: later" |
| I-13 | P | Open **Sections**, pull the list down with a finger and let go | The spinner turns, "New book 1" arrives, the spinner goes, and the list does not jump |
| I-14 | P | Pull down a little and let go | Nothing is added |
| I-15 | P | Swipe "Book 1" slowly towards the start | **Remove** and **Star** appear |
| I-16 | P | Tap **Star** | "Book 1 ★", and the row closes |
| I-17 | P | Swipe "Book 2" all the way across | Only Book 2 goes. Watch for the row flashing back first: UIKit is told the action did not finish |
| I-18 | P | In **TextArea**, tap **Write a note**, then **Let go**; five times | The keyboard comes up all five times (#191 is open) |
| I-19 | P | With the keyboard up, type six lines | The line being typed stays above the keyboard |
| I-20 | P | In **Text input**, tap the Email field | A keyboard with **@**, and its blue key says **next** |
| I-21 | P | In Safari, type `thicketgallery://book/7` and accept | "Book 7" opens; Back goes to where the gallery was |
| I-22 | P | On Book 7, drag from the left edge half way, then back again | Book 7 is still there, with its title and a working Back |
| I-23 | C+P | Open Book 7, go home, wait 5 s; Claude ends the process (`devicectl device process terminate`); tap the icon | Book 7, not the first screen |
| I-24 | P | Swipe the gallery away in the app switcher, then open it | The first screen: a user who closes the app starts afresh |
| I-25 | P | In **Leaving the app**, tap **Hide in the switcher** and open the app switcher | The gallery's card is blank |
| I-26 | P | In **Clipboard and haptics**, tap **Tap** | You feel it (not in silent or low-power mode) |
| I-27 | P | Turn on dark mode in Control Centre while the gallery is open | All text stays readable, without a restart |

## Part 2: motion, both phones in the same pose

Open **Motion** on both phones, put them side by side and move them together. "Lift" means about half way, 45°: at 90° roll jumps
by itself. The Android column follows from `getOrientation`'s arithmetic. The iPhone column is what Thicket promises, the same
as Android; **bold** is where U-2 expects the iPhone to be opposite. These have never been measured.

| # | Who | Do | Look for on both |
|---|---|---|---|
| M-01 | P | Lay both flat, screen up | Acceleration about 0, 0, **+9.8**. An iPhone that says −9.8 has the wrong sign everywhere |
| M-02 | P | Lift the top edge half way, bottom edge on the table | Acceleration y about +6.9 |
| M-03 | P | Same pose | Pitch about **−45°**. The iPhone is expected to say +45° |
| M-04 | P | Lift the right edge half way, left edge on the table | Acceleration x about +6.9 |
| M-05 | P | Same pose | Roll about −45° |
| M-06 | P | Flat again; note yaw, then turn both a quarter clockwise, seen from above | Yaw goes **up** by about 90 (past 180 it goes on from −180). The iPhone is expected to go down |
| M-07 | P | Watch Rotation while turning them clockwise on the table | The third number is negative |
| M-08 | P | Watch Rotation while lifting the top edge | The first number is positive |
| M-09 | P | Watch Rotation while lifting the left edge | The second number is positive |

Yaw's zero differs by design: north on Android, where the reading started on iPhone. Only its direction is checked.

## Part 3: Android phone, by hand

The self-tests drive the emulator with real touch events, so this keeps to real hardware, a real maker's Android and a finger.

| # | Who | Do | Look for |
|---|---|---|---|
| A-01 | P | In **Pickers and the camera**, tap **Take a photo**, turn the phone sideways, shoot, accept, and come back still sideways | "Camera: took N bytes". U-3 says "Camera: ready", and the photo is lost |
| A-02 | P | Hold the phone upright at **Camera preview** | The picture is upright and not stretched |
| A-03 | P | Tap **Flip the camera** | The front camera's picture, mirrored (the emulator has none) |
| A-04 | C+P | Tap **Notify in 5 s** and swipe the app away at once; Claude reads `dumpsys notification` | "Tea is ready" appears. Some makers' battery savers stop it: note the maker |
| A-05 | P | Tap that notification | The gallery starts and says "Opened: later" |
| A-06 | C+P | Claude taps **Notify in 5 s** and runs `adb reboot` at once; unlock the phone | "Tea is ready" within about 2 minutes. If it appeared before the screen went dark, do it again |
| A-07 | P | In **App lock**, tap **Lock on** and use your finger or face, not the PIN | "Lock: on, open" |
| A-08 | P | Go home, come back, and give a wrong finger once | The prompt stays, and what the lock hides is not shown |
| A-09 | P | Turn the lock off, open **Sections**, then turn the phone sideways | Still **Sections**, with Back to the first screen |
| A-10 | P | On **Sections**, pull the list down and let go | The ring follows the finger, spins, and "New book 1" arrives |
| A-11 | P | Swipe "Book 1" aside with a thumb, in a natural arc | It opens, and the list does not scroll instead |
| A-12 | P | Swipe back slowly from the screen's edge on that same list, then let go | One screen back, and no row opened |
| A-13 | P | In **TextArea**, tap **Write a note** and type six lines on the phone's own keyboard | The line being typed stays above the keyboard and its suggestion bar |
| A-14 | C+P | Claude serves a page with a link to `thicketgallery://book/7` through `adb reverse`; tap it in the browser | "Book 7" opens |
| A-15 | C | Open Book 7, go home, `adb shell am kill dev.thicket.gallery`, start it from the launcher | Book 7 (`uiautomator dump`), and another process id |
| A-16 | P | In **Leaving the app**, tap **Hide in the switcher** and open recent apps | The gallery's card shows nothing of it |
| A-17 | P | In **Clipboard and haptics**, tap **Tap** | You feel it |
| A-18 | C | `adb shell cmd uimode night yes`, and a screenshot of each screenful | All text stays readable |

## Part 4: screen readers, text size and right to left

### VoiceOver, iPhone (triple-click the side button if it is set up; otherwise Settings → Accessibility)

| # | Who | Do | Listen for |
|---|---|---|---|
| V-01 | P | Turn the rotor to **Headings** and swipe down | It goes from section title to section title |
| V-02 | P | Swipe to the second field in **TextField and SecureField** | "The secret passphrase", and that it is a secure field |
| V-03 | P | In **Layout**, swipe to "Tap this row" | One stop, its words and "button", not two labels |
| V-04 | P | Double-tap there | "Row tapped 1 times" |
| V-05 | P | In **RadioGroup and Stepper**, swipe to the first stepper | "Count" and how to change it; listen for whether the value, 2, is said at all |
| V-06 | P | In **Image**, swipe across the three pictures | "The logo, whole", "cropped", "stretched" |
| V-07 | P | On **Sections**, swipe to "Book 1", then up and down | The actions Remove and Star are offered |
| V-08 | P | Tap **Show alert** in **Presented** | The reader moves to "Delete everything?" and cannot reach what is behind |

### TalkBack, Android (hold both volume keys)

| # | Who | Do | Listen for |
|---|---|---|---|
| T-01 | P | Choose **Headings** in the reading controls and swipe down | It goes from section title to section title |
| T-02 | P | Type "a" in the Passphrase field and come back to it | Its name, and never the letter |
| T-03 | P | In **Layout**, swipe to "Tap this row" | One stop, and "double tap to activate" |
| T-04 | P | In **Checkbox and Toggle**, swipe to the toggle and double-tap | "Toggle", "switch", and then the new state |
| T-05 | P | In **RadioGroup and Stepper**, swipe through the first stepper | − and + are told apart from those of "Amount" |
| T-06 | P | On **Sections**, open the actions menu on "Book 1" | Remove, Star and Refresh |
| T-07 | P | Tap **Show alert** | The reader moves to "Delete everything?" |

### The largest text

| # | Who | Do | Look for |
|---|---|---|---|
| X-01 | P | iPhone: Accessibility → Display & Text Size → Larger Text, all the way; return to the running gallery and scroll it | No text cut or on top of other text |
| X-02 | P | iPhone: open **Sections** | Each row is as tall as its text, "Loose book" with its tags too |
| X-03 | P | iPhone: **Open sheet** | **Close** can be reached |
| X-04 | C | Android: `adb shell settings put system font_scale 2.0`, screenshots of the whole gallery (the self-tests do not check this on Android) | No text cut; tabs and segments can still be told apart |
| X-05 | C | Android: the same on **Sections**, with a row swiped aside by `adb shell input swipe` | "Remove" and "Star" fit in their coloured boxes |

### Right to left

| # | Who | Do | Look for |
|---|---|---|---|
| R-01 | C | Android 13+: `adb shell cmd locale set-app-locales dev.thicket.gallery --user 0 --locales ar`, screenshots | Mirrored: titles at the right, Up arrow pointing right |
| R-02 | P | Android: on **Sections**, swipe "Book 1" to the **right** | It opens, with its actions at the left |
| R-03 | C+P | iPhone: Claude launches it with `-AppleTextDirection YES -NSForceRightToLeftWritingDirection YES` after the bundle id; look at the first screen | Mirrored, and the numbers still read left to right |
| R-04 | P | iPhone, same run: open Book 7 and drag from the **right** edge | It goes back |

## Part 5: the desktops

### Linux, in the normal session, not a headless one

Start `./target/out/native0.5/scala-3.9.0/gallery-gtk/gallery-gtk`. The self-test runs the shortcut's action without a key.

| # | Who | Do | Look for |
|---|---|---|---|
| L-01 | P | Open **Sections** and press Ctrl+R | "New book 1" arrives once |
| L-02 | P | Click into a field on the first screen and press Ctrl+R | Nothing is added to the list behind |
| L-03 | P | On the first screen, press Tab until "Tap this row" | An outline round the whole row |
| L-04 | P | Press Tab through the next five controls | The outline is always visible, and the screen scrolls to it |
| L-05 | P | In dark style, look at the same outline | It can still be seen |
| L-06 | P | **Pick a photo** and choose one (the self-test turns the desktop's own chooser off) | "Photo: name (N bytes)" |
| L-07 | C+P | Claude installs `dev.thicket.gallery.desktop`; tap **Notify now** and click the notification | "Opened: now", and the window comes to the front |
| L-08 | P | Scroll **Big list** fast with a touchpad | No blank rows, and no stutter |

### Mac

| # | Who | Do | Look for |
|---|---|---|---|
| D-01 | P | Open **Sections** and press ⌘R | "New book 1" arrives once |
| D-02 | P | Turn on Keyboard navigation in System Settings and press Tab to "Tap this row" | A focus ring round it, and Space taps it |
| D-03 | P | In **App lock**, tap **Lock on** and use Touch ID or the password | "Lock: on, open" |
| D-04 | P | **Save a document** and press the panel's own **Save** (no test can press it) | "Saved: thicket-gallery.txt", and the file is there |
| D-05 | C+P | Claude puts the gallery in an app bundle as `macos/links.sh` does; allow notifications, tap **Notify in 5 s**, click it | "Opened: later". If macOS refuses because of the ad hoc signature, write that down |
| D-06 | P | VoiceOver (⌘F5): go to "Tap this row" | One stop, a button, with its words |

## Part 6: start-up, memory and scrolling

Claude does these alone once the apps are installed. The phone must be unlocked, charged above 50 %, out of power saving and not
warm. Compare with the budgets in `docs/05` and the emulator figures in `docs/10` §10.9.

| # | Who | Do | Look for |
|---|---|---|---|
| S-01 | C | Android start-up: 13 times `adb shell am start -S -W -n dev.thicket.todo/example.android.MainActivity`; drop the first, median `TotalTime` | ≤ 500 ms (N-01); the emulator gave 829 |
| S-02 | C | Android memory: to-do app open 30 s, then `adb shell dumpsys meminfo dev.thicket.todo` | `TOTAL RSS` ≤ 60 MB (N-04). The emulator gave 126, PSS 22, so expect to miss: the owner then says which of the two the budget means |
| S-03 | C | Android scrolling: open `thicketgallery://big`, `dumpsys gfxinfo dev.thicket.gallery reset`, 20 quick `input swipe`s, `dumpsys gfxinfo dev.thicket.gallery` | In `HISTOGRAM`, no frames above 32 ms (N-02); note the 99th percentile |
| S-04 | C | The same on `thicketgallery://sections` | The same |
| S-05 | C | iPhone start-up: `xcrun xctrace record --template 'App Launch'` on the release to-do app, 5 times after one left out | Median to the first frame ≤ 500 ms (N-01, which names the iPhone 12) |
| S-06 | C | iPhone memory: `xctrace` with the Activity Monitor template, to-do app open 30 s | Memory ≤ 60 MB (N-04) |
| S-07 | C+P | iPhone scrolling: Claude records with the Animation Hitches template while you flick **Big list** for 20 s | No hitch above 32 ms |
| S-08 | P | iPhone: flick **Big list** hard to the end and back | No blank rows |
| S-09 | C | Android leak: note `meminfo`'s PSS, open and leave **Sections** 30 times, `am send-trim-memory dev.thicket.gallery RUNNING_CRITICAL`, and read it again | Less than 5 MB more |
| S-10 | C | Mac start-up: `xctrace` App Launch on the macOS to-do app | ≤ 300 ms (N-01), never measured |

`xctrace`'s exact arguments for a phone were not tried: see `xcrun xctrace help record` and `xctrace list templates`.

## If time is left

| # | Who | Do | Look for |
|---|---|---|---|
| Z-01 | C+P | Run the gallery's own self-test on the iPhone: `devicectl device process launch --console` with `THICKET_GALLERY_SELFTEST=1`. A person does each `DRIVE` line | Record the failures, and do not gate on them: several checks expect what `simctl` sets up |
| Z-02 | P | iPhone: in **Share**, **Share a file** to Mail or Files | The file arrives with its text |
| Z-03 | P | Android: in **Share**, **Share a file** to a real app | The same |

## Defects found while reading

- **U-1 · P1 · confirmed** · `modules/camera-apple/…/AppleCameraPreview.scala:82`, `modules/camera-android/…/AndroidCameraPreview.scala:102` ·
  A mounted preview does not start when the user grants the camera. It starts only on a mount, a change of facing or a return to
  the front, and a permission dialog is none of these on either phone. The gallery's own check works round it by unmounting and
  mounting ("a granted permission alone does not re-run it", `GalleryPreviewChecks.scala`), and neither the scaladoc nor the README says so ·
  A new user opens a camera screen, allows the camera, and sees black until they leave the app and return · Try to start again when
  `Permissions.request(Camera)` answers Granted; at least document it. I-02 shows it.
- **U-2 · P1 · suspected** · `modules/motion/…/Motion.scala:31`, `modules/motion-ios/shim/Sources/MotionShim.swift:65` ·
  `Attitude` means different things on the two phones. Android's `getOrientation` counts pitch and yaw against the right-hand rule
  and roll with it; Core Motion counts all three with it, and its values are passed on as they come. So pitch and yaw should have
  opposite signs, and roll should agree. The scaladoc promises Android's azimuth, zero at north, for every platform; iOS starts at zero
  wherever updates began (that part is confirmed by `IosMotion.scala`). `docs/09` §9.11 left this open, and after RC1 a sign cannot change ·
  Any app that uses pitch or yaw on both · M-03 and M-06 settle it; then negate pitch and yaw on iOS and say that yaw's zero differs · [API]
- **U-3 · P1 · confirmed by reading** · `AndroidCamera.scala:163`, `AndroidPickers.scala:134`, `ThicketActivity.scala:90` ·
  A photo or picked file is lost if the phone was turned meanwhile. The answer goes to the callback of the old Activity, whose owner is
  disposed and whose model is no longer on screen; the new Activity has a new model. The gallery, the to-do app, the template and the guide
  all make the model per Activity · Take a photo sideways and come back sideways · Decide before RC1: say that what waits for an answer must
  outlive the Activity and show how, or offer a way for a new Activity to take the answer · [API] if the second. A-01 shows it.
- **U-4 · P1 · confirmed** · `examples/gallery/ios/ios-app/build-app.sh:16`, `examples/ios-host/run-ios-app.sh:120`, `build.sbt:323`, `Gallery.scala:909` ·
  The gallery cannot be checked on an iPhone. Its scripts link for the simulator and install with `simctl`, and `iosNativeSettings` has no
  device target, though `ThicketNativeFlags.ios` takes one and each `build-shim.sh` has an `ios` target. And nothing in the gallery asks for
  the camera: on a phone the preview stays at "NeedsPermission(Camera)" and **Take a photo** answers "no photo taken" · Any real iPhone ·
  Add `--device` as the template has it, and a button that asks for the camera, as Location has. Not the framework, but it blocks every iPhone step.
- **U-5 · P2 · confirmed** · `site/_docs/guide/getting-started.md`, `templates/hello-thicket-android` · On Android, turning the phone makes the
  Activity again, so every `Var` made in `createApp` starts afresh. Only the screens are kept, and only with `Links`. Nothing in the guide or
  the template says so · Count to 5 in the template's app and turn the phone: it says 0 · A short guide page, and the template keeping its
  count through `saved` or outside the Activity.

## Not looked at

- The HTTP examples, the cookbook and the renderers line by line; the Mac's and GTK's pickers beyond what their checks claim.
- `https://` links: they need a website that names the app.
- iPad, Android before 13, and a phone without Google's TalkBack.
- Core Motion's signs come from knowledge of Apple's API, not from its documentation or a device; that is why U-2 is suspected.
- No command here was run. `devicectl`, `xctrace` and `cmd locale` may need other arguments on the versions in use.
