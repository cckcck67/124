package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Random

class VideoFormatTest {
    private fun box(t: String, vararg parts: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
        d.writeInt(8 + parts.sumOf { it.size }); d.writeBytes(t); parts.forEach { d.write(it) }
        return o.toByteArray()
    }
    private fun ints(vararg v: Int): ByteArray { val o = ByteArrayOutputStream(); val d = DataOutputStream(o); v.forEach { d.writeInt(it) }; return o.toByteArray() }

    private fun tagOf(vararg extra: ByteArray, trakExtra: ByteArray = ByteArray(0)): VideoFormat.Tag? {
        val entry = box("hvc1", ByteArray(78), box("hvcC", ByteArray(20)), *extra)
        val stsd = box("stsd", ints(0, 1), entry)
        val trak = box("trak", box("tkhd", ByteArray(84)), trakExtra, box("mdia", box("minf", box("stbl", stsd))))
        val f = File.createTempFile("fmt", ".mp4")
        try {
            f.writeBytes(box("ftyp", ByteArray(8)) + box("mdat", ByteArray(5000)) + box("moov", box("mvhd", ByteArray(100)), trak))
            return f.inputStream().use { VideoFormat.readTag(it.channel) }
        } finally { f.delete() }
    }
    private fun st3d(m: Int) = box("st3d", ints(0), byteArrayOf(m.toByte()))
    private fun equi(side: Int) = box("sv3d", box("svhd", ByteArray(5)), box("proj", box("prhd", ByteArray(16)), box("equi", ints(0, 0, 0, side, side))))

    private fun mode(tag: VideoFormat.Tag?, name: String, w: Int, h: Int, g: IntArray? = null) =
        VideoFormat.decide(tag, name, w, h, g, 128, 64)?.mode

    @Test fun tags() {
        val vr180 = tagOf(st3d(2), equi(0x40000000))!!
        assertEquals(180f, vr180.hfov, 0.1f)
        assertEquals(VrRenderer.MODE_VR180, mode(vr180, "x_360", 3840, 1920))   // 標記比檔名優先
        assertEquals(VrRenderer.MODE_360, mode(tagOf(st3d(0), equi(0)), "a", 3840, 1920))
        assertEquals(VrRenderer.MODE_TB360, mode(tagOf(st3d(1), equi(0)), "a", 3840, 3840))
        assertEquals(VrRenderer.MODE_SBS, mode(tagOf(st3d(2)), "a", 1920, 1080))
        assertNull(tagOf())
    }

    @Test fun oldXmlTag() {
        val id = intArrayOf(0xff, 0xcc, 0x82, 0x63, 0xf8, 0x55, 0x4a, 0x93, 0x88, 0x14, 0x58, 0x7a, 0x02, 0x52, 0x1f, 0xdd).map { it.toByte() }.toByteArray()
        val xml = "<rdf><GSpherical:ProjectionType>equirectangular</GSpherical:ProjectionType><GSpherical:StereoMode>mono</GSpherical:StereoMode></rdf>"
        assertEquals(VrRenderer.MODE_360, mode(tagOf(trakExtra = box("uuid", id, xml.toByteArray())), "a", 3840, 1920))
    }

    @Test fun names() {
        assertEquals(VrRenderer.MODE_VR180, mode(null, "trip_180_LR.mp4", 5760, 2880))
        assertEquals(VrRenderer.MODE_360, mode(null, "Beach 360 4K.mp4", 3840, 1920))
        assertEquals(VrRenderer.MODE_TB360, mode(null, "city_360_TB.mp4", 3840, 3840))
        assertEquals(VrRenderer.MODE_SBS, mode(null, "Movie.Half-SBS.1080p.mkv", 1920, 1080))
        assertEquals(220f, VideoFormat.fromName("a_MKX220.mp4", 2f)!!.angle, 0f)
        assertNull(mode(null, "family 360p 1080.mp4", 1920, 1080))
        assertNull(mode(null, "180 days.mp4", 1920, 1080))
    }

    @Test fun picture() {
        val rnd = Random(3)
        val half = IntArray(64 * 64) { rnd.nextInt(256) }
        val vr = IntArray(128 * 64) { val x = it % 128; half[it / 128 * 64 + x % 64] }
        assertEquals(VrRenderer.MODE_VR180, mode(null, "a", 3840, 1920, vr))
        val pano = IntArray(128 * 64) { rnd.nextInt(256) }
        for (y in 0 until 64) pano[y * 128 + 127] = pano[y * 128]
        assertEquals(VrRenderer.MODE_360, mode(null, "a", 3840, 1920, pano))
        assertEquals(VrRenderer.MODE_VR180, mode(null, "a", 3840, 1920, IntArray(128 * 64)))   // 全黑:照比例
    }
}
