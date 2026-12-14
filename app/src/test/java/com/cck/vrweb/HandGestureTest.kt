package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** 手勢判斷:捏要算、握拳不能被當成捏(使用者在手勢測試頁回報過) */
class HandGestureTest {

    /**
     * 簡單的 2D 手:手腕在下、手掌朝上;curl 0 = 手指伸直,1 = 握進掌心。
     * thumb = "tip" 碰食指尖、"mid" 壓在食指 / 中指中間(握拳)、"out" 張開
     */
    private fun hand(curl: FloatArray, thumb: String): FloatArray {
        val lm = FloatArray(42)
        fun set(i: Int, x: Float, y: Float) { lm[i * 2] = x; lm[i * 2 + 1] = y }
        val wx = 0.5f; val wy = 0.8f; val l = 0.2f
        set(0, wx, wy)
        val dx = floatArrayOf(-0.06f, -0.02f, 0.02f, 0.06f)
        for (f in 0..3) {
            val mcp = 5 + f * 4
            var x = wx + dx[f]; var y = wy - l; var ang = -Math.PI / 2
            set(mcp, x, y)
            val seg = floatArrayOf(0.4f * l, 0.25f * l, 0.2f * l)
            for (j in 0..2) {
                ang += curl[f] * 1.4
                x += (cos(ang) * seg[j]).toFloat(); y += (sin(ang) * seg[j]).toFloat()
                set(mcp + j + 1, x, y)
            }
        }
        set(1, wx - 0.05f, wy - 0.05f); set(2, wx - 0.09f, wy - 0.1f); set(3, wx - 0.11f, wy - 0.15f)
        when (thumb) {
            "tip" -> set(4, lm[16] + 0.005f, lm[17] + 0.005f)
            "mid" -> set(4, (lm[12] + lm[20]) / 2f + 0.005f, (lm[13] + lm[21]) / 2f + 0.005f)
            else -> set(4, wx - 0.13f, wy - 0.2f)
        }
        return lm
    }

    private val open = floatArrayOf(0f, 0f, 0f, 0f)
    private val pinchCurl = floatArrayOf(0.35f, 0.6f, 0.6f, 0.6f)
    private val fistCurl = floatArrayOf(1f, 1f, 1f, 1f)

    /** 送 n 張畫面(每張 33 毫秒),回傳捏了幾次 */
    private fun feed(g: HandGesture, lm: FloatArray, n: Int, t: LongArray): Int {
        var c = 0
        repeat(n) { t[0] = t[0] + 33L; if (g.update(lm, null, t[0], 1f)) c++ }
        return c
    }

    @Test
    fun pinchCounts() {
        val g = HandGesture(); val t = longArrayOf(1000)
        feed(g, hand(open, "out"), 5, t)
        assertEquals(1, feed(g, hand(pinchCurl, "tip"), 6, t))
        assertTrue(g.pinch)
        feed(g, hand(open, "out"), 3, t)
        assertFalse(g.pinch)
        assertEquals(1, feed(g, hand(pinchCurl, "tip"), 6, t))   // 放開再捏 = 第二次
    }

    @Test
    fun fistIsNotPinch() {
        val g = HandGesture(); val t = longArrayOf(1000)
        feed(g, hand(open, "out"), 5, t)
        var c = 0
        for (k in 0..10) {   // 慢慢握拳,拇指一路往食指中間靠
            val v = k / 10f
            c += feed(g, hand(floatArrayOf(v, v, v, v), if (k > 5) "mid" else "out"), 2, t)
        }
        c += feed(g, hand(fistCurl, "mid"), 15, t)
        c += feed(g, hand(fistCurl, "tip"), 15, t)   // 握緊時拇指碰到食指指尖附近
        assertEquals(0, c)
        assertTrue(g.fist)
    }

    @Test
    fun dotStaysWhenClosingHand() {
        // 手張開 → 握拳:紅點(手掌中心)不應該跟著手指移動
        val g = HandGesture(); val t = longArrayOf(1000)
        feed(g, hand(open, "out"), 10, t)
        val x0 = g.dotX; val y0 = g.dotY
        feed(g, hand(fistCurl, "mid"), 10, t)
        assertEquals(x0, g.dotX, 0.001f)
        assertEquals(y0, g.dotY, 0.001f)
    }

    @Test
    fun shortTouchIsNotPinch() {
        val g = HandGesture(); val t = longArrayOf(1000)
        feed(g, hand(open, "out"), 5, t)
        assertEquals(0, feed(g, hand(pinchCurl, "tip"), 1, t) + feed(g, hand(open, "out"), 5, t))
    }

    @Test
    fun dotAheadOfHand() {
        val g = HandGesture(); val t = longArrayOf(1000)
        val lm = hand(pinchCurl, "tip")
        feed(g, lm, 20, t)
        // 手掌朝上(手腕在下):紅點在手掌中心上方 1.5 個手掌長(手腕到中指根部 0.2)
        val cx = (lm[0] + lm[10] + lm[18] + lm[34]) / 4f
        val cy = (lm[1] + lm[11] + lm[19] + lm[35]) / 4f
        val p = HandGesture.pointer(lm)
        assertEquals(p[0], g.dotX, 0.001f)
        assertEquals(p[1], g.dotY, 0.001f)
        // 手掌中心 + 1.5 × (手腕 → 中指根部);手腕到中指根部往上 0.2 = 紅點在手掌中心上方 0.3
        assertEquals(cx + (lm[18] - lm[0]) * 1.5f, p[0], 0.001f)
        assertEquals(cy + (lm[19] - lm[1]) * 1.5f, p[1], 0.001f)
        assertEquals(cy - 0.3f, p[1], 0.001f)
    }
}
