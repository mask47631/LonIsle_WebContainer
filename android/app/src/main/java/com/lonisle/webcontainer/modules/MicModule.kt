package com.lonisle.webcontainer.modules

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 麦克风模块
 * 使用 MediaRecorder 录音，输出 AAC/M4A
 */
object MicModule {

    private var mediaRecorder: MediaRecorder? = null
    private var recordFilePath: String? = null
    private var isRecording = false

    /**
     * 开始录音
     */
    fun startRecord(context: Context, completion: (JSONObject?) -> Unit) {
        if (isRecording) {
            completion(JSONObject().put("error", "已有录音正在进行"))
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            completion(JSONObject().put("error", "麦克风权限未授权"))
            return
        }

        try {
            val cacheDir = context.externalCacheDir ?: context.cacheDir
            val fileName = "lonisle_audio_${System.currentTimeMillis()}.m4a"
            val file = File(cacheDir, fileName)
            file.parentFile?.mkdirs()
            recordFilePath = file.absolutePath

            mediaRecorder = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            mediaRecorder?.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }

            isRecording = true

            completion(JSONObject().apply {
                put("recording", true)
                put("path", file.absolutePath)
                put("message", "录音已开始")
            })
        } catch (e: IOException) {
            isRecording = false
            resetRecorder()
            completion(JSONObject().put("error", "录音文件创建失败: ${e.message}"))
        } catch (e: IllegalStateException) {
            isRecording = false
            resetRecorder()
            completion(JSONObject().put("error", "录音器状态异常: ${e.message}"))
        } catch (e: SecurityException) {
            isRecording = false
            resetRecorder()
            completion(JSONObject().put("error", "录音权限被拒绝"))
        }
    }

    /**
     * 停止录音并返回文件信息
     */
    fun stopRecord(completion: (JSONObject?) -> Unit) {
        if (!isRecording) {
            completion(JSONObject().put("error", "没有正在进行的录音"))
            return
        }

        val path = recordFilePath
        try {
            mediaRecorder?.apply {
                try { stop() } catch (_: Exception) {}
                try { release() } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            // 即使 stop/release 失败也继续返回结果
        } finally {
            resetRecorder()
            isRecording = false
        }

        if (path == null || !File(path).exists()) {
            completion(JSONObject().put("error", "录音文件不存在"))
            return
        }

        val file = File(path)
        completion(JSONObject().apply {
            put("type", "audio")
            put("path", path)
            put("size", file.length())
            put("format", "m4a")
            put("name", file.name)
            put("sampleRate", 44100)
            put("message", "录音完成")
        })
    }

    /**
     * 是否正在录音
     */
    fun isRecording(): Boolean = isRecording

    private fun resetRecorder() {
        mediaRecorder = null
        recordFilePath = null
    }
}
