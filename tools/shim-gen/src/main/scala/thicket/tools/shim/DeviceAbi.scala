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

package thicket.tools.shim

import thicket.tools.shim.Abi.{Fn, Group}
import thicket.tools.shim.Abi.CType.*

/** The `thk_dev_*` ABI: `thicket-services-apple`'s Swift library, the app's lifecycle and permissions on macOS and iOS
  * (#114, docs/16 §16.3).
  *
  * Its own surface, header, externs and Swift library, like [[HttpAbi]]: an app that does not depend on
  * `thicket-services-apple` links none of it, nor the UserNotifications and AVFoundation frameworks it names.
  *
  * **Push, on the main thread only.** Unlike HTTP, this surface calls into Scala: the lifecycle observers are
  * registered on the main queue, and every permission answer — which the platform delivers on a queue of its own — is
  * moved to the main queue before the callback is called. The main thread is the only non-Scala thread allowed to enter
  * Scala (S1), and the Scala side wraps each callback in `GcState.guarded`, since the run loop holds it Unmanaged (S3).
  *
  * Permissions are numbered as `thicket.device.Permission`'s ordinals: 0 Location, 1 Camera, 2 Microphone, 3
  * Notifications. A status is 0 granted, 1 denied, 2 restricted, 3 not yet asked, -1 not supported by this build.
  * `thicket_device.h` defines the callback types, `thk_dev_void_cb`, `thk_dev_int_cb` and `thk_dev_text_cb`.
  */
object DeviceAbi {

  private val permission = Abi.p("permission", I32)

  val lifecycle: List[Fn] = List(
    Fn(
      "thk_dev_lifecycle_start",
      I32,
      List(Abi.p("changed", IntCb), Abi.p("ctx", I64)),
      doc = "Starts following the app on and off screen and returns where it is now: 1 on screen, 0 not.\n" +
        "   `changed` is called on the main thread with 1 or 0 at each change after that. iOS: a scene\n" +
        "   entering the foreground, and the last one entering the background. macOS: NSApp's occlusion\n" +
        "   state, so a hidden app, a minimised window or a covered one is off screen. Once per process."
    ),
    Fn(
      "thk_dev_on_terminate",
      Void,
      List(Abi.p("terminating", VoidCb), Abi.p("ctx", I64)),
      doc = "Calls `terminating` on the main thread on the platform's will-terminate notification.\n" +
        "   Once per process. iOS rarely sends it; macOS sends it from NSApp.terminate."
    )
  )

  val leaving: List[Fn] = List(
    Fn(
      "thk_dev_work_begin",
      I32,
      List(Abi.p("name", Str), Abi.p("expired", VoidCb), Abi.p("ctx", I64)),
      doc = "Asks for time to go on when the app is left: 1 given, 0 none. One request at a time. `expired` is\n" +
        "   called on the main thread when iOS takes it back, and the request is over then. macOS: keeps App\n" +
        "   Nap and sudden termination away, and never expires."
    ),
    Fn("thk_dev_work_end", Void, Nil, doc = "The work is done. Nothing if there is no request."),
    Fn(
      "thk_dev_hide_in_switcher",
      Void,
      List(Abi.p("hide", I32)),
      doc = "iOS: covers every scene while it is not active, which is before iOS takes the app switcher's\n" +
        "   picture. macOS: nothing."
    )
  )

  val ownerCheck: List[Fn] = List(
    Fn(
      "thk_dev_owner_availability",
      I32,
      Nil,
      doc = "Whether the owner can be asked for now: 0 yes, 1 no passcode or password is set, 2 the app has no\n" +
        "   NSFaceIDUsageDescription (iOS), 3 not for another reason."
    ),
    Fn(
      "thk_dev_owner_ask",
      Void,
      List(Abi.p("reason", Str), Abi.p("answered", IntCb), Abi.p("ctx", I64)),
      doc = "LAPolicy.deviceOwnerAuthentication: biometrics, else the passcode or password. `answered` is called\n" +
        "   once, always later, on the main thread: 1 the owner passed, 0 anything else."
    ),
    Fn(
      "thk_dev_owner_clock_millis",
      I64,
      Nil,
      doc = "A clock that runs while the device sleeps and that setting the date does not move."
    )
  )

