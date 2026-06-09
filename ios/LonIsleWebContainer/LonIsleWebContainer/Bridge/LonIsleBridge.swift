import Foundation
import WebKit
import UserNotifications

/// Native 侧消息处理器
/// 接收 JS 调用，路由分发到对应模块，执行后回调到 Web
class LonIsleBridge {
    static let shared = LonIsleBridge()

    private init() {}

    /// 路由分发
    func handle(method: String, params: [String: Any], id: String, webView: WKWebView?) {
        guard let webView = webView else { return }

        // 安全检查
        let host = webView.url?.host
        guard SecurityModule.isDomainAllowed(host) else {
            callback(id: id, code: -1, data: ["error": "域名未授权: \(host ?? "unknown")"], webView: webView)
            return
        }
        guard SecurityModule.isMethodAllowed(method) else {
            callback(id: id, code: -1, data: ["error": "方法未授权: \(method)"], webView: webView)
            return
        }
        guard SecurityModule.checkRateLimit(method: method) else {
            callback(id: id, code: -1, data: ["error": "调用频率过高: \(method)"], webView: webView)
            return
        }
        guard SecurityModule.validateParams(params: params) else {
            callback(id: id, code: -1, data: ["error": "参数超限"], webView: webView)
            return
        }

        print("[LonIsleBridge] \(method) host=\(host ?? "?")")

        switch method {
        // --- 设备信息 ---
        case "device.getInfo":
            callback(id: id, code: 0, data: DeviceModule.getInfo(), webView: webView)
        case "device.getPushChannel":
            callback(id: id, code: 0, data: PushModule.getChannelInfo(), webView: webView)
        case "device.getNetworkType":
            callback(id: id, code: 0, data: DeviceModule.getNetworkType(), webView: webView)
        case "device.checkPermissions":
            callback(id: id, code: 0, data: DeviceModule.getPermissions(), webView: webView)

        // --- 文件/图片选择 ---
        case "file.pickImage":
            FileModule.pickImage(params: params) { result in
                self.callback(id: id, code: 0, data: result, webView: webView)
            }
        case "file.pickFile":
            FileModule.pickFile(params: params) { result in
                self.callback(id: id, code: 0, data: result, webView: webView)
            }
        case "file.pickVideo":
            FileModule.pickVideo(params: params) { result in
                self.callback(id: id, code: 0, data: result, webView: webView)
            }

        // --- 摄像头 ---
        case "camera.takePhoto":
            PermissionModule.request(.camera) { status in
                guard status == .authorized else {
                    self.callback(id: id, code: -1,
                                  data: ["error": "摄像头权限未授权"], webView: webView)
                    return
                }
                CameraModule.shared.takePhoto(params: params) { result in
                    self.callback(id: id,
                                  code: result != nil ? 0 : -1,
                                  data: result as Any,
                                  webView: webView)
                }
            }
        case "camera.recordVideo":
            PermissionModule.requestMultiple([.camera, .microphone]) { results in
                let allGranted = results.values.allSatisfy { $0 == .authorized }
                guard allGranted else {
                    self.callback(id: id, code: -1,
                                  data: ["error": "摄像头或麦克风权限未授权"], webView: webView)
                    return
                }
                CameraModule.shared.recordVideo(params: params) { result in
                    self.callback(id: id,
                                  code: result != nil ? 0 : -1,
                                  data: result as Any,
                                  webView: webView)
                }
            }

        // --- 麦克风（Phase 2 完善）---
        case "microphone.record":
            PermissionModule.request(.microphone) { status in
                guard status == .authorized else {
                    self.callback(id: id, code: -1,
                                  data: ["error": "麦克风权限未授权"], webView: webView)
                    return
                }
                MicModule.shared.startRecord { result in
                    self.callback(id: id,
                                  code: result != nil ? 0 : -1,
                                  data: result as Any,
                                  webView: webView)
                }
            }
        case "microphone.stopRecord":
            MicModule.shared.stopRecord { result in
                self.callback(id: id,
                              code: result != nil ? 0 : -1,
                              data: result as Any,
                              webView: webView)
            }

        // --- 推送 ---
        case "push.register":
            PushModule.shared.register { result in
                self.callback(id: id, code: 0, data: result, webView: webView)
            }

        // --- 生命周期 ---
        case "app.onResume", "app.onPause":
            callback(id: id, code: 0, data: [:], webView: webView)

        case "ui.setStatusBar":
            callback(id: id, code: 0, data: ["style": params["style"] ?? "dark"], webView: webView)
        case "ui.toast":
            let msg = params["message"] as? String ?? ""
            DispatchQueue.main.async {
                let alert = UIAlertController(title: nil, message: msg, preferredStyle: .alert)
                if let vc = UIApplication.shared.connectedScenes
                    .compactMap({ ($0 as? UIWindowScene)?.windows.first(where: { $0.isKeyWindow })?.rootViewController })
                    .first {
                    var presenter = vc
                    while let p = presenter.presentedViewController { presenter = p }
                    presenter.present(alert, animated: true)
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2) {
                        alert.dismiss(animated: true)
                    }
                }
            }
            callback(id: id, code: 0, data: ["message": msg], webView: webView)
        case "ui.setBadge":
            let count = params["count"] as? Int ?? 0
            UNUserNotificationCenter.current().setBadgeCount(count)
            callback(id: id, code: 0, data: ["count": count], webView: webView)
        case "ui.close":
            callback(id: id, code: 0, data: [:], webView: webView)

        // --- 系统 ---
        case "system.share":
            let text = params["text"] as? String ?? ""
            let url = params["url"] as? String ?? ""
            let title = params["title"] as? String ?? ""
            var items: [Any] = []
            if !title.isEmpty { items.append(title) }
            if !text.isEmpty { items.append(text) }
            if !url.isEmpty, let shareURL = URL(string: url) { items.append(shareURL) }
            guard !items.isEmpty else {
                callback(id: id, code: -1, data: ["error": "无分享内容"], webView: webView)
                break
            }
            let activityVC = UIActivityViewController(activityItems: items, applicationActivities: nil)
            if let topVC = UIApplication.shared.connectedScenes
                .compactMap({ ($0 as? UIWindowScene)?.windows.first(where: { $0.isKeyWindow })?.rootViewController })
                .first {
                var presenter = topVC
                while let p = presenter.presentedViewController { presenter = p }
                presenter.present(activityVC, animated: true)
            }
            callback(id: id, code: 0, data: ["success": true], webView: webView)
        // --- 本地 Web 包 ---
        case "localWeb.checkUpdate":
            LocalWebModule.shared.checkForUpdate { info in
                if let info = info {
                    self.callback(id: id, code: 0, data: [
                        "hasUpdate": true,
                        "version": info.version,
                        "changelog": info.changelog,
                        "zipUrl": info.zipUrl
                    ], webView: webView)
                } else {
                    self.callback(id: id, code: 0, data: ["hasUpdate": false], webView: webView)
                }
            }
        case "localWeb.downloadUpdate":
            guard let zipUrl = params["zipUrl"] as? String,
                  let version = params["version"] as? String else {
                callback(id: id, code: -1, data: ["error": "参数缺失"], webView: webView)
                break
            }
            LocalWebModule.shared.downloadAndInstall(zipUrl: zipUrl, version: version, progress: { _ in }) { success, error in
                self.callback(id: id, code: success ? 0 : -1,
                              data: success ? ["message": "更新完成"] : ["error": error ?? "未知错误"],
                              webView: webView)
            }
        case "localWeb.getInfo":
            callback(id: id, code: 0, data: LocalWebModule.shared.getInfo(), webView: webView)

        case "system.copyToClipboard":
            let copyText = params["text"] as? String ?? ""
            UIPasteboard.general.string = copyText
            callback(id: id, code: 0, data: ["success": true, "text": copyText], webView: webView)
        case "system.getClipboard":
            let text = UIPasteboard.general.string ?? ""
            callback(id: id, code: 0, data: ["text": text], webView: webView)

        default:
            callback(id: id, code: -1,
                     data: ["error": "Unknown method: \(method)"],
                     webView: webView)
        }
    }

    /// 回调结果到 Web
    private func callback(id: String, code: Int, data: Any, webView: WKWebView) {
        var result: [String: Any] = [
            "id": id,
            "code": code,
            "message": code == 0 ? "success" : "error"
        ]

        if let dict = data as? [String: Any] {
            result["data"] = dict
        } else {
            result["data"] = data
        }

        guard let jsonData = try? JSONSerialization.data(withJSONObject: result),
              let jsonStr = String(data: jsonData, encoding: .utf8) else {
            return
        }

        // 转义单引号和换行
        let escaped = jsonStr
            .replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "'", with: "\\'")
            .replacingOccurrences(of: "\n", with: "\\n")
            .replacingOccurrences(of: "\r", with: "")

        let js = "window.LonIsle.__receive('\(id)', '\(escaped)')"

        DispatchQueue.main.async {
            webView.evaluateJavaScript(js) { _, error in
                if let error = error {
                    print("[LonIsleBridge] 回调 JS 失败: \(error.localizedDescription)")
                }
            }
        }
    }
}

