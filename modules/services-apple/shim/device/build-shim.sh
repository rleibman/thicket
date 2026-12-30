#!/usr/bin/env bash
# Compile thicket-services-apple's Swift library to a static library that the app's final link
# takes in (#114). One file for both targets: `#if os(iOS)` picks UIKit's scene notifications
# or AppKit's occlusion state. The object names UserNotifications and AVFoundation (Swift's
# autolink), so an app's link needs no framework flags for them.
#
#   ./build-shim.sh            # macOS          -> build/libthicketdevice.a
#   ./build-shim.sh ios-sim    # iOS simulator  -> build-ios/libthicketdevice.a
#   ./build-shim.sh ios        # an iPhone (arm64, iphoneos) -> build-iphoneos/, the same library
#
# Separate from modules/renderer-apple/shim on purpose: an app that does not use it must
# not link any of it, so it is its own archive in its own jar.
set -euo pipefail
cd "$(dirname "$0")"

TARGET="${1:-macos}"

case "$TARGET" in
  macos)
    OUT=build
    TRIPLE=arm64-apple-macosx13.0
    SDK=$(xcrun --sdk macosx --show-sdk-path)
    ;;
  ios-sim)
    OUT=build-ios
    TRIPLE=arm64-apple-ios17.0-simulator
    SDK=$(xcrun --sdk iphonesimulator --show-sdk-path)
    ;;
  ios)
    OUT=build-iphoneos
    TRIPLE=arm64-apple-ios17.0
    SDK=$(xcrun --sdk iphoneos --show-sdk-path)
    ;;
  *)
    echo "unknown target: $TARGET (want macos | ios-sim | ios)" >&2
    exit 1
    ;;
esac

rm -rf "$OUT" && mkdir -p "$OUT"

# One object for each source, each a module of its own: a linker takes from an archive only the
# objects something refers to, so an app that never asks for its owner does not link
# LocalAuthentication, nor one that does not follow the connection Network. UserNotifications is in
# any app: the permissions use it.
compile() { # source, module, object
  swiftc \
    -emit-object \
    -O \
    -parse-as-library \
    -target "$TRIPLE" \
    -sdk "$SDK" \
    -wmo \
    -module-name "$2" \
    "Sources/$1.swift" \
    -o "$OUT/$3.o"
}
compile DeviceShim ThicketDevice device
compile OwnerShim ThicketOwner owner
compile NetworkShim ThicketNetwork network
compile NoticeShim ThicketNotice notice

ar rcs "$OUT/libthicketdevice.a" "$OUT/device.o" "$OUT/owner.o" "$OUT/network.o" "$OUT/notice.o"
echo "built $OUT/libthicketdevice.a for $TARGET ($(stat -f%z "$OUT/libthicketdevice.a") bytes)"
