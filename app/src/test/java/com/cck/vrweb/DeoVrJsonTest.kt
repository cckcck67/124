package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** DeoVR 的 JSON 格式(deovr.com/app/doc 的範例) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeoVrJsonTest {
    private fun parse(s: String) = DeoVr.parseJson(android.util.JsonReader(s.reader()))

    @Test
    fun singleVideo() {
        val info = parse("""{"encodings":[{"name":"h264","videoSources":[
            {"resolution":1080,"url":"https://x.com/a_1080p.mp4"},{"resolution":2160,"url":"https://x.com/a_2160p.mp4"}]},
            {"name":"h265","videoSources":[{"resolution":2160,"url":"https://x.com/h265/a_2160p.mp4"}]}],
            "title":"Example","is3d":true,"screenType":"dome","stereoMode":"sbs"}""") as DeoVr.Info
        assertEquals("Example", info.title)
        assertEquals(VrRenderer.MODE_VR180, info.mode)
        assertEquals(3, info.sources.size)
        assertTrue(info.sources.single { it.url.contains("h265") }.hevc)
        assertEquals(4320, info.sources.first { it.height == 2160 }.width)   // 左右 180:寬 = 高 × 2
    }

    @Test
    fun formats() {
        fun mode(screen: String, stereo: String) = (parse("""{"title":"x","screenType":"$screen","stereoMode":"$stereo",
            "encodings":[{"name":"h264","videoSources":[{"resolution":1080,"url":"https://x.com/v.mp4"}]}]}""") as DeoVr.Info).mode
        assertEquals(VrRenderer.MODE_TB360, mode("sphere", "tb"))
        assertEquals(VrRenderer.MODE_FISHEYE, mode("mkx200", "sbs"))
        assertEquals(VrRenderer.MODE_FISHEYE, mode("fisheye", "sbs"))
        assertEquals(VrRenderer.MODE_SBS, mode("flat", "sbs"))
        assertEquals(VrRenderer.MODE_2D, mode("flat", "off"))
        assertEquals(VrRenderer.MODE_360, mode("sphere", "off"))   // 單眼 360
    }

    @Test
    fun selectionScene() {
        val r = parse("""{"scenes":[{"name":"Library","list":[
            {"title":"A","videoLength":79,"thumbnailUrl":"https://x.com/1.png","video_url":"https://x.com/deovr/video/id/1"},
            {"title":"B","encodings":[{"name":"h264","videoSources":[{"resolution":1080,"url":"https://x.com/b.mp4"}]}],"screenType":"dome","stereoMode":"sbs"},
            {"title":"broken"}]}],"authorized":"0"}""")
        val scenes = (r as List<*>).filterIsInstance<DeoVr.Scene>()
        assertEquals(1, scenes.size)
        val items = scenes[0].items
        assertEquals(2, items.size)
        assertEquals("https://x.com/deovr/video/id/1", items[0].jsonUrl)
        assertEquals(79, items[0].length)
        assertEquals(VrRenderer.MODE_VR180, items[1].info?.mode)
    }

    @Test
    fun hugeListIsCapped() {
        val sb = StringBuilder("""{"scenes":[{"name":"L","list":[""")
        for (i in 0 until 2000) { if (i > 0) sb.append(','); sb.append("""{"title":"v$i","video_url":"https://x.com/$i"}""") }
        sb.append("]}]}")
        val items = (parse(sb.toString()) as List<*>).filterIsInstance<DeoVr.Scene>()[0].items
        assertEquals(DeoVr.MAX_ITEMS, items.size)
    }

    @Test
    fun deeplink() {
        assertEquals("https://site.com/a.json", DeoVr.deeplinkTarget("deovr://https://site.com/a.json"))
        assertNull(DeoVr.deeplinkTarget("https://site.com/a.json"))
        assertNull(DeoVr.deeplinkTarget("deovr://javascript:alert(1)"))
    }
}