  val network: List[Fn] = List(
    Fn(
      "thk_dev_network_start",
      I32,
      List(Abi.p("changed", IntCb), Abi.p("ctx", I64)),
      doc = "Starts following the connection and returns it as it is now: 0 none, 1 online, 2 online and expensive\n" +
        "   or in Low Data Mode. `changed` is called on the main thread at each change after that. Once per\n" +
        "   process."
    )
  )

  val notices: List[Fn] = List(
    Fn(
      "thk_dev_notice_early",
      Void,
      Nil,
      doc =
        "Becomes the notification centre's delegate, if the process is in an app bundle. Before main: a tap that\n" +
          "   starts the app is told only to a delegate that is there before the app has launched, and one set a\n" +
          "   single run-loop turn after its scene connects is too late (measured, iOS 27)."
    ),
    Fn(
      "thk_dev_notice_start",
      Void,
      List(Abi.p("opened", TextCb), Abi.p("ctx", I64)),
      doc = "Calls `opened` on the main thread, always later, with the id of each notification the user opens, and\n" +
        "   of the one opened before this. Once per process, before the others; only in an app bundle."
    ),
    Fn(
      "thk_dev_notice_put",
      Void,
      List(Abi.p("id", Str), Abi.p("title", Str), Abi.p("body", Str), Abi.p("at_millis", I64)),
      doc = "Puts one up at `at_millis` since 1970, or at once if that has passed. One of the same id is replaced."
    ),
    Fn(
      "thk_dev_notice_remove",
      Void,
      List(Abi.p("id", Str)),
      doc = "Takes it down if it is up, and forgets it if it is still to come."
    ),
    Fn(
      "thk_dev_notice_remove_all",
      Void,
      Nil,
      doc = "The same for every one of the app's."
    )
  )

  val permissions: List[Fn] = List(
    Fn(
      "thk_dev_permission_missing",
      Str,
      List(permission),
      doc = "What the app must declare before it may ask, or \"\" when nothing is missing: an Info.plist\n" +
        "   usage key (iOS terminates an app that asks without one), or an app bundle (notifications).\n" +
        "   A string that lives as long as the process."
    ),
    Fn(
      "thk_dev_permission_status",
      I32,
      List(permission),
      doc = "The answer as it stands, without asking: 0 granted, 1 denied, 2 restricted, 3 not yet\n" +
        "   asked, 4 UserNotifications did not answer within 5 s (#128). Waits for that answer, usually a\n" +
        "   few ms, so Scala marks the call blocking.",
      blocking = true
    ),
    Fn(
      "thk_dev_permission_request",
      Void,
      List(permission, Abi.p("answered", IntCb), Abi.p("ctx", I64)),
      doc = "Asks the user (the system shows its dialog only while the answer is not yet given) and calls\n" +
        "   `answered` with the resulting status, always later, on the main thread."
    )
  )

  private val out = (n: String) => Abi.p(n, OutF64)

  val location: List[Fn] = List(
    Fn(
      "thk_dev_location_availability",
      I32,
      Nil,
      doc = "Whether positions can be had now: 0 yes, 1 not yet asked or denied (needs the permission),\n" +
        "   2 location services off in Settings, 3 restricted. CLLocationManager's authorisation, and\n" +
        "   locationServicesEnabled once that allows it (#118)."
    ),
    Fn(
      "thk_dev_location_start",
      I64,
      List(Abi.p("fine", I32), Abi.p("fixed", VoidCb), Abi.p("ctx", I64)),
      doc = "Adds a listener and returns its id: `fixed` is called on the main thread for each position,\n" +
        "   which thk_dev_location_fix(0, ...) reads from inside the call. The manager updates while any\n" +
        "   listener is left, kCLLocationAccuracyBest if one is `fine` (1), else ...Kilometer."
    ),
    Fn(
      "thk_dev_location_stop",
      Void,
      List(Abi.p("id", I64)),
      doc = "Removes a listener; the last one gone, stopUpdatingLocation. An unknown id is ignored."
    ),
    Fn(
      "thk_dev_location_fix",
      I32,
      List(
        Abi.p("which", I32),
        out("latitude"),
        out("longitude"),
        out("accuracy"),
        out("altitude"),
        out("time_millis")
      ),
      doc = "A position, written out: `which` 0 the one being delivered, 1 the manager's last known one.\n" +
        "   Returns 0, writing nothing, when there is none. NaN for an accuracy or an altitude the\n" +
        "   platform does not give; the altitude is above the WGS 84 ellipsoid."
    )
  )

