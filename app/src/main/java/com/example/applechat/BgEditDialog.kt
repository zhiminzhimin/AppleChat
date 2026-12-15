package com.example.applechat

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * 背景图编辑视图：矩形取景（自由 / 1:1 / 9:16 / 16:9）+ 拖动 / 双指缩放 / 90° 旋转。
 * 框外压暗、框内显示，所见即所得。纯自绘，无第三方依赖。
 */
class BgCropView(ctx: Context) : View(ctx) {

    private var src: Bitmap? = null
    private val matrix = Matrix()
    private val inverse = Matrix()
    private val frame = RectF()

    /** 0f = 自由（铺满取景区），否则为 宽/高 比 */
    private var aspect = 0f

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 255, 255, 255); strokeWidth = 1f
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val shadePaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var minScale = 1f
    private var maxScale = 8f

    fun setBitmap(bmp: Bitmap) {
        src = bmp
        post { updateFrame(); fit() }
    }

    fun setAspect(a: Float) {
        aspect = a
        updateFrame()
        fit()
    }

    /** 90° 顺时针旋转 */
    fun rotate90() {
        val b = src ?: return
        val m = Matrix().apply { postRotate(90f) }
        src = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFrame()
        fit()
    }

    private fun updateFrame() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (aspect <= 0f) {
            frame.set(0f, 0f, w, h)
        } else {
            var fw = w
            var fh = fw / aspect
            if (fh > h) { fh = h; fw = fh * aspect }
            frame.set((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f)
        }
    }

    private fun fit() {
        val b = src ?: return
        if (width <= 0 || height <= 0 || frame.width() <= 0f || frame.height() <= 0f) return
        val scale = max(frame.width() / b.width, frame.height() / b.height)
        minScale = scale
        maxScale = scale * 8f
        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate(frame.centerX() - b.width * scale / 2f, frame.centerY() - b.height * scale / 2f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = src ?: return
        // 取景框外压暗
        canvas.drawRect(0f, 0f, width.toFloat(), frame.top, shadePaint)
        canvas.drawRect(0f, frame.bottom, width.toFloat(), height.toFloat(), shadePaint)
        canvas.drawRect(0f, frame.top, frame.left, frame.bottom, shadePaint)
        canvas.drawRect(frame.right, frame.top, width.toFloat(), frame.bottom, shadePaint)
        // 框内图片
        canvas.save()
        canvas.clipRect(frame)
        canvas.drawBitmap(b, matrix, bitmapPaint)
        canvas.restore()
        // 三分线
        for (i in 1..2) {
            val x = frame.left + frame.width() * i / 3f
            val y = frame.top + frame.height() * i / 3f
            canvas.drawLine(x, frame.top, x, frame.bottom, gridPaint)
            canvas.drawLine(frame.left, y, frame.right, y, gridPaint)
        }
        canvas.drawRect(frame, borderPaint)
    }

    private var lastDist = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var panX = 0f
    private var panY = 0f
    private var mode = 0

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (src == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { mode = 1; panX = e.x; panY = e.y; return true }
            MotionEvent.ACTION_POINTER_DOWN -> {
                mode = 2; lastDist = dist(e); lastMidX = midX(e); lastMidY = midY(e); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2 && mode == 2) {
                    val d = dist(e)
                    if (lastDist > 0f) {
                        val cur = scaleOf()
                        val target = (cur * (d / lastDist)).coerceIn(minScale, maxScale)
                        val k = target / cur
                        matrix.postScale(k, k, midX(e), midY(e))
                    }
                    val mx = midX(e); val my = midY(e)
                    matrix.postTranslate(mx - lastMidX, my - lastMidY)
                    lastDist = d; lastMidX = mx; lastMidY = my
                } else {
                    matrix.postTranslate(e.x - panX, e.y - panY)
                    panX = e.x; panY = e.y
                }
                clamp(); invalidate(); return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                mode = 1
                val idx = if (e.actionIndex == 0) 1 else 0
                panX = e.getX(idx); panY = e.getY(idx)
                return true
            }
            MotionEvent.ACTION_UP -> return true
        }
        return false
    }

    private fun dist(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        val dx = e.getX(0) - e.getX(1); val dy = e.getY(0) - e.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
    private fun midX(e: MotionEvent) = if (e.pointerCount >= 2) (e.getX(0) + e.getX(1)) / 2f else e.x
    private fun midY(e: MotionEvent) = if (e.pointerCount >= 2) (e.getY(0) + e.getY(1)) / 2f else e.y

    private fun scaleOf(): Float {
        val a = FloatArray(9); matrix.getValues(a)
        return kotlin.math.sqrt(a[0] * a[0] + a[1] * a[1])
    }

    /** 图片不能移出取景框（不留白边） */
    private fun clamp() {
        val b = src ?: return
        val pts = floatArrayOf(0f, 0f, b.width.toFloat(), 0f, 0f, b.height.toFloat(), b.width.toFloat(), b.height.toFloat())
        matrix.mapPoints(pts)
        val anX = min(min(pts[0], pts[2]), min(pts[4], pts[6]))
        val axX = max(max(pts[0], pts[2]), max(pts[4], pts[6]))
        val anY = min(min(pts[1], pts[3]), min(pts[5], pts[7]))
        val axY = max(max(pts[1], pts[3]), max(pts[5], pts[7]))
        var dx = 0f; var dy = 0f
        if (axX - anX <= frame.width()) dx = frame.centerX() - (anX + axX) / 2f
        else {
            if (anX > frame.left) dx = frame.left - anX
            if (axX < frame.right) dx = frame.right - axX
        }
        if (axY - anY <= frame.height()) dy = frame.centerY() - (anY + axY) / 2f
        else {
            if (anY > frame.top) dy = frame.top - anY
            if (axY < frame.bottom) dy = frame.bottom - axY
        }
        matrix.postTranslate(dx, dy)
    }

    /** 导出取景框内的矩形图片（长边不超过 maxSide） */
    fun crop(maxSide: Int = 2048): Bitmap? {
        val b = src ?: return null
        matrix.invert(inverse)
        val r = RectF(frame)
        inverse.mapRect(r)
        val l = r.left.coerceIn(0f, b.width - 1f).toInt()
        val t = r.top.coerceIn(0f, b.height - 1f).toInt()
        val w = r.width().toInt().coerceIn(1, b.width - l)
        val h = r.height().toInt().coerceIn(1, b.height - t)
        return try {
            val raw = Bitmap.createBitmap(b, l, t, w, h)
            val s = min(maxSide.toFloat() / max(w, h), 1f)
            if (s < 1f) Bitmap.createScaledBitmap(
                raw,
                (w * s).toInt().coerceAtLeast(1),
                (h * s).toInt().coerceAtLeast(1),
                true
            ) else raw
        } catch (e: Exception) {
            null
        }
    }
}

