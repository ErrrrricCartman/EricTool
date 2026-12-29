package com.eric.tool.skip

import org.json.JSONArray
import org.json.JSONObject

/** 自动点击规则：打开界面后的 [seconds] 秒内，看到文字正好是 [text] 的按钮就点一次。 */
data class ClickRule(
    val id: Long,
    val text: String,
    val seconds: Int,
    /** false 只在微信小程序里找；true 所有 App 都找。 */
    val anyApp: Boolean = false,
    val enabled: Boolean = true,
) {
    companion object {
        const val MIN_SECONDS = 3
        const val MAX_SECONDS = 600
        val DEFAULT = listOf(ClickRule(1, "继续骑行", 60))

        fun toJson(rules: List<ClickRule>): String = JSONArray().apply {
            rules.forEach {
                put(
                    JSONObject().put("id", it.id).put("text", it.text).put("seconds", it.seconds)
                        .put("any", it.anyApp).put("on", it.enabled)
                )
            }
        }.toString()

        fun fromJson(json: String): List<ClickRule> {
            val array = JSONArray(json)
            return List(array.length()) { i ->
                val o = array.getJSONObject(i)
                ClickRule(o.getLong("id"), o.getString("text"), o.getInt("seconds"), o.getBoolean("any"), o.getBoolean("on"))
            }
        }
    }
}