  val testing: List[Fn] = List(
    Fn(
      "thk_dev_test_hide",
      I32,
      List(Abi.p("hidden", I32)),
      doc = "macOS: hides (1) or unhides (0) the app, as Cmd-H does. Returns 1, or 0 on iOS, where an\n" +
        "   app cannot leave the screen by itself."
    ),
    Fn(
      "thk_dev_test_miniaturize",
      I32,
      List(Abi.p("miniaturized", I32)),
      doc = "macOS: minimises (1) or restores (0) the app's visible windows. Returns how many, 0 on iOS."
    ),
    Fn(
      "thk_dev_test_screen_locked",
      I32,
      Nil,
      doc = "macOS: 1 while the login session's screen is locked, which occludes every window, so the\n" +
        "   app is off screen whatever it does. 0 otherwise, and always on iOS."
    ),
    Fn(
      "thk_dev_test_location_listeners",
      I32,
      Nil,
      doc = "How many location listeners the library has: the manager is updating while it is not 0."
    ),
    Fn(
      "thk_dev_test_work_held",
      I32,
      Nil,
      doc = "1 while a request for time to finish work is held from the system."
    ),
    Fn("thk_dev_test_work_expire", Void, Nil, doc = "What the system does when the time is up."),
    Fn(
      "thk_dev_test_covers",
      I32,
      List(Abi.p("away", I32)),
      doc = "iOS: posts UIScene's will-deactivate (1) or did-activate (0) notification for each scene and\n" +
        "   returns how many covers are up. macOS: 0."
    ),
    Fn(
      "thk_dev_test_network",
      Void,
      List(Abi.p("connection", I32)),
      doc = "What the system does when the connection changes to `connection`, numbered as above."
    ),
    Fn(
      "thk_dev_test_notice_count",
      I32,
      List(Abi.p("shown", I32)),
      doc = "How many notifications are up (`shown` 1) or still to come (0); -1 with no answer within 5 s.",
      blocking = true
    ),
    Fn(
      "thk_dev_test_terminate",
      Void,
      Nil,
      doc = "macOS: NSApp.terminate, the real path; the process exits after the will-terminate\n" +
        "   observers run. iOS: posts UIApplication.willTerminateNotification, since an app may not\n" +
        "   end itself and simctl's terminate kills it without one."
    )
  )

  val groups: List[Group] = List(
    Group("lifecycle", lifecycle),
    Group(
      "leaving",
      leaving,
      doc = "Leaving the app: finishing work, and hiding the screen in the app switcher."
    ),
    Group(
      "ownerCheck",
      ownerCheck,
      doc = "Asking for the device's owner. In an object of its own, so only an app that uses it links\n" +
        "   LocalAuthentication."
    ),
    Group("network", network, doc = "NWPathMonitor, in an object of its own too."),
    Group(
      "notices",
      notices,
      doc = "UNUserNotificationCenter, for thicket-notifications-apple; in an object of its own. Only for a process\n" +
        "   in an app bundle: see thk_dev_permission_missing."
    ),
    Group("permissions", permissions),
    Group("location", location, doc = "CLLocationManager, for thicket-location-apple (#118)."),
    Group("testing", testing, doc = "For self-tests: what a user would do.")
  )

  val all: List[Fn] = groups.flatMap(_.fns)

}
