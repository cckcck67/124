package com.cck.vrweb

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * VR180 立體加強 / 近景保護:比對左右兩眼縮小的畫面,算出每一大塊的真實視差(前後),
 * 立體加強把「比最遠的景物近多少」放大,讓近的東西更往前浮出來;
 * 近景保護把貼得太近(超過舒適範圍)的部分往後拉回,人物貼近鏡頭時比較不會雙影。
 *
 * [update] 給一張 2S×S 的 RGBA(左半 = 左眼、右半 = 右眼,GL 讀回、第一列在最下面)。
 * 結果 [grid](GN×GN,第 0 列 = 畫面最下面):每格「比最遠的景物近多少」的視差(佔單眼寬度,≤ 0,近 = 負),
 * 已大幅模糊並隨時間平滑(約 0.5 秒)。[level] = 找得到可靠比對的區塊比例(0~1,顯示用)。
 * 平坦沒紋理、比對不唯一的區塊不採用,由旁邊的區塊補;整個畫面都比不出來時慢慢回到 0(不加強)。
 */
class StereoBoost {
    companion object {
        const val GN = 20                 // 每隻眼 20×20 格
        private const val BLEND = 0.35f
        private const val MAX_REL = 0.1f  // 最多採用單眼寬度 10% 的視差差距(= 搜尋範圍;近景保護要看得到很近的東西)
        private const val BOOST_REL = 0.05f   // 立體加強只放大到 5%(再近的不再加大)

        /**
         * 一格要「額外」加多少視差(佔單眼寬度;負 = 更近、正 = 往後推)。
         * v = 這格比最遠的景物近多少(≤ 0);boost = 立體加強(0.5 = 前後差距 1.5 倍);
         * guard = 近景保護(超過舒適範圍的部分拉回幾成);comfort = 舒適範圍(佔單眼寬度,> 0)
         */
        fun extra(v: Float, boost: Float, guard: Float, comfort: Float): Float {
            val b = boost * v.coerceAtLeast(-BOOST_REL)
            val over = (v + comfort).coerceAtMost(0f)      // 比舒適範圍還近的部分(≤ 0)
            return b - guard * over
        }
    }

    val grid = FloatArray(GN * GN)
    var level = 0f
        private set

    private var g = IntArray(0)
    private val raw = FloatArray(GN * GN)
    private val ok = BooleanArray(GN * GN)
    private val vw = FloatArray(GN * GN)
    private val ww = FloatArray(GN * GN)
    private val tmp = FloatArray(GN * GN)

    fun reset() {
        grid.fill(0f)
        level = 0f
    }

    /** buf = (2S)×S 的 RGBA,左半左眼、右半右眼 */
    fun update(buf: ByteBuffer, w: Int, h: Int) {
        val s = w / 2
        if (s < GN * 4 || h < GN * 4) return
        if (g.size != w * h) g = IntArray(w * h)
        buf.position(0)
        for (i in 0 until w * h) {
            val r = buf.get().toInt() and 0xFF
            val gg = buf.get().toInt() and 0xFF
            val b = buf.get().toInt() and 0xFF
            buf.get()
            g[i] = (r * 77 + gg * 150 + b * 29) shr 8
        }
        val cell = s / GN
        val half = cell * 3 / 4                // 比對的方塊比格子大一點(較穩)
        val maxS = s / 10                      // 最多找左右 10%
        val vals = ArrayList<Float>()
        for (cy in 0 until GN) for (cx in 0 until GN) {
            val k = cy * GN + cx
            ok[k] = false
            val x0 = cx * cell + cell / 2 - half
            val y0 = cy * cell + cell / 2 - half
            val bs = half * 2
            if (y0 < 0 || y0 + bs > h) continue
            // 紋理:左眼方塊的左右亮度變化,太平坦比不出來
            var mean = 0
            var tex = 0
            for (y in y0 until y0 + bs) {
                val row = y * w
                for (x in x0 + 1 until x0 + bs) {
                    if (x - 1 < 0 || x >= s) continue
                    tex += abs(g[row + x] - g[row + x - 1])
                    mean += g[row + x]
                }
            }
            val n = bs * (bs - 1)
            if (tex < n * 3 || x0 < 0 || x0 + bs > s) continue
            mean /= n
            // 右眼在同一列左右搜尋(去掉平均亮度的 SAD,兩眼亮度不同也比得到)
            val lo = maxOf(-maxS, -x0)
            val hi = minOf(maxS, s - bs - x0)
            if (hi - lo < 4) continue
            val sad = IntArray(hi - lo + 1)
            for (d in lo..hi) {
                var rm = 0
                for (y in y0 until y0 + bs) {
                    val row = y * w + s
                    for (x in x0 + d until x0 + d + bs) rm += g[row + x]
                }
                rm /= bs * bs
                var sum = 0
                for (y in y0 until y0 + bs) {
                    val rl = y * w
                    val rr = y * w + s + d
                    for (x in x0 until x0 + bs) sum += abs((g[rl + x] - mean) - (g[rr + x] - rm))
                }
                sad[d - lo] = sum
            }
            var best = 0
            for (i in sad.indices) if (sad[i] < sad[best]) best = i
            // 唯一性:離最好的位置 2 格以外的最小值要明顯比較差
            var second = Int.MAX_VALUE
            for (i in sad.indices) if (abs(i - best) > 2 && sad[i] < second) second = sad[i]
            if (second != Int.MAX_VALUE && sad[best] > second * 0.8f) continue
            if (best == 0 || best == sad.size - 1) continue
            // 拋物線找小數位置
            val a = sad[best - 1].toFloat(); val b = sad[best].toFloat(); val c = sad[best + 1].toFloat()
            val den = a - 2 * b + c
            val sub = if (den > 0f) (0.5f * (a - c) / den).coerceIn(-0.5f, 0.5f) else 0f
            raw[k] = (best + lo + sub) / s
            ok[k] = true
            vals.add(raw[k])
        }
        val frac = vals.size / (GN * GN).toFloat()
        level += (frac - level) * BLEND
        if (vals.size < GN * GN / 8) {
            for (i in grid.indices) grid[i] += (0f - grid[i]) * BLEND
            return
        }
        // 最遠的景物 = 視差最大(最往正)的那一群(取 85% 分位數,避免個別錯誤)
        vals.sort()
        val far = vals[(vals.size * 85) / 100]
        for (k in 0 until GN * GN) {
            if (ok[k]) {
                vw[k] = (raw[k] - far).coerceIn(-MAX_REL, 0f)
                ww[k] = 1f
            } else { vw[k] = 0f; ww[k] = 0f }
        }
        // 有權重的模糊:比不出來的格子用旁邊的補,整體平滑(只留大塊的前後)
        repeat(3) { boxBlur(vw); boxBlur(ww) }
        for (k in 0 until GN * GN) {
            val v = if (ww[k] > 0.05f) vw[k] / ww[k] else 0f
            grid[k] += (v - grid[k]) * BLEND
        }
    }

    private fun boxBlur(a: FloatArray) {
        val r = 2
        for (y in 0 until GN) for (x in 0 until GN) {
            var sm = 0f; var n = 0
            for (k in -r..r) { val xx = x + k; if (xx in 0 until GN) { sm += a[y * GN + xx]; n++ } }
            tmp[y * GN + x] = sm / n
        }
        for (y in 0 until GN) for (x in 0 until GN) {
            var sm = 0f; var n = 0
            for (k in -r..r) { val yy = y + k; if (yy in 0 until GN) { sm += tmp[yy * GN + x]; n++ } }
            a[y * GN + x] = sm / n
        }
    }
}
