package com.eric.tool.skip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipMatcherTest {

    private val w = 1080
    private val h = 2400

    private fun node(
        text: String? = null,
        desc: String? = null,
        id: String? = null,
        width: Int = 200,
        height: Int = 90,
        editable: Boolean = false,
        childCount: Int = 0,
    ) = NodeFacts(text, desc, id, width, height, editable, childCount)

    private fun match(node: NodeFacts, pkg: String = "com.example") =
        SkipMatcher.match(node, w, h, SkipMatcher.APP_RULES[pkg])

    @Test
    fun `带倒计时或广告字样的文案直接认定`() {
        val texts = listOf(
            "跳过 5", "跳过5s", "跳过 5 秒", "5 跳过", "5s | 跳过", "5秒 跳过", "跳过(3)", "跳过（3s）", "跳 过 3",
            "跳过广告", "点击跳过广告", "跳过广告 5", "5 | 跳过广告", "跳过本广告", "跳過廣告", "跳过广告 >",
            "Skip 5", "Skip Ad", "SKIP ADS", "5s Skip", "关闭广告",
        )
        texts.forEach { assertEquals(it, Match.STRONG, SkipMatcher.matchText(it)) }
    }

    @Test
    fun `光秃秃的跳过只算弱匹配`() {
        listOf("跳过", "跳 过", "跳過", "点击跳过", "Skip", "跳过 >", "跳过\n")
            .forEach { assertEquals(it, Match.WEAK, SkipMatcher.matchText(it)) }
    }

    @Test
    fun `不该点的文案不匹配`() {
        val texts = listOf(
            null, "", "5", "跳过片头", "跳过片头片尾", "跳过登录", "VIP跳过广告", "会员免费跳过广告",
            "5秒后可跳过", "5s后自动跳过", "跳过 1/3", "怎么跳过广告", "如何跳过开屏广告的方法", "Skip intro",
            "广告", "关闭", "跳过这首歌", "已为你跳过广告",
        )
        texts.forEach { assertEquals(it, Match.NONE, SkipMatcher.matchText(it)) }
    }

    @Test
    fun `描述文字也参与匹配`() {
        assertEquals(Match.STRONG, match(node(desc = "跳过广告")))
    }

    @Test
    fun `尺寸过大或可编辑的节点不匹配`() {
        assertEquals(Match.NONE, match(node(text = "跳过 5", width = 900)))
        assertEquals(Match.NONE, match(node(text = "跳过 5", height = 800)))
        assertEquals(Match.NONE, match(node(text = "跳过 5", width = 1, height = 1)))
        assertEquals(Match.NONE, match(node(text = "跳过 5", editable = true)))
    }

    @Test
    fun `横屏时按短边限制宽度`() {
        assertEquals(Match.STRONG, SkipMatcher.match(node(text = "跳过 5"), h, w))
        assertEquals(Match.NONE, SkipMatcher.match(node(text = "跳过 5", width = 900), h, w))
    }

    @Test
    fun `B站按资源名识别`() {
        val bili = "tv.danmaku.bili"
        assertEquals(Match.STRONG, match(node(id = "$bili:id/count_down", childCount = 2), bili))
        assertEquals(Match.STRONG, match(node(id = "$bili:id/skip"), bili))
        assertEquals(Match.NONE, match(node(id = "com.example:id/count_down")))
    }

    @Test
    fun `网易云只写跳过也认定`() {
        assertEquals(Match.STRONG, match(node(text = "跳过"), "com.netease.cloudmusic"))
        assertEquals(Match.STRONG, match(node(text = "Skip"), "com.netease.cloudmusic"))
        assertEquals(Match.NONE, match(node(text = "跳过片头"), "com.netease.cloudmusic"))
    }

    @Test
    fun `没有文案时参考资源名`() {
        assertEquals(Match.STRONG, match(node(id = "a:id/tt_splash_skip_btn")))
        assertEquals(Match.STRONG, match(node(id = "a:id/splash_skip", text = "5")))
        assertEquals(Match.WEAK, match(node(id = "a:id/btn_skip")))
        assertEquals(Match.WEAK, match(node(id = "a:id/skip_view")))
        assertEquals(Match.NONE, match(node(id = "a:id/btn_skip", text = "帮助")))
        assertEquals(Match.NONE, match(node(id = "a:id/skip_layout", childCount = 3)))
    }

    @Test
    fun `播放器的快进和上下首按钮不匹配`() {
        listOf("skip_next", "skip_previous", "btn_skip_forward", "skip_video_head", "skip_intro_btn")
            .forEach { assertEquals(it, Match.NONE, match(node(id = "a:id/$it"))) }
    }

    @Test
    fun `按类名识别微信小程序`() {
        listOf(
            "com.tencent.mm.plugin.appbrand.ui.AppBrandUI",
            "com.tencent.mm.plugin.appbrand.ui.AppBrandUI1",
            "com.tencent.mm.plugin.appbrand.launching.AppBrandLaunchProxyUI",
        ).forEach { assertTrue(it, SkipMatcher.isMiniProgram(it)) }
        listOf("", "com.tencent.mm.ui.LauncherUI", "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI", "android.widget.FrameLayout")
            .forEach { assertFalse(it, SkipMatcher.isMiniProgram(it)) }
    }

    @Test
    fun `小程序里的继续骑行按钮`() {
        listOf("继续骑行", " 继续 骑行 ", "继续骑行 >", "继续骑行(3s)", "继续骑行（5秒）")
            .forEach { assertTrue(it, SkipMatcher.matchesRule(it, "继续骑行")) }
        listOf(null, "", "骑行", "继续", "是否继续骑行？", "继续骑行即表示同意协议", "暂不继续骑行", "结束骑行")
            .forEach { assertFalse(it.toString(), SkipMatcher.matchesRule(it, "继续骑行")) }
    }

    @Test
    fun `自定义规则的文字匹配`() {
        assertTrue(SkipMatcher.matchesRule("我知道了", "我知道了"))
        assertTrue(SkipMatcher.matchesRule("OK (5s)", "ok"))
        assertTrue(SkipMatcher.matchesRule("同意(并)继续", "同意(并)继续"))
        assertFalse(SkipMatcher.matchesRule("我不知道了", "知道了"))
        assertFalse(SkipMatcher.matchesRule("随便什么", " "))
    }

    @Test
    fun `通栏按钮只在放宽时算按钮`() {
        assertFalse(SkipMatcher.fitsButton(980, 130, w, h))
        assertTrue(SkipMatcher.fitsButton(980, 130, w, h, wide = true))
        assertFalse(SkipMatcher.fitsButton(980, 900, w, h, wide = true))
    }

    @Test
    fun `小程序广告标识只认单独的广告二字`() {
        listOf("广告", " 广告 ", "廣告").forEach { assertTrue(it, SkipMatcher.isAdLabel(it)) }
        listOf(null, "", "跳过广告", "广告合作", "互动广告").forEach { assertFalse(it.toString(), SkipMatcher.isAdLabel(it)) }
    }

    @Test
    fun `弱匹配结合上下文判断`() {
        assertTrue(SkipMatcher.contextAllows(listOf("跳过")))
        assertTrue(SkipMatcher.contextAllows(listOf("跳过", "广告", "下一步")))
        assertTrue(SkipMatcher.contextAllows(listOf("跳过", "摇一摇 跳转详情页")))
        assertFalse(SkipMatcher.contextAllows(listOf("跳过", "选择你感兴趣的内容")))
        assertFalse(SkipMatcher.contextAllows(listOf("跳过", "请输入手机号")))
        assertFalse(SkipMatcher.contextAllows(listOf("跳过", "登录")))
        assertFalse(SkipMatcher.contextAllows(listOf("跳过", "登录/注册")))
        assertFalse(SkipMatcher.contextAllows(listOf("Skip", "Next")))
        // 首页已经垫在广告下面时，靠"广告"标识放行
        assertTrue(SkipMatcher.contextAllows(listOf("跳过", "广告", "登录")))
        // 谷歌地图首次启动的登录引导页，实测误点过
        assertFalse(SkipMatcher.contextAllows(listOf("Search here", "Make it your map", "Sign in", "SKIP")))
    }
}
