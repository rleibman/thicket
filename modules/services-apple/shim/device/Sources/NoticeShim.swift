// The app's own notifications (thicket.notifications.Notifications). A file and an object of its
// own: see build-shim.sh. The ABI is DeviceAbi's "notices" group.

import Foundation
import UserNotifications

public typealias thk_dev_text_cb = @convention(c) (Int64, UnsafePointer<CChar>) -> Void

private var centre: UNUserNotificationCenter { UNUserNotificationCenter.current() }

private final class Taps: NSObject, UNUserNotificationCenterDelegate {
  private var tell: ((String) -> Void)?
  private var waiting: String?

  func listen(_ f: @escaping (String) -> Void) {
    tell = f
    if let id = waiting {
      waiting = nil
      DispatchQueue.main.async { f(id) }
    }
  }

  private func opened(_ id: String) {
    if let f = tell { f(id) } else { waiting = id }
  }

  /// While the app is in front the system shows nothing by itself.
  func userNotificationCenter(
    _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
    withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void
  ) {
    done([.banner, .list, .sound])
  }

  func userNotificationCenter(
    _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
    withCompletionHandler done: @escaping () -> Void
  ) {
    let id = response.notification.request.identifier
    // Not when it is dismissed.
    if response.actionIdentifier == UNNotificationDefaultActionIdentifier {
      DispatchQueue.main.async { self.opened(id) }
    }
    done()
  }
}

/// The centre does not hold its delegate.
private var taps: Taps?

@_cdecl("thk_dev_notice_early")
public func thk_dev_notice_early() {
  // Asking for the centre outside a bundle ends the process.
  if taps != nil || Bundle.main.bundleIdentifier == nil { return }
  let t = Taps()
  taps = t
  centre.delegate = t
}

@_cdecl("thk_dev_notice_start")
public func thk_dev_notice_start(_ opened: @escaping thk_dev_text_cb, _ ctx: Int64) {
  thk_dev_notice_early()
  taps?.listen { id in id.withCString { opened(ctx, $0) } }
}

@_cdecl("thk_dev_notice_put")
public func thk_dev_notice_put(
  _ id: UnsafePointer<CChar>, _ title: UnsafePointer<CChar>, _ body: UnsafePointer<CChar>, _ at_millis: Int64
) {
  let content = UNMutableNotificationContent()
  content.title = String(cString: title)
  content.body = String(cString: body)
  content.sound = .default
  let at = Date(timeIntervalSince1970: Double(at_millis) / 1000)
  let left = at.timeIntervalSinceNow
  var trigger: UNNotificationTrigger?
  if left > 60 {
    // A moment, not a time of day: named in UTC, so that no change of zone or of summer time moves
    // it. Whole seconds is all it knows: the next one, never early.
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(secondsFromGMT: 0)!
    let whole = Date(timeIntervalSince1970: at.timeIntervalSince1970.rounded(.up))
    var parts = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: whole)
    parts.calendar = calendar
    parts.timeZone = calendar.timeZone
    trigger = UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)
  } else if left > 0 {
    trigger = UNTimeIntervalNotificationTrigger(timeInterval: left, repeats: false)
  }
  centre.add(UNNotificationRequest(identifier: String(cString: id), content: content, trigger: trigger)) { error in
    if let e = error { NSLog("thicket: a notification was refused: %@", e.localizedDescription) }
  }
}

@_cdecl("thk_dev_notice_remove")
public func thk_dev_notice_remove(_ id: UnsafePointer<CChar>) {
  let ids = [String(cString: id)]
  centre.removePendingNotificationRequests(withIdentifiers: ids)
  centre.removeDeliveredNotifications(withIdentifiers: ids)
}

@_cdecl("thk_dev_notice_remove_all")
public func thk_dev_notice_remove_all() {
  centre.removeAllPendingNotificationRequests()
  centre.removeAllDeliveredNotifications()
}

@_cdecl("thk_dev_test_notice_count")
public func thk_dev_test_notice_count(_ shown: Int32) -> Int32 {
  // The answer comes on a queue of the system's own.
  let done = DispatchSemaphore(value: 0)
  var count = -1
  if shown != 0 {
    centre.getDeliveredNotifications { count = $0.count; done.signal() }
  } else {
    centre.getPendingNotificationRequests { count = $0.count; done.signal() }
  }
  return done.wait(timeout: .now() + 5) == .timedOut ? -1 : Int32(count)
}
