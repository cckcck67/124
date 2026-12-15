package com.cck.vrweb

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 頭部方向的兩個修正(在感應器執行緒使用;參考 sinnoken/cardboard-vr180 的做法):
 * 1. 漂移校正:手機的「遊戲用旋轉向量」沒有指南針,左右方向會慢慢飄。
 *    設定頁平放手機量出每秒飄多少(driftRate),看的時候以反方向慢慢補回去(繞世界的垂直軸轉)
 * 2. 延遲預測:感應器 → 畫面顯示出來大約慢幾十毫秒,轉頭時畫面會拖在後面。
 *    用陀螺儀的轉速把方向往前推算 predictMs 毫秒
 *
 * 四元數 (x, y, z, w) 和 Android 的旋轉向量一樣:手機座標 → 世界座標(東、北、上)
 */
class HeadFilter {
    /** 漂移速度(弧度 / 秒,和 [yaw] 同方向;0 = 不校正) */
    @Volatile var driftRate = 0f
    /** 往前預測多少毫秒(0 = 不預測) */
    @Volatile var predictMs = 0f

    private var corr = 0.0          // 目前累積的漂移補償(弧度)
    private var lastNs = 0L
    private var wx = 0f; private var wy = 0f; private var wz = 0f   // 平滑後的轉速(手機座標,弧度 / 秒)
    private var gyroNs = 0L
    private val out = FloatArray(4)

    companion object {
        private const val GYRO_SMOOTH = 0.5f      // 轉速平滑(陀螺儀有雜訊)
        private const val GYRO_STALE_NS = 100_000_000L   // 超過 0.1 秒沒有陀螺儀資料就不預測

        /** a ⊗ b(結果寫進 o) */
        fun mul(a: FloatArray, b: FloatArray, o: FloatArray) {
            val x = a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1]
            val y = a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0]
            val z = a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3]
            val w = a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
            o[0] = x; o[1] = y; o[2] = z; o[3] = w
        }

        /** 旋轉向量的值(x, y, z[, w])→ 四元數;w 沒給時自己算 */
        fun fromVector(v: FloatArray, o: FloatArray) {
            o[0] = v[0]; o[1] = v[1]; o[2] = v[2]
            o[3] = if (v.size >= 4) v[3] else sqrt((1f - v[0] * v[0] - v[1] * v[1] - v[2] * v[2]).coerceAtLeast(0f))
        }

        /**
         * 左右方向(弧度):手機 Y 軸(平放時指向手機頂端)在水平面上的方位,
         * atan2(東, 北),往右(順時針)轉 = 變大。量漂移用(手機平放)
         */
        fun yaw(q: FloatArray): Float {
            val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
            // 手機 Y 軸在世界座標中的方向 = 旋轉矩陣第二行
            val e = 2f * (x * y - w * z)
            val n = 1f - 2f * (x * x + z * z)
            return atan2(e, n)
        }
    }

    /** 陀螺儀(手機座標的轉速,弧度 / 秒) */
    fun onGyro(x: Float, y: Float, z: Float, ns: Long) {
        if (gyroNs == 0L) { wx = x; wy = y; wz = z }
        else {
            wx += (x - wx) * GYRO_SMOOTH; wy += (y - wy) * GYRO_SMOOTH; wz += (z - wz) * GYRO_SMOOTH
        }
        gyroNs = ns
    }

    /**
     * 旋轉向量 → 修正後的四元數(回傳內部陣列,下次呼叫會覆寫)。
     * useDrift = false:感應器本身不會飄(有指南針的旋轉向量)
     */
    fun apply(values: FloatArray, ns: Long, useDrift: Boolean): FloatArray {
        val q = out
        fromVector(values, q)
        // 1. 漂移:世界垂直軸轉 corr。手機繞世界垂直軸往左(逆時針)轉 θ,yaw 會變小 θ;
        //    量到的 yaw 每秒「變大」driftRate,所以每秒往左補 driftRate
        val rate = driftRate
        if (lastNs != 0L && useDrift && rate != 0f) corr += rate * ((ns - lastNs) / 1e9)
        lastNs = ns
        if (useDrift && corr != 0.0) {
            val h = corr / 2
            val c = floatArrayOf(0f, 0f, sin(h).toFloat(), cos(h).toFloat())
            mul(c, q, q)
        }
        // 2. 預測:q(t + Δ) = q ⊗ 轉 (轉速 × Δ)(手機座標)
        val dt = predictMs / 1000f
        if (dt > 0f && gyroNs != 0L && kotlin.math.abs(ns - gyroNs) < GYRO_STALE_NS) {
            val ax = wx * dt; val ay = wy * dt; val az = wz * dt
            val ang = sqrt(ax * ax + ay * ay + az * az)
            if (ang > 1e-6f) {
                val s = sin(ang / 2) / ang
                val d = floatArrayOf(ax * s, ay * s, az * s, cos(ang / 2))
                mul(q, d, q)
            }
        }
        return q
    }
}
