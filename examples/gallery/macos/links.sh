#!/usr/bin/env bash
# Follows links to the macOS gallery: one that starts it, and one while it runs. macOS gives links only to an app
# bundle, so the binary is put in one here, under a name of its own.
#   examples/gallery/macos/links.sh <gallery-macos>
set -euo pipefail
bin=$1
dir=$(mktemp -d)
app="$dir/ThicketLinks.app"
lsregister=/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister
trap '"$lsregister" -u "$app" 2>/dev/null || true; rm -rf "$dir"' EXIT
mkdir -p "$app/Contents/MacOS"
cp "$bin" "$app/Contents/MacOS/ThicketLinks"
cat >"$app/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleExecutable</key><string>ThicketLinks</string>
  <key>CFBundleIdentifier</key><string>dev.thicket.gallery.links</string>
  <key>CFBundleName</key><string>ThicketLinks</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>NSCameraUsageDescription</key><string>The gallery shows a live camera preview in its own layout.</string>
  <key>CFBundleURLTypes</key>
  <array>
    <dict>
      <key>CFBundleURLName</key><string>dev.thicket.gallery.links</string>
      <key>CFBundleURLSchemes</key><array><string>thicketgallery</string></array>
    </dict>
  </array>
</dict>
</plist>
PLIST
codesign --force --sign - "$app" 2>/dev/null
log="$dir/log"
: >"$log"
status=0
says() { # what, the line the gallery prints
  for _ in $(seq 1 80); do
    if grep -qxF "[links] $2" "$log"; then echo "ok   $1"; return; fi
    sleep 0.1
  done
  echo "FAIL $1"
  status=1
}
open -a "$app" --env THICKET_GALLERY_LINKS=1 --stdout "$log" --stderr "$dir/err" thicketgallery://book/7
says "a link starts the gallery, and opens its screen over the first" "Book(7) < Catalogue"
open -a "$app" thicketgallery://sections
says "a link followed while it runs opens on top" "Sections < Book(7) < Catalogue"
open -a "$app" thicketgallery://nowhere
sleep 1
if [ "$(tail -1 "$log")" = "[links] Sections < Book(7) < Catalogue" ]; then echo "ok   a link it does not know changes nothing"
else echo "FAIL a link it does not know changed something"; status=1; fi
[ $status = 0 ] || { cat "$log"; head -20 "$dir/err"; }
# It ends by itself.
for _ in $(seq 1 200); do pgrep -f "$app/Contents/MacOS" >/dev/null || break; sleep 0.1; done
exit $status
