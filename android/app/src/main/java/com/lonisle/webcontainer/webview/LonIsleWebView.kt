package com.lonisle.webcontainer.webview

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.webkit.WebResourceResponse
import java.net.HttpURLConnection
import java.net.URL
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.JavascriptInterface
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
                userAgentString = "$userAgentString LonIsle/1.0"
                // 缓存模式
                cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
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
        // file:///android_asset/ → 读 HTML + 注入脚本，用 HTTP origin 加载
        if (url.startsWith("file:///android_asset/")) {
            val assetPath = url.removePrefix("file:///android_asset/")
            try {
                val html = webView.context.assets.open(assetPath).bufferedReader().readText()
                val combined = "<script>" + LonIsleJSBridge.injectionScript() + "\n" +
                    LonIsleJSBridge.hijackScript(webView.context) + "</script>" + html
                webView.loadDataWithBaseURL("http://localhost/", combined, "text/html", "UTF-8", null)
                return
            } catch (e: Exception) {
                android.util.Log.e("LonIsle", "加载资产失败: ${e.message}")
            }
        }
        webView.loadUrl(url)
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

        // 拦截 HTML 响应，在 <head> 最前面注入脚本
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.url.toString()
            // 只拦截 HTML 页面（主文档），跳过 JS/CSS/图片等资源
            if (!request.isForMainFrame) return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null

            return try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.setRequestProperty("User-Agent", view.settings.userAgentString)
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.connect()

                val contentType = conn.contentType ?: ""
                val isHtml = contentType.contains("text/html", ignoreCase = true) ||
                    contentType.contains("application/xhtml", ignoreCase = true)

                if (!isHtml) {
                    conn.disconnect()
                    return null
                }

                val inputStream = conn.inputStream
                val html = inputStream.bufferedReader().readText()
                conn.disconnect()

                // 在 <head> 或 <html> 后立即注入脚本
                val bridgeJS = LonIsleJSBridge.injectionScript()
                val hijackJS = LonIsleJSBridge.hijackScript(webView.context)
                val injectScript = "<script>$bridgeJS\n$hijackJS</script>"

                val injectedHtml = when {
                    html.contains("<head>", ignoreCase = true) ->
                        html.replaceFirst("<head>".toRegex(RegexOption.IGNORE_CASE), "<head>$injectScript")
                    html.contains("<html>", ignoreCase = true) ->
                        html.replaceFirst("<html>".toRegex(RegexOption.IGNORE_CASE), "<html><head>$injectScript</head>")
                    html.contains("<body>", ignoreCase = true) ->
                        html.replaceFirst("<body>".toRegex(RegexOption.IGNORE_CASE), "$injectScript<body>")
                    else -> "$injectScript$html"
                }

                WebResourceResponse(
                    "text/html",
                    "UTF-8",
                    java.io.ByteArrayInputStream(injectedHtml.toByteArray(charset("UTF-8")))
                )
            } catch (e: Exception) {
                android.util.Log.w("LonIsle", "注入脚本失败: ${e.message}")
                null // 降级：不拦截，走正常加载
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
