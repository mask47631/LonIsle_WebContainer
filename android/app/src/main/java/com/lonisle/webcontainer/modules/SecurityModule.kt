package com.lonisle.webcontainer.modules

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 安全控制模块
 * URL 白名单 + 方法白名单 + 速率限制，防止恶意页面滥用 Bridge
 */
object SecurityModule {

    private const val TAG = "LonIsleSecurity"

    // ============================================================
    // URL 域名白名单
    // ============================================================

    /** 允许使用 JS Bridge 的域名列表，从 LonIsleConfig 读取 */
    val domainWhitelist: Set<String> get() = com.lonisle.webcontainer.LonIsleConfig.domainWhitelist

    fun isDomainAllowed(host: String?): Boolean {
        if (domainWhitelist.isEmpty()) return true  // 开发模式
        if (host.isNullOrBlank()) return false

        return domainWhitelist.any { pattern ->
            if (pattern.startsWith("*.")) {
                val suffix = pattern.drop(2)
                host == suffix || host.endsWith(".$suffix")
            } else {
                host == pattern
            }
        }
    }

    // ============================================================
    // 方法白名单
    // ============================================================

    val allowedMethods: Set<String> = setOf(
        "device.getInfo", "device.getPushChannel", "device.getNetworkType",
        "device.checkPermissions",
        "file.pickImage", "file.pickFile", "file.pickVideo",
        "camera.takePhoto", "camera.recordVideo",
        "microphone.record", "microphone.stopRecord",
        "ui.toast", "ui.setStatusBar", "ui.vibrate", "ui.close",
        "localWeb.checkUpdate", "localWeb.downloadUpdate", "localWeb.getInfo",
        "system.share", "system.copyToClipboard",
        "push.register",
        "app.onResume", "app.onPause"
    )

    fun isMethodAllowed(method: String): Boolean = method in allowedMethods

    /** 高风险方法 */
    val sensitiveMethods: Set<String> = setOf()

    fun isSensitiveMethod(method: String): Boolean = method in sensitiveMethods

    // ============================================================
    // 速率限制
    // ============================================================

    private data class RateRecord(val count: Int, val startTime: Long)

    private val rateLimitMap = ConcurrentHashMap<String, RateRecord>()

    fun checkRateLimit(method: String, maxCallsPerSecond: Int = 10): Boolean {
        val now = System.currentTimeMillis()
        val record = rateLimitMap[method]

        if (record == null || now - record.startTime > 1000) {
            rateLimitMap[method] = RateRecord(1, now)
            return true
        }
        if (record.count >= maxCallsPerSecond) {
            Log.w(TAG, "速率限制触发: $method (${record.count} 次/秒)")
            return false
        }
        rateLimitMap[method] = RateRecord(record.count + 1, record.startTime)
        return true
    }

    // ============================================================
    // 参数校验
    // ============================================================

    fun validateBase64(base64: String?, maxSize: Int = 10_000_000): Boolean {
        if (base64.isNullOrBlank()) return true
        return base64.length <= maxSize
    }

    fun validateText(text: String?, maxSize: Int = 10_000): Boolean {
        if (text.isNullOrBlank()) return true
        return text.length <= maxSize
    }
}
