package com.example.applechat

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityDevBinding
import kotlinx.coroutines.launch

class DevActivity : AppCompatActivity() {
    private lateinit var b: ActivityDevBinding
    private var devToken = ""
    private var apkUrl = ""

    private val apkPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadApk(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDevBinding.inflate(layoutInflater)
        setContentView(b.root)
        SwipeNav.attach(this)

        b.btnBack.setOnClickListener { finish() }
        b.btnUnlock.setOnClickListener { unlock() }
        b.btnBroadcast.setOnClickListener { pushBroadcast() }
        b.btnMintOne.setOnClickListener { mint(false) }
        b.btnMintAll.setOnClickListener { mint(true) }
        b.btnPickApk.setOnClickListener { apkPicker.launch("*/*") }
        b.btnRelease.setOnClickListener { release() }
        b.btnModSet.setOnClickListener { setMod(true) }
        b.btnModClear.setOnClickListener { setMod(false) }
        b.btnBarReview.setOnClickListener { showBarReview() }
    }

    /** 吧申请审核：列出待审的建吧申请，逐条通过/拒绝 */
    private fun showBarReview() {
        if (devToken.isEmpty()) {
            Toast.makeText(this, "先输入开发者口令解锁", Toast.LENGTH_SHORT).show(); return
        }
        val keep = ImClient.getToken()
        ImClient.setToken(devToken)
        appScope.launch {
            ImClient.post("/api/bar/dev_pending", emptyMap<String, Any?>()).collect { r ->
                ImClient.setToken(keep)
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items")
                        runOnUiThread {
                            if (arr == null || arr.size() == 0) {
                                Toast.makeText(this@DevActivity, "暂无待审的建吧申请", Toast.LENGTH_SHORT).show()
                                return@runOnUiThread
                            }
                            val rows = arr.map { it.asJsonObject }
                            val names = rows.map { o ->
                                "#${o.get("id").asInt} ${o.get("name").asString}（${o.get("owner_nick").asString}）"
                            }.toTypedArray()
                            AlertDialog.Builder(this@DevActivity)
                                .setTitle("待审建吧申请（${rows.size}）")
                                .setItems(names) { _, i ->
                                    val o = rows[i]
                                    confirmBarReview(o.get("id").asInt, o.get("name").asString)
                                }
                                .setNegativeButton("关闭", null)
                                .show()
                        }
                    },
                    onFailure = { e -> runOnUiThread { ImClient.setToken(keep); Toast.makeText(this@DevActivity, e.message ?: "加载失败", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun confirmBarReview(id: Int, name: String) {
        val opts = arrayOf("✅ 同意建吧", "❌ 拒绝")
        AlertDialog.Builder(this)
            .setTitle("「$name」#$id")
            .setItems(opts) { _, which ->
                val action = if (which == 0) "approve" else "reject"
                val keep = ImClient.getToken()
                ImClient.setToken(devToken)
                appScope.launch {
                    ImClient.post("/api/bar/dev_review", mapOf("id" to id, "action" to action)).collect { r ->
                        ImClient.setToken(keep)
                        r.fold(
                            onSuccess = { runOnUiThread {
                                Toast.makeText(this@DevActivity,
                                    if (action == "approve") "已同意「$name」建吧，申请者成为吧主" else "已拒绝「$name」",
                                    Toast.LENGTH_SHORT).show()
                            } },
                            onFailure = { e -> runOnUiThread { ImClient.setToken(keep); Toast.makeText(this@DevActivity, e.message ?: "操作失败", Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 设置/取消审核员 */
    private fun setMod(set: Boolean) {
        val uid = b.etModUid.text.toString().trim().toIntOrNull()
        if (uid == null || devToken.isEmpty()) {
            Toast.makeText(this, "先在上方输入开发者口令解锁，再填用户编号", Toast.LENGTH_SHORT).show()
            return
        }
        val keep = ImClient.getToken()
        ImClient.setToken(devToken)
        appScope.launch {
            ImClient.post("/api/dev/mod_set", mapOf("uid" to uid, "set" to set)).collect { r ->
                ImClient.setToken(keep)
                r.fold(
                    onSuccess = {
                        runOnUiThread {
                            Toast.makeText(this@DevActivity, "编号 $uid ${if (set) "已是审核员 🛡️" else "已取消审核员"}", Toast.LENGTH_SHORT).show()
                            loadMods()
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { ImClient.setToken(keep); Toast.makeText(this@DevActivity, e.message ?: "操作失败", Toast.LENGTH_SHORT).show() }
                    }
                )
            }
        }
    }

    /** 刷新审核员名单 */
    private fun loadMods() {
        appScope.launch {
            ImClient.get("/api/mods").collect { r ->
                r.fold(onSuccess = { d ->
                    val arr = d.getAsJsonArray("items")
                    val txt = if (arr == null || arr.size() == 0) "暂无审核员"
                    else arr.joinToString("、") { "${it.asJsonObject.get("nickname").asString}(${it.asJsonObject.get("uid").asInt})" }
                    runOnUiThread { b.tvModList.text = "当前审核员：$txt" }
                }, onFailure = {})
            }
        }
    }

    private fun unlock() {
        val pwd = b.etPwd.text.toString()
        b.tvGateStatus.text = "验证中…"
        appScope.launch {
            ImClient.post("/api/dev/login", mapOf("password" to pwd)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        devToken = d.get("token")?.asString ?: ""
                        val saved = ImClient.getToken()
                        ImClient.setToken(devToken)
                        b.gateBox.visibility = View.GONE
                        b.panelBox.visibility = View.VISIBLE
                        appScope.launch {
                            ImClient.post("/api/dev/users", emptyMap<String, Any?>()).collect { rr ->
                                rr.fold(
                                    onSuccess = { dd -> renderUsers(dd.getAsJsonArray("items")) },
                                    onFailure = { e -> Toast.makeText(this@DevActivity, e.message, Toast.LENGTH_SHORT).show() }
                                )
                                ImClient.setToken(saved)
                            }
                        }
                    },
                    onFailure = { e -> b.tvGateStatus.text = "密码不正确" }
                )
            }
        }
    }

    private fun loadUsers() {
        appScope.launch {
            ImClient.post("/api/dev/users", emptyMap<String, Any?>()).collect { r ->
                r.fold(
                    onSuccess = { d -> renderUsers(d.getAsJsonArray("items")) },
                    onFailure = { e -> Toast.makeText(this@DevActivity, e.message, Toast.LENGTH_SHORT).show() }
                )
            }
        }
    }

    private fun renderUsers(arr: com.google.gson.JsonArray?) {
        b.usersBox.removeAllViews()
        arr ?: return
        for (el in arr) {
            val o = el.asJsonObject
            val uid = o.get("uid").asInt
            val nick = o.get("nickname").asString
            val email = o.get("email").asString
            val row = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 10, 0, 10)
            }
            val info = TextView(this@DevActivity).apply {
                text = "$nick（$uid）\n  $email · 好友 ${o.get("friends")?.asInt ?: 0} · 群 ${o.get("groups")?.asInt ?: 0} · 消息 ${o.get("msgs")?.asInt ?: 0}"
                setTextAppearance(this@DevActivity, R.style.TextCaption)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val del = TextView(this@DevActivity).apply {
                text = "注销"
                setTextColor(getColor(R.color.red))
                textSize = 13f
                setPadding(16, 8, 4, 8)
                setOnClickListener { confirmDelete(uid, nick) }
            }
            row.addView(info); row.addView(del)
            b.usersBox.addView(row)
        }
    }

    private fun confirmDelete(uid: Int, nick: String) {
        AlertDialog.Builder(this)
            .setTitle("⚠️ 注销账号")
            .setMessage("确定注销「$nick」（$uid）？\n\n该用户的好友、群聊、消息、钱包等全部数据将被永久删除，不可恢复！")
            .setNegativeButton("取消", null)
            .setPositiveButton("永久注销") { _, _ ->
                val saved = ImClient.getToken()
                ImClient.setToken(devToken)
                appScope.launch {
                    ImClient.post("/api/dev/delete_user", mapOf("uid" to uid)).collect { r ->
                        r.fold(
                            onSuccess = {
                                runOnUiThread {
                                    Toast.makeText(this@DevActivity, "账号 $uid 已注销", Toast.LENGTH_SHORT).show()
                                    appScope.launch { loadUsers() }
                                }
                            },
                            onFailure = { e ->
                                runOnUiThread { Toast.makeText(this@DevActivity, "注销失败：${e.message}", Toast.LENGTH_LONG).show() }
                            }
                        )
                        ImClient.setToken(saved)
                    }
                }
            }
            .show()
    }

    /** 全员广播：推送到服务器，所有用户主页顶部可见 */
    private fun pushBroadcast() {
        if (devToken.isEmpty()) return
        val content = b.etBroadcast.text.toString().trim()
        if (content.isEmpty()) {
            Toast.makeText(this, "请输入广播内容", Toast.LENGTH_SHORT).show()
            return
        }
        val saved = ImClient.getToken()
        ImClient.setToken(devToken)
        b.btnBroadcast.isEnabled = false
        appScope.launch {
            ImClient.post("/api/dev/broadcast", mapOf("content" to content)).collect { r ->
                r.fold(
                    onSuccess = {
                        runOnUiThread {
                            b.btnBroadcast.isEnabled = true
                            b.etBroadcast.text.clear()
                            Toast.makeText(this@DevActivity, "📢 广播已推送给全体用户", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread {
                            b.btnBroadcast.isEnabled = true
                            Toast.makeText(this@DevActivity, "推送失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
                ImClient.setToken(saved)
            }
        }
    }

    /** 稚币发放 / 回收 */
    private fun mint(toAll: Boolean) {
        if (devToken.isEmpty()) return
        val amount = b.etMintAmount.text.toString().toIntOrNull()
        if (amount == null || amount == 0) {
            Toast.makeText(this, "请输入金额（回收填负数）", Toast.LENGTH_SHORT).show()
            return
        }
        val uid = if (toAll) 0 else (b.etMintUid.text.toString().toIntOrNull() ?: 0)
        if (!toAll && uid <= 0) {
            Toast.makeText(this, "请输入用户编号", Toast.LENGTH_SHORT).show()
            return
        }
        val saved = ImClient.getToken()
        ImClient.setToken(devToken)
        b.btnMintOne.isEnabled = false; b.btnMintAll.isEnabled = false
        appScope.launch {
            ImClient.post("/api/dev/wallet/mint", mapOf("uid" to uid, "amount" to amount)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            b.btnMintOne.isEnabled = true; b.btnMintAll.isEnabled = true
                            val msg = if (toAll) "已向全体用户发放 $amount 稚币"
                            else "用户 $uid 现有余额 ${d.get("balance")?.asInt ?: "?"} 稚币"
                            Toast.makeText(this@DevActivity, "💰 $msg", Toast.LENGTH_LONG).show()
                            b.etMintAmount.text.clear()
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread {
                            b.btnMintOne.isEnabled = true; b.btnMintAll.isEnabled = true
                            Toast.makeText(this@DevActivity, "发放失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
                ImClient.setToken(saved)
            }
        }
    }

    /** 上传 APK 安装包 */
    private fun uploadApk(uri: android.net.Uri) {
        b.tvApkStatus.text = "上传安装包中…"
        appScope.launch {
            val r = MediaHelper.uploadAuto(this@DevActivity, uri, "application/vnd.android.package-archive")
            runOnUiThread {
                r.fold(
                    onSuccess = { path ->
                        apkUrl = path
                        b.tvApkStatus.text = "✅ 安装包已上传，请填版本号后发布"
                        b.tvApkStatus.setTextColor(getColor(R.color.green))
                    },
                    onFailure = { e ->
                        b.tvApkStatus.text = "上传失败：${e.message}"
                        b.tvApkStatus.setTextColor(getColor(R.color.red))
                    }
                )
            }
        }
    }

    /** 发布新版本并提醒全员 */
    private fun release() {
        if (devToken.isEmpty()) return
        if (apkUrl.isEmpty()) { Toast.makeText(this, "请先选择并上传 APK 安装包", Toast.LENGTH_SHORT).show(); return }
        val vcode = b.etVerCode.text.toString().toIntOrNull() ?: 0
        val vname = b.etVerName.text.toString().trim()
        val note = b.etVerNote.text.toString().trim()
        if (vcode < 1) { Toast.makeText(this, "请填写版本号（数字）", Toast.LENGTH_SHORT).show(); return }
        val saved = ImClient.getToken()
        ImClient.setToken(devToken)
        b.btnRelease.isEnabled = false
        appScope.launch {
            ImClient.post("/api/dev/app_release", mapOf(
                "url" to apkUrl, "version_code" to vcode, "version_name" to vname, "note" to note
            )).collect { r ->
                r.fold(
                    onSuccess = {
                        runOnUiThread {
                            b.btnRelease.isEnabled = true
                            Toast.makeText(this@DevActivity, "📢 v$vname 已发布，全员将收到更新提醒", Toast.LENGTH_LONG).show()
                            apkUrl = ""
                            b.tvApkStatus.text = ""
                            b.etVerCode.text.clear(); b.etVerName.text.clear(); b.etVerNote.text.clear()
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread {
                            b.btnRelease.isEnabled = true
                            Toast.makeText(this@DevActivity, "发布失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
                ImClient.setToken(saved)
            }
        }
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
