package com.lonisle.webcontainer.modules

import android.app.AlertDialog
import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater

/**
 * 本地 Web 包管理器
 * - 启动时加载 bundle 内的 webapp/ 或已下载的更新包
 * - 通过远程 config.json 检测版本更新
 * - 下载 zip 解压覆盖本地包
 */
object LocalWebModule {

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun postMain(block: () -> Unit) = mainHandler.post(block)

    /** 语义版本比较：a > b 返回 1, a == b 返回 0, a < b 返回 -1 */
    private fun compareVersion(a: String, b: String): Int {
        val va = a.split(".").map { it.toIntOrNull() ?: 0 }
        val vb = b.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(va.size, vb.size)
        for (i in 0 until maxLen) {
            val na = if (i < va.size) va[i] else 0
            val nb = if (i < vb.size) vb[i] else 0
            if (na > nb) return 1
            if (na < nb) return -1
        }
        return 0
    }

    private const val TAG = "LocalWeb"
    private const val PREFS_NAME = "lonisle_localweb"
    private const val KEY_VERSION = "version"
    private const val BUNDLE_DIR = "webapp"
    private const val LOCAL_DIR = "webapp"

    /** 远程配置文件 URL，从 LonIsleConfig 读取 */
    val configURL: String get() = com.lonisle.webcontainer.LonIsleConfig.updateConfigURL

    // ============================================================
    // 路径
    // ============================================================

    fun localDir(context: Context): File {
        return File(context.filesDir, LOCAL_DIR)
    }

    /** 返回已下载的本地 index.html，未下载返回 null */
    fun localIndexPath(context: Context): String? {
        val index = File(localDir(context), "index.html")
        return if (index.exists()) index.absolutePath else null
    }

    /** 首次启动时复制 assets/webapp 到 filesDir */
    fun initLocalCopy(context: Context) {
        val target = localDir(context)
        if (target.exists() && (target.list()?.isNotEmpty() == true)) return

        try {
            copyAssetsDir(context, BUNDLE_DIR, target)
            Log.d(TAG, "初始化本地包: ${target.path}")
        } catch (e: Exception) {
            Log.e(TAG, "初始化失败: ${e.message}")
        }
    }

    // ============================================================
    // 版本检查
    // ============================================================

