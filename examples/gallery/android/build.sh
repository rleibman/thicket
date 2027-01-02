#!/usr/bin/env bash
# Builds the gallery's Scala half with sbt, hands the JARs to Gradle, installs and launches.
#   ./build.sh                    assemble the release APK, install and launch if a device is attached
#   SELFTEST=1 ./build.sh         ...and run the gallery self-test, printing its checks
# The self-test's verdict is the exit status: 0 only on "ALL CHECKS PASSED".
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-$(cs java-home --jvm temurin:25)}"
export PATH="$ANDROID_HOME/platform-tools:$JAVA_HOME/bin:$PATH"

"$root/modules/renderer-android/setup.sh" >/dev/null

echo "== sbt: building the Scala JARs =="
# One argument, `;`-separated: the sbt CI installs joins separate arguments with a space.
(cd "$root" && sbt --error "coreJVM/package; effectZioJVM/package; servicesJVM/package; servicesAndroid/package; sqliteJVM/package; sqliteAndroid/package; locationJVM/package; locationAndroid/package; notificationsJVM/package; notificationsAndroid/package; motionJVM/package; motionAndroid/package; cameraJVM/package; cameraAndroid/package; httpChecksJVM/package; httpAndroid/package; rendererAndroid/package; gallerySharedJVM/package; galleryAndroid/package" >/dev/null)

# The version and the Scala version, asked rather than assumed: both are in the jar paths.
vers=$(cd "$root" && sbt --error "print coreJVM/version; print coreJVM/scalaVersion" 2>/dev/null | tr -d '\r' | sed $'s/\x1b\\[[0-9;]*[A-Za-z]//g' | grep -E '^[0-9]' | tail -2)
ver=$(sed -n 1p <<<"$vers")
sv=$(sed -n 2p <<<"$vers")
[ -n "$ver" ] && [ -n "$sv" ] || { echo "could not read the versions from sbt" >&2; exit 1; }
echo "   version $ver, Scala $sv"

mkdir -p "$here/app/libs"
rm -f "$here"/app/libs/*.jar
for module in thicket-core thicket-effect-zio thicket-services thicket-services-android \
              thicket-sqlite thicket-sqlite-android thicket-location thicket-location-android \
              thicket-notifications thicket-notifications-android \
              thicket-motion thicket-motion-android thicket-camera thicket-camera-android \
              http-checks thicket-http-android \
              thicket-renderer-android thicket-gallery-shared gallery-android; do
  # sbt 2 publishes artifacts as symlinks into a content-addressed store, hence readlink.
  src=$(readlink -f "$root/target/out/jvm/scala-$sv/$module/${module}_3-$ver.jar")
  cp "$src" "$here/app/libs/$module.jar"
  printf "   %-34s %8d bytes\n" "$module.jar" "$(stat -c%s "$here/app/libs/$module.jar")"
done

# The gallery names its image by the path every host uses; on Android that path is resolved
# in the APK's assets.
mkdir -p "$here/app/src/main/assets/docs/assets"
cp "$root/docs/assets/thicket-logo.png" "$here/app/src/main/assets/docs/assets/"

echo "== gradle: assembling the APK =="
# Only the APK built now: an older one of the other variant must not be the one installed.
rm -rf "$here/app/build/outputs/apk"
(cd "$here" && ./gradlew "${1:-assembleRelease}" --no-daemon -q)

apk=$(ls "$here"/app/build/outputs/apk/*/*.apk)
echo "== APK: $(stat -c%s "$apk") bytes =="

if ! adb get-state >/dev/null 2>&1; then
  [ -z "${SELFTEST:-}" ] || { echo "FAIL: a self-test was asked for, and no device or emulator is attached" >&2; exit 1; }
  echo "(no device/emulator attached; skipping install)"
  exit 0
fi
adb install -r -g "$apk" >/dev/null
adb shell am force-stop dev.thicket.gallery
pkg=dev.thicket.gallery
activity=$pkg/example.gallery.android.GalleryActivity
if [ -n "${SELFTEST:-}" ]; then
  # `install -g` granted every permission; the self-test asks for this one through the system's dialog, so it starts
  # revoked and with no "don't ask again" left from an earlier run.
  adb shell pm revoke $pkg android.permission.POST_NOTIFICATIONS
  adb shell pm clear-permission-flags $pkg android.permission.POST_NOTIFICATIONS user-set user-fixed
  # What the pickers' checks pick: the gallery's logo as a photo in the media store, a text file in Downloads; and no
  # file left where the save check writes.
  # Touched, because push keeps the file's own date and the check taps the newest photo: one another app left would win.
  adb push "$root/docs/assets/thicket-logo.png" /sdcard/Pictures/thicket-test.png >/dev/null
  adb shell touch /sdcard/Pictures/thicket-test.png
  printf 'a test document\n' >"$here/app/build/thicket-test.txt"
  adb push "$here/app/build/thicket-test.txt" /sdcard/Download/thicket-test.txt >/dev/null
  adb shell rm -f /sdcard/Download/thicket-gallery.txt
  adb shell content call --uri content://media/ --method scan_volume --arg external_primary >/dev/null
