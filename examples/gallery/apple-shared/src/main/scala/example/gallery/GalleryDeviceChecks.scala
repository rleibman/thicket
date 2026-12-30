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

import scala.util.Try
import thicket.device.{AppState, Availability, Connection, Permission, PermissionStatus}
import thicket.device.apple.{
  AppleBackgroundWork,
  AppleDevice,
  AppleLifecycle,
  AppleNetwork,
  AppleOwnerCheck,
  ApplePermissions,
  IosScreenPrivacy
}
import thicket.notifications.Notice
import thicket.notifications.apple.AppleNotifications
import thicket.renderer.apple.AppleApp
import thicket.renderer.apple.testing.AppleInspect
import thicket.signals.{Owner, Signal}

/** The Device section on AppKit and UIKit (#114): the questions the GTK host's `deviceChecks` and the Android
  * `deviceSteps` ask, through the real notifications.
  *
  *   - **macOS** leaves the screen by itself: the app is hidden (Cmd-H) and unhidden, then its window minimised and
  *     restored, each through AppKit, and the lifecycle follows `NSApp`'s occlusion state.
  *   - **iOS** cannot, so, as on Android, the build script is the user: a `[gallery] DRIVE <action>` line asks
  *     `examples/ios-host/run-ios-app.sh` to open another app (`home`), bring the gallery back (`front`), or answer the
  *     system's alert (`deny`, through an XCUITest that taps it: `examples/ios-host/tapper`).
  *
  * The terminate hook is the run's last check, in [[terminate]].
  */
object GalleryDeviceChecks {

  type Check = (String, Boolean, String) => Unit

  private def ios: Boolean = AppleInspect.renderer.platform == "uikit"

  private def drive(action: String): Unit = {
    println(s"[gallery] DRIVE $action")
    System.out.flush()
  }

  /** Re-checks `cond` every 16 ms until it holds or `timeoutMs` passes, then continues with the time it took. */
  private def eventually(timeoutMs: Long)(cond: => Boolean)(k: Long => Unit): Unit = {
    val start = System.nanoTime()
    val deadline = start + timeoutMs * 1000000L
    def loop(): Unit =
      if cond || System.nanoTime() > deadline then k((System.nanoTime() - start) / 1000000L)
      else AppleApp.postToUiAfter(16)(() => loop())
    loop()
  }

  /** The Leaving section: iOS is asked for time while there is work, and only then; and the cover is up while the app
    * is not the one in use, if it was asked for.
    */
  private def leaving(
    check: Check,
    click: String => Boolean,
    texts: () => List[String]
  ): Unit = {
    import AppleBackgroundWork.testing
    def says(t: String) = texts().contains(t)
    val _ = click("Start the work")
    check("work under way: the system is holding time for it", testing.held && says(LeavingDemo.running), "")
    val _ = click("Finish the work")
    check("work finished: the time is given back", !testing.held && says(LeavingDemo.finished), "")
    val _ = click("Start the work")
    testing.expire()
    check(
      "the time is up: the work hears, and the time is given back",
      !testing.held && says(LeavingDemo.expired),
      ""
    )
    if ios then {
      val before = IosScreenPrivacy.testing.covers(away = true)
      val _ = IosScreenPrivacy.testing.covers(away = false)
      val _ = click("Hide in the switcher")
      val away = IosScreenPrivacy.testing.covers(away = true)
      val back = IosScreenPrivacy.testing.covers(away = false)
      val _ = click("Show in the switcher")
      val after = IosScreenPrivacy.testing.covers(away = true)
      val _ = IosScreenPrivacy.testing.covers(away = false)
      check(
        "asked to hide in the app switcher: covered while the app is left, and only then",
        before == 0 && away == 1 && back == 0 && after == 0,
        s"covers $before, then $away left, $back back, $after when no longer asked"
      )
    } else
      check(
        "no app switcher to hide from, and the section says so",
        says(s"App switcher: ${LeavingDemo.noHiding}"),
        ""
      )
  }

