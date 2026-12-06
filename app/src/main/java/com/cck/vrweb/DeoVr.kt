package com.cck.vrweb

import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.webkit.CookieManager
import java.net.HttpURLConnection
import java.net.URL

/**
 * DeoVR 影片網頁:網站自己的播放器用 WebGL 把影片轉成單眼畫面、自己用陀螺儀轉,和 App 的 VR 合不來。
 * 這裡從網頁資料讀出原始影片檔(MP4)和格式,改用 App 的播放頁播放,VR 由 App 負責。
 *
 * 網頁資料(伺服器先排好的 HTML 裡)的寫法:
 *   media:$R[n]={id:"122428", ... title:"...", ... projectionParams:$R[m]={format:2,viewAngle:190,projection:0}
 *   encodings 裡每個畫質:{height:1080,resolution:1080,width:2160,size:...,url:"https://cdn-vr.deovr.com/full_videos_app/h265/122428_1080p.mp4?Expires=..."}
 *   format:0 = 單眼、1 = 上下、2 = 左右;projection:0 = 攤平(經緯度)、1 = 魚眼、2 = 平面
 */
object DeoVr {
    class Source(val width: Int, val height: Int, val url: String, val hevc: Boolean)

    class Info(
        val title: String,
        val format: Int,          // 0 單眼、1 上下、2 左右
        val projection: Int,      // 0 攤平、1 魚眼、2 平面
        val viewAngle: Int,
        val sources: List<Source>,
    ) {
        /** 對應的 App 模式;還不支援的格式回傳 null */
        val mode: Int? get() = when {
            projection == 2 && format == 2 -> VrRenderer.MODE_SBS
            projection == 2 && format == 0 -> VrRenderer.MODE_2D
            format == 2 && viewAngle <= 230 && projection == 1 -> VrRenderer.MODE_FISHEYE
            format == 2 && viewAngle <= 230 && projection == 0 -> VrRenderer.MODE_VR180
            format == 1 && viewAngle >= 300 -> VrRenderer.MODE_TB360
            else -> null
        }

        /** 給使用者看的格式名稱 */
        val formatName: String get() {
            val f = when (format) { 0 -> "單眼"; 1 -> "上下"; else -> "左右" }
            val p = when (projection) { 1 -> "魚眼"; 2 -> "平面"; else -> "" }
            return "$f ${viewAngle}度$p"
        }
    }

    /** 是不是 DeoVR 的影片網頁(短網址 deovr.com/0skqn4,或 /watch/…) */
    fun isVideoPage(url: String?): Boolean {
        val u = try { Uri.parse(url ?: return false) } catch (e: Exception) { return false }
        val host = u.host?.lowercase() ?: return false
        if (host != "deovr.com" && host != "www.deovr.com") return false
        val segs = u.pathSegments ?: return false
        if (segs.size == 2 && segs[0] == "watch") return true
        // 短網址:5~10 個英數字,而且有數字(避免 /login、/videos 這類頁面)
        return segs.size == 1 && Regex("^[A-Za-z0-9]{5,10}$").matches(segs[0]) && segs[0].any { it.isDigit() }
    }

    /** 在背景執行緒呼叫:讀網頁(帶著網頁的登入 cookie),找出影片;不是影片網頁 / 讀不到回傳 null */
    fun fetch(pageUrl: String, userAgent: String): Info? {
        val c = URL(pageUrl).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(pageUrl)?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode !in 200..299) return null
            parse(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    fun parse(html: String): Info? {
        val media = Regex("""media:\${'$'}R\[\d+\]=\{id:"(\d+)"""").find(html) ?: return null
        val id = media.groupValues[1]
        val after = html.substring(media.range.first)
        val title = Regex("""title:"((?:[^"\\]|\\.)*)"""").find(after)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.take(80) ?: ""
        val pp = Regex("""projectionParams:\${'$'}R\[\d+\]=\{([^}]*)\}""").find(after)?.groupValues?.get(1) ?: ""
        fun num(key: String, def: Int) = Regex("""\b$key:(\d+)""").find(pp)?.groupValues?.get(1)?.toIntOrNull() ?: def
        val all = Regex("""\{height:(\d+),resolution:\d+,width:(\d+)[^{}]*?url:"([^"]+)"""").findAll(html).map {
            val url = it.groupValues[3].replace("\\u0026", "&").replace("\\/", "/")
            Source(it.groupValues[2].toInt(), it.groupValues[1].toInt(), url, url.contains("/h265/"))
        }.filter { it.url.startsWith("https://") && it.url.contains(".mp4") }.toList()
        // 只要這部影片的檔案(網頁裡還有推薦影片的預告)
        val mine = all.filter { it.url.contains("/${id}_") }.ifEmpty { all.filter { !it.url.contains("/preview/") } }
        return Info(title, num("format", 2), num("projection", 0), num("viewAngle", 180), mine)
    }

    /**
     * 選畫質:高度不超過 maxH、手機解得動的最大的;HEVC(h265)手機支援就優先(檔案小一半)。
     * 都不行就選最小的。
     */
    fun pick(sources: List<Source>, maxH: Int): Source? {
        if (sources.isEmpty()) return null
        val ok = sources.filter { it.height <= maxH && canDecode(it) }
        val best = ok.maxWithOrNull(compareBy<Source>({ it.height }, { if (it.hevc) 1 else 0 }))
        return best ?: sources.minByOrNull { it.height }
    }

    private val codecs by lazy { try { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() } catch (e: Exception) { emptyList() } }

    private fun canDecode(s: Source): Boolean {
        val mime = if (s.hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        return codecs.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } && try {
                info.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(s.width, s.height) == true
            } catch (e: Exception) { false }
        }
    }

    /** App 的播放頁(和「我的影片」同一頁) */
    fun playerUrl(src: Source, title: String) =
        WebPresentation.APP_ORIGIN + "/assets/player.html?deovr=1&v=" + Uri.encode(src.url) + "&t=" + Uri.encode(title)

    fun isPlayer(url: String?) = url?.startsWith(WebPresentation.APP_ORIGIN + "/assets/player.html?deovr=1") == true
}
