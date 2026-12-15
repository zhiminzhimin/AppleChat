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
import android.view.ViewGroup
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
 * 发送图片前的编辑视图：正方形取景 + 拖动 / 双指缩放 + 90° 旋转。
 * 纯自绘，无第三方依赖。
 */
class PhotoCropView(ctx: Context) : View(ctx) {

    private var src: Bitmap? = null
    private val matrix = Matrix()
    private val inverse = Matrix()
    private val frame = RectF()
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 255, 255, 255); strokeWidth = 1f
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private var minScale = 1f
    private var maxScale = 6f

    fun setBitmap(bmp: Bitmap) {
        src = bmp
        post { fit() }
    }

    /** 90° 旋转（顺时针） */
    fun rotate90() {
        val b = src ?: return
        val m = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        src = rotated
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = min(w, h).toFloat()
        frame.set((w - side) / 2f, (h - side) / 2f, (w + side) / 2f, (h + side) / 2f)
        fit()
    }

    private fun fit() {
        val b = src ?: return
        if (width <= 0 || height <= 0) return
        val scale = max(frame.width() / b.width, frame.height() / b.height)
        minScale = scale
        maxScale = scale * 6f
        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate((width - b.width * scale) / 2f, (height - b.height * scale) / 2f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = src ?: return
        canvas.save()
        canvas.drawBitmap(b, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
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
            MotionEvent.ACTION_DOWN -> {
                mode = 1; panX = e.x; panY = e.y; return true
            }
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
        val pts = floatArrayOf(0f, 0f, b.width.toFloat(), 0f, 0f, b.height.toFloat(),
            b.width.toFloat(), b.height.toFloat())
        matrix.mapPoints(pts)
        val minX = min(min(pts[0], pts[2]), min(pts[4], pts[6]))
        val maxX = max(max(pts[0], pts[2]), max(pts[4], pts[6]))
        val minY = min(min(pts[1], pts[3]), min(pts[5], pts[7]))
        val maxY = max(max(pts[1], pts[3]), max(pts[5], pts[7]))
        var dx = 0f; var dy = 0f
        if (maxX - minX <= frame.width()) dx = frame.centerX() - (minX + maxX) / 2f
        else {
            if (minX > frame.left) dx = frame.left - minX
            if (maxX < frame.right) dx = frame.right - maxX
        }
        if (maxY - minY <= frame.height()) dy = frame.centerY() - (minY + maxY) / 2f
        else {
            if (minY > frame.top) dy = frame.top - minY
            if (maxY < frame.bottom) dy = frame.bottom - maxY
        }
        matrix.postTranslate(dx, dy)
    }

    /** 导出取景框内的正方形图片 */
    fun cropSquare(maxSide: Int = 1600): Bitmap? {
        val b = src ?: return null
        matrix.invert(inverse)
        val r = RectF(frame)
        inverse.mapRect(r)
        val l = r.left.coerceIn(0f, b.width - 1f).toInt()
        val t = r.top.coerceIn(0f, b.height - 1f).toInt()
        val w = r.width().toInt().coerceIn(1, b.width - l)
        val h = r.height().toInt().coerceIn(1, b.height - t)
        val side = min(w, h)
        val outSide = min(side, maxSide)
        return try {
            val sq = Bitmap.createBitmap(b, l, t, side, side)
            Bitmap.createScaledBitmap(sq, outSide, outSide, true)
        } catch (e: Exception) {
            null
        }
    }
}

/** 发送前图片编辑对话框：裁剪 + 旋转 → 回调位图 */
object PhotoCropDialog {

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
        val side = min(dm.widthPixels - (40 * dp).toInt(),
            (dm.heightPixels * 0.52f).toInt()).coerceAtLeast((180 * dp).toInt())

        val view = PhotoCropView(ctx).apply { setBitmap(src) }

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(ctx).apply {
                addView(view, FrameLayout.LayoutParams(side, side))
                layoutParams = LinearLayout.LayoutParams(side, side)
            })
            addView(TextView(ctx).apply {
                text = "拖动调整位置 · 双指缩放 · 方形裁剪"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(0, (8 * dp).toInt(), 0, (2 * dp).toInt())
            })
            addView(TextView(ctx).apply {
                text = "⟳  旋转 90°"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#0A84FF"))
                setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
                setOnClickListener { view.rotate90() }
            })
        }

        AlertDialog.Builder(ctx)
            .setTitle("编辑图片")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送") { _, _ ->
                val out = view.cropSquare(1600)
                if (out != null) onDone(out)
                else Toast.makeText(ctx, "处理失败，请重试", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("原图发送", null)
            .show()
            .also { dlg ->
                // 「原图发送」：跳过裁剪直接发原图
                dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    val out = view.cropSquare(2048) ?: src
                    dlg.dismiss()
                    onDone(out)
                }
            }
    }
}
