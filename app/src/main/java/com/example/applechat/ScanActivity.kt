package com.example.applechat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Camera
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.launch

/** 扫码加好友：相机预览 + zxing 识别，识别到好友名片码即返回 uid */
class ScanActivity : androidx.appcompat.app.AppCompatActivity(), SurfaceHolder.Callback, Camera.PreviewCallback {

    private var camera: Camera? = null
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }
    private var done = false
    private var surfaceReady = false
    private var rawMode = false      // 通用码模式：返回扫码原文（群码等）
    private lateinit var preview: SurfaceView

    /** 从相册选二维码图片（相机扫不到时用） */
    private val galleryPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) decodeFromGallery(uri) }

    private fun decodeFromGallery(uri: android.net.Uri) {
        Toast.makeText(this, "正在识别图片中的二维码…", Toast.LENGTH_SHORT).show()
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var text = ""
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null) {
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        val pixels = IntArray(bmp.width * bmp.height)
                        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val src = com.google.zxing.RGBLuminanceSource(bmp.width, bmp.height, pixels)
                        val result = reader.decodeWithState(
                            BinaryBitmap(HybridBinarizer(src)))
                        reader.reset()
                        text = result.text
                    }
                }
            } catch (e: Exception) {
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    Toast.makeText(this@ScanActivity, "这张图片里没有找到二维码", Toast.LENGTH_LONG).show()
                }
            }
            if (text.isBlank()) return@launch
            val uid = QrHelper.parse(text)
            kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                if (uid != null) {
                    done = true
                    setResult(RESULT_OK, Intent().putExtra("uid", uid))
                    finish()
                } else if (text.startsWith(QrHelper.GROUP_PREFIX)) {
                    done = true
                    setResult(RESULT_OK, Intent().putExtra("group_code", text))
                    finish()
                } else if (rawMode) {
                    done = true
                    setResult(RESULT_OK, Intent().putExtra("text", text))
                    finish()
                } else {
                    Toast.makeText(this@ScanActivity, "这不是好友名片码", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rawMode = intent.getStringExtra("mode") == "raw"
        val frame = FrameLayout(this)
        preview = SurfaceView(this)
        frame.addView(preview)
        val tip = TextView(this).apply {
            text = "🎯 对准对方「我的」页二维码\n识别后自动发送好友申请"
            setTextColor(-0x1)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 80, 0, 0)
            setShadowLayer(4f, 0f, 0f, -0x1000000)
        }
        frame.addView(tip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        // 底部：相册选码入口
        val gallery = TextView(this).apply {
            text = "🖼️ 从相册选择二维码"
            setTextColor(-0x1)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 40)
            setShadowLayer(4f, 0f, 0f, -0x1000000)
            setOnClickListener { galleryPicker.launch("image/*") }
        }
        frame.addView(gallery, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(frame)
        preview.holder.addCallback(this)
        preview.holder.setKeepScreenOn(true)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        openCamera(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        releaseCamera()
    }

    private fun openCamera(holder: SurfaceHolder) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        try {
            val cam = Camera.open()
            val p = cam.parameters
            p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            cam.parameters = p
            cam.setDisplayOrientation(90)   // 竖屏预览
            cam.setPreviewDisplay(holder)
            cam.setPreviewCallbackWithBuffer(this)
            val sz = p.previewSize
            cam.addCallbackBuffer(ByteArray(sz.width * sz.height * 3 / 2))
            cam.startPreview()
            camera = cam
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开相机：${e.message}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 1) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (surfaceReady) openCamera(preview.holder)
            } else {
                Toast.makeText(this, "没有相机权限，无法扫码", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onPreviewFrame(data: ByteArray, cam: Camera) {
        if (done) return
        try {
            val sz = cam.parameters.previewSize
            val src = PlanarYUVLuminanceSource(
                data, sz.width, sz.height, 0, 0, sz.width, sz.height, false)
            val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text
            reader.reset()
            val uid = QrHelper.parse(text)
            if (uid != null) {
                done = true
                setResult(RESULT_OK, Intent().putExtra("uid", uid))
                finish()
                return
            }
            if (text.startsWith(QrHelper.GROUP_PREFIX)) {   // 群码：扫码入群
                done = true
                setResult(RESULT_OK, Intent().putExtra("group_code", text))
                finish()
                return
            }
            if (rawMode) {
                // 通用码：直接回传原文（群码等）
                done = true
                setResult(RESULT_OK, Intent().putExtra("text", text))
                finish()
                return
            }
            Toast.makeText(this, "这不是好友名片码", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // 本帧未识别到码，继续扫描
        }
        cam.addCallbackBuffer(data)   // 归还缓冲，预览才能继续
    }

    private fun releaseCamera() {
        try { camera?.setPreviewCallbackWithBuffer(null) } catch (e: Exception) {}
        try { camera?.release() } catch (e: Exception) {}
        camera = null
    }

    override fun onResume() {
        super.onResume()
        // 从暂停恢复且 Surface 还在时，重新打开相机
        if (surfaceReady && camera == null) openCamera(preview.holder)
    }

    override fun onPause() { releaseCamera(); super.onPause() }
    override fun onDestroy() { releaseCamera(); super.onDestroy() }
}
