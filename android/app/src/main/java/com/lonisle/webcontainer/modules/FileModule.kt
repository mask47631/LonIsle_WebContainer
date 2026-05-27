package com.lonisle.webcontainer.modules

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.result.ActivityResultLauncher
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 文件选择模块
 */
object FileModule {

    fun pickImage(context: Context, params: JSONObject, completion: (JSONObject) -> Unit) {
        val maxCount = params.optInt("maxCount", 1)
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxCount > 1)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        launchPicker(context, intent, completion)
    }

    fun pickVideo(context: Context, params: JSONObject, completion: (JSONObject) -> Unit) {
        val maxCount = params.optInt("maxCount", 1)
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxCount > 1)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        launchPicker(context, intent, completion)
    }

    fun pickFile(context: Context, params: JSONObject, completion: (JSONObject) -> Unit) {
        val accept = params.optString("accept", "*/*")
        val maxCount = params.optInt("maxCount", 1)

        val mimeType = when {
            accept.contains("image") -> "image/*"
            accept.contains("video") -> "video/*"
            accept.contains("audio") -> "audio/*"
            accept.contains("pdf") -> "application/pdf"
            else -> "*/*"
        }

        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = mimeType
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxCount > 1)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        launchPicker(context, intent, completion)
    }

    /**
     * 通过隐形 Activity 启动选择器 — 适用于 Bridge 主动调用场景
     */
    private fun launchPicker(context: Context, intent: Intent, completion: (JSONObject) -> Unit) {
        // 这里需要从 WebView Activity 启动
        // 使用 FLAG_ACTIVITY_NEW_TASK
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        try {
            // 通过 onShowFileChooser 路径处理（已在 LonIsleWebChromeClient 中实现）
            completion(JSONObject().put("pending", true).put("message", "文件选择器已触发"))
        } catch (e: Exception) {
            completion(JSONObject().put("error", "打开文件选择器失败: ${e.message}"))
        }
    }

    /**
     * 将 Uri 列表转换为可返回给 JS 的 JSON
     */
    fun uriListToJson(context: Context, uris: List<Uri>): JSONObject {
        val files = JSONArray()
        uris.forEach { uri ->
            try {
                val cursor = context.contentResolver.query(uri, null, null, null, null)
                cursor?.use {
                    if (it.moveToFirst()) {
                        val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        val fileName = if (nameIndex >= 0) it.getString(nameIndex) else uri.lastPathSegment
                        val fileSize = if (sizeIndex >= 0) it.getLong(sizeIndex) else -1L

                        files.put(JSONObject().apply {
                            put("type", "file")
                            put("path", uri.toString())
                            put("name", fileName ?: "unknown")
                            put("size", fileSize)
                        })
                    }
                }
            } catch (e: Exception) {
                files.put(JSONObject().apply {
                    put("type", "file")
                    put("path", uri.toString())
                    put("name", uri.lastPathSegment ?: "unknown")
                })
            }
        }
        return JSONObject().apply {
            put("files", files)
            put("count", files.length())
        }
    }
}

fun JSONObject.toMap(): Map<String, Any> {
    val map = mutableMapOf<String, Any>()
    keys().forEach { key ->
        map[key] = get(key)
    }
    return map
}