fi
adb logcat -c
# The PIN the app lock's checks set, and take away again however the run ends: a device left with one asks for it.
pin=2580
pin_is_set=0
clear_pin() {
  [ "$pin_is_set" = 1 ] || return 0
  adb shell locksettings clear --old $pin >/dev/null && pin_is_set=0
}
# And the network they take away.
network_is_off=0
network_on() {
  [ "$network_is_off" = 1 ] || return 0
  adb shell cmd connectivity airplane-mode disable && network_is_off=0
}
# The device's clock now: the vibrator's history outlives a run, so only taps recorded after this count.
started_at=$(adb shell "date '+%m-%d %H:%M:%S'" | tr -d '\r')
# The self-test's HTTP checks talk to examples/http/server.py on this machine's loopback, which `adb reverse` makes
# the emulator's 127.0.0.1 too. Nothing leaves the machine.
httparg=()
if [ -n "${SELFTEST:-}" ]; then
  portfile=$(mktemp)
  python3 "$root/examples/http/server.py" "$portfile" 2>"$here/app/build/http-server.log" &
  server=$!
  trap 'clear_pin || true; network_on || true; kill $server 2>/dev/null || true; adb reverse --remove-all >/dev/null 2>&1 || true; rm -f "$portfile"' EXIT
  for _ in $(seq 1 50); do [ -s "$portfile" ] && break; sleep 0.1; done
  [ -s "$portfile" ] || { echo "the HTTP test server did not start" >&2; exit 1; }
  port=$(cat "$portfile")
  adb reverse "tcp:$port" "tcp:$port" >/dev/null
  httparg=(--ei httptest "$port")
fi
# A fresh task: a permission dialog left in the old one by an aborted run would otherwise come back to the front and
# swallow this launch, so the self-test never starts.
adb shell am start -W --activity-clear-task -n $activity ${SELFTEST:+--ez selftest true} "${httparg[@]}" >/dev/null
echo "== installed and launched =="
[ -n "${SELFTEST:-}" ] || exit 0

