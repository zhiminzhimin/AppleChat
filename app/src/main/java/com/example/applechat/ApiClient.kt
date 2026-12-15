package com.example.applechat

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI 兼容 /v1/chat/completions 客户端（无 OkHttp 依赖）。 */
object ApiClient {
    private val gson = Gson()

    fun normalizeBase(raw: String): String {
        var b = raw.trim().trimEnd('/')
        if (b.isEmpty()) b = "https://api.openai.com/v1"
        if (!b.startsWith("http://") && !b.startsWith("https://")) b = "https://$b"
        if (!b.endsWith("/v1") && !b.contains("/v1/")) b = "$b/v1"
        return b
    }

    suspend fun chat(config: ModelConfig, history: List<Message>, onResult: (Result<String>) -> Unit) {
        withContext(Dispatchers.IO) {
            val result: Result<String> = try {
                val url = normalizeBase(config.baseUrl) + "/chat/completions"
                val arr = com.google.gson.JsonArray()
                if (config.systemPrompt.isNotBlank()) {
                    arr.add(JsonObject().apply {
                        addProperty("role", "system"); addProperty("content", config.systemPrompt)
                    })
                }
                history.forEach { m ->
                    arr.add(JsonObject().apply {
                        addProperty("role", m.role); addProperty("content", m.content)
                    })
                }
                val body = JsonObject().apply {
                    addProperty("model", config.model)
                    add("messages", arr)
                    addProperty("temperature", config.temperature)
                    addProperty("stream", false)
                }.toString()

                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 20000
                conn.readTimeout = 120000
                conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                val os: OutputStream = conn.outputStream
                os.write(body.toByteArray(Charsets.UTF_8)); os.flush(); os.close()
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val root = gson.fromJson(text, JsonObject::class.java)
                val content = root?.getAsJsonArray("choices")?.get(0)?.asJsonObject
                    ?.getAsJsonObject("message")?.get("content")?.asString
                conn.disconnect()
                if (content.isNullOrBlank()) Result.failure(Exception("返回内容为空"))
                else Result.success(content)
            } catch (e: Exception) {
                Result.failure(e)
            }
            onResult(result)
        }
    }

    suspend fun test(config: ModelConfig, onResult: (Result<String>) -> Unit) {
        chat(config, listOf(Message(role = "user", content = "回复「ok」两个字即可")), onResult)
    }
}
