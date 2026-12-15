package com.example.applechat

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityOtherBinding

/** 「其他」模块：今日运势（六爻占卜）、狼人杀 */
class OtherActivity : AppCompatActivity() {
    private lateinit var b: ActivityOtherBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityOtherBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnFortune.setOnClickListener { startActivity(Intent(this, FortuneActivity::class.java)) }
        b.btnWerewolf.setOnClickListener { startActivity(Intent(this, WerewolfActivity::class.java)) }
    }
}
