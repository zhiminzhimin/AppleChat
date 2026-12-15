package com.example.applechat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.applechat.databinding.ActivityMainBinding
import kotlinx.coroutines.launch
import com.google.gson.JsonObject

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var items = mutableListOf<Room>()
    private lateinit var adapter: RoomAdapter

    data class Room(val room: String, val name: String, val subtitle: String, val gid: Int = 0, val peer: Int = 0, val avatar: String = "")

    // 扫码加好友：扫码页返回 uid → 发好友申请
    private val scanLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode != RESULT_OK) return@registerForActivityResult
        val groupCode = res.data?.getStringExtra("group_code") ?: ""
        if (groupCode.isNotBlank()) { joinGroupByScan(groupCode); return@registerForActivityResult }
        val uid = res.data?.getIntExtra("uid", 0) ?: 0
        if (uid > 0) addFriendByScan(uid)
    }

    /** 扫到群码：确认后加入群聊并跳转 */
    private fun joinGroupByScan(code: String) {
        appScope.launch {
            ImClient.post("/api/group/join", mapOf("code" to code)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val gid = d.get("gid")?.asInt ?: 0
                        val gname = d.get("name")?.asString ?: "群聊"
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "已加入「$gname」", Toast.LENGTH_SHORT).show()
                            startActivity(Intent(this@MainActivity, ChatActivity::class.java)
                                .putExtra("room", "g:$gid").putExtra("title", gname))
                        }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    private fun addFriendByScan(uid: Int) {
        appScope.launch {
            ImClient.post("/api/friend/request", mapOf("uid" to uid)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread { Toast.makeText(this@MainActivity, "已向编号 $uid 发送好友申请，等待对方通过", Toast.LENGTH_LONG).show() } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)

        if (ImClient.getToken().isEmpty()) {
            startActivity(Intent(this, AuthActivity::class.java)); finish(); return
        }

        adapter = RoomAdapter(items,
            onClick = { r ->
                if (r.room == "ai") {
                    // AI 专属对话窗口：本地记录 + 直连自填模型
                    startActivity(Intent(this, ChatActivity::class.java)
                        .putExtra("is_ai", true).putExtra("title", r.name))
                } else {
                    val i = Intent(this, ChatActivity::class.java)
                        .putExtra("room", r.room).putExtra("title", r.name).putExtra("peer_uid", r.peer)
                        .putExtra("avatar", r.avatar)
                    startActivity(i)
                }
            },
            pinned = { r -> RoomPrefs.pinned(this, r.room) },
            muted = { r -> RoomPrefs.muted(this, r.room) },
            aiAvatar = { ProfileStore.aiAvatar(this) },
            unreadCount = { r -> unread[r.room] ?: 0 },
            onLongClick = { r -> roomOptionsDialog(r) })
        b.rvConversations.layoutManager = LinearLayoutManager(this)
        b.rvConversations.adapter = adapter

        b.fabNew.setOnClickListener { startActivity(Intent(this, FriendsActivity::class.java)) }
        b.btnNewChat.setOnClickListener { startActivity(Intent(this, FriendsActivity::class.java)) }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        // 右上角：扫码加好友
        b.btnScan.setOnClickListener { scanLauncher.launch(Intent(this, ScanActivity::class.java)) }
        // 记忆/主题入口已并入设置页
        b.btnMe.setOnClickListener { startActivity(Intent(this, MeActivity::class.java)) }
        // 广场（类贴吧，无需加好友可发帖留言）
        b.btnPlaza.setOnClickListener { startActivity(Intent(this, PlazaActivity::class.java)) }
        b.btnBars.setOnClickListener { startActivity(Intent(this, BarActivity::class.java)) }
        b.btnFeedback.setOnClickListener { startActivity(Intent(this, FeedbackActivity::class.java)) }

        // 左上角：在线 / 忙碌 / 隐身 状态切换（折叠式）
        b.btnPresence.setOnClickListener { showPresenceDialog() }
        loadPresence()

        // 广播横幅 → 广播列表
        b.bannerBox.setOnClickListener { startActivity(Intent(this, BroadcastActivity::class.java)) }

        // 全屏滑动切换页面（置顶/免打扰改用长按菜单）
        SwipeNav.attach(this)
        askNotifyPermission()
    }

    /** 全局横滑手势：会话列表区域跳过（保留列表自身的侧滑操作） */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    // ---- 自身状态：在线 / 忙碌 / 隐身 ----
    private var myPresence = 0

    private fun presenceIcon(s: Int) = when (s) {
        1 -> "🍊"
        2 -> "🫥"
        else -> "🟢"
    }

    /** 读取我当前的状态，更新左上角图标 */
    private fun loadPresence() {
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(onSuccess = { d ->
                    myPresence = d.get("presence_status")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                    runOnUiThread { b.btnPresence.text = presenceIcon(myPresence) }
                }, onFailure = {})
            }
        }
    }

    /** 折叠面板：在线 / 忙碌 / 隐身 三选一 */
    private fun showPresenceDialog() {
        val labels = arrayOf("🟢 在线", "🍊 忙碌", "🫥 隐身（好友看到离线）")
        android.app.AlertDialog.Builder(this)
            .setTitle("我的状态")
            .setSingleChoiceItems(labels, myPresence) { dlg, which ->
                dlg.dismiss()
                if (which != myPresence) setPresence(which)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setPresence(status: Int) {
        appScope.launch {
            ImClient.post("/api/presence", mapOf("status" to status)).collect { r ->
                r.fold(onSuccess = {
                    myPresence = status
                    runOnUiThread {
                        b.btnPresence.text = presenceIcon(status)
                        Toast.makeText(this@MainActivity, when (status) {
                            1 -> "已切换为忙碌 🍊"
                            2 -> "已隐身，好友看到你离线 🫥"
                            else -> "已上线 🟢"
                        }, Toast.LENGTH_SHORT).show()
                    }
                }, onFailure = { e ->
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "切换失败：${e.message}", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
    }

    // ---- 好友在线实时提示（全局）----
    private var presenceSince = 0L
    private var presencePolling = false
    private val lastOnline = HashMap<Int, Boolean>()

    private fun startPresencePolling() {
        if (presencePolling) return
        presencePolling = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (presencePolling) { pollPresence(); startPresencePolling() }
        }, 6000)
    }

    private fun pollPresence() {
        appScope.launch {
            ImClient.get("/api/presence/heartbeat?since=$presenceSince").collect { r ->
                r.fold(onSuccess = { d ->
                    val arr = d.getAsJsonArray("items") ?: return@fold
                    for (el in arr) {
                        val o = el.asJsonObject
                        val ouid = o.get("uid").asInt
                        val online = o.get("online")?.asBoolean ?: false
                        val hidden = o.get("hidden")?.asBoolean ?: false
                        val nick = o.get("nick")?.asString ?: "好友"
                        if (hidden) continue
                        val was = lastOnline[ouid]
                        if (was != null && was != online) {
                            runOnUiThread {
                                showInAppBanner("presence",
                                    if (online) "🟢 好友上线" else "⚪ 好友下线",
                                    "$nick ${if (online) "已上线" else "已离线"}")
                            }
                        }
                        lastOnline[ouid] = online
                    }
                }, onFailure = {})
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.applyGlobalBackground(this, b.root)   // 全局背景（与聊天背景独立）
        ThemeHelper.preloadGlobalBackground(this)         // 后台预热，切页秒开
        ChatActivity.openRoom?.let { unread[it] = 0 }   // 从会话返回时清红点
        if (ImClient.getToken().isNotEmpty()) { load(); startPolling(); startPresencePolling() }
    }

    /** 会话长按：置顶 / 免打扰 */
    private fun roomOptionsDialog(r: Room) {
        val pinned = RoomPrefs.pinned(this, r.room)
        val muted = RoomPrefs.muted(this, r.room)
        val opts = arrayOf(
            if (pinned) "⬆️ 取消置顶" else "📌 置顶该聊天",
            if (muted) "🔔 开启消息通知" else "🔇 消息免打扰"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle(r.name)
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> {
                        val now = RoomPrefs.togglePin(this, r.room)
                        Toast.makeText(this, if (now) "已置顶" else "已取消置顶", Toast.LENGTH_SHORT).show()
                    }
                    1 -> {
                        val now = RoomPrefs.toggleMute(this, r.room)
                        Toast.makeText(this, if (now) "已开启免打扰" else "已开启通知", Toast.LENGTH_SHORT).show()
                    }
                }
                load()
            }
            .show()
    }

    // ---- 新消息系统通知 + 红点（前台/后台都轮询，只要进程活着就提醒） ----
    private val pollHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var notifyPermission = false
    private var lastGameInv = 0
    private val unread = mutableMapOf<String, Int>()   // 每个会话的未读数（红点）

    private val askPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        notifyPermission = granted
        if (granted) startPolling()
    }

    private fun askNotifyPermission() {
        // 轮询永远启动（红点/提示条不需要权限）；权限只影响能否发系统通知
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notifyPermission = true   // 已授权：直接标记可用（此前漏了这步导致永不发系统通知）
            } else {
                askPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            notifyPermission = true   // 33 以下无需动态权限
        }
        startPolling()
    }

    private fun startPolling() {
        pollHandler.removeCallbacksAndMessages(null)
        pollHandler.postDelayed(object : Runnable {
            override fun run() {
                pollNotify()
                pollHandler.postDelayed(this, 5000)
            }
        }, 2000)
    }

    // 注意：切后台不再停止轮询——否则收不到系统通知；进程存活期间持续检查

    private fun pollNotify() {
        appScope.launch {
            ImClient.get("/api/notify?since=${RoomPrefs.lastNotifyTs(this@MainActivity)}").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items") ?: return@fold
                        var newest = RoomPrefs.lastNotifyTs(this@MainActivity)
                        val pending = mutableListOf<Triple<String, String, String>>() // room, title, text
                        for (el in arr) {
                            val o = el.asJsonObject
                            val ts = o.get("ts").asLong
                            if (ts > newest) newest = ts
                            // 统一为会话列表的 key：私聊用 dm:对方编号，群聊用 g:编号
                            val peer = o.get("peer")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                            val room = if (o.get("room").asString.startsWith("dm:") && peer > 0)
                                "dm:$peer" else o.get("room").asString
                            val nick = o.get("nick")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            val title = if (room.startsWith("g:")) {
                                val gname = items.firstOrNull { it.room == room }?.name ?: "群聊"
                                "$nick @$gname"
                            } else nick.ifBlank { "新消息" }
                            val preview = previewOf(o.get("content").asString)
                            if (room == ChatActivity.openRoom) {
                                unread[room] = 0      // 正在看这个会话，不计未读
                                RoomPrefs.setLastNotifyTs(this@MainActivity, newest)
                                continue
                            }
                            // 未读红点累计（免打扰会话不累计、不弹提示）
                            if (!RoomPrefs.muted(this@MainActivity, room)) {
                                unread[room] = (unread[room] ?: 0) + 1
                                pending.add(Triple(room, title, preview))
                            }
                        }
                        RoomPrefs.setLastNotifyTs(this@MainActivity, newest)
                        // 按会话去重：同一批多条消息只保留最新一条提示（避免提示音连响）
                        val dedup = linkedMapOf<String, Triple<String, String, String>>()
                        pending.forEach { (room, title, text) -> dedup[room] = Triple(room, title, text) }
                        // 游戏邀请提醒（次数变化才提示）
                        val gameInv = if (d.has("game_invites") && !d.get("game_invites").isJsonNull)
                            d.get("game_invites").asInt else 0
                        if (gameInv > lastGameInv) {
                            runOnUiThread { showInAppBanner("game", "🎮 游戏邀请", "收到 $gameInv 条画画邀请，去「画画小游戏」查看") }
                        }
                        lastGameInv = gameInv
                        runOnUiThread {
                            adapter.notifyDataSetChanged()
                            dedup.values.forEach { (room, title, text) ->
                                showInAppBanner(room, title, text)
                                if (notifyPermission) notifyMsg(room, title, text)
                            }
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    private fun previewOf(content: String): String = when {
        content.startsWith("img:") -> "[图片]"
        content.startsWith("video:") -> "[视频]"
        content.startsWith("voice:") -> "[语音]"
        content.startsWith("rp:") -> "🧧 稚币红包"
        content.startsWith("tr:") -> "💸 稚币转账"
        content.startsWith("stk:") -> "[表情包]"
        content.startsWith("file:") -> "[文件] " + content.removePrefix("file:").substringAfter('|').take(20)
        else -> content.take(40)
    }

    /** 应用内顶部提示条（新消息提示，点击进入会话） */
    private var bannerJob: Runnable? = null

    private fun showInAppBanner(room: String, title: String, text: String) {
        b.msgBannerTitle.text = title
        b.msgBannerText.text = text
        b.msgBanner.visibility = View.VISIBLE
        b.msgBanner.setOnClickListener {
            b.msgBanner.visibility = View.GONE
            openRoom(room)
        }
        bannerJob?.let { pollHandler.removeCallbacks(it) }
        bannerJob = Runnable { b.msgBanner.visibility = View.GONE }.also {
            pollHandler.postDelayed(it, 4000)
        }
    }

    private fun openRoom(room: String) {
        val r = items.firstOrNull { it.room == room } ?: return
        val i = Intent(this, ChatActivity::class.java)
            .putExtra("room", r.room).putExtra("title", r.name).putExtra("peer_uid", r.peer)
            .putExtra("avatar", r.avatar)
        startActivity(i)
    }

    private fun notifyMsg(room: String, title: String, text: String) {
        val nm = androidx.core.app.NotificationManagerCompat.from(this)
        val ch = android.app.NotificationChannel("msg", "新消息",
            android.app.NotificationManager.IMPORTANCE_HIGH)   // 高优先级：横幅弹出
        // 显式配置标准提示音（避免无声/异常铃声）
        ch.setSound(
            android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
        ch.enableVibration(true)
        nm.createNotificationChannel(ch)
        val intent = Intent(this, ChatActivity::class.java).putExtra("room", room)
        val pi = android.app.PendingIntent.getActivity(this, room.hashCode(),
            intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = androidx.core.app.NotificationCompat.Builder(this, "msg")
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(room.hashCode(), n) } catch (_: SecurityException) {}
    }

    /** 拉取最新广播，显示在主页横幅 */
    private fun loadBanner() {
        appScope.launch {
            ImClient.get("/api/broadcasts").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items")
                        runOnUiThread {
                            if (arr != null && arr.size() > 0) {
                                b.bannerBox.visibility = View.VISIBLE
                                b.tvBanner.text = arr[0].asJsonObject.get("content").asString
                            } else {
                                b.bannerBox.visibility = View.GONE
                            }
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    /** 开发者公告：用户进入应用时弹窗提示（同一���公告只弹一次） */
    private fun loadAnnouncement() {
        val prefs = getSharedPreferences("announce", MODE_PRIVATE)
        val lastId = prefs.getInt("last_id", 0)
        appScope.launch {
            ImClient.get("/api/announcement?after=$lastId").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items") ?: return@fold
                        if (arr.size() == 0) return@fold
                        var maxId = lastId
                        val sb = StringBuilder()
                        for (el in arr) {
                            val o = el.asJsonObject
                            val id = o.get("id").asInt
                            if (id > maxId) maxId = id
                            val t = o.get("title")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            val c = o.get("content")?.asString ?: ""
                            if (sb.isNotEmpty()) sb.append("\n\n")
                            if (t.isNotBlank()) sb.append("【$t】\n")
                            sb.append(c)
                        }
                        runOnUiThread {
                            // 记录已读，保证同一公告只弹一次
                            prefs.edit().putInt("last_id", maxId).apply()
                            android.app.AlertDialog.Builder(this@MainActivity)
                                .setTitle("📢 公告")
                                .setMessage(sb.toString())
                                .setPositiveButton("我知道了", null)
                                .show()
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    /** 检查新版本；若服务端下发最低可用版本且本地过低，则强制更新（不可取消） */
    private var forceUpdateDialog: android.app.AlertDialog? = null

    private fun checkUpdate() {
        appScope.launch {
            ImClient.get("/api/app/latest").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val local = localVersionCode()
                        val minV = d.get("min_version_code")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                        val rel = d.getAsJsonObject("release")
                        val vcode = rel?.get("version_code")?.asInt ?: 0
                        val vname = rel?.get("version_name")?.asString ?: ""
                        val url = rel?.get("url")?.asString ?: ""
                        val note = rel?.get("note")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        when {
                            // 强制更新：旧版本无法兼容端到端加密消息，必须升级
                            minV > 0 && local < minV -> runOnUiThread {
                                if (isFinishing || forceUpdateDialog?.isShowing == true) return@runOnUiThread
                                val dlg = android.app.AlertDialog.Builder(this@MainActivity)
                                    .setTitle("⚠️ 必须更新")
                                    .setMessage("当前版本（v$local）过低，无法兼容端到端加密消息。\n请更新到最新版本后继续使用。" +
                                        if (note.isNotBlank()) "\n\n更新说明：$note" else "")
                                    .setCancelable(false)
                                    .setPositiveButton("立即更新") { _, _ -> downloadApk(url) }
                                    .create()
                                dlg.setOnKeyListener { _, keyCode, event ->
                                    keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP
                                }
                                forceUpdateDialog = dlg
                                dlg.show()
                            }
                            // 普通更新提醒
                            vcode > local && url.isNotEmpty() -> runOnUiThread {
                                if (isFinishing) return@runOnUiThread
                                android.app.AlertDialog.Builder(this@MainActivity)
                                    .setTitle("发现新版本 v$vname")
                                    .setMessage(if (note.isBlank()) "开发者发布了新版本，是否立即更新？" else "$note\n\n是否立即更新？")
                                    .setNegativeButton("稍后再说", null)
                                    .setPositiveButton("立即更新") { _, _ -> downloadApk(url) }
                                    .show()
                            }
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    private fun localVersionCode(): Int = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    } catch (e: Exception) { 0 }

    private fun downloadApk(path: String) {
        Toast.makeText(this, "正在下载新版本…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.download(this@MainActivity, path)
            r.fold(
                onSuccess = { f ->
                    runOnUiThread {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            this@MainActivity, packageName + ".fileprovider", f)
                        val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { startActivity(i) } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, "下载完成：${f.absolutePath}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onFailure = { e -> runOnUiThread { Toast.makeText(this@MainActivity, "下载失败：${e.message}", Toast.LENGTH_LONG).show() } }
            )
        }
    }

    /** 端到端加密：首次生成密钥对并发布公钥到服务端目录（幂等，失败静默重试由下次进入触发） */
    private suspend fun ensureE2eeReady() {
        if (!E2eeCrypto.ensureReady(this@MainActivity)) return
        E2eeManager.ensureMyKeyUploaded(this@MainActivity)
    }

    private fun load() {
        appScope.launch {
            // E2EE：确保本机密钥对就绪，并把公钥发布到服务端目录（好友才能取到并给我发加密消息）
            ensureE2eeReady()
            val list = mutableListOf<Room>()
            // AI 小伙伴固定在会话列表第一位（名字可在个人资料里改）
            val aiName = ProfileStore.aiName(this@MainActivity)
            list.add(Room("ai", aiName, "和你的专属模型单独聊"))
            ImClient.get("/api/friends").collect { r ->
                r.fold(onSuccess = { d ->
                    d.getAsJsonArray("items")?.forEach { el ->
                        val o = el.asJsonObject
                        val uid = o.get("uid").asInt
                        val avatar = o.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        // 备注优先：有备注显示备注名
                        val remark = o.get("remark")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        val dispName = if (remark.isNotBlank()) remark else o.get("nickname").asString
                        list.add(Room("dm:$uid", dispName, "好友 · 编号 $uid", peer = uid, avatar = avatar))
                    }
                }, onFailure = { e -> Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_SHORT).show() })
            }
            ImClient.get("/api/groups").collect { r ->
                r.fold(onSuccess = { d ->
                    d.getAsJsonArray("items")?.forEach { el ->
                        val o = el.asJsonObject
                        val gid = o.get("gid").asInt
                        val gavatar = o.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: ""
                        list.add(Room("g:$gid", o.get("name").asString, "群聊 · ${o.get("members")?.asInt ?: 1} 人", gid = gid, avatar = gavatar))
                    }
                }, onFailure = {})
            }
            items.clear(); items.addAll(list)
            // 置顶会话排前面（稳定排序，组内保持原顺序）
            items.sortByDescending { RoomPrefs.pinned(this@MainActivity, it.room) }
            adapter.notifyDataSetChanged()
            // AI 小伙伴常驻列表首位，空状态不再展示
            b.emptyState.visibility = View.GONE
            b.rvConversations.visibility = View.VISIBLE
            loadBanner()
            loadAnnouncement()
            checkUpdate()
            syncWallpaper()
            syncProfile()
            refreshFriendRequestBadge()
        }
    }

    /** 刷新底部「联系人」上的好友申请红点（待处理申请数） */
    private fun refreshFriendRequestBadge() {
        appScope.launch {
            ImClient.get("/api/requests").collect { r ->
                r.fold(onSuccess = { d ->
                    val n = d.getAsJsonArray("items")?.size() ?: 0
                    runOnUiThread {
                        if (n > 0) {
                            b.tvFriendReqBadge.visibility = View.VISIBLE
                            b.tvFriendReqBadge.text = if (n > 99) "99+" else n.toString()
                        } else {
                            b.tvFriendReqBadge.visibility = View.GONE
                        }
                    }
                }, onFailure = {})
            }
        }
    }

    /** 启动时同步我的资料与 AI 头像缓存 */
    private fun syncProfile() {
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(onSuccess = { d ->
                    d.get("avatar")?.takeIf { !it.isJsonNull }?.asString?.let { ProfileStore.setMyAvatar(this@MainActivity, it) }
                    d.get("nickname")?.takeIf { !it.isJsonNull }?.asString?.let { ProfileStore.setMyNick(this@MainActivity, it) }
                    d.get("ai_avatar")?.takeIf { !it.isJsonNull }?.asString?.let { ProfileStore.setAiAvatar(this@MainActivity, it) }
                    runOnUiThread { adapter.notifyDataSetChanged() }
                }, onFailure = {})
            }
        }
    }

    /** 启动时同步云端聊天背景设置 */
    private fun syncWallpaper() {
        appScope.launch {
            ImClient.get("/api/themes").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        d.get("wallpaper")?.takeIf { !it.isJsonNull }?.asString?.let {
                            ThemeHelper.setWallpaper(this@MainActivity, it)
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }
}

class RoomAdapter(
    private val items: MutableList<MainActivity.Room>,
    private val onClick: (MainActivity.Room) -> Unit,
    private val pinned: (MainActivity.Room) -> Boolean,
    private val muted: (MainActivity.Room) -> Boolean,
    private val aiAvatar: () -> String,
    private val unreadCount: (MainActivity.Room) -> Int,
    private val onLongClick: (MainActivity.Room) -> Unit
) : androidx.recyclerview.widget.RecyclerView.Adapter<RoomAdapter.VH>() {

    class VH(v: View) : androidx.recyclerview.widget.RecyclerView.ViewHolder(v) {
        val avatar: android.widget.TextView = v.findViewById(R.id.tvAvatar)
        val avatarImg: android.widget.ImageView = v.findViewById(R.id.ivAvatar)
        val title: android.widget.TextView = v.findViewById(R.id.tvTitle)
        val preview: android.widget.TextView = v.findViewById(R.id.tvPreview)
        val badge: android.widget.TextView = v.findViewById(R.id.tvBadge)
    }

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH {
        val v = android.view.LayoutInflater.from(parent.context).inflate(R.layout.item_conversation, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(h: VH, pos: Int) {
        val r = items[pos]
        h.title.text = (if (pinned(r) && r.room != "ai") "📌 " else "") + r.name
        h.preview.text = (if (muted(r) && r.room != "ai") "🔇 " else "") + r.subtitle
        // 好友头像：自定义图片头像显示图片，否则显示 emoji
        if (r.avatar.startsWith("/f/")) {
            h.avatarImg.visibility = View.VISIBLE
            h.avatar.visibility = View.GONE
            val key = "r:${r.avatar}"
            h.avatarImg.tag = key
            MediaHelper.loadBitmap(r.avatar, 120) { bmp ->
                if (h.avatarImg.tag == key && bmp != null) h.avatarImg.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            h.avatarImg.visibility = View.GONE
            h.avatar.visibility = View.VISIBLE
            h.avatar.text = when {
                r.room == "ai" -> aiAvatar().takeUnless { it.isBlank() || it.startsWith("/f/") } ?: "✨"
                r.gid > 0 -> "👥"
                else -> "💬"
            }
        }
        h.itemView.setOnClickListener { onClick(r) }
        h.itemView.setOnLongClickListener { if (r.room != "ai") { onLongClick(r); true } else false }
        // 未读红点
        val n = if (r.room == "ai") 0 else unreadCount(r)
        if (n > 0) {
            h.badge.visibility = View.VISIBLE
            h.badge.text = if (n > 99) "99+" else n.toString()
        } else h.badge.visibility = View.GONE
    }

    override fun getItemCount() = items.size
}
