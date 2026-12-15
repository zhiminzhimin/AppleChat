package com.example.applechat

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * AI 长期记忆：存在本机（filesDir/ai_memory.json），不走服务器。
 * 记忆条目在「AI 记忆」页可视化展示，聊天时自动注入 system prompt。
 */
object MemoryStore {
    private const val FILE = "ai_memory.json"
    private const val PREF = "ai_memory"
    private const val KEY_INJECT = "inject"
    private val gson = Gson()

    data class Memory(val id: String, val content: String, val ts: Long, val source: String = "manual")

    fun load(ctx: Context): MutableList<Memory> = try {
        val t = object : TypeToken<MutableList<Memory>>() {}.type
        gson.fromJson<MutableList<Memory>>(ctx.openFileInput(FILE).bufferedReader().readText(), t) ?: mutableListOf()
    } catch (e: Exception) { mutableListOf() }

    fun save(ctx: Context, list: List<Memory>) {
        try { ctx.openFileOutput(FILE, Context.MODE_PRIVATE).write(gson.toJson(list).toByteArray()) } catch (_: Exception) {}
    }

    fun add(ctx: Context, content: String, source: String = "manual") {
        val list = load(ctx)
        // 去重：同样内容不重复记
        if (list.any { it.content == content.trim() }) return
        list.add(0, Memory(id = "m${System.currentTimeMillis()}", content = content.trim(), ts = System.currentTimeMillis(), source = source))
        save(ctx, list)
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, load(ctx).filter { it.id != id })
    }

    fun update(ctx: Context, id: String, content: String) {
        val list = load(ctx)
        list.replaceAll { if (it.id == id) it.copy(content = content.trim()) else it }
        save(ctx, list)
    }

    fun clear(ctx: Context) { ctx.deleteFile(FILE) }

    /** 用服务端记忆整体覆盖本地（云端图谱解锁后，本地仅作为 AI 注入缓存） */
    fun replaceAll(ctx: Context, items: List<Pair<Int, String>>) {
        val ts = System.currentTimeMillis()
        save(ctx, items.mapIndexed { i, (cid, c) ->
            Memory(id = "c$cid", content = c, ts = ts + i, source = "cloud")
        })
    }

    /** 聊天时是否把记忆带进 system prompt（默认开） */
    fun injectEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_INJECT, true)

    fun setInjectEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_INJECT, on).apply()
    }

    /** 拼装注入到 system prompt 的记忆段落 */
    fun promptBlock(ctx: Context): String {
        if (!injectEnabled(ctx)) return ""
        val list = load(ctx)
        if (list.isEmpty()) return ""
        return "\n\n【你长期记住的关于用户的信息（自然运用，不要主动罗列）】\n" +
            list.joinToString("\n") { "- ${it.content}" }
    }
}
