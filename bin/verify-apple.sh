#!/usr/bin/env bash
# Build both Apple shims and run every Apple self-test, on a Mac with Xcode (#45, #46).
#
#   bin/verify-apple.sh [device]          device defaults to 'thicket-tests', an iPhone 17
#                                          simulator of this script's own, created if it is missing
#
# The Swift in modules/renderer-apple/shim is otherwise only ever *written* on Linux: nothing
# there can compile it, and #49 shipped a call to a helper that did not exist because of it.
# This is the one command that compiles it and then asks the real toolkits what they drew.
#
# Every step runs even when an earlier one fails — one run should show everything that is
# broken, not the first thing — and the summary at the end is the result. Exit status is
# non-zero if any step failed. Logs, the simulator screenshots and the summary are left in
# target/apple-verify/ (CI uploads that directory).
#
# Steps, in order:
#   toolchain      xcrun swiftc / xcodebuild versions, recorded with the result
#   shim-macos     compile Shim+AppKit.swift (build-shim.sh macos)
#   shim-ios       compile Shim+UIKit.swift  (build-shim.sh ios-sim)
#   shim-device    compile thicket-services-apple's `device` library, macOS and simulator (#114)
#   shim-motion    compile thicket-motion-ios's Swift library, simulator only (#120)
#   shim-pickers   compile thicket-services-apple's `pickers` library, macOS and simulator (#125)
#   shim-camera    compile thicket-camera-apple's `camera` library, simulator only (#129)
#   shim-preview   compile thicket-camera-apple's `preview` library, macOS and simulator (#148)
#   shim-iphoneos  compile every Swift library for an iPhone (build-shim.sh ios; http-apple too) (#161)
#   abi            shim-gen's consistency checks: ABI, C header, Scala externs, both shims
#   services       thicket-services-apple's tests: its directories, and the real Keychain (#108)
#   link           sbt nativeLink for the six Apple apps, after deleting their old outputs
#   macos-gallery  THICKET_GALLERY_SELFTEST=1 gallery-macos, twice: its secret stored, then kept;
#                  after each, pbpaste must read its last copy (the user's text is put back)
#   macos-links    links to the gallery, from outside it: starting it, and while it runs
#   macos-todo     THICKET_SELFTEST=1 todo-macos
#   macos-lazy     THICKET_LAZYTEST=1 todo-macos: 10 000 rows, virtualised and freed
#   ios-gallery    the gallery on the simulator (examples/gallery/ios/ios-app/build-app.sh): it
#                  opens Settings over the gallery and answers its notifications alert through an
#                  XCUITest (examples/ios-host/tapper), which also answers its photo picker, document
#                  picker and save dialog (#125); then simctl pbpaste must read its last copy
#   ios-todo       the todo app on the simulator (examples/todo-apple/ios/ios-app/build-app.sh)
#   ios-lazy       the 10 000-row probe on the simulator
#   fit            ContentFit measured on both toolkits (shim/run-fit-harness.sh)
#   http-macos     examples/http/selftest.sh macos: URLSessionBackend against a local server, the
#                  checks Linux and Android run too (#112)
#   http-ios       the same on the simulator
#   getting-started  bin/verify-getting-started-apple.sh: publish locally, build and run the
#                  macOS and iOS templates from outside the repository
#
# Every iOS step starts from a freshly booted simulator: a SIMCTL_CHILD_ variable keeps its
# first value for the whole boot session, so without a reboot one app's mode leaks into the
# next launch (docs/decisions.md, #22). One whose simulator crashes is run once more (#200).
#
# The macOS self-tests open real windows, so this must run in a logged-in GUI session — for
# the CI runner that means a LaunchAgent, not a LaunchDaemon. See .github/workflows/apple.yml.
set -uo pipefail

[ "$(uname -s)" = Darwin ] || { echo "bin/verify-apple.sh needs macOS with Xcode" >&2; exit 2; }

