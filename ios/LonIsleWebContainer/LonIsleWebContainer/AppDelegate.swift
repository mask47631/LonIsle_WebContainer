import UIKit
import UserNotifications

/// AppDelegate — 处理推送注册、生命周期事件
/// LonIsleApp.swift (SwiftUI) 需使用 @UIApplicationDelegateAdaptor 注入
class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        // 设置推送通知代理
        let center = UNUserNotificationCenter.current()
        center.delegate = PushModule.shared

        // 检查启动来源（推送启动等）
        if let notification = launchOptions?[.remoteNotification] as? [String: Any] {
            print("[LonIsle] 通过推送启动, payload: \(notification)")
        }

        return true
    }

    // MARK: - APNs Token 回调

    func application(
        _ application: UIApplication,
        didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        PushModule.shared.didRegisterForRemoteNotifications(deviceToken: deviceToken)
    }

    func application(
        _ application: UIApplication,
        didFailToRegisterForRemoteNotificationsWithError error: Error
    ) {
        PushModule.shared.didFailToRegisterForRemoteNotifications(error: error)
    }

    // MARK: - 后台/前台生命周期

    func applicationDidEnterBackground(_ application: UIApplication) {
        // 通知 Web 端 App 进入后台
        notifyWeb(event: "app.onPause", data: ["timestamp": Date().timeIntervalSince1970])
    }

    func applicationWillEnterForeground(_ application: UIApplication) {
        // 清除角标
        application.applicationIconBadgeNumber = 0
        // 通知 Web 端 App 回到前台
        notifyWeb(event: "app.onResume", data: ["timestamp": Date().timeIntervalSince1970])
    }

    // MARK: - Private

    private func notifyWeb(event: String, data: [String: Any]) {
        PushModule.shared.setWebNotifyCallback { event, data in
            // 通过 NotificationCenter 广播给 LonIsleWebViewWrapper
            NotificationCenter.default.post(
                name: NSNotification.Name("LonIslePushEvent"),
                object: nil,
                userInfo: ["event": event, "data": data]
            )
        }
    }
}
