package com.example.applechat

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.applechat.databinding.ActivityFortuneBinding
import java.util.Calendar
import kotlin.random.Random

/**
 * 今日运势 · 六爻占卜：
 * 以三枚铜钱摇六爻成卦（老阴/老阳为动爻），得本卦与变卦，
 * 依先天六十四卦给出卦辞、逐爻解读与今日宜忌。
 */
class FortuneActivity : AppCompatActivity() {

    private lateinit var b: ActivityFortuneBinding
    private val rng = Random(System.currentTimeMillis())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityFortuneBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        b.btnCast.setOnClickListener { cast() }
        showTodayGua()
    }

    /** 今日卦（按日期取一卦，作为每日参考） */
    private fun showTodayGua() {
        val cal = Calendar.getInstance()
        val day = cal.get(Calendar.DAY_OF_YEAR)
        val g = FortuneData.list[(day * 7 + cal.get(Calendar.YEAR)) % 64]
        b.tvTodayGua.text = "📅 今日卦（${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日）：${g.name} · ${g.text}"
    }

    /** 摇卦：每次三枚铜钱，共六爻（自下而上） */
    private fun cast() {
        val yao = ArrayList<Pair<Int, Boolean>>()   // (0阴1阳, 是否动爻)
        val coins = ArrayList<Int>()
        repeat(6) {
            val backs = (0 until 3).count { rng.nextBoolean() }   // 背数
            coins.add(backs)
            yao.add(
                when (backs) {
                    3 -> 1 to true    // 老阳（三背）动
                    0 -> 0 to true    // 老阴（三字）动
                    2 -> 1 to false   // 少阳
                    else -> 0 to false // 少阴
                })
        }
        renderCast(yao, coins)
    }

    /** 渲染卦象 + 解读 */
    private fun renderCast(yao: List<Pair<Int, Boolean>>, coins: List<Int>) {
        val lines = yao.map { it.first }                   // 自下而上
        val moving = yao.mapIndexed { i, p -> if (p.second) i else -1 }.filter { it >= 0 }
        val changed = lines.toMutableList()
        moving.forEach { changed[it] = if (changed[it] == 1) 0 else 1 }

        val benNo = guaNo(lines)
        var bianNo = benNo
        if (moving.isNotEmpty()) bianNo = guaNo(changed)
        val ben = FortuneData.list[benNo - 1]
        val bian = FortuneData.list[bianNo - 1]

        // 卦名与摘要
        b.tvGuaName.text = if (moving.isEmpty()) ben.name else "${ben.name} → ${bian.name}"
        b.tvGuaInfo.text = "本卦 ${ben.name}（第 $benNo 卦）" +
            (if (moving.isEmpty()) "" else "，变卦 ${bian.name}（第 $bianNo 卦），动爻：${moving.map { it + 1 }.joinToString("、")}")

        // 六爻图
        b.yaoBox.removeAllViews()
        for (i in 5 downTo 0) {
            val isYang = lines[i] == 1
            val isMoving = moving.contains(i)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val label = TextView(this).apply {
                text = listOf("初", "二", "三", "四", "五", "上")[i]
                setTextAppearance(this@FortuneActivity, R.style.TextCaption)
                layoutParams = LinearLayout.LayoutParams(dp(26), -2)
            }
            row.addView(label)
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (isYang) {
                line.addView(View(this).apply {
                    setBackgroundColor(if (isMoving) Color.parseColor("#E34A33") else Color.parseColor("#1C1C1E"))
                    layoutParams = LinearLayout.LayoutParams(dp(150), dp(7))
                })
            } else {
                line.addView(View(this).apply {
                    setBackgroundColor(if (isMoving) Color.parseColor("#E34A33") else Color.parseColor("#1C1C1E"))
                    layoutParams = LinearLayout.LayoutParams(dp(66), dp(7))
                })
                line.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(7))
                })
                line.addView(View(this).apply {
                    setBackgroundColor(if (isMoving) Color.parseColor("#E34A33") else Color.parseColor("#1C1C1E"))
                    layoutParams = LinearLayout.LayoutParams(dp(66), dp(7))
                })
            }
            row.addView(line)
            val mark = TextView(this).apply {
                text = if (isMoving) (if (isYang) " ○ 动" else " × 动") else ""
                setTextColor(Color.parseColor("#E34A33"))
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            }
            row.addView(mark)
            b.yaoBox.addView(row)
        }

        // 解读
        b.resultBox.visibility = View.VISIBLE
        val sb = StringBuilder()
        sb.append("【${ben.name}】${ben.text}\n")
        if (moving.isNotEmpty()) {
            sb.append("\n【变卦 ${bian.name}】${bian.text}\n")
            sb.append(FortuneData.movingNote[moving.size] ?: "")
        }
        b.tvSummary.text = sb.toString()

        // 逐爻
        val yd = StringBuilder()
        for (i in 0..5) {
            val mark = if (moving.contains(i)) "（动爻）" else ""
            yd.append("· ${FortuneData.positionText[i]}$mark\n")
        }
        b.tvYaoDetail.text = yd.toString()

        // 建议与宜忌
        val tone = if (moving.isNotEmpty()) {
            // 有变爻时，以变卦的倾向为最终判断
            bian.tone
        } else ben.tone
        val list = FortuneData.advice[tone] ?: FortuneData.advice[1]!!
        b.tvAdvice.text = "【今日建议】${list.random(rng)}"

        val yiji = when (tone) {
            2 -> "宜：主动、社交、合作、表白、签约、开新局\n忌：犹豫、错过、与人较劲"
            1 -> "宜：整理、复盘、学习、按部就班\n忌：临时起意的大动作、过度消耗"
            else -> "宜：守拙、收敛、养身、避开冲突\n忌：冲动决策、借钱担保、熬夜透支"
        }
        b.tvYiji.text = "【宜忌】\n$yiji"

        Toast.makeText(this, "卦成：${ben.name}${if (moving.isNotEmpty()) " → ${bian.name}" else ""}", Toast.LENGTH_SHORT).show()
    }

    /** 由六爻（自下而上）计算先天序卦号 1~64 */
    private fun guaNo(lines: List<Int>): Int {
        val lower = trigramNo(lines[0], lines[1], lines[2])
        val upper = trigramNo(lines[3], lines[4], lines[5])
        return (upper - 1) * 8 + lower
    }

    /** 三爻 → 八卦传统序数（乾1 兑2 离3 震4 巽5 坎6 艮7 坤8） */
    private fun trigramNo(a: Int, b: Int, c: Int): Int {
        // 自下而上：阳=1 阴=0；乾☰(111)、兑☱(110)、离☲(101)、震☳(100)、巽☴(011)、坎☵(010)、艮☶(001)、坤☷(000)
        val idx = a + 2 * b + 4 * c
        return when (idx) {
            7 -> 1   // 乾
            3 -> 2   // 兑
            5 -> 3   // 离
            1 -> 4   // 震
            6 -> 5   // 巽
            2 -> 6   // 坎
            4 -> 7   // 艮
            else -> 8 // 坤
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
