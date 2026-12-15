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
import com.example.applechat.databinding.ActivityWerewolfBinding
import kotlinx.coroutines.launch

/**
 * 🐺 狼人杀：
 * 服务端驱动阶段机（夜晚狼人→守卫→女巫→预言家→白天公布→发言→投票放逐），
 * 客户端按阶段提供行动面板与发言，身份信息只有本人可见。
 */
class WerewolfActivity : AppCompatActivity() {

    private lateinit var b: ActivityWerewolfBinding
    private var room = 0
    private var myUid = 0
    private var myRole = ""
    private var phase = ""
    private var isHost = false
    private var lastMsgId = 0
    private var polling = false
    private var lastActioned = ""      // 防止重复提交同一行动
    private var voice: VoiceInputHelper? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityWerewolfBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnSay.setOnClickListener { speak() }
        b.btnVoice.setOnClickListener { toggleVoice() }
        voice = VoiceInputHelper(this,
            onText = { text, isFinal ->
                runOnUiThread {
                    b.etSay.setText(text)
                    b.etSay.setSelection(text.length)
                    if (isFinal) {
                        b.btnVoice.text = "🎤"
                        Toast.makeText(this@WerewolfActivity, "已转成文字，可编辑后发送", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onError = { msg ->
                runOnUiThread {
                    b.btnVoice.text = "🎤"
                    Toast.makeText(this@WerewolfActivity, msg, Toast.LENGTH_LONG).show()
                }
            })
        b.btnAction.setOnClickListener { onActionClick() }

        room = intent.getIntExtra("room", 0)
        if (room <= 0) showLobbyDialog() else startGame()
    }

    override fun onDestroy() {
        polling = false
        super.onDestroy()
    }

    /** 入口：选择建房或加入房间 */
    private fun showLobbyDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 8, 48, 0) }
        val etRoom = EditText(this).apply { hint = "输入房间号加入" }
        box.addView(etRoom)
        AlertDialog.Builder(this)
            .setTitle("🐺 狼人杀")
            .setMessage("6~12 人开局；建房后把房间号发给好友")
            .setView(box)
            .setNegativeButton("取消", null)
            .setNeutralButton("加入房间", null)
            .setPositiveButton("创建房间") { _, _ ->
                createRoom()
            }
            .create().also { dlg ->
                dlg.setOnShowListener {
                    dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        val txt = etRoom.text.toString().trim().toIntOrNull()
                        if (txt == null || txt <= 0) { Toast.makeText(this@WerewolfActivity, "请输入房间号", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                        joinRoom(txt)
                    }
                }
                dlg.show()
            }
    }

    private fun createRoom() {
        appScope.launch {
            ImClient.post("/api/wolf/create", mapOf("players" to 9)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        room = d.get("room")?.asInt ?: 0
                        runOnUiThread { Toast.makeText(this@WerewolfActivity, "房间号 $room，发给好友吧", Toast.LENGTH_LONG).show() }
                        startGame()
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    private fun joinRoom(r: Int) {
        appScope.launch {
            ImClient.post("/api/wolf/join", mapOf("room" to r)).collect { res ->
                res.fold(
                    onSuccess = {
                        room = r
                        runOnUiThread { startGame() }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    private fun startGame() {
        polling = true
        loadState()
        pullMsgs()
        poll()
    }

    /** 轮询状态与消息 */
    private fun poll() {
        if (!polling) return
        loadState()
        pullMsgs()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ poll() }, 2500)
    }

    private fun loadState() {
        appScope.launch {
            ImClient.get("/api/wolf/state?room=$room").collect { r ->
                r.fold(
                    onSuccess = { d -> runOnUiThread { renderState(d) } },
                    onFailure = { e -> runOnUiThread {
                        if (!b.root.isAttachedToWindow) return@runOnUiThread
                        b.tvPhase.text = e.message ?: "加载失败"
                    } }
                )
            }
        }
    }

    private fun pullMsgs() {
        appScope.launch {
            ImClient.get("/api/wolf/msgs?room=$room&since=$lastMsgId").collect { r ->
                r.fold(
                    onSuccess = { d -> runOnUiThread {
                        val arr = d.getAsJsonArray("items") ?: return@runOnUiThread
                        for (el in arr) {
                            val o = el.asJsonObject
                            lastMsgId = maxOf(lastMsgId, o.get("id").asInt)
                            addMsg(o.get("uid")?.asInt ?: 0, o.get("nick")?.asString ?: "", o.get("text")?.asString ?: "")
                        }
                    } },
                    onFailure = {}
                )
            }
        }
    }

    private fun addMsg(uid: Int, nick: String, text: String) {
        val tv = TextView(this).apply {
            this.text = if (uid == 0) text else "$nick：$text"
            setTextAppearance(this@WerewolfActivity, R.style.TextBody)
            textSize = 13f
            setPadding(0, 4, 0, 4)
            if (uid == 0) setTextColor(getColor(R.color.accent))
        }
        b.msgBox.addView(tv)
        b.scrollMsg.post { b.scrollMsg.fullScroll(View.FOCUS_DOWN) }
    }

    /** 渲染状态 */
    private fun renderState(d: com.google.gson.JsonObject) {
        myUid = d.get("my_uid")?.asInt ?: myUid
        val state = d.get("state")?.asString ?: "lobby"
        phase = d.get("phase")?.asString ?: ""
        myRole = d.get("my_role")?.asString ?: ""
        isHost = d.get("host")?.asInt == myUid
        val day = d.get("day")?.asInt ?: 0
        val left = d.get("left")?.asInt ?: 0
        b.tvTimer.text = if (state == "over") "结束" else "${left}s"

        // 身份卡
        if (myRole.isNotBlank() && myRole != "villager" || (myRole == "villager" && state != "lobby")) {
            b.tvMyRole.text = "身份：${roleName(myRole)}"
            b.tvRoleDesc.text = roleDesc(myRole)
        } else {
            b.tvMyRole.text = "身份：未分配"
            b.tvRoleDesc.text = ""
        }

        // 阶段提示
        b.tvPhase.text = when {
            state == "lobby" -> "等待开局（${d.get("count")?.asInt ?: 0}/${d.get("max_players")?.asInt ?: 9} 人）"
            state == "over" -> "🏁 游戏结束：${if (d.get("winner")?.asString == "good") "好人阵营胜利！" else "狼人阵营胜利！"}"
            phase == "night_wolf" -> "🌙 第 $day 夜 · 狼人选择目标"
            phase == "night_guard" -> "🌙 第 $day 夜 · 守卫守护"
            phase == "night_witch" -> "🌙 第 $day 夜 · 女巫用药"
            phase == "night_seer" -> "🌙 第 $day 夜 · 预言家查验"
            phase == "day_announce" -> "☀️ 第 $day 天 · 公布昨夜"
            phase == "day_speak" -> "☀️ 第 $day 天 · 自由发言"
            phase == "day_vote" -> "⚖️ 第 $day 天 · 投票放逐"
            else -> "第 $day 天"
        }
        d.get("seer_result")?.takeIf { !it.isJsonNull }?.asString?.let {
            b.tvRoleDesc.text = "${b.tvRoleDesc.text}\n🔍 查验结果：$it"
        }

        // 玩家座位
        b.seatBox.removeAllViews()
        val players = d.getAsJsonArray("players")
        players?.forEach { el ->
            val o = el.asJsonObject
            val uid = o.get("uid").asInt
            val alive = o.get("alive")?.asBoolean ?: true
            val isWolfMate = o.get("role")?.asString == "wolf"
            val row = TextView(this).apply {
                val seat = o.get("seat")?.asInt ?: 0
                text = "${seat}号 ${o.get("nick")?.asString ?: uid}" + (if (isWolfMate) " 🐺狼队友" else "") +
                    (if (alive) "" else "  ☠️出局")
                setTextAppearance(this@WerewolfActivity, R.style.TextBody)
                textSize = 13f
                alpha = if (alive) 1f else 0.45f
                setPadding(8, 8, 8, 8)
                background = getDrawable(R.drawable.bg_card)
                setOnClickListener { pickTarget(uid, o.get("nick")?.asString ?: "$uid 号") }
            }
            b.seatBox.addView(row)
            val lp = b.seatBox.layoutParams as? LinearLayout.LayoutParams
            lp?.topMargin = 6
            b.seatBox.layoutParams = lp
        }

        // 行动区
        renderActions(d, state, day)
    }

    /** 按阶段显示行动按钮 */
    private fun renderActions(d: com.google.gson.JsonObject, state: String, day: Int) {
        b.btnAction.visibility = View.GONE
        b.speakBar.visibility = View.GONE
        b.tvActionTip.text = ""

        if (state == "lobby") {
            if (isHost) {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "▶ 开始游戏（${d.get("count")?.asInt ?: 0} 人）"
                b.tvActionTip.text = "至少 6 人才能开局"
            } else {
                b.tvActionTip.text = "等待房主开始游戏…"
            }
            return
        }
        if (state == "over") { b.tvActionTip.text = "游戏已结束"; return }

        val myAlive = d.get("my_alive")?.asBoolean ?: true
        if (!myAlive) { b.tvActionTip.text = "你已出局，只能观战发言"; b.speakBar.visibility = View.VISIBLE; return }

        when (phase) {
            "night_wolf" -> if (myRole == "wolf") {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "🐺 选择今夜目标"
                b.tvActionTip.text = "点击上方玩家选择目标"
            } else b.tvActionTip.text = "🌙 夜间行动中，请等待…"
            "night_guard" -> if (myRole == "guard") {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "🛡️ 选择守护目标"
                b.tvActionTip.text = "不能连续两晚守护同一人"
            } else b.tvActionTip.text = "🌙 夜间行动中，请等待…"
            "night_witch" -> if (myRole == "witch") {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "💊 使用药（点击玩家）"
                b.tvActionTip.text = "解药救今晚被杀的人，毒药毒一名玩家"
            } else b.tvActionTip.text = "🌙 夜间行动中，请等待…"
            "night_seer" -> if (myRole == "seer") {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "🔍 查验一名玩家"
                b.tvActionTip.text = "点击玩家查验阵营"
            } else b.tvActionTip.text = "🌙 夜间行动中，请等待…"
            "day_speak" -> {
                b.speakBar.visibility = View.VISIBLE
                b.tvActionTip.text = "自由发言阶段，说说你的推理"
            }
            "day_vote" -> {
                b.btnAction.visibility = View.VISIBLE
                b.btnAction.text = "⚖️ 投票放逐（点击玩家）"
                b.tvActionTip.text = "点击玩家投票放逐"
            }
            "day_announce" -> b.tvActionTip.text = "☀️ 公布昨夜结果…"
        }
    }

    /** 点击玩家（选目标） */
    private fun pickTarget(uid: Int, nick: String) {
        if (phase == "day_speak") return
        if (phase == "night_witch") {
            // 女巫：选择解药或毒药
            val opts = arrayOf("💊 用解药救他/她", "☠️ 用毒药毒他/她", "不用药")
            AlertDialog.Builder(this).setTitle("选择对 $nick 的操作").setItems(opts) { _, which ->
                when (which) {
                    0 -> doAction("witch_heal", uid)
                    1 -> doAction("witch_poison", uid)
                }
            }.show()
            return
        }
        val tip = when (phase) {
            "night_wolf" -> "确定今晚对 $nick 动手吗？"
            "night_guard" -> "确定今晚守护 $nick 吗？"
            "night_seer" -> "确定查验 $nick 的阵营吗？"
            "day_vote" -> "确定投票放逐 $nick 吗？"
            else -> "选择 $nick"
        }
        AlertDialog.Builder(this).setTitle(tip)
            .setPositiveButton("确定") { _, _ ->
                when (phase) {
                    "night_wolf" -> doAction("vote", uid)
                    "night_guard" -> doAction("guard", uid)
                    "night_seer" -> doAction("check", uid)
                    "day_vote" -> doAction("vote", uid)
                }
            }
            .setNegativeButton("取消", null).show()
    }

    private fun onActionClick() {
        when (phase) {
            "night_wolf", "night_guard", "night_seer", "day_vote" ->
                Toast.makeText(this@WerewolfActivity, "请点击上方玩家列表选择目标", Toast.LENGTH_SHORT).show()
            else -> if (b.btnAction.text.toString().contains("开始游戏")) {
                appScope.launch {
                    ImClient.post("/api/wolf/start", mapOf("room" to room)).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread { Toast.makeText(this@WerewolfActivity, "游戏开始！查看你的身份", Toast.LENGTH_SHORT).show(); loadState() } },
                            onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
        }
    }

    private fun doAction(action: String, target: Int) {
        if (action == "witch_heal") {
            // 解药：救的是今晚被杀的人，服务端按 witch_heal 标记
            appScope.launch {
                ImClient.post("/api/wolf/action", mapOf("room" to room, "action" to "witch",
                    "target" to target, "witch_act" to "heal")).collect { r ->
                    r.fold(onSuccess = { runOnUiThread { Toast.makeText(this@WerewolfActivity, "已使用解药", Toast.LENGTH_SHORT).show() } },
                        onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_SHORT).show() } })
                }
            }
            return
        }
        if (action == "witch_poison") {
            appScope.launch {
                ImClient.post("/api/wolf/action", mapOf("room" to room, "action" to "witch",
                    "target" to target, "witch_act" to "poison")).collect { r ->
                    r.fold(onSuccess = { runOnUiThread { Toast.makeText(this@WerewolfActivity, "已使用毒药", Toast.LENGTH_SHORT).show() } },
                        onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_SHORT).show() } })
                }
            }
            return
        }
        appScope.launch {
            ImClient.post("/api/wolf/action", mapOf("room" to room, "action" to action, "target" to target)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread {
                        lastActioned = "$action:$target"
                        Toast.makeText(this@WerewolfActivity, "已提交行动", Toast.LENGTH_SHORT).show()
                    } },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    /** 语音输入：实时转文字填入输入框 */
    private fun toggleVoice() {
        val v = voice ?: return
        if (v.isRunning) {
            v.stop()
            b.btnVoice.text = "🎤"
        } else {
            v.start()
            b.btnVoice.text = "🎙"
            Toast.makeText(this@WerewolfActivity, "请说话…（说完会自动转成文字）", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == VoiceInputHelper.REQ_AUDIO) {
            if (grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                voice?.start()
                b.btnVoice.text = "🎙"
            } else {
                Toast.makeText(this, "没有麦克风权限，无法语音输入", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onPause() {
        voice?.stop()
        voice?.destroy()
        voice = null
        super.onPause()
    }

    private fun speak() {
        val text = b.etSay.text.toString().trim()
        if (text.isEmpty()) return
        b.etSay.text.clear()
        appScope.launch {
            ImClient.post("/api/wolf/action", mapOf("room" to room, "action" to "speak", "text" to text)).collect { r ->
                r.fold(onSuccess = {}, onFailure = { e -> runOnUiThread { Toast.makeText(this@WerewolfActivity, e.message, Toast.LENGTH_SHORT).show() } })
            }
        }
    }

    private fun roleName(role: String) = when (role) {
        "wolf" -> "🐺 狼人"; "seer" -> "🔍 预言家"; "witch" -> "💊 女巫"
        "guard" -> "🛡️ 守卫"; "hunter" -> "🔫 猎人"; else -> "🧑 平民"
    }

    private fun roleDesc(role: String) = when (role) {
        "wolf" -> "与狼队友合议，夜里选人击杀；白天别被认出"
        "seer" -> "每晚查验一人，好人还是狼人一眼知"
        "witch" -> "一瓶解药、一瓶毒药，各只能用一次"
        "guard" -> "每晚守护一人，不能连续两晚守同一人"
        "hunter" -> "被杀死时可开枪带走一人"
        else -> "没有技能，靠发言找出狼人"
    }
}
