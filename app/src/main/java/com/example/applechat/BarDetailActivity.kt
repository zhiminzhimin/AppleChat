package com.example.applechat

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.applechat.databinding.ActivityBarDetailBinding
import kotlinx.coroutines.launch

/**
 * 吧详情：渐变横幅 + 帖子 / 问答 双板块。
 * · 所有人可发帖/提问（可勾选匿名，匿名身份用本地密钥端到端加密，服务端无法关联真人）
 * · 新帖/新问题先待审：吧主审核通过后大家可见
 * · 问答：已通过的问题任何人可回答
 * · 吧主：待审项显示「通过/拒绝」，右上角「⚙ 管理」可改吧名/简介、注销吧
 */
class BarDetailActivity : AppCompatActivity() {

    private lateinit var b: ActivityBarDetailBinding
    private var barId = 0
    private var barName = ""
    private var isOwner = false
    private var myUid = 0
    private var tab = 0   // 0=帖子 1=问答

    private data class Item(
        val id: Int, val nick: String, val content: String, val mine: Boolean,
        val status: Int, val sealed: String, val anonymous: Boolean,
        val answers: List<Ans> = emptyList(),
        val comments: List<Cmt> = emptyList())
    private data class Ans(val id: Int, val uid: Int, val nick: String, val content: String)
    private data class Cmt(
        val id: Int, val uid: Int, val nick: String, val content: String,
        val replyTo: Int, val replyNick: String, val anonymous: Boolean, val sealed: String)

    private val items = mutableListOf<Item>()
    private lateinit var adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>

    // 与 BarActivity 一致的渐变配色
    private val barColors = arrayOf(
        "#6C5CE7" to "#4834D4", "#0984E3" to "#0A6FC2",
        "#00B894" to "#009B7D", "#E17055" to "#C75B44",
        "#E389A4" to "#C96C88", "#4FB89A" to "#3D9E82",
        "#9B6FC0" to "#7E56A0", "#F0932B" to "#D67E15")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBarDetailBinding.inflate(layoutInflater)
        setContentView(b.root)

        barId = intent.getIntExtra("bar_id", 0)
        barName = intent.getStringExtra("bar_name") ?: "吧"
        myUid = getSharedPreferences("auth", MODE_PRIVATE).getInt("uid", 0)
        b.btnBack.setOnClickListener { finish() }
        b.tabPosts.setOnClickListener { switchTab(0) }
        b.tabQa.setOnClickListener { switchTab(1) }
        b.btnNew.setOnClickListener { showPublishDialog() }
        b.btnManage.setOnClickListener { showManageDialog() }
        b.tvBannerName.text = barName

