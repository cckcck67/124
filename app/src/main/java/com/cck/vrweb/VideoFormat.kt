package com.cck.vrweb

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 判斷「我的影片」是哪一種 VR 格式,依可靠程度:
 * 1. 影片檔裡的球面標記(google/spatial-media 規格:V2 = st3d / sv3d,V1 = uuid 裡的 XML;只讀 MP4 / MOV)
 * 2. 檔名關鍵字(180、360、SBS、LR、TB、fisheye、MKX200…)
 * 3. 2:1 的影片看畫面:左右兩半很像 = VR180,最左和最右接得起來 = 單眼 360
 * 4. 長寬比
 */
object VideoFormat {
    /** mode = VrRenderer.MODE_*;angle = 視角(0 = 不知道,用預設) */
    class Result(val mode: Int, val angle: Float = 0f)

    /** 檔案裡的標記。stereo:-1 沒寫、0 單眼、1 上下、2 左右;projection:"" 沒寫、equi、mesh、cubemap */
    class Tag(val stereo: Int, val projection: String, val hfov: Float)

    private fun is2to1(r: Float) = r in 1.85f..2.15f
    private fun isSquare(r: Float) = r in 0.9f..1.1f

    fun decide(tag: Tag?, name: String, w: Int, h: Int, luma: IntArray?, lw: Int, lh: Int): Result? {
        if (w <= 0 || h <= 0) return null
        val r = w.toFloat() / h
        return tag?.let { fromTag(it, r) }
            ?: fromName(name, r)
            ?: (if (is2to1(r) && luma != null) fromPicture(luma, lw, lh) else null)
            ?: fromRatio(r)
    }

    /** 只看長寬比;看不出來(一般 16:9)回傳 null */
    fun fromRatio(r: Float): Result? = when {
        r >= 3.2f -> Result(VrRenderer.MODE_SBS)
        is2to1(r) -> Result(VrRenderer.MODE_VR180)
        isSquare(r) -> Result(VrRenderer.MODE_TB360)
        else -> null
    }

    fun fromTag(t: Tag, r: Float): Result? = when (t.projection) {
        "" -> if (t.stereo == 2) Result(if (is2to1(r)) VrRenderer.MODE_VR180 else VrRenderer.MODE_SBS) else null
        "mesh" -> if (t.stereo == 2) Result(VrRenderer.MODE_VR180) else null
        "equi" -> when (t.stereo) {
            // 有些 VR180 檔案沒寫只有 180 度:比例 2:1 的左右 3D 就是 VR180
            2 -> if (t.hfov <= 230f) Result(VrRenderer.MODE_VR180, t.hfov)
                 else if (r < 2.5f) Result(VrRenderer.MODE_VR180) else null
            1 -> if (t.hfov >= 300f) Result(VrRenderer.MODE_TB360) else null
            else -> if (t.hfov >= 300f) Result(VrRenderer.MODE_360) else null
        }
        else -> null
    }

    fun fromName(name: String, r: Float): Result? {
        val n = name.lowercase()
        val tk = n.split(Regex("[^a-z0-9]+")).toSet()
        fun has(vararg k: String) = k.any { it in tk }
        // 魚眼:鏡頭型號就代表視角
        if (is2to1(r)) when {
            has("mkx200", "fisheye200") -> return Result(VrRenderer.MODE_FISHEYE, 200f)
            has("mkx220", "vrca220", "fisheye220") -> return Result(VrRenderer.MODE_FISHEYE, 220f)
            has("f180", "180f", "fisheye180") -> return Result(VrRenderer.MODE_FISHEYE, 180f)
            has("rf52", "fisheye190", "fisheye") || "魚眼" in n || "鱼眼" in n -> return Result(VrRenderer.MODE_FISHEYE, 190f)
        }
        val is180 = has("180", "vr180", "180vr", "180x180")
        val is360 = has("360", "vr360", "360vr")
        val sbs = has("sbs", "hsbs", "fsbs", "3dh") || "左右3d" in n
        val tb = has("tb", "ou", "3dv", "htb", "hou")
        // 數字可能只是片名的一部分,所以都要和長寬比對得上才算
        return when {
            is2to1(r) && (is180 || sbs || has("lr")) -> Result(VrRenderer.MODE_VR180)
            is2to1(r) && is360 -> Result(VrRenderer.MODE_360)
            isSquare(r) && (is360 || tb) -> Result(VrRenderer.MODE_TB360)
            !is2to1(r) && !isSquare(r) && !is360 && !is180 && sbs -> Result(VrRenderer.MODE_SBS)
            else -> null
        }
    }

    /** 2:1 的影片看一張縮小的畫面(亮度,w×h);看不出來回傳 null */
    fun fromPicture(g: IntArray, w: Int, h: Int): Result? {
        if (w < 16 || h < 8 || g.size < w * h) return null
        val hw = w / 2
        // 左右兩半的相關程度(兩眼有一點視差,左右錯開幾格取最像的)
        var best = -1f
        for (s in -2..2) {
            val a = ArrayList<Int>(); val b = ArrayList<Int>()
            for (y in 0 until h) for (x in 2 until hw - 2) { a.add(g[y * w + x]); b.add(g[y * w + hw + x + s]) }
            best = maxOf(best, correlation(a, b))
        }
        if (best.isNaN()) return null
        if (best > 0.7f) return Result(VrRenderer.MODE_VR180)
        // 360 度攤平圖:最左邊和最右邊是同一個方向,接得起來
        val l = List(h) { g[it * w] }
        val rr = List(h) { g[it * w + w - 1] }
        if (correlation(l, rr) > 0.8f && l.indices.map { abs(l[it] - rr[it]) }.average() < 16) return Result(VrRenderer.MODE_360)
        return null
    }

