package com.example.applechat

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

class ConversationAdapter(
    private val items: MutableList<Conversation>,
    private val onClick: (Conversation) -> Unit,
    private val onLongClick: (Conversation) -> Boolean
) : RecyclerView.Adapter<ConversationAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val root: LinearLayout = v.findViewById(R.id.itemRoot)
        val avatar: TextView = v.findViewById(R.id.tvAvatar)
        val title: TextView = v.findViewById(R.id.tvTitle)
        val preview: TextView = v.findViewById(R.id.tvPreview)
        val time: TextView = v.findViewById(R.id.tvTime)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_conversation, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(h: VH, pos: Int) {
        val c = items[pos]
        h.title.text = c.title
        h.preview.text = c.messages.lastOrNull()?.content?.replace('\n', ' ')?.take(60)
            ?: h.itemView.context.getString(R.string.chat_empty)
        h.time.text = fmt(c.updatedAt)
        h.avatar.text = if (c.messages.any { it.role == "assistant" }) "🤖" else "💬"
        h.root.setOnClickListener { onClick(c) }
        h.root.setOnLongClickListener { onLongClick(c) }
    }

    override fun getItemCount() = items.size

    private fun fmt(ts: Long): String {
        val now = System.currentTimeMillis()
        val d = java.util.Date(ts)
        return if (now - ts < 86400000) SimpleDateFormat("HH:mm", Locale.getDefault()).format(d)
        else SimpleDateFormat("MM/dd", Locale.getDefault()).format(d)
    }
}

