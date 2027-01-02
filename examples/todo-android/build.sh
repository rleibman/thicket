#!/usr/bin/env bash
# Builds the Scala half with sbt, hands the JAR to Gradle, installs and launches.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-$(cs java-home --jvm temurin:25)}"
export PATH="$ANDROID_HOME/platform-tools:$JAVA_HOME/bin:$PATH"

"$root/modules/renderer-android/setup.sh" >/dev/null

echo "== sbt: building the Scala JARs =="
# Gradle needs the whole runtime classpath, not just the example's own classes, and sbt 2
# has no usable classpath export (it prints CAS placeholders). So package each module and
# collect the jars. scala3-library is left to Gradle's own dependency.
# One argument, `;`-separated: the sbt CI installs joins separate arguments with a space.
(cd "$root" && sbt --error "coreJVM/package; rendererAndroid/package; examplesSharedJVM/package; todoAndroid/package" >/dev/null)

# Ask for the version rather than globbing for it. The version is git-derived and contains
# the commit sha, so every commit leaves a differently-named jar in the same directory and
# they accumulate: the old `*[0-9T].jar` glob matched one jar per commit built, `readlink`
# returned the lot newline-separated, and `cp` failed with a path containing a newline. An
# mtime heuristic would work until two builds landed in the same second; this is exact.
# The Scala version too: it is in the jar path, and hard-coding it broke on every Scala bump.
vers=$(cd "$root" && sbt --error "print coreJVM/version; print coreJVM/scalaVersion" 2>/dev/null | tr -d '\r' | sed $'s/\x1b\\[[0-9;]*[A-Za-z]//g' | grep -E '^[0-9]' | tail -2)
ver=$(sed -n 1p <<<"$vers")
sv=$(sed -n 2p <<<"$vers")
[ -n "$ver" ] && [ -n "$sv" ] || { echo "could not read the project version from sbt" >&2; exit 1; }
echo "   version $ver, Scala $sv"

mkdir -p "$here/app/libs"
rm -f "$here"/app/libs/*.jar
for module in thicket-core thicket-renderer-android thicket-examples-shared todo-android; do
  # sbt 2 publishes artifacts as symlinks into a content-addressed store, hence readlink.
  src=$(readlink -f "$root/target/out/jvm/scala-$sv/$module/${module}_3-$ver.jar")
  cp "$src" "$here/app/libs/$module.jar"
  printf "   %-34s %8d bytes\n" "$module.jar" "$(stat -c%s "$here/app/libs/$module.jar")"
done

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
adb shell am force-stop dev.thicket.todo
adb logcat -c
adb shell am start -W -n dev.thicket.todo/example.android.MainActivity \
  ${SELFTEST:+--ez selftest true} >/dev/null
echo "== installed and launched =="
[ -n "${SELFTEST:-}" ] || exit 0

# The self-test's verdict is the exit status. It is logged after every check, the posted ones too, so once it is there
# the log is whole. A crash logs none.
for _ in $(seq 1 60); do
  log=$(adb logcat -d -s thicket AndroidRuntime:E System.err:W 2>/dev/null | tr -d '\r' || true)
  grep -qE 'ALL CHECKS PASSED|CHECK\(S\) FAILED|FATAL EXCEPTION' <<<"$log" && break
  sleep 0.5
done
sed -n 's/.*\[selftest\]/[selftest]/p' <<<"$log"
# Checks sit inside searches for a widget, and vanish with it. Raise this when you add some.
expected=84
passed=$(grep -c '\[selftest\] ok  ' <<<"$log" || true)
verdict=0
grep -q '\[selftest\] ALL CHECKS PASSED' <<<"$log" || { echo "FAIL: the self-test did not say that all checks passed"; verdict=1; }
[ "$passed" -ge "$expected" ] || { echo "FAIL: $passed checks passed, and there are $expected"; verdict=1; }
if grep -qE 'FATAL EXCEPTION|uncaught exception|\[selftest\] FAIL' <<<"$log"; then
  echo "FAIL:"; grep -E 'FATAL EXCEPTION|uncaught exception|\[selftest\] FAIL' -A8 <<<"$log" | head -30; verdict=1
fi
exit $verdict
