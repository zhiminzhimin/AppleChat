package com.example.applechat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * 圆形头像裁剪视图：双指缩放 + 单指拖动，中间固定圆形裁剪框。
 * 不依赖第三方库，离线构建可用。裁剪圆直径占视图短边的 76%。
 * 输出：圆形位图（圆内像素，圆外透明 PNG）。
 */
class AvatarCropView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var src: Bitmap? = null
    private val matrix = Matrix()
    private val inverse = Matrix()
    private val frame = RectF()          // 圆形裁剪框（正方形 RectF，绘制时用圆）
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 0, 0, 0)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val circlePath = Path()

    private var minScale = 1f
    private var maxScale = 6f

    fun setBitmap(bmp: Bitmap) {
        src = bmp
        matrix.reset()
        invalidate()
        post { fit() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = min(w, h) * 0.76f
        frame.set((w - side) / 2f, (h - side) / 2f, (w + side) / 2f, (h + side) / 2f)
        circlePath.reset()
        circlePath.addOval(frame, Path.Direction.CW)
        fit()
    }

    /** 初始：让图片短边刚好铺满圆形裁剪框（居中 cover） */
    private fun fit() {
        val bmp = src ?: return
        if (width <= 0 || height <= 0) return
        val scale = max(frame.width() / bmp.width, frame.height() / bmp.height)
        minScale = scale
        maxScale = scale * 6f
        matrix.reset()
        matrix.setScale(scale, scale)
        val bw = bmp.width * scale
        val bh = bmp.height * scale
        matrix.postTranslate((width - bw) / 2f, (height - bh) / 2f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = src ?: return
        canvas.save()
        canvas.drawBitmap(bmp, matrix, null)
        canvas.restore()

        // 圆外压暗：全屏矩形 - 圆
        val shade = Path().apply { addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW) }
        val hole = Path().apply { addOval(frame, Path.Direction.CCW) }
        shade.op(shade, hole, Path.Op.DIFFERENCE)
        canvas.drawPath(shade, shadePaint)
        // 白色圆环指示
        canvas.drawOval(frame, borderPaint)
    }

    private var lastDist = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var panLastX = 0f
    private var panLastY = 0f
    private var mode = 0 // 1=pan 2=zoom

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (src == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = 1; panLastX = e.x; panLastY = e.y
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                mode = 2
                lastDist = dist(e); lastMidX = midX(e); lastMidY = midY(e)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2 && mode == 2) {
                    val d = dist(e)
                    if (lastDist > 0f) zoom(d / lastDist, midX(e), midY(e))
                    val mx = midX(e); val my = midY(e)
                    matrix.postTranslate(mx - lastMidX, my - lastMidY)
                    lastDist = d; lastMidX = mx; lastMidY = my
                } else {
                    matrix.postTranslate(e.x - panLastX, e.y - panLastY)
                    panLastX = e.x; panLastY = e.y
                }
                clamp(); invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                mode = 1
                if (e.pointerCount >= 2) {
                    val idx = if (e.actionIndex == 0) 1 else 0
                    panLastX = e.getX(idx); panLastY = e.getY(idx)
                }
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

    private fun zoom(factor: Float, px: Float, py: Float) {
        val cur = scaleOf(matrix)
        val target = (cur * factor).coerceIn(minScale, maxScale)
        val s = target / cur
        matrix.postScale(s, s, px, py)
    }

    private fun scaleOf(m: Matrix): Float {
        val a = FloatArray(9); m.getValues(a)
        return kotlin.math.sqrt(a[0] * a[0] + a[1] * a[1])
    }

    /** 约束平移：图片不能移出圆形裁剪框（留白不允许） */
    private fun clamp() {
        val bmp = src ?: return
        val pts = floatArrayOf(0f, 0f, bmp.width.toFloat(), 0f, 0f, bmp.height.toFloat(),
            bmp.width.toFloat(), bmp.height.toFloat())
        matrix.mapPoints(pts)
        var minX = min(pts[0], pts[2], pts[4], pts[6])
        var maxX = max(pts[0], pts[2], pts[4], pts[6])
        var minY = min(pts[1], pts[3], pts[5], pts[7])
        var maxY = max(pts[1], pts[3], pts[5], pts[7])
        var dx = 0f; var dy = 0f
        if (maxX - minX <= frame.width()) {
            dx = frame.centerX() - (minX + maxX) / 2f
        } else {
            if (minX > frame.left) dx = frame.left - minX
            if (maxX < frame.right) dx = frame.right - maxX
        }
        if (maxY - minY <= frame.height()) {
            dy = frame.centerY() - (minY + maxY) / 2f
        } else {
            if (minY > frame.top) dy = frame.top - minY
            if (maxY < frame.bottom) dy = frame.bottom - maxY
        }
        matrix.postTranslate(dx, dy)
    }

    /**
     * 输出圆形位图：圆内像素保留，圆外透明。
     * 流程：先取裁剪框内的源图区域缩放到 outSize²，再以 DST_IN 圆遮罩抠出圆形。
     */
    fun crop(outSize: Int = 512): Bitmap? {
        val bmp = src ?: return null
        matrix.invert(inverse)
        val srcRect = RectF(frame)
        inverse.mapRect(srcRect)
        val left = srcRect.left.coerceIn(0f, bmp.width.toFloat())
        val top = srcRect.top.coerceIn(0f, bmp.height.toFloat())
        val right = srcRect.right.coerceIn(0f, bmp.width.toFloat())
        val bottom = srcRect.bottom.coerceIn(0f, bmp.height.toFloat())
        val w = (right - left).toInt().coerceAtLeast(1)
        val h = (bottom - top).toInt().coerceAtLeast(1)
        return try {
            val square = Bitmap.createBitmap(bmp, left.toInt().coerceIn(0, bmp.width - 1),
                top.toInt().coerceIn(0, bmp.height - 1),
                w.coerceAtMost(bmp.width), h.coerceAtMost(bmp.height))
                .let { Bitmap.createScaledBitmap(it, outSize, outSize, true) }
            // 圆形遮罩：圆外透明
            val out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(square, 0f, 0f, p)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            val mask = Path().apply {
                addOval(RectF(0f, 0f, outSize.toFloat(), outSize.toFloat()), Path.Direction.CW)
            }
            canvas.drawPath(mask, maskPaint)
            out
        } catch (e: Exception) {
            null
        }
    }

    private fun min(a: Float, b: Float, c: Float, d: Float) = min(min(a, b), min(c, d))
    private fun max(a: Float, b: Float, c: Float, d: Float) = max(max(a, b), max(c, d))
    private fun RectF.centerX() = (left + right) / 2f
    private fun RectF.centerY() = (top + bottom) / 2f
}
