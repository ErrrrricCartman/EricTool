package com.eric.tool

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import com.eric.tool.skip.SkipActivity
import com.eric.tool.skip.SkipStatus
import com.eric.tool.skip.Store
import com.eric.tool.sms.SmsActivity
import com.eric.tool.sms.SmsStatus

/** 首页：每个功能一张卡片，显示当前状态，点进去设置 */
class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).padForSystemBars()
        findViewById<View>(R.id.cardSkip).setOnClickListener { startActivity(Intent(this, SkipActivity::class.java)) }
        findViewById<View>(R.id.cardSms).setOnClickListener { startActivity(Intent(this, SmsActivity::class.java)) }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // 从系统设置返回时服务可能还没连上，稍后再刷新一次
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.postDelayed({ render() }, 500)
    }

    private fun render() {
        show(R.id.skipStatus, SkipStatus.of(this, Store(this)))
        show(R.id.smsStatus, SmsStatus.of(this))
    }

    private fun show(id: Int, status: Status) {
        findViewById<TextView>(id).apply {
            setText(status.title)
            setTextColor(getColor(status.color))
        }
    }
}