    fun checkForUpdate(context: Context, completion: (UpdateInfo?) -> Unit) {
        if (configURL.isBlank()) {
            completion(null)
            return
        }

        Thread {
            try {
                val conn = URL(configURL).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.connect()

                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val remoteVersion = json.optString("version", "").ifBlank {
                    json.optInt("version", 0).let { if (it > 0) it.toString() else "0" }
                }
                val zipUrl = json.optString("zipUrl", "")
                val changelog = json.optString("changelog", "")
                conn.disconnect()

                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val localVersion = prefs.getString(KEY_VERSION, "0") ?: "0"

                val result = if (compareVersion(remoteVersion, localVersion) > 0 && zipUrl.isNotBlank()) {
                    UpdateInfo(remoteVersion, zipUrl, changelog)
                } else null

                // 回调必须在主线程（AlertDialog 需要）
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    completion(result)
                }
            } catch (e: Exception) {
                Log.e(TAG, "版本检查失败: ${e.message}")
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    completion(null)
                }
            }
        }.start()
    }

    // ============================================================
    // 下载 & 解压
    // ============================================================

    fun downloadAndInstall(
        context: Context,
        zipUrl: String,
        version: String,
        progress: (Float) -> Unit,
        completion: (Boolean, String?) -> Unit
    ) {
        Thread {
            try {
                val conn = URL(zipUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 30000
                conn.readTimeout = 120000
                conn.connect()

                val totalSize = conn.contentLengthLong
                val tempFile = File(context.cacheDir, "webapp_update_$version.zip")
                var downloaded = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            downloaded += bytesRead
                            if (totalSize > 0) {
                                progress(downloaded.toFloat() / totalSize)
                            }
                        }
                    }
                }
                conn.disconnect()

                // 解压
                val extractDir = File(context.cacheDir, "webapp_extract_$version")
                extractDir.deleteRecursively()

                if (!extractZip(tempFile, extractDir)) {
                    tempFile.delete()
                    postMain { completion(false, "解压失败") }
                    return@Thread
                }
                tempFile.delete()

                // 删除旧包 → 移入新包（不会累积）
                val target = localDir(context)
                target.deleteRecursively()
                if (!extractDir.renameTo(target)) {
                    extractDir.copyRecursively(target, true)
                    extractDir.deleteRecursively()
                }

                // 清理临时文件
                tempFile.delete()

                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_VERSION, version).apply()

                postMain {
                    progress(1.0f)
                    completion(true, null)
                }
            } catch (e: Exception) {
                try { File(context.cacheDir, "webapp_extract_$version").deleteRecursively() } catch (_: Exception) {}
                try { File(context.cacheDir, "webapp_update_$version.zip").delete() } catch (_: Exception) {}
                Log.e(TAG, "下载安装失败: ${e.message}")
                postMain { completion(false, e.message) }
            }
        }.start()
    }

    // ============================================================
    // 版本信息
    // ============================================================

    fun getInfo(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val localVersion = prefs.getString(KEY_VERSION, "0") ?: "0"

        var bundleVersion = 0
        try {
            val jsonStr = context.assets.open("$BUNDLE_DIR/version.json")
                .bufferedReader().readText()
            bundleVersion = JSONObject(jsonStr).optInt("version", 0)
        } catch (_: Exception) {}

        return JSONObject().apply {
            put("bundleVersion", bundleVersion)
            put("localVersion", localVersion)
            put("isLocal", localVersion != "0")
            put("configURL", configURL)
        }
    }

    // ============================================================
    // 工具
    // ============================================================

    private fun copyAssetsDir(context: Context, assetDir: String, target: File) {
        target.mkdirs()
        val files = context.assets.list(assetDir) ?: return
        for (name in files) {
            val assetPath = if (assetDir.isEmpty()) name else "$assetDir/$name"
            val targetFile = File(target, name)
            if (context.assets.list(assetPath)?.isNotEmpty() == true) {
                copyAssetsDir(context, assetPath, targetFile)
            } else {
                context.assets.open(assetPath).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    private fun extractZip(zipFile: File, destDir: File): Boolean {
        try {
            destDir.mkdirs()
            val data = zipFile.readBytes()
            var offset = 0
            var count = 0
            while (offset < data.size - 30) {
                // 找 Local File Header 签名 PK\x03\x04
                if (data[offset].toInt() != 0x50 || data[offset+1].toInt() != 0x4B) { offset++; continue }
                if (data[offset+2].toInt() != 0x03 || data[offset+3].toInt() != 0x04) { offset++; continue }

                val method = data[offset+8].toInt() or (data[offset+9].toInt() shl 8)
                fun Byte.u() = toInt() and 0xFF
                fun readU32(b: ByteArray) = b[0].u() or (b[1].u() shl 8) or (b[2].u() shl 16) or (b[3].u() shl 24)
                val compSize = readU32(data.copyOfRange(offset+18, offset+22))
                val uncompSize = readU32(data.copyOfRange(offset+22, offset+26))
                val nameLen = data[offset+26].u() or (data[offset+27].u() shl 8)
                val extraLen = data[offset+28].u() or (data[offset+29].u() shl 8)

                val headerSize = 30 + nameLen + extraLen
                val fileName = String(data, offset + 30, nameLen, Charsets.UTF_8)
                val fileDataStart = offset + headerSize

                if (fileName.endsWith("/") || headerSize + compSize > data.size) {
                    offset += headerSize; continue
                }

                val compressed = data.copyOfRange(fileDataStart, fileDataStart + compSize)
                val file = File(destDir, fileName)
                file.parentFile?.mkdirs()

                if (method == 0) {
                    file.writeBytes(compressed)
                } else if (method == 8) {
                    try {
                        val inflater = Inflater(true) // nowrap = raw deflate
                        inflater.setInput(compressed)
                        val out = ByteArray(maxOf(uncompSize + 1024, compressed.size * 10))
                        val written = inflater.inflate(out)
                        inflater.end()
                        if (written > 0) file.writeBytes(out.copyOf(written))
                        else file.writeBytes(compressed) // 回退存原始数据
                    } catch (_: Exception) {
                        file.writeBytes(compressed)
                    }
                }
                count++
                offset += headerSize + compSize
            }
            Log.d(TAG, "解压: $count 个文件")
            return count > 0
        } catch (e: Exception) {
            Log.e(TAG, "解压失败: ${e.message}", e)
            return false
        }
    }

    // ============================================================
    // 更新弹窗
    // ============================================================

    fun showUpdateAlert(
        context: Context,
        info: UpdateInfo,
        onConfirm: () -> Unit,
        onCancel: () -> Unit
    ) {
        AlertDialog.Builder(context)
            .setTitle("发现新版本")
            .setMessage("版本 ${info.version}\n${info.changelog}\n\n是否下载更新？")
            .setNegativeButton("取消") { _, _ -> onCancel() }
            .setPositiveButton("更新") { _, _ -> onConfirm() }
            .setCancelable(false)
            .show()
    }
}

data class UpdateInfo(
    val version: String,
    val zipUrl: String,
    val changelog: String
)
