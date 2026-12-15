package com.example.applechat

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityProfileBinding
import kotlinx.coroutines.launch

/** 个人资料：改自己头像（表情 / 图片）+ 昵称 + AI 名称 */
class ProfileActivity : AppCompatActivity() {

    private lateinit var b: ActivityProfileBinding
    private var myUid = 0
    private var avatar = ""   // emoji 字符 或 /f/xxx 图片路径
    private var aiAvatar = "" // AI 小伙伴头像（emoji 或 /f/xxx，云端保存）

    private val imgPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { openCropDialog(it, forAi = false) }
    }
    private val aiImgPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { openCropDialog(it, forAi = true) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(b.root)
        SwipeNav.attach(this)

        b.btnBack.setOnClickListener { finish() }
        b.btnEmoji.setOnClickListener { emojiDialog() }
        b.btnUpload.setOnClickListener { imgPicker.launch("image/*") }
        b.btnAiAvatar.setOnClickListener { aiImgPicker.launch("image/*") }
        b.btnSave.setOnClickListener { save() }

        load()
    }

    private fun load() {
        // 先用本地缓存占位，再用服务器数据校正
        b.etNick.setText(ProfileStore.myNick(this))
        b.etAiName.setText(ProfileStore.aiName(this))
        renderAvatar(ProfileStore.myAvatar(this))
        appScope.launch {
            ImClient.get("/api/me").collect { r ->
                r.fold(
                    onSuccess = { d ->
                        runOnUiThread {
                            myUid = d.get("uid")?.asInt ?: 0
                            b.tvUid.text = "编号 $myUid"
                            d.get("nickname")?.takeIf { !it.isJsonNull }?.asString?.let {
                                b.etNick.setText(it); ProfileStore.setMyNick(this@ProfileActivity, it)
                            }
                            d.get("avatar")?.takeIf { !it.isJsonNull }?.asString?.let {
                                avatar = it; ProfileStore.setMyAvatar(this@ProfileActivity, it); renderAvatar(it)
                            }
                            d.get("bio")?.takeIf { !it.isJsonNull }?.asString?.let {
                                b.etBio.setText(it)
                            }
                            d.get("ai_avatar")?.takeIf { !it.isJsonNull }?.asString?.let {
                                aiAvatar = it; ProfileStore.setAiAvatar(this@ProfileActivity, it); renderAiAvatar(it)
                            }
                        }
                    },
                    onFailure = { e ->
                        runOnUiThread { Toast.makeText(this@ProfileActivity, e.message, Toast.LENGTH_SHORT).show() }
                    }
                )
            }
        }
    }

    private fun renderAvatar(a: String) {
        if (a.startsWith("/f/")) {
            b.tvAvatar.visibility = View.GONE
            b.ivAvatar.visibility = View.VISIBLE
            val key = "avatar:$a"
            b.ivAvatar.tag = key
            MediaHelper.loadBitmap(a, 240) { bmp ->
                if (b.ivAvatar.tag == key && bmp != null) b.ivAvatar.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            b.ivAvatar.visibility = View.GONE
            b.tvAvatar.visibility = View.VISIBLE
            b.tvAvatar.text = a.ifBlank { "🐱" }
        }
    }

    private fun emojiDialog() {
        val emojis = ProfileStore.EMOJI_AVATARS
        val grid = GridLayout(this).apply {
            columnCount = 6
            setPadding(32, 24, 32, 8)
        }
        emojis.forEach { e ->
            val tv = TextView(this).apply {
                text = e
                textSize = 26f
                gravity = android.view.Gravity.CENTER
                setPadding(16, 16, 16, 16)
                setOnClickListener {
                    avatar = e
                    renderAvatar(e)
                    dlg?.dismiss()
                }
            }
            grid.addView(tv)
        }
        dlg = AlertDialog.Builder(this)
            .setTitle("选一个表情头像")
            .setView(grid)
            .setNegativeButton("取消", null)
            .show()
    }

    private var dlg: AlertDialog? = null

    /** 选图后先圆形裁剪：双指缩放、拖动，确认后上传（圆外透明） */
    private fun openCropDialog(uri: Uri, forAi: Boolean) {
        val bmp = try {
            contentResolver.openInputStream(uri)?.use {
                // 降采样防大图 OOM
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeStream(it, null, opts)
                var sample = 1
                while (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048) sample *= 2
                val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                contentResolver.openInputStream(uri)?.use { s2 ->
                    android.graphics.BitmapFactory.decodeStream(s2, null, o2)
                } ?: android.graphics.BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (e: Exception) { null }
        if (bmp == null) {
            Toast.makeText(this, "读取图片失败", Toast.LENGTH_SHORT).show()
            return
        }
        val cropView = AvatarCropView(this).apply { setBitmap(bmp) }
        val box = android.widget.FrameLayout(this).apply {
            addView(cropView, android.widget.FrameLayout.LayoutParams(
                dp(300), dp(300), android.view.Gravity.CENTER))
            setPadding(24, 16, 24, 16)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (forAi) "圆形裁剪 AI 头像" else "圆形裁剪头像")
            .setMessage("双指缩放 / 拖动调整，取圆形区域（圆外透明）")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cropped = cropView.crop(512)
                if (cropped == null) {
                    Toast.makeText(this, "裁剪失败，请重试", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dlg.dismiss()
                if (forAi) uploadAiBitmap(cropped) else uploadAvatar(cropped)
            }
        }
        dlg.show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** 上传裁剪后的本人头像 */
    private fun uploadAvatar(bmp: android.graphics.Bitmap) {
        Toast.makeText(this, "上传头像中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadBitmap(this@ProfileActivity, bmp)
            runOnUiThread {
                r.fold(
                    onSuccess = { path ->
                        avatar = path
                        renderAvatar(path)
                        Toast.makeText(this@ProfileActivity, "头像已上传，记得点「保存」", Toast.LENGTH_SHORT).show()
                    },
                    onFailure = { e ->
                        Toast.makeText(this@ProfileActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }
    }

    private fun save() {
        val nick = b.etNick.text.toString().trim()
        val aiName = b.etAiName.text.toString().trim()
        val bio = b.etBio.text.toString().trim()
        if (nick.isEmpty()) {
            Toast.makeText(this, "昵称不能为空", Toast.LENGTH_SHORT).show()
            return
        }
        b.btnSave.isEnabled = false
        appScope.launch {
            val r = ImClient.post("/api/profile", mapOf(
                "nickname" to nick, "avatar" to avatar, "ai_avatar" to aiAvatar, "bio" to bio))
            runOnUiThread {
                b.btnSave.isEnabled = true
                r.fold(
                    onSuccess = {
                        ProfileStore.setMyNick(this@ProfileActivity, nick)
                        ProfileStore.setMyAvatar(this@ProfileActivity, avatar)
                        ProfileStore.setAiName(this@ProfileActivity, aiName)
                        ProfileStore.setAiAvatar(this@ProfileActivity, aiAvatar)
                        Toast.makeText(this@ProfileActivity, "已保存 ✅", Toast.LENGTH_SHORT).show()
                        finish()
                    },
                    onFailure = { e ->
                        Toast.makeText(this@ProfileActivity, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }
    }

    /** AI 头像预览 */
    private fun renderAiAvatar(a: String) {
        if (a.startsWith("/f/")) {
            b.tvAiAvatar.visibility = View.GONE
            b.ivAiAvatar.visibility = View.VISIBLE
            val key = "ai:$a"
            b.ivAiAvatar.tag = key
            MediaHelper.loadBitmap(a, 240) { bmp ->
                if (b.ivAiAvatar.tag == key && bmp != null) b.ivAiAvatar.setImageBitmap(AvatarHelper.circle(bmp))
            }
        } else {
            b.ivAiAvatar.visibility = View.GONE
            b.tvAiAvatar.visibility = View.VISIBLE
            b.tvAiAvatar.text = a.ifBlank { "✨" }
        }
    }

    /** 上传裁剪后的 AI 头像 */
    private fun uploadAiBitmap(bmp: android.graphics.Bitmap) {
        Toast.makeText(this, "上传 AI 头像中…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            val r = MediaHelper.uploadBitmap(this@ProfileActivity, bmp)
            r.fold(
                onSuccess = { path ->
                    aiAvatar = path
                    ProfileStore.setAiAvatar(this@ProfileActivity, path)
                    runOnUiThread { renderAiAvatar(path) }
                },
                onFailure = { e ->
                    runOnUiThread { Toast.makeText(this@ProfileActivity, "上传失败：${e.message}", Toast.LENGTH_LONG).show() }
                }
            )
        }
    }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }

}
