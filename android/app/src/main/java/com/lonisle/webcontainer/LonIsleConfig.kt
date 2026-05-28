package com.lonisle.webcontainer

/**
 * 全局配置 — 修改此文件即可调整 App 行为，无需改动业务代码
 */
object LonIsleConfig {

    // ============================================================
    // 本地 Web 包
    // ============================================================

    /** 是否启用本地 Web 包加载（true = 加载 webapp/index.html，false = 直接加载 defaultURL） */
    const val useLocalWeb = true

    /** 远程更新检测 URL（设为 "" 则跳过更新检测） */
    const val updateConfigURL = ""
    // const val updateConfigURL = "https://your-server.com/webapp/latest.json"

    /** 未找到本地包时的默认 URL（可改为线上地址：https://...） */
    const val defaultURL = "file:///android_asset/notfound.html"
    // const val defaultURL = "https://your-app.com"

    // ============================================================
    // 安全
    // ============================================================

    /** 域名白名单（为空则允许所有域名，设置后仅允许白名单内域名使用 JS Bridge） */
    val domainWhitelist: Set<String> = emptySet()
    // val domainWhitelist = setOf("localhost", "your-app.com")
}
