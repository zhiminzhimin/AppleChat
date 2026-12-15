package com.example.applechat

import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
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
import com.example.applechat.databinding.ActivityMemoryBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** AI 记忆可视化：统计 + 活跃度图 + 记忆清单（可提取 / 手动增删改）。 */
class MemoryActivity : AppCompatActivity() {

    private lateinit var b: ActivityMemoryBinding
    private lateinit var adapter: MemoryAdapter
    private val items = mutableListOf<MemoryStore.Memory>()
    private var brainUnlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMemoryBinding.inflate(layoutInflater)
        setContentView(b.root)
        SwipeNav.attach(this)

        adapter = MemoryAdapter(items,
            onEdit = { m -> editDialog(m) },
            onDelete = { m ->
                MemoryStore.remove(this, m.id); refresh()
                if (brainUnlocked) syncDelete(m)
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
            })
        b.rvMemory.layoutManager = LinearLayoutManager(this)
        b.rvMemory.adapter = adapter

        b.btnBack.setOnClickListener { finish() }
        b.btnAdd.setOnClickListener { editDialog(null) }
        b.btnClear.setOnClickListener {
            if (items.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this).setTitle("清空记忆")
                .setMessage("删除全部 ${items.size} 条记忆？AI 将不再记得这些事。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空") { _, _ ->
                    MemoryStore.clear(this); refresh()
                    if (brainUnlocked) appScope.launch {
                        ImClient.post("/api/brain/clear", mapOf<String, Any?>()).collect {}
                    }
                }
                .show()
        }
        b.btnExtract.setOnClickListener { extract() }
        b.btnBrainUnlock.setOnClickListener { unlockBrain() }
        b.swInject.isChecked = MemoryStore.injectEnabled(this)
        b.swInject.setOnCheckedChangeListener { _, checked ->
            MemoryStore.setInjectEnabled(this, checked)
        }

