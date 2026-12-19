package com.cck.vrweb

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * 偽 3D(2D 轉立體)的景深圖:用「清楚 = 近、模糊 = 遠」估計大範圍的前後,
 * 再加一點「下面比較近」的坡度。只做區塊等級(GW×GH 格)並大幅模糊,
 * 不會一個一個像素算,臉部不會凹凸變形。
 *
 * 每次 [update] 給一張縮小的 RGBA 畫面(GL 讀回的,第一列在最下面),
 * 結果在 [grid](0~1,0.5 = 螢幕距離,越大越近;第 0 列 = 畫面最下面)和 [strength](0~1)。
 * 畫面沒有明顯的清楚 / 模糊對比(風景、網頁、全黑)時 strength 慢慢降到 0 = 跟原本 2D 一樣。
 * 兩者都會隨時間慢慢變(約 0.5 秒),換鏡頭時不會跳動。
 */
class PseudoDepth {
    companion object {
        const val GW = 32
        const val GH = 18
        private const val BLEND = 0.35f       // 每次更新往新結果靠多少(約 150ms 一次 → 約 0.5 秒)
        private const val SLOPE = 0.4f        // 「下面比較近」佔多少(2.0.195 由 0.25 加高,立體感比較明顯)
    }

    val grid = FloatArray(GW * GH) { 0.5f }
    var strength = 0f
        private set

    private var lum = FloatArray(0)
    private val cellSharp = FloatArray(GW * GH)
    private val cellLum = FloatArray(GW * GH)
    private val tmp = FloatArray(GW * GH)
    private val next = FloatArray(GW * GH)

    fun reset() {
        grid.fill(0.5f)
        strength = 0f
    }

    /** buf = w×h 的 RGBA(w、h 最好是 GW、GH 的倍數) */
    fun update(buf: ByteBuffer, w: Int, h: Int) {
        if (w < GW || h < GH) return
        if (lum.size != w * h) lum = FloatArray(w * h)
        buf.position(0)
        for (i in 0 until w * h) {
            val r = buf.get().toInt() and 0xFF
            val g = buf.get().toInt() and 0xFF
            val b = buf.get().toInt() and 0xFF
            buf.get()
            lum[i] = (r * 77 + g * 150 + b * 29) / 256f
        }
        // 每格:平均亮度、平均清晰度(拉普拉斯的絕對值)
        cellSharp.fill(0f)
        cellLum.fill(0f)
        val cnt = IntArray(GW * GH)
        for (y in 1 until h - 1) {
            val cy = y * GH / h
            for (x in 1 until w - 1) {
                val i = y * w + x
                val s = abs(4f * lum[i] - lum[i - 1] - lum[i + 1] - lum[i - w] - lum[i + w])
                val c = cy * GW + x * GW / w
                cellSharp[c] += s
                cellLum[c] += lum[i]
                cnt[c]++
            }
        }
        for (c in 0 until GW * GH) if (cnt[c] > 0) { cellSharp[c] = cellSharp[c] / cnt[c]; cellLum[c] = cellLum[c] / cnt[c] }

        // 黑邊、很暗又平的格子不算(否則上下黑邊會被當成「很模糊的背景」)
        val vals = ArrayList<Float>(GW * GH)
        for (c in 0 until GW * GH) if (!(cellLum[c] < 16f && cellSharp[c] < 1.5f)) vals.add(cellSharp[c])
        var rel = 0f
        var lo = 0f
        var hi = 1f
        if (vals.size >= GW * GH / 4) {
            vals.sort()
            lo = vals[vals.size / 10]
            hi = vals[vals.size * 9 / 10]
            val contrast = (hi - lo) / (hi + 2f)
            rel = if (hi < 3f) 0f else ((contrast - 0.6f) / 0.3f).coerceIn(0f, 1f)
        }
        val span = (hi - lo).coerceAtLeast(1e-3f)
        for (c in 0 until GW * GH) {
            next[c] = if (cellLum[c] < 16f && cellSharp[c] < 1.5f) 0f
            else ((cellSharp[c] - lo) / span).coerceIn(0f, 1f)
        }
        // 大範圍模糊(半徑 2 格,三次 ≈ 很平滑的高斯),只留下大塊的前後
        repeat(3) { boxBlur(next) }
        // 加上「下面比較近」,再把平均移回 0.5(整體距離不變,眼睛不用重新對焦)
        var sum = 0f
        for (y in 0 until GH) {
            val slope = 1f - y / (GH - 1f)
            for (x in 0 until GW) {
                val c = y * GW + x
                next[c] = (1f - SLOPE) * next[c] + SLOPE * slope
                sum += next[c]
            }
        }
        val shift = 0.5f - sum / (GW * GH)
        for (c in 0 until GW * GH) {
            val v = (next[c] + shift).coerceIn(0f, 1f)
            grid[c] += (v - grid[c]) * BLEND
        }
        strength += (rel - strength) * BLEND
    }

    private fun boxBlur(a: FloatArray) {
        val r = 2
        for (y in 0 until GH) for (x in 0 until GW) {
            var s = 0f; var n = 0
            for (k in -r..r) { val xx = x + k; if (xx in 0 until GW) { s += a[y * GW + xx]; n++ } }
            tmp[y * GW + x] = s / n
        }
        for (y in 0 until GH) for (x in 0 until GW) {
            var s = 0f; var n = 0
            for (k in -r..r) { val yy = y + k; if (yy in 0 until GH) { s += tmp[yy * GW + x]; n++ } }
            a[y * GW + x] = s / n
        }
    }
}
