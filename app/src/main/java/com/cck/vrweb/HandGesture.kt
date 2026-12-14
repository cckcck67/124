package com.cck.vrweb

import kotlin.math.sqrt

/**
 * 手勢判斷(和 assets/handtest.html 同一套規則,手勢測試頁實測過):
 * - 捏 = 拇指尖碰食指「指尖」、食指伸出去、不是握拳、維持 0.1 秒(握拳不會被當成捏)
 * - 紅點 = 像握著一根手把,手把前端的位置:從手掌中心(手腕、食指 / 中指 / 小指根部的平均)
 *   沿著「手腕 → 中指根部」的方向往前 AHEAD 個手掌長。張開、握拳、捏都幾乎不動
 *   (使用者試過:兩指中間會亂跑、拇指尖在握手時會移動、手掌中心擋在手裡)
 * 距離用 MediaPipe 的真實 3D 座標(公尺),手怎麼轉都一樣;沒有 3D 座標時用畫面座標。
 */
class HandGesture {
    companion object {
        const val PINCH_ON = 0.30f      // 拇指尖到食指尖 ÷ 手掌長度
        const val PINCH_OFF = 0.45f     // 超過才算放開(避免一直開關)
        const val PINCH_HOLD = 100L     // 兩指靠近要停多久才算捏(毫秒)
        const val INDEX_OUT = 1.15f     // 食指尖到手腕 > 食指根部到手腕 × 這個倍數
        const val DOT_SMOOTH = 0.5f     // 紅點平滑
        const val PICK_BEFORE = 100L    // 點選用捏之前多久的紅點位置
        const val AHEAD = 1.5f          // 紅點在手掌中心前方幾個手掌長(像手把的前端)

        /**
         * 紅點(鏡頭畫面座標):手掌中心 + AHEAD × (手腕 → 中指根部),
         * 也就是沿手指方向往前 AHEAD 個手掌長(畫面座標直接相加,不受寬高比影響)
         */
        fun pointer(lm: FloatArray): FloatArray {
            val cx = (lm[0] + lm[5 * 2] + lm[9 * 2] + lm[17 * 2]) / 4f
            val cy = (lm[1] + lm[5 * 2 + 1] + lm[9 * 2 + 1] + lm[17 * 2 + 1]) / 4f
            return floatArrayOf(cx + (lm[9 * 2] - lm[0]) * AHEAD, cy + (lm[9 * 2 + 1] - lm[1]) * AHEAD)
        }
    }

    var pinch = false; private set
    var fist = false; private set
    var dotX = 0.5f; private set
    var dotY = 0.5f; private set
    private var hasDot = false
    private var pinchSince = 0L
    private val hist = ArrayDeque<FloatArray>()   // [時間, x, y]

    private lateinit var lm: FloatArray     // 畫面座標 21 × (x, y),0~1
    private var world: FloatArray? = null   // 真實座標 21 × (x, y, z)
    private var aspect = 1f                 // 鏡頭畫面寬 / 高

    private fun d(a: Int, b: Int): Float {
        val w = world
        if (w != null) {
            val dx = w[a * 3] - w[b * 3]; val dy = w[a * 3 + 1] - w[b * 3 + 1]; val dz = w[a * 3 + 2] - w[b * 3 + 2]
            return sqrt(dx * dx + dy * dy + dz * dz)
        }
        val dx = (lm[a * 2] - lm[b * 2]) * aspect; val dy = lm[a * 2 + 1] - lm[b * 2 + 1]
        return sqrt(dx * dx + dy * dy)
    }

    private fun closed(tip: Int, pip: Int) = d(tip, 0) < d(pip, 0)

    /** 手不見了 */
    fun lost() {
        pinch = false
        fist = false
        pinchSince = 0L
        hasDot = false
        hist.clear()
    }

    /** 每一張畫面的手;回傳 true = 這一下剛捏下去 */
    fun update(landmarks: FloatArray, worldLandmarks: FloatArray?, now: Long, camAspect: Float): Boolean {
        lm = landmarks
        world = worldLandmarks
        aspect = camAspect
        val pt = pointer(lm)
        val mx = pt[0]
        val my = pt[1]
        if (!hasDot) { dotX = mx; dotY = my; hasDot = true }
        else { dotX += (mx - dotX) * DOT_SMOOTH; dotY += (my - dotY) * DOT_SMOOTH }
        hist.addLast(floatArrayOf(now.toFloat(), dotX, dotY))
        while (hist.size > 2 && now - hist.first()[0] > 1000f) hist.removeFirst()

        fist = closed(8, 6) && closed(12, 10) && closed(16, 14) && closed(20, 18)
        val palm = d(0, 9).coerceAtLeast(1e-6f)
        val d48 = d(4, 8)
        val r = d48 / palm
        val looksPinch = r < PINCH_ON && !fist && d(8, 0) > d(5, 0) * INDEX_OUT &&
                d48 <= d(4, 6) && d48 <= d(4, 10)
        var started = false
        if (!pinch) {
            if (looksPinch) {
                if (pinchSince == 0L) pinchSince = now
                if (now - pinchSince >= PINCH_HOLD) {
                    pinch = true
                    pinchSince = 0L
                    started = true
                }
            } else pinchSince = 0L
        } else if (r > PINCH_OFF) pinch = false
        return started
    }

    /** 捏之前的紅點位置(捏的時候手會動一點) */
    fun dotBefore(now: Long): FloatArray {
        var best: FloatArray? = null
        for (h in hist) if (now - h[0] >= PICK_BEFORE) best = h
        return floatArrayOf(best?.get(1) ?: dotX, best?.get(2) ?: dotY)
    }
}
