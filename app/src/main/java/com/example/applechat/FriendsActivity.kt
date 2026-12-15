package com.example.applechat

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityFriendsBinding
import com.google.gson.JsonArray
import kotlinx.coroutines.launch

class FriendsActivity : AppCompatActivity() {
    private lateinit var b: ActivityFriendsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFriendsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)

        if (ImClient.getToken().isEmpty()) {
            startActivity(Intent(this, AuthActivity::class.java)); finish(); return
        }

        b.btnBack.setOnClickListener { finish() }
        b.btnAdd.setOnClickListener { showAddDialog() }
        b.btnCreateGroup.setOnClickListener { createGroup() }
        loadAll()
        startPresencePolling()
    }

    override fun onResume() {
        super.onResume()
        if (ImClient.getToken().isNotEmpty()) loadAll()
    }

    // ---- 好友在线实时提示 ----
    private var presenceSince = 0L
    private var presencePolling = false
    private val lastOnline = HashMap<Int, Boolean>()

    private fun startPresencePolling() {
        if (presencePolling) return
        presencePolling = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (presencePolling) { pollPresence(); startPresencePolling() }
        }, 5000)
    }

    /** 轮询好友在线状态变化，上线时弹提示 */
    private fun pollPresence() {
        appScope.launch {
            ImClient.get("/api/presence/heartbeat?since=$presenceSince").collect { r ->
                r.fold(onSuccess = { d ->
                    val now = d.get("now")?.asLong ?: System.currentTimeMillis() / 1000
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
                                Toast.makeText(this@FriendsActivity,
                                    if (online) "🟢 $nick 上线了" else "⚪ $nick 下线了",
                                    Toast.LENGTH_SHORT).show()
                            }
                        }
                        lastOnline[ouid] = online
                    }
                    presenceSince = now
                }, onFailure = {})
            }
        }
    }

    private fun loadAll() {
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(onSuccess = { d ->
                    b.tvMyUid.text = d.get("uid")?.asInt?.toString() ?: "------"
                    b.tvMyNick.text = d.get("nickname")?.asString ?: ""
                }, onFailure = {})
            }
            ImClient.get("/api/requests").collect { r ->
                r.fold(onSuccess = { d -> renderRequests(d.getAsJsonArray("items")) }, onFailure = {})
            }
            ImClient.get("/api/groups").collect { r ->
                r.fold(onSuccess = { d -> renderGroups(d.getAsJsonArray("items")) }, onFailure = {})
            }
            ImClient.get("/api/friends").collect { r ->
                r.fold(onSuccess = { d -> renderFriends(d.getAsJsonArray("items")) }, onFailure = {})
            }
        }
    }

    private fun renderRequests(arr: JsonArray?) {
        b.requestsBox.removeAllViews()
        if (arr == null || arr.size() == 0) {
            b.requestsBox.addView(row("暂无好友请求", null)); return
        }
        for (el in arr) {
            val o = el.asJsonObject
            val id = o.get("id").asInt
            val uid = o.get("from_uid").asInt
            val nick = o.get("nickname").asString
            val isAnon = o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt == 1
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 10, 0, 10)
            }
            val tv = TextView(this).apply {
                text = (if (isAnon) "🕶 $nick" else nick) + "（$uid）"
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                setTextAppearance(this@FriendsActivity, R.style.TextBody)
            }
            val accept = TextView(this).apply {
                text = "同意"; setTextColor(getColor(R.color.accent)); textSize = 13f
                setPadding(12, 8, 12, 8); background = null
                setOnClickListener { handleRequest(id, uid, true) }
            }
            val reject = TextView(this).apply {
                text = "拒绝"; setTextColor(getColor(R.color.text_secondary)); textSize = 13f
                setPadding(12, 8, 12, 8)
                setOnClickListener { handleRequest(id, uid, false) }
            }
            row.addView(tv); row.addView(reject); row.addView(accept)
            b.requestsBox.addView(row)
        }
    }

    private fun renderGroups(arr: JsonArray?) {
        b.groupsBox.removeAllViews()
        if (arr == null || arr.size() == 0) {
            b.groupsBox.addView(row("还没有群组，创建一个吧", null)); return
        }
        for (el in arr) {
            val o = el.asJsonObject
            val gid = o.get("gid").asInt
            val name = o.get("name").asString
            val members = o.get("members")?.asInt ?: 0
            val owner = o.get("owner")?.asInt ?: 0
            val myRole = o.get("my_role")?.takeIf { !it.isJsonNull }?.asString ?: ""
            val row = row("👥  $name（$members 人）· 长按群管理") { openChat("g:$gid", name) }
            // 长按群管理：拉人/二维码/踢人/管理员/头像/改名/解散/退出（按 my_role 决定权限）
            row.setOnLongClickListener { groupManageDialog(gid, name, owner, myRole); true }
            b.groupsBox.addView(row)
        }
    }

    /** 群管理：拉人 / 二维码 / 踢人 / 管理员 / 头像 / 改名 / 解散 / 退出
     *  权限由服务端下发的 my_role 决定：owner 全部；admin 可踢普通成员；member 仅拉人/二维码/退出 */
    private fun groupManageDialog(gid: Int, name: String, owner: Int, myRole: String = "") {
        val myUid = b.tvMyUid.text.toString().toIntOrNull() ?: 0
        val isOwner = myRole == "owner" || (myRole.isEmpty() && myUid == owner)
        val canKick = isOwner || myRole == "admin"
        // 用 Pair(显示文案, 动作标识) 构造菜单，避免索引与分支错位（原来退出误走到解散）
        val actions = mutableListOf<Pair<String, String>>()
        actions.add("👥 批量拉好友进群" to "add")
        actions.add("🎫 群二维码（扫码入群）" to "qr")
        if (canKick) actions.add("🚫 踢出成员" to "kick")
        if (isOwner) {
            actions.add("🛡️ 设置/取消管理员" to "admin")
            actions.add("🖼️ 更换群头像" to "avatar")
            actions.add("✏️ 修改群名" to "rename")
            actions.add("💥 解散群聊" to "dissolve")
        } else {
            actions.add("🚪 退出群聊" to "leave")
        }
        val roleName = when { isOwner -> "群主"; myRole == "admin" -> "管理员"; else -> "群成员" }
        AlertDialog.Builder(this)
            .setTitle("$name（我是$roleName）")
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                when (actions[which].second) {
                    "add" -> showAddMemberDialog(gid)
                    "qr" -> showGroupQr(gid, name)
                    "kick" -> kickMemberDialog(gid, name)
                    "admin" -> manageAdminDialog(gid, name)
                    "avatar" -> { avatarGid = gid; avatarPicker.launch("image/*") }
                    "rename" -> renameGroupDialog(gid)
                    "dissolve" -> dissolveGroup(gid, name)
                    "leave" -> leaveGroup(gid, name)
                }
            }
            .show()
    }

    // 群头像更换（仅群主）：选图 → 上传 → 通知服务端
    private var avatarGid = 0
    private val avatarPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) uploadGroupAvatar(uri) }

    private fun uploadGroupAvatar(uri: android.net.Uri) {
        Toast.makeText(this, "上传群头像中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.upload(this@FriendsActivity, uri, "image/*")
            r.fold(onSuccess = { path ->
                ImClient.post("/api/group/avatar", mapOf("gid" to avatarGid, "avatar" to path)).collect { rr ->
                    rr.fold(
                        onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, "群头像已更新", Toast.LENGTH_SHORT).show(); loadAll() } },
                        onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                    )
                }
            }, onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, "上传失败：${e.message}", Toast.LENGTH_SHORT).show() } })
        }
    }

    /** 拉取群成员，供踢人/管理员选择（返回 uid、昵称、角色） */
    private data class GroupM(val uid: Int, val nick: String, val role: String)
    private fun loadGroupMembers(gid: Int, cb: (List<GroupM>, String) -> Unit) {
        appScope.launch {
            val out = mutableListOf<GroupM>()
            var myRole = ""
            ImClient.get("/api/group/members?gid=$gid").collect { r ->
                r.fold(onSuccess = { d ->
                    myRole = d.get("my_role")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    d.getAsJsonArray("items")?.forEach { el ->
                        val o = el.asJsonObject
                        out.add(GroupM(
                            o.get("uid").asInt,
                            o.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: "用户",
                            o.get("role")?.takeIf { !it.isJsonNull }?.asString ?: "member"))
                    }
                }, onFailure = {})
            }
            runOnUiThread { cb(out, myRole) }
        }
    }

    /** 踢出成员：群主可踢成员/管理员，管理员只能踢普通成员 */
    private fun kickMemberDialog(gid: Int, name: String) {
        loadGroupMembers(gid) { members, myRole ->
            val candidates = members.filter {
                it.role != "owner" && !(myRole == "admin" && it.role == "admin")
            }
            if (candidates.isEmpty()) {
                Toast.makeText(this, "没有可以踢出的成员", Toast.LENGTH_SHORT).show(); return@loadGroupMembers
            }
            val labels = candidates.map {
                (if (it.role == "admin") "🛡️ " else "") + "${it.nick}（${it.uid}）"
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("踢出成员 · $name")
                .setItems(labels) { _, which ->
                    val t = candidates[which]
                    AlertDialog.Builder(this).setTitle("确认踢出")
                        .setMessage("确定把「${t.nick}」移出群聊？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("踢出") { _, _ ->
                            appScope.launch {
                                ImClient.post("/api/group/kick", mapOf("gid" to gid, "uid" to t.uid)).collect { r ->
                                    r.fold(
                                        onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, "已踢出「${t.nick}」", Toast.LENGTH_SHORT).show(); loadAll() } },
                                        onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                                    )
                                }
                            }
                        }.show()
                }
                .setNegativeButton("取消", null).show()
        }
    }

    /** 任免管理员（仅群主）：对普通成员设为管理员，对管理员撤销 */
    private fun manageAdminDialog(gid: Int, name: String) {
        loadGroupMembers(gid) { members, _ ->
            val candidates = members.filter { it.role == "member" || it.role == "admin" }
            if (candidates.isEmpty()) {
                Toast.makeText(this, "还没有可管理的成员", Toast.LENGTH_SHORT).show(); return@loadGroupMembers
            }
            val labels = candidates.map {
                (if (it.role == "admin") "🛡️ 撤销「${it.nick}」的管理员" else "➕ 设「${it.nick}」为管理员")
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("管理员设置 · $name")
                .setItems(labels) { _, which ->
                    val t = candidates[which]
                    val on = if (t.role == "admin") 0 else 1
                    appScope.launch {
                        ImClient.post("/api/group/admin", mapOf("gid" to gid, "uid" to t.uid, "on" to on)).collect { r ->
                            r.fold(
                                onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, if (on == 1) "已设为管理员" else "已撤销管理员", Toast.LENGTH_SHORT).show(); loadAll() } },
                                onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                            )
                        }
                    }
                }
                .setNegativeButton("取消", null).show()
        }
    }

    private fun renameGroupDialog(gid: Int) {
        val et = EditText(this).apply { hint = "新的群名（20 字内）"; maxLines = 1 }
        AlertDialog.Builder(this)
            .setTitle("修改群名")
            .setView(et)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isEmpty()) return@setPositiveButton
                appScope.launch {
                    ImClient.post("/api/group/rename", mapOf("gid" to gid, "name" to t)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, "群名已改为「$t」", Toast.LENGTH_SHORT).show(); loadAll() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }.show()
    }

    private fun dissolveGroup(gid: Int, name: String) {
        AlertDialog.Builder(this).setTitle("解散群聊")
            .setMessage("确定解散「$name」？群聊记录将一并删除，无法恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("解散") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/group/dissolve", mapOf("gid" to gid)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, "群已解散", Toast.LENGTH_SHORT).show(); loadAll() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }.show()
    }

    private fun leaveGroup(gid: Int, name: String) {
        AlertDialog.Builder(this).setTitle("退出群聊")
            .setMessage("确定退出「$name」？")
            .setNegativeButton("取消", null)
            .setPositiveButton("退出") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/group/leave", mapOf("gid" to gid)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@FriendsActivity, "已退出群聊", Toast.LENGTH_SHORT).show(); loadAll() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                        )
                    }
                }
            }.show()
    }

    private fun renderFriends(arr: JsonArray?) {
        b.friendsBox.removeAllViews()
        if (arr == null || arr.size() == 0) {
            b.friendsBox.addView(row("还没有好友，点右上角加好友", null)); return
        }
        for (el in arr) {
            val o = el.asJsonObject
            val uid = o.get("uid").asInt
            val name = o.get("nickname").asString
            val remark = o.get("remark")?.takeIf { !it.isJsonNull }?.asString ?: ""
            // 显示名：有备注 → 备注（原昵称小字提示）；无备注 → 原昵称
            val dispName = if (remark.isNotBlank()) remark else name
            val nameLabel = if (remark.isNotBlank()) "$dispName（$name）" else dispName
            // 在线状态：🟢 在线 / 🍊 忙碌 / ⚪ 离线（隐身的用户显示离线）
            val online = o.get("online")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val busy = o.get("busy")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            lastOnline[uid] = online
            val stIcon = when { busy -> "🍊"; online -> "🟢"; else -> "⚪" }
            val stText = when { busy -> " · 忙碌"; online -> " · 在线"; else -> "" }
            // 聊天窗口标题也用备注（openChat 传备注名）
            val r = row("$stIcon  $nameLabel（$uid）$stText") {
                openChat("dm:$uid", dispName, uid)
            }
            // 长按好友：设置备注 / 查看资料 / 删除好友
            r.setOnLongClickListener {
                val opts = mutableListOf("📝 ${if (remark.isBlank()) "设置备注" else "修改备注「$remark」"}",
                    "👤 查看个人资料", "🗑 删除好友")
                AlertDialog.Builder(this)
                    .setTitle("$name（uid $uid）")
                    .setItems(opts.toTypedArray()) { _, which ->
                        when (which) {
                            0 -> showRemarkDialog(uid, name, remark)
                            1 -> startActivity(android.content.Intent(this, UserProfileActivity::class.java).putExtra("uid", uid))
                            2 -> confirmDeleteFriend(uid, name)
                        }
                    }.show()
                true
            }
            b.friendsBox.addView(r)
        }
    }

    /** 给好友设置备注（只影响自己看对方的称呼，双向独立） */
    private fun showRemarkDialog(uid: Int, name: String, cur: String) {
        val et = EditText(this).apply {
            hint = "给「$name」设置备注（20 字内）"; setText(cur); setSingleLine()
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 0, 48, 0) }
        box.addView(et)
        AlertDialog.Builder(this)
            .setTitle("好友备注")
            .setMessage("备注只保存在你们的友好关系里，对方看不到你写的备注")
            .setView(box)
            .setNegativeButton("取消", null)
            .setNeutralButton("清除备注") { _, _ -> saveRemark(uid, "") }
            .setPositiveButton("保存") { _, _ ->
                val t = et.text.toString().trim()
                if (t.length > 20) { Toast.makeText(this, "备注最多 20 字", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                saveRemark(uid, t)
            }
            .show()
    }

    private fun saveRemark(uid: Int, remark: String) {
        appScope.launch {
            ImClient.post("/api/friend/remark", mapOf("uid" to uid, "remark" to remark)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread {
                        Toast.makeText(this@FriendsActivity,
                            if (remark.isBlank()) "已清除备注" else "备注已保存「$remark」", Toast.LENGTH_SHORT).show()
                        loadAll()
                    } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message ?: "保存失败", Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    /** 主动删除好友（会一并清掉双方聊天记录，需二次确认） */
    private fun confirmDeleteFriend(uid: Int, name: String) {
        AlertDialog.Builder(this)
            .setTitle("删除好友")
            .setMessage("确定删除「$name」吗？\n删除后你们的聊天记录也会一并清空，且无法恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/friend/delete", mapOf("uid" to uid)).collect { r ->
                        r.fold(
                            onSuccess = {
                                runOnUiThread {
                                    Toast.makeText(this@FriendsActivity, "已删除好友 $name", Toast.LENGTH_SHORT).show()
                                    loadAll()
                                }
                            },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message ?: "删除失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun row(text: String, click: (() -> Unit)?): TextView {
        return TextView(this).apply {
            this.text = text
            setTextAppearance(this@FriendsActivity, R.style.TextBody)
            setPadding(0, 12, 0, 12)
            background = if (click != null) null else null
            if (click != null) {
                setTextColor(getColor(R.color.text_primary))
                setOnClickListener { click() }
            } else setTextColor(getColor(R.color.text_tertiary))
        }
    }

    private fun handleRequest(rid: Int, fromUid: Int, accept: Boolean) {
        appScope.launch {
            ImClient.post("/api/friend/handle", mapOf("id" to rid, "accept" to accept)).collect { r ->
                r.fold(
                    onSuccess = { Toast.makeText(this@FriendsActivity, if (accept) "已添加好友" else "已拒绝", Toast.LENGTH_SHORT).show(); loadAll() },
                    onFailure = { e -> Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() }
                )
            }
        }
    }

    private fun showAddDialog() {
        val et = EditText(this).apply { hint = "输入对方的 6 位编号"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 0, 48, 0) }
        box.addView(et)
        val cbAnon = android.widget.CheckBox(this).apply {
            text = "🕶 匿名添加（对方看不到我的昵称）"
            textSize = 13f
            setPadding(0, 12, 0, 0)
        }
        box.addView(cbAnon)
        AlertDialog.Builder(this)
            .setTitle("添加好友")
            .setMessage("让对方在「联系人」页查看他的编号，填在下面")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送请求") { _, _ ->
                val uid = et.text.toString().trim().toIntOrNull()
                if (uid == null) { Toast.makeText(this, "请输入 6 位数字编号", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val anon = if (cbAnon.isChecked) 1 else 0
                appScope.launch {
                    ImClient.post("/api/friend/request", mapOf("uid" to uid, "anonymous" to anon)).collect { r ->
                        r.fold(
                            onSuccess = { Toast.makeText(this@FriendsActivity, if (anon == 1) "已匿名发送好友请求" else "请求已发送", Toast.LENGTH_SHORT).show() },
                            onFailure = { e -> Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_LONG).show() }
                        )
                    }
                }
            }.show()
    }

    private fun createGroup() {
        val name = b.etGroupName.text.toString().trim()
        if (name.isEmpty()) { Toast.makeText(this, "请填群名", Toast.LENGTH_SHORT).show(); return }
        appScope.launch {
            ImClient.post("/api/group/create", mapOf("name" to name)).collect { r ->
                r.fold(
                    onSuccess = { b.etGroupName.text.clear(); Toast.makeText(this@FriendsActivity, "群已创建", Toast.LENGTH_SHORT).show(); loadAll() },
                    onFailure = { e -> Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() }
                )
            }
        }
    }

    /** 拉人进群：支持多选好友批量拉入，也可按编号添加 */
    private fun showAddMemberDialog(gid: Int) {
        AlertDialog.Builder(this)
            .setTitle("拉人进群")
            .setItems(arrayOf("👥 从好友列表多选（批量）", "🔢 按编号添加")) { _, which ->
                if (which == 0) multiPickFriends(gid) else addByUidDialog(gid)
            }.show()
    }

    /** 多选好友批量拉群 */
    private fun multiPickFriends(gid: Int) {
        appScope.launch {
            ImClient.get("/api/friends").collect { r ->
                r.fold(onSuccess = { d ->
                    val arr = d.getAsJsonArray("items") ?: return@fold
                    if (arr.size() == 0) {
                        runOnUiThread { Toast.makeText(this@FriendsActivity, "还没有好友可拉", Toast.LENGTH_SHORT).show() }
                        return@fold
                    }
                    val names = mutableListOf<String>(); val uids = mutableListOf<Int>()
                    for (el in arr) {
                        val o = el.asJsonObject
                        names.add("${o.get("nickname").asString}（${o.get("uid").asInt}）")
                        uids.add(o.get("uid").asInt)
                    }
                    val checked = BooleanArray(names.size)
                    runOnUiThread {
                        AlertDialog.Builder(this@FriendsActivity)
                            .setTitle("勾选好友批量拉群（可多选）")
                            .setMultiChoiceItems(names.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
                            .setNegativeButton("取消", null)
                            .setPositiveButton("拉入群聊") { _, _ ->
                                val picked = uids.filterIndexed { i, _ -> checked[i] }
                                if (picked.isEmpty()) { Toast.makeText(this@FriendsActivity, "请先勾选好友", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                                appScope.launch {
                                    ImClient.post("/api/group/add_batch",
                                        mapOf("gid" to gid, "uids" to picked)).collect { rr ->
                                        rr.fold(
                                            onSuccess = { dd ->
                                                runOnUiThread {
                                                    Toast.makeText(this@FriendsActivity, "已拉入 ${dd.get("added")?.asInt ?: 0} 位好友", Toast.LENGTH_SHORT).show()
                                                    loadAll()
                                                }
                                            },
                                            onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                                        )
                                    }
                                }
                            }
                            .show()
                    }
                }, onFailure = {})
            }
        }
    }

    /** 按编号添加群成员 */
    private fun addByUidDialog(gid: Int) {
        val et = EditText(this).apply { hint = "好友的 6 位编号"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        AlertDialog.Builder(this)
            .setTitle("按编号拉人进群")
            .setView(et)
            .setNegativeButton("取消", null)
            .setPositiveButton("拉入") { _, _ ->
                val uid = et.text.toString().trim().toIntOrNull() ?: return@setPositiveButton
                appScope.launch {
                    ImClient.post("/api/group/add", mapOf("gid" to gid, "uid" to uid)).collect { r ->
                        r.fold(
                            onSuccess = { Toast.makeText(this@FriendsActivity, "已拉入", Toast.LENGTH_SHORT).show(); loadAll() },
                            onFailure = { e -> Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
            }.show()
    }

    /** 群二维码：展示给好友扫码入群 */
    private fun showGroupQr(gid: Int, name: String) {
        appScope.launch {
            ImClient.post("/api/group/qrcode", mapOf("gid" to gid)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val code = d.get("invite_code")?.asString ?: ""
                        if (code.isBlank()) { Toast.makeText(this@FriendsActivity, "群码生成失败", Toast.LENGTH_SHORT).show(); return@fold }
                        val content = "applechat:group:$gid:$code"
                        val box = LinearLayout(this@FriendsActivity).apply {
                            orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
                            setPadding(48, 32, 48, 16)
                        }
                        box.addView(android.widget.ImageView(this@FriendsActivity).apply {
                            setImageBitmap(QrHelper.make(content, 720))
                        }, LinearLayout.LayoutParams(600, 600))
                        box.addView(TextView(this@FriendsActivity).apply {
                            text = "「$name」群码\n好友扫码即可加入群聊"
                            gravity = android.view.Gravity.CENTER; textSize = 13f; setPadding(0, 20, 0, 0)
                        })
                        runOnUiThread {
                            AlertDialog.Builder(this@FriendsActivity)
                                .setTitle("🎫 群二维码")
                                .setView(box)
                                .setPositiveButton("完成", null).show()
                        }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@FriendsActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun openChat(room: String, name: String, peerUid: Int = 0) {
        val i = Intent(this, ChatActivity::class.java)
            .putExtra("room", room).putExtra("title", name).putExtra("peer_uid", peerUid)
        startActivity(i)
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
