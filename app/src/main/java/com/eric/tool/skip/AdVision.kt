package com.eric.tool.skip

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 灰度图，一个像素一个 0–255 的整数。 */
class Gray(val width: Int, val height: Int, val px: IntArray) {

    /** 双线性缩放，只用于小幅调整模板大小。 */
    fun scaled(factor: Float): Gray {
        val w = (width * factor).roundToInt()
        val h = (height * factor).roundToInt()
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val fx = ((x + 0.5f) / w * width - 0.5f).coerceIn(0f, width - 1f)
            val fy = ((y + 0.5f) / h * height - 0.5f).coerceIn(0f, height - 1f)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = minOf(x0 + 1, width - 1)
            val y1 = minOf(y0 + 1, height - 1)
            val dx = fx - x0
            val dy = fy - y0
            val top = px[y0 * width + x0] * (1 - dx) + px[y0 * width + x1] * dx
            val bottom = px[y1 * width + x0] * (1 - dx) + px[y1 * width + x1] * dx
            out[y * w + x] = (top * (1 - dy) + bottom * dy).roundToInt()
        }
        return Gray(w, h, out)
    }

    companion object {
        /** 文件格式：宽、高各 2 字节（大端），后面是逐行灰度。 */
        fun decode(b: ByteArray): Gray {
            fun u(i: Int) = b[i].toInt() and 0xFF
            val w = u(0) * 256 + u(1)
            val h = u(2) * 256 + u(3)
            return Gray(w, h, IntArray(w * h) { u(4 + it) })
        }
    }
}

/**
 * 微信不把小程序界面的内容给无障碍服务，读不到文字，只能看截图：
 * 在屏幕左上角找"广告 ∨ | 跳过"这一整条字样，和模板做归一化互相关，不受背景明暗影响。
 */
object AdVision {

    /** 截图先缩到这个宽度再比对，模板也是按这个宽度裁的。 */
    const val SCREEN_WIDTH = 540

    /** 只看左上角：宽一半，高 12%。 */
    const val STRIP_WIDTH = 0.5f
    const val STRIP_HEIGHT = 0.12f

    const val THRESHOLD = 0.6f
    const val CAPSULE_THRESHOLD = 0.77f

    /** "跳过"两个字的中心在模板里的横向位置。 */
    private const val SKIP_X = 0.843f

    /** 显示大小不同，字会略大或略小。字形很细，档位差 2% 以上就对不齐了。 */
    private val SCALES = floatArrayOf(1f, 0.98f, 1.02f, 0.96f, 1.04f, 0.94f, 1.06f, 0.92f, 1.08f)

    /** [x]、[y] 是"跳过"的中心，单位是传入图片的像素。 */
    class Hit(val score: Float, val x: Float, val y: Float)

    /** 小程序右上角的胶囊按钮，只看右边 40%。 */
    const val CAPSULE_LEFT = 0.6f

    /** 按钮位置固定，只在这个范围里找左上顶点（占图片宽、高的比例），能省掉大半计算。 */
    private const val MAX_LEFT = 0.33f
    private const val MIN_TOP = 0.2f
    private const val MAX_TOP = 0.75f

    /** 预先算好模板的总和与方差，隔点（步长 2）和逐点（步长 1）各一份。 */
    private class Template(val g: Gray) {
        val n = IntArray(3)
        val sum = LongArray(3)
        val variance = DoubleArray(3)

        init {
            for (step in 1..2) {
                var sq = 0L
                for (y in 0 until g.height step step) for (x in 0 until g.width step step) {
                    val v = g.px[y * g.width + x]
                    n[step]++
                    sum[step] += v
                    sq += v * v
                }
                variance[step] = (n[step] * sq - sum[step] * sum[step]).toDouble()
            }
        }
    }

    /** 胶囊里的"◎"。左边的"•••"在小程序定位、录音时会变成别的图标，不能用。 */
    fun capsuleMatcher(template: Gray) = Matcher(template, minLeft = 0.4f, maxLeft = 0.9f, hotX = 0.5f)

    /** 不是线程安全的，只在一个线程里用。 */
    class Matcher(
        template: Gray,
        private val minLeft: Float = 0f,
        private val maxLeft: Float = MAX_LEFT,
        private val hotX: Float = SKIP_X,
    ) {
        private val templates = SCALES.map { Template(template.scaled(it)) }

        /** 上次认出按钮的大小，同一台手机上不会变，先试它。 */
        private var known = 0
        private var turn = 0

        /**
         * 认出就立刻返回。[quick]：没认出时每次只多试两种大小，几次截图轮流试完，保证每张都够快。
         */
        fun find(image: Gray, quick: Boolean = false): Hit {
            var best = search(image, templates[known])
            if (best.score >= THRESHOLD) return best
            val rest = templates.indices.filter { it != known }
            val tries = if (quick) List(2) { rest[turn++ % rest.size] } else rest
            for (k in tries) {
                val hit = search(image, templates[k])
                if (hit.score > best.score) best = hit
                if (hit.score >= THRESHOLD) {
                    known = k
                    break
                }
            }
            return best
        }

        private fun search(image: Gray, t: Template): Hit {
            val maxX = minOf(image.width - t.g.width, (image.width * maxLeft).toInt())
            val minX = (image.width * minLeft).toInt()
            val minY = (image.height * MIN_TOP).toInt()
            val maxY = minOf(image.height - t.g.height, (image.height * MAX_TOP).toInt())
            // 先隔点粗找，再在最好的位置附近逐点细找
            var bx = 0
            var by = minY
            var coarse = 0f
            for (y in minY..maxY step 2) for (x in minX..maxX step 2) {
                val s = correlate(image, t, x, y, 2)
                if (s > coarse) { coarse = s; bx = x; by = y }
            }
            var best = Hit(0f, 0f, 0f)
            for (y in maxOf(minY, by - 2)..minOf(maxY, by + 2)) for (x in maxOf(minX, bx - 2)..minOf(maxX, bx + 2)) {
                val s = correlate(image, t, x, y, 1)
                if (s > best.score) best = Hit(s, x + t.g.width * hotX, y + t.g.height / 2f)
            }
            return best
        }
    }

    /** 取绝对值：浅色背景上可能是深色字。 */
    private fun correlate(image: Gray, t: Template, ox: Int, oy: Int, step: Int): Float {
        val ip = image.px
        val tp = t.g.px
        val tw = t.g.width
        var si = 0
        var sii = 0
        var sit = 0
        var y = 0
        // 最多两千多个像素，255² 乘下来不会超出 Int
        while (y < t.g.height) {
            var i = (oy + y) * image.width + ox
            var j = y * tw
            val end = j + tw
            while (j < end) {
                val a = ip[i]
                si += a
                sii += a * a
                sit += a * tp[j]
                i += step
                j += step
            }
            y += step
        }
        val n = t.n[step].toLong()
        val vi = (n * sii - si.toLong() * si).toDouble()
        val vt = t.variance[step]
        // 几乎纯色的区域没有字，相关系数没意义（标准差小于 6）
        if (vi < 36.0 * n * n || vt <= 0) return 0f
        return abs((n * sit - si.toLong() * t.sum[step]) / sqrt(vi * vt)).toFloat()
    }
}
