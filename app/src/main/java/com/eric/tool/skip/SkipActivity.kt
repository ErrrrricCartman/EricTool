package com.eric.tool.skip

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.eric.tool.R
import com.eric.tool.padForSystemBars

/** 跳过开屏广告的设置页 */
class SkipActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_skip)
        findViewById<View>(R.id.root).padForSystemBars()
        store = Store(this)

        findViewById<View>(R.id.openAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<View>(R.id.openAppInfo).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        }
        bindSwitch(R.id.switchEnabled, store.enabled) { store.enabled = it }
        bindSwitch(R.id.switchBubble, store.showBubble) { store.showBubble = it }
        bindSwitch(R.id.switchDiagnose, store.diagnose) { store.diagnose = it }
        bindSwitch(R.id.switchVisionTips, store.visionTips) { store.visionTips = it }
        findViewById<View>(R.id.visionTest).setOnClickListener { testVision() }
        findViewById<View>(R.id.rowWindow).setOnClickListener { pickWindow() }
        findViewById<View>(R.id.rowRules).setOnClickListener { startActivity(Intent(this, RulesActivity::class.java)) }
        findViewById<View>(R.id.rowExcluded).setOnClickListener {
            startActivity(Intent(this, AppListActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        store.prefs.registerOnSharedPreferenceChangeListener(this)
        render()
    }

    override fun onPause() {
        store.prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    // 从系统设置返回时服务可能还没连上，稍后再刷新一次
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.postDelayed({ render() }, 500)
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) = runOnUiThread { render() }

    private fun bindSwitch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }
    }

    private fun pickWindow() {
        val options = intArrayOf(5, 10, 15, 20)
        val labels = options.map { getString(R.string.window_value, it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.window_title)
            .setSingleChoiceItems(labels, options.indexOf(store.windowSeconds)) { dialog, which ->
                store.windowSeconds = options[which]
                dialog.dismiss()
            }
            .show()
    }

    private fun testVision() {
        val result = findViewById<TextView>(R.id.visionTestResult)
        result.visibility = View.VISIBLE
        val service = SkipService.instance
        if (service == null) {
            result.setText(R.string.vision_no_service)
            return
        }
        result.setText(R.string.vision_testing)
        service.testVision { result.text = it }
    }

    private fun renderVision() {
        val service = SkipService.instance
        findViewById<TextView>(R.id.visionStatus).apply {
            val ok = service?.canScreenshot == true
            setText(
                when {
                    service == null -> R.string.vision_no_service
                    ok -> R.string.vision_ready
                    else -> R.string.vision_not_allowed
                }
            )
            setTextColor(getColor(if (ok) R.color.accent else R.color.warn))
        }
        findViewById<TextView>(R.id.visionLast).text =
            store.visionLog.ifEmpty { getString(R.string.vision_never) }
    }

    private fun render() {
        renderVision()
        val (title, hint, color) = SkipStatus.of(this, store)
        findViewById<TextView>(R.id.status).apply {
            setText(title)
            setTextColor(getColor(color))
        }
        findViewById<TextView>(R.id.statusHint).setText(hint)
        findViewById<View>(R.id.setupButtons).visibility = if (SkipService.instance != null) View.GONE else View.VISIBLE

        findViewById<TextView>(R.id.total).text = getString(R.string.total_value, store.total)
        findViewById<TextView>(R.id.windowValue).text = getString(R.string.window_value, store.windowSeconds)
        findViewById<TextView>(R.id.rulesValue).text = getString(R.string.rules_value, store.rules.count { it.enabled })
        findViewById<TextView>(R.id.excludedValue).text = getString(R.string.excluded_value, store.excluded.size)
        renderRecords()
    }

    private fun renderRecords() {
        val container = findViewById<LinearLayout>(R.id.records)
        container.removeAllViews()
        val records = store.records()
        if (records.isEmpty()) {
            val empty = TextView(this, null, 0, R.style.Hint).apply {
                setText(R.string.records_empty)
                val pad = (18 * resources.displayMetrics.density).toInt()
                setPadding(0, pad, 0, pad)
            }
            container.addView(empty)
            return
        }
        records.forEachIndexed { index, record ->
            if (index > 0) {
                container.addView(View(this, null, 0, R.style.Divider), LinearLayout.LayoutParams.MATCH_PARENT, 2)
            }
            val row = layoutInflater.inflate(R.layout.item_record, container, false)
            row.findViewById<TextView>(R.id.label).text = record.label
            row.findViewById<TextView>(R.id.detail).apply {
                text = if (record.misfire) {
                    getString(R.string.record_misfire, record.matched)
                } else {
                    getString(R.string.record_detail, record.matched, record.elapsedMs / 1000f)
                }
                if (record.misfire) setTextColor(getColor(R.color.warn))
            }
            row.findViewById<TextView>(R.id.time).text = DateUtils.getRelativeTimeSpanString(
                record.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
            )
            container.addView(row)
        }
    }
}
