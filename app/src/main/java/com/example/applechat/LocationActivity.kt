package com.example.applechat

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.applechat.databinding.ActivityLocationBinding

/**
 * 位置选择：获取当前 GPS 坐标（系统定位），可自定义名称/地址，返回 loc: 编码串。
 * 展示时跳转腾讯地图网页版（合规地图服务商），不在应用内嵌第三方境外地图。
 * 编码格式：loc:lat,lng,名称,地址
 */
class LocationActivity : AppCompatActivity() {
    private lateinit var b: ActivityLocationBinding
    private var lat = 0.0
    private var lng = 0.0
    private var locating = false

    companion object {
        const val EXTRA_LOC = "loc_result"
        // 常见城市预设（经纬度，GCJ-02 近似），无定位权限时也可选用
        val PRESETS = listOf(
            "北京市|39.9042|116.4074|北京市",
            "上海市|31.2304|121.4737|上海市",
            "广州市|23.1291|113.2644|广州市",
            "深圳市|22.5431|114.0579|深圳市",
            "杭州市|30.2741|120.1551|杭州市",
            "成都市|30.5728|104.0668|成都市",
            "武汉市|30.5928|114.3055|武汉市",
            "西安市|34.3416|108.9398|西安市"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityLocationBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnLocate.setOnClickListener { getLocation() }
        b.btnPreset.setOnClickListener { showPresets() }
        b.btnSend.setOnClickListener { sendResult() }
    }

    private fun hasLocPerm() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun getLocation() {
        if (!hasLocPerm()) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 2002)
            return
        }
        b.tvCoord.text = "正在定位…"
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                lat = loc.latitude; lng = loc.longitude
                b.tvCoord.text = "坐标：%.5f, %.5f".format(lat, lng)
                if (b.etName.text.isBlank()) b.etName.setText("我的位置")
                locating = false
                Toast.makeText(this@LocationActivity, "定位成功", Toast.LENGTH_SHORT).show()
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
        }
        try {
            val last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null) {
                lat = last.latitude; lng = last.longitude
                b.tvCoord.text = "坐标：%.5f, %.5f（上次定位）".format(lat, lng)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0L, 0f, listener, Looper.getMainLooper())
                locating = true
            }
        } catch (e: Exception) {
            b.tvCoord.text = "定位失败：${e.message}"
        }
    }

    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, grant: IntArray) {
        super.onRequestPermissionsResult(req, perms, grant)
        if (req == 2002 && grant.any { it == PackageManager.PERMISSION_GRANTED }) getLocation()
        else Toast.makeText(this, "未获得定位权限，可选择预设城市", Toast.LENGTH_SHORT).show()
    }

    private fun showPresets() {
        val names = PRESETS.map { it.split("|")[0] }.toTypedArray()
        AlertDialog.Builder(this).setTitle("选择城市").setItems(names) { _, i ->
            val p = PRESETS[i].split("|")
            lat = p[1].toDouble(); lng = p[2].toDouble()
            b.tvCoord.text = "坐标：%.5f, %.5f".format(lat, lng)
            b.etName.setText(p[0]); b.etAddr.setText(p[3])
        }.show()
    }

    private fun sendResult() {
        if (lat == 0.0 && lng == 0.0) {
            Toast.makeText(this, "请先定位或选择城市", Toast.LENGTH_SHORT).show(); return
        }
        val name = b.etName.text.toString().ifBlank { "位置" }.replace(",", "，").replace("|", "")
        val addr = b.etAddr.text.toString().replace(",", "，").replace("|", "")
        val loc = "loc:$lat,$lng,$name,$addr"
        intent.putExtra(EXTRA_LOC, loc)
        setResult(RESULT_OK, intent)
        finish()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        SwipeNav.dispatch(this, ev)
        return super.dispatchTouchEvent(ev)
    }
}

/** 在内嵌地图页就地展示位置（腾讯地图网页版，合规、不跳转外部应用）。 */
fun openLocationMap(ctx: Context, lat: Double, lng: Double, name: String, addr: String = "") {
    try {
        val i = android.content.Intent(ctx, MapActivity::class.java)
            .putExtra("lat", lat)
            .putExtra("lng", lng)
            .putExtra("name", name)
            .putExtra("addr", addr)
        ctx.startActivity(i)
    } catch (e: Exception) {
        Toast.makeText(ctx, "打开地图失败：${e.message}", Toast.LENGTH_SHORT).show()
    }
}
