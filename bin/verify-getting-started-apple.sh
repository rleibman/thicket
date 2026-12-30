#!/usr/bin/env bash
# Does the Apple getting-started actually work? The macOS and iOS counterpart of
# bin/verify-getting-started.sh, and it needs a Mac with Xcode.
#
# Publishes the framework locally — including thicket-renderer-apple, whose jar now carries the
# Swift shim (#41) — copies templates/hello-thicket-macos and templates/hello-thicket-ios
# outside this repo, and builds and runs each against the published artefacts. Building inside
# the repo would resolve the modules as project dependencies and prove nothing about what a
# stranger gets.
#
# "It came up" is measured, not assumed:
#   macOS  the app is still running after 10s, it owns a window, and no crash report appeared;
#   iOS    the app is still running in the simulator after 10s (ios-app/build-app.sh checks);
#   iPhone the same app links for the device SDK and `vtool` says platform IOS. Not signed, not
#          run: that needs a signing identity and a phone.
#
# Two modes, as in bin/verify-getting-started.sh:
#   bin/verify-getting-started-apple.sh ["iPhone 17"]                  publishes this checkout
#   THICKET_VERSION=0.2.0 bin/verify-getting-started-apple.sh [...]    a release, from Maven
#                                                                     Central alone
# In the second nothing is published, sbt gets an empty coursier cache, Ivy home and global
# base, and the script fails unless every thicket jar the builds used came from repo1.maven.org.
set -euo pipefail

cd "$(dirname "$0")/.."
root=$(pwd)
work=$(mktemp -d)
# The builds leave an sbt server running in each copy of a template; one that is still writing
# makes the rm fail ("Directory not empty", measured), and the script with it.
cleanup() {
  local d
  for d in "$work/mac" "$work/ios"; do
    [ ! -d "$d" ] || (cd "$d" && sbt --error shutdown >/dev/null 2>&1) || true
  done
  # The server can still be writing after its shutdown has returned (#186): try again for 15 s. A folder left
  # behind is not a failed check.
  for _ in $(seq 30); do
    rm -rf "$work" ${server_dir:+"$server_dir"} 2>/dev/null && return
    sleep 0.5
  done
  echo "left behind: $work" >&2
}
trap cleanup EXIT
device="${1:-iPhone 17}"

if [ -n "${THICKET_VERSION:-}" ]; then
  ver="$THICKET_VERSION"
  echo "== a released version, $ver: resolving from Maven Central only =="
  export COURSIER_CACHE="$work/coursier"
  export SBT_OPTS="${SBT_OPTS:-} -Dsbt.ivy.home=$work/ivy -Dsbt.global.base=$work/sbt-global -Dsbt.boot.directory=$HOME/.sbt/boot"
  # The server's socket lives under the global base, and macOS's $TMPDIR is long enough that
  # the socket path passes the 104-byte limit ("socket file absolute path too long" —
  # measured). sbt's own suggested fix: a short server directory.
  server_dir=$(mktemp -d /tmp/thk.XXXXXX)
  export SBT_GLOBAL_SERVER_DIR="$server_dir"
else
  echo "== publishing the framework locally (needs Xcode: the renderer's jar carries the Swift shim) =="
  for t in coreNative rendererApple sbtThicket; do
    sbt --error "$t/publishLocal"
  done

  # The version, wherever it is on the line. sbt's thin client surrounds it with "[success]"
  # lines and terminal escape sequences, and under the CI runner an escape *precedes* the
  # version on its own line — so escapes are stripped and the version matched anywhere, not
  # at the start. `|| true`: under `pipefail` a grep that finds nothing would otherwise end the
  # script silently, before the message below could say why.
  version_of() {
    sbt --error "print $1/version" | tr -d '\r' | sed $'s/\x1b\\[[0-9;]*[A-Za-z]//g' |
      grep -oE '[0-9]+\.[0-9]+\.[0-9]+[^[:space:]]*' | tail -1 || true
  }
  ver=$(version_of coreNative)
  pluginver=$(version_of sbtThicket)
  [ -n "$ver" ] || { echo "FAIL: could not read the version from sbt" >&2; exit 1; }
  # The plugin puts its own version on the dependencies it adds; one build makes both, so they
  # agree — checked, because the failure would be a resolution error in someone else's project.
  [ "$ver" = "$pluginver" ] || { echo "FAIL: framework $ver but sbt-thicket $pluginver" >&2; exit 1; }
  echo "== version $ver =="
fi

# In released mode: every thicket jar the builds used must have come from Maven Central, and
# the ones named must be among them.
from_central() {
  [ -n "${THICKET_VERSION:-}" ] || return 0
  local jars m
  jars=$(find "$COURSIER_CACHE" -path '*/net/leibman/*' -name "*-$ver.jar" ! -name '*-sources.jar' ! -name '*-javadoc.jar')
  echo "$jars" | sed -E 's|.*/https/([^/]+)/.*/([^/]+)$|== resolved \2 from \1|'
  for m in "$@"; do
    echo "$jars" | grep -q "/https/repo1.maven.org/maven2/net/leibman/$m/$ver/" ||
      { echo "FAIL: $m $ver was not downloaded from Maven Central" >&2; exit 1; }
  done
  if echo "$jars" | grep -v '/https/repo1.maven.org/' | grep -q .; then
    echo "FAIL: a thicket jar came from somewhere other than Maven Central" >&2; exit 1
  fi
}

