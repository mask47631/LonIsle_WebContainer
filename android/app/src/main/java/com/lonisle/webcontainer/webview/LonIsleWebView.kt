package com.lonisle.webcontainer.webview

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.FileProvider
import com.lonisle.webcontainer.bridge.LonIsleBridge
import com.lonisle.webcontainer.bridge.LonIsleJSBridge
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("SetJavaScriptEnabled")
class LonIsleWebView(context: Context) {

    private var webView: WebView
    private val bridge = LonIsleBridge(context)
    private var progressCallback: ((Int) -> Unit)? = null

    // 文件选择回调（onShowFileChooser 使用）
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraPhotoUri: Uri? = null
    private var userAgent = ""  // 供后台线程 shouldInterceptRequest 使用

    // ActivityResult 启动器（由 Activity 注入）
    private var filePickerLauncher: ActivityResultLauncher<Intent>? = null
    private var cameraLauncher: ActivityResultLauncher<Uri>? = null

    init {
        webView = WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                setSupportMultipleWindows(false)
                // Android 5.0+ 允许混合内容
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                // 设置 User-Agent 附加容器标识
                val ua = "$userAgentString LonIsle/1.0"
                userAgentString = ua
                this@LonIsleWebView.userAgent = ua  // 存储以便后台线程使用
                // 缓存模式
                cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                // 支持缩放
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }

            // 注册 Native 消息接收器
            addJavascriptInterface(WebAppInterface(this@LonIsleWebView), "LonIsleNative")

            webChromeClient = LonIsleWebChromeClient()
            webViewClient = LonIsleWebViewClient()

