package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 頭部方向修正:漂移要補回來、預測方向要對(轉向弄反會讓畫面更晃) */
class HeadFilterTest {

    /** 平放的手機,頂端朝向 heading(弧度,atan2(東, 北))= 繞世界垂直軸轉 −heading */
    private fun flat(heading: Double): FloatArray {
        val h = -heading / 2
        return floatArrayOf(0f, 0f, sin(h).toFloat(), cos(h).toFloat())
    }

    @Test
    fun yawOfFlatPhone() {
        for (deg in listOf(0.0, 30.0, -45.0, 120.0)) {
            val r = deg * PI / 180
            assertEquals(r.toFloat(), HeadFilter.yaw(flat(r)), 1e-4f)
        }
    }

    @Test
    fun driftIsCancelled() {
        // 感應器每秒飄 +0.01 弧度(0.57 度),手機其實沒動
        val f = HeadFilter()
        f.driftRate = 0.01f
        var t = 1_000_000_000L
        var y0 = 0f
        for (i in 0..600) {   // 60 秒,每 0.1 秒一次
            val drifted = flat(0.01 * i * 0.1)
            val q = f.apply(drifted, t, true)
            if (i == 0) y0 = HeadFilter.yaw(q)
            if (i == 600) assertEquals(y0, HeadFilter.yaw(q), 1e-3f)   // 補回來 = 方向不變
            t += 100_000_000L
        }
    }

    @Test
    fun noDriftCorrectionWhenDisabled() {
        val f = HeadFilter()
        f.driftRate = 0.01f
        f.apply(flat(0.0), 1_000_000_000L, false)
        val q = f.apply(flat(0.5), 61_000_000_000L, false)
        assertEquals(0.5f, HeadFilter.yaw(q), 1e-4f)
    }

    @Test
    fun predictionLeadsTheTurn() {
        // 平放手機繞自己的 Z 軸(= 世界垂直軸)以 +1 弧度 / 秒逆時針轉:yaw 每秒變小 1 弧度
        val f = HeadFilter()
        f.predictMs = 50f
        val t = 1_000_000_000L
        f.onGyro(0f, 0f, 1f, t)
        val q = f.apply(flat(0.0), t, false)
        assertEquals(-0.05f, HeadFilter.yaw(q), 1e-3f)   // 往前推 50 毫秒 = 多轉 0.05 弧度
    }

    @Test
    fun noPredictionWithoutGyro() {
        val f = HeadFilter()
        f.predictMs = 50f
        val q = f.apply(flat(0.3), 1_000_000_000L, false)
        assertEquals(0.3f, HeadFilter.yaw(q), 1e-4f)
    }
}
