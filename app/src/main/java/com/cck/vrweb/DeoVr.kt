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
            format == 0 && viewAngle >= 300 && projection == 0 -> VrRenderer.MODE_360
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

    // ---------------- DeoVR 的 JSON 格式(deovr.com/app/doc) ----------------
    // 很多 VR 影片網站有「用 DeoVR 開啟」按鈕:deovr://https://網站/xxx.json。
    // JSON 是一部影片(encodings、screenType、stereoMode),或影片清單(scenes → list,每部可能只給 video_url 指到另一個 JSON)

    /** 清單裡的一部影片;info = 清單裡已經有完整資料,jsonUrl = 要再讀一次 */
    class Item(val title: String, val thumb: String, val length: Int, val jsonUrl: String?, val info: Info?)
    class Scene(val name: String, val items: List<Item>)

    const val MAX_ITEMS = 300   // 清單最多讀幾部(deovr.com 自己的清單有 5 萬部、13MB,全部讀會記憶體不足)

    /** deovr://https://… → https://…;不是這種連結回傳 null */
    fun deeplinkTarget(url: String?): String? {
        if (url == null || !url.startsWith("deovr://", ignoreCase = true)) return null
        val rest = url.substring(8)
        return if (rest.startsWith("http://") || rest.startsWith("https://")) rest else null
    }

    /** 在背景執行緒呼叫:讀 JSON(帶網站的登入 cookie);回傳 Info(一部影片)、List<Scene>(清單)或 null */
    fun fetchJson(url: String, userAgent: String): Any? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "application/json")
            CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
            if (c.responseCode !in 200..299) return null
            parseJson(android.util.JsonReader(c.inputStream.bufferedReader()))
        } catch (e: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    /** 邊讀邊解析(清單很大時只留前 MAX_ITEMS 部,不整份讀進記憶體) */
    fun parseJson(r: android.util.JsonReader): Any? {
        val root = readValue(r, 0) as? org.json.JSONObject ?: return null
        val scenes = root.optJSONArray("scenes")
        if (scenes != null) {
            val out = ArrayList<Scene>()
            for (i in 0 until scenes.length()) {
                val sc = scenes.optJSONObject(i) ?: continue
                val list = sc.optJSONArray("list") ?: continue
                val items = ArrayList<Item>()
                for (j in 0 until list.length()) {
                    val o = list.optJSONObject(j) ?: continue
                    val full = if (o.has("encodings") || o.has("videoSources")) infoFromJson(o) else null
                    val ju = o.optString("video_url").takeIf { it.startsWith("http") }
                    if (full == null && ju == null) continue
                    items.add(Item(o.optString("title"), o.optString("thumbnailUrl"), o.optInt("videoLength", 0), ju, full))
                }
                if (items.isNotEmpty()) out.add(Scene(sc.optString("name"), items))
            }
            return out
        }
        return infoFromJson(root)
    }

    private var itemCount = 0

    /** JsonReader → org.json;名為 list 的陣列最多留 MAX_ITEMS 筆,其餘跳過 */
    private fun readValue(r: android.util.JsonReader, depth: Int, name: String? = null): Any? {
        return when (r.peek()) {
            android.util.JsonToken.BEGIN_OBJECT -> {
                val o = org.json.JSONObject()
                r.beginObject()
                while (r.hasNext()) {
                    val k = r.nextName()
                    if (depth > 12) { r.skipValue(); continue }
                    o.put(k, readValue(r, depth + 1, k) ?: org.json.JSONObject.NULL)
                }
                r.endObject()
                o
            }
            android.util.JsonToken.BEGIN_ARRAY -> {
                val a = org.json.JSONArray()
                r.beginArray()
                if (depth == 1 && name == "scenes") itemCount = 0
                while (r.hasNext()) {
                    if (name == "list" && itemCount >= MAX_ITEMS) { r.skipValue(); continue }
                    if (name == "list") itemCount++
                    a.put(readValue(r, depth + 1))
                }
                r.endArray()
                a
            }
            android.util.JsonToken.STRING -> r.nextString()
            android.util.JsonToken.NUMBER -> r.nextString().let { it.toLongOrNull() ?: it.toDoubleOrNull() ?: 0 }
            android.util.JsonToken.BOOLEAN -> r.nextBoolean()
            android.util.JsonToken.NULL -> { r.nextNull(); null }
            else -> { r.skipValue(); null }
        }
    }

    /** 一部影片的 JSON → Info(格式換成和網頁版一樣的 format / projection / viewAngle) */
    fun infoFromJson(o: org.json.JSONObject): Info? {
        val stereo = o.optString("stereoMode", "").lowercase()
        val is3d = o.optBoolean("is3d", true)
        val format = when {
            !is3d || stereo == "off" -> 0
            stereo == "tb" -> 1
            else -> 2   // sbs,或沒寫(大多是左右)
        }
        // screenType:flat 平面、dome 180 攤平、sphere 360 攤平、fisheye 180 魚眼、mkx200 / mkx220 / rf52 魚眼
        val (projection, angle) = when (o.optString("screenType", "dome").lowercase()) {
            "flat" -> 2 to 0
            "sphere" -> 0 to 360
            "fisheye" -> 1 to 180
            "mkx200" -> 1 to 200
            "mkx220" -> 1 to 220
            "rf52" -> 1 to 190
            else -> 0 to 180
        }
        val sources = ArrayList<Source>()
        fun addSources(arr: org.json.JSONArray?, codec: String) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val url = v.optString("url")
                if (!url.startsWith("http")) continue
                val h = v.optInt("height", 0).takeIf { it > 0 } ?: v.optInt("resolution", 0)
                if (h <= 0) continue
                // 寬沒寫時依格式估計(只用來問手機解不解得動)
                val w = v.optInt("width", 0).takeIf { it > 0 } ?: when {
                    format == 2 -> h * 2
                    format == 1 -> h
                    else -> h * 16 / 9
                }
                val hevc = Regex("265|hevc", RegexOption.IGNORE_CASE).containsMatchIn(codec) || url.contains("/h265/")
                sources.add(Source(w, h, url, hevc))
            }
        }
        o.optJSONArray("encodings")?.let { enc ->
            for (i in 0 until enc.length()) {
                val e = enc.optJSONObject(i) ?: continue
                addSources(e.optJSONArray("videoSources"), e.optString("name"))
            }
        }
        addSources(o.optJSONArray("videoSources"), "")
        if (sources.isEmpty()) return null
        return Info(o.optString("title").take(80), format, projection, angle, sources)
    }

    /** 清單頁(assets/deovrlist.html):資料放在網址 # 後面 */
    fun listPageUrl(scenes: List<Scene>, title: String): String {
        val a = org.json.JSONArray()
        for (sc in scenes) {
            val l = org.json.JSONArray()
            for (it in sc.items) l.put(org.json.JSONObject().put("t", it.title).put("img", it.thumb).put("len", it.length))
            a.put(org.json.JSONObject().put("n", sc.name).put("l", l))
        }
        val data = org.json.JSONObject().put("title", title).put("s", a).toString()
        return WebPresentation.APP_ORIGIN + "/assets/deovrlist.html#" + Uri.encode(data)
    }

    /** App 的播放頁(和「我的影片」同一頁) */
    fun playerUrl(src: Source, title: String) =
        WebPresentation.APP_ORIGIN + "/assets/player.html?deovr=1&v=" + Uri.encode(src.url) + "&t=" + Uri.encode(title)

    fun isPlayer(url: String?) = url?.startsWith(WebPresentation.APP_ORIGIN + "/assets/player.html?deovr=1") == true
}