# Taps a button of the system's permission dialog, found by its id in a uiautomator dump, as a user would. The dialog
# may not be up yet at the first dump, so finding nothing is not an error here (set -e would make it one).
# Taps the first node of a uiautomator dump whose attributes match the regex, as a user would. The screen may not be up
# yet at the first dump, so finding nothing is not an error here (set -e would make it one).
tap_ui() { # attribute regex
  local re=$1 b
  for _ in $(seq 1 30); do
    adb shell rm -f /sdcard/thicket-ui.xml
    adb shell uiautomator dump /sdcard/thicket-ui.xml >/dev/null 2>&1 || true
    b=$(adb shell cat /sdcard/thicket-ui.xml 2>/dev/null | tr '>' '\n' | grep -E "$re" \
      | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' | head -1 || true)
    if [ -n "$b" ]; then
      read -r x1 y1 x2 y2 <<<"$b"
      adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
      echo "   (build.sh) tapped $re"
      return 0
    fi
    sleep 0.5
  done
  echo "   (build.sh) nothing matching $re on screen"
}

open_notice() { # title
  adb shell cmd statusbar expand-notifications
  tap_ui "text=\"$1\""
}

# A button of the system's permission dialog, by its id.
tap_dialog() { tap_ui "resource-id=\"com.android.permissioncontroller:id/$1\""; }

# The documents UI opens wherever it was last: go to Downloads, where build.sh put the test file, through the roots
# drawer's own entry (the breadcrumb says "Downloads" too), and let the drawer finish closing before the next tap.
to_downloads() {
  tap_ui 'content-desc="Show roots"'
  tap_ui 'text="Downloads" resource-id="android:id/title"'
  sleep 2
}

# Save in the documents UI: a tap that lands while it is still animating is lost, so tap until it has gone.
save_doc() {
  to_downloads
  for _ in 1 2 3; do
    tap_ui 'resource-id="android:id/button1"'
    sleep 2
    adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -q documentsui || return 0
  done
  echo "   (build.sh) the save screen is still up"
}

# The system's prompt has the focus, and has finished coming up.
await_prompt() {
  for _ in $(seq 1 40); do
    if adb shell dumpsys window | grep -q 'mCurrentFocus=.*BiometricPrompt'; then sleep 1; return 0; fi
    sleep 0.25
  done
  echo "   (build.sh) no prompt for the owner came up: $(adb shell dumpsys window | grep mCurrentFocus)"
}

# What the self-test asks for with "[gallery] DRIVE <action>": what only the system or the user can do.
drive() {
  case $1 in
    home) adb shell input keyevent KEYCODE_HOME ;;
    front) adb shell am start -n $activity --activity-reorder-to-front >/dev/null ;;
    deny) tap_dialog permission_deny_button ;;
    allow) tap_dialog permission_allow_button ;;
    # "geo <lon> <lat>": the emulator's GPS reports there. The two numbers are split into two arguments on purpose.
    geo\ *) adb emu geo fix ${1#geo } >/dev/null ;;
    # "accel x:y:z" and "gyro x:y:z": the emulator's accelerometer and gyroscope report these from now on.
    accel\ *) adb emu sensor set acceleration "${1#accel }" >/dev/null ;;
    gyro\ *) adb emu sensor set gyroscope "${1#gyro }" >/dev/null ;;
    # The pickers: the photo build.sh put in the media store, the document in Downloads, and Save there; back cancels.
    pick-photo) tap_ui 'content-desc="Photo taken on' ;;
    open-doc) to_downloads; tap_ui 'text="thicket-test.txt"' ;;
    save-doc) save_doc ;;
    back) adb shell input keyevent KEYCODE_BACK ;;
    # The App lock and connection section. `adb` does not go through the network it turns off.
    network-off) network_is_off=1; adb shell cmd connectivity airplane-mode enable ;;
    network-on) network_on ;;
    pin-set) adb shell locksettings set-pin $pin >/dev/null && pin_is_set=1 ;;
    pin-clear) clear_pin ;;
    pin) await_prompt && adb shell input text $pin && adb shell input keyevent KEYCODE_ENTER ;;
    pin-cancel) await_prompt && adb shell input keyevent KEYCODE_BACK ;;
    # The Notifications section: the shade, and the notification in it.
    open-notice\ *) open_notice "${1#open-notice }" ;;
    # The camera app's capture screen: the shutter, then Done on its review screen.
    photo) tap_ui 'resource-id="com.android.camera2:id/shutter_button"'; tap_ui 'resource-id="com.android.camera2:id/done_button"' ;;
    # The system's share sheet: the gallery's own share target in it.
    share-pick) tap_ui 'text="Thicket gallery inbox"' ;;
    *) echo "   (build.sh) unknown action $1" ;;
  esac
}

# Wait for the verdict rather than a fixed sleep: the checks are spread over main-loop turns. Meanwhile, act on each
# DRIVE line once, in order.
done_drives=0
for _ in $(seq 1 180); do
  current=$(adb logcat -d -s thicket 2>/dev/null | tr -d '\r')
  mapfile -t drives < <(sed -n 's/.*\[gallery\] DRIVE //p' <<<"$current")
  while [ "$done_drives" -lt "${#drives[@]}" ]; do
    echo "   (build.sh) ${drives[$done_drives]}"
    drive "${drives[$done_drives]}"
    done_drives=$((done_drives + 1))
  done
  if grep -qE '\[gallery\] (ALL CHECKS PASSED|[0-9]+ CHECK)' <<<"$current"; then break; fi
  sleep 1
done

# Back at the root finishes the Activity: the app's terminate hook runs, and says so.
adb shell input keyevent KEYCODE_BACK
for _ in $(seq 1 10); do
  adb logcat -d -s thicket 2>/dev/null | grep -q '\[gallery\] TERMINATED' && break
  sleep 0.5