/** 背景编辑对话框：比例切换 + 裁剪 + 旋转 → 回调位图 */
object BgEditDialog {

    fun show(ctx: Context, uri: Uri, onDone: (Bitmap) -> Unit) {
        Toast.makeText(ctx, "载入图片中…", Toast.LENGTH_SHORT).show()
        GlobalScope.launch(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            } catch (e: Exception) { }
            val maxSide = 2048
            var sample = 1
            while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
            val bmp = try {
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } catch (e: Exception) { null }
            withContext(Dispatchers.Main) {
                if (bmp == null) {
                    Toast.makeText(ctx, "读取图片失败", Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                showDialog(ctx, bmp, onDone)
            }
        }
    }

    private fun showDialog(ctx: Context, src: Bitmap, onDone: (Bitmap) -> Unit) {
        val dm = ctx.resources.displayMetrics
        val dp = dm.density
        val viewW = dm.widthPixels - (40 * dp).toInt()
        val viewH = (dm.heightPixels * 0.45f).toInt().coerceAtLeast((200 * dp).toInt())
        val cropView = BgCropView(ctx).apply { setBitmap(src) }

        val ratios = listOf("自由" to 0f, "1:1" to 1f, "9:16" to 9f / 16f, "16:9" to 16f / 9f)
        val ratioViews = mutableListOf<TextView>()
        val ratioRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            ratios.forEachIndexed { idx, (label, a) ->
                val tv = TextView(ctx).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
                    setTextColor(if (idx == 0) Color.parseColor("#0A84FF") else Color.parseColor("#8E8E93"))
                    setOnClickListener {
                        cropView.setAspect(a)
                        ratioViews.forEachIndexed { i, v ->
                            v.setTextColor(if (i == idx) Color.parseColor("#0A84FF") else Color.parseColor("#8E8E93"))
                        }
                    }
                }
                ratioViews.add(tv)
                addView(tv)
            }
        }

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(ctx).apply {
                addView(cropView, FrameLayout.LayoutParams(viewW, viewH))
                layoutParams = LinearLayout.LayoutParams(viewW, viewH)
            })
            addView(ratioRow)
            addView(TextView(ctx).apply {
                text = "拖动调整位置 · 双指缩放 · 选比例裁剪"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(0, (2 * dp).toInt(), 0, (8 * dp).toInt())
            })
            addView(TextView(ctx).apply {
                text = "⟳  旋转 90°"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#0A84FF"))
                setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
                setOnClickListener { cropView.rotate90() }
            })
        }

        AlertDialog.Builder(ctx)
            .setTitle("编辑背景图")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("完成") { _, _ ->
                val out = cropView.crop()
                if (out != null) onDone(out)
                else Toast.makeText(ctx, "处理失败，请重试", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("使用原图", null)
            .show()
            .also { dlg ->
                dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    dlg.dismiss()
                    onDone(src)
                }
            }
    }
}
