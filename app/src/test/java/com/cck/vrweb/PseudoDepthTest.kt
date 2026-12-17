package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class PseudoDepthTest {
    private val w = 128
    private val h = 72

    private fun frame(px: (Int, Int) -> Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (y in 0 until h) for (x in 0 until w) {
            val v = px(x, y).coerceIn(0, 255).toByte()
            b.put(v); b.put(v); b.put(v); b.put(255.toByte())
        }
        return b
    }

    private fun run(d: PseudoDepth, b: ByteBuffer, n: Int = 15) = repeat(n) { d.update(b, w, h) }

    /** 中間清楚(人物特寫)、四周柔和(散景):中間比較近,而且會開啟 */
    @Test fun bokehCloseUp() {
        val rnd = Random(1)
        val noise = IntArray(w * h) { rnd.nextInt(160) }
        val b = frame { x, y ->
            if (x in 44..84 && y in 14..58) 50 + noise[y * w + x] else 90 + x / 4   // 背景平滑漸層
        }
        val d = PseudoDepth()
        run(d, b)
        assertTrue("strength ${d.strength}", d.strength > 0.7f)
        val g = d.grid
        val center = g[9 * PseudoDepth.GW + 16]
        val edge = g[9 * PseudoDepth.GW + 1]
        assertTrue("center $center edge $edge", center > edge + 0.15f)
    }

    /** 整個畫面都清楚(風景 / 網頁雜訊):看不出前後 → 不開 */
    @Test fun allSharpBypass() {
        val rnd = Random(2)
        val d = PseudoDepth()
        run(d, frame { _, _ -> rnd.nextInt(256) })
        assertTrue("strength ${d.strength}", d.strength < 0.05f)
    }

    /** 全黑 → 不開 */
    @Test fun blackBypass() {
        val d = PseudoDepth()
        run(d, frame { _, _ -> 0 })
        assertEquals(0f, d.strength, 1e-4f)
    }

    /** 平均維持在 0.5(整體距離不變) */
    @Test fun meanStaysHalf() {
        val rnd = Random(3)
        val d = PseudoDepth()
        run(d, frame { x, y -> if (y < 30) rnd.nextInt(200) else 100 + x / 8 })
        assertEquals(0.5f, d.grid.average().toFloat(), 0.03f)
    }
}
