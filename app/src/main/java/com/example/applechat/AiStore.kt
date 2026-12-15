package com.example.applechat

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** AI 对话本地存储：只存本机，不走服务器（API 密钥与对话都留在手机里）。 */
object AiStore {
    private const val FILE = "ai_chat.json"
    private val gson = Gson()

    data class AiMsg(val role: String, val content: String, val ts: Long)

    fun load(ctx: Context): MutableList<AiMsg> = try {
        val t = object : TypeToken<MutableList<AiMsg>>() {}.type
        gson.fromJson<MutableList<AiMsg>>(ctx.openFileInput(FILE).bufferedReader().readText(), t) ?: mutableListOf()
    } catch (e: Exception) { mutableListOf() }

    fun save(ctx: Context, list: List<AiMsg>) {
        try { ctx.openFileOutput(FILE, Context.MODE_PRIVATE).write(gson.toJson(list).toByteArray()) } catch (_: Exception) {}
    }

    fun clear(ctx: Context) { ctx.deleteFile(FILE) }
}
