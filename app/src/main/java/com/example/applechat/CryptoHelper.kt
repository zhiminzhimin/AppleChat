package com.example.applechat

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 端到端匿名身份加密（E2E）：
 * · 每个用户在本地生成一把 AES-256 密钥，只存在本机，永不上传；
 * · 匿名发帖/提问时，把「真实uid|昵称」用该密钥 AES-GCM 加密成 sealed 密文随帖上传；
 * · 服务端只存密文、不参与解密，列表接口也不会下发真实身份；
 * · 作者本人打开列表时用本地密钥解 sealed，识别哪些匿名帖是自己发的；
 * · 其他任何人（包括服务端管理员）都无法把匿名帖关联到真人。
 */
object CryptoHelper {

    private const val PREFS = "e2e_anon"
    private const val KEY = "anon_aes_key"     // Base64(AES-256 原始字节)
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LEN = 12

    /** 取（或首次生成）本机匿名密钥 */
    @Synchronized
    private fun loadKey(ctx: Context): SecretKey {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = sp.getString(KEY, null)
        if (saved != null) {
            return SecretKeySpec(Base64.decode(saved, Base64.NO_WRAP), "AES")
        }
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256, SecureRandom())
        val key = kg.generateKey()
        sp.edit().putString(KEY, Base64.encodeToString(key.encoded, Base64.NO_WRAP)).apply()
        return key
    }

    /** 加密：返回 Base64(iv + ciphertext + tag) */
    fun seal(ctx: Context, plain: String): String {
        return try {
            val key = loadKey(ctx)
            val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
            val out = ByteArray(iv.size + ct.size)
            iv.copyInto(out); ct.copyInto(out, iv.size)
            Base64.encodeToString(out, Base64.NO_WRAP)
        } catch (_: Throwable) { "" }
    }

    /** 解密：非本人密文 / 损坏密文 → null */
    fun open(ctx: Context, sealed: String): String? {
        return try {
            val key = loadKey(ctx)
            val all = Base64.decode(sealed, Base64.NO_WRAP)
            if (all.size <= IV_LEN) return null
            val iv = all.copyOfRange(0, IV_LEN)
            val ct = all.copyOfRange(IV_LEN, all.size)
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(c.doFinal(ct), Charsets.UTF_8)
        } catch (_: Throwable) { null }
    }

    /** 构造匿名身份负载："uid|昵称" */
    fun identityPayload(uid: Int, nick: String) = "$uid|$nick"

    /** 判断一条匿名帖是否为本人所发 */
    fun isMine(ctx: Context, sealed: String, myUid: Int): Boolean {
        if (sealed.isBlank()) return false
        val plain = open(ctx, sealed) ?: return false
        return plain.substringBefore("|").toIntOrNull() == myUid
    }

    /**
     * 端到端加密安全码（可视化）：由本机密钥做 SHA-256 派生的 16 位数字指纹。
     * · 只在本机计算，绝不上传；
     * · 换机 / 清数据后密钥变化 → 安全码随之变化；
     * · 任何人拿到安全码也无法还原密钥，它只是"这把钥匙在你手里"的可视化证明。
     */
    fun securityCode(ctx: Context): String {
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(loadKey(ctx).encoded)
            val digits = buildString {
                for (i in 0 until 8) append(String.format("%03d", digest[i].toInt() and 0xFF))
            }
            digits.chunked(4).joinToString(" ")
        } catch (_: Throwable) { "无法生成" }
    }
}