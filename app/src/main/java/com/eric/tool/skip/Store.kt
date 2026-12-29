package com.eric.tool.skip

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一次处理记录。misfire 表示点击后跳到了别的 App，多半是误触。 */
data class SkipRecord(
    val time: Long,
    val pkg: String,
    val label: String,
    val matched: String,
    val elapsedMs: Long,
    val misfire: Boolean,
)

/** 配置和记录，全部只存在本机。 */
class Store(context: Context) {

    val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("skip", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    var showBubble: Boolean
        get() = prefs.getBoolean("bubble", true)
        set(v) = prefs.edit().putBoolean("bubble", v).apply()

    /** 打开后会把启动阶段的界面结构写到文件，用来分析为什么没跳过。 */
    var diagnose: Boolean
        get() = prefs.getBoolean("diagnose", false)
        set(v) = prefs.edit().putBoolean("diagnose", v).apply()

    var rules: List<ClickRule>
        get() = prefs.getString("rules", null)?.let { runCatching { ClickRule.fromJson(it) }.getOrNull() } ?: ClickRule.DEFAULT
        set(v) = prefs.edit().putString("rules", ClickRule.toJson(v)).apply()

    /** 微信截屏识别的过程也弹提示，方便确认它在工作。 */
    var visionTips: Boolean
        get() = prefs.getBoolean("vision_tips", true)
        set(v) = prefs.edit().putBoolean("vision_tips", v).apply()

    /** 截屏识别每一步的记录，新的在前，给设置页显示。 */
    val visionLog: String get() = prefs.getString("vision_log", "").orEmpty()

    @Synchronized
    fun addVisionStep(text: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date()) + "  " + text
        val lines = (listOf(line) + visionLog.lines().filter { it.isNotEmpty() }).take(MAX_STEPS)
        prefs.edit().putString("vision_log", lines.joinToString("\n")).apply()
    }

    var windowSeconds: Int
        get() = prefs.getInt("window", 10)
        set(v) = prefs.edit().putInt("window", v).apply()

    var excluded: Set<String>
        get() = prefs.getStringSet("excluded", emptySet()).orEmpty().toSet()
        set(v) = prefs.edit().putStringSet("excluded", v).apply()

    val total: Int get() = prefs.getInt("total", 0)

    fun records(): List<SkipRecord> {
        val array = JSONArray(prefs.getString("records", "[]"))
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            SkipRecord(
                o.getLong("t"), o.getString("p"), o.getString("l"), o.getString("m"),
                o.getLong("e"), o.optBoolean("x"),
            )
        }
    }

    /** [counted] 为 false 时只留记录，不算进"累计跳过"。 */
    fun addRecord(record: SkipRecord, counted: Boolean = true) {
        val array = JSONArray()
        (listOf(record) + records()).take(MAX_RECORDS).forEach {
            array.put(
                JSONObject().put("t", it.time).put("p", it.pkg).put("l", it.label)
                    .put("m", it.matched).put("e", it.elapsedMs).put("x", it.misfire)
            )
        }
        prefs.edit()
            .putString("records", array.toString())
            .putInt("total", total + if (record.misfire || !counted) 0 else 1)
            .apply()
    }

    private companion object {
        const val MAX_RECORDS = 50
        const val MAX_STEPS = 20
    }
}
