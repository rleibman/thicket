// thicket-services-apple: the app's lifecycle and permissions on macOS and iOS (#114,
// docs/16-device-services.md §16.3).
//
// PUSH, ON THE MAIN THREAD ONLY. Unlike thicket-http-apple this library calls into Scala, and
// only ever from the main thread, the one non-Scala thread allowed to enter Scala (S1): the
// observers are registered on the main queue, and each permission answer, which the platform
// delivers on a queue of its own, is moved to the main queue before the callback is called.
// The Scala side wraps every callback in GcState.guarded (S3).
//
// Swift rather than a C helper like thicket_keychain.c: the observers are block-based
// NotificationCenter registrations, the permission APIs take completion blocks, and location is
// a CLLocationManagerDelegate, an Objective-C class (#118). Location is here, not in a library of
// thicket-location-apple's own, because the permission needs the same manager and delegate: the
// answer to requestWhenInUseAuthorization arrives only as the delegate's authorisation change.
//
// The declarations are checked against tools/shim-gen's DeviceAbi by DeviceConsistencySpec.

// Asking for the device's owner (thicket.device.OwnerCheck). A file and an object of its own: see
// build-shim.sh. The ABI is DeviceAbi's "ownerCheck" group.

import Foundation
import LocalAuthentication

#if os(iOS)
  import UIKit
#endif

public typealias thk_dev_int_cb = @convention(c) (Int64, Int32) -> Void

@_cdecl("thk_dev_owner_availability")
public func thk_dev_owner_availability() -> Int32 {
  #if os(iOS)
    let usage = Bundle.main.object(forInfoDictionaryKey: "NSFaceIDUsageDescription") as? String
    if (usage ?? "").isEmpty { return 2 }
  #endif
  var error: NSError?
  if LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) { return 0 }
  return error?.code == LAError.passcodeNotSet.rawValue ? 1 : 3
}

/// Runs `f` once the app is active: a prompt asked for while it is still coming to the front is
/// cancelled by the system. After a second it runs anyway, and the system says no if it must.
private func whenActive(_ f: @escaping () -> Void) {
  #if os(iOS)
    if UIApplication.shared.applicationState == .active { return f() }
    var observer: NSObjectProtocol?
    var ran = false
    let once = {
      if ran { return }
      ran = true
      if let o = observer { NotificationCenter.default.removeObserver(o) }
      f()
    }
    observer = NotificationCenter.default.addObserver(
      forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in once() }
    DispatchQueue.main.asyncAfter(deadline: .now() + 1, execute: once)
  #else
    f()
  #endif
}

@_cdecl("thk_dev_owner_ask")
public func thk_dev_owner_ask(
  _ reason: UnsafePointer<CChar>, _ answered: @escaping thk_dev_int_cb, _ ctx: Int64
) {
  let why = String(cString: reason)
  whenActive {
    // A context keeps what it was told: a new one each time, so that each prompt asks.
    let context = LAContext()
    context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: why) { passed, _ in
      // The answer comes on a queue of the system's. The context is held until then.
      DispatchQueue.main.async {
        _ = context
        answered(ctx, passed ? 1 : 0)
      }
    }
  }
}

@_cdecl("thk_dev_owner_clock_millis")
public func thk_dev_owner_clock_millis() -> Int64 {
  Int64(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / 1_000_000)
}
