package com.eric.tool.skip

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.TextView
import com.eric.tool.R

/**
 * 屏幕底部的小提示。不用 Toast：Android 13 起没有通知权限的后台 App 弹不出 Toast，
 * 而无障碍悬浮层不需要任何额外权限。
 */
class Bubble(private val service: AccessibilityService) {

    private val main = Handler(Looper.getMainLooper())
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private val hide = Runnable { remove() }

    fun show(message: String) {
        main.post {
            remove()
            add(message)
            main.postDelayed(hide, 1500)
        }
    }

    private fun add(message: String) {
        val density = service.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val bubble = TextView(service).apply {
            text = message
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundResource(R.drawable.bubble)
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        val params = WindowManager.LayoutParams(
            WRAP_CONTENT, WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(96)
        }
        // 服务恰好在此刻被关闭时窗口令牌会失效，提示丢了也无妨
        runCatching { windowManager.addView(bubble, params) }.onSuccess { view = bubble }
    }

    private fun remove() {
        main.removeCallbacks(hide)
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
    }
}
