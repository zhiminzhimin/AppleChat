package com.example.applechat

import android.content.Context

/** 会话本地偏好：置顶 / 免打扰（存本机 SharedPreferences） */
object RoomPrefs {
    private const val PREF = "room_prefs"
    private const val KEY_PINNED = "pinned"
    private const val KEY_MUTED = "muted"
    private const val KEY_NOTIFY_TS = "notify_ts"
    private const val KEY_NOTIFY_ON = "notify_on"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun pinned(ctx: Context, room: String) = p(ctx).getStringSet(KEY_PINNED, emptySet())?.contains(room) ?: false
    fun muted(ctx: Context, room: String) = p(ctx).getStringSet(KEY_MUTED, emptySet())?.contains(room) ?: false

    fun togglePin(ctx: Context, room: String): Boolean {
        val s = p(ctx).getStringSet(KEY_PINNED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val now = if (s.contains(room)) { s.remove(room); false } else { s.add(room); true }
        p(ctx).edit().putStringSet(KEY_PINNED, s).apply()
        return now
    }

    fun toggleMute(ctx: Context, room: String): Boolean {
        val s = p(ctx).getStringSet(KEY_MUTED, emptySet())?.toMutableSet() ?: mutableSetOf()
        val now = if (s.contains(room)) { s.remove(room); false } else { s.add(room); true }
        p(ctx).edit().putStringSet(KEY_MUTED, s).apply()
        return now
    }

    /** 通知轮询水位（秒级时间戳，与服务端 created_at 对齐；自动迁移旧版的毫秒值） */
    fun lastNotifyTs(ctx: Context): Long {
        val v = p(ctx).getLong(KEY_NOTIFY_TS, System.currentTimeMillis() / 1000 - 60)
        return if (v > 1_000_000_000_000L) v / 1000 else v   // 旧版存的毫秒 → 转秒
    }
    fun setLastNotifyTs(ctx: Context, ts: Long) { p(ctx).edit().putLong(KEY_NOTIFY_TS, ts).apply() }
}