        refresh()
        loadBrain()
    }

    /** 云端大脑记忆图谱状态与同步 */
    private fun loadBrain() {
        appScope.launch {
            ImClient.get("/api/brain").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        brainUnlocked = d.get("unlocked")?.asBoolean ?: false
                        runOnUiThread {
                            b.lockBox.visibility = if (brainUnlocked) View.GONE else View.VISIBLE
                            b.brainBox.visibility = if (brainUnlocked) View.VISIBLE else View.GONE
                        }
                        if (!brainUnlocked) {
                            // 未解锁：本地记忆仍可离线使用
                            return@fold
                        }
                        // 解锁：把服务端记忆同步到本地缓存（AI 注入仍读本地）
                        val nodes = d.getAsJsonArray("nodes")
                        val pairs = mutableListOf<Pair<Int, String>>()
                        val nodesList = mutableListOf<BrainView.Node>()
                        for (el in nodes) {
                            val o = el.asJsonObject
                            val nid = o.get("id").asInt
                            val content = o.get("content").asString
                            pairs.add(nid to content)
                            nodesList.add(BrainView.Node(nid, content))
                        }
                        MemoryStore.replaceAll(this@MemoryActivity, pairs)
                        val links = d.getAsJsonArray("links")
                        val linkPairs = mutableListOf<Pair<Int, Int>>()
                        for (el in links) {
                            linkPairs.add(el.asJsonArray[0].asInt to el.asJsonArray[1].asInt)
                        }
                        runOnUiThread {
                            b.brainView.setData(nodesList, linkPairs) { node ->
                                AlertDialog.Builder(this@MemoryActivity)
                                    .setTitle("🧠 记忆内容")
                                    .setMessage(node.content)
                                    .setPositiveButton("好的", null)
                                    .show()
                            }
                            refresh()
                        }
                    },
                    onFailure = {}
                )
            }
        }
    }

    /** 50 稚币解锁大脑记忆图谱（本地记忆一并上云） */
    private fun unlockBrain() {
        val local = items.map { it.content }
        AlertDialog.Builder(this)
            .setTitle("🧠 解锁大脑记忆图谱")
            .setMessage("解锁后：\n· 记忆上云，换手机不丢失\n· 相关记忆自动连线成图谱\n· 一次性 50 稚币，永久有效\n\n当前本机有 ${items.size} 条记忆，将一并上传。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认解锁") { _, _ ->
                appScope.launch {
                    val import = org.json.JSONArray(local)
                    ImClient.post("/api/brain/unlock", mapOf("import" to import)).collect { r ->
                        r.fold(
                            onSuccess = {
                                Toast.makeText(this@MemoryActivity, "🧠 图谱已解锁，记忆已上云", Toast.LENGTH_LONG).show()
                                loadBrain()
                            },
                            onFailure = { e ->
                                Toast.makeText(this@MemoryActivity, e.message, Toast.LENGTH_LONG).show()
                            }
                        )
                    }
                }
            }
            .show()
    }

    /** 云端删除 */
    private fun syncDelete(m: MemoryStore.Memory) {
        val id = m.id.removePrefix("c").toLongOrNull() ?: return
        appScope.launch {
            ImClient.post("/api/brain/del", mapOf("id" to id)).collect {}
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        items.clear()
        items.addAll(MemoryStore.load(this))
        adapter.notifyDataSetChanged()
        b.tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE

        // 统计
        val msgs = AiStore.load(this)
        b.tvMsgCount.text = msgs.size.toString()
        b.tvMemCount.text = items.size.toString()
        val days = msgs.map { dayKey(it.ts) }.toMutableSet()
        items.forEach { days.add(dayKey(it.ts)) }
        b.tvDayCount.text = days.size.toString()

        // 最近 7 天柱状图（旧→新）
        val cal = Calendar.getInstance()
        val counts = IntArray(7)
        val labels = arrayOfNulls<String>(7).map { it ?: "" }.toTypedArray()
        val fmt = SimpleDateFormat("M/d", Locale.getDefault())
        for (i in 6 downTo 0) {
            cal.timeInMillis = System.currentTimeMillis() - i * 86400000L
            labels[6 - i] = fmt.format(cal.time)
        }
        val start = System.currentTimeMillis() - 6 * 86400000L
        msgs.forEach { m ->
            if (m.ts >= start) {
                val idx = ((m.ts - start) / 86400000L).toInt().coerceIn(0, 6)
                counts[idx]++
            }
        }
        b.chart.setData(counts, labels)
    }

    private fun dayKey(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(java.util.Date(ts))

    /** 手动新增 / 编辑 */
    private fun editDialog(m: MemoryStore.Memory?) {
        val et = EditText(this)
        et.hint = "例如：我喜欢睡前听轻音乐 / 我叫小明 / 我在学英语"
        et.setText(m?.content ?: "")
        et.minLines = 2
        val pad = 48
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0) }
        box.addView(et, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle(if (m == null) "添加记忆" else "编辑记忆")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isEmpty()) return@setPositiveButton
                if (m == null) MemoryStore.add(this, t)
                else MemoryStore.update(this, m.id, t)
                if (brainUnlocked) {
                    appScope.launch {
                        if (m == null) {
                            ImClient.post("/api/brain/add", mapOf(
                                "items" to org.json.JSONArray(listOf(t)))).collect {}
                        } else {
                            m.id.removePrefix("c").toLongOrNull()?.let { cid ->
                                ImClient.post("/api/brain/edit", mapOf(
                                    "id" to cid, "content" to t)).collect {}
                            }
                        }
                        runOnUiThread { loadBrain() }
                    }
                } else refresh()
            }
            .show()
    }

    /** 让模型从最近的聊天里自己总结记忆（输出 JSON 数组） */
    private fun extract() {
        val config = Store.loadConfig(this)
        if (config.apiKey.isBlank() || config.baseUrl.isBlank()) {
            Toast.makeText(this, "请先到「设置」里填好模型的 API 地址和密钥", Toast.LENGTH_LONG).show()
            return
        }
        val msgs = AiStore.load(this)
        if (msgs.size < 2) {
            Toast.makeText(this, "先去和 AI 聊几句，才有内容可提取", Toast.LENGTH_SHORT).show()
            return
        }
        val recent = msgs.takeLast(30).joinToString("\n") { "${if (it.role == "user") "用户" else "AI"}: ${it.content.take(200)}" }
        val existing = items.map { it.content }.toSet()
        val prompt = "下面是你和用户最近的对话记录。请从中提炼出值得长期记住的信息" +
            "（用户的习惯、喜好、身份、目标、重要事实等），" +
            "以 JSON 字符串数组输出，例如 [\"用户喜欢睡前听轻音乐\",\"用户正在学英语\"]。" +
            "只输出 JSON 数组，不要其他文字；没有值得记的就输出 []。\n\n对话记录：\n$recent"

        b.btnExtract.isEnabled = false
        b.btnExtract.text = "提取中…"
        appScope.launch {
            ApiClient.chat(config, listOf(Message(role = "user", content = prompt))) { result ->
                runOnUiThread {
                    b.btnExtract.isEnabled = true
                    b.btnExtract.text = "✨ 从聊天提取"
                    result.fold(
                        onSuccess = { reply ->
                            val found = parseArray(reply).filter { it.isNotBlank() && it !in existing }
                            if (found.isEmpty()) {
                                Toast.makeText(this@MemoryActivity, "没有发现新的可记内容", Toast.LENGTH_SHORT).show()
                            } else {
                                found.forEach { MemoryStore.add(this@MemoryActivity, it, source = "auto") }
                                if (brainUnlocked) {
                                    appScope.launch {
                                        ImClient.post("/api/brain/add", mapOf(
                                            "items" to org.json.JSONArray(found),
                                            "source" to "auto")).collect { _ ->
                                            runOnUiThread { loadBrain() }
                                        }
                                    }
                                } else refresh()
                                Toast.makeText(this@MemoryActivity, "已记住 ${found.size} 件事", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onFailure = { e ->
                            Toast.makeText(this@MemoryActivity, "提取失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }
        }
    }

    private fun parseArray(reply: String): List<String> = try {
        val s = reply.indexOf('[')
        val e = reply.lastIndexOf(']')
        if (s >= 0 && e > s) {
            val arr = com.google.gson.JsonParser().parse(reply.substring(s, e + 1)).asJsonArray
            arr.map { it.asString }
        } else emptyList()
    } catch (_: Exception) { emptyList() }

    class MemoryAdapter(
        private val items: List<MemoryStore.Memory>,
        val onEdit: (MemoryStore.Memory) -> Unit,
        val onDelete: (MemoryStore.Memory) -> Unit
    ) : RecyclerView.Adapter<MemoryAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val content: TextView = v.findViewById(R.id.tvContent)
            val meta: TextView = v.findViewById(R.id.tvMeta)
            val del: TextView = v.findViewById(R.id.btnDel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_memory, parent, false))

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = items[pos]
            h.content.text = m.content
            val src = if (m.source == "auto") "🤖 AI 提取" else "✍️ 手动"
            val time = SimpleDateFormat("M月d日", Locale.getDefault()).format(java.util.Date(m.ts))
            h.meta.text = "$src · $time"
            h.meta.setTextColor(if (m.source == "auto") Color.parseColor("#007AFF") else Color.parseColor("#8E8E93"))
            h.content.setOnClickListener { onEdit(m) }
            h.del.setOnClickListener { onDelete(m) }
        }

        override fun getItemCount() = items.size
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
