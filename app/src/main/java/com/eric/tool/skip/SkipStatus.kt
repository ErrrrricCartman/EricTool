package com.eric.tool.skip

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.eric.tool.R
import com.eric.tool.Status

object SkipStatus {

    fun of(context: Context, store: Store): Status {
        val running = SkipService.instance != null
        return when {
            running && store.enabled -> Status(R.string.status_on, R.string.status_on_hint, R.color.accent)
            running -> Status(R.string.status_paused, R.string.status_paused_hint, R.color.text_secondary)
            isAuthorized(context) -> Status(R.string.status_dead, R.string.status_dead_hint, R.color.warn)
            else -> Status(R.string.status_off, R.string.status_off_hint, R.color.warn)
        }
    }

    private fun isAuthorized(context: Context): Boolean {
        val me = ComponentName(context, SkipService::class.java)
        return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}