  /** The App lock and connection section's connection: what `NWPathMonitor` found, and each change it is told of. */
  private def connection(
    check: Check,
    texts: () => List[String]
  ): Unit = {
    def says(c: Connection) = texts().contains(AccessDemo.connectionLabel(c))
    val real = AppleNetwork.state.now
    check("the section shows the connection NWPathMonitor reports", real.isOnline && says(real), real.toString)
    val followed = List(Connection.Offline, Connection.Online(metered = true), Connection.Online(metered = false))
      .filterNot { c =>
        AppleNetwork.testing.change(c)
        says(c)
      }
    AppleNetwork.testing.change(real)
    check(
      "no connection, a metered one and a free one are each shown",
      followed.isEmpty,
      s"not shown: $followed"
    )
    val a = AppleOwnerCheck.clock
    val b = AppleOwnerCheck.clock
    check("the lock's clock runs forward", a.toMillis > 0 && b >= a, s"$a, $b")
  }

  /** The app lock on iOS, with the build script as the user: a face enrolled, then recognised or not in the system's
    * own prompt. On a Mac the prompt would be the owner's own, so there it is only asked whether it could be shown.
    */
  private def lock(
    check: Check,
    click: String => Boolean,
    texts: () => List[String]
  )(
    next: () => Unit
  ): Unit = {
    def says(t: String) = texts().contains(t)
    def seen = texts().filter(t => List("Lock:", "Answer:", "Owner:").exists(t.startsWith)).toString
    def open = says(AccessDemo.lockLabel(on = true, locked = false)) && says(AccessDemo.secret)
    def locked = says(AccessDemo.lockLabel(on = true, locked = true)) && !says(AccessDemo.secret)
    def off = says(AccessDemo.lockLabel(on = false, locked = false)) && says(AccessDemo.secret)
    if !ios then {
      val a = Try(AppleOwnerCheck.availability)
      check("the Mac says whether its owner can be asked for", a.isSuccess && off, s"$a; $seen")
      next()
    } else {
      drive("face-enrol")
      eventually(30000)(AppleOwnerCheck.availability == Availability.Available) { _ =>
        val _ = click("Lock on")
        drive("face-no")
        eventually(60000)(says(AccessDemo.no)) { ms =>
          check(
            "a face not recognised, then Cancel: the lock stays off",
            says(AccessDemo.no) && off,
            s"$seen, $ms ms"
          )
          val _ = click("Lock on")
          drive("face-yes")
          eventually(60000)(says(AccessDemo.yes)) { ms =>
            check("the owner's face: the lock is on, and open", says(AccessDemo.yes) && open, s"$seen, $ms ms")
            drive("home")
            eventually(20000)(lc == AppState.Background) { _ =>
              drive("front")
              eventually(20000)(lc == AppState.Foreground) { _ =>
                check("left and back: locked, and what it hides is not on screen", locked, seen)
                // Nothing is pressed: the prompt answered is the one the lock asks for by itself.
                drive("face-yes")
                eventually(60000)(open) { ms =>
                  check("it asked by itself, and the face opened it", open, s"$seen, $ms ms")
                  val _ = click("Lock off")
                  drive("face-yes")
                  eventually(60000)(off) { ms =>
                    check("turned off, once the owner said so", says(AccessDemo.yes) && off, s"$seen, $ms ms")
                    next()
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  private def lc: AppState = AppleLifecycle.state.now

  /** The Notifications section on iOS: a run of its own, on a fresh install, because the other one answers "Don't
    * Allow" and iOS asks only once. The build script allows them, taps them, and after the verdict taps the one asked
    * for last, with the app no longer running.
    */
  def notices(): Unit = {
    var failures = 0
    def texts = AppleInspect.allTexts(AppleInspect.rootHandle)
    def says(t: String) = texts.contains(t)
    def seen = texts.filter(t => t.startsWith("Notifying:") || t.startsWith("Opened:")).toString
    def check(
      name:   String,
      ok:     Boolean,
      detail: String
    ): Unit = {
      if !ok then failures += 1
      println(if ok then s"[gallery] ok   $name" else s"[gallery] FAIL $name ($detail)")
    }
    import AppleNotifications.testing
    def in(ms: Long) = System.currentTimeMillis() + ms
    check(
      "not asked yet: the permission is what is missing",
      AppleNotifications.availability == Availability.NeedsPermission(Permission.Notifications) &&
        says(NoticesDemo.noneOpened),
      s"${AppleNotifications.availability}; $seen"
    )
    ApplePermissions.request(Permission.Notifications)(_ => ())
    drive("allow")
    eventually(90000)(AppleNotifications.availability == Availability.Available) { _ =>
      check(
        "allowed: they can be shown",
        AppleNotifications.availability == Availability.Available,
        AppleNotifications.availability.toString
      )
      AppleNotifications.show(NoticesDemo.now)
      eventually(20000)(testing.shown == 1) { _ =>
        val up = testing.shown
        AppleNotifications.cancel(NoticesDemo.now.id)
        eventually(20000)(testing.shown == 0) { _ =>
          val down = testing.shown
          check("shown while the app is in front, and taken down", up == 1 && down == 0, s"$up up, then $down")
          AppleNotifications.schedule(NoticesDemo.now, in(3000))
          AppleNotifications.schedule(NoticesDemo.later, in(3600000))
          eventually(10000)(testing.waiting == 2) { _ =>
            val both = testing.waiting
            AppleNotifications.cancelAll()
            eventually(10000)(testing.waiting == 0) { _ =>
              val none = testing.waiting
              AppleApp.postToUiAfter(4000) { () =>
                check(
                  "two still to come, taken back: neither is shown",
                  both == 2 && none == 0 && testing.shown == 0,
                  s"$both waiting, then $none, and ${testing.shown} up"
                )
                AppleNotifications.schedule(NoticesDemo.later, in(35000))
                drive("home")
                drive(s"tap-notice ${NoticesDemo.later.title}")
                eventually(120000)(says(NoticesDemo.openedLabel(NoticesDemo.later.id)) && lc == AppState.Foreground) {
                  ms =>
                    check(
                      "one asked for later comes up over another app; tapped, the gallery is in front and hears which",
                      says(NoticesDemo.openedLabel(NoticesDemo.later.id)) && lc == AppState.Foreground,
                      s"$seen, $lc, $ms ms"
                    )
                    AppleNotifications.schedule(Notice("kept", "Kept while away"), in(75000))
                    eventually(10000)(testing.waiting == 1) { _ =>
                      check("one is left for when the app is gone", testing.waiting == 1, s"${testing.waiting}")
                      println(
                        if failures == 0 then "[gallery] ALL CHECKS PASSED" else s"[gallery] $failures CHECK(S) FAILED"
                      )
                      System.out.flush()
                    }
                }
              }
            }
          }
        }
      }
    }
  }

  def run(
    check: Check,
    click: String => Boolean,
    texts: () => List[String]
  )(
    next: () => Unit
  ): Unit =
    Gallery.currentDevice match {
      case None =>
        check("the Apple host provides lifecycle and permissions", false, "Gallery.currentDevice is None")
        next()
      case Some(demo) =>
        def onScreen(t: String) = texts().contains(t)
        check("the Apple host provides lifecycle and permissions", true, "")
        leaving(check, click, texts)
        connection(check, texts)
        val locked = AppleDevice.testing.screenLocked
        if locked then
          println(
            "[gallery] SKIP the Mac's screen is locked: every window is occluded, so the app is in the background " +
              "and hiding or minimising cannot change it. Run unlocked for the lifecycle checks."
          )
        val expected = if locked then AppState.Background else AppState.Foreground
        check(
          if locked then "the screen is locked, so the app is in the background, and the section says so"
          else "the app is in the foreground, and the section says so",
          lc == expected && onScreen(DeviceDemo.stateLabel(expected)) && onScreen(DeviceDemo.returnsLabel(0)),
          s"$lc; " + texts().filter(t => t.startsWith("The app") || t.startsWith("Back"))
        )
        // #129: iOS declares NSCameraUsageDescription for the camera in the Pickers section, and the build script grants
        // it with simctl privacy. #148: the macOS gallery declares it too, in an Info.plist embedded in the executable,
        // for the camera preview; it declares no NSMicrophoneUsageDescription, so the microphone is the one that throws.
        val camera = Try(ApplePermissions.status(Permission.Camera))
        val microphone = Try(ApplePermissions.status(Permission.Microphone))
        check(
          if ios then "the camera, declared in the Info.plist and granted by simctl privacy, is Granted"
          else
            "the camera, declared in the embedded Info.plist, answers; the microphone, whose usage string is missing, " +
              "throws, naming the key, instead of answering Denied"
          ,
          if ios then camera.toOption.contains(PermissionStatus.Granted)
          else
            camera.isSuccess && microphone.failed.toOption.exists(e =>
              e.isInstanceOf[IllegalStateException] && e.getMessage.contains("NSMicrophoneUsageDescription")
            )
          ,
          s"camera $camera; microphone $microphone"
        )
        // #118: iOS has NSLocationWhenInUseUsageDescription and the build script's grant; the macOS gallery is a
        // plain executable, with no Info.plist to declare NSLocationUsageDescription in.
        val location = Try(ApplePermissions.status(Permission.Location))
        check(
          if ios then "Location, granted by simctl privacy, is Granted"
          else "Location, with no NSLocationUsageDescription to declare it, throws, naming the key",
          if ios then location.toOption.contains(PermissionStatus.Granted)
          else
            location.failed.toOption.exists(e =>
              e.isInstanceOf[IllegalStateException] && e.getMessage.contains("NSLocationUsageDescription")
            )
          ,
          location.toString
        )
        val lastly = () => lock(check, click, texts)(next)
        if ios then iosSteps(check, click, onScreen, demo)(lastly)
        else if locked then macNotifications(check, click, onScreen, demo)(lastly)
        else macSteps(check, click, onScreen, demo)(lastly)
    }

  /** macOS: hide and unhide, minimise and restore, through AppKit. The gallery runs as a plain executable, outside an
    * app bundle, so notifications cannot be asked for: the request throws, naming why, and the section shows it.
    */
  private def macSteps(
    check:    Check,
    click:    String => Boolean,
    onScreen: String => Boolean,
    demo:     DeviceDemo
  )(
    next: () => Unit
  ): Unit = {
    val hid = AppleDevice.testing.hide(true)
    eventually(5000)(lc == AppState.Background) { ms =>
      println(s"[gallery] measured: hidden -> Background in $ms ms")
      check(
        "hiding the app (Cmd-H) puts it in the background",
        hid && lc == AppState.Background && onScreen(DeviceDemo.stateLabel(AppState.Background)),
        s"hid $hid, $lc"
      )
      val _ = AppleDevice.testing.hide(false)
      eventually(5000)(lc == AppState.Foreground) { ms =>
        println(s"[gallery] measured: unhidden -> Foreground in $ms ms")
        check(
          "unhiding it brings it back to the foreground, counted once",
          lc == AppState.Foreground && onScreen(DeviceDemo.returnsLabel(1)),
          s"$lc, returns ${demo.returns.now}"
        )
        val minimised = AppleDevice.testing.miniaturize(true)
        eventually(5000)(lc == AppState.Background) { ms =>
          println(s"[gallery] measured: $minimised window(s) minimised -> Background in $ms ms")
          check(
            "minimising its window puts it in the background",
            minimised > 0 && lc == AppState.Background,
            s"$minimised minimised, $lc"
          )
          val _ = AppleDevice.testing.miniaturize(false)
          eventually(5000)(lc == AppState.Foreground) { ms =>
            println(s"[gallery] measured: restored -> Foreground in $ms ms")
            check(
              "restoring it brings it back to the foreground, counted again",
              lc == AppState.Foreground && onScreen(DeviceDemo.returnsLabel(2)),
              s"$lc, returns ${demo.returns.now}"
            )
            macNotifications(check, click, onScreen, demo)(next)
          }
        }
      }
    }
  }

  /** The macOS gallery is a plain executable, outside an app bundle, so `UNUserNotificationCenter` cannot be asked: the
    * request throws, naming why, and the section shows it.
    */
  private def macNotifications(
    check:    Check,
    click:    String => Boolean,
    onScreen: String => Boolean,
    demo:     DeviceDemo
  )(
    next: () => Unit
  ): Unit = {
    val clicked = click("Ask for notifications")
    val answer = demo.notifications.now
    check(
      "outside an app bundle, asking for notifications throws at once, naming why, and the section shows it",
      clicked && answer.contains("an app bundle") && onScreen(answer),
      s"clicked $clicked; $answer"
    )
    // Asked for all the same: nothing may end the process.
    val shown = click("Notify now") && click("Notify in 5 s") && click("Take them down")
    check(
      "outside an app bundle there are no notifications: the section says so, and its buttons do no harm",
      shown && AppleNotifications.availability.isInstanceOf[Availability.Unavailable] &&
        onScreen(NoticesDemo.ableLabel(AppleNotifications.availability)),
      s"$shown; ${AppleNotifications.availability}"
    )
    next()
  }

  /** iOS: the build script opens Settings over the gallery and launches it again, and answers the notifications alert
    * "Don't Allow" through XCUITest. The microphone it granted with `simctl privacy` before the launch.
    */
  private def iosSteps(
    check:    Check,
    click:    String => Boolean,
    onScreen: String => Boolean,
    demo:     DeviceDemo
  )(
    next: () => Unit
  ): Unit = {
    def answer = demo.notifications.now
    val notAsked = AppleDevice.testing.notYetAsked(Permission.Notifications)
    check(
      "notifications start Denied, not yet asked: the build script installed the app afresh",
      answer == "Notifications: Denied" && onScreen(answer) && notAsked,
      s"$answer; not yet asked: $notAsked (a refusal left by an earlier run would answer with no alert)"
    )
    var microphone = Option.empty[PermissionStatus]
    val before = Try(ApplePermissions.status(Permission.Microphone))
    ApplePermissions.request(Permission.Microphone)(s => microphone = Some(s))
    val synchronous = microphone
    eventually(5000)(microphone.isDefined) { _ =>
      check(
        "the microphone, granted by simctl privacy, is Granted, and asking answers Granted on a later turn, no dialog",
        before.toOption.contains(PermissionStatus.Granted) && synchronous.isEmpty &&
          microphone.contains(PermissionStatus.Granted),
        s"status $before; right after the request $synchronous; then $microphone"
      )
      drive("home")
      eventually(20000)(lc == AppState.Background) { ms =>
        println(s"[gallery] measured: Settings launched -> Background in $ms ms after the DRIVE line")
        check(
          "another app in front puts the app in the background",
          lc == AppState.Background && onScreen(DeviceDemo.stateLabel(AppState.Background)),
          lc.toString
        )
        drive("front")
        eventually(20000)(lc == AppState.Foreground) { ms =>
          println(s"[gallery] measured: relaunched -> Foreground in $ms ms after the DRIVE line")
          check(
            "launching it again brings the same process to the foreground, counted once",
            lc == AppState.Foreground && onScreen(DeviceDemo.returnsLabel(1)),
            s"$lc, returns ${demo.returns.now}"
          )
          // The alert is SpringBoard's, over the app: Android pauses the Activity under its dialog, and on iOS the scene
          // is not even deactivated (measured, #114). Either way the app stays in the foreground.
          val watch = Owner()
          var sawBackground = false
          Signal.effect { if AppleLifecycle.state() == AppState.Background then sawBackground = true }(using watch)
          val clicked = click("Ask for notifications")
          val asked = answer
          drive("deny")
          eventually(90000)(answer != DeviceDemo.asking) { ms =>
            println(s"[gallery] measured: \"Don't Allow\" answered in $ms ms after the DRIVE line")
            check(
              "\"Don't Allow\" in the system's alert answers Denied, on screen",
              clicked && asked == DeviceDemo.asking && answer == "Notifications: Denied" && onScreen(answer),
              s"clicked $clicked; while asking: $asked; then: $answer"
            )
            check("the app stayed in the foreground under the alert", !sawBackground, "")
            watch.dispose()
            val _ = click("Ask for notifications")
            eventually(5000)(answer != DeviceDemo.asking) { ms =>
              check(
                "asking again answers Denied at once, with no alert: iOS asks once, then only Settings can change it",
                answer == "Notifications: Denied",
                s"$answer after $ms ms"
              )
              next()
            }
          }
        }
      }
    }
  }

  /** The run's last check: the terminate hook runs, and prints the verdict. macOS terminates for real
    * (`NSApp.terminate`, the process ends after the hooks); iOS posts `UIApplication.willTerminateNotification`, since
    * an app may not end itself and `simctl terminate` kills it without one (measured, #114). A hook that does not run
    * leaves the macOS run without a verdict, which fails it, and fails the iOS run after 5 s.
    */
  def terminate(
    check:   Check,
    verdict: () => Unit
  ): Unit = {
    var ran = false
    val _ = AppleLifecycle.onTerminate { () =>
      ran = true
      check(
        if ios then "the terminate hook runs on UIApplication.willTerminateNotification"
        else "the terminate hook runs from NSApp.terminate",
        true,
        ""
      )
      verdict()
      System.out.flush()
    }
    println("[gallery] terminating: the verdict comes from the terminate hook")
    System.out.flush()
    AppleApp.postToUiAfter(5000) { () =>
      if !ran then {
        check("the terminate hook runs", false, "no will-terminate within 5 s")
        verdict()
        System.out.flush()
      }
    }
    AppleDevice.testing.terminate()
  }

}
