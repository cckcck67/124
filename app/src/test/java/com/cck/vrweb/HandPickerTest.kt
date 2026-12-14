package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 兩隻手:紅點跟先出現的那隻,MediaPipe 順序對調也不會換;它離開才換另一隻 */
class HandPickerTest {
    /** 手掌中心在 (x, y) 的手(只填手掌中心用到的點) */
    private fun hand(x: Float, y: Float) = FloatArray(42).also {
        for (i in intArrayOf(0, 5, 9, 17)) { it[i * 2] = x; it[i * 2 + 1] = y }
    }

    @Test
    fun firstHandKeepsControl() {
        val p = HandPicker()
        val a = hand(0.3f, 0.5f)
        assertEquals(Pair(0, true), p.pick(listOf(a)))            // A 先出現
        val b = hand(0.7f, 0.5f)
        assertEquals(0, p.pick(listOf(a, b)).first)                // B 也出現:還是 A
        val r = p.pick(listOf(hand(0.72f, 0.5f), hand(0.32f, 0.5f)))  // 順序對調、稍微移動
        assertEquals(1, r.first)
        assertFalse(r.second)
    }

    @Test
    fun otherTakesOverWhenFirstLeaves() {
        val p = HandPicker()
        p.pick(listOf(hand(0.3f, 0.5f)))
        p.pick(listOf(hand(0.3f, 0.5f), hand(0.7f, 0.5f)))
        val r = p.pick(listOf(hand(0.71f, 0.5f)))                  // A 離開,只剩 B
        assertEquals(0, r.first)
        assertTrue(r.second)
        assertFalse(p.pick(listOf(hand(0.72f, 0.5f))).second)      // 之後一直是 B
    }

    @Test
    fun firstStaysWhenSecondLeaves() {
        val p = HandPicker()
        p.pick(listOf(hand(0.3f, 0.5f)))
        p.pick(listOf(hand(0.3f, 0.5f), hand(0.7f, 0.5f)))
        assertFalse(p.pick(listOf(hand(0.31f, 0.5f))).second)      // B 離開:還是 A,不用重新開始
    }
}
