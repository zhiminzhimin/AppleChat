package com.example.applechat

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)

        val c = Store.loadConfig(this)
        b.etBase.setText(c.baseUrl)
        b.etKey.setText(c.apiKey)
        b.etModel.setText(c.model)
        b.etPrompt.setText(c.systemPrompt)
        b.seekTemp.progress = (c.temperature * 20).toInt().coerceIn(0, 20)
        updateTempLabel(b.seekTemp.progress)

        // 隐身模式已移至主页左上角状态切换（在线/忙碌/隐身）

        // 外观模式：浅色 / 深色 / 跟随系统
        renderThemeMode()
        b.btnThemeMode.setOnClickListener { themeModeDialog() }

        b.seekTemp.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = updateTempLabel(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        b.btnBack.setOnClickListener { finish() }
        b.btnSave.setOnClickListener { save() }
        b.btnTest.setOnClickListener { test() }
        b.btnThemes.setOnClickListener { startActivity(android.content.Intent(this, ThemesActivity::class.java)) }
        b.btnMemory.setOnClickListener { startActivity(android.content.Intent(this, MemoryActivity::class.java)) }
        b.btnProfile.setOnClickListener { startActivity(android.content.Intent(this, ProfileActivity::class.java)) }
        b.btnWallet.setOnClickListener { startActivity(android.content.Intent(this, WalletActivity::class.java)) }
        b.btnVideoTtl.setOnClickListener { videoTtlDialog() }
        loadVideoTtl()
        // 阅后即焚折叠卡片（🥷 黑客风）
        var burnOpen = false
        b.btnBurnToggle.setOnClickListener {
            burnOpen = !burnOpen
            b.burnBox.visibility = if (burnOpen) View.VISIBLE else View.GONE
            b.tvBurnArrow.text = if (burnOpen) "▴" else "▾"
        }
        b.btnBurnDm.setOnClickListener { burnDialog("dm") }
        b.btnBurnGroup.setOnClickListener { burnDialog("group") }
        loadBurnConfig()
        b.btnChangePwd.setOnClickListener { changePwdDialog() }
        // 模型连接折叠：填过密钥默认收起，没填默认展开
        var modelOpen = c.apiKey.isBlank()
        b.modelBox.visibility = if (modelOpen) View.VISIBLE else View.GONE
        b.tvModelArrow.text = if (modelOpen) "▴" else "▾"
        b.btnModelToggle.setOnClickListener {
            modelOpen = !modelOpen
            b.modelBox.visibility = if (modelOpen) View.VISIBLE else View.GONE
            b.tvModelArrow.text = if (modelOpen) "▴" else "▾"
        }
        // 个人资料行前缀显示当前表情头像
        val av = ProfileStore.myAvatar(this)
        b.tvProfileAvatar.text = if (av.startsWith("/f/")) "🖼️" else av.ifBlank { "👤" }
        // 长按版本号进开发者选项（隐藏入口）
        b.tvVersion.text = "密聊 v" + (try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) { "?" })
        b.tvVersion.setOnLongClickListener {
            startActivity(android.content.Intent(this, DevActivity::class.java))
            true
        }
        // 切换账号：清除登录态回登录页
        b.btnSecurityCode.setOnClickListener { showSecurityCode() }
        b.btnSwitchAccount.setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("切换账号")
                .setMessage("退出当前账号并返回登录页？聊天记录仍在服务器上不会丢失。")
                .setPositiveButton("退出登录") { _, _ ->
                    getSharedPreferences("auth", MODE_PRIVATE).edit().remove("token").remove("uid").apply()
                    ImClient.setToken("")
                    ThemeHelper.setCurrent(this, "default")
                    val i = android.content.Intent(this, AuthActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    startActivity(i)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /** 视频自动清理时长：1/5/12/24 小时或永久保留 */
    /** 端到端加密安全码：本机密钥指纹的可视化 */
    private fun showSecurityCode() {
        val code = CryptoHelper.securityCode(this)
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        box.addView(android.widget.TextView(this).apply {
            text = "🔐"
            textSize = 40f
            gravity = android.view.Gravity.CENTER
        })
        box.addView(android.widget.TextView(this).apply {
            text = code
            textSize = 24f
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.accent))
            letterSpacing = 0.12f
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            setTextIsSelectable(true)
        })
        box.addView(android.widget.TextView(this).apply {
            text = "这是你的端到端加密安全码，由手机本地密钥计算得出。\n\n" +
                "· 密钥只生成并保存在这台手机上，永不联网上传\n" +
                "· 匿名内容在本地加密后才发送，服务器只存密文\n" +
                "· 换手机或清除数据后安全码会变化，旧匿名内容将无法再认领\n\n" +
                "安全码相同 = 你的密钥未变；请截图保存。"
            textSize = 12.5f
            setTextColor(getColor(R.color.text_secondary))
            setLineSpacing(0f, 1.35f)
            setPadding(0, dp(4), 0, dp(4))
        })
        android.app.AlertDialog.Builder(this)
            .setTitle("我的安全码")
            .setView(box)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun loadVideoTtl() {
        appScope.launch {
            ImClient.get("/api/config").collect { r ->
                r.fold(onSuccess = { d ->
                    val h = d.get("video_ttl_hours")?.asInt ?: 24
                    runOnUiThread { b.tvVideoTtl.text = ttlText(h) }
                }, onFailure = {})
            }
        }
    }

    // ---- 阅后即焚（私聊/群聊，按分钟） ----
    private val burnMinutes = intArrayOf(0, 1, 5, 60, 180, 360, 720, 1440)
    private fun burnText(m: Int): String = when (m) {
        0 -> "关闭"; 1 -> "1 分钟"; 5 -> "5 分钟"; 60 -> "1 小时"
        180 -> "3 小时"; 360 -> "6 小时"; 720 -> "12 小时"; 1440 -> "24 小时"
        else -> "$m 分钟"
    }

    private fun loadBurnConfig() {
        appScope.launch {
            ImClient.get("/api/config").collect { r ->
                r.fold(onSuccess = { d ->
                    val dm = d.get("burn_dm_minutes")?.asInt ?: 0
                    val gp = d.get("burn_group_minutes")?.asInt ?: 0
                    runOnUiThread {
                        b.tvBurnDm.text = burnText(dm)
                        b.tvBurnGroup.text = burnText(gp)
                    }
                }, onFailure = {})
            }
        }
    }

    private fun burnDialog(kind: String) {
        val labels = burnMinutes.map { "🔥 " + burnText(it) + (if (it == 0) "（不自动删除）" else "后焚毁") }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(if (kind == "dm") "💬 私聊阅后即焚" else "👥 群聊阅后即焚")
            .setItems(labels) { _, which ->
                val m = burnMinutes[which]
                appScope.launch {
                    ImClient.post("/api/config/burn", mapOf("kind" to kind, "minutes" to m)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                if (kind == "dm") b.tvBurnDm.text = burnText(m) else b.tvBurnGroup.text = burnText(m)
                                Toast.makeText(this@SettingsActivity, "已设为${burnText(m)}后焚毁", Toast.LENGTH_SHORT).show()
                            } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@SettingsActivity, e.message, Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun ttlText(h: Int): String = when (h) {
        0 -> "永久保留"
        1 -> "1 小时"
        5 -> "5 小时"
        12 -> "12 小时"
        24 -> "24 小时"
        168 -> "7 天"
        else -> "$h 小时"
    }

    private fun videoTtlDialog() {
        val labels = arrayOf("1 小时后自动删除", "5 小时后自动删除", "12 小时后自动删除", "24 小时后自动删除", "7 天后自动删除", "永久保留（不自动删）")
        val hours = intArrayOf(1, 5, 12, 24, 168, 0)
        android.app.AlertDialog.Builder(this)
            .setTitle("🎬 视频自动清理时长")
            .setItems(labels) { _, which ->
                val h = hours[which]
                appScope.launch {
                    ImClient.post("/api/config/video_ttl", mapOf("hours" to h)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                b.tvVideoTtl.text = ttlText(h)
                                Toast.makeText(this@SettingsActivity, "已设为${ttlText(h)}后自动删除", Toast.LENGTH_SHORT).show()
                            } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@SettingsActivity, e.message, Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }.show()
    }

    private fun changePwdDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 32, 64, 0)
        }
        val etOld = android.widget.EditText(this).apply {
            hint = "当前密码"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val etNew = android.widget.EditText(this).apply {
            hint = "新密码（至少 6 位）"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        box.addView(etOld)
        box.addView(etNew, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 24 })
        AlertDialog.Builder(this)
            .setTitle("修改密码")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认修改", android.content.DialogInterface.OnClickListener { _, _ ->
                val old = etOld.text.toString()
                val new = etNew.text.toString()
                appScope.launch {
                    val r = ImClient.post("/api/password", mapOf("old" to old, "new" to new))
                    runOnUiThread {
                        r.fold(
                            onSuccess = { Toast.makeText(this@SettingsActivity, "密码已修改 ✅", Toast.LENGTH_SHORT).show() },
                            onFailure = { e -> Toast.makeText(this@SettingsActivity, e.message, Toast.LENGTH_LONG).show() }
                        )
                    }
                }
            })
            .show()
    }

    private fun updateTempLabel(p: Int) {
        b.tvTempLabel.text = getString(R.string.temperature) + "  " + String.format("%.1f", p / 20.0)
    }

    private fun current(): ModelConfig = ModelConfig(
        baseUrl = b.etBase.text.toString().trim(),
        apiKey = b.etKey.text.toString().trim(),
        model = b.etModel.text.toString().trim(),
        systemPrompt = b.etPrompt.text.toString().trim(),
        temperature = b.seekTemp.progress / 20.0
    )

    private fun save() {
        val c = current()
        if (c.apiKey.isBlank()) {
            Toast.makeText(this@SettingsActivity, "请填 API 密钥", Toast.LENGTH_SHORT).show()
            return
        }
        Store.saveConfig(this, c)
        b.tvStatus.text = getString(R.string.saved)
        Toast.makeText(this@SettingsActivity, R.string.saved, Toast.LENGTH_SHORT).show()
    }

    private fun test() {
        val c = current()
        if (c.apiKey.isBlank()) {
            Toast.makeText(this@SettingsActivity, "请填 API 密钥", Toast.LENGTH_SHORT).show()
            return
        }
        b.btnTest.isEnabled = false
        b.tvStatus.text = getString(R.string.testing)
        appScope.launch {
            ApiClient.test(c) { result ->
                runOnUiThread {
                    b.btnTest.isEnabled = true
                    result.fold(
                        onSuccess = { reply ->
                            b.tvStatus.text = getString(R.string.test_ok) + "：" + reply.take(40)
                        },
                        onFailure = { e ->
                            b.tvStatus.text = getString(R.string.test_fail) + "：" + (e.message?.take(80) ?: "")
                        }
                    )
                }
            }
        }
    }
    // ---- 🛡️ 审核员模块 ----
    private fun loadModUsers() {
        b.modListBox.removeAllViews()
        appScope.launch {
            ImClient.get("/api/mod/users").collect { r ->
                r.fold(onSuccess = { d ->
                    runOnUiThread {
                        b.modListBox.removeAllViews()
                        val arr = d.getAsJsonArray("items") ?: return@runOnUiThread
                        for (el in arr) {
                            val o = el.asJsonObject
                            val uid = o.get("uid").asInt
                            val nick = o.get("nickname").asString
                            val isMod = o.get("moderator")?.asBoolean == true
                            val now = System.currentTimeMillis() / 1000
                            val banLeft = o.get("banned_until")?.asLong ?: 0L
                            val muteLeft = o.get("muted_until")?.asLong ?: 0L
                            val state = buildString {
                                if (banLeft > now) append(" ⛔封禁至 ${java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(banLeft * 1000))}")
                                if (muteLeft > now) append(" 🤐禁言至 ${java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(muteLeft * 1000))}")
                            }
                            val title = android.widget.TextView(this@SettingsActivity).apply {
                                text = "${if (isMod) "🛡️ " else ""}$nick（$uid）$state"
                                textSize = 13f
                                setTextColor(getColor(R.color.text_secondary))
                                setPadding(0, 12, 0, 4)
                            }
                            val ops = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.HORIZONTAL }
                            fun chip(label: String, fn: () -> Unit) = android.widget.TextView(this@SettingsActivity).apply {
                                text = label; textSize = 12f; setTextColor(getColor(R.color.accent))
                                setPadding(0, 4, 28, 4); setOnClickListener { fn() }
                            }
                            ops.addView(chip("🤐 禁言") { modDuration(uid, "mute") })
                            ops.addView(chip("⛔ 封禁") { modDuration(uid, "ban") })
                            ops.addView(chip("✅ 解除") { modAct(uid, "unmute", 0) })
                            b.modListBox.addView(title)
                            b.modListBox.addView(ops)
                        }
                    }
                }, onFailure = {})
            }
        }
    }

    private fun modDuration(uid: Int, action: String) {
        val opts = arrayOf("1 小时", "24 小时", "7 天", "30 天")
        val hours = intArrayOf(1, 24, 168, 720)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(if (action == "mute") "🤐 禁言时长" else "⛔ 封禁时长")
            .setItems(opts) { _, which -> modAct(uid, action, hours[which]) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun modAct(uid: Int, action: String, hours: Int) {
        appScope.launch {
            ImClient.post("/api/mod/act", mapOf("uid" to uid, "action" to action, "hours" to hours)).collect { r ->
                r.fold(
                    onSuccess = {
                        runOnUiThread {
                            Toast.makeText(this@SettingsActivity,
                                if (action == "unmute") "已解除限制" else "已${if (action == "mute") "禁言" else "封禁"} $hours 小时",
                                Toast.LENGTH_SHORT).show()
                            loadModUsers()
                        }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@SettingsActivity, e.message ?: "操作失败", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    // ---- 外观模式 ----
    private fun themeModeLabel(mode: Int) = when (mode) {
        ThemeHelper.MODE_LIGHT -> "浅色模式"
        ThemeHelper.MODE_DARK -> "深色模式"
        else -> "跟随系统"
    }

    private fun renderThemeMode() {
        b.tvThemeMode.text = themeModeLabel(ThemeHelper.getThemeMode(this))
    }

    private fun themeModeDialog() {
        val cur = ThemeHelper.getThemeMode(this)
        val labels = arrayOf("🌞 浅色模式", "🌙 深色模式", "⚙️ 跟随系统")
        android.app.AlertDialog.Builder(this)
            .setTitle("外观模式")
            .setSingleChoiceItems(labels, cur) { dlg, which ->
                ThemeHelper.setThemeMode(this, which)
                renderThemeMode()
                dlg.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadHideState() {
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        // 隐身/状态切换已移至主页左上角入口
                        if (d.get("moderator")?.takeIf { !it.isJsonNull }?.asBoolean == true) {
                            runOnUiThread { b.modBox.visibility = android.view.View.VISIBLE; loadModUsers() }
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }
}
