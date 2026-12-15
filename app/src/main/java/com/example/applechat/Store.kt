package com.example.applechat

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/** 本地持久化：模型配置 + 会话列表，存成 JSON 文件。 */
object Store {
    private val gson = Gson()

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "data")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun loadConfig(ctx: Context): ModelConfig = try {
        val f = File(dir(ctx), "config.json")
        if (f.exists()) gson.fromJson(f.readText(), ModelConfig::class.java) ?: ModelConfig()
        else ModelConfig()
    } catch (e: Exception) { ModelConfig() }

    fun saveConfig(ctx: Context, c: ModelConfig) {
        File(dir(ctx), "config.json").writeText(gson.toJson(c))
    }

    fun loadConversations(ctx: Context): MutableList<Conversation> = try {
        val f = File(dir(ctx), "conversations.json")
        if (f.exists()) {
            val type = object : TypeToken<MutableList<Conversation>>() {}.type
            gson.fromJson<MutableList<Conversation>>(f.readText(), type) ?: mutableListOf()
        } else mutableListOf()
    } catch (e: Exception) { mutableListOf() }

    fun saveConversations(ctx: Context, list: List<Conversation>) {
        File(dir(ctx), "conversations.json").writeText(gson.toJson(list))
    }
}
