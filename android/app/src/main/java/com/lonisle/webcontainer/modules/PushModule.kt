package com.lonisle.webcontainer.modules

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject

/**
 * 推送模块
 *
 * 支持多渠道推送注册：
 *  - Google FCM（标准 Android 推送）
 *  - 厂商通道：小米/MiPush、华为/HmsPush、OPPO、Vivo
 *
 * 当前实现：
 *  - 提供厂商识别和渠道信息
 *  - FCM 注册框架（需要 google-services.json 后启用）
 *  - 厂商 SDK 注册接口（预留，接入对应 SDK 后启用）
 */
object PushModule {

    private const val TAG = "LonIslePush"
    private const val PREFS_NAME = "lonisle_push"
    private const val KEY_PUSH_TOKEN = "push_token"
    private const val KEY_PUSH_CHANNEL = "push_channel"

    // ============================================================
    // 推送渠道识别
    // ============================================================

    enum class PushChannel(val id: String, val displayName: String) {
        XIAOMI("mipush", "小米推送"),
        HUAWEI("hmspush", "华为推送"),
        HONOR("honorpush", "荣耀推送"),
        OPPO("oppopush", "OPPO 推送"),
        VIVO("vivopush", "Vivo 推送"),
        SAMSUNG("fcm", "三星 FCM"),
        FCM("fcm", "Google FCM"),
        UNKNOWN("unknown", "未知渠道")
    }

    /**
     * 根据设备厂商自动识别推送渠道
     */
    fun detectChannel(): PushChannel {
        val brand = Build.BRAND.lowercase()
        val manufacturer = Build.MANUFACTURER.lowercase()

        return when {
            brand.contains("xiaomi") || brand.contains("redmi") -> PushChannel.XIAOMI
            manufacturer.contains("huawei") -> PushChannel.HUAWEI
            manufacturer.contains("honor") -> PushChannel.HONOR
            brand.contains("oppo") || brand.contains("realme") -> PushChannel.OPPO
            brand.contains("vivo") -> PushChannel.VIVO
            brand.contains("samsung") -> PushChannel.SAMSUNG
            else -> PushChannel.FCM
        }
    }

    /**
     * 获取推送渠道信息（供 device.getPushChannel 使用）
     */
    fun getChannelInfo(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedToken = prefs.getString(KEY_PUSH_TOKEN, "") ?: ""
        val storedChannel = prefs.getString(KEY_PUSH_CHANNEL, "") ?: ""

        val channel = detectChannel()

        return JSONObject().apply {
            put("platform", "Android")
            put("brand", Build.BRAND)
            put("manufacturer", Build.MANUFACTURER)
            put("pushChannel", storedChannel.ifEmpty { channel.id })
            put("pushChannelName", channel.displayName)
            put("pushToken", storedToken)
            put("sdkVersion", Build.VERSION.SDK_INT)
            put("supportedChannels", JSONObject().apply {
                put("fcm", true)
                put("mipush", channel == PushChannel.XIAOMI)
                put("hmspush", channel == PushChannel.HUAWEI || channel == PushChannel.HONOR)
                put("oppopush", channel == PushChannel.OPPO)
                put("vivopush", channel == PushChannel.VIVO)
            })
        }
    }

    // ============================================================
    // 推送注册
    // ============================================================

    /**
     * 注册推送（供 push.register Bridge 调用）
     *
     * 流程：
     *  1. 检测厂商 → 获取对应 Token
     *  2. 存入 SharedPreferences
     *  3. 回调 JS 或通知 Web 端
     */
    fun register(context: Context, callback: ((JSONObject) -> Unit)? = null) {
        val channel = detectChannel()

        Log.d(TAG, "注册推送, 渠道: ${channel.displayName}")

        when (channel) {
            PushChannel.XIAOMI -> registerMiPush(context, callback)
            PushChannel.HUAWEI, PushChannel.HONOR -> registerHmsPush(context, callback)
            PushChannel.OPPO -> registerOppoPush(context, callback)
            PushChannel.VIVO -> registerVivoPush(context, callback)
            else -> registerFCM(context, callback)
        }
    }

