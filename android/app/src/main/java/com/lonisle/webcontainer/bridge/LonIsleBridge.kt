package com.lonisle.webcontainer.bridge

import android.content.Context
import android.util.Log
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import android.content.Intent
import android.net.Uri
import com.lonisle.webcontainer.modules.CameraModule
import com.lonisle.webcontainer.modules.FileModule
import com.lonisle.webcontainer.modules.LocalWebModule
import com.lonisle.webcontainer.modules.MicModule
import com.lonisle.webcontainer.modules.PermissionModule
import com.lonisle.webcontainer.modules.PushModule
import com.lonisle.webcontainer.modules.SecurityModule
import org.json.JSONObject

/**
 * Native 侧消息处理器
 * 接收 JS 调用，路由分发到对应模块，执行后回调到 Web
 */
class LonIsleBridge(private val context: Context) {

    companion object {
        private const val TAG = "LonIsleBridge"
    }

    fun handle(
        method: String,
        params: JSONObject,
        id: String,
        webView: WebView?,
        filePickerLauncher: ActivityResultLauncher<Intent>?,
        cameraLauncher: ActivityResultLauncher<Uri>?,
        onCameraUri: (Uri) -> Unit
    ) {
        if (webView == null) return

        // 安全检查
        val host = webView.url?.let { android.net.Uri.parse(it).host }
        if (!SecurityModule.isDomainAllowed(host)) {
            callback(id, -1, JSONObject().put("error", "域名未授权: ${host ?: "unknown"}"), webView)
            return
        }
        if (!SecurityModule.isMethodAllowed(method)) {
            callback(id, -1, JSONObject().put("error", "方法未授权: $method"), webView)
            return
        }
        if (!SecurityModule.checkRateLimit(method)) {
            callback(id, -1, JSONObject().put("error", "调用频率过高: $method"), webView)
            return
        }

        Log.d(TAG, "收到 JS 调用: $method, id=$id, host=$host")

        when (method) {
            // --- 设备信息 ---
            "device.getInfo" -> {
                val info = DeviceInfo.get(context)
                callback(id, 0, info, webView)
            }
            "device.getPushChannel" -> {
                val channel = PushModule.getChannelInfo(context)
                callback(id, 0, channel, webView)
            }
            "device.getNetworkType" -> {
                val network = DeviceInfo.getNetworkType(context)
                callback(id, 0, network, webView)
            }
            "device.checkPermissions" -> {
                callback(id, 0, JSONObject(PermissionModule.statusToMap(context)), webView)
            }

            // --- 文件/图片选择 ---
            "file.pickImage" -> {
                FileModule.pickImage(context, params) { result ->
                    callback(id, 0, result, webView)
                }
            }
            "file.pickFile" -> {
                FileModule.pickFile(context, params) { result ->
                    callback(id, 0, result, webView)
                }
            }
            "file.pickVideo" -> {
                FileModule.pickVideo(context, params) { result ->
                    callback(id, 0, result, webView)
                }
            }

            // --- 摄像头（通过 ActivityResultLauncher 启动）---
            "camera.takePhoto" -> {
                    val uri: Uri? = try { CameraModule.createPhotoUri(context) } catch (e: Exception) { null }
                    if (uri == null) {
                        callback(id, -1, JSONObject().put("error", "创建拍照文件失败"), webView)
                    } else {
                        CameraModule.setCompletion(uri) { result ->
                            callback(id, if (result != null && !result.has("error")) 0 else -1,
                                result ?: JSONObject(), webView)
                        }
                onCameraUri(uri)
                try { cameraLauncher?.launch(uri) } catch (e: Exception) {
                    callback(id, -1, JSONObject().put("error", "启动相机失败: ${e.message}"), webView)
                }
            }
            }
            "camera.recordVideo" -> {
                    val uri = CameraModule.createVideoUri(context)
                    CameraModule.setCompletion(uri) { result ->
                        callback(id, if (result != null && !result.has("error")) 0 else -1,
                            result ?: JSONObject(), webView)
                    }
                onCameraUri(uri)
                try { cameraLauncher?.launch(uri) } catch (e: Exception) {
                    callback(id, -1, JSONObject().put("error", "启动相机失败: ${e.message}"), webView)
                }
            }

            // --- 麦克风 ---
            "microphone.record" -> {
                MicModule.startRecord(context) { result ->
                    callback(id, if (result != null) 0 else -1, result ?: JSONObject(), webView)
                }
            }
            "microphone.stopRecord" -> {
                MicModule.stopRecord { result ->
                    callback(id, if (result != null) 0 else -1, result ?: JSONObject(), webView)
                }
            }

            // --- 推送 ---
            "push.register" -> {
                PushModule.register(context) { result ->
                    val code = if (result.optString("status") == "registered") 0 else -1
                    callback(id, code, result, webView)
                }
            }

            // --- 生命周期 ---
            "app.onResume", "app.onPause" -> {
                callback(id, 0, JSONObject(), webView)
            }

            // --- UI ---
            "ui.toast" -> {
                val msg = params.optString("message", "")
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                callback(id, 0, JSONObject().put("message", msg), webView)
            }
            "ui.setStatusBar" -> {
                callback(id, 0, JSONObject(), webView)
            }
            "ui.vibrate" -> {
                val pattern = params.optString("pattern", "light")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                vibrator?.let {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        val effect = when (pattern) {
                            "heavy" -> android.os.VibrationEffect.EFFECT_HEAVY_CLICK
                            "medium" -> android.os.VibrationEffect.EFFECT_TICK
                            "success" -> android.os.VibrationEffect.EFFECT_CLICK
                            else -> android.os.VibrationEffect.EFFECT_CLICK
                        }
                        it.vibrate(android.os.VibrationEffect.createPredefined(effect))
                    } else {
                        @Suppress("DEPRECATION")
                        it.vibrate(50)
                    }
                }
                callback(id, 0, JSONObject().put("pattern", pattern), webView)
            }
            "ui.close" -> {
                if (context is android.app.Activity) {
                    context.finish()
                }
                callback(id, 0, JSONObject(), webView)
            }

            // --- 系统 ---
            "system.share" -> {
                val shareTitle = params.optString("title", "")
                val shareText = params.optString("text", "")
                val shareUrl = params.optString("url", "")
                val shareContent = buildString {
                    if (shareTitle.isNotEmpty()) append("$shareTitle\n")
                    if (shareText.isNotEmpty()) append("$shareText\n")
                    if (shareUrl.isNotEmpty()) append(shareUrl)
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareContent)
                    putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(intent, shareTitle.ifEmpty { "分享" }))
                callback(id, 0, JSONObject().put("success", true), webView)
            }
            // --- 本地 Web 包 ---
            "localWeb.checkUpdate" -> {
                LocalWebModule.checkForUpdate(context) { info ->
                    if (info != null) {
                        callback(id, 0, JSONObject().apply {
                            put("hasUpdate", true)
                            put("version", info.version)
                            put("changelog", info.changelog)
                            put("zipUrl", info.zipUrl)
                        }, webView)
                    } else {
                        callback(id, 0, JSONObject().put("hasUpdate", false), webView)
                    }
                }
            }
            "localWeb.downloadUpdate" -> {
                val zipUrl = params.optString("zipUrl", "")
                val version = params.optString("version", "0")
                if (zipUrl.isBlank() || version == "0") {
                    callback(id, -1, JSONObject().put("error", "参数缺失"), webView)
                } else {
                    LocalWebModule.downloadAndInstall(context, zipUrl, version,
                        { _ -> }) { success, error ->
                        callback(id, if (success) 0 else -1,
                            if (success) JSONObject().put("message", "更新完成")
                            else JSONObject().put("error", error ?: "未知错误"),
                            webView)
                    }
                }
            }
            "localWeb.getInfo" -> {
                callback(id, 0, LocalWebModule.getInfo(context), webView)
            }