# One heavy run at a time on a Mac that is shared: with another project's tests, or with a CI job
# while this is run by hand (both use the same simulator, and the second one fails). Taken only
# where the file exists: `touch ~/.mac-heavy.lock` turns it on.
lock="$HOME/.mac-heavy.lock"
if [ -e "$lock" ] && [ -z "${THICKET_MAC_LOCKED:-}" ]; then
  echo "== taking $lock, or waiting for the run that has it =="
  THICKET_MAC_LOCKED=1 exec lockf -k -n "$lock" "$0" "$@"
fi
# A CI job cancelled while it waits leaves its lockf behind, which would start the tests later with
# nobody reading them. Its parent is gone by then, so launchd (1) has adopted it: stop there.
if [ -n "${THICKET_MAC_LOCKED:-}" ] && [ "$(ps -o ppid= -p "$PPID" | tr -d ' ')" = 1 ]; then
  echo "whoever started this run is gone (a cancelled CI job?); not running" >&2
  exit 1
fi

cd "$(dirname "$0")/.."
root=$(pwd)
device="${1:-thicket-tests}"
# Its own simulator rather than a stock one: Xcode's can be deleted or in use by something else
# (the stock iPhone 17 was deleted halfway through a run, 2026-12-28).
if [ "$device" = thicket-tests ] && ! xcrun simctl list devices available | grep -qF "    $device ("; then
  echo "== creating the simulator $device =="
  xcrun simctl create "$device" "iPhone 17" || exit 2
fi
out="$root/target/apple-verify"
rm -rf "$out" && mkdir -p "$out"

results=()
failed=0
crashes=0 # of the simulator, in the step being run

# Scala Native links need more than sbt's default 1 GB heap; a caller's own setting wins.
: "${SBT_OPTS:=-Xms1g -Xmx4g}"
export SBT_OPTS

# run <name> <command...>: run a step, log it to $out/<name>.log, record PASS/FAIL and time.
run() {
  local name=$1; shift
  local log="$out/$name.log" start end status
  echo "== $name =="
  crashes=0
  start=$(date +%s)
  if "$@" >"$log" 2>&1; then status=PASS; else status=FAIL; failed=$((failed + 1)); fi
  end=$(date +%s)
  results+=("$(printf '%-14s %-4s %4ss' "$name" "$status" $((end - start)))$([ $crashes = 0 ] || echo "  the simulator crashed $crashes time(s)")")
  if [ "$status" = FAIL ]; then
    echo "   FAIL — last lines of $log:"
    tail -n 25 "$log" | sed 's/^/   | /'
  fi
}

# A macOS self-test: start the app with the switch set, wait for its verdict, then stop it.
# The apps stay open after reporting (as on GTK), so the verdict line is what ends the wait —
# a crash or a hang ends it too, and fails.
macos_selftest() {
  local bin=$1 var=$2 log
  log=$(mktemp)
  [ -x "$bin" ] || { echo "missing $bin — the link step failed"; return 1; }
  env "$var=1" "$bin" >"$log" 2>&1 &
  local pid=$!
  for _ in $(seq 1 90); do
    grep -q "ALL CHECKS PASSED\|CHECK(S) FAILED" "$log" && break
    kill -0 "$pid" 2>/dev/null || break
    sleep 1
  done
  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
  cat "$log"
  # Removed once read, on both paths: these accumulated in $TMPDIR, one per app per run.
  local passed=0
  grep -q "ALL CHECKS PASSED" "$log" || passed=1
  rm -f "$log"
  return $passed
}

