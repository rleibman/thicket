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

import scala.scalanative.unsafe.exported
import thicket.notifications.apple.AppleNotifications
import thicket.camera.apple.AppleCamera
import thicket.camera.preview.apple.AppleCameraPreview
import thicket.core.GcState
import thicket.device.apple.{AppleBackgroundWork, AppleDevice, AppleNetwork, AppleOwnerCheck, IosScreenPrivacy}
import thicket.location.apple.AppleLocation
import thicket.motion.ios.{IosMotion, IosMotionProvider}
import thicket.clipboard.apple.AppleClipboard
import thicket.haptics.apple.AppleHaptics
import thicket.pickers.apple.ApplePickers
import thicket.renderer.apple.AppleApp
import thicket.secrets.apple.AppleSecrets
import thicket.share.apple.AppleShare
import thicket.sqlite.NativeSqlite
import thicket.storage.apple.AppleStorage

/** The gallery on iOS (UIKit) — the same tree, the same renderer, a different entry shape.
  *
  * No `main`: iOS refuses to launch an app that does not adopt the UIScene lifecycle (S3), and a scene delegate cannot
  * live in the static library Scala Native produces, so the entry point belongs to the Swift host. The host creates the
  * window, hands its root view to the shim and calls this, on the main thread — the only non-Scala thread allowed to
  * enter Scala (S1).
  */
object GalleryIos {

  /** The bundle's own, `BUNDLE_ID` in `ios-app/build-app.sh`, which fills in `examples/ios-host/Info.plist.in`; the
    * self-test checks that they agree.
    */
  val bundleId: String = "dev.thicket.galleryios"

  /** Called by the Swift host. `guarded` because this is a host -> Scala entry and the main thread is Unmanaged while
    * the run loop owns it (S3).
    */
  @exported("thicket_gallery_start")
  def thicket_gallery_start(): Unit =
    GcState.guarded {
      // The root view is not a parameter: the host has already given it to the shim with
      // `sui_set_root_view`, and the renderer reads it back through `sui_root_view()`.
      // Width and height are ignored on iOS - the window is the screen - but are passed
      // anyway so the two Apple hosts differ in nothing but their entry shape.
      AppleApp.run("Thicket gallery", 520, 760) {
        val storage = AppleStorage(bundleId)
        // UIImagePickerController (#129): photos are copied into the app's cache.
        val camera = AppleCamera(storage.dirs.cache)
        // PHPickerViewController and UIDocumentPickerViewController (#125).
        val pickers = ApplePickers(storage.dirs.cache)
        val device = AppleDevice()
        if sys.env.get("THICKET_GALLERY_SELFTEST").contains("notices") then
          AppleApp.postToUiAfter(1000)(() => GalleryDeviceChecks.notices())
        else if sys.env.contains("THICKET_GALLERY_SELFTEST") then
          AppleApp.postToUi { () =>
            GallerySelfTest.run(
              Some(storage),
              bundleId,
              motion = Some(IosMotionProvider -> IosMotionProvider.testing.active),
              camera = Some(
                GalleryCameraChecks
                  .Probe(
                    () => camera.availability,
                    () => AppleCamera.sourceAvailable,
                    () => AppleCamera.testing.presented,
                    camera.capturePhoto,
                    storage.dirs.cache,
                    // Where the library writes its JPEG: NSTemporaryDirectory(), the container's tmp.
                    () => {
                      val tmp = java.nio.file.Paths.get(storage.dirs.temp.getParent.toString)
                      if !java.nio.file.Files.isDirectory(tmp) then Nil
                      else {
                        val s = java.nio.file.Files.list(tmp)
                        try
                          s.toArray.toList
                            .collect { case p: java.nio.file.Path => p }
                            .filter(_.getFileName.toString.startsWith("thicket-camera-"))
                        finally s.close()
                      }
                    }
                  )
              ),
              pickers = Some(pickers -> true)
            )
          }
        // The app's working directory is `/`, so `Gallery.logoBytes` — a repo-relative read —
        // finds nothing here, and the bytes-backed Image showed nothing (#73). The logo is in
        // the bundle, where `FromFile` finds it too; this host reads it from there, as the
        // Android host reads it from the APK's assets.
        Gallery.app(
          logo = Gallery.logoBytes(AppleApp.resourcePath(Gallery.logo)),
          services = Some(
            Services(
              storage,
              NativeSqlite.driver,
              () => AppleSecrets.open(bundleId),
              device = Some(device),
              // CLLocationManager (#118), listened to while the app is in front.
              location = Some(AppleLocation()),
              motion = Some(IosMotion()),
              camera = Some(camera),
              clipboard = Some(AppleClipboard()),
              haptics = Some(AppleHaptics()),
              pickers = Some(pickers.photos -> pickers.documents),
              // The share sheet (#134): a file is shared as a copy under the cache directory.
              share = Some(AppleShare(storage.dirs.cache)),
              // The live preview (#148): AVCaptureSession in a UIView.
              cameraPreview = Some(AppleCameraPreview(device, storage.dirs.cache)),
              leaving = Some(AppleBackgroundWork -> IosScreenPrivacy),
              access = Some(AppleOwnerCheck -> AppleNetwork),
              notices = Some(AppleNotifications)
            )
          ),
          // The Platform section's view (#145): a UILabel made outside the renderer.
          nativeView = NativeLabel(_)
        )
      }
    }

}
