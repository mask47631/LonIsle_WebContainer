package com.lonisle.webcontainer.modules

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 摄像头模块
 * URI 创建 + 结果处理。启动相机由 LonIsleBridge 通过 ActivityResultLauncher 处理。
 */
object CameraModule {

    private const val TAG = "CameraModule"
    private var pendingCompletion: ((JSONObject?) -> Unit)? = null
    private var lastPhotoUri: Uri? = null

    /**
     * 创建拍照 URI（不启动相机）
     */
    fun createPhotoUri(context: Context): Uri {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val storageDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "LonIsle")
        if (!storageDir.exists()) storageDir.mkdirs()
        val imageFile = File.createTempFile("IMG_${timeStamp}_", ".jpg", storageDir)
        return FileProvider.getUriForFile(context, "com.lonisle.webcontainer.fileprovider", imageFile)
    }

    /**
     * 创建录像 URI（不启动录像）
     */
    fun createVideoUri(context: Context): Uri {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val storageDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "LonIsle")
        if (!storageDir.exists()) storageDir.mkdirs()
        val videoFile = File.createTempFile("VID_${timeStamp}_", ".mp4", storageDir)
        return FileProvider.getUriForFile(context, "com.lonisle.webcontainer.fileprovider", videoFile)
    }

    /**
     * 设置拍照/录像的结果回调
     */
    fun setCompletion(uri: Uri, completion: (JSONObject?) -> Unit) {
        lastPhotoUri = uri
        pendingCompletion = completion
    }

    /**
     * 处理拍照/录像结果 — 由 Activity 的 cameraLauncher 回调触发
     */
    fun handleResult(context: Context, resultCode: Int) {
        val completion = pendingCompletion
        val uri = lastPhotoUri
        pendingCompletion = null
        lastPhotoUri = null

        if (completion == null) return

        if (resultCode != android.app.Activity.RESULT_OK || uri == null) {
            completion(JSONObject().put("cancelled", true))
            return
        }

        try {
            val inputStream = context.contentResolver.openInputStream(uri)
            val bitmap = BitmapFactory.decodeStream(inputStream)
            inputStream?.close()

            if (bitmap != null) {
                val compressed = compressBitmap(bitmap, 1280)
                val baos = ByteArrayOutputStream()
                compressed.compress(Bitmap.CompressFormat.JPEG, 75, baos)
                val base64Str = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                baos.close()

                completion(JSONObject().apply {
                    put("type", "image")
                    put("base64", "data:image/jpeg;base64,$base64Str")
                    put("width", compressed.width)
                    put("height", compressed.height)
                    put("path", uri.toString())
                })

                if (compressed != bitmap) compressed.recycle()
                bitmap.recycle()
            } else {
                completion(JSONObject().apply {
                    put("type", "file")
                    put("path", uri.toString())
                    put("name", uri.lastPathSegment ?: "captured")
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "处理照片失败: ${e.message}")
            completion(JSONObject().put("error", "处理照片失败: ${e.message}"))
        }
    }

    private fun compressBitmap(source: Bitmap, maxSize: Int): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= maxSize && height <= maxSize) return source
        val ratio = maxSize.toFloat() / maxOf(width, height)
        return Bitmap.createScaledBitmap(source, (width * ratio).toInt(), (height * ratio).toInt(), true)
    }
}