            "system.copyToClipboard" -> {
                val text = params.optString("text", "")
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("lonisle", text))
                callback(id, 0, JSONObject().put("success", true).put("text", text), webView)
            }

            else -> {
                callback(id, -1, JSONObject().put("error", "Unknown method: $method"), webView)
            }
        }
    }

    /**
     * 回调结果到 Web
     */
    private fun callback(id: String, code: Int, data: Any, webView: WebView) {
        val result = JSONObject().apply {
            put("id", id)
            put("code", code)
            put("message", if (code == 0) "success" else "error")
            put("data", when (data) {
                is JSONObject -> data
                else -> data.toString()
            })
        }

        val escaped = result.toString()
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")

        val js = "window.LonIsle.__receive('$id', '$escaped')"

        webView.post {
            webView.evaluateJavascript(js) { result ->
                // "null" 字符串 = JS 返回 undefined，正常
                if (result != null && result != "null") {
                    Log.e(TAG, "回调 JS 失败: $result")
                }
            }
        }
    }
}

// ============================================================
// 设备信息
// ============================================================
object DeviceInfo {
    fun get(context: Context): JSONObject {
        val metrics = context.resources.displayMetrics
        return JSONObject().apply {
            put("platform", "Android")
            put("brand", android.os.Build.BRAND)
            put("manufacturer", android.os.Build.MANUFACTURER)
            put("deviceModel", android.os.Build.MODEL)
            put("osVersion", android.os.Build.VERSION.RELEASE)
            put("sdkVersion", android.os.Build.VERSION.SDK_INT)
            put("screenWidth", metrics.widthPixels)
            put("screenHeight", metrics.heightPixels)
            put("density", metrics.density)
            put("locale", java.util.Locale.getDefault().toString())
            put("language", java.util.Locale.getDefault().language)
            put("isDarkMode", (context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES)
        }
    }

    fun getNetworkType(context: Context): JSONObject {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(activeNetwork)
        val type = when {
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "unknown"
        }
        return JSONObject().put("type", type)
    }
}


