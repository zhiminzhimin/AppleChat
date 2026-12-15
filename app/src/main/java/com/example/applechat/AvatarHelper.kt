package com.example.applechat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader

/** 头像工具：统一把图片头像裁剪成圆形，避免方形图片盖住圆形背景 */
object AvatarHelper {
    /** 把任意 bitmap 居中裁剪为圆形（抗锯齿） */
    fun circle(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        if (size <= 0) return src
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val shader = android.graphics.BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = Matrix().apply { setTranslate((size - src.width) / 2f, (size - src.height) / 2f) }
        shader.setLocalMatrix(m)
        paint.shader = shader
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return out
    }
}
