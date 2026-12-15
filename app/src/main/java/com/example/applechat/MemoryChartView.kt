package com.example.applechat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** 最近 7 天 AI 聊天消息量柱状图（纯手绘，无第三方图表库）。 */
class MemoryChartView(ctx: Context, attrs: AttributeSet?) : View(ctx, attrs) {

    private var counts: IntArray = IntArray(7)
    private var labels: Array<String> = arrayOf("", "", "", "", "", "", "")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }

    /** 传入最近 7 天（旧→新）的消息条数 */
    fun setData(c: IntArray, dayLabels: Array<String>) {
        counts = c.copyOf(7).let { arr -> IntArray(7) { i -> arr.getOrElse(i) { 0 } } }
        labels = Array(7) { i -> dayLabels.getOrElse(i) { "" } }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val labelH = 40f
        val topPad = 30f
        val chartH = h - labelH - topPad
        if (chartH <= 0) return
        val max = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
        val slot = w / 7f
        val barW = slot * 0.42f

        counts.forEachIndexed { i, c ->
            val cx = slot * i + slot / 2f
            // 底部基线
            paint.color = 0x1A8E8E93.toInt()
            canvas.drawRoundRect(
                RectF(cx - barW / 2, h - labelH - 2f, cx + barW / 2, h - labelH),
                8f, 8f, paint
            )
            if (c > 0) {
                val bh = chartH * (c.toFloat() / max).coerceIn(0.06f, 1f)
                paint.color = 0xFF007AFF.toInt()
                canvas.drawRoundRect(
                    RectF(cx - barW / 2, h - labelH - bh, cx + barW / 2, h - labelH),
                    8f, 8f, paint
                )
                textPaint.color = 0xFF6E6E73.toInt()
                textPaint.textSize = 20f
                canvas.drawText(c.toString(), cx, h - labelH - bh - 8f, textPaint)
            }
            textPaint.color = 0xFF8E8E93.toInt()
            textPaint.textSize = 22f
            canvas.drawText(labels[i], cx, h - 12f, textPaint)
        }
    }
}
