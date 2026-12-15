package com.example.applechat

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 私聊媒体的对称加密 + path→密钥注册表。
 *
 * · 每条媒体生成一个一次性 AES-256-GCM 密钥；密文字节格式 = [12B IV][ciphertext+tag]；
 * · 密文以 .bin 上传（服务端不生成明文缩略图）；一次性密钥 Base64 放进 E2EE 载荷 mk 字段；
 * · 接收端解密载荷得到 mk 后，用 register(path, mk) 绑定媒体路径，MediaHelper 下载后透明解密；
 * · 注册表仅内存有效，进程重启后进入聊天 pull() 重新解析载荷时重建。
 */
object E2eeMedia {
    private const val ALG = "AES/GCM/NoPadding"
    private const val BITS = 128
    private const val IV = 12

    private val keys = HashMap<String, String>()

    @Synchronized fun register(path: String, keyB64: String) {
        if (path.isNotBlank() && keyB64.isNotBlank()) keys[path] = keyB64
    }
    @Synchronized fun keyFor(path: String): String? = keys[path]
    @Synchronized fun unregister(path: String) { keys.remove(path) }

    /** 生成一次性密钥，返回 Base64(NO_WRAP) */
    fun newKey(): String {
        val b = ByteArray(32)
        SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.NO_WRAP)
    }

    /** 用一次性密钥加密明文字节，返回 [IV][ciphertext+tag] */
    fun encrypt(keyB64: String, plain: ByteArray): ByteArray? = try {
        val key = SecretKeySpec(Base64.decode(keyB64, Base64.NO_WRAP), "AES")
        val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance(ALG)
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(BITS, iv))
        val ct = c.doFinal(plain)
        iv + ct
    } catch (e: Throwable) { null }

    /** 解密 [IV][ciphertext+tag]；失败返回 null */
    fun decrypt(keyB64: String, all: ByteArray): ByteArray? = try {
        if (all.size <= IV) null else {
            val key = SecretKeySpec(Base64.decode(keyB64, Base64.NO_WRAP), "AES")
            val iv = all.copyOfRange(0, IV)
            val ct = all.copyOfRange(IV, all.size)
            val c = Cipher.getInstance(ALG)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(BITS, iv))
            c.doFinal(ct)
        }
    } catch (e: Throwable) { null }

    /** 统一入口：若 path 注册了密钥则解密，否则原样返回（兼容明文/非E2EE媒体） */
    fun maybeDecrypt(path: String, raw: ByteArray): ByteArray {
        val k = keyFor(path) ?: return raw
        return decrypt(k, raw) ?: raw
    }
}
