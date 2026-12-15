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
import com.example.applechat.databinding.ActivityMomentsBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 朋友圈：好友可见，点赞 + 评论，云端存储 */
class MomentsActivity : AppCompatActivity() {

    private lateinit var b: ActivityMomentsBinding
    private lateinit var adapter: MomentsAdapter
    private val items = mutableListOf<Moment>()
    private var myUid = 0
    private var composeImage = ""
    private var onlyUid = 0   // >0 = 只看某位好友的空间（从 TA 的资料页进入）

    data class Moment(
        val id: Int, val uid: Int, val nick: String, val avatar: String,
        val content: String, val image: String, val ts: Long,
        val likes: List<Like>, val comments: List<Comment>,
        val anonymous: Boolean = false, val sealed: String = ""
    )
    data class Like(val uid: Int, val nick: String)
    data class Comment(val id: Int, val uid: Int, val nick: String, val content: String)

    private val imgPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadImage(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMomentsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)
        b.btnBack.setOnClickListener { finish() }
        onlyUid = intent.getIntExtra("uid", 0)
        if (onlyUid > 0) {
            // 浏览好友空间：隐藏发布入口
            b.btnCompose.visibility = View.GONE
        }
        b.btnCompose.setOnClickListener { composeDialog() }
        adapter = MomentsAdapter(items, ::myUid,
            onLike = { m -> toggleLike(m) },
            onComment = { m -> commentDialog(m) },
            onDelete = { m -> deleteMoment(m) })
        b.rvMoments.layoutManager = LinearLayoutManager(this)
        b.rvMoments.adapter = adapter
        load()
    }

    override fun onResume() { super.onResume(); ThemeHelper.applyGlobalBackground(this, b.root); load() }

    private fun load() {
        appScope.launch {
            val path = if (onlyUid > 0) "/api/moments?uid=$onlyUid" else "/api/moments"
            ImClient.get(path).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        myUid = d.get("my_uid")?.asInt ?: 0
                        val arr = d.getAsJsonArray("items")
                        val list = mutableListOf<Moment>()
                        arr?.forEach { el ->
                            val o = el.asJsonObject
                            val likes = o.getAsJsonArray("likes")?.map { l ->
                                val lo = l.asJsonObject
                                Like(lo.get("uid").asInt, lo.get("nick")?.takeIf { !it.isJsonNull }?.asString ?: "")
                            } ?: emptyList()
                            val comments = o.getAsJsonArray("comments")?.map { c ->
                                val co = c.asJsonObject
                                Comment(co.get("id").asInt, co.get("uid").asInt,
                                    co.get("nick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                    co.get("content").asString)
                            } ?: emptyList()
                            list.add(Moment(
                                o.get("id").asInt, o.get("uid")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                o.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("avatar")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("content")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("image")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                o.get("created_at").asLong, likes, comments,
                                o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt == 1,
                                o.get("sealed")?.takeIf { !it.isJsonNull }?.asString ?: ""))
                        }
                        runOnUiThread {
                            items.clear(); items.addAll(list)
                            // E2E 匿名动态：服务端抹掉了真实身份，本人用本地密钥解 sealed 认领
                            items.forEachIndexed { idx, m ->
                                if (m.anonymous && m.sealed.isNotBlank() &&
                                    CryptoHelper.isMine(this@MomentsActivity, m.sealed, myUid)) {
                                    items[idx] = m.copy(uid = myUid)
                                }
                            }
                            adapter.notifyDataSetChanged()
                            b.tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                            b.rvMoments.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { Toast.makeText(this@MomentsActivity, e.message, Toast.LENGTH_SHORT).show() }
                    }
                )
            }
        }
    }

    // ---- 发布 ----
    private fun composeDialog() {
        composeImage = ""
        val et = EditText(this).apply { hint = "分享点什么…"; minLines = 3 }
        val img = TextView(this).apply { text = "📷 添加配图"; setTextColor(getColor(R.color.accent)); textSize = 13f; setPadding(0, 16, 0, 0) }
        img.setOnClickListener { imgPicker.launch("image/*") }
        val anon = android.widget.CheckBox(this).apply { text = "🫥 匿名发布（其他人看不到昵称）"; textSize = 13f; setPadding(0, 20, 0, 0) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 32, 64, 0)
            addView(et); addView(img); addView(anon)
        }
        AlertDialog.Builder(this)
            .setTitle("发布朋友圈")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发布") { _, _ ->
                val content = et.text.toString().trim()
                if (content.isBlank() && composeImage.isBlank()) {
                    Toast.makeText(this, "写点什么或加张图吧", Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                appScope.launch {
                    val body = HashMap<String, Any?>()
                    body["content"] = content
                    body["image"] = composeImage
                    body["anonymous"] = if (anon.isChecked) 1 else 0
                    if (anon.isChecked) {
                        // E2E 匿名：真实身份本地加密上传，服务端不可解
                        val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                        val myId = getSharedPreferences("auth", MODE_PRIVATE).getInt("uid", 0)
                        body["sealed"] = CryptoHelper.seal(this@MomentsActivity, CryptoHelper.identityPayload(myId, nick))
                    }
                    ImClient.post("/api/moments/add", body).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { load(); Toast.makeText(this@MomentsActivity, "已发布 🌈", Toast.LENGTH_SHORT).show() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@MomentsActivity, "发布失败：${e.message}", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun uploadImage(uri: Uri) {
        Toast.makeText(this, "上传配图中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadImageAuto(this@MomentsActivity, uri)
            r.fold(
                onSuccess = { path -> composeImage = path
                    runOnUiThread {
                        Toast.makeText(this@MomentsActivity, "配图已就绪，点「发布」完成", Toast.LENGTH_SHORT).show()
                        MediaHelper.showPreview(this@MomentsActivity, path, false)
                    } },
                onFailure = { e -> runOnUiThread { Toast.makeText(this@MomentsActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() } }
            )
        }
    }

    private fun toggleLike(m: Moment) {
        appScope.launch {
            ImClient.post("/api/moments/like", mapOf("id" to m.id)).collect { _ -> load() }
        }
    }

    private fun commentDialog(m: Moment) {
        val et = EditText(this).apply { hint = "友善评论…"; maxLines = 3 }
        AlertDialog.Builder(this)
            .setTitle("评论 @${m.nick}")
            .setView(et)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isEmpty()) return@setPositiveButton
                appScope.launch {
                    ImClient.post("/api/moments/comment", mapOf("id" to m.id, "content" to t)).collect { _ -> load() }
                }
            }
            .show()
    }

    private fun deleteMoment(m: Moment) {
        AlertDialog.Builder(this).setTitle("删除动态")
            .setMessage("删除这条朋友圈？点赞和评论也会一起删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/moments/del", mapOf("id" to m.id)).collect { _ -> load() }
                }
            }.show()
    }

    // ---- 列表 ----
    class MomentsAdapter(
        private val items: List<Moment>,
        private val myUid: () -> Int,
        val onLike: (Moment) -> Unit,
        val onComment: (Moment) -> Unit,
        val onDelete: (Moment) -> Unit
    ) : RecyclerView.Adapter<MomentsAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvAvatar: TextView = v.findViewById(R.id.tvAvatar)
            val ivAvatar: android.widget.ImageView = v.findViewById(R.id.ivAvatar)
            val tvNick: TextView = v.findViewById(R.id.tvNick)
            val tvTime: TextView = v.findViewById(R.id.tvTime)
            val tvContent: TextView = v.findViewById(R.id.tvContent)
            val ivImage: android.widget.ImageView = v.findViewById(R.id.ivImage)
            val tvLikes: TextView = v.findViewById(R.id.tvLikes)
            val commentsBox: LinearLayout = v.findViewById(R.id.commentsBox)
            val btnLike: TextView = v.findViewById(R.id.btnLike)
            val btnComment: TextView = v.findViewById(R.id.btnComment)
            val btnDel: TextView = v.findViewById(R.id.btnDel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_moment, parent, false))

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = items[pos]
            val ctx = h.itemView.context
            // 头像
            if (m.avatar.startsWith("/f/")) {
                h.tvAvatar.visibility = View.GONE
                h.ivAvatar.visibility = View.VISIBLE
                val key = "mo:${m.avatar}"
                h.ivAvatar.tag = key
                MediaHelper.loadBitmap(m.avatar, 120) { bmp ->
                    if (h.ivAvatar.tag == key && bmp != null) h.ivAvatar.setImageBitmap(AvatarHelper.circle(bmp))
                }
            } else {
                h.ivAvatar.visibility = View.GONE
                h.tvAvatar.visibility = View.VISIBLE
                h.tvAvatar.text = m.avatar.ifBlank { "🐱" }
            }
            h.tvNick.text = m.nick
            h.tvTime.text = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(m.ts * 1000))
            h.tvContent.visibility = if (m.content.isBlank()) View.GONE else View.VISIBLE
            h.tvContent.text = m.content
            // 配图
            if (m.image.startsWith("/f/")) {
                h.ivImage.visibility = View.VISIBLE
                val key = "mi:${m.image}"
                h.ivImage.tag = key
                MediaHelper.loadBitmap(m.image, 720) { bmp ->
                    if (h.ivImage.tag == key && bmp != null) h.ivImage.setImageBitmap(bmp)
                }
                h.ivImage.setOnClickListener { MediaHelper.showLargeImage(ctx, m.image) }
            } else h.ivImage.visibility = View.GONE
            // 点赞行
            if (m.likes.isNotEmpty()) {
                h.tvLikes.visibility = View.VISIBLE
                val likedMe = m.likes.any { it.uid == myUid() }
                h.tvLikes.text = (if (likedMe) "❤️ " else "👍 ") + m.likes.joinToString("、") { it.nick.ifBlank { "好友" } }
                    .let { if (it.length > 40) it.take(40) + "…" else it } + " 觉得赞"
            } else h.tvLikes.visibility = View.GONE
            // 评论
            h.commentsBox.removeAllViews()
            if (m.comments.isNotEmpty()) {
                h.commentsBox.visibility = View.VISIBLE
                m.comments.forEach { c ->
                    val tv = TextView(ctx).apply {
                        text = "${c.nick.ifBlank { "好友" }}：${c.content}"
                        textSize = 12f
                        setTextColor(ctx.getColor(R.color.text_primary))
                        setPadding(0, 4, 0, 4)
                    }
                    h.commentsBox.addView(tv)
                }
            } else h.commentsBox.visibility = View.GONE
            // 按钮
            val likedMe = m.likes.any { it.uid == myUid() }
            h.btnLike.text = if (likedMe) "❤️ 已赞" else "👍 点赞"
            h.btnLike.setTextColor(if (likedMe) Color.parseColor("#FF3B30") else ctx.getColor(R.color.accent))
            h.btnLike.setOnClickListener { onLike(m) }
            h.btnComment.setOnClickListener { onComment(m) }
            h.btnDel.visibility = if (m.uid == myUid()) View.VISIBLE else View.GONE
            h.btnDel.setOnClickListener { onDelete(m) }
        }

        override fun getItemCount() = items.size
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
