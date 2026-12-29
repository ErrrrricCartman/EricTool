package com.eric.tool.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.eric.tool.R
import com.eric.tool.Status

object SmsStatus {

    fun of(context: Context): Status = when {
        !context.hasPermission(Manifest.permission.RECEIVE_SMS) ->
            Status(R.string.sms_off, R.string.sms_off_hint, R.color.warn)
        Prefs.isRelayOn(context) ->
            Status(R.string.sms_relay_on, R.string.sms_relay_on_hint, R.color.accent)
        !Prefs.isEnabled(context) ->
            Status(R.string.status_paused, R.string.sms_paused_hint, R.color.text_secondary)
        else -> Status(R.string.status_on, R.string.sms_on_hint, R.color.accent)
    }
}

internal fun Context.hasPermission(name: String) =
    checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
