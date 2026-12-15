package com.example.applechat

import android.content.Context
import android.graphics.Color

/** 主题配色：气泡颜色 + 聊天背景 + 本机自定义覆盖。 */
object ThemeHelper {

    // ---- 外观模式：浅色 / 深色 / 跟随系统 ----
    const val MODE_LIGHT = 0
    const val MODE_DARK = 1
    const val MODE_SYSTEM = 2

    /** 启动时应用已保存的外观模式 */
    fun applyThemeMode(ctx: Context) {
        val mode = prefs(ctx).getInt("theme_mode", MODE_SYSTEM)
        setNightMode(mode)
    }

    /** 设置外观模式（保存 + 立即生效） */
    fun setThemeMode(ctx: Context, mode: Int) {
        prefs(ctx).edit().putInt("theme_mode", mode).apply()
        setNightMode(mode)
    }

    fun getThemeMode(ctx: Context): Int = prefs(ctx).getInt("theme_mode", MODE_SYSTEM)

    private fun setNightMode(mode: Int) {
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                MODE_LIGHT -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                MODE_DARK -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                else -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    data class Palette(val bubbleMe: Int, val bubbleAi: Int, val bg: Int, val emoji: String)

    /** 根据背景色亮度自动选择黑字/白字，保证任意主题/自定义气泡色下文字都清晰可读 */
    fun textOn(bg: Int): Int {
        val r = Color.red(bg); val g = Color.green(bg); val b = Color.blue(bg)
        val lum = 0.299 * r + 0.587 * g + 0.114 * b
        return if (lum > 150) Color.parseColor("#1C1C1E") else Color.WHITE
    }

    private val palettes = mapOf(
        "default" to Palette(Color.parseColor("#007AFF"), Color.WHITE, Color.parseColor("#F5F5F7"), "💬"),
        "ins"     to Palette(Color.parseColor("#2C2C2E"), Color.WHITE, Color.parseColor("#EFEFF4"), "⚪"),
        "kuromi"  to Palette(Color.parseColor("#9B6FC0"), Color.parseColor("#F7EFFA"), Color.parseColor("#F3EDF8"), "💜"),
        "sakura"  to Palette(Color.parseColor("#E389A4"), Color.parseColor("#FFF8FA"), Color.parseColor("#FBF5F7"), "🌸"),
        "mint"    to Palette(Color.parseColor("#4FB89A"), Color.parseColor("#F0FBF7"), Color.parseColor("#F2F9F6"), "🌿")
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("theme", Context.MODE_PRIVATE)

    private fun overrideColor(ctx: Context, key: String, fallback: Int): Int {
        val s = prefs(ctx).getString(key, "") ?: ""
        return if (s.isNotBlank()) try { Color.parseColor(s) } catch (e: Exception) { fallback } else fallback
    }

    fun current(ctx: Context): Palette {
        val id = prefs(ctx).getString("current", "default") ?: "default"
        val p = palettes[id] ?: palettes["default"]!!
        return Palette(
            bubbleMe = overrideColor(ctx, "bubble_me", p.bubbleMe),
            bubbleAi = overrideColor(ctx, "bubble_ai", p.bubbleAi),
            bg = p.bg, emoji = p.emoji
        )
    }

    fun setCurrent(ctx: Context, id: String) {
        prefs(ctx).edit().putString("current", id).apply()
        // 本地记录已解锁主题：即使服务端查询失败也不会重新显示锁定
        prefs(ctx).edit().putStringSet("unlocked_themes", (prefs(ctx).getStringSet("unlocked_themes", setOf()) ?: setOf()) + id).apply()
    }

    /** 本地已解锁记录（服务端查询失败时的兜底） */
    fun localUnlocked(ctx: Context, id: String): Boolean {
        if (id == "default") return true
        return (prefs(ctx).getStringSet("unlocked_themes", setOf()) ?: setOf()).contains(id)
    }

    fun get(id: String): Palette = palettes[id] ?: palettes["default"]!!

    // ---- 聊天背景 ----
    /** ""=默认渐变；"#RRGGBB"=纯色预设；"/f/xxx"=自定义图片 */
    fun wallpaper(ctx: Context): String = prefs(ctx).getString("wallpaper", "") ?: ""

    fun setWallpaper(ctx: Context, w: String) {
        prefs(ctx).edit().putString("wallpaper", w).apply()
    }

    /** 全局背景：""=默认渐变；"#RRGGBB"=纯色；"/f/xxx"=自定义图片（作用于主页面，与聊天背景互不影响） */
    fun globalBg(ctx: Context): String = prefs(ctx).getString("global_bg", "") ?: ""

    fun setGlobalBg(ctx: Context, v: String) {
        prefs(ctx).edit().putString("global_bg", v).apply()
    }

    /** 全局背景：把自定义背景图应用到页面根视图（聊天页之外的主页面也生效） */
    fun applyGlobalBackground(ctx: Context, root: android.view.View) {
        val w = globalBg(ctx)
        // 已应用过同一张图：不重复解码（滑动切页时反复解码 4K 原图会非常卡）
        if (root.getTag(R.id.bg_tag) == w) return
        if (!w.startsWith("/f/")) {
            root.setTag(R.id.bg_tag, w)
            return
        }
        root.setTag(R.id.bg_tag, w)
        // 采样 720 足够铺满手机屏，且解码快
        MediaHelper.loadBitmap(w, 720) { bmp ->
            if (bmp == null) return@loadBitmap
            // 加一层半透明白蒙版，保证文字清晰、不与背景图混在一起（避免视觉堆叠）
            val bg = android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
            bg.gravity = android.view.Gravity.FILL
            val layer = android.graphics.drawable.LayerDrawable(arrayOf(bg,
                android.graphics.drawable.ColorDrawable(0x8CF7F7FA.toInt())))
            root.background = layer
        }
    }

    /** 后台预热全局背景（进入 App 时提前解码，切页时直接命中缓存） */
    fun preloadGlobalBackground(ctx: Context) {
        val w = globalBg(ctx)
        if (!w.startsWith("/f/")) return
        MediaHelper.loadBitmap(w, 720) {}
    }

    // ---- 气泡颜色自定义（""=跟随主题） ----
    fun setBubbleMe(ctx: Context, hex: String) {
        prefs(ctx).edit().putString("bubble_me", hex).apply()
    }

    fun setBubbleAi(ctx: Context, hex: String) {
        prefs(ctx).edit().putString("bubble_ai", hex).apply()
    }

    fun bubbleMeHex(ctx: Context): String = prefs(ctx).getString("bubble_me", "") ?: ""
    fun bubbleAiHex(ctx: Context): String = prefs(ctx).getString("bubble_ai", "") ?: ""

    /** 气泡可选拾色板 */
    val BUBBLE_COLORS = arrayOf(
        "#007AFF", "#2C2C2E", "#9B6FC0", "#E389A4", "#4FB89A",
        "#FF9500", "#34C759", "#5856D6", "#FF3B30", "#FFFFFF"
    )

    /** 聊天背景预设：名称 → 值 */
    val WALLPAPERS = linkedMapOf(
        "默认" to "",
        "雾白" to "#F7F7FA",
        "天空" to "#EAF3FF",
        "樱粉" to "#FDF0F4",
        "薄荷" to "#EAF8F3",
        "晚霞" to "#FFF1E6",
        "暗夜" to "#23232E"
    )
}
