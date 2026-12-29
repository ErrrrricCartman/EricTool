package com.eric.tool

import com.eric.tool.sms.Relay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class RelayTest {

    @Test
    fun encodesForm() {
        assertEquals(
            "id=a1&code=123456&from=%2B8610&text=%E9%AA%8C%E8%AF%81%E7%A0%81+1%262%3D3&time=9",
            Relay.form("a1", "123456", "+8610", "验证码 1&2=3", 9),
        )
        assertEquals("id=a&code=1&from=&text=&time=0", Relay.form("a", "1", null, null, 0))
    }

    @Test
    fun cleansUrl() {
        assertEquals("http://1.2.3.4:8787/abc", Relay.cleanUrl(" http://1.2.3.4:8787/abc/ "))
        assertEquals("", Relay.cleanUrl("1.2.3.4:8787/abc"))
        assertEquals("", Relay.cleanUrl("http://1.2.3.4:8787"))
        assertEquals("", Relay.cleanUrl(null))
    }

    @Test
    fun postsToPushAndReportsStatus() {
        val (error, request) = sendTo("200 OK")
        assertNull(error)
        assertTrue(request, request.startsWith("POST /tok/push HTTP/1.1"))
        assertTrue(request, request.endsWith("id=a&code=1&from=&text=&time=0"))
        assertEquals("地址不对（404）", sendTo("404 Not Found").first)
        assertEquals("服务器返回 500", sendTo("500 Oops").first)
    }

    @Test
    fun reportsConnectionFailure() {
        val port = ServerSocket(0).use { it.localPort }
        assertTrue(Relay.send("http://127.0.0.1:$port/tok", "code=1")!!.startsWith("连不上服务器"))
        assertTrue(Relay.send("", "code=1")!!.startsWith("连不上服务器"))
    }

    /** 只在设了 RELAY_LIVE 时跑：用 App 里真正的发送代码打到 VPS */
    @Test
    fun live() {
        val id = System.getenv("RELAY_LIVE")
        assumeTrue(id != null)
        assertNull(Relay.send(BuildConfig.RELAY_URL, Relay.form(id, "864209", "EricTool", "$id 验证码 864209", 1)))
    }

    private fun sendTo(status: String): Pair<String?, String> = ServerSocket(0).use { server ->
        var request = ""
        val t = thread {
            server.accept().use { s ->
                val input = s.getInputStream()
                while (!request.contains("time=0")) request += input.read().toChar()
                s.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
        }
        val error = Relay.send("http://127.0.0.1:${server.localPort}/tok", Relay.form("a", "1", "", "", 0))
        t.join(5000)
        error to request
    }
}
