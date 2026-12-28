#!/usr/bin/env bash
# Build the app and run it on the iOS simulator, or build it for an iPhone.
#
#   ios-app/build-app.sh [simulator]     e.g. ios-app/build-app.sh 'iPhone 17'
#   ios-app/build-app.sh --device        for an iPhone; signing and installing are optional,
#                                        see ../README.md
#
# Three pieces meet here, matched by symbol name at link time:
#   - the Scala half, a static library from `sbt nativeLink` (ThicketIosPlugin);
#   - Thicket's Swift shim, unpacked by `sbt thicketAppleShim` from the published
#     thicket-renderer-apple jar (`sbt 'print thicketAppleShim'` says where);
#   - the Swift host in Sources/, which owns `main`.
# One swiftc invocation compiles the host and links all three.
#
# On the simulator it exits 0 if the app is still running after 10 seconds, which for a GUI app
# is the success condition, and non-zero if anything failed to build or the app fell over.
# With --device it exits 0 once the app is built (and signed, installed and launched, as far
# as the variables below ask):
#   THICKET_SIGN_IDENTITY   a codesigning identity, e.g. "Apple Development: you@example.com (ABC123)"
#   THICKET_PROFILE         the .mobileprovision that goes with it
#   THICKET_BUNDLE_ID       the profile's bundle id (default: the one in Info.plist)
#   THICKET_DEVICE          an iPhone's name or UDID, to install and launch on
set -euo pipefail

if [ "${1:-}" = --device ]; then
  FOR=iphone SLICE=ios SDK_NAME=iphoneos TRIPLE=arm64-apple-ios17.0
else
  FOR=simulator SLICE=ios-sim SDK_NAME=iphonesimulator TRIPLE=arm64-apple-ios17.0-simulator
  DEVICE="${1:-iPhone 17}"
fi
BUNDLE_ID="${THICKET_BUNDLE_ID:-dev.thicket.hello}"
cd "$(dirname "$0")/.."
ROOT=$(pwd)

echo "=== Scala half, and the Swift shim ==="
# `print` rather than a guessed path: sbt 2 keeps a project's target under target/out/..., so
# the task is asked where it unpacked to.
# Escapes stripped and the path matched anywhere on the line, for the same reason as the
# version in bin/verify-getting-started-apple.sh: under a CI runner an escape precedes it.
SHIM_DIR=$(sbt --error "print thicketAppleShim" | tr -d '\r' | sed $'s/\x1b\\[[0-9;]*[A-Za-z]//g' |
  grep -oE '/[^[:space:]]*thicket-apple' | tail -1 || true)
[ -n "$SHIM_DIR" ] || { echo "FAIL: sbt did not say where it unpacked the Swift shim" >&2; exit 1; }
if [ "$FOR" = iphone ]; then
  # `set` stays in a running sbt server, so it is cleared again however this script ends:
  # the next simulator build must not come out for the phone.
  trap '(cd "$ROOT" && sbt --error "session clear-all") >/dev/null 2>&1 || echo "WARNING: could not reset thicketIosTarget; run: sbt shutdown" >&2' EXIT
  sbt --error "set thicketIosTarget := ThicketIosTarget.Device; nativeLink"
else
  sbt --error nativeLink
fi

A=$(find "$ROOT/target" -type f -name "libhello-thicket-ios.a" | head -1)
SHIM="$SHIM_DIR/$SLICE/libthicketapple.a"
INCLUDE="$SHIM_DIR/include"
[ -n "$A" ] && [ -f "$A" ] || { echo "no static library from nativeLink" >&2; exit 1; }
[ -f "$SHIM" ] || { echo "no Swift shim at $SHIM" >&2; exit 1; }

cd ios-app
SDK=$(xcrun --sdk "$SDK_NAME" --show-sdk-path)
APP="build/HelloThicket.app"
rm -rf build && mkdir -p "$APP"

# swiftc's ClangImporter may warn "using sysroot for 'macOS' but targeting 'arm64-apple-ios...'",
# for the simulator and the iPhone alike. The bridging header is types-only, and the link uses
# the iOS SDK (`xcrun vtool -show-build` on the binary says which platform it came out for).
echo "=== linking the host, the shim and $(basename "$A") ==="
swiftc \
  -target "$TRIPLE" \
  -sdk "$SDK" \
  -parse-as-library \
  -import-objc-header Sources/Thicket-Bridging-Header.h \
  -Xcc -I"$INCLUDE" \
  Sources/Host.swift \
  "$SHIM" "$A" \
  -o "$APP/HelloThicket"
cp Info.plist "$APP/Info.plist"
plutil -replace CFBundleIdentifier -string "$BUNDLE_ID" "$APP/Info.plist"

if [ "$FOR" = iphone ]; then
  plutil -replace CFBundleSupportedPlatforms -json '["iPhoneOS"]' "$APP/Info.plist"
  plutil -replace UIDeviceFamily -json '[1]' "$APP/Info.plist"
  plutil -replace DTPlatformName -string iphoneos "$APP/Info.plist"
  echo "=== built $ROOT/ios-app/$APP for an iPhone ($(stat -f%z "$APP/HelloThicket") bytes) ==="

  if [ -z "${THICKET_SIGN_IDENTITY:-}" ]; then
    echo "not signed (THICKET_SIGN_IDENTITY is not set), so no iPhone will install it: see README.md"
    [ -z "${THICKET_DEVICE:-}" ] || { echo "FAIL: THICKET_DEVICE is set, but there is nothing signed to install" >&2; exit 1; }
    exit 0
  fi
  [ -f "${THICKET_PROFILE:-}" ] || { echo "FAIL: set THICKET_PROFILE to the .mobileprovision file" >&2; exit 1; }
  # The entitlements are the profile's own: application-identifier, team and get-task-allow.
  cp "$THICKET_PROFILE" "$APP/embedded.mobileprovision"
  security cms -D -i "$THICKET_PROFILE" > build/profile.plist
  plutil -extract Entitlements xml1 -o build/entitlements.plist build/profile.plist
  codesign --force --sign "$THICKET_SIGN_IDENTITY" --entitlements build/entitlements.plist "$APP"
  codesign --verify --strict "$APP"
  echo "=== signed ==="
  if [ -n "${THICKET_DEVICE:-}" ]; then
    xcrun devicectl device install app --device "$THICKET_DEVICE" "$APP"
    xcrun devicectl device process launch --device "$THICKET_DEVICE" "$BUNDLE_ID"
  fi
  exit 0
fi

xcrun simctl boot "$DEVICE" 2>/dev/null || true
xcrun simctl bootstatus "$DEVICE" -b >/dev/null 2>&1 || true
xcrun simctl terminate "$DEVICE" "$BUNDLE_ID" 2>/dev/null || true
xcrun simctl install "$DEVICE" "$APP"
PID=$(xcrun simctl launch "$DEVICE" "$BUNDLE_ID" | awk '{print $NF}')
echo "=== launched, pid $PID; waiting 10s ==="
sleep 10

# Captured first and then searched: under `set -o pipefail`, `launchctl list | grep -q` fails
# whenever grep finds the line early, because launchctl then dies of SIGPIPE.
running=$(xcrun simctl spawn "$DEVICE" launchctl list)
if grep -qE "^$PID[[:space:]].*UIKitApplication:$BUNDLE_ID" <<<"$running"; then
  xcrun simctl io "$DEVICE" screenshot build/HelloThicket.png >/dev/null 2>&1 || true
  echo "running after 10s"
else
  echo "FAIL: the app is not running after 10s" >&2
  exit 1
fi
