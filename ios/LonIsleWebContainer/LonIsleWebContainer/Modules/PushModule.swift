import UIKit
import UserNotifications

/// 推送模块
/// 负责 APNs 注册、Token 管理和 Bridge 交互
class PushModule: NSObject {

    static let shared = PushModule()

    private var pendingRegisterCallback: (([String: Any]) -> Void)?
    private var isRegistered = false

    private override init() {
        super.init()
    }

    /// 获取推送渠道信息（供 device.getPushChannel 使用）
    static func getChannelInfo() -> [String: Any] {
        return shared.channelInfo
    }

    var channelInfo: [String: Any] {
        let storedToken = UserDefaults.standard.string(forKey: "lonisle_deviceToken") ?? ""
        return [
            "platform": "iOS",
            "pushToken": storedToken,
            "tokenType": "apns",
            "apns": true,
            "sdkChannel": "APNs",
            "sdkVersion": "native",
            "registered": isRegistered,
            "environment": isProduction() ? "production" : "development",
            "osVersion": UIDevice.current.systemVersion
        ]
    }

    /// 判断当前是生产环境还是开发环境
    private func isProduction() -> Bool {
        #if DEBUG
        return false
        #else
        // 检查 embedded.mobileprovision 判断
        if let provisionPath = Bundle.main.path(forResource: "embedded", ofType: "mobileprovision") {
            return (try? String(contentsOfFile: provisionPath, encoding: .ascii))?.contains("Production") ?? false
        }
        return false
        #endif
    }

    // MARK: - 注册推送

    /// 请求推送权限并注册 APNs
    func register(callback: (([String: Any]) -> Void)? = nil) {
        pendingRegisterCallback = callback

        let center = UNUserNotificationCenter.current()
        center.delegate = self

        // 请求通知权限（alert + sound + badge）
        center.requestAuthorization(options: [.alert, .sound, .badge]) { granted, error in
            DispatchQueue.main.async {
                if granted {
                    // 注册远程通知（触发 AppDelegate 的 didRegisterForRemoteNotifications）
                    UIApplication.shared.registerForRemoteNotifications()
                    self.pendingRegisterCallback?([
                        "status": "registering",
                        "granted": true,
                        "message": "推送权限已获取，正在注册 APNs..."
                    ])
                } else {
                    let errMsg = error?.localizedDescription ?? "用户拒绝了推送权限"
                    self.pendingRegisterCallback?([
                        "status": "denied",
                        "granted": false,
                        "error": errMsg
                    ])
                    self.pendingRegisterCallback = nil
                }
            }
        }
    }

    /// 由 AppDelegate 调用 — APNs Token 已获取
    func didRegisterForRemoteNotifications(deviceToken: Data) {
        let tokenString = deviceToken.map { String(format: "%02x", $0) }.joined()
        UserDefaults.standard.set(tokenString, forKey: "lonisle_deviceToken")
        UserDefaults.standard.synchronize()

        isRegistered = true
        print("[LonIsle Push] APNs Token: \(tokenString)")

        pendingRegisterCallback?([
            "status": "registered",
            "granted": true,
            "pushToken": tokenString,
            "tokenType": "apns",
            "sdkChannel": "APNs"
        ])
        pendingRegisterCallback = nil

        // 通知 Web 端推送就绪
        notifyWeb(event: "push.registered", data: [
            "token": tokenString,
            "platform": "iOS"
        ])
    }

    /// AppDelegate 调用 — APNs 注册失败
    func didFailToRegisterForRemoteNotifications(error: Error) {
        isRegistered = false
        print("[LonIsle Push] APNs 注册失败: \(error.localizedDescription)")

        pendingRegisterCallback?([
            "status": "failed",
            "granted": true,
            "error": error.localizedDescription
        ])
        pendingRegisterCallback = nil
    }

    // MARK: - 通知 Web 端

    private var webNotifyCallback: ((String, [String: Any]) -> Void)?

    func setWebNotifyCallback(_ callback: @escaping (String, [String: Any]) -> Void) {
        webNotifyCallback = callback
    }

    private func notifyWeb(event: String, data: [String: Any]) {
        webNotifyCallback?(event, data)
    }
}

// MARK: - UNUserNotificationCenterDelegate

extension PushModule: UNUserNotificationCenterDelegate {

    /// 前台收到推送时显示横幅
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        if #available(iOS 14.0, *) {
            completionHandler([.banner, .sound, .badge])
        } else {
            completionHandler([.alert, .sound, .badge])
        }

        // 通知 Web 端
        let userInfo = notification.request.content.userInfo
        notifyWeb(event: "push.received", data: [
            "title": notification.request.content.title,
            "body": notification.request.content.body,
            "userInfo": userInfo
        ])
    }

    /// 用户点击推送通知
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let userInfo = response.notification.request.content.userInfo

        // 提取 deeplink 或自定义数据
        var data: [String: Any] = [
            "action": response.actionIdentifier,
            "userInfo": userInfo
        ]

        if let urlString = userInfo["url"] as? String {
            data["url"] = urlString
        }

        notifyWeb(event: "push.tapped", data: data)
        completionHandler()
    }
}
