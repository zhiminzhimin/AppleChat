package com.example.applechat

import com.google.gson.Gson
import android.content.Context
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** IM 后端客户端：suspend 函数 + HttpURLConnection，无 OkHttp 依赖。 */
object ImClient {
    private val gson = Gson()
    // IMPORTANT: 自行部署后端后，把下面地址改成你自己的 IM 服务地址。
    // 开源仓库不含任何真实服务器；请把域名/IP 替换为你自己的，勿提交私有地址。
    const val BASE = "https://your-server.example.com:16401"
    private var token = ""
    /** 应用级 Context（登录态失效时清本地 token） */
    @Volatile private var appCtx: Context? = null
    fun initCtx(c: Context) { if (appCtx == null) appCtx = c.applicationContext }

    /** 信任自签证书（本地/自签 HTTPS 部署需要；生产环境建议改用正式 CA 证书并移除 trustAll） */
    private val trustAll: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }), SecureRandom())
    }

    fun setToken(t: String) { token = t }
    fun getToken() = token

    suspend fun get(path: String): Result<JsonObject> = withContext(Dispatchers.IO) { req("GET", path, null) }
    suspend fun post(path: String, body: Map<String, Any?>): Result<JsonObject> = withContext(Dispatchers.IO) {
        val o = JsonObject()
        body.forEach { (k, v) ->
            when (v) {
                null -> o.add(k, com.google.gson.JsonNull.INSTANCE)
                is String -> o.addProperty(k, v)
                is Number -> o.addProperty(k, v)
                is Boolean -> o.addProperty(k, v)
                is IntArray -> o.add(k, com.google.gson.JsonArray().apply { v.forEach { add(it) } })
                is LongArray -> o.add(k, com.google.gson.JsonArray().apply { v.forEach { add(it) } })
                is Collection<*> -> o.add(k, com.google.gson.JsonArray().apply {
                    v.forEach { e -> when (e) {
                        is Number -> add(e); is Boolean -> add(e); is String -> add(e); else -> add(e?.toString())
                    } }
                })
                else -> o.addProperty(k, v.toString())
            }
        }
        req("POST", path, o.toString())
    }

    private fun req(method: String, path: String, body: String?): Result<JsonObject> = try {
        attempt(method, path, body)
    } catch (e: Exception) {
        // 网络抖动自动重试一次
        try {
            attempt(method, path, body)
        } catch (e2: Exception) {
            Result.failure(Exception("网络错误 [${e2.javaClass.simpleName}]：${e2.message ?: "未知"}"))
        }
    }

    private fun attempt(method: String, path: String, body: String?): Result<JsonObject> {
        val conn = URL(BASE + path).openConnection() as HttpURLConnection
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = trustAll.socketFactory
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        if (token.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/json")
        if (body != null) {
            conn.doOutput = true
            val os: OutputStream = conn.outputStream
            os.write(body.toByteArray(Charsets.UTF_8)); os.flush(); os.close()
        }
        val http = conn.responseCode
        // Android 对非 2xx 响应读 inputStream 会抛 FileNotFoundException，必须读 errorStream
        val stream = if (http in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val root = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
        conn.disconnect()
        return when {
            root == null -> Result.failure(Exception("服务器异常 (HTTP $http)"))
            !root.has("ok") || !root.get("ok").asBoolean -> {
                val msg = root.get("error")?.asString ?: "请求失败 (HTTP $http)"
                // 登录态失效（服务端重启/会话过期）：清掉本地 token，让下次进入回到登录页
                if (http == 401 || msg.contains("未登录") || msg.contains("登录已过期")) {
                    token = ""
                    try {
                        val ctx = appCtx
                        if (ctx != null) ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)
                            .edit().remove("token").apply()
                    } catch (_: Exception) {}
                }
                Result.failure(Exception(msg))
            }
            else -> Result.success(root.getAsJsonObject("data") ?: JsonObject())
        }
    }
}

/** 兼容旧调用写法：ImClient.get(...).collect { r -> r.fold(...) } */
suspend inline fun Result<JsonObject>.collect(crossinline block: (Result<JsonObject>) -> Unit) {
    block(this)
}
