package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityUserProfileBinding
import kotlinx.coroutines.launch

/** 查看好友的个人资料：头像/昵称/编号/在线状态/个性签名 + TA 的朋友圈 */
class UserProfileActivity : AppCompatActivity() {

    private lateinit var b: ActivityUserProfileBinding
    private var uid = 0
    private var pastNames: List<String> = emptyList()   // 曾用名（服务端新→旧，展示反转）
    private var pastExpanded = false                    // 折叠状态：默认收起

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityUserProfileBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        uid = intent.getIntExtra("uid", 0)
        if (uid == 0) { finish(); return }
        load()
        // 添加好友：默认实名（非匿名）发送，对方能看到我的昵称和头像
        b.btnAddFriend.setOnClickListener { sendFriendRequest(0) }

        b.btnMoments.setOnClickListener {
            startActivity(android.content.Intent(this, MomentsActivity::class.java)
                .putExtra("uid", uid))
        }
        // 曾用名：点击折叠/展开
        b.tvPastNames.setOnClickListener {
            pastExpanded = !pastExpanded
            renderPastNames()
        }
    }

    /** 曾用名折叠渲染：收起显示「曾用名 N 个 ▾」，展开显示全部历史（旧 → 新） */
    private fun renderPastNames() {
        val tv = b.tvPastNames
        if (pastNames.isEmpty()) {
            tv.visibility = View.GONE
            return
        }
        val ordered = pastNames.asReversed()
        tv.visibility = View.VISIBLE
        if (pastExpanded) {
            tv.text = buildString {
                append("曾用名（${ordered.size}）\n")
                ordered.forEachIndexed { i, n -> append("${i + 1}. $n\n") }
                append("收起 ▴")
            }
        } else {
            tv.text = "曾用名 ${ordered.size} 个 ▾"
        }
    }

    private fun sendFriendRequest(anon: Int) {
        b.btnAddFriend.isEnabled = false
        appScope.launch {
            ImClient.post("/api/friend/request", mapOf("uid" to uid, "anonymous" to anon)).collect { r ->
                r.fold(
                    onSuccess = {
                        runOnUiThread {
                            Toast.makeText(this@UserProfileActivity,
                                if (anon == 1) "已匿名发送好友申请 🕶" else "好友申请已发送 ✅", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread {
                            b.btnAddFriend.isEnabled = true
                            Toast.makeText(this@UserProfileActivity, e.message ?: "发送失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }

    private fun load() {
        appScope.launch {
            ImClient.get("/api/user?uid=$uid").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            b.tvNick.text = d.get("nickname")?.asString ?: "用户"
                            // 曾用名：折叠展示（点击展开全部历史，旧→新）
                            pastNames = d.getAsJsonArray("past_names")?.mapNotNull { el ->
                                el.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
                            } ?: emptyList()
                            renderPastNames()
                            b.tvUid.text = "编号 $uid"
                            val online = d.get("online")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            b.tvOnline.text = if (online) "🟢 当前在线" else "⚪ 离线"
                            val bio = d.get("bio")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            b.tvBio.text = if (bio.isBlank()) "这个人很神秘，什么都没写～" else "「$bio」"
                            val avatar = d.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: ""
                            if (avatar.startsWith("/f/")) {
                                b.tvAvatar.visibility = View.GONE
                                b.ivAvatar.visibility = View.VISIBLE
                                val key = "up:$avatar"
                                b.ivAvatar.tag = key
                                MediaHelper.loadBitmap(avatar, 240) { bmp ->
                                    if (b.ivAvatar.tag == key && bmp != null) b.ivAvatar.setImageBitmap(AvatarHelper.circle(bmp))
                                }
                            } else {
                                b.ivAvatar.visibility = View.GONE
                                b.tvAvatar.visibility = View.VISIBLE
                                b.tvAvatar.text = avatar.ifBlank { "🐱" }
                            }
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { Toast.makeText(this@UserProfileActivity, e.message, Toast.LENGTH_SHORT).show() }
                    }
                )
            }
        }
    }
}