        // 横幅渐变与吧列表一致
        val (c1, c2) = barColors[(barId % barColors.size).coerceAtLeast(0)]
        b.bannerBox.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(c1), Color.parseColor(c2)))
        b.btnNew.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(c1), Color.parseColor(c2)))

        adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, vt: Int): RecyclerView.ViewHolder {
                val card = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = parent.context.getDrawable(R.drawable.bg_bar_card)
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { setMargins(dp(16), dp(4), dp(16), dp(8)) }
                }
                val head = TextView(parent.context).apply { textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(parent.context.getColor(R.color.accent)) }
                val body = TextView(parent.context).apply {
                    textSize = 15f; setPadding(0, dp(6), 0, 0); setTextColor(parent.context.getColor(R.color.text_primary))
                }
                val ans = TextView(parent.context).apply {
                    textSize = 14f; setPadding(dp(12), dp(10), 0, 0); setTextColor(parent.context.getColor(R.color.accent))
                }
                val statusTag = TextView(parent.context).apply { textSize = 11f; setPadding(0, dp(8), 0, 0); setTextColor(parent.context.getColor(R.color.text_secondary)) }
                val actRow = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
                    setPadding(0, dp(8), 0, 0)
                }
                val commentBox = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                card.addView(head); card.addView(body); card.addView(ans); card.addView(statusTag); card.addView(actRow); card.addView(commentBox)
                card.tag = arrayOf<View>(head, body, ans, statusTag, actRow, commentBox)
                return object : RecyclerView.ViewHolder(card) {}
            }
            override fun getItemCount() = items.size
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
                val it = items[pos]
                val views = h.itemView.tag as Array<View>
                val head = views[0] as TextView
                val body = views[1] as TextView
                val ans = views[2] as TextView
                val statusTag = views[3] as TextView
                val actRow = views[4] as LinearLayout
                val commentBox = views[5] as LinearLayout
                val ctx = h.itemView.context
                actRow.removeAllViews()
                commentBox.removeAllViews()
                ans.visibility = if (it.answers.isNotEmpty()) View.VISIBLE else View.GONE

                val mineE2E = it.anonymous && it.sealed.isNotBlank() && CryptoHelper.isMine(ctx, it.sealed, myUid)
                val statusLabel = when (it.status) {
                    0 -> if (isOwner) "⏳ 待审核" else "⏳ 审核中，通过后大家可见"
                    2 -> "🚫 已被吧主拒绝"
                    else -> ""
                }

                head.text = buildString {
                    append(it.nick)
                    if (it.mine || mineE2E) append(" ·我")
                }
                if (tab == 0) {
                    body.text = it.content
                } else {
                    body.text = "❓ ${it.content}"
                    ans.text = buildString {
                        append("${it.answers.size} 个回答")
                        for (a in it.answers) {
                            append("\n💬 ${a.nick}：${a.content}")
                            // 回答可删除：答主本人或吧主（长按该行进入删除）
                            if ((a.uid > 0 && a.uid == myUid) || isOwner) append("  [长按删除]")
                        }
                    }
                }
                statusTag.text = statusLabel
                statusTag.visibility = if (statusLabel.isEmpty()) View.GONE else View.VISIBLE

                // 问答：长按回答区 → 选择删除某条回答（答主或吧主可删）
                if (tab == 1 && it.answers.isNotEmpty()) {
                    val deletable = it.answers.filter { a -> (a.uid > 0 && a.uid == myUid) || isOwner }
                    if (deletable.isNotEmpty()) {
                        ans.setOnLongClickListener {
                            val labels = deletable.mapIndexed { _, a -> "💬 ${a.nick}：${a.content.take(24)}" }
                            AlertDialog.Builder(ctx)
                                .setTitle("选择要删除的回答")
                                .setItems(labels.toTypedArray()) { _, w ->
                                    val target = deletable[w]
                                    AlertDialog.Builder(ctx)
                                        .setTitle("删除回答")
                                        .setMessage("删除「${target.nick}」的这条回答？")
                                        .setNegativeButton("取消", null)
                                        .setPositiveButton("删除") { _, _ -> delAnswer(target.id) }
                                        .show()
                                }
                                .setNegativeButton("取消", null)
                                .show()
                            true
                        }
                    } else ans.setOnLongClickListener(null)
                } else ans.setOnLongClickListener(null)

                fun chip(label: String, color: Int, fn: () -> Unit) = TextView(ctx).apply {
                    text = label; textSize = 12f; setTextColor(color)
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#15000000") or (0x00000000))
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(1), color)
                    }
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
                    setOnClickListener { fn() }
                }

                if (tab == 0 && it.status == 1) {
                    // 已通过的帖子：所有人可评论（评论/回复/删除见下方评论区）
                    actRow.addView(chip("💬 评论 ${it.comments.size}", ctx.getColor(R.color.accent)) { showCommentDialog(it, null) })
                }
                if (isOwner && it.status == 0) {
                    if (tab == 0) {
                        actRow.addView(chip("✅ 通过", 0xFF27AE60.toInt()) { review(it.id, "approve") })
                        actRow.addView(chip("❌ 拒绝", 0xFFFF3B30.toInt()) { review(it.id, "reject") })
                        actRow.addView(chip("🗑 删除", 0xFFFF3B30.toInt()) { delPost(it.id) })
                    } else {
                        actRow.addView(chip("✅ 通过", 0xFF27AE60.toInt()) { qaReview(it.id, "approve") })
                        actRow.addView(chip("❌ 拒绝", 0xFFFF3B30.toInt()) { qaReview(it.id, "reject") })
                    }
                } else if (tab == 1 && it.status == 1) {
                    // 多人回答：不限条数，任何人随时可追加
                    actRow.addView(chip("✍️ 回答", 0xFF0984E3.toInt()) { showAnswerDialog(it) })
                } else if (tab == 0 && (it.mine || mineE2E || isOwner)) {
                    // 帖子本人（含 E2E 匿名本人）或吧主可删除帖子
                    actRow.addView(chip("🗑 删除", 0xFFFF3B30.toInt()) { delPost(it.id) })
                }

                // ---- 帖子评论区 ----
                if (tab == 0 && it.comments.isNotEmpty()) {
                    val postMine = it.mine || mineE2E   // 楼主本人（含匿名 E2E）
                    val thePost = it                    // 捕获帖子，避免 lambda 内 it 被遮蔽
                    for (cm in it.comments) {
                        val cmMine = (cm.uid > 0 && cm.uid == myUid) ||
                                (cm.anonymous && cm.sealed.isNotBlank() && CryptoHelper.isMine(ctx, cm.sealed, myUid))
                        val canDel = cmMine || postMine || isOwner
                        val line = TextView(ctx).apply {
                            textSize = 13f
                            setTextColor(ctx.getColor(R.color.text_primary))
                            setPadding(dp(8), dp(7), dp(8), dp(7))
                            background = GradientDrawable().apply {
                                setColor(ctx.getColor(R.color.surface_2))
                                cornerRadius = dp(8).toFloat()
                            }
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) }
                            val who = cm.nick + (if (cmMine) " ·我" else "")
                            val target = if (cm.replyTo > 0 && cm.replyNick.isNotBlank()) " 回复 @${cm.replyNick}" else ""
                            text = "$who$target：${cm.content}" + (if (canDel) "   长按删除" else "")
                            // 点击评论 → 回复
                            setOnClickListener { showCommentDialog(thePost, cm) }
                            // 长按 → 删除（评论者本人 / 楼主 / 吧主）
                            if (canDel) setOnLongClickListener {
                                AlertDialog.Builder(ctx)
                                    .setTitle("删除评论")
                                    .setMessage("删除「${cm.nick}」的这条评论？${if (cm.replyTo > 0) "\n其下的回复也会一并删除" else ""}")
                                    .setNegativeButton("取消", null)
                                    .setPositiveButton("删除") { _, _ -> delComment(cm.id) }
                                    .show()
                                true
                            }
                        }
                        commentBox.addView(line)
                    }
                }
            }
        }
        b.rvContent.layoutManager = LinearLayoutManager(this)
        b.rvContent.adapter = adapter
        switchTab(0)
    }

    override fun onResume() { super.onResume(); load() }

    private fun statusText(s: Int) = when (s) { 0 -> "待审"; 2 -> "被拒"; else -> "已通过" }

    private fun switchTab(t: Int) {
        tab = t
        val sel = getColor(R.color.accent)
        val norm = getColor(R.color.text_secondary)
        fun style(tv: TextView, on: Boolean) {
            tv.setTextColor(if (on) sel else norm)
            tv.setBackgroundResource(if (on) R.drawable.bg_tab_selected else R.drawable.bg_tab_normal)
            tv.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        style(b.tabPosts, t == 0)
        style(b.tabQa, t == 1)
        b.btnNew.text = if (t == 0) "＋ 发布新帖" else "＋ 提出问题"
        load()
    }

    private fun load() {
        val path = if (tab == 0) "/api/bar/posts?bar_id=$barId" else "/api/bar/qa?bar_id=$barId"
        appScope.launch {
            ImClient.get(path).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            isOwner = d.get("is_owner")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                            // 横幅信息（来自 posts 接口的 bar 字段）
                            val barObj = d.getAsJsonObject("bar")
                            if (barObj != null) {
                                b.tvBannerName.text = barObj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: barName
                                val intro = barObj.get("intro")?.takeIf { !it.isJsonNull }?.asString ?: ""
                                b.tvBannerIntro.text = intro.ifBlank { "这个吧还没有简介" }
                            }
                            b.tvBannerMeta.text = "${items.size} 条 · ${if (isOwner) "你是吧主" else "共建社区"}"
                            b.btnManage.visibility = if (isOwner) View.VISIBLE else View.GONE
                            items.clear()
                            val arr = d.getAsJsonArray("items")
                            if (arr != null) for (el in arr) {
                                val o = el.asJsonObject
                                fun s(k: String) = o.get(k)?.takeIf { !it.isJsonNull }?.asString ?: ""
                                // 多人回答列表（服务端 answers 数组，带 id 供删除）
                                val ansList = o.getAsJsonArray("answers")?.map { a ->
                                    val ao = a.asJsonObject
                                    Ans(ao.get("id")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                        ao.get("uid")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                        ao.get("nick")?.takeIf { !it.isJsonNull }?.asString ?: "",
                                        ao.get("content")?.takeIf { !it.isJsonNull }?.asString ?: "")
                                } ?: emptyList()
                                // 帖子评论列表（服务端 comments 数组，带回复目标）
                                val cmtList = o.getAsJsonArray("comments")?.map { cm ->
                                    val co = cm.asJsonObject
                                    fun cs(k: String) = co.get(k)?.takeIf { !it.isJsonNull }?.asString ?: ""
                                    Cmt(co.get("id")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                        co.get("uid")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                        cs("nick"), cs("content"),
                                        co.get("reply_to")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                                        cs("reply_nick"),
                                        (co.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt ?: 0) == 1,
                                        cs("sealed"))
                                } ?: emptyList()
                                items.add(Item(
                                    // 帖子字段是 content，问答字段是 question（服务端约定不同）
                                    o.get("id").asInt, s("nick"),
                                    s("question").ifBlank { s("content") },
                                    o.get("mine")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                                    o.get("status")?.takeIf { !it.isJsonNull }?.asInt ?: 1,
                                    s("sealed"), (o.get("anonymous")?.takeIf { !it.isJsonNull }?.asInt ?: 0) == 1,
                                    ansList, cmtList))
                            }
                            adapter.notifyDataSetChanged()
                        }
                    },
                    onFailure = { e -> runOnUiThread {
                        Toast.makeText(this@BarDetailActivity, "加载失败：${e.message}", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    /** 吧主管理：改吧名/简介、注销吧 */
    private fun showManageDialog() {
        val opts = arrayOf("✏️ 修改吧名 / 简介", "🗑 注销这个吧")
        AlertDialog.Builder(this)
            .setTitle("管理「$barName」")
            .setItems(opts) { _, which ->
                if (which == 0) showEditDialog() else confirmDissolve()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showEditDialog() {
        val etName = EditText(this).apply { setText(barName); setSingleLine() }
        val etIntro = EditText(this).apply { hint = "一句话简介"; setSingleLine() }
        // 预填当前简介
        val cur = b.tvBannerIntro.text.toString()
        if (cur.isNotBlank() && cur != "这个吧还没有简介") etIntro.setText(cur)
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0)
            addView(etName); addView(etIntro, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        AlertDialog.Builder(this)
            .setTitle("修改吧信息")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.length < 2) { Toast.makeText(this, "吧名至少 2 个字", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                appScope.launch {
                    ImClient.post("/api/bar/update", mapOf("bar_id" to barId, "name" to name, "intro" to etIntro.text.toString().trim())).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                barName = name
                                Toast.makeText(this@BarDetailActivity, "已保存 ✅", Toast.LENGTH_SHORT).show()
                                load()
                            } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@BarDetailActivity, e.message ?: "保存失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun confirmDissolve() {
        AlertDialog.Builder(this)
            .setTitle("⚠️ 注销「$barName」")
            .setMessage("注销后吧内所有帖子和问答将永久删除，无法恢复。确定要注销吗？")
            .setNegativeButton("取消", null)
            .setPositiveButton("永久注销") { _, _ ->
                appScope.launch {
                    ImClient.post("/api/bar/dissolve", mapOf("bar_id" to barId)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                Toast.makeText(this@BarDetailActivity, "吧已注销", Toast.LENGTH_SHORT).show()
                                finish()
                            } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@BarDetailActivity, e.message ?: "操作失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    /** 发帖 / 提问（含匿名 E2E 加密） */
    private fun showPublishDialog() {
        val isPost = tab == 0
        val et = EditText(this).apply {
            hint = if (isPost) "说点什么吧…" else "想问大家什么？"
            minLines = 3; gravity = Gravity.TOP
        }
        val anon = android.widget.CheckBox(this).apply {
            text = "🫥 匿名（端到端加密身份，服务端也无法知道你是谁）"; textSize = 12f
            setPadding(0, dp(10), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0)
            addView(et); addView(anon)
        }
        AlertDialog.Builder(this)
            .setTitle(if (isPost) "发帖到「$barName」" else "在「$barName」提问")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("提交") { _, _ ->
                val content = et.text.toString().trim()
                if (content.isBlank()) { Toast.makeText(this, "内容不能为空", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val body = HashMap<String, Any?>()
                body["bar_id"] = barId
                // 发帖字段是 content，提问字段是 question（服务端约定不同）
                body[if (isPost) "content" else "question"] = content
                if (anon.isChecked) {
                    body["anonymous"] = 1
                    // E2E：真实身份用本地密钥加密上传，服务端只存密文
                    val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                    body["sealed"] = CryptoHelper.seal(this, CryptoHelper.identityPayload(myUid, nick))
                }
                val path = if (isPost) "/api/bar/post" else "/api/bar/ask"
                appScope.launch {
                    ImClient.post(path, body).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                Toast.makeText(this@BarDetailActivity,
                                    if (isOwner) "已提交" else "已提交，等吧主审核通过后展示", Toast.LENGTH_SHORT).show()
                                load()
                            } },
                            onFailure = { e -> runOnUiThread {
                                Toast.makeText(this@BarDetailActivity, e.message ?: "提交失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun showAnswerDialog(q: Item) {
        val et = EditText(this).apply { hint = "写下你的回答…"; minLines = 2; gravity = Gravity.TOP }
        AlertDialog.Builder(this)
            .setTitle("回答「${q.content.take(20)}」")
            .setView(et)
            .setNegativeButton("取消", null)
            .setPositiveButton("提交") { _, _ ->
                val answer = et.text.toString().trim()
                if (answer.isBlank()) return@setPositiveButton
                appScope.launch {
                    ImClient.post("/api/bar/answer", mapOf("id" to q.id, "answer" to answer)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@BarDetailActivity, "已回答 ✅", Toast.LENGTH_SHORT).show(); load() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@BarDetailActivity, e.message ?: "失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    /** 评论帖子 / 回复某条评论（replyTo=null 为直接评论帖子） */
    private fun showCommentDialog(post: Item, replyTo: Cmt?) {
        val et = EditText(this).apply {
            hint = if (replyTo != null) "回复 @${replyTo.nick}…" else "写下你的评论…"
            minLines = 2; gravity = Gravity.TOP
        }
        val anon = android.widget.CheckBox(this).apply {
            text = "🫥 匿名（端到端加密身份）"; textSize = 12f
            setPadding(0, dp(10), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0)
            addView(et); addView(anon)
        }
        AlertDialog.Builder(this)
            .setTitle(if (replyTo != null) "回复 @${replyTo.nick}" else "评论帖子")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("发送") { _, _ ->
                val content = et.text.toString().trim()
                if (content.isBlank()) { Toast.makeText(this, "评论不能为空", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val body = HashMap<String, Any?>()
                body["id"] = post.id
                body["content"] = content
                if (replyTo != null) body["reply_to"] = replyTo.id
                if (anon.isChecked) {
                    body["anonymous"] = 1
                    val nick = getSharedPreferences("auth", MODE_PRIVATE).getString("nickname", "") ?: ""
                    body["sealed"] = CryptoHelper.seal(this, CryptoHelper.identityPayload(myUid, nick))
                }
                appScope.launch {
                    ImClient.post("/api/bar/comment", body).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                Toast.makeText(this@BarDetailActivity, "已评论 💬", Toast.LENGTH_SHORT).show(); load() } },
                            onFailure = { e -> runOnUiThread {
                                Toast.makeText(this@BarDetailActivity, e.message ?: "评论失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }

    private fun review(id: Int, action: String) = act("/api/bar/review", mapOf("id" to id, "action" to action), "已审核")
    private fun qaReview(id: Int, action: String) = act("/api/bar/qa_review", mapOf("id" to id, "action" to action), "已审核")
    private fun delPost(id: Int) = act("/api/bar/delpost", mapOf("id" to id), "已删除")
    private fun delAnswer(id: Int) = act("/api/bar/delanswer", mapOf("id" to id), "回答已删除")
    private fun delComment(id: Int) = act("/api/bar/del_comment", mapOf("id" to id), "评论已删除")

    private fun act(path: String, body: Map<String, Any?>, okMsg: String) {
        appScope.launch {
            ImClient.post(path, body).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread { Toast.makeText(this@BarDetailActivity, okMsg, Toast.LENGTH_SHORT).show(); load() } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@BarDetailActivity, e.message ?: "操作失败", Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }
}