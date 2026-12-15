package com.example.applechat

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.applechat.databinding.ActivityBarBinding
import kotlinx.coroutines.launch

/**
 * 吧区：浏览所有通过审核的吧，也可申请建吧（提交后等待开发者在管理台审核）。
 * 与广场是相互独立的两个功能：吧 = 主题社区（吧主审帖），广场 = 全员广场。
 * 吧主可在自己的吧卡片上看到「吧主」徽章与待审红点。
 */
class BarActivity : AppCompatActivity() {

    private lateinit var b: ActivityBarBinding
    private data class Bar(
        val id: Int, val name: String, val intro: String,
        val ownerNick: String, val posts: Int, val isOwner: Boolean, val pending: Int)
    private val bars = mutableListOf<Bar>()
    private lateinit var adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>

    // 每个吧按 id 稳定分配的渐变配色（头像块）
    private val barColors = arrayOf(
        "#6C5CE7" to "#4834D4",  // 紫
        "#0984E3" to "#0A6FC2",  // 蓝
        "#00B894" to "#009B7D",  // 青绿
        "#E17055" to "#C75B44",  // 橘红
        "#E389A4" to "#C96C88",  // 樱粉
        "#4FB89A" to "#3D9E82",  // 薄荷
        "#9B6FC0" to "#7E56A0",  // 薰衣草
        "#F0932B" to "#D67E15"   // 暖橙
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBarBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnApply.setOnClickListener { showApplyDialog() }

        adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, vt: Int): RecyclerView.ViewHolder {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_bar, parent, false)
                return object : RecyclerView.ViewHolder(v) {}
            }
            override fun getItemCount() = bars.size
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
                val bar = bars[pos]
                val icon = h.itemView.findViewById<TextView>(R.id.tvBarIcon)
                val dot = h.itemView.findViewById<TextView>(R.id.tvBarPendingDot)
                val name = h.itemView.findViewById<TextView>(R.id.tvBarName)
                val ownerTag = h.itemView.findViewById<TextView>(R.id.tvBarOwnerTag)
                val intro = h.itemView.findViewById<TextView>(R.id.tvBarIntro)
                val meta = h.itemView.findViewById<TextView>(R.id.tvBarMeta)

                // 渐变头像块：取吧名首字，按吧 id 稳定配色
                val (c1, c2) = barColors[(bar.id % barColors.size).coerceAtLeast(0)]
                icon.background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor(c1), Color.parseColor(c2)))
                icon.text = bar.name.take(1)

                name.text = bar.name
                ownerTag.visibility = if (bar.isOwner) View.VISIBLE else View.GONE
                intro.text = bar.intro.ifBlank { "这个吧还没有简介" }
                meta.text = buildString {
                    append("${bar.posts} 帖 · 吧主 ${bar.ownerNick}")
                    if (bar.pending > 0) append(" · ${bar.pending} 帖待审")
                }
                // 待审红点（吧主可见）
                if (bar.isOwner && bar.pending > 0) {
                    dot.visibility = View.VISIBLE
                    dot.text = "${bar.pending}"
                } else dot.visibility = View.GONE

                h.itemView.setOnClickListener { openBar(bar) }
            }
        }
        b.rvBars.layoutManager = LinearLayoutManager(this)
        b.rvBars.adapter = adapter
    }

    override fun onResume() { super.onResume(); load() }

    private fun load() {
        appScope.launch {
            ImClient.get("/api/bar/list").collect { r ->
                r.fold(
                    onSuccess = { d -> runOnUiThread { render(d) } },
                    onFailure = { e -> runOnUiThread {
                        Toast.makeText(this@BarActivity, "加载失败：${e.message}", Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun render(d: com.google.gson.JsonObject) {
        bars.clear()
        val arr = d.getAsJsonArray("items")
        if (arr != null) {
            for (el in arr) {
                val o = el.asJsonObject
                fun s(k: String) = o.get(k)?.takeIf { !it.isJsonNull }?.asString ?: ""
                bars.add(Bar(o.get("id").asInt, s("name"), s("intro"), s("owner_nick"),
                    o.get("posts")?.takeIf { !it.isJsonNull }?.asInt ?: 0,
                    o.get("is_owner")?.takeIf { !it.isJsonNull }?.asBoolean ?: false,
                    o.get("pending")?.takeIf { !it.isJsonNull }?.asInt ?: 0))
            }
        }
        adapter.notifyDataSetChanged()
        // 我的建吧申请状态提示
        val mine = d.getAsJsonArray("my_applications")
        if (mine != null && mine.size() > 0) {
            val names = mine.map { it.asJsonObject.get("name").asString }.joinToString("、")
            Toast.makeText(this, "⏳ 你的建吧申请「$names」等待开发者审核", Toast.LENGTH_LONG).show()
        }
    }

    private fun openBar(bar: Bar) {
        startActivity(android.content.Intent(this, BarDetailActivity::class.java)
            .putExtra("bar_id", bar.id).putExtra("bar_name", bar.name))
    }

    private fun showApplyDialog() {
        // 先读钱包余额，弹窗内展示建吧成本与当前余额
        appScope.launch {
            ImClient.get("/api/wallet").collect { r ->
                var balance = 0
                r.onSuccess { balance = it.get("balance")?.asInt ?: 0 }
                runOnUiThread { showApplyDialogWithBalance(balance) }
            }
        }
    }

    private fun showApplyDialogWithBalance(balance: Int) {
        val cost = 100
        val etName = android.widget.EditText(this).apply { hint = "给吧起个名字（2-20字）"; setSingleLine() }
        val etIntro = android.widget.EditText(this).apply { hint = "一句话简介（可选）"; setSingleLine() }
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val tvCost = TextView(this).apply {
            text = "申请建吧需 $cost 稚币（提交即扣除，需开发者审核）\n当前余额：$balance 稚币" +
                   if (balance < cost) "\n⚠️ 余额不足，去广场每日签到攒币吧" else ""
            setTextColor(if (balance < cost) Color.parseColor("#FF3B30") else Color.parseColor("#6C5CE7"))
            textSize = 13f
            setPadding(0, dp(8), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0)
            addView(tvCost)
            addView(etName, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(etIntro, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        AlertDialog.Builder(this)
            .setTitle("申请建吧")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("提交申请（-$cost 稚币）") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.length < 2) { Toast.makeText(this, "吧名至少 2 个字", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                if (balance < cost) {
                    Toast.makeText(this, "稚币不足：建吧需 $cost 稚币，当前仅 $balance。去广场每日签到 +10 吧", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                appScope.launch {
                    ImClient.post("/api/bar/apply", mapOf("name" to name, "intro" to etIntro.text.toString().trim())).collect { r ->
                        r.fold(
                            onSuccess = { runOnUiThread {
                                Toast.makeText(this@BarActivity, "✅ 申请已提交，扣除 $cost 稚币，等待开发者审核通过后你就是吧主", Toast.LENGTH_LONG).show()
                                load()
                            } },
                            onFailure = { e -> runOnUiThread {
                                Toast.makeText(this@BarActivity, e.message ?: "提交失败", Toast.LENGTH_LONG).show() } }
                        )
                    }
                }
            }
            .show()
    }
}