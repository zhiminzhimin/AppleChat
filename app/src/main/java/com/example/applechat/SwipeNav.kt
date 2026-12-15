package com.example.applechat

import android.app.Activity
import android.content.Intent
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * 页面滑动导航（全页面覆盖）：
 * · 六大主页面（主页/记忆/主题/朋友圈/稚币/我）：左右滑按循环顺序切换
 * · 其余页面（好友/设置/广播/资料/聊天/开发者台）：右滑返回上一页
 * 判定要求横向位移+横向速度都明显，竖向滚动列表时的斜向漂移不会误翻页；
 * 滑回主页直接结束当前页露出栈底主页，避免任务栈堆叠重复主页。
 */
object SwipeNav {
    private val ORDER = listOf(
        "com.example.applechat.MainActivity",
        "com.example.applechat.MemoryActivity",
        "com.example.applechat.ThemesActivity",
        "com.example.applechat.MomentsActivity",
        "com.example.applechat.WalletActivity",
        "com.example.applechat.MeActivity"
    )

    private class State(val idx: Int, val gd: GestureDetector, val skip: List<View>, var ignore: Boolean = false)
    private val states = mutableMapOf<Activity, State>()

    fun attach(activity: Activity, skip: List<View> = emptyList()) {
        val idx = ORDER.indexOf(activity.javaClass.name)
        val gd = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                // 双重判定：横向位移 > 80px 且明显横向 + 横向速度 > 700 且明显快于纵向
                if (abs(dx) > 80 && abs(dx) > abs(dy) * 1.5f &&
                    abs(vx) > 700 && abs(vx) > abs(vy) * 2f) {
                    if (idx >= 0) {
                        // 主循环页面：左右滑切换
                        val next = if (dx < 0) idx + 1 else idx - 1
                        if (next in ORDER.indices) {
                            try {
                                if (ORDER[next] == "com.example.applechat.MainActivity") {
                                    // 回主页：结束当前页露出栈底已有主页，避免堆叠重复主页
                                    activity.finish()
                                    // 手指右滑回上一页：新页从左进，旧页向右退
                                    activity.overridePendingTransition(
                                        android.R.anim.slide_in_left, android.R.anim.slide_out_right)
                                } else {
                                    val it = Intent(activity, Class.forName(ORDER[next]))
                                    // 清栈：清除中间残留页面（如 我→主题 后残留的 我），防止切换时露出错误页面
                                    it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                    activity.startActivity(it)
                                    // 手指左滑去下一页：新页从右进，旧页向左退；右滑则相反
                                    activity.overridePendingTransition(
                                        if (dx < 0) R.anim.slide_in_right else R.anim.slide_in_left,
                                        if (dx < 0) R.anim.slide_out_left else R.anim.slide_out_right
                                    )
                                    if (activity !is MainActivity) activity.finish()
                                }
                                return true
                            } catch (_: Exception) {}
                        }
                    } else {
                        // 其余页面：右滑返回，新页(上一页)从左进，旧页向右退
                        if (dx > 0) {
                            activity.overridePendingTransition(
                                android.R.anim.slide_in_left, android.R.anim.slide_out_right)
                            activity.finish()
                            return true
                        }
                    }
                }
                return false
            }
        })
        states[activity] = State(idx, gd, skip)
    }

    /** 在各 Activity 的 dispatchTouchEvent 里调用：返回 true 表示起点在跳过区（不翻页） */
    fun dispatch(activity: Activity, ev: MotionEvent): Boolean {
        val st = states[activity] ?: return false
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            st.ignore = st.skip.any { isInside(it, ev) }
        }
        if (!st.ignore) st.gd.onTouchEvent(ev)
        return st.ignore
    }

    private fun isInside(v: View, ev: MotionEvent): Boolean {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val x = ev.rawX
        val y = ev.rawY
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }
}
