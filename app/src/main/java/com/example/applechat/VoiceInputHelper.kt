package com.example.applechat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * 语音听写：把说的话实时转成文字填入输入框（可再编辑后发送）。
 * 与打字输入并存，设备不支持或无网络时给出明确提示。
 */
class VoiceInputHelper(
    private val activity: Activity,
    private val onText: (text: String, isFinal: Boolean) -> Unit,
    private val onError: (msg: String) -> Unit
) : RecognitionListener {

    private var recognizer: SpeechRecognizer? = null
    private var running = false

    val isRunning: Boolean get() = running

    /** 开始听写（无权限时自动申请） */
    fun start() {
        if (running) return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            onError("这台设备不支持语音识别，请用键盘输入")
            return
        }
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(activity)
            r.setRecognitionListener(this)
            recognizer = r
            running = true
            val it = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            r.startListening(it)
        } catch (e: Exception) {
            running = false
            onError("语音启动失败：${e.message}")
        }
    }

    fun stop() {
        try { recognizer?.stopListening() } catch (e: Exception) {}
        running = false
    }

    fun destroy() {
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = null
        running = false
    }

    // ---- RecognitionListener ----
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsd: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { running = false }
    override fun onError(error: Int) {
        running = false
        val msg = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没听清，再说一次试试"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "没有麦克风权限"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别需要联网"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别忙，请稍候"
            else -> "语音识别失败($error)"
        }
        onError(msg)
    }
    override fun onResults(results: Bundle?) {
        running = false
        val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
        if (t.isBlank()) onError("没听清，再说一次试试") else onText(t, true)
    }
    override fun onPartialResults(partialResults: Bundle?) {
        val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
        if (t.isNotBlank()) onText(t, false)
    }
    override fun onEvent(eventType: Int, params: Bundle?) {}

    companion object {
        const val REQ_AUDIO = 9091
    }
}
