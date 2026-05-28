import Foundation

/// 全局配置 — 修改此文件即可调整 App 行为，无需改动业务代码
struct LonIsleConfig {

    // MARK: - 本地 Web 包

    /// 是否启用本地 Web 包加载（true = 加载 webapp/index.html，false = 加载 defaultURL）
    static let useLocalWeb = true

    /// 远程更新检测 URL（设为 "" 则跳过更新检测）
    static let updateConfigURL = ""
//     static let updateConfigURL = "https://your-server.com/webapp/latest.json"

    /// 未启用本地包或本地包不存在时的默认 URL
    static let defaultURL = "lonisle://notfound"

    

    // MARK: - 安全

    /// 域名白名单（为空则允许所有域名，设置后仅允许白名单内域名使用 JS Bridge）
    static let domainWhitelist: Set<String> = []
    // static let domainWhitelist: Set<String> = ["localhost", "your-app.com"]
}