done
log=$(adb logcat -d -s thicket 2>/dev/null | tr -d '\r' | sed -n 's/.*\[gallery\]/[gallery]/p')
echo "$log"
verdict=0
grep -q '\[gallery\] ALL CHECKS PASSED' <<<"$log" || verdict=1
# Checks sit inside searches for a widget, and vanish with it. Raise this when you add some.
expected=172
passed=$(grep -c '\[gallery\] ok  ' <<<"$log" || true)
[ "$passed" -ge "$expected" ] || { echo "FAIL: $passed checks passed, and there are $expected"; verdict=1; }
grep -q '\[gallery\] TERMINATED' <<<"$log" || { echo "FAIL: Back did not run the terminate hook"; verdict=1; }
# The document the save check wrote, read back from Downloads: evidence from outside the app.
if [ -n "${SELFTEST:-}" ]; then
  if [ "$(adb shell cat /sdcard/Download/thicket-gallery.txt 2>/dev/null | tr -d '\r')" = "Saved from the Thicket gallery" ]
  then echo "ok: Downloads/thicket-gallery.txt holds what the gallery saved"
  else echo "FAIL: Downloads/thicket-gallery.txt does not hold what the gallery saved"; verdict=1; fi
fi
# The Clipboard and haptics section's tap, as the system's vibrator recorded it: evidence from outside the app.
if [ -n "${SELFTEST:-}" ]; then
  taps=$(adb shell dumpsys vibrator_manager | tr -d '\r' |
    grep 'dev.thicket.gallery' | grep 'performHapticFeedback' |
    awk -v since="$started_at" '{ if (($1 " " $2) >= since) n++ } END { print n + 0 }')
  if [ "$taps" -gt 0 ]; then echo "ok: the vibrator played $taps of the gallery's haptic taps"
  else echo "FAIL: the vibrator recorded none of the gallery's haptic taps since $started_at"; verdict=1; fi
fi
# The self-test asked for a notification 90 s on. The app is installed again, which takes its alarms away, and its
# process ended: Thicket's receiver must have set the alarm again, and the tap must start the app and be heard.
if [ -n "${SELFTEST:-}" ]; then
  adb install -r -g "$apk" >/dev/null
  sleep 3
  adb shell am kill $pkg
  running=$(adb shell pidof $pkg || true)
  for _ in $(seq 1 120); do
    adb shell dumpsys notification --noredact | grep -q 'Kept over an update' && break
    sleep 1
  done
  adb shell am kill $pkg
  open_notice 'Kept over an update'
  for _ in $(seq 1 20); do
    heard=$(adb logcat -d -s System.out 2>/dev/null | grep -c 'opened notification kept' || true)
    [ "$heard" -gt 0 ] && break
    sleep 1
  done
  if [ "$heard" = 1 ] && [ -z "$running" ]
  then echo "ok: a notification outlived an update of the app, and the tap that started the app was heard"
  else echo "FAIL: the notification kept over an update was heard $heard times (running before: '${running:-no}')"; verdict=1; fi
fi
# Links to the gallery, from outside it, and its screens after Android has closed it in the background.
if [ -n "${SELFTEST:-}" ]; then
  shows() { # text in the title bar or on the page, exactly; waits for it
    for _ in $(seq 1 15); do
      adb shell uiautomator dump /sdcard/thicket-ui.xml >/dev/null 2>&1 || true
      adb shell cat /sdcard/thicket-ui.xml 2>/dev/null | grep -q "\(text\|content-desc\)=\"$1\"" && return 0
      sleep 0.5
    done
    return 1
  }
  link() { adb shell am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "thicketgallery://$1" >/dev/null 2>&1; }
  icon() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $activity >/dev/null 2>&1; }
  back() { adb shell input keyevent KEYCODE_BACK; sleep 1; }
  says() { # what, command...
    local what=$1; shift
    if "$@"; then echo "ok: $what"; else echo "FAIL: $what"; verdict=1; fi
  }
  adb shell am force-stop $pkg
  icon
  says "the gallery starts at its first screen" shows "More options"
  link sections
  says "a link followed while it runs opens its screen" shows "Sections"
  link book/7
  says "and another on top of that" shows "Book 7"
  link nowhere
  says "a link it does not know changes nothing" shows "Book 7"
  first=$(adb shell pidof $pkg | tr -d '\r' || true)
  adb shell input keyevent KEYCODE_HOME
  sleep 2
  adb shell am kill $pkg
  sleep 1
  gone=$(adb shell pidof $pkg | tr -d '\r' || true)
  icon
  says "closed by Android in the background (process ${first:-none}, then ${gone:-none}), it opens where it was" \
    eval '[ -n "$first" ] && [ -z "$gone" ] && shows "Book 7"'
  back
  says "with the screen under it" shows "Sections"
  back
  says "and the first one under that" shows "More options"
  adb shell am force-stop $pkg
  link book/9
  says "a link starts the gallery when it is not running" shows "Book 9"
  back
  says "and Back goes to its first screen" shows "More options"
fi
exit $verdict
