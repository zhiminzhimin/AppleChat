package com.example.applechat

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityAuthBinding
import kotlinx.coroutines.launch

class AuthActivity : AppCompatActivity() {
    private lateinit var b: ActivityAuthBinding
    /** 0=登录 1=注册 2=找回密码 */
    private var mode = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaHelper.initCtx(this)
        ImClient.initCtx(this)
        b = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(b.root)

        // 恢复本地保存的登录态（冷启动免重新登录）
        val prefs = getSharedPreferences("auth", MODE_PRIVATE)
        val savedToken = prefs.getString("token", "") ?: ""
        if (savedToken.isNotEmpty() && ImClient.getToken().isEmpty()) ImClient.setToken(savedToken)

        // 已登录直接进主界面
        if (ImClient.getToken().isNotEmpty()) {
            startActivity(Intent(this, MainActivity::class.java)); finish(); return
        }

        b.btnSwitchMode.setOnClickListener { setMode(if (mode == 0) 1 else 0) }
        b.btnForgot.setOnClickListener { setMode(if (mode == 2) 0 else 2) }
        b.btnSendCode.setOnClickListener { sendCode() }
        b.btnAuth.setOnClickListener { submit() }

        // 记住上次邮箱
        b.etEmail.setText(prefs.getString("email", "") ?: "")
        setMode(0)
    }

    private fun setMode(m: Int) {
        mode = m
        b.registerOnly.visibility = if (m == 0) View.GONE else View.VISIBLE
        b.nickRow.visibility = if (m == 1) View.VISIBLE else View.GONE
        b.btnForgot.visibility = if (m == 0) View.VISIBLE else View.GONE
        b.tvModeTitle.text = when (m) { 0 -> "登录"; 1 -> "注册"; else -> "找回密码" }
        b.btnAuth.text = when (m) { 0 -> "登录"; 1 -> "注册并登录"; else -> "重置密码" }
        b.btnSwitchMode.text = if (m == 1) "已有账号？去登录" else "没有账号？去注册"
        b.etPassword.hint = if (m == 2) "设置新密码（至少 6 位）" else "密码"
        b.etPassword.setText("")
        b.tvAuthStatus.text = ""
    }

    private fun sendCode() {
        val email = b.etEmail.text.toString().trim()
        if (!email.contains("@")) { Toast.makeText(this, "请填邮箱", Toast.LENGTH_SHORT).show(); return }
        b.tvAuthStatus.text = "发送中…"
        val path = if (mode == 2) "/api/reset/send_code" else "/api/send_code"
        appScope.launch {
            ImClient.post(path, mapOf("email" to email)).collect { r ->
                r.fold(
                    onSuccess = { d ->
                        // dev_code 为 JSON null（已配真实邮件通道）时不能调 asString，会闪退
                        val devEl = d.get("dev_code")
                        val dev = if (devEl == null || devEl.isJsonNull) null else devEl.asString
                        b.tvAuthStatus.text = if (dev != null) "验证码：$dev（测试模式，直接填这个）" else "验证码已发到邮箱，请查收（留意垃圾邮件）"
                    },
                    onFailure = { e ->
                        val msg = e.message ?: "未知错误"
                        b.tvAuthStatus.text = when {
                            msg.contains("已经注册过") -> "该邮箱已注册过，请直接登录或点「忘记密码」找回"
                            msg.contains("刚发过") -> msg
                            msg.contains("邮件发送失败") -> "邮件发不出去（QQ 邮箱可能拦截或地址不存在），换个邮箱试试"
                            else -> "发送失败：$msg"
                        }
                    }
                )
            }
        }
    }

    private fun submit() {
        val email = b.etEmail.text.toString().trim()
        val pwd = b.etPassword.text.toString()
        if (!email.contains("@")) { Toast.makeText(this, "请填邮箱", Toast.LENGTH_SHORT).show(); return }
        if (pwd.length < 6) { Toast.makeText(this, "密码至少 6 位", Toast.LENGTH_SHORT).show(); return }
        b.btnAuth.isEnabled = false
        b.tvAuthStatus.text = "请稍候…"

        appScope.launch {
            when (mode) {
                1 -> {
                    val code = b.etCode.text.toString().trim()
                    val nick = b.etNickname.text.toString().trim()
                    val invite = ""
                    ImClient.post("/api/register", mapOf(
                        "email" to email, "password" to pwd, "code" to code, "nickname" to nick
                    )).collect { rr ->
                        rr.fold(
                            onSuccess = { appScope.launch { loginAfterRegister(email, pwd) } },
                            onFailure = { e -> fail("注册失败：${e.message}") }
                        )
                    }
                }
                2 -> {
                    val code = b.etCode.text.toString().trim()
                    ImClient.post("/api/reset/password", mapOf(
                        "email" to email, "code" to code, "password" to pwd
                    )).collect { rr ->
                        rr.fold(
                            onSuccess = { appScope.launch { loginAfterRegister(email, pwd) } },
                            onFailure = { e -> fail("重置失败：${e.message}") }
                        )
                    }
                }
                else -> {
                    ImClient.post("/api/login", mapOf("email" to email, "password" to pwd)).collect { rr ->
                        rr.fold(
                            onSuccess = { d -> finishLogin(d.get("token")?.asString ?: "", d.get("uid")?.asInt ?: 0) },
                            onFailure = { e -> fail("登录失败：${e.message}") }
                        )
                    }
                }
            }
        }
    }

    private suspend fun loginAfterRegister(email: String, pwd: String) {
        ImClient.post("/api/login", mapOf("email" to email, "password" to pwd)).collect { rr ->
            rr.fold(
                onSuccess = { d -> finishLogin(d.get("token")?.asString ?: "", d.get("uid")?.asInt ?: 0) },
                onFailure = { e -> fail("自动登录失败：${e.message}") }
            )
        }
    }

    private fun finishLogin(token: String, uid: Int) {
        if (token.isEmpty()) { fail("登录失败：没有返回 token"); return }
        ImClient.setToken(token)
        getSharedPreferences("auth", MODE_PRIVATE).edit()
            .putString("email", b.etEmail.text.toString().trim())
            .putString("token", token).putInt("uid", uid).apply()
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun fail(msg: String) {
        b.btnAuth.isEnabled = true
        b.tvAuthStatus.text = msg
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
