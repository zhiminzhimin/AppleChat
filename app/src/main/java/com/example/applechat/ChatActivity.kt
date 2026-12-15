package com.example.applechat

import android.app.AlertDialog
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.applechat.databinding.ActivityChatBinding
import kotlinx.coroutines.launch

class ChatActivity : AppCompatActivity() {

    companion object {
        /** 当前打开的会话（主页轮询时跳过这个房间的通知） */
        var openRoom: String? = null
    }

    private lateinit var b: ActivityChatBinding
    private lateinit var adapter: MessageAdapter
    private val items = mutableListOf<Message>()
    private lateinit var room: String
    private var title = "对话"
    private var busy = false
    private var quoteOf: Message? = null      // 待引用的消息
    private var myUid = 0
    private var peerAvatar = ""   // 对方头像（表情或 /f/ 路径）
    private var anonMode = false  // 群聊匿名发言开关
    /** AI 专属对话窗口：本地存储、直连自填模型，不经服务器 */
    private var isAi = false

    private val imgPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { closePlusPanel(); editThenSendImage(it) }
    }
    private val vidPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { closePlusPanel(); uploadAndSend(it, "video:") }
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { closePlusPanel(); sendFile(it) }
    }
    private val stickerPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadSticker(it) }
    }
    private val locationPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val loc = res.data?.getStringExtra(LocationActivity.EXTRA_LOC) ?: ""
            if (loc.isNotBlank()) { closePlusPanel(); sendServerContent(loc) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityChatBinding.inflate(layoutInflater)
        setContentView(b.root)
        SwipeNav.attach(this)

        isAi = intent.getBooleanExtra("is_ai", false)
        room = intent.getStringExtra("room") ?: ""
        title = intent.getStringExtra("title") ?: "对话"
        if (!isAi && room.isEmpty()) { finish(); return }
        openRoom = if (isAi) "ai" else room

        applyWallpaper()

        b.tvChatTitle.text = title
        setupHeaderAvatar()
        adapter = MessageAdapter(items, { myUid }, if (isAi) "🤖" else title,
            { if (isAi) ProfileStore.aiAvatar(this@ChatActivity) else peerAvatar },
            { ProfileStore.myAvatar(this) },
            onRecall = { m -> recallMsg(m) },
            onQuote = { m -> startQuote(m) },
            rpGroup = room.startsWith("g:"),
            onRpClick = { rid, mine -> onGroupRp(rid, mine) },
            onProfileClick = { _ -> },   // 气泡头像不再响应：改为点顶部左上角头像进资料页
            peerUidProvider = { peerUid() },
            onFavorite = { m -> favoriteMessage(m) })
        b.rvMessages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        b.rvMessages.adapter = adapter

        b.btnBack.setOnClickListener { finish() }
        // 左上角头像 → 对方个人资料（私聊）；群聊 → 成员列表
        b.chatAvatarBox.setOnClickListener {
            if (isAi) {
                Toast.makeText(this, "这是 AI 小伙伴", Toast.LENGTH_SHORT).show()
            } else if (room.startsWith("g:")) {
                showGroupMembers()
            } else {
                val pid = peerUid()
                if (pid > 0) openUserProfile(pid)
                else Toast.makeText(this, "暂时无法获取对方资料", Toast.LENGTH_SHORT).show()
            }
        }
        // 恢复上次未发送的草稿
        restoreDraft()
        b.btnSend.setOnClickListener { send() }
        // ---- 微信式媒体交互 ----
        if (isAi) {
            // AI 窗口直连 OpenAI 接口，红包/媒体走另一套，这里先隐藏
            b.btnPlus.visibility = View.GONE
        }
        // 位置发送入口
        b.btnLocation.setOnClickListener {
            closePlusPanel()
            locationPicker.launch(android.content.Intent(this, LocationActivity::class.java))
        }
        b.btnPlus.setOnClickListener {
            // 无点击特效：直接切换面板，图标 ＋ / ✕ 提示状态
            val open = b.plusPanel.visibility != View.VISIBLE
            b.plusPanel.visibility = if (open) View.VISIBLE else View.GONE
            b.btnPlus.text = if (open) "✕" else "＋"
        }
        b.btnPhoto.setOnClickListener { imgPicker.launch(arrayOf("image/*")) }
        b.btnVideo.setOnClickListener { vidPicker.launch("video/*") }
        b.btnFile.setOnClickListener { filePicker.launch("*/*") }
        // 群聊才有匿名发言开关；点击切换，图标/文字变化提示状态
        if (room.startsWith("g:")) {
            b.btnAnon.setOnClickListener {
                anonMode = !anonMode
                b.tvAnonIcon.text = if (anonMode) "🎭" else "🫥"
                b.tvAnonLabel.text = if (anonMode) "匿名中" else "匿名"
                Toast.makeText(this, if (anonMode) "已开启匿名：接下来发的消息显示为「匿名+随机数字」" else "已关闭匿名", Toast.LENGTH_SHORT).show()
            }
        } else {
            b.btnAnon.visibility = View.GONE
        }
        b.btnRedPacket.setOnClickListener { closePlusPanel(); sendRedPacketDialog() }
        b.btnTransfer.setOnClickListener { closePlusPanel(); sendTransferDialog() }
        b.btnSticker.setOnClickListener { closePlusPanel(); stickerDialog() }
        // 色子：群聊/私聊都可玩（AI 窗口隐藏）
        if (!isAi) {
            b.btnDice.setOnClickListener { closePlusPanel(); rollDice() }
        } else b.btnDice.visibility = View.GONE
        // 输入栏常驻表情按钮：群聊/私聊都可直接打开表情包
        b.btnStickerQuick.setOnClickListener { stickerDialog() }
        b.btnAiUnlock.setOnClickListener { tryAiUnlock() }
        // 群聊右上角：查看所有成员（点成员可看资料）；私聊/AI 保留本地清空
        if (room.startsWith("g:")) {
            b.btnClear.text = "成员"
            b.btnClear.setOnClickListener { showGroupMembers() }
        } else {
            b.btnClear.setOnClickListener {
                AlertDialog.Builder(this).setTitle("清空对话")
                    .setMessage(
                        if (isAi) "清空本地 AI 对话记录，确定吗？"
                        else "只清空你本地看到的记录，不影响对方。确定吗？"
                    )
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        items.clear(); adapter.notifyDataSetChanged()
                        if (isAi) AiStore.clear(this)
                    }
                    .show()
            }
        }

        if (isAi) {
            // AI 窗口：先检查解锁状态，未解锁显示解锁门
            checkAiUnlock {
                if (aiUnlocked) {
                    items.clear()
                    AiStore.load(this).forEach { items.add(Message(id = it.ts.toString(), role = it.role, content = it.content, ts = it.ts)) }
                    adapter.notifyDataSetChanged()
                    scroll()
                    fetchStickers {}
                }
            }
            // 拉取 AI 头像（云端）
            appScope.launch {
                ImClient.get("/api/me").collect { r ->
                    r.fold(onSuccess = { d ->
                        d.get("ai_avatar")?.takeIf { !it.isJsonNull }?.asString?.let {
                            ProfileStore.setAiAvatar(this@ChatActivity, it)
                            runOnUiThread { if (adapter.itemCount > 0) adapter.notifyDataSetChanged() }
                        }
                    }, onFailure = {})
                }
            }
        } else {
            // 立即恢复 uid 与头像（登录时已存本地），/api/me 只做补充刷新
            myUid = getSharedPreferences("auth", MODE_PRIVATE).getInt("uid", 0)
            appScope.launch {
                ImClient.get("/api/me").collect { r ->
                    r.fold(onSuccess = { d ->
                        myUid = d.get("uid")?.asInt ?: 0
                        d.get("avatar")?.takeIf { !it.isJsonNull }?.asString?.let {
                            ProfileStore.setMyAvatar(this@ChatActivity, it)
                            runOnUiThread { if (adapter.itemCount > 0) adapter.notifyDataSetChanged() }
                        }
                    }, onFailure = {})
                }
                // 拉好友头像，找到对方
                ImClient.get("/api/friends").collect { r ->
                    r.fold(onSuccess = { d ->
                        val peer = peerUid()
                        d.getAsJsonArray("items")?.forEach { el ->
                            if (el.asJsonObject.get("uid").asInt == peer) {
                                peerAvatar = el.asJsonObject.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            }
                        }
                        runOnUiThread {
                            if (adapter.itemCount > 0) adapter.notifyDataSetChanged()
                            if (!room.startsWith("g:") && !isAi) renderHeaderAvatar(peerAvatar, title.take(1))
                        }
                    }, onFailure = {})
                }
                pull()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isAi && ::room.isInitialized && room.isNotEmpty()) {
            appScope.launch {
                pull()
                startMsgLoop()   // 首次拉完再启动实时轮询
            }
        }
    }

    override fun onPause() {
        super.onPause()
        msgHandler.removeCallbacksAndMessages(null)
        saveDraft()
    }

    // ---- 草稿：退出后保留未发送的文字 ----
    private fun draftKey() = "draft_" + (if (isAi) "ai" else room)

    private fun restoreDraft() {
        val t = getSharedPreferences("drafts", MODE_PRIVATE).getString(draftKey(), "") ?: ""
        if (t.isNotEmpty() && b.etInput.text.isNullOrEmpty()) {
            b.etInput.setText(t)
            b.etInput.setSelection(t.length)
        }
    }

    private fun saveDraft() {
        val t = b.etInput.text?.toString() ?: ""
        getSharedPreferences("drafts", MODE_PRIVATE).edit()
            .putString(draftKey(), t).apply()
    }

    // ---- 实时消息：1.5 秒增量轮询，只拉新消息即时追加 ----
    private var lastMsgId = 0L
    private val msgHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun startMsgLoop() {
        msgHandler.removeCallbacksAndMessages(null)
        msgHandler.postDelayed(object : Runnable {
            override fun run() {
                pollNew()
                burnExpired()   // 阅后即焚：到点立即本地焚烧，无需重进对话
                msgHandler.postDelayed(this, 1200)
            }
        }, 800)
    }

    /** 阅后即焚：按服务端下发的 expire_at 在本地定时焚烧，到点抹掉原文并显示红色气泡 */
    private fun burnExpired() {
        if (isAi) return
        val nowSec = System.currentTimeMillis() / 1000
        var changed = false
        items.forEachIndexed { idx, m ->
            if (!m.burned && m.expireAt > 0 && m.expireAt <= nowSec) {
                items[idx] = m.copy(burned = true, content = "🔥 该消息已焚烧",
                    sealed = "", quotedId = 0, quotedNick = "", quotedContent = "")
                changed = true
            }
        }
        if (changed) runOnUiThread { adapter.notifyDataSetChanged() }
    }

    /**
     * 私聊 E2EE 解密：把 content 里的 enc:v1: 密文还原为明文协议串，恢复引用字段，
     * 并注册媒体一次性密钥（供 MediaHelper 透明解密）。非密文或非私聊原样返回。
     */
    private fun reveal(m: Message): Message {
        if (!room.startsWith("dm:") || isAi || !E2eeManager.isEncrypted(m.content)) return m
        val p = E2eeManager.open(this@ChatActivity, m.content) ?: return m.copy(
            recalled = true, content = "🔒 无法解密此消息（换机或密钥丢失）", sealed = "")
        // 注册媒体密钥：从还原出的 content 解析 path
        if (p.mediaKey.isNotBlank()) {
            val mediaPath = p.content.removePrefix("img:").removePrefix("video:")
                .removePrefix("voice:").removePrefix("file:").removePrefix("stk:")
                .substringBefore("|")
            E2eeMedia.register(mediaPath, p.mediaKey)
        }
        return m.copy(
            content = p.content,
            quotedId = p.quoteId,
            quotedNick = p.quoteNick,
            quotedContent = p.quoteContent
        )
    }

    private fun pollNew() {
        appScope.launch {
            ImClient.get("/api/messages?room=$room&since=$lastMsgId&limit=100").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items") ?: return@fold
                        val fresh = mutableListOf<Message>()
                        for (el in arr) {
                            val o = el.asJsonObject
                            val id = o.get("id").asInt
                            if (id <= lastMsgId) continue
                            // 去重（与全量 pull 并发时防重复）
                            if (items.any { it.id == id.toString() }) { if (id > lastMsgId) lastMsgId = id.toLong(); continue }
                            fresh.add(Message(
                                id = id.toString(),
                                role = o.get("role").asString,
                                content = o.get("content").asString,
                                ts = o.get("created_at").asLong,
                                sender = if (o.has("sender") && !o.get("sender").isJsonNull) o.get("sender").asInt else 0,
                                recalled = o.get("recalled")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                burned = o.get("burned")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                expireAt = o.get("expire_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0,
                                sAvatar = o.get("savatar")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                sNick = o.get("snick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                anon = o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                sealed = o.get("sealed")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                quotedId = o.get("quoted_id")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                quotedNick = o.get("quoted_nick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                quotedContent = o.get("quoted_content")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            ))
                            fresh[fresh.size - 1] = reveal(fresh.last())
                            lastMsgId = id.toLong()
                        }
                        if (fresh.isNotEmpty()) runOnUiThread {
                            items.addAll(fresh)
                            adapter.notifyItemRangeInserted(items.size - fresh.size, fresh.size)
                            scroll()
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    private suspend fun pull() {
        ImClient.get("/api/messages?room=$room&limit=200").collect { r ->
            r.fold(
                onSuccess = { d ->
                    items.clear()
                    var maxId = 0L
                    d.getAsJsonArray("items")?.forEach { el ->
                        val o = el.asJsonObject
                        items.add(Message(
                            id = o.get("id").asInt.toString(),
                            role = o.get("role").asString,
                            content = o.get("content").asString,
                            ts = o.get("created_at").asLong,
                            sender = if (o.has("sender") && !o.get("sender").isJsonNull) o.get("sender").asInt else 0,
                            recalled = o.get("recalled")?.takeIf { !it.isJsonNull }?.asInt == 1,
                            burned = o.get("burned")?.takeIf { !it.isJsonNull }?.asInt == 1,
                            expireAt = o.get("expire_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0,
                            sAvatar = o.get("savatar")?.takeIf { !it.isJsonNull }?.asString ?: "",
                            sNick = o.get("snick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                            anon = o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt == 1,
                            sealed = o.get("sealed")?.takeIf { !it.isJsonNull }?.asString ?: "",
                            quotedId = o.get("quoted_id")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                            quotedNick = o.get("quoted_nick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                            quotedContent = o.get("quoted_content")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        ))
                        items[items.size - 1] = reveal(items.last())
                        if (o.get("id").asInt > maxId) maxId = o.get("id").asInt.toLong()
                    }
                    lastMsgId = maxId
                    adapter.notifyDataSetChanged()
                    scroll()
                },
                onFailure = { e -> Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_SHORT).show() }
            )
        }
    }

    /** 撤回消息：仅自己的、2 分钟内的消息 */
    private fun recallMsg(m: Message) {
        val id = m.id.toIntOrNull() ?: return
        appScope.launch {
            ImClient.post("/api/message/recall", mapOf("id" to id)).collect { r ->
                r.fold(
                    onSuccess = {
                        // 本地立即标记为已撤回（不等服务端回拉，群里私聊都即时生效）
                        runOnUiThread {
                            val idx = items.indexOfFirst { it.id == m.id }
                            if (idx >= 0) {
                                items[idx] = items[idx].copy(recalled = true, content = "[已撤回]")
                                adapter.notifyItemChanged(idx)
                            }
                        }
                        appScope.launch { pull() }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, e.message ?: "撤回失败", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun send() {
        if (busy) { Toast.makeText(this, "正在回复中…", Toast.LENGTH_SHORT).show(); return }
        val text = b.etInput.text.toString().trim()
        if (text.isEmpty()) return
        b.etInput.text.clear()
        saveDraft()   // 已发送，清掉草稿
        if (isAi) { sendAi(text); return }
        sendServerContent(text)
    }

    /** 开始引用某条消息：输入框上方显示引用条 */
    private fun startQuote(m: Message) {
        quoteOf = m
        b.quoteBar.visibility = android.view.View.VISIBLE
        val who = m.sNick.ifBlank { if (m.sender == myUid) "我" else "对方" }
        val snippet = when {
            m.content.startsWith("img:") -> "[图片]"
            m.content.startsWith("video:") -> "[视频]"
            m.content.startsWith("voice:") -> "[语音]"
            m.content.startsWith("rp:") -> "[红包]"
            m.content.startsWith("stk:") -> "[表情]"
            m.content.startsWith("file:") -> "[文件]"
            m.content.startsWith("loc:") -> "[位置]"
            else -> m.content
        }
        b.tvQuoteTip.text = "引用 $who：$snippet"
        b.etInput.requestFocus()
    }

    private fun cancelQuote() {
        quoteOf = null
        b.quoteBar.visibility = android.view.View.GONE
    }

    /** 服务端消息（文本 / 图片 / 视频 / 语音统一入口）。mediaKey 为私聊 E2EE 媒体的一次性密钥。 */
    private fun sendServerContent(content: String, mediaKey: String = "") {
        val q = quoteOf
        quoteOf = null
        b.quoteBar.visibility = android.view.View.GONE
        appScope.launch {
            busy = true
            val body = mutableMapOf<String, Any?>(
                "room" to room, "role" to "user")
            val isDm = room.startsWith("dm:") && !isAi
            val qid = q?.id?.toIntOrNull() ?: 0
            val qnick = q?.let { if (it.sNick.isNotBlank()) it.sNick else if (it.sender == myUid) "我" else "对方" } ?: ""
            val qcontent = q?.let {
                when {
                    it.content.startsWith("img:") -> "[图片]"
                    it.content.startsWith("video:") -> "[视频]"
                    it.content.startsWith("voice:") -> "[语音]"
                    it.content.startsWith("rp:") -> "[红包]"
                    it.content.startsWith("stk:") -> "[表情]"
                    it.content.startsWith("file:") -> "[文件]"
                    it.content.startsWith("loc:") -> "[位置]"
                    else -> it.content.take(80)
                }
            } ?: ""

            if (isDm) {
                // 私聊：端到端加密。对方无公钥则拒绝发送，绝不降级为明文。
                E2eeCrypto.ensureReady(this@ChatActivity)
                val sealed = E2eeManager.seal(this@ChatActivity, peerUid(),
                    E2eeManager.Payload(content, qid, qnick, qcontent, mediaKey))
                if (sealed == null) {
                    busy = false
                    runOnUiThread { Toast.makeText(this@ChatActivity,
                        "对方尚未启用端到端加密，无法发送。请对方升级到最新版本并进入聊天后重试。",
                        Toast.LENGTH_LONG).show() }
                    return@launch
                }
                body["content"] = sealed
                // 自己发的媒体也要注册密钥（pull 回来后能解密显示）
                if (mediaKey.isNotBlank()) {
                    val mediaPath = content.removePrefix("img:").removePrefix("video:")
                        .removePrefix("voice:").removePrefix("file:").removePrefix("stk:")
                        .substringBefore("|")
                    E2eeMedia.register(mediaPath, mediaKey)
                }
            } else {
                body["content"] = content
                if (q != null) {
                    body["quoted_id"] = qid
                    body["quoted_nick"] = qnick
                    body["quoted_content"] = qcontent
                }
                if (room.startsWith("g:") && anonMode) {
                    body["anonymous"] = 1
                    val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                    body["sealed"] = CryptoHelper.seal(this@ChatActivity, CryptoHelper.identityPayload(myUid, nick))
                }
            }
            ImClient.post("/api/message/send", body).collect { r ->
                r.fold(
                    onSuccess = { appScope.launch { pull() } },
                    onFailure = { e -> busy = false; Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_LONG).show() }
                )
            }
            busy = false
        }
    }

    // ---- AI 解锁门（解锁码：年码/季码/天码，到期自动上锁） ----
    private var aiUnlocked = false

    private fun checkAiUnlock(onDone: () -> Unit) {
        // AI 已全面开放：无需解锁码，直接进入
        aiUnlocked = true
        b.aiLockBox.visibility = View.GONE
        b.etInput.isEnabled = true
        b.btnSend.isEnabled = true
        onDone()
    }

    // AI 解锁码体系已废除：AI 功能对所有用户直接开放，无需输入解锁码

    private fun tryAiUnlock() {
        val code = b.etAiCode.text.toString().trim().uppercase()
        if (code.isEmpty()) { b.tvAiLockStatus.text = "请输入解锁码"; return }
        b.tvAiLockStatus.text = "解锁中…"
        appScope.launch {
            ImClient.post("/api/ai/unlock", mapOf("code" to code)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            aiUnlocked = true
                            b.aiLockBox.visibility = View.GONE
                            b.etInput.isEnabled = true
                            b.btnSend.isEnabled = true
                            b.btnPlus.isEnabled = true
                            b.etAiCode.text.clear()
                            b.tvAiLockStatus.text = ""
                            val until = d.get("until")?.takeIf { !it.isJsonNull }?.asLong ?: 0
                            Toast.makeText(this@ChatActivity,
                                if (until == 0L) "🔓 AI 功能已永久解锁"
                                else "🔓 已解锁，有效期至 ${java.text.SimpleDateFormat("yyyy年M月d日", java.util.Locale.getDefault()).format(java.util.Date(until * 1000))}",
                                Toast.LENGTH_LONG).show()
                            checkAiUnlock {}
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { b.tvAiLockStatus.text = e.message ?: "解锁失败" }
                    }
                )
            }
        }
    }

    // ---- 表情包 ----
    /** 用户表情库（AI 窗口里也用于让模型发表情包） */
    private var myStickers = mutableListOf<Triple<Int, String, String>>()  // id, path, name

    private fun fetchStickers(onDone: () -> Unit) {
        appScope.launch {
            ImClient.get("/api/stickers").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        myStickers.clear()
                        d.getAsJsonArray("items")?.forEach { el ->
                            val o = el.asJsonObject
                            myStickers.add(Triple(o.get("id").asInt, o.get("path").asString,
                                o.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""))
                        }
                    },
                    onFailure = {}
                )
                runOnUiThread { onDone() }
            }
        }
    }

    /** 表情包选择面板：上传 + 点击发送 + 长按删除 */
    private fun stickerDialog() {
        fetchStickers {
            val scroll = android.widget.ScrollView(this)
            val grid = android.widget.GridLayout(this).apply {
                columnCount = 4
                setPadding(40, 24, 40, 16)
            }
            // ➕ 上传格
            val add = TextView(this).apply {
                text = "➕\n上传"
                gravity = Gravity.CENTER
                textSize = 12f
                layoutParams = android.widget.GridLayout.LayoutParams().apply {
                    width = dp(72); height = dp(72)
                    setMargins(8, 8, 8, 8)
                }
                background = getDrawable(R.drawable.bg_input)
                setOnClickListener { stickerPicker.launch("image/*") }
            }
            grid.addView(add)
            myStickers.forEach { (sid, path, name) ->
                val iv = android.widget.ImageView(this).apply {
                    layoutParams = android.widget.GridLayout.LayoutParams().apply {
                        width = dp(72); height = dp(72)
                        setMargins(8, 8, 8, 8)
                    }
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = getDrawable(R.drawable.bg_media)
                    tag = "stkdlg:$path"
                    setOnClickListener { sendServerContent("stk:$path|$name"); dlg?.dismiss() }
                    setOnLongClickListener {
                        AlertDialog.Builder(this@ChatActivity)
                            .setTitle("删除表情")
                            .setMessage("从表情包库删除「$name」？")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("删除") { _, _ ->
                                appScope.launch {
                                    ImClient.post("/api/stickers/del", mapOf("id" to sid)).collect { _ ->
                                        runOnUiThread { stickerDialog() }
                                    }
                                }
                            }
                            .show()
                        true
                    }
                }
                MediaHelper.loadBitmap(path, 160) { bmp ->
                    if (iv.tag == "stkdlg:$path" && bmp != null) iv.setImageBitmap(bmp)
                }
                grid.addView(iv)
            }
            scroll.addView(grid)
            if (myStickers.isEmpty()) {
                Toast.makeText(this, "表情包库是空的，先上传一张吧（长按可删除）", Toast.LENGTH_LONG).show()
            }
            dlg = AlertDialog.Builder(this)
                .setTitle("😀 我的表情包")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private var dlg: AlertDialog? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun uploadSticker(uri: Uri) {
        Toast.makeText(this, "上传表情中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadAuto(this@ChatActivity, uri, "image/*")
            r.fold(
                onSuccess = { path ->
                    ImClient.post("/api/stickers/add", mapOf(
                        "path" to path, "name" to "表情${myStickers.size + 1}")).collect { rr ->
                        runOnUiThread {
                            if (rr.isSuccess) toast("已加入表情包库")
                            else toast(rr.exceptionOrNull()?.message ?: "添加失败")
                            stickerDialog()
                        }
                    }
                },
                onFailure = { e -> toast("上传失败：${e.message}") }
            )
        }
    }

    private fun toast(msg: String) { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    // ---- 媒体发送 ----
    /** 发送任意文件（≤500MB，流式上传） */
    private fun sendFile(uri: Uri) {
        if (isAi || busy) return
        val dm = room.startsWith("dm:") && !isAi
        if (dm) {
            // 私聊 E2EE：整文件加密（受内存限制，超大文件提示改用群聊/其他方式）
            Toast.makeText(this, "加密上传中…", Toast.LENGTH_LONG).show()
            appScope.launch {
                MediaHelper.e2eUploadUri(this@ChatActivity, uri).fold(
                    onSuccess = { (path, key) ->
                        E2eeMedia.register(path, key)
                        val name = try {
                            this@ChatActivity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cc ->
                                if (cc.moveToFirst()) cc.getString(0) else "file"
                            } ?: "file"
                        } catch (_: Exception) { "file" }
                        sendServerContent("file:$path|$name", key)
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity,
                        "加密发送失败：${e.message}", Toast.LENGTH_LONG).show() } }
                )
            }
            return
        }
        Toast.makeText(this, "文件上传中，请勿关闭页面…", Toast.LENGTH_LONG).show()
        appScope.launch {
            MediaHelper.uploadLarge(this@ChatActivity, uri).collect { r ->
                runOnUiThread {
                    r.fold(
                        onSuccess = { (path, name) -> sendServerContent("file:$path|$name") },
                        onFailure = { e -> Toast.makeText(this@ChatActivity, "发送失败：${e.message}", Toast.LENGTH_LONG).show() }
                    )
                }
            }
        }
    }

    /** 上传图片/视频 → 弹出预览 → 确认后发送 */
    /** 收起＋面板，同时把按钮图标还原成 ＋ */
    private fun closePlusPanel() {
        b.plusPanel.visibility = View.GONE
        b.btnPlus.text = "＋"
    }

    /** 打开某人资料页 */
    private fun openUserProfile(uid: Int) {
        startActivity(android.content.Intent(this, UserProfileActivity::class.java).putExtra("uid", uid))
    }

    /** 选图后先进编辑（裁剪/旋转），确认再上传发送 */
    private fun editThenSendImage(uri: Uri) {
        if (isAi || busy) return
        PhotoCropDialog.show(this, uri) { bmp -> uploadBitmapAndSend(bmp) }
    }

    private fun uploadBitmapAndSend(bmp: Bitmap) {
        Toast.makeText(this, "上传中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val dm = room.startsWith("dm:") && !isAi
            val r = if (dm) MediaHelper.e2eUploadBitmap(this@ChatActivity, bmp)
                    else MediaHelper.uploadJpegBitmap(this@ChatActivity, bmp).map { it to "" }
            runOnUiThread {
                r.fold(
                    onSuccess = { (path, key) ->
                        if (key.isNotBlank()) E2eeMedia.register(path, key)
                        MediaHelper.showPreview(this@ChatActivity, path, false) {
                            sendServerContent("img:$path", key)
                        }
                    },
                    onFailure = { e ->
                        Toast.makeText(this@ChatActivity, "发送失败：${e.message}", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }
    }

    private fun uploadAndSend(uri: Uri, prefix: String) {
        if (isAi || busy) return
        Toast.makeText(this, "上传中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val dm = room.startsWith("dm:") && !isAi
            val r = if (dm) {
                MediaHelper.e2eUploadUri(this@ChatActivity, uri)
            } else {
                val plain = if (prefix == "img:") MediaHelper.uploadImageAuto(this@ChatActivity, uri)
                            else MediaHelper.uploadAuto(this@ChatActivity, uri, "video/*")
                plain.map { it to "" }
            }
            runOnUiThread {
                r.fold(
                    onSuccess = { (path, key) ->
                        if (key.isNotBlank()) E2eeMedia.register(path, key)
                        // 选择后先预览，确认无误再发送
                        MediaHelper.showPreview(this@ChatActivity, path, prefix == "video:") {
                            sendServerContent(prefix + path, key)
                        }
                    },
                    onFailure = { e -> Toast.makeText(this@ChatActivity, "发送失败：${e.message}", Toast.LENGTH_LONG).show() }
                )
            }
        }
    }

    /** 收藏消息到服务端 */
    private fun favoriteMessage(m: Message) {
        val extra = org.json.JSONObject().apply {
            put("nick", m.sNick.ifBlank { title })
            put("sender", m.sender)
        }.toString()
        appScope.launch {
            ImClient.post("/api/favorite/add", mapOf(
                "kind" to "msg", "ref_id" to m.id, "room" to room,
                "content" to m.content, "extra" to extra)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread { Toast.makeText(this@ChatActivity, "已收藏 ⭐", Toast.LENGTH_SHORT).show() } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, "收藏失败：${e.message}", Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    // ---- 稚币红包 / 转账 ----
    /** 解析对方编号：room 形如 dm:a:b / dm:b（两段式）；群聊返回 0 */
    private fun peerUid(): Int {
        if (!room.startsWith("dm:")) return 0
        val parts = room.split(":")
        return when {
            parts.size >= 3 -> {
                val a = parts[1].toIntOrNull() ?: 0
                val b = parts[2].toIntOrNull() ?: 0
                if (a == myUid) b else a
            }
            parts.size == 2 -> parts[1].toIntOrNull() ?: 0
            else -> 0
        }
    }

    private fun moneyDialog(title: String, needNote: Boolean, onOk: (Int, String) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 32, 64, 0)
        }
        val etAmount = android.widget.EditText(this).apply {
            hint = "金额（稚币）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        box.addView(etAmount)
        val etNote = if (needNote) android.widget.EditText(this).apply {
            hint = "留言（可选）"
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(30))
        }.also { box.addView(it); (it.layoutParams as LinearLayout.LayoutParams).topMargin = 24 } else null
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val amt = etAmount.text.toString().toIntOrNull() ?: 0
                onOk(amt, etNote?.text?.toString()?.trim() ?: "")
            }
            .show()
    }

    private fun sendRedPacketDialog() {
        if (room.startsWith("g:")) { sendGroupRpDialog(); return }
        if (peerUid() <= 0) {
            Toast.makeText(this, "群聊红包即将上线，先在私聊里发吧", Toast.LENGTH_SHORT).show()
            return
        }
        moneyDialog("🧧 发稚币红包", true) { amount, note ->
            if (amount < 1) { Toast.makeText(this, "金额至少 1 稚币", Toast.LENGTH_SHORT).show(); return@moneyDialog }
            Toast.makeText(this, "发送中…", Toast.LENGTH_SHORT).show()
            appScope.launch {
                ImClient.post("/api/wallet/redpacket", mapOf("to" to peerUid(), "amount" to amount, "note" to note)).collect { r ->
                    r.fold(
                        onSuccess = { d ->
                            val rid = d.get("id")?.asInt ?: 0
                            runOnUiThread { sendServerContent("rp:$rid:$amount:$note") }
                        },
                        onFailure = { e ->
                            runOnUiThread { Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_LONG).show() }
                        }
                    )
                }
            }
        }
    }

    /** 群聊拼手气红包：总金额拆成若干份，成员先到先得 */
    private fun sendGroupRpDialog() {
        val gid = room.removePrefix("g:").toIntOrNull() ?: return
        val etAmount = android.widget.EditText(this).apply { hint = "总金额（稚币）"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val etCount = android.widget.EditText(this).apply { hint = "红包个数（1~20）"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val etNote = android.widget.EditText(this).apply { hint = "留言（可空）" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 32, 64, 0)
            addView(etAmount); addView(etCount); addView(etNote)
        }
        AlertDialog.Builder(this)
            .setTitle("🧧 群聊拼手气红包")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("塞钱进红包") { _, _ ->
                val amount = etAmount.text.toString().toIntOrNull() ?: 0
                val count = etCount.text.toString().toIntOrNull() ?: 0
                val note = etNote.text.toString().trim()
                if (amount < count || count < 1) {
                    Toast.makeText(this, "总金额需 ≥ 份数（每份至少 1 稚币）", Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                Toast.makeText(this, "发送中…", Toast.LENGTH_SHORT).show()
                appScope.launch {
                    ImClient.post("/api/wallet/grp_rp", mapOf(
                        "gid" to gid, "amount" to amount, "count" to count, "note" to note)).collect { r ->
                        r.fold(
                            onSuccess = { d ->
                                val rid = d.get("id")?.asInt ?: 0
                                runOnUiThread { sendServerContent("rp:$rid:$amount:$note") }
                            },
                            onFailure = { e ->
                                runOnUiThread { Toast.makeText(this@ChatActivity, e.message ?: "发送失败", Toast.LENGTH_LONG).show() }
                            }
                        )
                    }
                }
            }
            .show()
    }

    /** 群红包点击：别人发的 → 抢；自己发的 → 查看领取情况 */
    private fun onGroupRp(rid: Int, mine: Boolean) {
        if (rid <= 0) return
        appScope.launch {
            if (mine) {
                ImClient.get("/api/wallet/grp_status?rid=$rid").collect { r ->
                    r.fold(
                        onSuccess = { d ->
                            val sb = StringBuilder("🧧 ${d.get("amount")?.asInt ?: 0} 稚币红包 · 领取情况：\n\n")
                            d.getAsJsonArray("shares")?.forEach { el ->
                                val o = el.asJsonObject
                                val taken = o.get("claimed_by") != null && !o.get("claimed_by").isJsonNull
                                sb.append(if (taken) "✅ ${o.get("nick")?.asString ?: ""} 领到 ${o.get("amount").asInt} 稚币\n"
                                          else "· 待领取（${o.get("amount").asInt} 稚币）\n")
                            }
                            runOnUiThread {
                                AlertDialog.Builder(this@ChatActivity).setTitle("领取情况")
                                    .setMessage(sb.toString()).setPositiveButton("好的", null).show()
                            }
                        },
                        onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, e.message ?: "查询失败", Toast.LENGTH_SHORT).show() } }
                    )
                }
            } else {
                ImClient.post("/api/wallet/grp_claim", mapOf("id" to rid)).collect { r ->
                    r.fold(
                        onSuccess = { d ->
                            val got = d.get("amount")?.asInt ?: 0
                            runOnUiThread {
                                Toast.makeText(this@ChatActivity, "🧧 抢到 $got 稚币，已入钱包！", Toast.LENGTH_LONG).show()
                                appScope.launch { pull() }
                            }
                        },
                        onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, e.message ?: "领取失败", Toast.LENGTH_LONG).show() } }
                    )
                }
            }
        }
    }

    private fun sendTransferDialog() {
        if (peerUid() <= 0) {
            Toast.makeText(this, "群聊转账即将上线，先在私聊里转吧", Toast.LENGTH_SHORT).show()
            return
        }
        moneyDialog("💸 转账给对方", true) { amount, note ->
            if (amount < 1) { Toast.makeText(this, "金额至少 1 稚币", Toast.LENGTH_SHORT).show(); return@moneyDialog }
            Toast.makeText(this, "转账中…", Toast.LENGTH_SHORT).show()
            appScope.launch {
                ImClient.post("/api/wallet/transfer", mapOf("to" to peerUid(), "amount" to amount, "note" to note)).collect { r ->
                    r.fold(
                        onSuccess = {
                            runOnUiThread { sendServerContent("tr:$amount:$note") }
                        },
                        onFailure = { e ->
                            runOnUiThread { Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_LONG).show() }
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (openRoom == (if (isAi) "ai" else room)) openRoom = null
        MediaHelper.stopVoice()
    }

    /** AI 专属对话：本地记录 + 直连用户自填的模型 */
    private fun sendAi(text: String) {
        if (isAi && !aiUnlocked) { checkAiUnlock {}; return }
        val config = Store.loadConfig(this)
        if (config.apiKey.isBlank() || config.baseUrl.isBlank()) {
            Toast.makeText(this, "请先到「设置」里填好模型的 API 地址和密钥", Toast.LENGTH_LONG).show()
            return
        }
        // 注入长期记忆（可在「AI 记忆」页关闭）
        // 表情包能力：用户上传的表情包列表注入提示词，模型用 [表情:名称] 标记发表情包
        val stickerHint = if (isAi && myStickers.isNotEmpty()) {
            "\n\n【表情包能力】用户为你准备了一批表情包，名称：" +
                myStickers.joinToString("、") { it.third } +
                "。当你想发表情包时，在回复文本中加入标记 [表情:名称]（名称必须从上面选），" +
                "例如：今天好开心呀[表情:表情1]。情绪明显时使用，一次回复最多一个，不要连续使用。"
        } else ""
        val withMemory = config.copy(systemPrompt = config.systemPrompt + MemoryStore.promptBlock(this) + stickerHint)
        busy = true
        val ts = System.currentTimeMillis()
        items.add(Message(id = "u$ts", role = "user", content = text, ts = ts))
        adapter.notifyDataSetChanged(); scroll()

        val history = items.map { Message(role = if (it.role == "user") "user" else "assistant", content = it.content) }
        b.btnSend.isEnabled = false
        appScope.launch {
            ApiClient.chat(withMemory, history) { result ->
                runOnUiThread {
                    b.btnSend.isEnabled = true
                    result.fold(
                        onSuccess = { reply ->
                            var base = System.currentTimeMillis()
                            // 解析 [表情:名称] 标记 → 拆分为文本 + 表情消息
                            val regex = Regex("\\[表情[:：]\\s*([^\\]]+)\\]")
                            val marks = regex.findAll(reply).toList()
                            if (marks.isEmpty()) {
                                items.add(Message(id = "a$base", role = "assistant", content = reply, ts = base))
                            } else {
                                var cursor = 0
                                for (m in marks) {
                                    val before = reply.substring(cursor, m.range.first).trim()
                                    if (before.isNotEmpty()) {
                                        items.add(Message(id = "a$base", role = "assistant", content = before, ts = base)); base += 1
                                    }
                                    val name = m.groupValues[1].trim()
                                    val stk = myStickers.firstOrNull { it.third == name }
                                        ?: myStickers.firstOrNull { it.third.contains(name) }
                                        ?: if (myStickers.isNotEmpty()) myStickers.random() else null
                                    if (stk != null) {
                                        items.add(Message(id = "a$base", role = "assistant",
                                            content = "stk:${stk.second}|${stk.third}", ts = base)); base += 1
                                    }
                                    cursor = m.range.last + 1
                                }
                                val tail = reply.substring(cursor).trim()
                                if (tail.isNotEmpty()) {
                                    items.add(Message(id = "a$base", role = "assistant", content = tail, ts = base))
                                }
                            }
                            AiStore.save(this@ChatActivity, items.map { AiStore.AiMsg(it.role, it.content, it.ts) })
                            adapter.notifyDataSetChanged(); scroll()
                        },
                        onFailure = { e ->
                            Toast.makeText(this@ChatActivity, "AI 回复失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    )
                    busy = false
                }
            }
        }
    }

    /** 应用个性化聊天背景：纯色 / 自定义图片 */
    /** 群聊掷色子：滚点动画后把结果发到群里 */
    private fun rollDice() {
        val tv = TextView(this).apply {
            textSize = 46f; gravity = android.view.Gravity.CENTER; setPadding(0, 48, 0, 48) }
        val dlg = AlertDialog.Builder(this).setTitle("🎲 掷色子").setView(tv).setCancelable(false).show()
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        var i = 0
        val final = (1..6).random()
        fun tick() {
            if (i < 10) {
                tv.text = "🎲 ${(1..6).random()}"
                i++
                h.postDelayed({ tick() }, 90)
            } else {
                tv.text = "🎲 $final"
                h.postDelayed({
                    dlg.dismiss()
                    sendServerContent("🎲 掷出了 $final 点")
                }, 600)
            }
        }
        tick()
    }

    /** 群成员列表：显示昵称/角色/在线；群主或管理员长按可踢人/任免管理员，点按查看资料 */
    private data class GMember(val uid: Int, val nick: String, val online: Boolean, val role: String)
    private fun showGroupMembers() {
        val gid = room.substring(2).toIntOrNull() ?: return
        appScope.launch {
            val members = mutableListOf<GMember>()
            var myRole = ""
            ImClient.get("/api/group/members?gid=$gid").collect { r ->
                r.fold(onSuccess = { d ->
                    myRole = d.get("my_role")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    d.getAsJsonArray("items")?.forEach { el ->
                        val o = el.asJsonObject
                        members.add(GMember(
                            o.get("uid").asInt,
                            o.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: "用户",
                            o.get("online")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                            o.get("role")?.takeIf { !it.isJsonNull }?.asString ?: "member"))
                    }
                }, onFailure = {})
            }
            runOnUiThread {
                val labels = members.map { m ->
                    (when (m.role) { "owner" -> "👑 "; "admin" -> "🛡️ "; else -> "" }) + m.nick +
                        (if (m.online) " · 🟢" else "") + "（${m.uid}）"
                }.toTypedArray()
                val canKick = myRole == "owner" || myRole == "admin"
                val dialog = AlertDialog.Builder(this@ChatActivity)
                    .setTitle("群成员（${members.size} 人）${if (canKick) " · 长按可管理" else ""}")
                    .setItems(labels) { _, which ->
                        startActivity(android.content.Intent(this@ChatActivity, UserProfileActivity::class.java)
                            .putExtra("uid", members[which].uid))
                    }
                    .setNegativeButton("关闭", null)
                    .create()
                dialog.setOnShowListener {
                    if (!canKick) return@setOnShowListener
                    dialog.listView.setOnItemLongClickListener { _, _, pos, _ ->
                        val t = members[pos]
                        if (t.role == "owner") {
                            Toast.makeText(this@ChatActivity, "群主不能被操作", Toast.LENGTH_SHORT).show()
                            return@setOnItemLongClickListener true
                        }
                        if (myRole == "admin" && t.role == "admin") {
                            Toast.makeText(this@ChatActivity, "管理员不能操作其他管理员", Toast.LENGTH_SHORT).show()
                            return@setOnItemLongClickListener true
                        }
                        val opts = mutableListOf("🚫 踢出群聊")
                        if (myRole == "owner") opts.add(if (t.role == "admin") "🛡️ 撤销管理员" else "➕ 设为管理员")
                        AlertDialog.Builder(this@ChatActivity).setTitle("管理「${t.nick}」")
                            .setItems(opts.toTypedArray()) { _, w ->
                                if (w == 0) {
                                    AlertDialog.Builder(this@ChatActivity).setTitle("确认踢出")
                                        .setMessage("确定把「${t.nick}」移出群聊？")
                                        .setNegativeButton("取消", null)
                                        .setPositiveButton("踢出") { _, _ ->
                                            appScope.launch {
                                                ImClient.post("/api/group/kick", mapOf("gid" to gid, "uid" to t.uid)).collect { res ->
                                                    res.fold(
                                                        onSuccess = { runOnUiThread { Toast.makeText(this@ChatActivity, "已踢出「${t.nick}」", Toast.LENGTH_SHORT).show(); dialog.dismiss(); showGroupMembers() } },
                                                        onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_SHORT).show() } }
                                                    )
                                                }
                                            }
                                        }.show()
                                } else {
                                    val on = if (t.role == "admin") 0 else 1
                                    appScope.launch {
                                        ImClient.post("/api/group/admin", mapOf("gid" to gid, "uid" to t.uid, "on" to on)).collect { res ->
                                            res.fold(
                                                onSuccess = { runOnUiThread { Toast.makeText(this@ChatActivity, if (on == 1) "已设为管理员" else "已撤销管理员", Toast.LENGTH_SHORT).show(); dialog.dismiss(); showGroupMembers() } },
                                                onFailure = { e -> runOnUiThread { Toast.makeText(this@ChatActivity, e.message, Toast.LENGTH_SHORT).show() } }
                                            )
                                        }
                                    }
                                }
                            }.setNegativeButton("取消", null).show()
                        true
                    }
                }
                dialog.show()
            }
        }
    }

    /** 标题栏会话头像：群聊=群头像（异步拉取，群主可更换），私聊=对方头像，AI=专属头像 */
    private fun setupHeaderAvatar() {
        if (isAi) {
            renderHeaderAvatar(ProfileStore.aiAvatar(this), "✨")
        } else if (room.startsWith("g:")) {
            renderHeaderAvatar(intent.getStringExtra("avatar") ?: "", "👥")
            appScope.launch {
                ImClient.get("/api/groups").collect { r ->
                    r.fold(onSuccess = { d ->
                        val gid = room.substring(2).toIntOrNull() ?: 0
                        d.getAsJsonArray("items")?.forEach { el ->
                            val o = el.asJsonObject
                            if (o.get("gid").asInt == gid) {
                                val av = o.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                runOnUiThread { renderHeaderAvatar(av, "👥") }
                            }
                        }
                    }, onFailure = {})
                }
            }
        } else {
            renderHeaderAvatar(intent.getStringExtra("avatar") ?: "", title.take(1))
        }
    }

    private fun renderHeaderAvatar(path: String, fallback: String) {
        if (path.startsWith("/f/")) {
            b.tvChatAvatar.visibility = View.GONE
            b.ivChatAvatar.visibility = View.VISIBLE
            val key = "ha:$path"
            b.ivChatAvatar.tag = key
            MediaHelper.loadBitmap(path, 120) { bmp ->
                if (b.ivChatAvatar.tag == key && bmp != null) b.ivChatAvatar.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            b.ivChatAvatar.visibility = View.GONE
            b.tvChatAvatar.visibility = View.VISIBLE
            b.tvChatAvatar.text = path.ifBlank { fallback.ifBlank { "💬" } }
        }
    }

    private fun applyWallpaper() {        val w = ThemeHelper.wallpaper(this)
        when {
            w.isBlank() -> b.ivWallpaper.visibility = View.GONE
            w.startsWith("#") -> {
                b.ivWallpaper.visibility = View.VISIBLE
                b.ivWallpaper.setImageDrawable(null)
                b.ivWallpaper.setBackgroundColor(android.graphics.Color.parseColor(w))
            }
            w.startsWith("/f/") -> {
                b.ivWallpaper.visibility = View.VISIBLE
                b.ivWallpaper.setImageDrawable(null)
                MediaHelper.loadBitmap(w, 1080) { bmp -> if (bmp != null) b.ivWallpaper.setImageBitmap(bmp) }
            }
            else -> b.ivWallpaper.visibility = View.GONE
        }
    }

    private fun scroll() {
        b.rvMessages.post { if (adapter.itemCount > 0) b.rvMessages.scrollToPosition(adapter.itemCount - 1) }
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
