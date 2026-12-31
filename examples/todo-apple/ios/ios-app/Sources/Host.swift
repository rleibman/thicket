import UIKit

// Scene-based by necessity: iOS 27 traps at launch on apps that only implement the old
// window-on-AppDelegate lifecycle (S3). A scene delegate cannot live inside the Scala
// Native static archive, so the host owns `@main` and the renderer is handed a root view
// that already exists — the mirror image of macOS, where `AppleApp.run` never returns.

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
  /// Scala Native is initialised here, before UIKit runs, and not later in scene setup.
  ///
  /// Its collector records the main thread's stack base as the address of a local inside
  /// its own initialisation, and scans only from there down to the current stack pointer.
  /// Called from scene setup, that base sat deep inside UIKit's launch — and every later
  /// entry into Scala, from the run loop, runs nearer the true base of the stack, outside
  /// the range scanned. Objects referenced only from the main thread's stack were then
  /// invisible to the collector, freed while live, and their memory reused (#22). The top
  /// of `main` is the shallowest frame the host owns, so everything after it is in range.
  static func main() {
    ScalaNativeInit()
    UIApplicationMain(CommandLine.argc, CommandLine.unsafeArgv, nil, NSStringFromClass(AppDelegate.self))
  }

  func application(
    _ application: UIApplication,
    configurationForConnecting connectingSceneSession: UISceneSession,
    options: UIScene.ConnectionOptions
  ) -> UISceneConfiguration {
    let config = UISceneConfiguration(name: "Default", sessionRole: connectingSceneSession.role)
    config.delegateClass = SceneDelegate.self
    return config
  }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
  var window: UIWindow?

  func scene(
    _ scene: UIScene,
    willConnectTo session: UISceneSession,
    options connectionOptions: UIScene.ConnectionOptions
  ) {
    guard let windowScene = scene as? UIWindowScene else { return }
    let w = UIWindow(windowScene: windowScene)
    let vc = UIViewController()
    vc.view.backgroundColor = .systemBackground
    // A navigation controller so the title the renderer sets has somewhere to appear.
    // Navigation *within* the app is the framework's own NavHost, not UIKit's stack: the
    // element tree is what changes, exactly as it does on macOS.
    let nav = UINavigationController(rootViewController: vc)
    w.rootViewController = nav
    w.makeKeyAndVisible()
    window = w

    sui_set_root_view(Unmanaged.passUnretained(vc.view!).toOpaque())

    // The screens the app had when iOS closed it in the background, and the link it was started with.
    if let screens = session.stateRestorationActivity?.userInfo?["screens"] as? String {
      sui_restore_screens(screens)
    }
    connectionOptions.urlContexts.forEach { sui_open_link($0.url.absoluteString) }
    connectionOptions.userActivities.compactMap(\.webpageURL).forEach { sui_open_link($0.absoluteString) }

    // Deferred a run-loop turn so mounting does not happen inside scene setup, where the
    // launch watchdog is counting. Still the main thread, which is the only non-Scala
    // thread allowed to enter Scala (S1).
    DispatchQueue.main.async { thicket_todo_start() }
  }

  /// A link of a scheme in the Info.plist, followed while the app runs.
  func scene(_ scene: UIScene, openURLContexts contexts: Set<UIOpenURLContext>) {
    contexts.forEach { sui_open_link($0.url.absoluteString) }
  }

  /// A web address of a site that names this app (associated domains), the same.
  func scene(_ scene: UIScene, continue activity: NSUserActivity) {
    if let url = activity.webpageURL { sui_open_link(url.absoluteString) }
  }

  /// iOS asks when the app leaves the screen, and gives it back above if it has closed it meanwhile.
  /// The activity's name is in the Info.plist's NSUserActivityTypes.
  func stateRestorationActivity(for scene: UIScene) -> NSUserActivity? {
    guard let screens = sui_screens().map({ String(cString: $0) }), !screens.isEmpty else { return nil }
    let activity = NSUserActivity(activityType: "\(Bundle.main.bundleIdentifier ?? "app").screens")
    activity.userInfo = ["screens": screens]
    return activity
  }
}
