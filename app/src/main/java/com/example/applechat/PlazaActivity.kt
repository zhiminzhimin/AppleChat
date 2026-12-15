package com.example.applechat

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.applechat.databinding.ActivityPlazaBinding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 广场：类贴吧，全员可见，无需加好友即可发帖留言 */
class PlazaActivity : AppCompatActivity() {

    private lateinit var b: ActivityPlazaBinding
    private lateinit var adapter: PlazaAdapter
    private val items = mutableListOf<Post>()
    private var myUid = 0
    private var iMod = false
    private var composeImage = ""

    data class Post(
        val id: Int, val uid: Int, val nick: String, val avatar: String,
        val content: String, val image: String, val video: String, val fileAtt: String,
        val location: String = "",
        val ts: Long,
        val likes: Int, val liked: Boolean,
        val mod: Boolean, val mine: Boolean, val anonymous: Boolean,
        val pinned: Boolean,
        val category: String,
        val sealed: String = "",
        val comments: List<Cmt>
    )
    data class Cmt(val id: Int, val uid: Int, val nick: String, val content: String, val sealed: String = "")

    private val imgPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadImage(it) }
    }
    private val vidPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadVideo(it) }
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadFile(it) }
    }
    private val plazaLocationPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            composeLocation = res.data?.getStringExtra(LocationActivity.EXTRA_LOC) ?: ""
            tvComposeLocation?.text = if (composeLocation.isNotBlank()) "📍 已添加位置" else "📍 位置"
        }
    }
    private var composeVideo = ""
    private var composeFile = ""   // "path|文件名"
    private var composeLocation = ""
    private var tvComposeLocation: TextView? = null
    

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPlazaBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnCompose.setOnClickListener { composeDialog() }
        b.btnSign.setOnClickListener { doCheckin() }
        adapter = PlazaAdapter(items, ::myUid,
            onComment = { p -> commentDialog(p) },
            onDelete = { p -> deletePost(p) },
            onDeleteComment = { p, c -> deleteComment(p, c) },
            onPlay = { path -> playVideo(this, path) },
            onLike = { p -> toggleLike(p) },
            onProfile = { uid -> startActivity(android.content.Intent(this, UserProfileActivity::class.java).putExtra("uid", uid)) },
            onModerate = { p -> moderateDialog(p) },
            onOpenFile = { att -> openFile(this, att) },
            onFavorite = { p -> favoritePlaza(p) },
            isMod = { iMod })
        b.rvPlaza.layoutManager = LinearLayoutManager(this)
        b.rvPlaza.adapter = adapter
        setCategory("")
        b.tabAll.setOnClickListener { setCategory("") }
        b.tabGame.setOnClickListener { setCategory("game") }
        b.tabSocial.setOnClickListener { setCategory("social") }
        b.tabLove.setOnClickListener { setCategory("love") }
        load()
    }

    /** 切换广场分区 */
    private fun setCategory(cat: String) {
        category = cat
        val sel = getColor(R.color.accent)
        val norm = getColor(R.color.text_secondary)
        // 选中项：胶囊底 + 高亮色；未选中：透明底
        fun style(tab: android.widget.TextView, on: Boolean) {
            tab.setTextColor(if (on) sel else norm)
            tab.setBackgroundResource(if (on) R.drawable.bg_tab_selected else R.drawable.bg_tab_normal)
            tab.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        style(b.tabAll, cat.isBlank())
        style(b.tabGame, cat == "game")
        style(b.tabSocial, cat == "social")
        style(b.tabLove, cat == "love")
        load()
    }

    override fun onResume() { super.onResume(); load(); loadSignStatus() }

    private var category = ""      // ""=全部  game=游戏区  social=社交区

    /** 刷新签到状态：今日已签则按钮置灰显示「已签到」 */
    private fun loadSignStatus() {
        appScope.launch {
            ImClient.get("/api/checkin/status").collect { r ->
                r.fold(onSuccess = { d ->
                    val signed = d.get("signed")?.asBoolean ?: false
                    runOnUiThread {
                        b.btnSign.isEnabled = !signed
                        b.btnSign.alpha = if (signed) 0.5f else 1f
                        b.btnSign.text = if (signed) "已签到" else "签到"
                        b.tvSignInfo.text = if (signed) "✅ 今日已签到 · 明天再来领 +10 稚币"
                                            else "📅 每日签到领 +10 稚币，攒够 100 可申请建吧"
                    }
                }, onFailure = {})
            }
        }
    }

    /** 执行签到：成功后立即刷新状态并提示 */
    private fun doCheckin() {
        b.btnSign.isEnabled = false
        appScope.launch {
            ImClient.post("/api/checkin", emptyMap()).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val msg = d.get("message")?.asString ?: "签到成功"
                        val bal = d.get("balance")?.asInt
                        runOnUiThread {
                            Toast.makeText(this@PlazaActivity,
                                msg + if (bal != null) " · 余额 $bal 稚币" else "", Toast.LENGTH_LONG).show()
                        }
                        loadSignStatus()
                    },
                    onFailure = { e -> runOnUiThread {
                        Toast.makeText(this@PlazaActivity, e.message ?: "签到失败", Toast.LENGTH_SHORT).show()
                        loadSignStatus()
                    } }
                )
            }
        }
    }

    private fun load() {
        appScope.launch {
            val url = if (category.isBlank()) "/api/plaza" else "/api/plaza?category=$category"
            ImClient.get(url).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        myUid = d.get("my_uid")?.asInt ?: 0
                        iMod = d.get("i_mod")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                        val list = mutableListOf<Post>()
                        d.getAsJsonArray("items")?.forEach { el ->
                            val o = el.asJsonObject
                            val cmts = o.getAsJsonArray("comments")?.map { c ->
                                val co = c.asJsonObject
                                Cmt(co.get("id")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                    co.get("uid")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                    co.get("nick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                    co.get("content").asString,
                                    co.get("sealed")?.takeIf { !it.isJsonNull }?.asString ?: "")
                            } ?: emptyList()
                            list.add(Post(
                                o.get("id").asInt, o.get("uid").asInt,
                                o.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("content")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("image")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("video")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("file")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("location")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("created_at").asLong,
                                o.get("likes")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                o.get("liked")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                                o.get("mod")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                                o.get("mine")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                                o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                o.get("pinned")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                o.get("category")?.takeIf { !it.isJsonNull }?.asString ?: "social",
                                o.get("sealed")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                cmts))
                        }
                        runOnUiThread {
                            items.clear(); items.addAll(list)
                            // E2E 匿名帖：服务端不下发真实身份，本人用本地密钥解 sealed 认领
                            items.forEachIndexed { idx, p ->
                                if (p.anonymous && p.sealed.isNotBlank() &&
                                    CryptoHelper.isMine(this@PlazaActivity, p.sealed, myUid)) {
                                    items[idx] = p.copy(mine = true)
                                }
                            }
                            adapter.notifyDataSetChanged()
                            b.tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                            b.rvPlaza.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { Toast.makeText(this@PlazaActivity, e.message, Toast.LENGTH_SHORT).show() }
                    }
                )
            }
        }
    }

    /** 收藏广场帖子 */
    private fun favoritePlaza(p: Post) {
        val extra = org.json.JSONObject().apply {
            put("nick", if (p.anonymous) anonName(p.id) else p.nick); put("avatar", if (p.anonymous) "" else p.avatar)
        }.toString()
        appScope.launch {
            ImClient.post("/api/favorite/add", mapOf(
                "kind" to "plaza", "ref_id" to p.id.toString(),
                "content" to p.content, "extra" to extra)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread { Toast.makeText(this@PlazaActivity, "已收藏 ⭐", Toast.LENGTH_SHORT).show() } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, "收藏失败：${e.message}", Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    private fun composeDialog() {
        composeImage = ""; composeVideo = ""; composeFile = ""; composeLocation = ""
        val et = EditText(this).apply { hint = "在广场说点什么…（全员可见）"; minLines = 3 }
        // 附件选择：图片 / 视频 / 文件 三个独立按钮（修复点错"视频"文字却打开图片选择器的 bug）
        val optRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun opt(label: String, fn: () -> Unit) = TextView(this@PlazaActivity).apply {
            text = label; setTextColor(getColor(R.color.accent)); textSize = 13f
            setPadding(0, 16, 40, 0); setOnClickListener { fn() }
        }
        optRow.addView(opt("📷 图片") { imgPicker.launch("image/*") })
        optRow.addView(opt("🎬 视频") { vidPicker.launch("video/*") })
        optRow.addView(opt("📎 文件") { filePicker.launch("*/*") })
        tvComposeLocation = opt("📍 位置") { plazaLocationPicker.launch(android.content.Intent(this, LocationActivity::class.java)) }
        optRow.addView(tvComposeLocation)
        val anon = android.widget.CheckBox(this).apply { text = "🫥 匿名发布（显示为「匿名+随机数字」）"; textSize = 13f; setPadding(0, 16, 0, 0) }
        // 分区选择：🎮 游戏区 / 💬 社交区 / 💕 恋爱区
        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val rbGame = android.widget.RadioButton(this).apply { text = "🎮 游戏区"; textSize = 13f; isChecked = false }
        val rbSocial = android.widget.RadioButton(this).apply { text = "💬 社交区"; textSize = 13f; isChecked = true }
        val rbLove = android.widget.RadioButton(this).apply { text = "💕 恋爱区"; textSize = 13f; isChecked = false }
        catRow.addView(rbGame); catRow.addView(rbSocial); catRow.addView(rbLove)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 32, 64, 0)
            addView(et); addView(optRow); addView(catRow); addView(anon)
        }
        AlertDialog.Builder(this)
            .setTitle("发帖到广场")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发布") { _, _ ->
                val content = et.text.toString().trim()
                if (content.isBlank() && composeImage.isBlank() && composeVideo.isBlank() && composeFile.isBlank()) {
                    Toast.makeText(this, "写点什么，或加图/视频", Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                appScope.launch {
                    val body = HashMap<String, Any?>()
                    body["content"] = content
                    body["image"] = composeImage
                    body["video"] = composeVideo
                    body["file"] = composeFile
                    body["location"] = composeLocation
                    body["anonymous"] = if (anon.isChecked) 1 else 0
                    body["category"] = if (rbGame.isChecked) "game" else if (rbLove.isChecked) "love" else "social"
                    if (anon.isChecked) {
                        // E2E 匿名：真实身份本地加密上传，服务端不可解、不可关联
                        val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                        val myId = getSharedPreferences("auth", MODE_PRIVATE).getInt("uid", 0)
                        body["sealed"] = CryptoHelper.seal(this@PlazaActivity, CryptoHelper.identityPayload(myId, nick))
                    }
                    ImClient.post("/api/plaza/add", body).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { load(); Toast.makeText(this@PlazaActivity, "已发布 🏛️", Toast.LENGTH_SHORT).show() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, "发布失败：${e.message}", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun uploadImage(uri: Uri) {
        Toast.makeText(this, "上传配图中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadImageAuto(this@PlazaActivity, uri)
            r.fold(
                onSuccess = { path -> composeImage = path
                    runOnUiThread {
                        Toast.makeText(this@PlazaActivity, "配图已就绪，点「发布」完成", Toast.LENGTH_SHORT).show()
                        MediaHelper.showPreview(this@PlazaActivity, path, false)
                    } },
                onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() } }
            )
        }
    }

    private fun uploadVideo(uri: Uri) {
        Toast.makeText(this, "上传视频中…（大文件稍慢，请勿关闭页面）", Toast.LENGTH_LONG).show()
        appScope.launch {
            val r: Result<String> = try {
                val size = querySize(uri)
                if (size in 1..(40 * 1024 * 1024)) {
                    MediaHelper.uploadAuto(this@PlazaActivity, uri, "video/*")
                } else {
                    MediaHelper.uploadLarge(this@PlazaActivity, uri).first().map { (path, _) -> path }
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
            r.fold(
                onSuccess = { path -> composeVideo = path
                    runOnUiThread {
                        Toast.makeText(this@PlazaActivity, "视频已就绪，点「发布」完成", Toast.LENGTH_SHORT).show()
                        MediaHelper.showPreview(this@PlazaActivity, path, true)
                    } },
                onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() } }
            )
        }
    }

    private suspend fun querySize(uri: Uri): Long {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            this@PlazaActivity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }
    }

    private fun uploadFile(uri: Uri) {
        Toast.makeText(this, "上传文件中…（最大 500MB，请勿关闭页面）", Toast.LENGTH_LONG).show()
        appScope.launch {
            try {
                val name = queryName(uri)
                val size = querySize(uri)
                val r: Result<String> = if (size in 1..(48 * 1024 * 1024)) {
                    MediaHelper.uploadAuto(this@PlazaActivity, uri, "*/*")
                } else {
                    MediaHelper.uploadLarge(this@PlazaActivity, uri).first().map { (path, _) -> path }
                }
                r.fold(
                    onSuccess = { path ->
                        composeFile = "$path|$name"
                        runOnUiThread { Toast.makeText(this@PlazaActivity, "文件已就绪：$name", Toast.LENGTH_SHORT).show() }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() } }
                )
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@PlazaActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private suspend fun queryName(uri: Uri): String {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            this@PlazaActivity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else "文件"
            } ?: "文件"
        }
    }

    /** 下载并用系统应用打开文件 */
    private fun openFile(ctx: android.content.Context, att: String) {
        val path = att.substringBefore('|')
        appScope.launch {
            val r = MediaHelper.download(ctx, path)
            r.fold(
                onSuccess = { f ->
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                    val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(uri, ctx.contentResolver.getType(uri) ?: "application/octet-stream")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(i) } catch (e: Exception) {
                        Toast.makeText(ctx, "没有可以打开此文件的应用", Toast.LENGTH_SHORT).show()
                    }
                },
                onFailure = { e -> runOnUiThread { Toast.makeText(ctx, "下载失败：${e.message}", Toast.LENGTH_SHORT).show() } }
            )
        }
    }

    private fun playVideo(ctx: android.content.Context, path: String) {
        MediaHelper.playInPage(ctx, path)
    }

    /** 匿名帖/匿名评论的稳定化名（与服务端公式一致，同一帖子任何入口都显示同一个匿名名） */
    private fun anonName(id: Int): String = "匿名%d".format(1000 + (id * 7919) % 9000)

    private fun commentDialog(p: Post) {
        val et = EditText(this).apply { hint = "友善留言…"; maxLines = 3 }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 0, 48, 0) }
        box.addView(et)
        val cbAnon = android.widget.CheckBox(this).apply {
            text = "🕶 匿名留言（不显示我的昵称）"
            textSize = 13f
            setPadding(0, 12, 0, 0)
        }
        box.addView(cbAnon)
        AlertDialog.Builder(this)
            // 匿名帖绝不能暴露真实昵称：统一用与列表一致的匿名化名
            .setTitle("留言 @${if (p.anonymous) anonName(p.id) else p.nick}")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isEmpty()) return@setPositiveButton
                val anon = if (cbAnon.isChecked) 1 else 0
                appScope.launch {
                    val body = HashMap<String, Any?>()
                    body["id"] = p.id; body["content"] = t; body["anonymous"] = anon
                    if (anon == 1) {
                        // E2E 匿名评论：真实身份本地加密上传
                        val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                        val myId = getSharedPreferences("auth", MODE_PRIVATE).getInt("uid", 0)
                        body["sealed"] = CryptoHelper.seal(this@PlazaActivity, CryptoHelper.identityPayload(myId, nick))
                    }
                    ImClient.post("/api/plaza/comment", body).collect { _ -> load() }
                }
            }
            .show()
    }

    /** 审核员操作菜单：禁言 / 封禁 发帖人（可选时长） */
    private fun moderateDialog(p: Post) {
        // 置顶/取消置顶放在最前，方便审核员第一时间处理
        val pinLabel = if (p.pinned) "📌 取消置顶" else "📌 置顶此帖"
        val opts = arrayOf(pinLabel, "🤐 禁言 1 小时", "🤐 禁言 24 小时", "🤐 禁言 7 天",
            "⛔ 封禁 24 小时", "⛔ 封禁 7 天", "⛔ 封禁 30 天", "✅ 解除禁言/封禁")
        val acts = arrayOf(Pair("mute", 1), Pair("mute", 24), Pair("mute", 168),
            Pair("ban", 24), Pair("ban", 168), Pair("ban", 720), Pair("unmute", 0))
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("审核操作 · ${if (p.anonymous) anonName(p.id) else p.nick}")
            .setItems(opts) { _, which ->
                if (which == 0) { togglePin(p); return@setItems }
                val (action, hours) = acts[which - 1]
                appScope.launch {
                    ImClient.post("/api/mod/act", mapOf(
                        "uid" to p.uid, "action" to action, "hours" to hours)).collect { r ->
                        r.fold(
                            onSuccess = {
                                runOnUiThread {
                                    Toast.makeText(this@PlazaActivity,
                                        if (hours > 0) "已${if (action == "mute") "禁言" else "封禁"} ${if (p.anonymous) anonName(p.id) else p.nick} $hours 小时"
                                        else "已解除限制", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, e.message ?: "操作失败", Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 审核员置顶/取消置顶 */
    private fun togglePin(p: Post) {
        appScope.launch {
            val want = if (p.pinned) 0 else 1
            ImClient.post("/api/plaza/pin", mapOf("id" to p.id, "pinned" to want)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread {
                        Toast.makeText(this@PlazaActivity,
                            if (want == 1) "已置顶该帖" else "已取消置顶", Toast.LENGTH_SHORT).show()
                        load()
                    } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, e.message ?: "操作失败", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun toggleLike(p: Post) {
        appScope.launch {
            ImClient.post("/api/plaza/like", mapOf("id" to p.id)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val idx = items.indexOfFirst { it.id == p.id }
                        if (idx >= 0) {
                            items[idx] = p.copy(
                                likes = d.get("likes")?.asInt ?: p.likes,
                                liked = d.get("liked")?.asBoolean ?: !p.liked)
                            runOnUiThread { adapter.notifyItemChanged(idx) }
                        }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun deletePost(p: Post) {
        AlertDialog.Builder(this).setTitle("删除帖子")
            .setMessage("删除这条帖子？留言也会一起删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/plaza/del", mapOf("id" to p.id)).collect { _ -> load() }
                }
            }.show()
    }

    /** 删除评论：本人 / 楼主 / 审核员（权限由服务端判定） */
    private fun deleteComment(p: Post, c: Cmt) {
        AlertDialog.Builder(this).setTitle("删除留言")
            .setMessage("删除「${c.nick}」的这条留言？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/plaza/del_comment", mapOf("id" to c.id)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@PlazaActivity, "留言已删除", Toast.LENGTH_SHORT).show(); load() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@PlazaActivity, e.message ?: "删除失败", Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }.show()
    }

    class PlazaAdapter(
        private val items: List<Post>,
        private val myUid: () -> Int,
        val onComment: (Post) -> Unit,
        val onDelete: (Post) -> Unit,
        val onDeleteComment: (Post, Cmt) -> Unit = { _, _ -> },
        val onPlay: (String) -> Unit = {},
        val onLike: (Post) -> Unit = {},
        val onProfile: (Int) -> Unit = {},
        val onModerate: (Post) -> Unit = {},
        val onOpenFile: (String) -> Unit = {},
        val onFavorite: (Post) -> Unit = {},
        val isMod: () -> Boolean = { false }
    ) : RecyclerView.Adapter<PlazaAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvAvatar: TextView = v.findViewById(R.id.tvAvatar)
            val ivAvatar: android.widget.ImageView = v.findViewById(R.id.ivAvatar)
            val tvNick: TextView = v.findViewById(R.id.tvNick)
            val tvTime: TextView = v.findViewById(R.id.tvTime)
            val tvContent: TextView = v.findViewById(R.id.tvContent)
            val ivImage: android.widget.ImageView = v.findViewById(R.id.ivImage)
            val ivPlay: TextView = v.findViewById(R.id.ivPlay)
            val tvLike: TextView = v.findViewById(R.id.tvLike)
            val tvFile: TextView = v.findViewById(R.id.tvFile)
            val commentsBox: LinearLayout = v.findViewById(R.id.commentsBox)
            val btnComment: TextView = v.findViewById(R.id.btnComment)
            val btnDel: TextView = v.findViewById(R.id.btnDel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_plaza, parent, false))

        override fun onBindViewHolder(h: VH, pos: Int) {
            val p = items[pos]
            val ctx = h.itemView.context
            if (p.anonymous) {
                // 匿名帖：无论服务端返回什么头像/昵称，一律渲染随机匿名身份（与服务端同算法，全员一致）
                h.ivAvatar.visibility = View.GONE
                h.ivAvatar.setImageBitmap(null)
                h.tvAvatar.visibility = View.VISIBLE
                val seed = AnonAvatar.seed(p.nick, p.id)
                h.tvAvatar.text = AnonAvatar.emoji(seed)
                h.tvAvatar.background.mutate().setTint(android.graphics.Color.parseColor(AnonAvatar.color(seed)))
                h.tvAvatar.setOnClickListener(null)
                h.ivAvatar.setOnClickListener(null)
            } else {
                h.tvAvatar.background.mutate().setTintList(null)   // 复用恢复：清掉匿名染色
                if (p.avatar.startsWith("/f/")) {
                    h.tvAvatar.visibility = View.GONE
                    h.ivAvatar.visibility = View.VISIBLE
                    val key = "pz:${p.avatar}"
                    h.ivAvatar.tag = key
                    MediaHelper.loadBitmap(p.avatar, 120) { bmp ->
                        if (h.ivAvatar.tag == key && bmp != null) h.ivAvatar.setImageBitmap(AvatarHelper.circle(bmp))
                    }
                } else {
                    h.ivAvatar.visibility = View.GONE
                    h.ivAvatar.setImageBitmap(null)
                    h.tvAvatar.visibility = View.VISIBLE
                    h.tvAvatar.text = p.avatar.ifBlank { "🐱" }
                }
                // 实名帖：点头像/昵称进入资料页（可加好友，默认非匿名）
                val click = if (p.uid > 0) android.view.View.OnClickListener { onProfile(p.uid) } else null
                h.ivAvatar.setOnClickListener(click)
                h.tvAvatar.setOnClickListener(click)
            }
            // 匿名帖昵称同样强制随机（不信任服务端字段）；审核员徽章在匿名帖下隐藏以防暴露身份
            val dispNick = if (p.anonymous) "匿名%d".format(1000 + (p.id * 7919) % 9000) else p.nick
            h.tvNick.text = (if (p.pinned) "📌 " else "") +
                (if (p.mod && !p.anonymous) "🛡️ $dispNick · 审核员" else dispNick)
            h.tvNick.setOnClickListener(
                if (!p.anonymous && p.uid > 0) android.view.View.OnClickListener { onProfile(p.uid) } else null)
            h.tvTime.text = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(p.ts * 1000))
            val locText = if (p.location.startsWith("loc:")) {
                val lp = p.location.removePrefix("loc:").split(",", limit = 4)
                "📍 ${lp.getOrNull(2) ?: "位置"} ${lp.getOrNull(3) ?: ""}".trim()
            } else ""
            h.tvContent.visibility = if (p.content.isBlank() && locText.isBlank()) View.GONE else View.VISIBLE
            h.tvContent.text = buildString {
                if (p.content.isNotBlank()) append(p.content)
                if (locText.isNotBlank()) { if (isNotEmpty()) append("\n"); append(locText) }
            }
            if (locText.isNotBlank()) {
                val lp = p.location.removePrefix("loc:").split(",", limit = 4)
                val la = lp.getOrNull(0)?.toDoubleOrNull() ?: 0.0
                val lo = lp.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                h.tvContent.setOnClickListener { openLocationMap(ctx, la, lo, lp.getOrNull(2) ?: "位置", lp.getOrNull(3) ?: "") }
            } else h.tvContent.setOnClickListener(null)
            if (p.video.startsWith("/f/")) {
                // 视频：缩略图 + 播放角标，点击播放
                h.ivImage.visibility = View.VISIBLE
                h.ivPlay.visibility = View.VISIBLE
                val key = "pv:${p.video}"
                h.ivImage.tag = key
                MediaHelper.loadVideoThumb(ctx, p.video) { bmp ->
                    if (h.ivImage.tag == key && bmp != null) h.ivImage.setImageBitmap(bmp)
                }
                h.ivImage.setOnClickListener { onPlay(p.video) }
                h.ivPlay.setOnClickListener { onPlay(p.video) }
            } else if (p.image.startsWith("/f/")) {
                h.ivImage.visibility = View.VISIBLE
                h.ivPlay.visibility = View.GONE
                val key = "pi:${p.image}"
                h.ivImage.tag = key
                MediaHelper.loadBitmap(p.image, 720) { bmp ->
                    if (h.ivImage.tag == key && bmp != null) h.ivImage.setImageBitmap(bmp)
                }
                h.ivImage.setOnClickListener { MediaHelper.showLargeImage(ctx, p.image) }
            } else {
                h.ivImage.visibility = View.GONE
                h.ivPlay.visibility = View.GONE
            }
            // 文件附件：点击下载打开
            if (p.fileAtt.isNotBlank()) {
                h.tvFile.visibility = View.VISIBLE
                h.tvFile.text = "📎 ${p.fileAtt.substringAfter('|')}（点击下载）"
                h.tvFile.setOnClickListener { onOpenFile(p.fileAtt) }
            } else h.tvFile.visibility = View.GONE
            // 点赞：已赞红色爱心，未赞灰色拇指
            h.tvLike.text = if (p.liked) "❤️ ${p.likes}" else if (p.likes > 0) "👍 ${p.likes}" else "👍 赞"
            h.tvLike.setOnClickListener { onLike(p) }
            h.commentsBox.removeAllViews()
            if (p.comments.isNotEmpty()) {
                h.commentsBox.visibility = View.VISIBLE
                p.comments.forEach { c ->
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                    val tv = TextView(ctx).apply {
                        text = "${c.nick.ifBlank { "用户" }}：${c.content}"
                        textSize = 12f
                        setTextColor(ctx.getColor(R.color.text_primary))
                        setPadding(0, 4, 0, 4)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    row.addView(tv)
                    // 删除权限：评论作者本人 / 楼主 / 审核员（匿名评论 uid 被抹零，本人靠 sealed 认领）
                    val canDel = isMod() || p.mine ||
                        (c.uid > 0 && c.uid == myUid()) ||
                        (c.sealed.isNotBlank() && CryptoHelper.isMine(ctx, c.sealed, myUid()))
                    if (canDel && c.id > 0) {
                        val del = TextView(ctx).apply {
                            text = "删除"
                            textSize = 12f
                            setTextColor(Color.parseColor("#E24B4A"))
                            setPadding(16, 4, 0, 4)
                            setOnClickListener { onDeleteComment(p, c) }
                        }
                        row.addView(del)
                    }
                    h.commentsBox.addView(row)
                }
            } else h.commentsBox.visibility = View.GONE
            h.btnComment.setOnClickListener { onComment(p) }
            // 自己的帖子或审核员都可以删除
            h.btnDel.visibility = if (p.mine || isMod()) View.VISIBLE else View.GONE
            h.btnDel.setOnClickListener { onDelete(p) }
            // 长按帖子：收藏（所有人）；审核员额外可禁言/封禁发帖人
            h.itemView.setOnLongClickListener {
                val opts = mutableListOf("⭐ 收藏这条帖子")
                if (isMod() && !p.mine) opts.add("🛡️ 管理发帖人")
                AlertDialog.Builder(ctx).setItems(opts.toTypedArray()) { _, w ->
                    if (w == 0) onFavorite(p) else onModerate(p)
                }.show()
                true
            }
        }

        override fun getItemCount() = items.size
    }
}
