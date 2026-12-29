package com.eric.tool

import com.eric.tool.sms.CodeExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodeExtractorTest {

    @Test
    fun picksCodeNearestToKeyword() {
        assertEquals("384920", CodeExtractor.extract("【某银行】尾号6688的卡正在登录，验证码384920，5分钟内有效。"))
        assertEquals("731045", CodeExtractor.extract("Your Google verification code is G-731045"))
    }

    @Test
    fun ignoresSmsWithoutCode() {
        assertNull(CodeExtractor.extract("您的快递已到，取件请联系 13800138000"))
        assertNull(CodeExtractor.extract("验证码已过期，请重新获取"))
        assertNull(CodeExtractor.extract(""))
    }

    @Test
    fun picksGroupedDigits() {
        assertEquals("123456", CodeExtractor.extract("Your WhatsApp code: 123-456. Don't share it"))
        assertEquals("123456", CodeExtractor.extract("验证码 123 456，10 分钟内有效"))
        assertNull(CodeExtractor.extract("验证码问题请致电 400-820-8820"))
    }

    @Test
    fun picksLettersWithDigits() {
        assertEquals("AB12CD", CodeExtractor.extract("您的验证码是 AB12CD，请勿泄露"))
        assertEquals("AB12CD", CodeExtractor.extract("Your verification code is AB12CD. Questions? Please call 10086"))
    }

    @Test
    fun prefersDigitsOverOrderNumbers() {
        assertEquals("384920", CodeExtractor.extract("订单A12345验证码：384920"))
        assertNull(CodeExtractor.extract("验证码已过期，详情 https://t.cn/A6B7C8"))
        assertNull(CodeExtractor.extract("验证码服务升级，请使用 VERIFY 或 ONLINE 渠道"))
    }
}
