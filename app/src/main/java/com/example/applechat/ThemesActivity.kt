package com.example.applechat

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityThemesBinding
import kotlinx.coroutines.launch

/** 个性化：主题稚币解锁（10/款）+ 气泡颜色 + 聊天背景（自传需 100 稚币解锁） */
class ThemesActivity : AppCompatActivity() {
    private lateinit var b: ActivityThemesBinding

    private var balance = 0
    private var customBg = false
    private var globalBgUnlocked = false
    private val wallpaperPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { u -> BgEditDialog.show(this, u) { bmp -> uploadWallpaperBitmap(bmp) } }
    }
    private val globalBgPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { u -> BgEditDialog.show(this, u) { bmp -> uploadGlobalBgBitmap(bmp) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityThemesBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)
        b.btnBack.setOnClickListener { finish() }
        b.btnBack.setOnLongClickListener {
            startActivity(Intent(this, DevActivity::class.java)); true
        }
        b.btnBubbleReset.setOnClickListener {
            ThemeHelper.setBubbleMe(this, "")
            ThemeHelper.setBubbleAi(this, "")
            renderBubbles()
            Toast.makeText(this, "已恢复主题默认气泡色", Toast.LENGTH_SHORT).show()
        }
        b.btnWallpaperPick.setOnClickListener { pickWallpaper() }
        b.btnGlobalBgPick.setOnClickListener { pickGlobalBg() }
        load()
    }

    override fun onResume() { super.onResume(); load() }

    private fun load() {
        renderWallpaper()
        renderBubbles()
        appScope.launch {
            ImClient.get("/api/themes").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        balance = d.get("balance")?.asInt ?: 0
                        customBg = d.get("custom_bg")?.asInt == 1
                        globalBgUnlocked = d.get("global_bg_unlock")?.asInt == 1
                        // 服务器权威的背景设置同步到本地
                        d.get("wallpaper")?.takeIf { !it.isJsonNull }?.asString?.let {
                            ThemeHelper.setWallpaper(this@ThemesActivity, it)
                        }
                        d.get("global_bg")?.takeIf { !it.isJsonNull }?.asString?.let {
                            ThemeHelper.setGlobalBg(this@ThemesActivity, it)
                        }
                        renderWallpaper()
                        renderGlobalBg()
                        renderBubbles()
                        render(d.getAsJsonArray("items"), d.get("current")?.asString ?: "default")
                    },
                    onFailure = { e -> b.tvStatus.text = e.message ?: "加载失败" }
                )
            }
        }
    }

    private fun render(arr: com.google.gson.JsonArray?, current: String) {
        b.themesBox.removeAllViews()
        val names = mapOf("default" to "🔵 经典蓝", "ins" to "⚪ Ins 风", "kuromi" to "💜 库洛米",
            "sakura" to "🌸 樱花", "mint" to "🌿 薄荷")
        arr ?: return
        for (el in arr) {
            val o = el.asJsonObject
            val id = o.get("id").asString
            // 服务端已解锁 或 本地解锁过 → 都视为已解锁（解锁后永不再锁）
            val unlocked = (o.get("unlocked")?.asBoolean ?: false) || ThemeHelper.localUnlocked(this, id)
            val state = when {
                id == current -> "  ✓使用中"
                unlocked -> ""
                else -> "  🔓 10稚币解锁"
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(16, 14, 16, 14)
                background = getDrawable(R.drawable.bg_card)
                setOnClickListener {
                    if (unlocked || id == current) setTheme(id) else unlockTheme(id, names[id] ?: id)
                }
            }
            val tv = TextView(this).apply {
                text = "${names[id] ?: id}$state"
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                setTextAppearance(this@ThemesActivity, R.style.TextBody)
            }
            row.addView(tv)
            b.themesBox.addView(row)
            b.themesBox.addView(android.view.View(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 8) })
        }
    }

    /** 10 稚币解锁主题 */
    private fun unlockTheme(id: String, name: String) {
        AlertDialog.Builder(this)
            .setTitle("🔓 解锁主题")
            .setMessage("「$name」需要 10 稚币解锁（当前余额 $balance 稚币）\n\n解锁后永久有效，是否继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认解锁") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/theme/unlock", mapOf("theme_id" to id)).collect { r ->
                        r.fold(
                            onSuccess = { d ->
                                balance = d.get("balance")?.asInt ?: balance
                                Toast.makeText(this@ThemesActivity, "已解锁，正在为你切换…", Toast.LENGTH_SHORT).show()
                                setTheme(id)
                            },
                            onFailure = { e -> Toast.makeText(this@ThemesActivity, e.message, Toast.LENGTH_LONG).show() }
                        )
                    }
                }
            }
            .show()
    }

    private fun setTheme(id: String) {
        appScope.launch {
            ImClient.post("/api/theme/set", mapOf("theme" to id)).collect { r ->
                r.fold(
                    onSuccess = {
                        ThemeHelper.setCurrent(this@ThemesActivity, id)
                        Toast.makeText(this@ThemesActivity, "主题已切换", Toast.LENGTH_SHORT).show(); load()
                    },
                    onFailure = { e -> Toast.makeText(this@ThemesActivity, e.message, Toast.LENGTH_SHORT).show() }
                )
            }
        }
    }

    // ---- 气泡颜色 ----
    private fun renderBubbles() {
        renderBubbleRow(b.bubbleMeBox, ThemeHelper.bubbleMeHex(this), "我的气泡") { hex ->
            ThemeHelper.setBubbleMe(this, hex); renderBubbles()
        }
        renderBubbleRow(b.bubbleAiBox, ThemeHelper.bubbleAiHex(this), "对方气泡") { hex ->
            ThemeHelper.setBubbleAi(this, hex); renderBubbles()
        }
    }

    private fun renderBubbleRow(box: LinearLayout, current: String, label: String, onPick: (String) -> Unit) {
        box.removeAllViews()
        box.addView(chip("跟随主题", current.isBlank(), View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            background = getDrawable(R.drawable.bg_input)
        }) { onPick("") })
        ThemeHelper.BUBBLE_COLORS.forEach { hex ->
            val sw = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(hex))
                    cornerRadius = dp(10).toFloat()
                    if (hex.equals("#FFFFFF", true)) setStroke(dp(1), Color.parseColor("#E5E5EA"))
                }
            }
            box.addView(chip(if (hex == current) "✓" else "", current == hex, sw) { onPick(hex) })
        }
        box.addView(TextView(this).apply {
            text = label
            setTextAppearance(this@ThemesActivity, R.style.TextCaption)
            textSize = 10f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            alpha = 0.7f
        })
    }

    private fun chip(label: String, selected: Boolean, swatch: View, onClick: () -> Unit): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onClick() }
        }
        wrap.addView(swatch)
        wrap.addView(TextView(this).apply {
            text = label
            setTextAppearance(this@ThemesActivity, R.style.TextCaption)
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(if (selected) getColor(R.color.accent) else getColor(R.color.text_secondary))
        })
        return wrap
    }

    // ---- 聊天背景 ----
    private fun pickWallpaper() {
        if (!customBg) {
            AlertDialog.Builder(this)
                .setTitle("🖼️ 解锁自定义背景")
                .setMessage("上传自己的聊天背景图需要 100 稚币（当前余额 $balance 稚币）\n\n一次性解锁，永久有效，是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认解锁") { _, _ ->
                    appScope.launch {
                        ImClient.post("/api/wallpaper/unlock", mapOf<String, Any?>()).collect { r ->
                            r.fold(
                                onSuccess = { d ->
                                    customBg = true
                                    balance = d.get("balance")?.asInt ?: balance
                                    Toast.makeText(this@ThemesActivity, "已解锁，现在可以选择图片了", Toast.LENGTH_SHORT).show()
                                    load()
                                },
                                onFailure = { e -> Toast.makeText(this@ThemesActivity, e.message, Toast.LENGTH_LONG).show() }
                            )
                        }
                    }
                }
                .show()
            return
        }
        wallpaperPicker.launch("image/*")
    }

    /** 全局背景：解锁（100 稚币）→ 选图上传 → 云端保存 */
    private fun pickGlobalBg() {
        if (!globalBgUnlocked) {
            AlertDialog.Builder(this)
                .setTitle("🌐 解锁全局背景")
                .setMessage("上传全局背景图需要 100 稚币（当前余额 $balance 稚币）\n\n全局背景作用于主页/朋友圈/我的/广场等页面，与聊天背景独立。一次性解锁，永久有效，是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认解锁") { _, _ ->
                    appScope.launch {
                        ImClient.post("/api/globalbg/unlock", mapOf<String, Any?>()).collect { r ->
                            r.fold(
                                onSuccess = { d ->
                                    globalBgUnlocked = true
                                    balance = d.get("balance")?.asInt ?: balance
                                    Toast.makeText(this@ThemesActivity, "已解锁，现在可以选择图片了", Toast.LENGTH_SHORT).show()
                                    load()
                                },
                                onFailure = { e -> Toast.makeText(this@ThemesActivity, e.message, Toast.LENGTH_LONG).show() }
                            )
                        }
                    }
                }
                .show()
            return
        }
        globalBgPicker.launch("image/*")
    }

    private fun renderGlobalBg() {
        b.globalBgBox.removeAllViews()
        val current = ThemeHelper.globalBg(this)
        val presets = listOf("默认" to "", "薄荷" to "#E8F7EF", "暖阳" to "#FFF3D6", "樱粉" to "#FFE9F0")
        presets.forEach { (name, value) ->
            val sw = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                background = if (value.isBlank()) getDrawable(R.drawable.bg_gradient)
                else GradientDrawable().apply {
                    setColor(Color.parseColor(value)); cornerRadius = dp(12).toFloat()
                }
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    setGlobalBg(value)
                    Toast.makeText(this@ThemesActivity, "全局背景已切换：$name", Toast.LENGTH_SHORT).show()
                    renderGlobalBg()
                }
            }
            wrap.addView(sw)
            wrap.addView(TextView(this).apply {
                text = if (current.equals(value, true)) "✓ $name" else name
                setTextAppearance(this@ThemesActivity, R.style.TextCaption)
                textSize = 10f
                gravity = android.view.Gravity.CENTER
                setTextColor(if (current.equals(value, true)) getColor(R.color.accent) else getColor(R.color.text_secondary))
            })
            b.globalBgBox.addView(wrap)
        }
        if (current.startsWith("/f/")) {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    setGlobalBg("")
                    Toast.makeText(this@ThemesActivity, "已恢复默认全局背景", Toast.LENGTH_SHORT).show()
                    renderGlobalBg()
                }
            }
            wrap.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                background = getDrawable(R.drawable.bg_media)
            })
            wrap.addView(TextView(this).apply {
                text = "🌐✓"
                setTextAppearance(this@ThemesActivity, R.style.TextCaption)
                textSize = 10f
                gravity = android.view.Gravity.CENTER
                setTextColor(getColor(R.color.accent))
            })
            b.globalBgBox.addView(wrap)
        }
    }

    private fun setGlobalBg(value: String) {
        ThemeHelper.setGlobalBg(this, value)
        appScope.launch {
            ImClient.post("/api/globalbg/set", mapOf("global_bg" to value)).collect { r ->
                r.fold(
                    onSuccess = {},
                    onFailure = { e -> runOnUiThread {
                        Toast.makeText(this@ThemesActivity, "全局背景保存失败：${e.message}", Toast.LENGTH_LONG).show()
                    } }
                )
            }
        }
    }

    private fun uploadGlobalBg(uri: Uri) {
        Toast.makeText(this, "上传全局背景中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadAuto(this@ThemesActivity, uri, "image/*")
            r.fold(
                onSuccess = { path ->
                    setGlobalBg(path)
                    Toast.makeText(this@ThemesActivity, "全局背景已设置为自定义图片", Toast.LENGTH_SHORT).show()
                    renderGlobalBg()
                },
                onFailure = { e -> Toast.makeText(this@ThemesActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
            )
        }
    }

    private fun renderWallpaper() {
        b.wallpaperBox.removeAllViews()
        val current = ThemeHelper.wallpaper(this)
        ThemeHelper.WALLPAPERS.forEach { (name, value) ->
            val sw = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                background = if (value.isBlank()) getDrawable(R.drawable.bg_gradient)
                else GradientDrawable().apply {
                    setColor(Color.parseColor(value))
                    cornerRadius = dp(12).toFloat()
                }
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    setWallpaper(value)
                    Toast.makeText(this@ThemesActivity, "背景已切换：$name", Toast.LENGTH_SHORT).show()
                    renderWallpaper()
                }
            }
            wrap.addView(sw)
            wrap.addView(TextView(this).apply {
                text = if ((current == value) || (value.isBlank() && current.isBlank())) "✓" else name
                setTextAppearance(this@ThemesActivity, R.style.TextCaption)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(if (current == value || (value.isBlank() && current.isBlank())) getColor(R.color.accent) else getColor(R.color.text_secondary))
            })
            b.wallpaperBox.addView(wrap)
        }
        if (current.startsWith("/f/")) {
            val wrap = LinearLayout(this)
            wrap.orientation = LinearLayout.VERTICAL
            wrap.gravity = Gravity.CENTER_HORIZONTAL
            wrap.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
            wrap.setOnClickListener {
                setWallpaper("")
                Toast.makeText(this@ThemesActivity, "已恢复默认背景", Toast.LENGTH_SHORT).show()
                renderWallpaper()
            }
            wrap.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                background = getDrawable(R.drawable.bg_media)
            })
            wrap.addView(TextView(this).apply {
                text = "🖼️✓"
                setTextAppearance(this@ThemesActivity, R.style.TextCaption)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.accent))
            })
            b.wallpaperBox.addView(wrap)
        }
    }

    /** 背景设置同步服务器（云端保存，换手机也生效） */
    private fun setWallpaper(value: String) {
        ThemeHelper.setWallpaper(this, value)
        appScope.launch {
            ImClient.post("/api/wallpaper/set", mapOf("wallpaper" to value)).collect { r ->
                r.fold(
                    onSuccess = {},
                    onFailure = { e ->
                        // 云端保存失败（未解锁/稚币不足等）要明确提示，不能静默吞掉
                        runOnUiThread {
                            Toast.makeText(this@ThemesActivity, "背景保存失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
        }
    }

    private fun uploadWallpaper(uri: Uri) {
        Toast.makeText(this, "上传背景中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadAuto(this@ThemesActivity, uri, "image/*")
            r.fold(
                onSuccess = { path ->
                    setWallpaper(path)
                    Toast.makeText(this@ThemesActivity, "背景已设置为自定义图片", Toast.LENGTH_SHORT).show()
                    renderWallpaper()
                },
                onFailure = { e -> Toast.makeText(this@ThemesActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
            )
        }
    }

    /** 编辑后的聊天背景位图上传 */
    private fun uploadWallpaperBitmap(bmp: Bitmap) {
        Toast.makeText(this, "保存背景中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadJpegBitmap(this@ThemesActivity, bmp, 92)
            r.fold(
                onSuccess = { path ->
                    setWallpaper(path)
                    Toast.makeText(this@ThemesActivity, "背景已设置为自定义图片", Toast.LENGTH_SHORT).show()
                    renderWallpaper()
                },
                onFailure = { e -> Toast.makeText(this@ThemesActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
            )
        }
    }

    /** 编辑后的全局背景位图上传 */
    private fun uploadGlobalBgBitmap(bmp: Bitmap) {
        Toast.makeText(this, "保存全局背景中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadJpegBitmap(this@ThemesActivity, bmp, 92)
            r.fold(
                onSuccess = { path ->
                    setGlobalBg(path)
                    Toast.makeText(this@ThemesActivity, "全局背景已设置为自定义图片", Toast.LENGTH_SHORT).show()
                    renderGlobalBg()
                },
                onFailure = { e -> Toast.makeText(this@ThemesActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
