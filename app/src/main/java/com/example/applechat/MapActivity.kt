package com.example.applechat

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityMapBinding

/**
 * 内嵌位置查看页：Canvas 自绘模拟地图 + 位置详情卡。
 * 完全本地渲染，零网络依赖、零第三方 SDK，必定显示。
 */
class MapActivity : AppCompatActivity() {

    private lateinit var b: ActivityMapBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMapBinding.inflate(layoutInflater)
        setContentView(b.root)

        val lat = intent.getDoubleExtra("lat", 0.0)
        val lng = intent.getDoubleExtra("lng", 0.0)
        val name = intent.getStringExtra("name") ?: "位置"
        val addr = intent.getStringExtra("addr") ?: ""

        b.tvMapTitle.text = name
        b.btnBack.setOnClickListener { finish() }
        b.tvLocName.text = name
        b.tvLocAddr.text = addr.ifBlank { "（未填写地址）" }
        b.tvLocCoord.text = "经纬度：%.5f, %.5f".format(lat, lng)

        // 用坐标生成稳定的街区随机种子：同一位置每次打开地图形态一致
        b.mapCanvas.setSeed(((lat * 100000).toLong() * 31 + (lng * 100000).toLong()))
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }
}