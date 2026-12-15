package com.example.applechat

import android.content.Context

/** 本机个性偏好：AI 名称 + 我的资料缓存（权威数据在服务器 /api/profile） */
object ProfileStore {
    private const val PREF = "profile"

    fun aiName(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("ai_name", "")?.takeIf { it.isNotBlank() }
            ?: "AI 小伙伴"

    fun setAiName(ctx: Context, name: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("ai_name", name.trim()).apply()
    }

    /** AI 小伙伴头像（emoji 或 /f/ 图片路径） */
    fun aiAvatar(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("ai_avatar", "") ?: ""

    fun setAiAvatar(ctx: Context, avatar: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("ai_avatar", avatar).apply()
    }

    fun myAvatar(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("my_avatar", "") ?: ""

    fun setMyAvatar(ctx: Context, avatar: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("my_avatar", avatar).apply()
    }

    fun myNick(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("my_nick", "") ?: ""

    fun setMyNick(ctx: Context, nick: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("my_nick", nick.trim()).apply()
    }

    /** 表情头像可选集合 */
    val EMOJI_AVATARS = arrayOf(
        "🐱", "🐶", "🐼", "🦊", "🐧", "🐣", "🦄", "🐸", "🐵", "🐰",
        "🐻", "🐯", "🦁", "🐮", "🐷", "🐨", "🐙", "🐳", "🌸", "🌙",
        "⭐", "🍀", "🔥", "⚡", "🍒", "🎈", "🎧", "🏀", "🎮", "🚀"
    )
}
