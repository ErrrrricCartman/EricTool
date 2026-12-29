package com.eric.tool.skip

/** 判断一个界面节点是不是"跳过"按钮所需的信息。不依赖 Android 类，方便单测。 */
data class NodeFacts(
    val text: String? = null,
    val desc: String? = null,
    val viewId: String? = null,
    val width: Int,
    val height: Int,
    val editable: Boolean = false,
    val childCount: Int = 0,
)

/**
 * STRONG：自身特征就足以认定（带倒计时、带"广告"字样、已知的资源名）。
 * WEAK：只有光秃秃的"跳过"，新手引导、登录页也会这么写，需要再看整屏上下文。
 */
enum class Match { NONE, WEAK, STRONG }

/** 针对单个 App 的补充规则。 */
class AppRule(
    /** 跳过按钮的资源名（`:id/` 后面的部分），命中即认定。 */
    val ids: Set<String> = emptySet(),
    /** 该 App 的开屏按钮可能只写"跳过"，不再要求上下文佐证。 */
    val trustBareText: Boolean = false,
)

object SkipMatcher {

    val APP_RULES: Map<String, AppRule> = mapOf(
        "tv.danmaku.bili" to AppRule(ids = setOf("count_down", "skip")),
        "com.netease.cloudmusic" to AppRule(trustBareText = true),
    )

    private const val SEP = "[|丨｜/·•:：,，.\\-_()（）\\[\\]【】>》›»✕×]*"
    private const val NUM = "\\d{1,2}(?:s|秒|sec)?"
    private const val CORE = "(?:点击|点此|点我)?(?:跳过|skip)"
    private const val AD = "(?:(?:本|该|此|开屏|this)?(?:广告|ads?))"

    // 全部整串匹配。"包含跳过"会误伤搜索框、"VIP跳过广告"、"跳过片头"、"5秒后可跳过"
    private val STRONG_TEXT = listOf(
        Regex("$SEP$NUM$SEP$CORE$AD?$SEP"),
        Regex("$SEP$CORE$AD?$SEP$NUM$SEP"),
        Regex("$SEP$CORE$AD$SEP"),
        Regex("${SEP}关闭$AD$SEP"),
    )
    private val WEAK_TEXT = Regex("$SEP$CORE$SEP")

    /** 只有倒计时数字或分隔符，等于没有文案，此时可以参考资源名。 */
    private val NEUTRAL_TEXT = Regex("$SEP(?:$NUM)?$SEP")

    private val WEAK_ID =
        Regex("(?:^|_)skip(?:_|$)|skip_?(?:btn|button|view|ad|text|tv|layout)|(?:btn|tv|iv|ad)_?skip")
    private val NOT_AD_ID =
        Regex("video|head|tail|intro|login|guide|step|next|prev|song|track|forward|back|second|silence")

    private val AD_HINT =
        Regex("^广告$|互动广告|第三方应用|摇一摇|扭一扭|摇动手机|扭动手机|点击或上滑|跳转.{0,4}详情|预加载")
    private val NOT_AD_HINT =
        Regex(
            "手机号|验证码|一键登录|密码|兴趣|偏好|喜好|下一步|新手|引导|教程|片头|片尾|选好了|完善资料|生日|性别" +
                "|^(?:立即|马上|去)?(?:登录|登陆|注册)(?:[/／|]?注册)?$" +
                "|^(?:sign|log) ?(?:in|up)$|^(?:next|continue|get started|done)$|password|phone number",
            RegexOption.IGNORE_CASE,
        )

    fun match(node: NodeFacts, screenWidth: Int, screenHeight: Int, rule: AppRule? = null): Match {
        if (node.editable || !fitsButton(node.width, node.height, screenWidth, screenHeight)) return Match.NONE

        val idName = node.viewId?.substringAfter(":id/").orEmpty()
        if (rule != null && idName in rule.ids) return Match.STRONG

        val byText = maxOf(matchText(node.text), matchText(node.desc))
        val result = if (byText == Match.NONE) matchId(node, idName.lowercase()) else byText
        return if (result == Match.WEAK && rule?.trustBareText == true) Match.STRONG else result
    }

    /** 跳过按钮都很小；同样的限制也用于挑选可点击的父节点，避免点到整张广告。[wide] 用于通栏的大按钮，只限高度。 */
    fun fitsButton(width: Int, height: Int, screenWidth: Int, screenHeight: Int, wide: Boolean = false): Boolean {
        val short = minOf(screenWidth, screenHeight)
        val long = maxOf(screenWidth, screenHeight)
        return width >= 10 && height >= 10 && (wide || width <= short * 0.46) && height <= long * 0.13
    }

    /** 只有 WEAK 命中时才调用：结合整屏文字判断是不是广告页。 */
    fun contextAllows(screenTexts: List<String>): Boolean {
        val short = screenTexts.filter { it.length <= 24 }
        if (short.any { AD_HINT.containsMatchIn(it) }) return true
        return short.none { NOT_AD_HINT.containsMatchIn(it) }
    }

    /**
     * 是不是微信小程序的界面。小程序和微信同一个包名，只能靠类名区分：
     * `com.tencent.mm.plugin.appbrand.ui.AppBrandUI`（多开时后面会带数字）、`...appbrand.launching.AppBrandLaunchProxyUI`。
     */
    fun isMiniProgram(className: String): Boolean = ".appbrand." in className

    /** 整串匹配，只允许前后带倒计时或分隔符："继续骑行(3s)" 算，"是否继续骑行？" 不算。空格和大小写不计。 */
    fun matchesRule(raw: String?, rule: String): Boolean {
        val text = normalize(raw)
        val want = normalize(rule)
        return want.isNotEmpty() && text.length <= want.length + 12 &&
            Regex("$SEP(?:$NUM)?$SEP${Regex.escape(want)}$SEP(?:$NUM)?$SEP").matches(text)
    }

    /** 小程序开屏广告角上的"广告"二字，整串匹配。 */
    fun isAdLabel(raw: String?): Boolean = normalize(raw) == "广告"

    fun matchText(raw: String?): Match {
        val text = normalize(raw)
        return when {
            text.isEmpty() || text.length > 16 -> Match.NONE
            STRONG_TEXT.any { it.matches(text) } -> Match.STRONG
            WEAK_TEXT.matches(text) -> Match.WEAK
            else -> Match.NONE
        }
    }

    private fun matchId(node: NodeFacts, id: String): Match {
        if ("skip" !in id || NOT_AD_ID.containsMatchIn(id)) return Match.NONE
        // 有自己的文案却不是"跳过"，以文案为准
        if (!NEUTRAL_TEXT.matches(normalize(node.text)) || !NEUTRAL_TEXT.matches(normalize(node.desc))) return Match.NONE
        return when {
            "splash" in id -> Match.STRONG
            node.childCount == 0 && WEAK_ID.containsMatchIn(id) -> Match.WEAK
            else -> Match.NONE
        }
    }

    private fun normalize(raw: String?): String = raw.orEmpty()
        .filterNot { it.isWhitespace() || it == ' ' || it == '​' }
        .lowercase()
        .replace('過', '过')
        .replace('關', '关')
        .replace('閉', '闭')
        .replace("廣告", "广告")
}