# The macOS gallery, twice. Its secret is in the login keychain, where an unsigned binary's items
# are bound to the build that made them (#108): the one an earlier build left cannot be read,
# deleted or replaced by this one, so it is removed first with `security`, which can. The first run
# then stores the secret and the second must find it — "stored", then "kept".
#
# Each run's last copy must also be on the pasteboard afterwards, read from outside the app
# with pbpaste (#123). The pasteboard is the user's own, so its text is put back at the end.
macos_gallery() {
  local bin=$1 log saved status=0
  security delete-generic-password -s dev.thicket.gallery -a gallery.secret >/dev/null 2>&1 || true
  log=$(mktemp)
  saved=$(mktemp)
  pbpaste >"$saved" 2>/dev/null || true
  # A subshell, so that a failure still reaches the restore below.
  (
    macos_selftest "$bin" THICKET_GALLERY_SELFTEST | tee "$log" || exit 1
    grep -q "this run: A secret stored" "$log" || { echo "first run: the secret was not stored"; exit 1; }
    outside_paste "$log" "$(pbpaste)" || exit 1
    echo "-- the same build again: its secret should be kept"
    macos_selftest "$bin" THICKET_GALLERY_SELFTEST | tee "$log" || exit 1
    grep -q "this run: A secret kept" "$log" || { echo "second run: the secret was not kept"; exit 1; }
    outside_paste "$log" "$(pbpaste)" || exit 1
  ) || status=1
  pbcopy <"$saved"
  rm -f "$log" "$saved"
  return $status
}

# outside_paste <log> <text>: the gallery's last copy, as its log names it, is <text> — what a
# process outside the app read from the pasteboard after the run (#123).
outside_paste() {
  local want
  # tr: the simulator's console is a pty, whose lines end in \r\n.
  want=$(tr -d '\r' <"$1" | sed -n 's/^\[gallery\] clipboard: last copy "\(.*\)"$/\1/p' | tail -1)
  echo "-- outside the app the pasteboard holds \"$2\"; the gallery's last copy was \"$want\""
  [ -n "$want" ] && [ "$2" = "$want" ]
}

# The iOS gallery, then the simulator's pasteboard read from outside the app.
ios_gallery() {
  local log status=0
  log=$(mktemp)
  examples/gallery/ios/ios-app/build-app.sh "$device" | tee "$log" || status=$?
  [ $status = 0 ] && { outside_paste "$log" "$(xcrun simctl pbpaste "$device")" || status=1; }
  rm -f "$log"
  return $status
}

native() { find "$root/target/out" -type f -perm -u+x -name "$1" 2>/dev/null | head -1; }

# The four apps' outputs are deleted before linking, so a self-test can only ever run what
# this run built: a failed link then fails the self-tests too, instead of letting them pass on
# a binary from an earlier build — which the first run of this script did.
link_all() {
  find "$root/target/out" \( -name gallery-macos -o -name todo-macos -o -name 'libgallery-ios.a' \
    -o -name 'libtodo-ios.a' -o -name http-macos -o -name 'libhttp-ios.a' \) -type f -delete 2>/dev/null || true
  local t ok=0
  # One command per invocation: sbt's thin client does not take several as separate
  # arguments, and rejected all four at once in the first run.
  for t in galleryMacos todoMacos galleryIos todoIos httpMacos httpIos; do
    echo "-- $t/nativeLink"
    sbt --error "$t/nativeLink" || ok=1
  done
  return $ok
}

# The gallery's own answer to the notifications question, removed while the simulator is shut down.
# A refusal outlives uninstalling the app when the simulator, or only its SpringBoard, restarted in
# between: measured 4 times of 4 without this and 0 of 3 with it (#200). A run that was cancelled, or
# whose simulator crashed, leaves one, and the next run's "not yet asked" check then fails.
forget_notifications_answer() {
  local udid
  udid=$(xcrun simctl list devices available | grep -F "    $device (" | head -1 | sed -E 's/.*\(([0-9A-F-]{36})\).*/\1/')
  /usr/libexec/PlistBuddy -c "Delete :sectionInfo:dev.thicket.galleryios" \
    "$HOME/Library/Developer/CoreSimulator/Devices/$udid/data/Library/BulletinBoard/VersionedSectionInfo.plist" \
    >/dev/null 2>&1 || true # no entry: nothing to forget
}

