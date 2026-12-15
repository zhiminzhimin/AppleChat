package com.example.applechat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.crypto.tink.BinaryKeysetReader
import com.google.crypto.tink.BinaryKeysetWriter
import com.google.crypto.tink.CleartextKeysetHandle
import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadKeyTemplates
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.hybrid.HybridKeyTemplates
import com.google.crypto.tink.proto.EcPointFormat
import com.google.crypto.tink.proto.EllipticCurveType
import com.google.crypto.tink.proto.HashType
import com.google.crypto.tink.proto.OutputPrefixType
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 私聊端到端加密（E2EE）核心。
 *
 * 算法：Tink HybridEncrypt = ECIES(NIST P-256 + HKDF-SHA256) + AES-128-GCM。
 * · 每台设备生成一把 ECIES 密钥对，私钥永不出本机；
 * · 私钥 keyset 用 Android Keystore 中的 AES-256 密钥加密后落盘（Keystore 密钥不可导出）；
 * · 公钥 keyset 序列化为 Base64，上传服务端公钥目录，供好友取用；
 * · 发送私聊消息：取对方公钥加密；接收：用本机私钥解密。
 *
 * 局限（如实标注）：静态密钥、无前向保密；元数据（谁在与谁通信、时间）服务端可见；
 * 双方都需升级到支持版本；换机/清数据后旧历史密文无法解开；仅覆盖私聊，群聊/吧区/广场不加密。
 */
object E2eeCrypto {

    private const val PREFS = "miliao_e2ee_v1"
    private const val P_PRIV = "priv_keyset_wrapped"   // Base64(Keystore AES 加密后的私钥 keyset)
    private const val P_IV = "priv_keyset_iv"
    private const val P_PUB = "pub_keyset_b64"         // Base64(公钥 keyset 明文，可公开)
    private const val KS_ALIAS = "miliao_e2ee_kek"     // Android Keystore 中的 KEK 别名
    private const val AAD = "miliao-dm-e2ee-v1"        // associated data，防止跨场景重放

    @Volatile private var registered = false
    @Volatile private var privHandle: KeysetHandle? = null

    private fun ensureRegister() {
        if (registered) return
        HybridConfig.register()
        registered = true
    }

    private val encFmt = "AES/GCM/NoPadding"
    private const val GCM_BITS = 128
    private const val IV_LEN = 12

    /** 取（或首次生成）Keystore 中不可导出的 KEK */
    private fun kek(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KS_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            KS_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(spec)
        return kg.generateKey()
    }

    private fun template() = HybridKeyTemplates.createEciesAeadHkdfKeyTemplate(
        EllipticCurveType.NIST_P256,
        HashType.SHA256,
        EcPointFormat.UNCOMPRESSED,
        AeadKeyTemplates.AES128_GCM,
        OutputPrefixType.TINK,
        ByteArray(0))

    private fun serializeKeyset(handle: KeysetHandle): ByteArray {
        val bos = ByteArrayOutputStream()
        CleartextKeysetHandle.write(handle, BinaryKeysetWriter.withOutputStream(bos))
        return bos.toByteArray()
    }

    /** 确保本机密钥对就绪：首次生成并保存，之后从 Keystore 解密加载。返回是否可用。 */
    @Synchronized
    fun ensureReady(ctx: Context): Boolean {
        return try {
            ensureRegister()
            if (privHandle != null) return true
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val wrapped = sp.getString(P_PRIV, null)
            if (wrapped != null) {
                val iv = Base64.decode(sp.getString(P_IV, "") ?: "", Base64.NO_WRAP)
                val ct = Base64.decode(wrapped, Base64.NO_WRAP)
                val plain = aesDecrypt(kek(), iv, ct)
                privHandle = CleartextKeysetHandle.read(BinaryKeysetReader.withBytes(plain))
            } else {
                val priv = KeysetHandle.generateNew(template())
                val raw = serializeKeyset(priv)
                val iv = ByteArray(IV_LEN).also { java.security.SecureRandom().nextBytes(it) }
                val ct = aesEncrypt(kek(), iv, raw)
                val pubB64 = Base64.encodeToString(
                    serializeKeyset(priv.publicKeysetHandle), Base64.NO_WRAP)
                sp.edit()
                    .putString(P_PRIV, Base64.encodeToString(ct, Base64.NO_WRAP))
                    .putString(P_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString(P_PUB, pubB64)
                    .apply()
                privHandle = priv
            }
            true
        } catch (e: Throwable) { false }
    }

    private fun aesEncrypt(key: SecretKey, iv: ByteArray, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(encFmt)
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_BITS, iv))
        return c.doFinal(plain)
    }

    private fun aesDecrypt(key: SecretKey, iv: ByteArray, ct: ByteArray): ByteArray {
        val c = Cipher.getInstance(encFmt)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_BITS, iv))
        return c.doFinal(ct)
    }

    /** 本机公钥 Base64（供上传公钥目录）。 */
    fun myPublicKey(ctx: Context): String? {
        if (!ensureReady(ctx)) return null
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(P_PUB, null)
    }

    /** 用对方公钥加密。返回 Base64(NO_WRAP) 密文；失败返回 null。 */
    fun encrypt(ctx: Context, peerPubB64: String, plain: String): String? {
        if (peerPubB64.isBlank()) return null
        return try {
            ensureRegister()
            val pubBytes = Base64.decode(peerPubB64, Base64.NO_WRAP)
            val pubHandle = CleartextKeysetHandle.read(BinaryKeysetReader.withBytes(pubBytes))
            val enc = pubHandle.getPrimitive(HybridEncrypt::class.java)
            val ct = enc.encrypt(plain.toByteArray(Charsets.UTF_8), AAD.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(ct, Base64.NO_WRAP)
        } catch (e: Throwable) { null }
    }

    /** 用本机私钥解密。返回明文；非本人密文/损坏密文返回 null。 */
    fun decrypt(ctx: Context, cipherB64: String): String? {
        return try {
            if (!ensureReady(ctx)) return null
            val ct = Base64.decode(cipherB64, Base64.NO_WRAP)
            val h = privHandle ?: return null
            val dec = h.getPrimitive(HybridDecrypt::class.java)
            String(dec.decrypt(ct, AAD.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)
        } catch (e: Throwable) { null }
    }

    /** 本机 E2EE 公钥指纹（16 位数字分组），供双方线下核对。 */
    fun securityCode(ctx: Context): String {
        return try {
            val pub = myPublicKey(ctx) ?: return "未生成"
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(Base64.decode(pub, Base64.NO_WRAP))
            buildString {
                for (i in 0 until 8) append(String.format("%03d", digest[i].toInt() and 0xFF))
            }.chunked(4).joinToString(" ")
        } catch (_: Throwable) { "无法生成" }
    }
}
