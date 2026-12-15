package com.example.applechat

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityMeBinding
import kotlinx.coroutines.launch

/** 「我的」：个人资料 + 个人资产（稚币） */
class MeActivity : AppCompatActivity() {

    private lateinit var b: ActivityMeBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMeBinding.inflate(layoutInflater)
        setContentView(b.root)
        ThemeHelper.applyGlobalBackground(this, b.root)
        SwipeNav.attach(this)

        b.btnBack.setOnClickListener { finish() }
        b.btnEditProfile.setOnClickListener { startActivity(Intent(this, ProfileActivity::class.java)) }
        b.btnWalletDetail.setOnClickListener { startActivity(Intent(this, WalletActivity::class.java)) }
        b.btnQr.setOnClickListener { showQrCard() }
        b.btnMoments.setOnClickListener { startActivity(Intent(this, MomentsActivity::class.java)) }
        b.btnFavorites.setOnClickListener { startActivity(Intent(this, FavoritesActivity::class.java)) }
        b.btnWallet.setOnClickListener { startActivity(Intent(this, WalletActivity::class.java)) }
        // 隐身/在线/忙碌状态切换已移至主页左上角
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.applyGlobalBackground(this, b.root)   // 全局背景（与聊天背景独立）
        load()
    }

    /** 我的名片二维码：对方在主页右上角扫码即可发送好友申请 */
    private fun showQrCard() {
        val uid = b.tvMyUid.text.toString().removePrefix("编号").trim().toIntOrNull() ?: return
        val nick = b.tvMyNick.text.toString()
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(48, 32, 48, 16)
        }
        val iv = android.widget.ImageView(this).apply {
            setImageBitmap(QrHelper.make(QrHelper.PREFIX + uid, 720))
        }
        box.addView(iv, android.widget.LinearLayout.LayoutParams(600, 600))
        box.addView(android.widget.TextView(this).apply {
            text = "「$nick」的好友名片码\n让对方在主页右上角扫码即可加你"
            gravity = android.view.Gravity.CENTER
            textSize = 13f
            setPadding(0, 20, 0, 0)
        })
        android.app.AlertDialog.Builder(this).setTitle("我的二维码名片")
            .setView(box).setPositiveButton("完成", null).show()
    }

    private fun load() {
        // 本地缓存先渲染
        renderAvatar(ProfileStore.myAvatar(this))
        b.tvMyNick.text = ProfileStore.myNick(this).ifBlank { "加载中…" }
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            val uid = d.get("uid")?.asInt ?: 0
                            b.tvMyUid.text = "编号 $uid"
                            d.get("nickname")?.takeIf { !it.isJsonNull }?.asString?.let {
                                b.tvMyNick.text = it; ProfileStore.setMyNick(this@MeActivity, it)
                            }
                            d.get("avatar")?.takeIf { !it.isJsonNull }?.asString?.let {
                                ProfileStore.setMyAvatar(this@MeActivity, it)
                                renderAvatar(it)
                            }
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { Toast.makeText(this@MeActivity, e.message, Toast.LENGTH_SHORT).show() }
                    }
                )
            }
            ImClient.get("/api/wallet").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread { b.tvBalance.text = d.get("balance")?.asInt?.toString() ?: "0" }
                    },
                    onFailure = {}
                )
            }
        }
    }

    private fun renderAvatar(a: String) {
        if (a.startsWith("/f/")) {
            b.tvMyAvatar.visibility = View.GONE
            b.ivMyAvatar.visibility = View.VISIBLE
            val key = "me:$a"
            b.ivMyAvatar.tag = key
            MediaHelper.loadBitmap(a, 240) { bmp ->
                if (b.ivMyAvatar.tag == key && bmp != null) b.ivMyAvatar.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            b.ivMyAvatar.visibility = View.GONE
            b.tvMyAvatar.visibility = View.VISIBLE
            b.tvMyAvatar.text = a.ifBlank { "🐱" }
        }
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
