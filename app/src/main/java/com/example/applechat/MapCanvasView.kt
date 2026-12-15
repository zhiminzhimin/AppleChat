package com.example.applechat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min
import kotlin.random.Random

/**
 * 自绘模拟地图卡片：街区网格 + 道路 + 水域 + 定位图钉。
 * 零网络依赖、零第三方 SDK，任何设备必定渲染成功。
 */
class MapCanvasView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var seed = 12345L

    // 画笔
    private val pBase = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EAE6DF") }
    private val pBlock = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E0DACE") }
    private val pWater = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#A8D0E8") }
    private val pGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C5E1B8") }
    private val pRoadMain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val pRoadMinor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F7F4EE"); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val pGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00000012"); strokeWidth = 1f
    }
    private val pPinShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#33000000") }
    private val pPin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EA4335") }
    private val pPinInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    /** 更换随机布局（不同位置显示不同的街区形态） */
    fun setSeed(s: Long) { seed = if (s == 0L) 12345L else s; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        // 底色
        canvas.drawRect(0f, 0f, w, h, pBase)

        val rnd = Random(seed)
        val unit = min(w, h) / 8f

        // 绿地（公园）
        val parks = 2 + rnd.nextInt(3)
        repeat(parks) {
            val pw = unit * (1.2f + rnd.nextFloat() * 1.6f)
            val ph = unit * (1.0f + rnd.nextFloat() * 1.4f)
            val px = rnd.nextFloat() * (w - pw)
            val py = rnd.nextFloat() * (h - ph)
            canvas.drawRoundRect(RectF(px, py, px + pw, py + ph), unit * 0.2f, unit * 0.2f, pGreen)
        }

        // 水域（河流：贯穿屏幕的粗曲线）
        if (rnd.nextBoolean()) {
            val path = Path()
            val yStart = rnd.nextFloat() * h
            path.moveTo(-20f, yStart)
            val seg = 4
            for (i in 1..seg) {
                val fx = w * i / seg
                val fy = yStart + (rnd.nextFloat() - 0.5f) * h * 0.4f
                path.quadTo(w * (i - 0.5f) / seg, (yStart + fy) / 2 + (rnd.nextFloat() - 0.5f) * unit, fx, fy)
            }
            pRoadMinor.strokeWidth = unit * 0.8f
            canvas.drawPath(path, pWater)
            // 用描边水色效果：实际直接画粗线
            pWater.style = Paint.Style.STROKE
            pWater.strokeWidth = unit * 0.8f
            canvas.drawPath(path, pWater)
            pWater.style = Paint.Style.FILL
        }

        // 街区块（避开中心图钉区域）
        val blocks = 10 + rnd.nextInt(8)
        repeat(blocks) {
            val bw = unit * (0.5f + rnd.nextFloat() * 1.1f)
            val bh = unit * (0.4f + rnd.nextFloat() * 0.9f)
            val bx = rnd.nextFloat() * (w - bw)
            val by = rnd.nextFloat() * (h - bh)
            // 避开中心 1.6unit 半径（留给图钉）
            val cx = w / 2f; val cy = h / 2f
            val dx = (bx + bw / 2) - cx; val dy = (by + bh / 2) - cy
            if (dx * dx + dy * dy > (unit * 1.7f) * (unit * 1.7f)) {
                canvas.drawRoundRect(RectF(bx, by, bx + bw, by + bh), unit * 0.08f, unit * 0.08f, pBlock)
            }
        }

        // 次要道路（细横竖线网格）
        val gapX = unit * (0.9f + rnd.nextFloat() * 0.4f)
        var x = rnd.nextFloat() * gapX
        while (x < w) {
            pRoadMinor.strokeWidth = unit * 0.10f
            canvas.drawLine(x, 0f, x, h, pRoadMinor)
            x += gapX
        }
        val gapY = unit * (0.9f + rnd.nextFloat() * 0.4f)
        var y = rnd.nextFloat() * gapY
        while (y < h) {
            pRoadMinor.strokeWidth = unit * 0.10f
            canvas.drawLine(0f, y, w, y, pRoadMinor)
            y += gapY
        }

        // 主干道（两条贯穿的大路，避免正中心）
        pRoadMain.strokeWidth = unit * 0.28f
        val mainY = h * (0.25f + rnd.nextFloat() * 0.5f)
        canvas.drawLine(0f, mainY, w, mainY, pRoadMain)
        val mainX = w * (0.25f + rnd.nextFloat() * 0.5f)
        canvas.drawLine(mainX, 0f, mainX, h, pRoadMain)
        // 斜向快速路
        pRoadMain.strokeWidth = unit * 0.20f
        val diag = rnd.nextBoolean()
        if (diag) canvas.drawLine(0f, h * 0.8f, w, h * 0.15f, pRoadMain)
        else canvas.drawLine(0f, h * 0.2f, w, h * 0.85f, pRoadMain)

        // 细网格（经纬感）
        val gridStep = unit * 2f
        var gx = gridStep
        while (gx < w) { canvas.drawLine(gx, 0f, gx, h, pGrid); gx += gridStep }
        var gy = gridStep
        while (gy < h) { canvas.drawLine(0f, gy, w, gy, pGrid); gy += gridStep }

        // ---- 中心定位图钉 ----
        val cx = w / 2f
        val cy = h / 2f
        val pinR = unit * 0.42f
        val pinH = unit * 1.0f
        // 阴影
        canvas.drawCircle(cx, cy + unit * 0.15f, pinR * 0.9f, pPinShadow)
        // 图钉（圆头 + 尖角）
        val pinPath = Path()
        pinPath.addCircle(cx, cy - pinH * 0.35f, pinR, Path.Direction.CW)
        pinPath.moveTo(cx - pinR * 0.62f, cy - pinH * 0.15f)
        pinPath.lineTo(cx, cy + pinH * 0.5f)
        pinPath.lineTo(cx + pinR * 0.62f, cy - pinH * 0.15f)
        pinPath.close()
        canvas.drawPath(pinPath, pPin)
        canvas.drawCircle(cx, cy - pinH * 0.35f, pinR * 0.42f, pPinInner)
        // 底部涟漪圈
        pGrid.color = Color.parseColor("#44EA4335")
        pGrid.strokeWidth = unit * 0.06f
        canvas.drawCircle(cx, cy + unit * 0.12f, pinR * 1.35f, pGrid)
        pGrid.color = Color.parseColor("#22EA4335")
        canvas.drawCircle(cx, cy + unit * 0.12f, pinR * 1.8f, pGrid)
        pGrid.color = Color.parseColor("#00000012")
        pGrid.strokeWidth = 1f
    }
}