package com.lonisle.webcontainer.modules

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * 统一权限管理模块
 * 处理摄像头、麦克风、存储等运行时权限
 */
object PermissionModule {

    enum class Permission(
        val manifest: String,
        val displayName: String
    ) {
        CAMERA(Manifest.permission.CAMERA, "摄像头"),
        MICROPHONE(Manifest.permission.RECORD_AUDIO, "麦克风"),
        STORAGE(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.READ_MEDIA_IMAGES
        else
            Manifest.permission.READ_EXTERNAL_STORAGE, "存储空间"),
        LOCATION(Manifest.permission.ACCESS_FINE_LOCATION, "位置信息")
    }

    enum class Status {
        GRANTED,
        DENIED,
        DENIED_PERMANENTLY  // 用户勾选了"不再询问"
    }

    // ============================================================
    // 权限状态检查
    // ============================================================

    fun status(context: Context, permission: Permission): Status {
        return when {
            ContextCompat.checkSelfPermission(context, permission.manifest) == PackageManager.PERMISSION_GRANTED ->
                Status.GRANTED
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && shouldShowRationale(context, permission) ->
                Status.DENIED
            else ->
                Status.DENIED_PERMANENTLY
        }
    }

    fun isAllGranted(context: Context, permissions: List<Permission>): Boolean {
        return permissions.all { status(context, it) == Status.GRANTED }
    }

    // ============================================================
    // 请求单个权限
    // ============================================================

    fun request(
        context: Context,
        permission: Permission,
        launcher: ActivityResultLauncher<String>,
        onGranted: () -> Unit,
        onDenied: (Boolean) -> Unit  // Boolean = isPermanent
    ) {
        when (status(context, permission)) {
            Status.GRANTED -> {
                onGranted()
            }
            Status.DENIED -> {
                // 再次请求
                launcher.launch(permission.manifest)
            }
            Status.DENIED_PERMANENTLY -> {
                // 用户已永久拒绝 → 弹窗引导去设置
                showSettingsDialog(context, permission) {
                    onDenied(true)
                }
            }
        }
    }

    // ============================================================
    // 检查结果并处理
    // ============================================================

    fun handleResult(
        context: Context,
        permission: Permission,
        isGranted: Boolean,
        onGranted: () -> Unit,
        onDenied: (Boolean) -> Unit
    ) {
        if (isGranted) {
            onGranted()
        } else {
            val permanent = !shouldShowRationale(context, permission)
            if (permanent) {
                showSettingsDialog(context, permission) {
                    onDenied(true)
                }
            } else {
                onDenied(false)
            }
        }
    }

    // ============================================================
    // 引导弹窗
    // ============================================================

    private fun showSettingsDialog(
        context: Context,
        permission: Permission,
        onDismiss: () -> Unit
    ) {
        try {
            AlertDialog.Builder(context)
                .setTitle("需要${permission.displayName}权限")
                .setMessage("请在系统设置中允许访问${permission.displayName}，以便使用此功能。")
                .setNegativeButton("取消") { dialog, _ ->
                    dialog.dismiss()
                    onDismiss()
                }
                .setPositiveButton("去设置") { dialog, _ ->
                    dialog.dismiss()
                    openAppSettings(context)
                    onDismiss()
                }
                .setCancelable(false)
                .show()
        } catch (e: Exception) {
            onDismiss()
        }
    }

    private fun openAppSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            // 降级：打开通用设置
            try {
                val intent = Intent(Settings.ACTION_SETTINGS)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                context.startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    // ============================================================
    // 权限状态映射到 Bridge 返回 JSON
    // ============================================================

    fun statusToMap(context: Context): Map<String, Any> {
        return mapOf(
            "camera" to mapStatus(status(context, Permission.CAMERA)),
            "microphone" to mapStatus(status(context, Permission.MICROPHONE)),
            "storage" to mapStatus(status(context, Permission.STORAGE)),
            "location" to mapStatus(status(context, Permission.LOCATION))
        )
    }

    private fun mapStatus(s: Status): String = when (s) {
        Status.GRANTED -> "granted"
        Status.DENIED -> "denied"
        Status.DENIED_PERMANENTLY -> "denied_permanently"
    }

    private fun shouldShowRationale(context: Context, p: Permission): Boolean {
        return if (context is Activity) {
            context.shouldShowRequestPermissionRationale(p.manifest)
        } else false
    }
}
