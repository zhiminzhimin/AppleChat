package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityWalletBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 稚币钱包：余额 + 收支记录 */
class WalletActivity : AppCompatActivity() {

    private lateinit var b: ActivityWalletBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityWalletBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)
        b.btnBack.setOnClickListener { finish() }
        load()
    }

    private fun load() {
        appScope.launch {
            ImClient.get("/api/wallet").collect { r ->
                r.fold(
                    onSuccess = { d -> render(d) },
                    onFailure = { e ->
                        Toast.makeText(this@WalletActivity, e.message, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    private fun render(d: com.google.gson.JsonObject) {
        b.tvBalance.text = d.get("balance")?.asInt?.toString() ?: "0"
        val arr = d.getAsJsonArray("items")
        b.listBox.removeAllViews()
        if (arr == null || arr.size() == 0) {
            b.tvEmpty.visibility = View.VISIBLE
            return
        }
        b.tvEmpty.visibility = View.GONE
        val fmt = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
        for (el in arr) {
            val o = el.asJsonObject
            val delta = o.get("delta").asInt
            val kind = o.get("kind").asString
            val icon = when (kind) {
                "mint", "admin" -> "🏦"
                "transfer" -> "💸"
                "redpacket" -> "🧧"
                "claim" -> "🧧"
                "purchase" -> "🛍️"
                else -> "💰"
            }
            val title = when (kind) {
                "mint", "admin" -> "开发者发放"
                "transfer" -> if (delta > 0) "收到转账" else "转账给好友"
                "redpacket" -> "发出红包"
                "claim" -> "领取红包"
                "purchase" -> "购买个性化"
                else -> kind
            }
            val peer = if (o.has("peer") && !o.get("peer").isJsonNull && o.get("peer").asInt > 0)
                " · 对方 ${o.get("peer").asInt}" else ""
            val note = o.get("note")?.takeIf { !it.isJsonNull }?.asString ?: ""

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            row.addView(TextView(this).apply { text = icon; textSize = 20f })
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                }
            }
            mid.addView(TextView(this).apply {
                text = title + peer
                setTextAppearance(this@WalletActivity, R.style.TextBody)
                textSize = 14f
            })
            if (note.isNotBlank()) mid.addView(TextView(this).apply {
                text = note
                setTextAppearance(this@WalletActivity, R.style.TextCaption)
                textSize = 11f
            })
            mid.addView(TextView(this).apply {
                text = fmt.format(Date(o.get("created_at").asLong * 1000))
                setTextAppearance(this@WalletActivity, R.style.TextCaption)
                textSize = 11f
                alpha = 0.7f
            })
            row.addView(mid)
            row.addView(TextView(this).apply {
                text = (if (delta > 0) "+" else "") + delta
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (delta > 0) getColor(R.color.green) else getColor(R.color.text_primary))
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