class MessageAdapter(
    private val items: MutableList<Message>,
    private val myUidProvider: () -> Int = { 0 },
    private val peerLabel: String = "💬",
    private val peerAvatarProvider: () -> String = { "" },
    private val myAvatarProvider: () -> String = { "" },
    private val onRecall: (Message) -> Unit = {},
    private val onQuote: (Message) -> Unit = {},
    private val rpGroup: Boolean = false,          // 群聊红包：先到先得
    private val onRpClick: (Int, Boolean) -> Unit = { _, _ -> },   // (rid, 是否自己发的)
    private val onProfileClick: (Int) -> Unit = {},   // 点击别人头像查看资料(发送者 uid)
    private val peerUidProvider: () -> Int = { 0 },
    private val onFavorite: (Message) -> Unit = {}    // 收藏消息
) : RecyclerView.Adapter<MessageAdapter.VH>() {

    // 当前行的气泡文字色：根据气泡背景亮度自动选黑/白，避免深色主题下黑字看不见
    private var curMeText = Color.WHITE
    private var curAiText = Color.parseColor("#1C1C1E")

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val row: LinearLayout = v.findViewById(R.id.rowRoot)
        val avatarBoxL: View = v.findViewById(R.id.avatarBoxL)
        val avatar: TextView = v.findViewById(R.id.tvAvatar)
        val ivAvatarL: android.widget.ImageView = v.findViewById(R.id.ivAvatarL)
        val avatarBoxR: View = v.findViewById(R.id.avatarBoxR)
        val tvAvatarMe: TextView = v.findViewById(R.id.tvAvatarMe)
        val ivAvatarMe: android.widget.ImageView = v.findViewById(R.id.ivAvatarMe)
        val bubble: TextView = v.findViewById(R.id.tvBubble)
        val msgBox: LinearLayout = v.findViewById(R.id.msgBox)
        val tvNickAbove: android.widget.TextView = v.findViewById(R.id.tvNickAbove)
        val quoteBox: android.widget.LinearLayout = v.findViewById(R.id.quoteBox)
        val tvQuoteNick: android.widget.TextView = v.findViewById(R.id.tvQuoteNick)
        val tvQuoteContent: android.widget.TextView = v.findViewById(R.id.tvQuoteContent)
        val media: android.widget.ImageView = v.findViewById(R.id.ivMedia)
        val play: TextView = v.findViewById(R.id.tvPlay)
        val rpBox: LinearLayout = v.findViewById(R.id.rpBox)
        val rpTitle: TextView = v.findViewById(R.id.tvRpTitle)
        val rpNote: TextView = v.findViewById(R.id.tvRpNote)
        val rpStatus: TextView = v.findViewById(R.id.tvRpStatus)
        val spacer: View = v.findViewById(R.id.spacer)
        val msgTime: TextView = v.findViewById(R.id.tvMsgTime)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(h: VH, pos: Int) {
        val m = items[pos]
        val ctx = h.itemView.context
        val me = when {
            // E2E 匿名消息：服务端已抹掉真实 sender，只有本地密钥解密 sealed 才能认出自己
            m.anon -> m.sealed.isNotBlank() && CryptoHelper.isMine(h.itemView.context, m.sealed, myUidProvider())
            m.sender != 0 -> m.sender == myUidProvider()
            else -> m.role == "user"
        }
        val pal = ThemeHelper.current(ctx)
        curMeText = ThemeHelper.textOn(pal.bubbleMe)
        curAiText = ThemeHelper.textOn(pal.bubbleAi)

        // ---- 左右对齐 + 头像 ----
        h.row.gravity = if (me) Gravity.END else Gravity.START
        val lp = h.msgBox.layoutParams as LinearLayout.LayoutParams
        if (me) {
            h.avatarBoxL.visibility = View.GONE
            h.avatarBoxR.visibility = View.VISIBLE   // 复用恢复：peer 视图曾把这里藏掉
            h.spacer.visibility = View.GONE
            lp.setMargins(0, 0, 8, 0)
            if (m.anon) {
                // 匿名：头像随机（与昵称同种子，全员一致）
                val seed = anonSeed(m)
                renderAvatar(h.ivAvatarMe, h.tvAvatarMe, h.avatarBoxR, "", anonEmoji(seed))
                h.tvAvatarMe.background.mutate().setTint(android.graphics.Color.parseColor(anonColor(seed)))
            } else {
                h.tvAvatarMe.background.mutate().setTintList(null)   // 复用恢复：清掉匿名染色
                renderAvatar(h.ivAvatarMe, h.tvAvatarMe, h.avatarBoxR, myAvatarProvider(), "🙂")
            }
        } else {
            h.avatarBoxR.visibility = View.GONE
            h.avatarBoxL.visibility = View.VISIBLE   // 复用恢复：自己的视图曾把这里藏掉
            h.spacer.visibility = View.VISIBLE
            lp.setMargins(10, 0, 48, 0)
            // 群聊：每条消息显示发送者自己的头像；私聊回退到会话对方头像
            if (m.anon) {
                // 匿名：不回退到对方头像，随机头像+随机昵称
                val seed = anonSeed(m)
                renderAvatar(h.ivAvatarL, h.avatar, h.avatarBoxL, "", anonEmoji(seed))
                h.avatar.background.mutate().setTint(android.graphics.Color.parseColor(anonColor(seed)))
            } else {
                h.avatar.background.mutate().setTintList(null)   // 复用恢复：清掉匿名染色
                renderAvatar(h.ivAvatarL, h.avatar, h.avatarBoxL,
                    m.sAvatar.ifBlank { peerAvatarProvider() },
                    m.sNick.ifBlank { peerLabel })
            }
            // 点击头像查看对方资料（群聊/私聊都有效；AI 消息 sender=0 不响应；匿名消息不可查看）
            val clickUid = if (m.sender != 0) m.sender else peerUidProvider()
            h.avatarBoxL.setOnClickListener {
                if (!m.anon && (m.sender != 0 || peerUidProvider() > 0)) onProfileClick(clickUid)
            }
        }
        h.msgBox.layoutParams = lp

        // ---- 昵称显示在头像上方（群聊里区分发言人），气泡随之下移与头像顶部对齐 ----
        val showNick = !me && rpGroup && !m.anon && m.sNick.isNotBlank()
        if (showNick) {
            h.tvNickAbove.visibility = View.VISIBLE
            h.tvNickAbove.text = m.sNick
        } else {
            h.tvNickAbove.visibility = View.GONE
            h.tvNickAbove.text = ""
        }
        val lpn = h.msgBox.layoutParams as LinearLayout.LayoutParams
        lpn.topMargin = if (showNick) (19 * h.itemView.resources.displayMetrics.density).toInt() else 0
        h.msgBox.layoutParams = lpn
        // 气泡在 msgBox 内靠左/靠右（自己右边、对方左边）
        alignInBox(h.bubble, me)
        alignInBox(h.media, me)
        alignInBox(h.quoteBox, me)
        alignInBox(h.rpBox, me)

        // ---- 按内容类型渲染 ----
        val content = m.content
        val d = h.itemView.context.getDrawable(if (me) R.drawable.bg_bubble_me else R.drawable.bg_bubble_ai)
        d?.setTint(if (me) pal.bubbleMe else pal.bubbleAi)
        h.media.visibility = View.GONE
        h.play.visibility = View.GONE
        h.rpBox.visibility = View.GONE
        // ---- 消息发送时间（始终显示） ----
        val tf = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        h.msgTime.visibility = View.VISIBLE
        h.msgTime.text = tf.format(java.util.Date(m.ts * 1000))
        // ---- 阅后即焚：到期已抹除，显示独立的红色占位气泡 ----
        if (m.burned || content == "🔥 该消息已焚烧") {
            h.media.visibility = View.GONE
            h.play.visibility = View.GONE
            h.rpBox.visibility = View.GONE
            val dd = ctx.getDrawable(R.drawable.bg_bubble_ai)
            dd?.setTint(Color.parseColor("#C0392B"))
            renderText(h, "🔥 该消息已焚烧", dd, me, forceWhiteText = true)
        // ---- 撤回消息：灰色占位 ----
        } else if (m.recalled) {
            h.media.visibility = View.GONE
            h.play.visibility = View.GONE
            h.rpBox.visibility = View.GONE
            val dd = ctx.getDrawable(R.drawable.bg_bubble_ai)
            dd?.setTint(Color.parseColor("#E5E5EA"))
            renderText(h, "🚫 消息已撤回", dd, false, forceDarkText = true)
        } else {
            when {
                content.startsWith("img:") -> renderMedia(h, content.removePrefix("img:"), false, me)
                content.startsWith("video:") -> renderMedia(h, content.removePrefix("video:"), true, me)
                content.startsWith("voice:") -> renderVoice(h, content, me)
                content.startsWith("rp:") -> renderRedPacket(h, content, m, me)
                content.startsWith("tr:") -> renderTransfer(h, content, me)
                content.startsWith("stk:") -> renderSticker(h, content, me)
                content.startsWith("file:") -> renderFile(h, content, me, d)
                content.startsWith("loc:") -> renderLocation(h, content, me, d)
                else -> renderText(h, content, d, me, "")
            }
        }
        // ---- 引用卡片（回复某人）----
        if (!m.recalled && !m.burned && m.quotedId > 0 && m.quotedContent.isNotBlank()) {
            h.quoteBox.visibility = View.VISIBLE
            h.tvQuoteNick.text = "引用 ${m.quotedNick.ifBlank { "对方" }}："
            h.tvQuoteContent.text = m.quotedContent
            h.tvQuoteNick.setOnLongClickListener { h.msgBox.performLongClick() }
            h.tvQuoteContent.setOnLongClickListener { h.msgBox.performLongClick() }
            val maxW = (h.itemView.resources.displayMetrics.widthPixels * 0.62f).toInt()
            h.tvQuoteContent.maxWidth = maxW
            h.tvQuoteNick.maxWidth = maxW
        } else {
            h.quoteBox.visibility = View.GONE
            h.tvQuoteNick.text = ""
            h.tvQuoteContent.text = ""
        }

        // ---- 长按：撤回（自己的）/ 引用（所有人的）----
        val canRecall = me && !m.recalled && !content.startsWith("rp:") &&
            (m.sender != 0) && (System.currentTimeMillis() / 1000 - m.ts) < 300
        h.msgBox.isLongClickable = true
        h.msgBox.setOnLongClickListener {
            val opts = ArrayList<String>()
            val acts = ArrayList<Int>()          // 0=引用 1=撤回 2=保存图片 3=收藏
            if (!m.recalled) { opts.add("💬 引用"); acts.add(0) }
            if (canRecall) { opts.add("↩️ 撤回这条消息"); acts.add(1) }
            val isImg = content.startsWith("img:")
            if (isImg && !m.recalled) { opts.add("💾 保存到相册"); acts.add(2) }
            if (!m.recalled) { opts.add("⭐ 收藏"); acts.add(3) }
            if (opts.isEmpty()) return@setOnLongClickListener false
            android.app.AlertDialog.Builder(ctx)
                .setTitle(if (canRecall) "消息操作" else "回复")
                .setItems(opts.toTypedArray()) { _, which ->
                    when (acts[which]) {
                        0 -> onQuote(m)
                        2 -> MediaHelper.saveImageToGallery(ctx, content.removePrefix("img:")) { ok, msg ->
                            android.widget.Toast.makeText(ctx, msg ?: (if (ok) "已保存" else "保存失败"),
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                        1 -> android.app.AlertDialog.Builder(ctx)
                            .setTitle("撤回消息")
                            .setMessage("撤回这条消息？对方将看到「消息已撤回」")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("撤回") { _, _ -> onRecall(m) }
                            .show()
                        3 -> onFavorite(m)
                    }
                }
                .show()
            true
        }
    }

    /** 稚币红包卡片：rp:<红包id>:<金额>:<留言>；群聊为拼手气抢红包 */
    private fun renderRedPacket(h: VH, content: String, m: Message, me: Boolean) {
        h.bubble.visibility = View.GONE
        h.media.visibility = View.GONE
        h.rpBox.visibility = View.VISIBLE
        val parts = content.split(":")
        val amount = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val note = parts.getOrNull(3) ?: ""
        h.rpTitle.text = "🧧 $amount 稚币红包"
        h.rpNote.text = note
        val rid = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (rpGroup) {
            // 群聊拼手气红包：点击交给页面处理（抢红包 / 查看领取情况）
            h.rpStatus.text = if (me) "已发出 · 点击查看领取" else "🧧 点击抢红包"
            h.rpBox.setOnClickListener { onRpClick(rid, me) }
            return
        }
        h.rpStatus.text = if (me) "已发出" else "🧧 点击领取"
        h.rpBox.setOnClickListener {
            val ctx = h.itemView.context
            if (me) {
                Toast.makeText(ctx, "这是你发出的红包", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (rid <= 0) return@setOnClickListener
            appScope.launch {
                ImClient.post("/api/wallet/claim", mapOf("id" to rid)).collect { r ->
                    r.fold(
                        onSuccess = { d ->
                            val got = d.get("amount")?.asInt ?: amount
                            h.rpStatus.text = "已领取 $got 稚币"
                            Toast.makeText(ctx, "🧧 领取成功，$got 稚币已入钱包", Toast.LENGTH_LONG).show()
                        },
                        onFailure = { e ->
                            Toast.makeText(ctx, e.message, Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }

    /** 稚币转账卡片：tr:<金额>:<备注>（已实时到账） */
    private fun renderTransfer(h: VH, content: String, me: Boolean) {
        h.bubble.visibility = View.GONE
        h.media.visibility = View.GONE
        h.rpBox.visibility = View.VISIBLE
        val parts = content.split(":")
        val amount = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val note = parts.getOrNull(2) ?: ""
        h.rpTitle.text = "💸 $amount 稚币"
        h.rpNote.text = note.ifBlank { "转账" }
        h.rpStatus.text = "已到账钱包"
        h.rpBox.setOnClickListener(null)
    }

    /** 头像渲染：/f/ 图片走 ImageView，表情走 TextView；fallback 用昵称首字符 */
    // ---- 匿名随机身份：昵称(服务端"匿名XXXX")与头像同种子，所有客户端显示一致 ----
    private fun anonSeed(m: Message) = AnonAvatar.seed(m.sNick, m.id.toIntOrNull() ?: 0)
    private fun anonEmoji(seed: Int) = AnonAvatar.emoji(seed)
    private fun anonColor(seed: Int) = AnonAvatar.color(seed)

    private fun renderAvatar(
        iv: android.widget.ImageView, tv: TextView, box: View,
        avatar: String, fallback: String
    ) {
        val key = "av:$avatar"
        if (avatar.startsWith("/f/")) {
            tv.visibility = View.GONE
            iv.visibility = View.VISIBLE
            iv.tag = key
            MediaHelper.loadBitmap(avatar, 160) { bmp ->
                if (iv.tag == key && bmp != null) iv.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            iv.visibility = View.GONE
            tv.visibility = View.VISIBLE
            tv.text = avatar.ifBlank { fallback.ifBlank { "🙂" } }
        }
    }

    /** 位置消息：loc:lat,lng,名称,地址；点击跳转腾讯地图网页版 */
    private fun renderLocation(h: VH, content: String, me: Boolean, d: android.graphics.drawable.Drawable?) {
        h.bubble.visibility = View.VISIBLE
        val p = content.removePrefix("loc:").split(",", limit = 4)
        val lat = p.getOrNull(0)?.toDoubleOrNull() ?: 0.0
        val lng = p.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val name = p.getOrNull(2) ?: "位置"
        val addr = p.getOrNull(3) ?: ""
        h.bubble.text = "📍 $name\n$addr"
        h.bubble.background = d
        h.bubble.setTextColor(if (me) Color.parseColor("#FFFFFF") else Color.parseColor("#1C1C1E"))
        h.bubble.setOnClickListener { openLocationMap(h.itemView.context, lat, lng, name, addr) }
        h.bubble.setOnLongClickListener { h.msgBox.performLongClick() }
        h.media.visibility = View.GONE
    }

    private fun renderText(h: VH, content: String, d: android.graphics.drawable.Drawable?, me: Boolean, nickPrefix: String = "", forceDarkText: Boolean = false, forceWhiteText: Boolean = false) {
        h.bubble.visibility = View.VISIBLE
        h.bubble.background = d
        h.bubble.setTextColor(when {
            forceWhiteText -> Color.WHITE
            forceDarkText -> Color.parseColor("#1C1C1E")
            else -> if (me) curMeText else curAiText
        })
        h.bubble.text = nickPrefix + content
        h.bubble.setOnClickListener(null)
        // 长按统一交给 msgBox（否则 TextView 自身会吞掉手势）
        h.bubble.setOnLongClickListener { h.msgBox.performLongClick() }
        limitWidth(h.bubble)
    }

    /** 让消息内容在气泡容器内靠左/靠右 */
    private fun alignInBox(v: android.view.View, me: Boolean) {
        val lp = v.layoutParams as? LinearLayout.LayoutParams ?: return
        lp.gravity = if (me) android.view.Gravity.END else android.view.Gravity.START
        v.layoutParams = lp
    }

    /** 限制气泡最大宽度，避免长文本顶出屏幕 */
    private fun limitWidth(v: android.view.View) {
        val w = v.resources.displayMetrics.widthPixels
        v.layoutParams = v.layoutParams.apply {
            width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        }
        if (v is android.widget.TextView) v.maxWidth = (w * 0.58f).toInt()
    }

    /** 按图片真实比例设置媒体控件尺寸，铺满不留白边（最大 62% 屏宽 / 40% 屏高，上限 320dp） */
    private fun fitMediaSize(h: VH, bw: Int, bh: Int) {
        if (bw <= 0 || bh <= 0) return
        val dm = h.itemView.resources.displayMetrics
        val maxW = (dm.widthPixels * 0.62f).toInt()
        val maxH = minOf((dm.heightPixels * 0.40f).toInt(), (320 * dm.density).toInt())
        var w = maxW.toFloat()
        var hh = w * bh / bw
        if (hh > maxH) { hh = maxH.toFloat(); w = hh * bw / bh }
        val lp = h.media.layoutParams
        lp.width = w.toInt(); lp.height = hh.toInt()
        h.media.layoutParams = lp
        h.media.adjustViewBounds = false
        // 圆角：用 outline 裁切，图片不会盖住圆角
        h.media.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, 14 * dm.density)
            }
        }
        h.media.clipToOutline = true
    }

    private fun renderMedia(h: VH, path: String, isVideo: Boolean, me: Boolean) {
        h.bubble.visibility = View.GONE
        h.media.visibility = View.VISIBLE
        h.media.background = h.itemView.context.getDrawable(R.drawable.bg_media)
        h.play.visibility = if (isVideo) View.VISIBLE else View.GONE
        val ctx = h.itemView.context
        val key = ("m:" + if (isVideo) "v" else "i") + path
        h.media.tag = key
        h.media.maxWidth = (h.itemView.resources.displayMetrics.widthPixels * 0.58f).toInt()
        // GIF：动图播放；加载失败可点按重试
        if (!isVideo && MediaHelper.isGif(path)) {
            MediaHelper.loadGif(path) { d ->
                if (h.media.tag == key && d != null) {
                    h.media.setImageDrawable(d)
                    h.media.scaleType = android.widget.ImageView.ScaleType.FIT_XY
                    fitMediaSize(h, d.intrinsicWidth, d.intrinsicHeight)
                }
            }
            h.media.setOnClickListener { MediaHelper.loadGif(path) { d -> if (d != null) h.media.setImageDrawable(d) } }
            return
        }
        val done: (Bitmap?) -> Unit = { bmp ->
            if (h.media.tag == key && bmp != null) {
                h.media.setImageBitmap(bmp)
                // FIT_XY + 精确尺寸：图片铺满控件，不留白边/信箱边
                h.media.scaleType = android.widget.ImageView.ScaleType.FIT_XY
                fitMediaSize(h, bmp.width, bmp.height)
            }
        }
        if (isVideo) MediaHelper.loadVideoThumb(ctx, path, done)
        else MediaHelper.loadBitmap(path, 1080, done)
        h.media.setOnClickListener {
            if (isVideo) playVideo(ctx, path)
            else MediaHelper.showLargeImage(ctx, path)      // 点击图片 → 打开查看
        }
        if (!isVideo) {
            // 长按图片 → 统一消息菜单（引用/撤回/保存）
            h.media.setOnLongClickListener { h.msgBox.performLongClick() }
        }
    }

    private fun renderVoice(h: VH, content: String, me: Boolean) {
        val ctx = h.itemView.context
        val raw = content.removePrefix("voice:").substringAfterLast(':').toLongOrNull() ?: 0L
        val path = content.removePrefix("voice:").substringBeforeLast(':')
        val secs = (raw / 1000).toInt().coerceAtLeast(1)
        h.bubble.visibility = View.VISIBLE
        h.media.visibility = View.GONE
        h.play.visibility = View.GONE
        val d = ctx.getDrawable(if (me) R.drawable.bg_bubble_me else R.drawable.bg_bubble_ai)
        d?.setTint(if (me) ThemeHelper.current(ctx).bubbleMe else ThemeHelper.current(ctx).bubbleAi)
        h.bubble.background = d
        h.bubble.setTextColor(if (me) curMeText else curAiText)
        h.bubble.text = "🎤 ${secs}s"
        h.bubble.setOnClickListener {
            MediaHelper.toggleVoice(ctx, path) { playing, _ ->
                h.bubble.text = if (playing) "🔊 播放中…" else "🎤 ${secs}s"
            }
        }
        h.bubble.setOnLongClickListener { h.msgBox.performLongClick() }
    }

    /** 表情包消息：stk:/f/xxx|名称 → 无边框图片 */
    private fun renderSticker(h: VH, content: String, me: Boolean) {
        h.bubble.visibility = View.GONE
        h.rpBox.visibility = View.GONE
        h.play.visibility = View.GONE
        h.media.visibility = View.VISIBLE
        h.media.background = null
        val path = content.removePrefix("stk:").substringBefore('|')
        val key = "stk:$path"
        h.media.tag = key
        h.media.maxWidth = (h.itemView.resources.displayMetrics.widthPixels * 0.58f).toInt()
        MediaHelper.loadBitmap(path, 300) { bmp ->
            if (h.media.tag == key && bmp != null) {
                h.media.setImageBitmap(bmp)
                h.media.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
        }
        h.media.setOnClickListener(null)
    }

    /** 文件消息：file:/f/xxx|文件名 → 点击下载后用系统应用打开 */
    private fun renderFile(h: VH, content: String, me: Boolean, d: android.graphics.drawable.Drawable?) {
        h.bubble.visibility = View.VISIBLE
        h.media.visibility = View.GONE
        h.rpBox.visibility = View.GONE
        h.bubble.background = d
        h.bubble.setTextColor(if (me) curMeText else curAiText)
        val body = content.removePrefix("file:")
        val path = body.substringBefore('|')
        val name = body.substringAfter('|', missingDelimiterValue = "文件")
        h.bubble.text = "📎 $name\n（点击查看文件）"
        h.bubble.setOnClickListener {
            val ctx = h.itemView.context
            Toast.makeText(ctx, "下载中…", Toast.LENGTH_SHORT).show()
            appScope.launch {
                MediaHelper.download(ctx, path).fold(
                    onSuccess = { f ->
                        val ext = f.name.substringAfterLast('.', "").lowercase()
                        val mime = android.webkit.MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(ext) ?: "*/*"
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            ctx, ctx.packageName + ".fileprovider", f)
                        val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                            .setDataAndType(uri, mime)
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { ctx.startActivity(i) } catch (e: Exception) {
                            Toast.makeText(ctx, "没有能打开这个文件的应用", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onFailure = { e ->
                        Toast.makeText(ctx, "下载失败：${e.message}", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    private fun playVideo(ctx: android.content.Context, path: String) {
        appScope.launch {
            val r = MediaHelper.download(ctx, path)
            r.fold(
                onSuccess = { f ->
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        ctx, ctx.packageName + ".fileprovider", f)
                    val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(uri, "video/mp4")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { ctx.startActivity(i) } catch (e: Exception) {
                        android.widget.Toast.makeText(ctx, "没有可播放视频的应用", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                onFailure = { e ->
                    android.widget.Toast.makeText(ctx, "下载失败：${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    override fun getItemCount() = items.size
}

// 匿名随机身份公共工具：聊天/广场共用，同一 id 在所有客户端渲染出相同头像与昵称
object AnonAvatar {
    private val emojis = arrayOf(
        "🐱","🐶","🦊","🐼","🐸","🐵","🐔","🐧","🦉","🐴",
        "🦄","🐝","🐙","🦋","🐢","🐳","🌵","🌙","⭐","🍀",
        "🍓","🍕","🎈","🎸","🚀","⚽","🏀","🎲","🧩","🍩")
    private val colors = arrayOf(
        "#FFB3B3","#FFD59E","#FFF3A3","#B8F0B8","#A3D9FF",
        "#C9B8FF","#FFB8E0","#B8FFF0","#E0D4B8","#C4C4C4")

    // 种子：优先用服务端昵称"匿名XXXX"里的数字；拿不到时用与服务端一致的 id*7919 公式
    fun seed(nick: String, rawId: Int = 0): Int =
        nick.removePrefix("匿名").toIntOrNull()
            ?: (Math.floorMod(rawId * 7919, 9000) + 1000)

    fun emoji(seed: Int): String = emojis[Math.floorMod(seed, emojis.size)]
    fun color(seed: Int): String = colors[Math.floorMod(seed * 7 + 3, colors.size)]
}