# A freshly booted simulator, then the step. Status 75 is the simulator's own crash, not the app's
# failure (examples/ios-host/run-ios-app.sh, #200): that step alone runs once more, and the summary
# says so. A step that failed for any other reason is never run again.
on_fresh_simulator() {
  local try status
  for try in 1 2; do
    xcrun simctl shutdown "$device" >/dev/null 2>&1 || true
    forget_notifications_answer
    xcrun simctl boot "$device" || return 1
    xcrun simctl bootstatus "$device" -b >/dev/null 2>&1 || true
    status=0
    "$@" || status=$?
    [ $status = 75 ] || return $status
    crashes=$((crashes + 1))
    [ $try = 2 ] || echo "=== the simulator crashed; this step once more ==="
  done
  return $status
}

ios_lazy() { SIMCTL_CHILD_THICKET_LAZYTEST=1 examples/todo-apple/ios/ios-app/build-app.sh "$device"; }

# A running sbt server keeps the build as it was when it loaded — including the version,
# which comes from `git describe` — across branch switches. Measured: a run by hand reported
# another commit's version. So this run starts its own.
sbt shutdown >/dev/null 2>&1 || true

run toolchain sh -c 'sw_vers; xcodebuild -version; xcrun swiftc --version'
run shim-macos modules/renderer-apple/shim/build-shim.sh macos
run shim-ios modules/renderer-apple/shim/build-shim.sh ios-sim
run shim-device sh -c 'modules/services-apple/shim/device/build-shim.sh macos && modules/services-apple/shim/device/build-shim.sh ios-sim'
run shim-motion modules/motion-ios/shim/build-shim.sh ios-sim
run shim-pickers sh -c 'modules/services-apple/shim/pickers/build-shim.sh macos && modules/services-apple/shim/pickers/build-shim.sh ios-sim'
run shim-camera modules/camera-apple/shim/camera/build-shim.sh ios-sim
run shim-preview sh -c 'modules/camera-apple/shim/preview/build-shim.sh macos && modules/camera-apple/shim/preview/build-shim.sh ios-sim'
run shim-iphoneos sh -c 'set -e; for b in modules/*/shim/build-shim.sh modules/*/shim/*/build-shim.sh; do "$b" ios; done'
run abi sbt --error shimGen/testFull
run services sbt --error servicesApple/testFull
run link link_all
run macos-gallery macos_gallery "$(native gallery-macos)"
run macos-links examples/gallery/macos/links.sh "$(native gallery-macos)"
run macos-todo macos_selftest "$(native todo-macos)" THICKET_SELFTEST
run macos-lazy macos_selftest "$(native todo-macos)" THICKET_LAZYTEST
run ios-gallery on_fresh_simulator ios_gallery
run ios-todo on_fresh_simulator examples/todo-apple/ios/ios-app/build-app.sh "$device"
run ios-lazy on_fresh_simulator ios_lazy
run fit modules/renderer-apple/shim/run-fit-harness.sh "$out/fit" "$device"
run http-macos examples/http/selftest.sh macos
run http-ios on_fresh_simulator examples/http/selftest.sh ios "$device"
run getting-started bin/verify-getting-started-apple.sh "$device"

# Keep what a reviewer would want to look at next to the logs.
cp examples/gallery/ios/ios-app/build/*.png "$out/" 2>/dev/null || true
cp examples/todo-apple/ios/ios-app/build/*.png "$out/" 2>/dev/null || true

{
  echo "Apple verification — $(git rev-parse --short HEAD) on $(sw_vers -productVersion), $device"
  printf '%s\n' "${results[@]}"
  if [ "$failed" -eq 0 ]; then echo "ALL STEPS PASSED"; else echo "$failed STEP(S) FAILED"; fi
} | tee "$out/summary.txt"

[ "$failed" -eq 0 ]
