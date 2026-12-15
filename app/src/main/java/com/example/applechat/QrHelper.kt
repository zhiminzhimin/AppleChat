package com.example.applechat

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** 二维码工具：生成/解析好友名片码（内容格式 applechat:add:<uid>） */
object QrHelper {
    const val PREFIX = "applechat:add:"
    const val GROUP_PREFIX = "applechat:group:"

    /** 生成黑白二维码位图（标准黑底白字对比度，扫码识别率最高） */
    fun make(content: String, size: Int): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size)
            bmp.setPixel(x, y, if (m[x, y]) Color.BLACK else Color.WHITE)
        return bmp
    }

    /** 解析扫码内容：是好友名片码返回 uid，否则 null */
    fun parse(content: String): Int? =
        if (content.startsWith(PREFIX)) content.removePrefix(PREFIX).trim().toIntOrNull() else null
}
