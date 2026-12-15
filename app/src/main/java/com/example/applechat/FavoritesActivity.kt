package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.applechat.databinding.ActivityFavoritesBinding
import com.google.gson.JsonObject
import kotlinx.coroutines.launch

/** 我的收藏：展示收藏的消息与帖子，可取消收藏。 */
class FavoritesActivity : AppCompatActivity() {
    private lateinit var b: ActivityFavoritesBinding
    private val items = mutableListOf<Fav>()
    private lateinit var adapter: FavAdapter

    data class Fav(val id: Int, val kind: String, val refId: String, val room: String,
                   val content: String, val extra: String, val createdAt: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFavoritesBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)
        b.btnBack.setOnClickListener { finish() }

        adapter = FavAdapter(items,
            onRemove = { fav -> removeFav(fav) },
            onOpen = { fav -> openFav(fav) })
        b.rvFavorites.layoutManager = LinearLayoutManager(this)
        b.rvFavorites.adapter = adapter
        load()
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.applyGlobalBackground(this, b.root)
    }

    private fun load() {
        appScope.launch {
            ImClient.get("/api/favorites").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        val arr = d.getAsJsonArray("items")
                        items.clear()
                        arr?.forEach { el ->
                            val o = el.asJsonObject
                            items.add(Fav(
                                o.get("id")?.asInt ?: 0,
                                o.get("kind")?.asString ?: "",
                                o.get("ref_id")?.asString ?: "",
                                o.get("room")?.asString ?: "",
                                o.get("content")?.asString ?: "",
                                o.get("extra")?.asString ?: "",
                                o.get("created_at")?.asLong ?: 0
                            ))
                        }
                        runOnUiThread {
                            adapter.notifyDataSetChanged()
                            b.tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                            b.rvFavorites.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                        }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@FavoritesActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun removeFav(fav: Fav) {
        appScope.launch {
            ImClient.post("/api/favorite/remove", mapOf("kind" to fav.kind, "ref_id" to fav.refId)).collect { r ->
                r.fold(
                    onSuccess = {
                        items.remove(fav)
                        runOnUiThread { adapter.notifyDataSetChanged(); Toast.makeText(this@FavoritesActivity, "已取消收藏", Toast.LENGTH_SHORT).show() }
                    },
                    onFailure = { e -> runOnUiThread { Toast.makeText(this@FavoritesActivity, e.message, Toast.LENGTH_SHORT).show() } }
                )
            }
        }
    }

    private fun openFav(fav: Fav) {
        if (fav.kind == "plaza") {
            startActivity(android.content.Intent(this, PlazaActivity::class.java))
        } else if (fav.room.isNotBlank()) {
            val title = try {
                val e = org.json.JSONObject(fav.extra); e.optString("nick", "对话")
            } catch (_: Exception) { "对话" }
            startActivity(android.content.Intent(this, ChatActivity::class.java)
                .putExtra("room", fav.room).putExtra("title", title))
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

    class FavAdapter(
        private val data: MutableList<Fav>,
        private val onRemove: (Fav) -> Unit,
        private val onOpen: (Fav) -> Unit
    ) : RecyclerView.Adapter<FavAdapter.VH>() {
        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: android.widget.TextView = v.findViewById(R.id.favIcon)
            val nick: android.widget.TextView = v.findViewById(R.id.favNick)
            val content: android.widget.TextView = v.findViewById(R.id.favContent)
            val time: android.widget.TextView = v.findViewById(R.id.favTime)
        }
        override fun onCreateViewHolder(parent: android.view.ViewGroup, type: Int): VH {
            val v = android.view.LayoutInflater.from(parent.context).inflate(R.layout.item_favorite, parent, false)
            return VH(v)
        }
        override fun onBindViewHolder(h: VH, pos: Int) {
            val f = data[pos]
            val isPlaza = f.kind == "plaza"
            h.icon.text = if (isPlaza) "📢" else "💬"
            var nick = ""
            var body = f.content
            try {
                val e = org.json.JSONObject(f.extra)
                nick = e.optString("nick", "")
            } catch (_: Exception) {}
            h.nick.text = (if (isPlaza) "广场帖子" else (nick.ifBlank { "消息" })) +
                "  ·  " + android.text.format.DateFormat.format("MM-dd HH:mm", f.createdAt * 1000)
            // 位置消息显示为可读文字
            body = if (body.startsWith("loc:")) {
                val p = body.removePrefix("loc:").split(",", limit = 4)
                "📍 ${p.getOrNull(2) ?: "位置"} ${p.getOrNull(3) ?: ""}".trim()
            } else body.replace('\n', ' ')
            h.content.text = body.take(120)
            h.itemView.setOnClickListener { onOpen(f) }
            h.itemView.setOnLongClickListener {
                androidx.appcompat.app.AlertDialog.Builder(h.itemView.context)
                    .setItems(arrayOf("取消收藏")) { _, _ -> onRemove(f) }.show()
                true
            }
        }
        override fun getItemCount() = data.size
    }
}