// MARK: - 设备信息模块

struct DeviceModule {
    static func getInfo() -> [String: Any] {
        let device = UIDevice.current
        let bounds = UIScreen.main.bounds
        let scale = UIScreen.main.scale
        return [
            "platform": "iOS",
            "deviceModel": device.model,
            "deviceName": device.name,
            "systemName": device.systemName,
            "osVersion": device.systemVersion,
            "identifierForVendor": device.identifierForVendor?.uuidString ?? "",
            "screenWidth": Int(bounds.width * scale),
            "screenHeight": Int(bounds.height * scale),
            "scale": Int(scale),
            "locale": Locale.current.identifier,
            "language": Locale.preferredLanguages.first ?? "",
            "isDarkMode": UITraitCollection.current.userInterfaceStyle == .dark
        ]
    }

    static func getNetworkType() -> [String: Any] {
        // iOS 无法直接获取蜂窝网络类型，可通过 Reachability 判断 WiFi/Cellular
        return ["type": "unknown"]
    }

    static func getPermissions() -> [String: Any] {
        return [
            "camera": PermissionModule.status(for: .camera) == .authorized ? "granted" : "denied",
            "microphone": PermissionModule.status(for: .microphone) == .authorized ? "granted" : "denied",
            "photoLibrary": PermissionModule.status(for: .photoLibrary) == .authorized ? "granted" : "denied"
        ]
    }
}


