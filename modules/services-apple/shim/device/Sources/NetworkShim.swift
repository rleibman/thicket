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

// The device's connection (thicket.device.Network). A file and an object of its own: see
// build-shim.sh. The ABI is DeviceAbi's "network" group.

import Foundation
import Network

public typealias thk_dev_int_cb = @convention(c) (Int64, Int32) -> Void

private let monitor = NWPathMonitor()
private var started = false
private var connection: Int32 = 1
private var report: ((Int32) -> Void)?

private func code(_ path: NWPath) -> Int32 {
  guard path.status == .satisfied else { return 0 }
  return path.isExpensive || path.isConstrained ? 2 : 1
}

private func set(_ now: Int32) {
  if now == connection { return }
  connection = now
  report?(now)
}

@_cdecl("thk_dev_network_start")
public func thk_dev_network_start(_ changed: @escaping thk_dev_int_cb, _ ctx: Int64) -> Int32 {
  if started { return connection }
  started = true
  // The monitor knows nothing until its first update, a few ms after it starts, on its own queue:
  // waited for, so that an app does not start by saying it is offline. Not heard in time, it is
  // taken to be online, and the update corrects that.
  let first = DispatchSemaphore(value: 0)
  let lock = NSLock()
  var heard: Int32?
  monitor.pathUpdateHandler = { path in
    let now = code(path)
    lock.lock()
    let isFirst = heard == nil
    heard = now
    lock.unlock()
    if isFirst { first.signal() }
    DispatchQueue.main.async { set(now) }
  }
  monitor.start(queue: DispatchQueue(label: "thicket.network"))
  _ = first.wait(timeout: .now() + 0.25)
  lock.lock()
  connection = heard ?? 1
  lock.unlock()
  report = { changed(ctx, $0) }
  return connection
}

@_cdecl("thk_dev_test_network")
public func thk_dev_test_network(_ connection: Int32) {
  set(connection)
}