            // --- <a download> 下载拦截 ---
            setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                handleDownload(url, userAgent, contentDisposition, mimeType, contentLength)
            }
        }
    }

    fun getWebView(): WebView = webView

    fun loadUrl(url: String) {
        val isLocalFile = url.startsWith("file://") || url.startsWith("/")
        if (isLocalFile) {
            // asset 文件 → 嵌入脚本 + loadDataWithBaseURL
            if (url.startsWith("file:///android_asset/")) {
                try {
                    val assetPath = url.removePrefix("file:///android_asset/")
                    val html = webView.context.assets.open(assetPath).bufferedReader().readText()
                    val script = "<script>" + LonIsleJSBridge.injectionScript() + "\n" +
                        LonIsleJSBridge.hijackScript(webView.context) + "</script>"
                    val injectedHtml = if (html.contains("<head>", ignoreCase = true))
                        html.replaceFirst("<head>".toRegex(RegexOption.IGNORE_CASE), "<head>$script")
                    else script + html
                    webView.loadDataWithBaseURL("http://localhost/", injectedHtml, "text/html", "UTF-8", null)
                    return
                } catch (e: Exception) {
                    android.util.Log.e("LonIsle", "加载资产失败: ${e.message}")
                    loadNotFound()
                    return
                }
            }
            // 其他本地文件（webapp）→ loadFileURL 保持 CSS/图片相对路径可用
            val filePath = url.removePrefix("file://")
            val file = java.io.File(if (filePath.isNotEmpty()) filePath else url)
            if (!file.exists()) { loadNotFound(); return }
            try {
                val html = file.readText()
                val script = "<script>" + LonIsleJSBridge.injectionScript() + "\n" +
                    LonIsleJSBridge.hijackScript(webView.context) + "</script>"
                val injectedHtml = if (html.contains("<head>", ignoreCase = true))
                    html.replaceFirst("<head>".toRegex(RegexOption.IGNORE_CASE), "<head>$script")
                else script + html
                // 写入原目录（保持 CSS/图片相对路径可解析）
                val tmp = java.io.File(file.parentFile, ".__injected_${file.name}")
                tmp.writeText(injectedHtml)
                webView.loadUrl("file://${tmp.absolutePath}")
            } catch (e: Exception) {
                android.util.Log.e("LonIsle", "处理文件失败: ${e.message}")
                loadNotFound()
            }
            return
        }
        webView.loadUrl(url)
    }

    private fun loadNotFound() {
        try {
            val html = webView.context.assets.open("notfound.html").bufferedReader().readText()
            webView.loadDataWithBaseURL("http://localhost/", html, "text/html", "UTF-8", null)
        } catch (e: Exception) {
            val fallback = "<html><body style='display:flex;align-items:center;justify-content:center;height:100vh;font-family:sans-serif;background:#f5f5f7'><div style='text-align:center'><div style='width:64px;height:64px;margin:0 auto 12px;border-radius:16px;background:linear-gradient(135deg,#007aff,#5856d6);line-height:64px;color:#fff;font-size:32px;font-weight:700'>L</div><h2 style='color:#8e8e93;font-size:14px;font-weight:400'>加载失败</h2></div></body></html>"
            webView.loadDataWithBaseURL("http://localhost/", fallback, "text/html", "UTF-8", null)
        }
    }

    fun setProgressCallback(callback: (Int) -> Unit) {
        progressCallback = callback
    }

    fun setFilePickerLauncher(launcher: ActivityResultLauncher<Intent>) {
        filePickerLauncher = launcher
    }

    fun setCameraLauncher(launcher: ActivityResultLauncher<Uri>) {
        cameraLauncher = launcher
    }

    /**
     * onShowFileChooser 是否正在等待相机结果
     */
    fun hasFileChooserPending(): Boolean = filePathCallback != null

    /**
     * 获取并清除 onShowFileChooser 触发的拍照 URI
     */
    fun consumeCameraUri(): Uri? {
        val uri = cameraPhotoUri
        cameraPhotoUri = null
        return uri
    }

    // ============================================================
    // JavaScript Interface — 接收 JS → Native 消息
    // ============================================================
    inner class WebAppInterface(private val lonIsle: LonIsleWebView) {
        @JavascriptInterface
        fun postMessage(message: String) {
            try {
                val json = JSONObject(message)
                val id = json.getString("id")
                val method = json.getString("method")
                val params = json.optJSONObject("params") ?: JSONObject()

                webView.post {
                    bridge.handle(
                        method = method,
                        params = params,
                        id = id,
                        webView = webView,
                        filePickerLauncher = filePickerLauncher,
                        cameraLauncher = cameraLauncher
                    ) { cameraUri -> cameraPhotoUri = cameraUri }
                }
            } catch (e: Exception) {
                android.util.Log.e("LonIsle", "解析 JS 消息失败: ${e.message}")
            }
        }
    }

    // ============================================================
    // WebChromeClient — 拦截文件选择、定位、下载等
    // ============================================================
    inner class LonIsleWebChromeClient : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progressCallback?.invoke(newProgress)
        }

        /**
         * Android 14+ WebView getUserMedia 权限请求
         */
        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
            val resources = request.resources
            val video = resources.contains(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            val audio = resources.contains(android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE)
            android.util.Log.d("LonIsle", "onPermissionRequest video=$video audio=$audio")
            // 授予所有请求的权限
            request.grant(resources)
        }

        /**
         * 将页面 console 输出到 Android Logcat
         */
        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
            val msg = "[Web] ${consoleMessage.sourceId()}:${consoleMessage.lineNumber()} ${consoleMessage.message()}"
            when (consoleMessage.messageLevel()) {
                android.webkit.ConsoleMessage.MessageLevel.ERROR -> android.util.Log.e("LonIsle", msg)
                android.webkit.ConsoleMessage.MessageLevel.WARNING -> android.util.Log.w("LonIsle", msg)
                else -> android.util.Log.d("LonIsle", msg)
            }
            return true
        }

        /**
         * 拦截 window.open — 在容器内打开而非新窗口
         */
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?
        ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            // 在当前 WebView 中加载，而不是创建新窗口
            @Suppress("DEPRECATION")
            val newWebView = WebView(view.context)
            newWebView.webViewClient = LonIsleWebViewClient()
            newWebView.webChromeClient = this
            transport.webView = newWebView
            resultMsg.sendToTarget()

            // 拦截弹窗 URL，在当前 WebView 加载
            newWebView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    view.loadUrl(request.url.toString())
                    return true
                }
            }
            return true
        }

        /**
         * 拦截 <input type="file"> — Android 必须实现
         */
        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean {
            this@LonIsleWebView.filePathCallback = filePathCallback
            if (filePathCallback == null) return false

            val isCapture = fileChooserParams?.isCaptureEnabled ?: false
            val acceptTypes = fileChooserParams?.acceptTypes ?: arrayOf("*/*")

            if (isCapture) {
                // 直接打开相机
                openCamera(filePathCallback)
            } else if (acceptTypes.any { it.startsWith("image/") || it.startsWith("video/") }) {
                // 打开媒体选择器（图片/视频）
                openMediaPicker(filePathCallback, acceptTypes)
            } else {
                // 打开通用文件选择器
                openFilePicker(filePathCallback, acceptTypes)
            }
            return true
        }

        private fun openFilePicker(callback: ValueCallback<Array<Uri>>, acceptTypes: Array<String>) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = acceptTypes.firstOrNull() ?: "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                // 支持 MIME 类型过滤
                if (acceptTypes.size > 1 || acceptTypes.firstOrNull() != "*/*") {
                    putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes)
                }
            }
            filePickerLauncher?.launch(intent)
        }

        private fun openMediaPicker(callback: ValueCallback<Array<Uri>>, acceptTypes: Array<String>) {
            val hasImage = acceptTypes.any { it.startsWith("image/") }
            val hasVideo = acceptTypes.any { it.startsWith("video/") }

            val mimeType = when {
                hasImage && hasVideo -> "*/*"
                hasVideo -> "video/*"
                else -> "image/*"
            }

            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = mimeType
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            filePickerLauncher?.launch(intent)
        }

        private fun openCamera(callback: ValueCallback<Array<Uri>>) {
            val photoUri = try {
                createImageUri()
            } catch (e: IOException) {
                android.util.Log.e("LonIsle", "创建拍照文件失败: ${e.message}")
                callback.onReceiveValue(null)
                return
            }
            cameraPhotoUri = photoUri
            try {
                cameraLauncher?.launch(photoUri)
            } catch (e: Exception) {
                android.util.Log.e("LonIsle", "启动相机失败: ${e.message}")
                callback.onReceiveValue(null)
            }
        }

        private fun createImageUri(): Uri {
            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val imageFileName = "JPEG_${timeStamp}_"
            val storageDir = File(
                webView.context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                "LonIsle"
            )
            if (!storageDir.exists()) storageDir.mkdirs()

            val imageFile = File.createTempFile(imageFileName, ".jpg", storageDir)
            return FileProvider.getUriForFile(
                webView.context,
                "com.lonisle.webcontainer.fileprovider",
                imageFile
            )
        }

        // 文件选择结果由 Activity 调用此方法传入
        fun onFilePickerResult(uris: List<Uri>?) {
            filePathCallback?.onReceiveValue(uris?.toTypedArray())
            filePathCallback = null
        }

        // 拍照结果
        fun onCameraResult(success: Boolean) {
            if (success && cameraPhotoUri != null) {
                filePathCallback?.onReceiveValue(arrayOf(cameraPhotoUri!!))
            } else {
                filePathCallback?.onReceiveValue(null)
            }
            filePathCallback = null
        }
    }

    // ============================================================
    // WebViewClient — 拦截 URL 跳转、页面加载
    // ============================================================
    inner class LonIsleWebViewClient : WebViewClient() {

        // 域名白名单 — 在白名单内的 URL 在容器内加载，否则跳外部浏览器
        private val domainWhitelist = setOf(
            "localhost",
            "127.0.0.1",
            // 添加你的业务域名
        )

        private var shouldInject = true

        // 每次新页面导航重置注入标记
        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            shouldInject = true
        }

        // HTTP URL：拦截 HTML 响应，在 <head> 注入脚本（脚本在页面 JS 前执行）
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.url.toString()
            if (!request.isForMainFrame) return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null

            return try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                if (userAgent.isNotEmpty()) conn.setRequestProperty("User-Agent", userAgent)
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.connect()

                val contentType = conn.contentType ?: ""
                if (!contentType.contains("text/html", ignoreCase = true)) {
                    conn.disconnect(); return null
                }

                val rawHtml = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val script = "<script>" + LonIsleJSBridge.injectionScript() + "\n" +
                    LonIsleJSBridge.hijackScript(webView.context) + "</script>"
                val injectedHtml = if (rawHtml.contains("<head>", ignoreCase = true))
                    rawHtml.replaceFirst("<head>".toRegex(RegexOption.IGNORE_CASE), "<head>$script")
                else script + rawHtml

                shouldInject = false  // 已注入，onPageFinished 不再重复
                WebResourceResponse("text/html", "UTF-8",
                    java.io.ByteArrayInputStream(injectedHtml.toByteArray(charset("UTF-8"))))
            } catch (e: Exception) {
                null  // 失败 → fallback 到 onPageFinished
            }
        }

        // 兜底注入：shouldInterceptRequest 失败时，onPageFinished 用 evaluateJavascript
        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            if (shouldInject) {
                shouldInject = false
                val combined = LonIsleJSBridge.injectionScript() + "\n" +
                    LonIsleJSBridge.hijackScript(webView.context)
                view.evaluateJavascript(combined, null)
            }
        }

        // 拦截 URL 跳转
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val url = request.url
            val host = url.host ?: ""

            // 白名单检测
            val isWhitelisted = domainWhitelist.isEmpty() ||
                domainWhitelist.any { host == it || host.endsWith(".$it") }

            // 主页请求导航（用户点击链接）才拦截，子资源请求不拦截
            if (request.isForMainFrame && !isWhitelisted) {
                // 跳转到外部浏览器
                val intent = Intent(Intent.ACTION_VIEW, url)
                try {
                    webView.context.startActivity(intent)
                } catch (e: Exception) {
                    android.util.Log.e("LonIsle", "无法打开外部浏览器: ${e.message}")
                }
                return true
            }
            return false
        }
    }

    // ============================================================
    // 下载处理 — 拦截 <a download> 和下载链接
    // ============================================================
    private fun handleDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long
    ) {
        try {
            val downloadManager = webView.context.getSystemService(
                Context.DOWNLOAD_SERVICE
            ) as android.app.DownloadManager

            val fileName = extractFileName(contentDisposition, url, mimeType)

            val request = android.app.DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType ?: "*/*")
                setTitle(fileName)
                setDescription("正在下载 $fileName")
                setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName
                )
                // 允许在移动网络下下载
                setAllowedNetworkTypes(
                    android.app.DownloadManager.Request.NETWORK_WIFI or
                    android.app.DownloadManager.Request.NETWORK_MOBILE
                )
            }

            downloadManager.enqueue(request)

            // 通知 Web 端下载已开始
            webView.evaluateJavascript("""
                (function() {
                    console.log('[LonIsle] 下载已开始: $fileName');
                    if (window.LonIsle) {
                        window.LonIsle.__emit('download', {
                            fileName: '$fileName',
                            url: '$url'
                        });
                    }
                })();
            """.trimIndent(), null)

        } catch (e: Exception) {
            android.util.Log.e("LonIsle", "下载失败: ${e.message}")
            // 降级：用系统浏览器打开下载链接
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            try {
                webView.context.startActivity(intent)
            } catch (_: Exception) { }
        }
    }

    /**
     * 从 Content-Disposition 头提取文件名
     */
    private fun extractFileName(
        contentDisposition: String?,
        url: String,
        mimeType: String?
    ): String {
        // 先尝试从 Content-Disposition 提取
        if (!contentDisposition.isNullOrBlank()) {
            val regex = Regex("""filename\*?=(?:UTF-8'')?"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            val match = regex.find(contentDisposition)
            if (match != null) {
                return Uri.decode(match.groupValues[1]).trim()
            }
        }

        // 从 URL 路径提取文件名
        val path = Uri.parse(url).lastPathSegment
        if (!path.isNullOrBlank() && path.contains(".")) {
            return path
        }

        // 根据 MIME 类型生成默认名
        val extension = when {
            mimeType?.contains("pdf") == true -> ".pdf"
            mimeType?.contains("image") == true -> ".jpg"
            mimeType?.contains("video") == true -> ".mp4"
            mimeType?.contains("audio") == true -> ".mp3"
            mimeType?.contains("zip") == true -> ".zip"
            else -> ""
        }
        return "download_${System.currentTimeMillis()}$extension"
    }

    // ============================================================
    // 公开给 Activity 的方法
    // ============================================================
    fun getChromeClient() = LonIsleWebChromeClient()
}
