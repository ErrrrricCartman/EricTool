package com.eric.tool.sms

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.eric.tool.R
import com.eric.tool.padForSystemBars

/** 验证码的设置页：权限、复制开关、自动发送给 agent、最近一次、试一试 */
class SmsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sms)
        findViewById<View>(R.id.root).padForSystemBars()

        findViewById<View>(R.id.grantSms).setOnClickListener { requestMissing() }
        findViewById<View>(R.id.rowNotifyPermission).setOnClickListener { requestMissing() }
        findViewById<View>(R.id.openAppInfo).setOnClickListener { openAppInfo() }
        findViewById<Switch>(R.id.switchCopy).apply {
            isChecked = Prefs.isEnabled(context)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setEnabled(context, checked)
                render()
            }
        }
        findViewById<Switch>(R.id.switchNotify).apply {
            isChecked = Prefs.isNotifyEnabled(context)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setNotifyEnabled(context, checked)
                render()
            }
        }
        findViewById<EditText>(R.id.relayUrl).setText(Prefs.relayUrl(this))
        findViewById<Switch>(R.id.switchRelay).setOnCheckedChangeListener { _, checked ->
            // render() 同步开关时也会走到这里，状态没变就不动，免得重新计时
            if (checked != Prefs.isRelayOn(this)) {
                saveRelayUrl()
                Prefs.setRelay(this, checked, Prefs.isRelayAutoOff(this))
            }
            render()
        }
        findViewById<Switch>(R.id.switchRelayAutoOff).apply {
            isChecked = Prefs.isRelayAutoOff(context)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setRelay(context, Prefs.isRelayOn(context), checked)
                render()
            }
        }
        findViewById<View>(R.id.relayTest).setOnClickListener { sendTest() }
        findViewById<View>(R.id.tryExtract).setOnClickListener {
            val code = CodeExtractor.extract(findViewById<EditText>(R.id.sample).text.toString())
            if (code != null) Copier.copy(this, code, true)
            findViewById<TextView>(R.id.tryResult).apply {
                visibility = View.VISIBLE
                text = if (code != null) getString(R.string.sms_try_ok, code) else getString(R.string.sms_try_none)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onPause() {
        super.onPause()
        saveRelayUrl()
    }

    private fun saveRelayUrl() {
        val url = findViewById<EditText>(R.id.relayUrl).text.toString()
        if (url != Prefs.relayUrl(this)) Prefs.setRelayUrl(this, Relay.cleanUrl(url))
    }

    private fun sendTest() {
        saveRelayUrl()
        val button = findViewById<TextView>(R.id.relayTest)
        button.isEnabled = false
        button.setText(R.string.sms_relay_testing)
        val app = applicationContext
        val now = System.currentTimeMillis()
        // code 故意不是数字，agent 不会把它当成真验证码
        val form = Relay.form("test-$now", "TEST", "EricTool", getString(R.string.sms_relay_test_text), now)
        Thread {
            Prefs.setRelayResult(app, Relay.send(Prefs.relayUrl(app), form))
            runOnUiThread {
                button.isEnabled = true
                button.setText(R.string.sms_relay_test)
                render()
            }
        }.start()
    }

    private fun renderRelay() {
        val on = Prefs.isRelayOn(this)
        findViewById<Switch>(R.id.switchRelay).isChecked = on
        val until = Prefs.relayUntil(this)
        findViewById<TextView>(R.id.relayHint).text =
            if (on && until != Long.MAX_VALUE) getString(R.string.sms_relay_until, DateFormat.format("HH:mm", until))
            else getString(R.string.sms_relay_hint)
        findViewById<TextView>(R.id.relayLast).apply {
            val time = Prefs.relayTime(context)
            val error = Prefs.relayError(context)
            text = when {
                time == 0L -> getString(R.string.sms_relay_last_none)
                error.isEmpty() -> getString(R.string.sms_relay_ok, DateFormat.format("M月d日 HH:mm", time))
                else -> getString(R.string.sms_relay_fail, DateFormat.format("M月d日 HH:mm", time), error)
            }
            setTextColor(getColor(if (error.isEmpty()) R.color.text_secondary else R.color.warn))
        }
    }

    private fun render() {
        renderRelay()
        val status = SmsStatus.of(this)
        findViewById<TextView>(R.id.status).apply {
            setText(status.title)
            setTextColor(getColor(status.color))
        }
        findViewById<TextView>(R.id.statusHint).setText(status.hint)
        findViewById<View>(R.id.setupButtons).visibility =
            if (hasPermission(Manifest.permission.RECEIVE_SMS)) View.GONE else View.VISIBLE

        // 通知权限只影响「再复制一次」的通知，不影响复制本身
        findViewById<View>(R.id.rowNotifyPermission).visibility =
            if (Prefs.isNotifyEnabled(this) && !canNotify()) View.VISIBLE else View.GONE

        val time = Prefs.lastTime(this)
        findViewById<TextView>(R.id.lastValue).text = if (time == 0L) {
            getString(R.string.sms_last_none)
        } else {
            listOf(DateFormat.format("M月d日 HH:mm", time), Prefs.lastFrom(this)).filter { it.isNotEmpty() }.joinToString("\n")
        }
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 || hasPermission(Manifest.permission.POST_NOTIFICATIONS)

    private fun requestMissing() {
        val missing = buildList {
            if (!hasPermission(Manifest.permission.RECEIVE_SMS)) add(Manifest.permission.RECEIVE_SMS)
            if (!canNotify()) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        render()
        // 被拒且系统不再弹框（拒绝过两次，或被“受限制的设置”挡住）：只能去应用信息页手动开
        val blocked = permissions.any { !hasPermission(it) && !shouldShowRequestPermissionRationale(it) }
        if (requestCode == REQUEST_PERMISSIONS && blocked) {
            Toast.makeText(this, R.string.sms_permission_blocked, Toast.LENGTH_LONG).show()
            openAppInfo()
        }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1
    }
}
