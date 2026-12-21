package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class StereoBoostTest {
    private val s = 160
    private val w = 2 * s
    private val h = 160

    /** 左眼:雜訊紋理;右眼:背景不動(最遠),中間方塊往左移 shift 像素(比較近) */
    private fun frame(shift: Int, flat: Boolean = false): ByteBuffer {
        val rnd = Random(5)
        val bg = IntArray(s * h) { if (flat) 120 else rnd.nextInt(256) }
        val fg = IntArray(s * h) { if (flat) 120 else rnd.nextInt(256) }
        fun inSq(x: Int, y: Int) = x in 50..110 && y in 50..110
        fun left(x: Int, y: Int) = if (inSq(x, y)) fg[y * s + x] else bg[y * s + x]
        fun right(x: Int, y: Int): Int {
            val xs = x + shift   // 右眼看到的方塊在左眼位置往左 shift
            return if (xs in 0 until s && inSq(xs, y)) fg[y * s + xs] else bg[y * s + x]
        }
        val b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until h) for (x in 0 until w) {
            val v = (if (x < s) left(x, y) else right(x - s, y)).toByte()
            b.put(v); b.put(v); b.put(v); b.put(255.toByte())
        }
        return b
    }

    @Test fun nearSquareComesForward() {
        val sb = StereoBoost()
        val f = frame(6)
        repeat(12) { sb.update(f, w, h) }
        val n = StereoBoost.GN
        val center = sb.grid[(n / 2) * n + n / 2]
        val corner = sb.grid[1 * n + 1]
        // 方塊視差 −6/160 ≈ −0.0375(比背景近),背景 ≈ 0
        assertTrue("center $center", center < -0.015f)
        assertEquals("corner", 0f, corner, 0.006f)
        assertTrue("level ${sb.level}", sb.level > 0.5f)
    }

    @Test fun flatImageNoBoost() {
        val sb = StereoBoost()
        val f = frame(6, flat = true)
        repeat(12) { sb.update(f, w, h) }
        assertTrue(sb.grid.all { it == 0f })
        assertEquals(0f, sb.level, 0.01f)
    }

    /** 很近的方塊(視差 −12/160 = −7.5%,VR180 約 13 度):近景保護把超過舒適範圍的部分往後拉 */
    @Test fun nearGuardPullsBack() {
        val sb = StereoBoost()
        val f = frame(12)
        repeat(12) { sb.update(f, w, h) }
        val n = StereoBoost.GN
        val center = sb.grid[(n / 2) * n + n / 2]
        assertTrue("center $center", center < -0.035f)   // 以前最多只記到 −5%
        val comfort = 3f / 180f
        val e = StereoBoost.extra(center, 0f, 0.5f, comfort)
        assertEquals((-(center + comfort)) * 0.5f, e, 1e-6f)
        assertTrue("pull $e", e > 0.008f)
        // 背景(最遠)和舒適範圍內的不動
        assertEquals(0f, StereoBoost.extra(0f, 0f, 0.5f, comfort), 1e-6f)
        assertEquals(0f, StereoBoost.extra(-0.01f, 0f, 0.5f, comfort), 1e-6f)
        // 立體加強仍只放大到 5%
        assertEquals(-0.025f, StereoBoost.extra(-0.08f, 0.5f, 0f, comfort), 1e-6f)
    }
}