    // ============================================================
    // FCM 注册
    // ============================================================
    // 需要在 build.gradle 中添加:
    //   implementation 'com.google.firebase:firebase-messaging-ktx:23.x.x'
    // 并在项目根目录放置 google-services.json

    private fun registerFCM(context: Context, callback: ((JSONObject) -> Unit)?) {
        Log.d(TAG, "FCM 注册（需要 google-services.json）")

        try {
            // 尝试获取已缓存的 Token
            val existingToken = getStoredToken(context)
            if (existingToken.isNotEmpty()) {
                callback?.invoke(JSONObject().apply {
                    put("status", "registered")
                    put("pushToken", existingToken)
                    put("channel", "fcm")
                    put("cached", true)
                })
                return
            }

            // FCM Token 获取（需要 Firebase SDK）
            // com.google.firebase.messaging.FirebaseMessaging.getInstance().token
            //     .addOnCompleteListener { task ->
            //         if (task.isSuccessful) {
            //             saveToken(context, task.result, PushChannel.FCM)
            //             callback?.invoke(...)
            //         }
            //     }

            // 当前返回占位信息
            callback?.invoke(JSONObject().apply {
                put("status", "pending")
                put("channel", "fcm")
                put("message", "FCM SDK 待接入（需 google-services.json）")
                put("action", "请将 google-services.json 放入 app/ 目录并启用 Firebase SDK")
            })
        } catch (e: Exception) {
            callback?.invoke(JSONObject().apply {
                put("status", "error")
                put("error", "FCM 注册异常: ${e.message}")
            })
        }
    }

    // ============================================================
    // 厂商推送注册（预留接口）
    // ============================================================

    private fun registerMiPush(context: Context, callback: ((JSONObject) -> Unit)?) {
        Log.d(TAG, "小米推送注册（需 MiPush SDK）")
        // 需要引入: com.xiaomi.mipush.sdk.MiPushClient
        // MiPushClient.registerPush(context, APP_ID, APP_KEY)
        callback?.invoke(JSONObject().apply {
            put("status", "pending")
            put("channel", "mipush")
            put("message", "小米推送 SDK 待接入")
        })
    }

    private fun registerHmsPush(context: Context, callback: ((JSONObject) -> Unit)?) {
        Log.d(TAG, "华为推送注册（需 HMS Push Kit）")
        // 需要引入: com.huawei.hms.push.HmsMessaging
        // HmsMessaging.getInstance(context).getToken(...)
        callback?.invoke(JSONObject().apply {
            put("status", "pending")
            put("channel", "hmspush")
            put("message", "华为推送 SDK 待接入")
        })
    }

    private fun registerOppoPush(context: Context, callback: ((JSONObject) -> Unit)?) {
        Log.d(TAG, "OPPO 推送注册（需 OPPO Push SDK）")
        callback?.invoke(JSONObject().apply {
            put("status", "pending")
            put("channel", "oppopush")
            put("message", "OPPO 推送 SDK 待接入")
        })
    }

    private fun registerVivoPush(context: Context, callback: ((JSONObject) -> Unit)?) {
        Log.d(TAG, "Vivo 推送注册（需 Vivo Push SDK）")
        callback?.invoke(JSONObject().apply {
            put("status", "pending")
            put("channel", "vivopush")
            put("message", "Vivo 推送 SDK 待接入")
        })
    }

    // ============================================================
    // Token 存储
    // ============================================================

    fun saveToken(context: Context, token: String, channel: PushChannel) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PUSH_TOKEN, token)
            .putString(KEY_PUSH_CHANNEL, channel.id)
            .apply()
        Log.d(TAG, "Token 已保存: ${token.take(10)}... channel=${channel.id}")
    }

    fun getStoredToken(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PUSH_TOKEN, "") ?: ""
    }

    fun clearToken(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PUSH_TOKEN)
            .remove(KEY_PUSH_CHANNEL)
            .apply()
    }
}
