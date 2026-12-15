package com.example.applechat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 大脑记忆星云图：3D 旋转的星云，记忆是星体、关联记忆之间有星轨连线。
 * 自动缓慢旋转；手指拖动切换视角；双指捏合缩放；点星体查看记忆全文。
 */
class BrainView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    data class Node(val id: Int, val content: String, val source: String = "manual")
    private data class Star(val node: Node, val x: Float, val y: Float, val z: Float, val color: Int)
    private data class Projected(val star: Star, val px: Float, val py: Float, val scale: Float, val z: Float)

    private var stars: List<Star> = emptyList()
    private var links: List<Pair<Int, Int>> = emptyList()
    private var onNodeTap: ((Node) -> Unit)? = null

    // 旋转状态（角度制）
    private var angleY = 20f
    private var angleX = -18f
    private var zoom = 1f
    private var lastTouch: Pair<Float, Float>? = null
    private var lastFrame = 0L

    private val starColors = intArrayOf(
        0xFF5AC8FA.toInt(),  // 青
        0xFF9B6FC0.toInt(),  // 紫
        0xFFFF7EB6.toInt(),  // 粉
        0xFFFFD60A.toInt(),  // 黄
        0xFF34C759.toInt()   // 绿
    )

    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(0.5f, 2.5f)
            return true
        }
    })

    fun setData(nodes: List<Node>, links: List<Pair<Int, Int>>, onTap: ((Node) -> Unit)?) {
        this.onNodeTap = onTap
        this.links = links
        this.stars = nodes.mapIndexed { idx, node ->
            // 斐波那契球面分布 + 半径抖动 → 星云层次感
            val k = (idx + 0.5) / nodes.size.coerceAtLeast(1)
            val phi = kotlin.math.acos(1 - 2 * k)
            val theta = Math.PI * (1 + Math.sqrt(5.0)) * idx
            val r = 0.55f + 0.45f * (((node.id * 2654435761L) % 100) / 100f)
            val color = starColors[(node.id % starColors.size).coerceAtLeast(0)]
            Star(node,
                (r * sin(phi) * cos(theta)).toFloat(),
                (r * cos(phi) * 0.85f).toFloat(),   // 稍压扁，像星系
                (r * sin(phi) * sin(theta)).toFloat(),
                color)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (stars.isEmpty()) return
        // 自动缓慢旋转（帧间隔驱动）
        val now = System.currentTimeMillis()
        if (lastFrame > 0) angleY += (now - lastFrame) * 0.006f
        lastFrame = now

        val cx = width / 2f
        val cy = height / 2f
        val base = min(width, height) / 2f * 0.72f * zoom
        val ay = Math.toRadians(angleY.toDouble())
        val ax = Math.toRadians(angleX.toDouble())
        val camDist = 4.2f

        val projected = stars.map { s ->
            // 绕 Y 轴
            val x = (s.x * cos(ay) + s.z * sin(ay)).toFloat()
            val z1 = (-s.x * sin(ay) + s.z * cos(ay)).toFloat()
            // 绕 X 轴
            val y = (s.y * cos(ax) - z1 * sin(ax)).toFloat()
            val z2 = (s.y * sin(ax) + z1 * cos(ax)).toFloat()
            // 透视投影
            val scale = (camDist / (camDist + z2)).toFloat()
            Projected(s, cx + x * base * scale, cy + y * base * scale, scale, z2)
        }.sortedByDescending { it.z }   // 远的先画

        // 星轨连线
        val idIndex = stars.withIndex().associate { (i, s) -> s.node.id to i }
        for ((a, b) in links) {
            val pa = projected.getOrNull(idIndex[a] ?: -1) ?: continue
            val pb = projected.getOrNull(idIndex[b] ?: -1) ?: continue
            val depth = (pa.scale + pb.scale) / 2f
            val alpha = ((depth - 0.7f) * 340).toInt().coerceIn(18, 130)
            linkPaint.color = (alpha shl 24) or 0x00FFFFFF
            linkPaint.strokeWidth = 1.4f * depth * density()
            canvas.drawLine(pa.px, pa.py, pb.px, pb.py, linkPaint)
        }

        // 星体：光晕 + 核心 + 标签
        for (p in projected) {
            val radius = (10f + min(p.star.node.content.length * 0.8f, 14f)) * p.scale * density()
            glowPaint.color = withAlpha(p.star.color, ((p.scale - 0.55f) * 160).toInt().coerceIn(0, 110))
            canvas.drawCircle(p.px, p.py, radius * 2.6f, glowPaint)
            corePaint.color = withAlpha(p.star.color, ((p.scale - 0.5f) * 400).toInt().coerceIn(60, 255))
            canvas.drawCircle(p.px, p.py, radius, corePaint)
            if (p.scale > 0.95f) {
                textPaint.alpha = ((p.scale - 0.95f) * 560).toInt().coerceIn(0, 200)
                canvas.drawText(short(p.star.node.content), p.px, p.py - radius - 10f, textPaint)
            }
        }
        postInvalidateOnAnimation()   // 持续自转
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    private fun density() = resources.displayMetrics.density

    private fun short(s: String) = if (s.length > 6) s.take(6) + "…" else s

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch = event.x to event.y
                downX = event.x; downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val lt = lastTouch
                if (lt != null && !scaleDetector.isInProgress) {
                    angleY += (event.x - lt.first) * 0.45f
                    angleX = (angleX + (event.y - lt.second) * 0.35f).coerceIn(-80f, 80f)
                }
                lastTouch = event.x to event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // 位移很小视为点击 → 拾取星体
                val moved = abs(event.x - downX) + abs(event.y - downY)
                if (moved < 20) pick(event.x, event.y)
                lastTouch = null
            }
        }
        return true
    }

    private var downX = 0f
    private var downY = 0f

    private fun pick(x: Float, y: Float) {
        if (stars.isEmpty()) return
        val cx = width / 2f
        val cy = height / 2f
        val base = min(width, height) / 2f * 0.72f * zoom
        val ay = Math.toRadians(angleY.toDouble())
        val ax = Math.toRadians(angleX.toDouble())
        var best: Node? = null
        var bestD = Float.MAX_VALUE
        for (s in stars) {
            val x3 = (s.x * cos(ay) + s.z * sin(ay)).toFloat()
            val z1 = (-s.x * sin(ay) + s.z * cos(ay)).toFloat()
            val y3 = (s.y * cos(ax) - z1 * sin(ax)).toFloat()
            val px = cx + x3 * base
            val py = cy + y3 * base
            val d = (px - x) * (px - x) + (py - y) * (py - y)
            if (d < bestD) { bestD = d; best = s.node }
        }
        if (best != null && bestD < 90 * 90) onNodeTap?.invoke(best)
    }
}
