/*
 * Copyright 2026 Roberto Leibman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package example.gallery

import thicket.notifications.apple.AppleNotifications
import thicket.camera.Camera
import thicket.camera.preview.apple.AppleCameraPreview
import thicket.device.ScreenPrivacy
import thicket.device.apple.{AppleBackgroundWork, AppleDevice, AppleNetwork, AppleOwnerCheck}
import thicket.location.Location
import thicket.motion.Motion
import thicket.clipboard.apple.AppleClipboard
import thicket.haptics.apple.AppleHaptics
import thicket.pickers.apple.ApplePickers
import thicket.renderer.apple.AppleApp
import thicket.secrets.apple.AppleSecrets
import thicket.share.apple.AppleShare
import thicket.sqlite.NativeSqlite
import thicket.storage.apple.AppleStorage

/** The gallery on macOS (AppKit).
  *
  * AppKit apps own their own process: `main` starts, `AppleApp.run` hands the thread to `NSApp.run()` and never
  * returns. Compare [[GalleryIos]], where the process is already running by the time Scala is reached.
  *
  * Built and self-tested on the Mac by `bin/verify-apple.sh`, which `.github/workflows/apple.yml` runs on every push.
  * Its Scala type-checks on Linux too (`sbt platforms/Test/compile`); only linking needs Xcode.
  */
object GalleryMac {

  /** Not read from the bundle: this executable is run outside an `.app`, so it has none. */
  val bundleId: String = "dev.thicket.gallery"

  /** For `examples/gallery/macos/links.sh`, which follows links to the gallery from outside: says which screens are
    * open each time they change, for `left` tenths of a second.
    */
  private def tellScreens(
    last: String,
    left: Int
  ): Unit = {
    val now = Gallery.currentNav.fold("")(_.routes.now.mkString(" < "))
    if now != last then {
      println(s"[links] $now")
      System.out.flush()
    }
    if left > 0 then AppleApp.postToUiAfter(100)(() => tellScreens(now, left - 1)) else sys.exit(0)
  }

  def main(args: Array[String]): Unit =
    AppleApp.run("Thicket gallery", 520, 760) {
      // Same switch as the GTK host, so one command shape checks any platform.
      val storage = AppleStorage(bundleId)
      // NSOpenPanel and NSSavePanel, as sheets on the gallery's window (#125).
      val pickers = ApplePickers(storage.dirs.cache)
      val device = AppleDevice()
      if sys.env.contains("THICKET_GALLERY_LINKS") then AppleApp.postToUi(() => tellScreens("", 150))
      if sys.env.contains("THICKET_GALLERY_SELFTEST") then
        AppleApp.postToUi(() =>
          GallerySelfTest.run(Some(storage), bundleId, svgWhereDecoded = true, pickers = Some(pickers -> false))
        )
      val services =
        Some(
          Services(
            storage,
            NativeSqlite.driver,
            () => AppleSecrets.open(bundleId),
            device = Some(device),
            // No location service on the desktop yet (docs/16 §16.9, decision 7), as on GTK.
            location = Some(Location.unavailable(GalleryLocationChecks.noLocation)),
            // No CMMotionManager on macOS (docs/16 §16.9, decision 7), as on GTK.
            motion = Some(Motion.unavailable(GalleryMotionChecks.noDesktopMotion)),
            // No camera screen on the desktop (docs/16 §16.3, decision 7), as on GTK.
            camera = Some(Camera.unavailable(GalleryCameraChecks.noDesktopCamera)),
            clipboard = Some(AppleClipboard()),
            haptics = Some(AppleHaptics()),
            pickers = Some(pickers.photos -> pickers.documents),
            // The share sheet (#134): a file is shared as a copy under the cache directory.
            share = Some(AppleShare(storage.dirs.cache)),
            // The live preview (#148): AVCaptureSession in an NSView, the Mac's own camera as Front.
            cameraPreview = Some(AppleCameraPreview(device, storage.dirs.cache)),
            leaving = Some(AppleBackgroundWork -> ScreenPrivacy.unavailable(LeavingDemo.noHiding)),
            access = Some(AppleOwnerCheck -> AppleNetwork),
            notices = Some(AppleNotifications)
          )
        )
      // The SVG where NSImage draws it - macOS 14 and later - and the PNG made from it otherwise
      // (#85). Asked of the decoder, not the OS version: on macOS 13, the shim's minimum, NSImage
      // is not reported to take SVG, and an image view given bytes it cannot decode is an empty
      // frame, with nothing beside it to fall back to.
      val svg = Gallery.logoBytes(Gallery.logoSvg)
      // The Platform section's view (#145): an NSTextField made outside the renderer.
      if AppleApp.decodesImage(svg) then Gallery.app(Gallery.logoSvg, svg, services, nativeView = NativeLabel(_))
      else Gallery.app(services = services, nativeView = NativeLabel(_))
    }

}
