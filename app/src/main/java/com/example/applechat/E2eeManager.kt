package com.example.applechat

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject

/**
 * 私聊 E2EE 编排层：公钥目录 + 载荷封装。
 *
 * 载荷（加密前的明文 JSON）：
 *   { "c":正文, "qi":引用id, "qn":引用昵称, "qc":引用摘要, "mk":媒体一次性密钥(B64) }
 * 整体用对方公钥 ECIES 加密后，消息 content = "enc:v1:<base64>"。
 * 服务端只见密文串，无法读取正文 / 引用 / 媒体密钥。
 *
 * 若对方无公钥（未升级 / 未生成密钥），发送被拒绝，不降级为明文——避免"看起来加密其实明文"的假安全。
 */
object E2eeManager {

    private const val PREFIX = "enc:v1:"
    private val gson = Gson()
    private val pubCache = HashMap<Int, String>()

    data class Payload(
        val content: String = "",
        val quoteId: Int = 0,
        val quoteNick: String = "",
        val quoteContent: String = "",
        val mediaKey: String = ""
    )

    fun isEncrypted(content: String) = content.startsWith(PREFIX)

    /** 确保本机公钥已上传到服务端（幂等）。 */
    suspend fun ensureMyKeyUploaded(ctx: Context) {
        val pub = E2eeCrypto.myPublicKey(ctx) ?: return
        ImClient.post("/api/key/pub", mapOf("pub_key" to pub)).collect { }
    }

    /**
     * 取对方公钥（内存缓存）。返回 "" 表示对方尚未发布公钥。
     * 注意：这里只校验对方是否发布过公钥，好友关系由服务端 /api/key/pub 校验。
     */
    suspend fun peerPub(uid: Int): String {
        pubCache[uid]?.let { return it }
        var result = ""
        ImClient.get("/api/key/pub?uid=$uid").collect { r ->
            r.fold(onSuccess = { d ->
                result = d.get("pub_key")?.takeIf { !it.isJsonNull }?.asString ?: ""
            }, onFailure = { })
        }
        if (result.isNotBlank()) pubCache[uid] = result
        return result
    }

    fun clearPubCache() = pubCache.clear()

    /** 构造加密载荷并加密。返回 "enc:v1:<cipher>"，失败（含对方无公钥）返回 null。 */
    suspend fun seal(ctx: Context, peerUid: Int, p: Payload): String? {
        val pub = peerPub(peerUid)
        if (pub.isBlank()) return null
        val obj = JsonObject().apply {
            addProperty("c", p.content)
            addProperty("qi", p.quoteId)
            addProperty("qn", p.quoteNick)
            addProperty("qc", p.quoteContent)
            addProperty("mk", p.mediaKey)
        }
        val cipher = E2eeCrypto.encrypt(ctx, pub, obj.toString()) ?: return null
        return PREFIX + cipher
    }

    /** 解密载荷。非本人密文 / 损坏 / 未加密 → null。 */
    fun open(ctx: Context, content: String): Payload? {
        if (!isEncrypted(content)) return null
        val cipher = content.removePrefix(PREFIX)
        val plain = E2eeCrypto.decrypt(ctx, cipher) ?: return null
        return try {
            val o = gson.fromJson(plain, JsonObject::class.java) ?: return null
            Payload(
                content = o.get("c")?.takeIf { !it.isJsonNull }?.asString ?: "",
                quoteId = o.get("qi")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                quoteNick = o.get("qn")?.takeIf { !it.isJsonNull }?.asString ?: "",
                quoteContent = o.get("qc")?.takeIf { !it.isJsonNull }?.asString ?: "",
                mediaKey = o.get("mk")?.takeIf { !it.isJsonNull }?.asString ?: ""
            )
        } catch (e: Throwable) { null }
    }
}
