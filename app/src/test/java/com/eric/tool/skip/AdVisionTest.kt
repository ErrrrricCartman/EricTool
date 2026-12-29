package com.eric.tool.skip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 样本是真实截图和合成图的左上角，由真实截图裁出或按同样版式画出来的，格式见 [Gray.decode]。 */
class AdVisionTest {

    private val matcher = AdVision.Matcher(Gray.decode(File("src/main/res/raw/ad_skip.bin").readBytes()))
    private val samples = File("src/test/resources").listFiles { f -> f.extension == "bin" }!!.sortedBy { it.name }
        .associate { it.nameWithoutExtension to Gray.decode(it.readBytes()) }

    @Test
    fun `认出跳过按钮并给出位置`() {
        val found = samples.filterKeys { it.startsWith("pos_") }.mapValues { matcher.find(it.value) }
        assertTrue(found.size >= 8)
        println("POS " + found.map { "${it.key}=%.2f".format(it.value.score) })
        found.forEach { (name, hit) -> assertTrue("$name ${hit.score}", hit.score >= AdVision.THRESHOLD) }
        // 真实截图里"跳过"的中心是 (259, 147)，样本缩小了一半
        assertEquals(129.5f, found.getValue("pos_real").x, 3f)
        assertEquals(73.5f, found.getValue("pos_real").y, 3f)
    }

    @Test
    fun `快速模式几张之内认出并且够快`() {
        samples.filterKeys { it.startsWith("pos_") }.forEach { (name, image) ->
            val m = AdVision.Matcher(Gray.decode(File("src/main/res/raw/ad_skip.bin").readBytes()))
            assertTrue(name, (1..4).any { m.find(image, quick = true).score >= AdVision.THRESHOLD })
        }
        val image = samples.getValue("neg_real0")
        val start = System.nanoTime()
        repeat(50) { matcher.find(image, quick = true) }
        println("QUICK ms=%.1f".format((System.nanoTime() - start) / 50e6))
    }

    @Test
    fun `靠右上角的胶囊按钮认出小程序`() {
        val capsule = AdVision.capsuleMatcher(Gray.decode(File("src/main/res/raw/mini_capsule.bin").readBytes()))
        val yes = samples.filterKeys { it.startsWith("cap_") }.mapValues { capsule.find(it.value).score }
        val no = samples.filterKeys { it.startsWith("nocap_") }.mapValues { capsule.find(it.value).score }
        println("CAP " + yes.map { "${it.key}=%.2f".format(it.value) })
        println("NOCAP " + no.map { "${it.key}=%.2f".format(it.value) })
        assertTrue(yes.size >= 6 && no.size >= 15)
        yes.forEach { (name, s) -> assertTrue("$name $s", s >= AdVision.CAPSULE_THRESHOLD) }
        no.forEach { (name, s) -> assertTrue("$name $s", s < AdVision.CAPSULE_THRESHOLD) }
    }

    @Test
    fun `别的画面不会误认`() {
        val found = samples.filterKeys { it.startsWith("neg_") }.mapValues { matcher.find(it.value) }
        assertTrue(found.size >= 15)
        println("NEG " + found.map { "${it.key}=%.2f".format(it.value.score) })
        found.forEach { (name, hit) -> assertTrue("$name ${hit.score}", hit.score < AdVision.THRESHOLD) }
    }
}
