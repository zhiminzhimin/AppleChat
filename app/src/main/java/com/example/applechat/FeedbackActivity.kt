package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityFeedbackBinding
import kotlinx.coroutines.launch

/**
 * 问题与意见反馈：用户提交后直达开发者管理台（未读/已读状态）。
 */
class FeedbackActivity : AppCompatActivity() {

    private lateinit var b: ActivityFeedbackBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFeedbackBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnSubmit.setOnClickListener { submit() }
        loadMine()
    }

    private fun loadMine() {
        appScope.launch {
            ImClient.get("/api/feedback/mine").collect { r ->
                r.fold(
                    onSuccess = { d -> runOnUiThread { renderMine(d) } },
                    onFailure = {})
            }
        }
    }

    private fun renderMine(d: com.google.gson.JsonObject) {
        b.myFeedbackBox.removeAllViews()
        val arr = d.getAsJsonArray("items")
        if (arr == null || arr.size() == 0) {
            b.myFeedbackBox.addView(TextView(this).apply {
                text = "还没有提交过反馈"
                setTextColor(getColor(R.color.text_secondary)); textSize = 13f
                setPadding(0, dp(10), 0, dp(4))
            })
            return
        }
        for (el in arr) {
            val o = el.asJsonObject
            b.myFeedbackBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = getDrawable(R.drawable.bg_bar_card)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                val lp = LinearLayout.LayoutParams(-1, -2)
                lp.topMargin = dp(8)
                layoutParams = lp
                addView(TextView(this@FeedbackActivity).apply {
                    text = o.get("content")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    textSize = 14f
                    setTextColor(getColor(R.color.text_primary))
                })
                addView(TextView(this@FeedbackActivity).apply {
                    val read = o.get("status")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                    val ts = o.get("created_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0
                    text = java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date(ts * 1000)) +
                        if (read == 1) " · 开发者已查看" else " · 等待开发者查看"
                    textSize = 11f
                    setTextColor(if (read == 1) 0xFF27AE60.toInt() else getColor(R.color.text_secondary))
                    setPadding(0, dp(6), 0, 0)
                })
            })
        }
    }

    private fun submit() {
        val content = b.etFeedback.text.toString().trim()
        if (content.isBlank()) { Toast.makeText(this, "写点什么再提交吧", Toast.LENGTH_SHORT).show(); return }
        appScope.launch {
            ImClient.post("/api/feedback/add", mapOf("content" to content)).collect { r ->
                r.fold(
                    onSuccess = { runOnUiThread {
                        Toast.makeText(this@FeedbackActivity, "已提交，感谢你的反馈 ❤️", Toast.LENGTH_SHORT).show()
                        b.etFeedback.setText("")
                        loadMine()
                    } },
                    onFailure = { e -> runOnUiThread {
                        Toast.makeText(this@FeedbackActivity, e.message ?: "提交失败", Toast.LENGTH_LONG).show() } }
                )
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}