    /** 相關係數;畫面太平(全黑)時 NaN */
    private fun correlation(a: List<Int>, b: List<Int>): Float {
        val ma = a.average(); val mb = b.average()
        var ab = 0.0; var aa = 0.0; var bb = 0.0
        for (i in a.indices) { val p = a[i] - ma; val q = b[i] - mb; ab += p * q; aa += p * p; bb += q * q }
        if (aa < a.size * 16.0 || bb < b.size * 16.0) return Float.NaN   // 標準差不到 4
        return (ab / sqrt(aa * bb)).toFloat()
    }

    // ---------------- MP4 / MOV 的球面標記 ----------------

    private const val MAX_MOOV = 32L * 1024 * 1024
    private val V1_UUID = byteArrayOf(0xff.toByte(), 0xcc.toByte(), 0x82.toByte(), 0x63, 0xf8.toByte(), 0x55, 0x4a, 0x93.toByte(),
        0x88.toByte(), 0x14, 0x58, 0x7a, 0x02, 0x52, 0x1f, 0xdd.toByte())

    /** 讀檔案裡的標記;不是 MP4、沒有標記、讀不到都回傳 null */
    fun readTag(ch: FileChannel): Tag? = try {
        var pos = 0L
        val total = ch.size()
        var tag: Tag? = null
        var n = 0
        while (pos + 8 <= total && n++ < 1000) {
            val hd = read(ch, pos, minOf(16L, total - pos).toInt())
            var size = hd.getInt(0).toLong() and 0xFFFFFFFFL
            var head = 8
            if (size == 1L && hd.limit() >= 16) { size = hd.getLong(8); head = 16 } else if (size == 0L) size = total - pos
            if (size < head) break
            if (type(hd, 4) == "moov") {
                if (size <= MAX_MOOV && pos + size <= total) tag = parseMoov(read(ch, pos + head, (size - head).toInt()))
                break
            }
            pos += size
        }
        tag
    } catch (e: Exception) { null }

    private fun read(ch: FileChannel, pos: Long, len: Int): ByteBuffer {
        val b = ByteBuffer.allocate(len)
        while (b.hasRemaining()) if (ch.read(b, pos + b.position()) < 0) break
        b.flip()
        return b
    }

    private fun type(b: ByteBuffer, at: Int) = String(CharArray(4) { (b.get(at + it).toInt() and 0xFF).toChar() })

    /** 走過 [from, to) 裡的每個 box:內容的起點、終點 */
    private fun boxes(b: ByteBuffer, from: Int, to: Int, f: (String, Int, Int) -> Unit) {
        var p = from
        while (p + 8 <= to) {
            var size = b.getInt(p).toLong() and 0xFFFFFFFFL
            var head = 8
            if (size == 1L && p + 16 <= to) { size = b.getLong(p + 8); head = 16 } else if (size == 0L) size = (to - p).toLong()
            if (size < head || p + size > to) return
            f(type(b, p + 4), p + head, (p + size).toInt())
            p += size.toInt()
        }
    }

    private fun parseMoov(b: ByteBuffer): Tag? {
        var stereo = -1
        var proj = ""
        var hfov = 360f
        fun walk(from: Int, to: Int) {
            boxes(b, from, to) { t, s, e ->
                when (t) {
                    "trak", "mdia", "minf", "stbl", "sv3d", "proj" -> walk(s, e)
                    "stsd" -> boxes(b, s + 8, e) { _, es, ee -> if (ee - es > 78) walk(es + 78, ee) }   // 影像格式的固定欄位後面才是子 box
                    "st3d" -> if (e - s >= 5) stereo = b.get(s + 4).toInt().let { if (it in 0..2) it else -1 }
                    "equi" -> if (e - s >= 20) {
                        proj = "equi"
                        val left = (b.getInt(s + 12).toLong() and 0xFFFFFFFFL) / 4294967296.0
                        val right = (b.getInt(s + 16).toLong() and 0xFFFFFFFFL) / 4294967296.0
                        hfov = (360.0 * (1.0 - left - right)).toFloat().coerceIn(0f, 360f)
                    }
                    "mshp" -> proj = "mesh"
                    "cbmp" -> proj = "cubemap"
                    "uuid" -> if (e - s > 16 && V1_UUID.indices.all { b.get(s + it) == V1_UUID[it] }) {
                        val xml = String(ByteArray(e - s - 16) { b.get(s + 16 + it) }, Charsets.UTF_8)
                        fun v(k: String) = Regex("GSpherical:$k>\\s*([^<]+?)\\s*<").find(xml)?.groupValues?.get(1)
                        if (proj.isEmpty() && v("ProjectionType") == "equirectangular") {
                            proj = "equi"
                            val crop = v("CroppedAreaImageWidthPixels")?.toFloatOrNull()
                            val full = v("FullPanoWidthPixels")?.toFloatOrNull()
                            if (crop != null && full != null && full > 0) hfov = (360f * crop / full).coerceIn(0f, 360f)
                        }
                        if (stereo < 0) stereo = when (v("StereoMode")) { "left-right" -> 2; "top-bottom" -> 1; "mono" -> 0; else -> -1 }
                    }
                }
            }
        }
        walk(0, b.limit())
        return if (stereo < 0 && proj.isEmpty()) null else Tag(stereo, proj, hfov)
    }
}
