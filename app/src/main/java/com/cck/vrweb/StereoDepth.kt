package com.cck.vrweb

import java.nio.ByteBuffer

/**
 * 左右3D 影片的深度分析:比較縮小後的左半(左眼)和右半(右眼)畫面,
 * 找出各區塊左右差多少(視差),回傳「最遠的景物」的視差。
 */
object StereoDepth {
    /**
     * buf = w×h 的 RGBA 畫面(左半 = 左眼、右半 = 右眼)。
     * 回傳最遠景物的視差(右眼位置 − 左眼位置,佔單眼畫面寬度的比例;正 = 在螢幕後面),
     * 畫面太單調、找不到可靠的區塊時回傳 NaN。
     */
    fun farDisparity(buf: ByteBuffer, w: Int, h: Int): Float {
        val hw = w / 2
        val g = IntArray(w * h)
        buf.position(0)
        for (i in 0 until w * h) {
            val r = buf.get().toInt() and 0xFF
            val gg = buf.get().toInt() and 0xFF
            val b = buf.get().toInt() and 0xFF
            buf.get()
            g[i] = (r * 77 + gg * 150 + b * 29) shr 8
        }
        val bw = 16
        val bh = 12
        val maxS = hw / 10          // 最多找左右 10% 的差距
        val ds = ArrayList<Float>()
        var by = 6
        while (by + bh <= h - 6) {
            var bx = maxS + 2
            while (bx + bw + maxS + 2 <= hw) {
                // 太平(天空、黑畫面)的區塊比對不出來,跳過
                var sum = 0; var sq = 0
                for (y in by until by + bh) for (x in bx until bx + bw) { val v = g[y * w + x]; sum += v; sq += v * v }
                val n = bw * bh
                val variance = sq / n - (sum / n) * (sum / n)
                if (variance >= 60) {
                    var best = Int.MAX_VALUE; var bestS = 0; var total = 0L
                    for (s in -maxS..maxS) {
                        var sad = 0
                        for (y in by until by + bh) {
                            val row = y * w
                            for (x in bx until bx + bw) sad += kotlin.math.abs(g[row + x] - g[row + hw + x + s])
                        }
                        total += sad
                        if (sad < best) { best = sad; bestS = s }
                    }
                    // 最好的位置要明顯比平均好,才算找到(重複花紋容易找錯)
                    val mean = total / (2 * maxS + 1)
                    if (best * 10 < mean * 7) ds.add(bestS.toFloat() / hw)
                }
                bx += 12
            }
            by += 12
        }
        if (ds.size < 6) return Float.NaN
        ds.sort()
        // 取第 85 百分位當「最遠」,少數比錯的區塊不會影響
        return ds[(ds.size * 0.85f).toInt().coerceAtMost(ds.size - 1)]
    }
}
