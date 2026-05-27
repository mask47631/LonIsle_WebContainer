package com.lonisle.webcontainer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.lonisle.webcontainer.modules.CameraModule
import com.lonisle.webcontainer.webview.LonIsleWebView

class MainActivity : AppCompatActivity() {

    private lateinit var webViewContainer: ViewGroup
    private lateinit var progressBar: ProgressBar
    private lateinit var lonIsleWebView: LonIsleWebView

    private lateinit var filePickerLauncher: androidx.activity.result.ActivityResultLauncher<Intent>
    private lateinit var cameraLauncher: androidx.activity.result.ActivityResultLauncher<Uri>
    private lateinit var cameraPermissionLauncher: androidx.activity.result.ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webViewContainer = findViewById(R.id.webview_container)
        progressBar = findViewById(R.id.progress_bar)

        // 请求摄像头权限
        cameraPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (!granted) {
                Toast.makeText(this, "需要摄像头权限才能拍照", Toast.LENGTH_LONG).show()
            }
            // 回调给 Bridge 重新尝试
        }

        // 注册文件选择器
        filePickerLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val uris = mutableListOf<Uri>()
                result.data?.clipData?.let { clipData ->
                    for (i in 0 until clipData.itemCount) {
                        uris.add(clipData.getItemAt(i).uri)
                    }
                }
                result.data?.data?.let { uris.add(it) }
                lonIsleWebView.getChromeClient().onFilePickerResult(uris)
            } else {
                lonIsleWebView.getChromeClient().onFilePickerResult(null)
            }
        }

        // 注册相机拍照/录像
        cameraLauncher = registerForActivityResult(
            ActivityResultContracts.TakePicture()
        ) { success ->
            // 如果是 onShowFileChooser 触发的，回调 filePathCallback
            if (lonIsleWebView.hasFileChooserPending()) {
                val uri = lonIsleWebView.consumeCameraUri()
                if (success && uri != null) {
                    lonIsleWebView.getChromeClient().onFilePickerResult(listOf(uri))
                } else {
                    lonIsleWebView.getChromeClient().onFilePickerResult(null)
                }
            } else {
                // Bridge 触发的，走 CameraModule
                CameraModule.handleResult(this, if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED)
            }
        }

        // 创建并初始化 WebView
        lonIsleWebView = LonIsleWebView(this).apply {
            setProgressCallback { progress ->
                progressBar.visibility = if (progress < 100) View.VISIBLE else View.GONE
                progressBar.progress = progress
            }
            setFilePickerLauncher(filePickerLauncher)
            setCameraLauncher(cameraLauncher)
        }

        webViewContainer.addView(
            lonIsleWebView.getWebView(),
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 首次启动时请求权限
        requestRequiredPermissions()

        // 默认加载内置全功能测试页面
        lonIsleWebView.loadUrl("file:///android_asset/test.html")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            val allGranted = grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            Toast.makeText(this,
                if (allGranted) "摄像头/麦克风权限已授予" else "部分权限被拒绝，摄像头可能无法使用",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.RECORD_AUDIO)
        }
        if (permissions.isNotEmpty()) {
            requestPermissions(permissions.toTypedArray(), 100)
        }
    }

    override fun onBackPressed() {
        if (lonIsleWebView.getWebView().canGoBack()) {
            lonIsleWebView.getWebView().goBack()
        } else {
            super.onBackPressed()
        }
    }
}
