import UIKit
import UserNotifications
#if canImport(FirebaseMessaging)
import FirebaseCore
import FirebaseMessaging
#endif

/// Notifications on this phone, through Firebase like on Android. Builds without a
/// GoogleService-Info.plist (development, checks) simply have none.
@MainActor
enum Push {
    static var ready = false
    /// The chat on screen, as a route: its messages are being read already.
    static var reading: String?

    /// A chat was opened: what's on the lock screen about it has been seen.
    static func seen(_ channel: String) {
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { all in
            let old = all.filter { ["message:\(channel)", "request:\(channel)"].contains($0.request.content.userInfo["tag"] as? String ?? "") }.map(\.request.identifier)
            if !old.isEmpty { center.removeDeliveredNotifications(withIdentifiers: old) }
        }
    }

    static func allowed() async -> Bool { [.authorized, .provisional, .ephemeral].contains(await UNUserNotificationCenter.current().notificationSettings().authorizationStatus) }

    /// Asks when it may, and registers this phone. True when notifications are allowed.
    @discardableResult
    static func start(ask: Bool) async -> Bool {
        guard ready else { return await allowed() }
        let center = UNUserNotificationCenter.current(), status = await center.notificationSettings().authorizationStatus
        if status == .notDetermined { guard ask, (try? await center.requestAuthorization(options: [.alert, .badge, .sound])) == true else { return false } } else if status == .denied { return false }
        UIApplication.shared.registerForRemoteNotifications()
        return true
    }

    static func forget(_ store: Store) async {
        #if canImport(FirebaseMessaging)
        guard ready, let token = try? await Messaging.messaging().token() else { return }
        _ = try? await store.api.call("DELETE", "/api/push/devices", ["token": token])
        #endif
    }

    /// The notifications page is open: what's on the lock screen has been seen.
    static func clear() {
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        UNUserNotificationCenter.current().setBadgeCount(0)
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    @MainActor var store: Store? { didSet { hand() } }
    @MainActor var nav: Nav? { didSet { if let r = waiting { nav?.open(r); waiting = nil } } }
    /// Tapped before the app was up.
    @MainActor private var waiting: String?
    @MainActor private var token: String?

    func application(_ app: UIApplication, didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        #if canImport(FirebaseMessaging)
        if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
            FirebaseApp.configure()
            Messaging.messaging().delegate = self
            Push.ready = true
        }
        #endif
        return true
    }

    /// Tell Toka this phone wants the signed-in person's notifications. Safe to repeat.
    @MainActor private func hand() {
        guard let token, let store, store.signedIn else { return }
        Task { _ = try? await store.api.call("POST", "/api/push/devices", ["token": token, "platform": "ios"]) }
    }
    @MainActor fileprivate func got(_ t: String?) { token = t; hand() }

    func application(_ app: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken t: Data) {
        #if canImport(FirebaseMessaging)
        Messaging.messaging().apnsToken = t
        Messaging.messaging().token { t, _ in Task { @MainActor in self.got(t) } }
        #endif
    }

    /// While the app is open it shows the news itself, but a message only shows in the chat it belongs to.
    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions {
        let info = n.request.content.userInfo, chat = (info["type"] as? String)?.hasPrefix("message") == true, route = info["route"] as? String
        await MainActor.run { store?.notified() }
        return await MainActor.run { chat && Push.reading != route } ? [.banner, .sound] : []
    }
    func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        guard let route = r.notification.request.content.userInfo["route"] as? String, route.hasPrefix("/") else { return }
        await MainActor.run { if let nav { nav.open(route) } else { waiting = route } }
    }
}

#if canImport(FirebaseMessaging)
extension AppDelegate: MessagingDelegate {
    func messaging(_ m: Messaging, didReceiveRegistrationToken t: String?) { Task { @MainActor in self.got(t) } }
}
#endif
