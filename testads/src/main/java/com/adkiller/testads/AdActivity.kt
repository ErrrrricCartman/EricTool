package com.adkiller.testads

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class HotSplashActivity : AdActivity()

/**
 * 用 `am start ... --es case <名字>` 打开指定场景，结果写到 logcat 的 TESTADS：
 * SKIPPED 点中跳过；AD_OPENED 点到了广告；WRONG 点了不该点的；TIMEOUT 一直没人点。
 */
open class AdActivity : Activity() {

    private lateinit var root: FrameLayout
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var finished = false
    private lateinit var case: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        case = intent.getStringExtra("case") ?: "clickable"
        startedAt = SystemClock.uptimeMillis()
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(250, 214, 120)) }
        setContentView(root)
        show(case)
        handler.postDelayed({ end("TIMEOUT") }, if (case == "ride_late") 20_000L else AD_DURATION)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun end(result: String) {
        if (finished) return
        finished = true
        Log.i("TESTADS", "$case $result ${SystemClock.uptimeMillis() - startedAt}ms")
        root.removeAllViews()
        root.isClickable = false
        root.setBackgroundColor(Color.WHITE)
        root.addView(TextView(this).apply { text = "首页（$case：$result）" }, center())
    }

    private fun fullScreenAd() {
        root.setOnClickListener { end("AD_OPENED") }
        root.addView(TextView(this).apply { text = "这是一张全屏广告"; textSize = 28f }, center())
    }

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    private fun show(case: String) {
        when (case) {
            // 最常见：文字本身可点，带倒计时
            "clickable" -> {
                fullScreenAd()
                val skip = label("跳过 5").apply { setOnClickListener { end("SKIPPED") } }
                root.addView(skip, corner())
                countdown(skip, 4)
            }
            // 文字不可点，外层小容器可点，且只写"跳过"
            "small_parent" -> {
                fullScreenAd()
                val box = FrameLayout(this).apply {
                    addView(label("跳过"))
                    setOnClickListener { end("SKIPPED") }
                }
                root.addView(box, corner())
            }
            // 只响应真实触摸，没有可点节点；往外层找只会找到整张广告
            "touch_only" -> {
                fullScreenAd()
                val skip = label("跳过广告").apply {
                    setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) end("SKIPPED"); true }
                }
                root.addView(skip, corner())
            }
            // 声称可点，但忽略无障碍点击，必须换成模拟触摸
            "ignores_action" -> {
                fullScreenAd()
                val skip = label("5s | 跳过").apply {
                    isClickable = true
                    setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) end("SKIPPED"); true }
                }
                root.addView(skip, corner())
            }
            // 图标按钮，没有文字，只有资源名
            "icon_only" -> {
                fullScreenAd()
                val skip = ImageView(this).apply {
                    id = R.id.tt_splash_skip_btn
                    setImageResource(android.R.drawable.ic_media_next)
                    setBackgroundColor(Color.DKGRAY)
                    setOnClickListener { end("SKIPPED") }
                }
                root.addView(skip, corner(120, 90))
            }
            // 先显示"N秒后可跳过"，此时点了等于点广告
            "delayed" -> {
                fullScreenAd()
                val skip = label("3秒后可跳过")
                root.addView(skip, corner())
                handler.postDelayed({
                    skip.text = "跳过"
                    skip.setOnClickListener { end("SKIPPED") }
                }, 3000)
            }
            "webview" -> {
                val web = WebView(this)
                web.settings.javaScriptEnabled = true
                web.addJavascriptInterface(object {
                    @JavascriptInterface
                    fun done(result: String) = runOnUiThread { end(result) }
                }, "app")
                web.loadDataWithBaseURL(
                    null,
                    "<body onclick=\"app.done('AD_OPENED')\" style='background:#fad678;height:90vh'>" +
                        "<p style='margin-top:300px'>网页广告</p>" +
                        "<div onclick=\"event.stopPropagation();app.done('SKIPPED')\" " +
                        "style='position:fixed;right:20px;top:60px;padding:8px 14px;background:#555;color:#fff'>跳过 5</div>",
                    "text/html", "utf-8", null,
                )
                root.addView(web, MATCH_PARENT, MATCH_PARENT)
            }
            // 连放两个广告
            "twice" -> {
                fullScreenAd()
                root.addView(label("跳过 5").apply {
                    setOnClickListener {
                        Log.i("TESTADS", "twice FIRST")
                        root.removeView(this)
                        // 这里的 this 是按钮，直接写 handler 会取到 View.getHandler()，移除后为空
                        this@AdActivity.handler.postDelayed({
                            root.addView(label("跳过 3").apply { setOnClickListener { end("SKIPPED") } }, corner())
                        }, 1000)
                    }
                }, corner())
            }
            // 画布直接画出来的按钮，无障碍完全看不到：预期 TIMEOUT
            "canvas" -> root.addView(CanvasAd(this), MATCH_PARENT, MATCH_PARENT)

            // 以下场景不应该有任何点击，预期 TIMEOUT
            "decoy_text" -> column(
                EditText(this).apply { hint = "跳过" },
                wrong("VIP跳过广告"), wrong("跳过片头"), wrong("怎么跳过广告"), wrong("跳过登录"),
                ImageView(this).apply {
                    id = R.id.skip_next
                    setImageResource(android.R.drawable.ic_media_next)
                    setOnClickListener { end("WRONG") }
                },
            )
            "decoy_onboarding" -> column(
                TextView(this).apply { text = "选择你感兴趣的内容" },
                wrong("跳过"), wrong("下一步"),
            )
            // 微信小程序开屏广告：加载一会儿才出现，"广告"和"跳过"是两个控件，刚出现就点或只点一次都没用
            "mini" -> {
                fullScreenAd()
                handler.postDelayed({
                    val shownAt = SystemClock.uptimeMillis()
                    var clicks = 0
                    root.addView(label("广告"), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                    root.addView(label("跳过").apply {
                        setOnClickListener {
                            when {
                                SystemClock.uptimeMillis() - shownAt < 700 -> end("WRONG")
                                ++clicks >= 2 -> end("SKIPPED")
                            }
                        }
                    }, corner())
                }, 1000)
            }
            // 小程序自己的"跳过"，没有"广告"标识，不能点
            "mini_decoy" -> column(wrong("跳过"), wrong("跳过 3"), label("广告合作"))
            // 小程序页面是网页：3 秒后弹窗，里面有同名标题和通栏按钮
            "ride" -> ridePage("<p>确认继续骑行吗</p><p>继续骑行</p>", "继续骑行", 3000)
            // 检测开屏广告的 10 秒过了才弹
            "ride_late" -> ridePage("", "继续骑行", 13000)
            // 只是文案里带这几个字，不能点
            "ride_decoy" -> ridePage("", "继续骑行即表示同意协议", 1000)
            // 先跳广告，再点继续骑行
            "mini_then_ride" -> {
                ridePage("", "继续骑行", 4500)
                handler.postDelayed({
                    val ad = FrameLayout(this).apply { setBackgroundColor(Color.LTGRAY) }
                    ad.addView(label("广告"), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                    ad.addView(label("跳过").apply {
                        setOnClickListener {
                            Log.i("TESTADS", "mini_then_ride FIRST")
                            root.removeView(ad)
                        }
                    }, corner())
                    root.addView(ad, MATCH_PARENT, MATCH_PARENT)
                }, 500)
            }
            else -> end("UNKNOWN_CASE")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ridePage(extra: String, button: String, delay: Long) {
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun done(result: String) = runOnUiThread { end(result) }
        }, "app")
        val expected = if (case == "ride_decoy") "WRONG" else "SKIPPED"
        web.loadDataWithBaseURL(
            null,
            "<body style='height:90vh'><p>骑行中</p><div id='box' style='display:none;position:fixed;left:0;right:0;bottom:80px'>" +
                extra + "<div onclick=\"app.done('" + expected + "')\" style='margin:0 12px;padding:14px;" +
                "text-align:center;background:#06c;color:#fff'>" + button + "</div></div>" +
                "<script>setTimeout(function(){document.getElementById('box').style.display='block'}," + delay + ")</script>",
            "text/html", "utf-8", null,
        )
        root.addView(web, MATCH_PARENT, MATCH_PARENT)
    }

    private fun column(vararg views: View) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        views.forEach { view ->
            box.addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = 40 })
        }
        root.addView(box, center())
    }

    private fun wrong(content: String) = label(content).apply { setOnClickListener { end("WRONG") } }

    private fun label(content: String) = TextView(this).apply {
        text = content
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.DKGRAY)
        setPadding(36, 18, 36, 18)
    }

    private fun countdown(view: TextView, seconds: Int) {
        if (seconds < 0 || finished) return
        handler.postDelayed({
            view.text = "跳过 $seconds"
            countdown(view, seconds - 1)
        }, 1000)
    }

    private fun center() = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)

    private fun corner(width: Int = WRAP_CONTENT, height: Int = WRAP_CONTENT) =
        FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.END).apply { setMargins(0, 200, 60, 0) }

    private class CanvasAd(context: Context) : View(context) {
        private val paint = Paint().apply { color = Color.DKGRAY; textSize = 48f }
        override fun onDraw(canvas: Canvas) = canvas.drawText("跳过 5", width - 260f, 260f, paint)
    }

    private companion object {
        const val AD_DURATION = 8000L
    }
}