# --- macOS -------------------------------------------------------------------------------
cp -r templates/hello-thicket-macos "$work/mac"
cd "$work/mac"
echo "== macOS: building the template outside the repo, against the published jars =="
THICKET_VERSION="$ver" sbt --error nativeLink
bin=$(find . -type f -name hello-thicket -perm -u+x | head -1)
[ -n "$bin" ] || { echo "no binary produced" >&2; exit 1; }
echo "== binary: $(stat -f%z "$bin") bytes =="

crashes_before=$(ls ~/Library/Logs/DiagnosticReports 2>/dev/null | grep -c '^hello-thicket' || true)
"$bin" >"$work/mac-run.log" 2>&1 &
pid=$!

# A window owned by the process. Owner PIDs are visible to anyone; titles only with
# screen-recording permission, so they are reported when available rather than required.
# *All* windows, not only on-screen ones: under a CI runner the display may be asleep or the
# session locked, and then nothing is on screen — measured, the first CI run listed none for
# an app that was up. Layer 0 still includes the app's menu-bar strips (1728x33, one per
# display or space — measured), so the window counted is the one the template asked for:
# 320 wide and at least 160 tall (its content, plus a title bar).
cat >"$work/windows.swift" <<'SWIFT'
import CoreGraphics
let pid = Int(CommandLine.arguments[1])!
let all = CGWindowListCopyWindowInfo(.optionAll, kCGNullWindowID) as? [[String: Any]] ?? []
func size(_ w: [String: Any]) -> (Double, Double) {
  let b = w[kCGWindowBounds as String] as? [String: Any] ?? [:]
  return ((b["Width"] as? Double) ?? 0, (b["Height"] as? Double) ?? 0)
}
let mine = all.filter {
  guard ($0[kCGWindowOwnerPID as String] as? Int) == pid, ($0[kCGWindowLayer as String] as? Int) == 0 else { return false }
  let (w, h) = size($0)
  return abs(w - 320) <= 2 && h >= 160
}
print("windows=\(mine.count) sizes=\(mine.map { size($0) }) titles=\(mine.compactMap { $0[kCGWindowName as String] as? String })")
SWIFT
# Polled, not read once after a fixed wait: under load the window took longer than the 10 s
# this used to sleep, and a CI run on main read windows=0 for an app that was coming up
# (run 40593045032, #112). Compiled once, because `swift script.swift` compiles on every call,
# seconds under load. Up to 60 s; the first poll that finds the window ends the wait.
xcrun swiftc -O "$work/windows.swift" -o "$work/windows" 2>/dev/null || true
windows="windows=?"
for _ in $(seq 1 30); do
  if ! kill -0 "$pid" 2>/dev/null; then
    echo "FAIL: the macOS app exited before showing its window" >&2; cat "$work/mac-run.log" >&2; exit 1
  fi
  windows=$("$work/windows" "$pid" 2>/dev/null || echo "windows=?")
  case "$windows" in windows=0*|windows=\?*) sleep 2 ;; *) break ;; esac
done
kill "$pid" 2>/dev/null || true
echo "== macOS: $windows =="
case "$windows" in
  windows=0*|windows=\?*) echo "FAIL: the macOS app has no window" >&2; exit 1 ;;
esac
crashes_after=$(ls ~/Library/Logs/DiagnosticReports 2>/dev/null | grep -c '^hello-thicket' || true)
[ "$crashes_after" = "$crashes_before" ] || { echo "FAIL: a crash report appeared" >&2; exit 1; }
if grep -qiE "Unhandled signal|uncaught|Fatal error" "$work/mac-run.log"; then
  echo "FAIL: the macOS app reported a problem:" >&2; cat "$work/mac-run.log" >&2; exit 1
fi
from_central sbt-thicket_sbt2_3 thicket-core_native0.5_3 thicket-renderer-apple_native0.5_3
echo "PASS: macOS — outside the repo, it resolves, links and runs against $ver${THICKET_VERSION:+ from Maven Central}"

# --- iOS simulator -----------------------------------------------------------------------
cd "$root"
cp -r templates/hello-thicket-ios "$work/ios"
echo "== iOS: building the template outside the repo, and running it on '$device' =="
THICKET_VERSION="$ver" "$work/ios/ios-app/build-app.sh" "$device"
from_central sbt-thicket_sbt2_3 thicket-core_native0.5_3 thicket-renderer-apple_native0.5_3
echo "PASS: iOS simulator — outside the repo, it resolves, links and runs against $ver${THICKET_VERSION:+ from Maven Central}"

# --- iPhone (built, not signed or run) ------------------------------------------------------
if [ -n "${THICKET_VERSION:-}" ] &&
  ! find "$COURSIER_CACHE" -name "thicket-renderer-apple_native0.5_3-$ver.jar" -exec unzip -l {} \; | grep -q 'thicket-apple/ios/'; then
  echo "SKIP: iPhone — release $ver has no device slice of the Swift shim"
  exit 0
fi
echo "== iPhone: building the same template for the device SDK =="
THICKET_VERSION="$ver" THICKET_SIGN_IDENTITY= THICKET_DEVICE= "$work/ios/ios-app/build-app.sh" --device
# Asked of the binary, not assumed from the flags: a simulator build says IOSSIMULATOR.
built="$work/ios/ios-app/build/HelloThicket.app/HelloThicket"
xcrun vtool -show-build "$built"
xcrun vtool -show-build "$built" | grep -qE 'platform IOS$' ||
  { echo "FAIL: the iPhone build is not an iOS device binary" >&2; exit 1; }
echo "PASS: iPhone — outside the repo, it resolves and links for the device SDK against $ver (not signed, not run)"
