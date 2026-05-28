import Foundation

/// 安全控制模块
/// URL 白名单 + 方法白名单，防止恶意页面滥用 Bridge
struct SecurityModule {

    // MARK: - URL 域名白名单

    /// 允许使用 JS Bridge 的域名列表
    /// 空数组 = 允许所有域名（开发模式），生产环境需配置
    /// 域名白名单，从 LonIsleConfig 读取
    static var domainWhitelist: Set<String> { LonIsleConfig.domainWhitelist }

    /// 检查域名是否在白名单中
    static func isDomainAllowed(_ host: String?) -> Bool {
        // 开发模式：空列表允许所有
        if domainWhitelist.isEmpty { return true }

        guard let host = host, !host.isEmpty else { return false }

        return domainWhitelist.contains { pattern in
            // 支持通配符匹配 *.example.com
            if pattern.hasPrefix("*.") {
                let suffix = String(pattern.dropFirst(2))
                return host == suffix || host.hasSuffix("." + suffix)
            }
            return host == pattern
        }
    }

    // MARK: - 方法白名单

    /// 允许 JS 调用的方法列表
    static let allowedMethods: Set<String> = [
        // Device
        "device.getInfo", "device.getPushChannel", "device.getNetworkType",
        "device.checkPermissions",
        // File
        "file.pickImage", "file.pickFile", "file.pickVideo",
        // Camera / Mic
        "camera.takePhoto", "camera.recordVideo",
        "microphone.record", "microphone.stopRecord",
        // UI
        "ui.toast", "ui.setStatusBar", "ui.setBadge", "ui.close",
        // LocalWeb
        "localWeb.checkUpdate", "localWeb.downloadUpdate", "localWeb.getInfo",
        // System
        "system.share", "system.copyToClipboard", "system.getClipboard",
        // Push
        "push.register",
        // Lifecycle
        "app.onResume", "app.onPause"
    ]

    static func isMethodAllowed(_ method: String) -> Bool {
        return allowedMethods.contains(method)
    }

    // MARK: - 敏感方法（需要白名单才能调用）

    /// 需要额外保护的高风险方法
    static let sensitiveMethods: Set<String> = [
        "system.getClipboard"
    ]

    static func isSensitiveMethod(_ method: String) -> Bool {
        return sensitiveMethods.contains(method)
    }

    // MARK: - 速率限制

    private static var methodCallCounts: [String: (count: Int, startTime: Date)] = [:]

    /// 检查频率限制（同一方法每秒最多调用次数）
    static func checkRateLimit(method: String, maxCallsPerSecond: Int = 10) -> Bool {
        let now = Date()
        if let record = methodCallCounts[method] {
            if now.timeIntervalSince(record.startTime) > 1.0 {
                // 超时，重置计数
                methodCallCounts[method] = (1, now)
                return true
            }
            if record.count >= maxCallsPerSecond {
                return false
            }
            methodCallCounts[method] = (record.count + 1, record.startTime)
        } else {
            methodCallCounts[method] = (1, now)
        }
        return true
    }

    // MARK: - 参数长度限制

    /// 防止超大参数导致内存溢出
    static func validateParams(params: [String: Any]) -> Bool {
        // Base64 数据最大 10MB
        if let base64 = params["base64"] as? String, base64.count > 10_000_000 {
            return false
        }
        // 文本参数最大 10KB
        if let text = params["text"] as? String, text.count > 10_000 {
            return false
        }
        return true
    }
}
