package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityBroadcastBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 全员广播列表：开发者推送的公告按时间倒序展示 */
class BroadcastActivity : AppCompatActivity() {

    private lateinit var b: ActivityBroadcastBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBroadcastBinding.inflate(layoutInflater)
        setContentView(b.root)
        SwipeNav.attach(this)
        b.btnBack.setOnClickListener { finish() }
        load()
    }

    private fun load() {
        appScope.launch {
            ImClient.get("/api/broadcasts").collect { r ->
                r.fold(
                    onSuccess = { d -> render(d.getAsJsonArray("items")) },
                    onFailure = { e ->
                        b.tvStatus.visibility = View.VISIBLE
                        b.tvStatus.text = "加载失败：${e.message}"
                    }
                )
            }
        }
    }

    private fun render(arr: com.google.gson.JsonArray?) {
        b.listBox.removeAllViews()
        if (arr == null || arr.size() == 0) {
            b.tvStatus.visibility = View.VISIBLE
            b.tvStatus.text = "暂无广播"
            return
        }
        b.tvStatus.visibility = View.GONE
        val fmt = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
        for (el in arr) {
            val o = el.asJsonObject
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            row.addView(TextView(this).apply {
                text = o.get("content").asString
                setTextAppearance(this@BroadcastActivity, R.style.TextBody)
                textSize = 14f
            })
            row.addView(TextView(this).apply {
                text = "📢 ${fmt.format(Date(o.get("created_at").asLong * 1000))}"
                setTextAppearance(this@BroadcastActivity, R.style.TextCaption)
                textSize = 11f
                setPadding(0, dp(4), 0, 0)
            })
            b.listBox.addView(row)
            if (arr.indexOf(el) < arr.size() - 1) {
                b.listBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(0xFFE5E5EA.toInt())
                })
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
