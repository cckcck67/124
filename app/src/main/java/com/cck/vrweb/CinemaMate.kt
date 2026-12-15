package com.cck.vrweb

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * 電影院陪看:小慧(女朋友)坐在左邊座位陪你看影片。
 * 看向她拍兩下 = 跟她說話;她的回答用 Gemini(免費方案)想,聲音預設用手機上的離線語音(OfflineVoice,快、不用網路;
 * 使用者說 Gemini 語音太慢),也可以選 Gemini 的聲音。不顯示字幕(使用者說要抬頭找字不方便),
 * 改成狀態圖示:聽你說話 / 想 由 MainActivity 畫在畫面中央(onState)。
 * 她說話和你說話時,影片音量自動調小。圖片可以從相簿換(多張輪流 = 換姿勢)。
 */
class CinemaMate(
    private val ctx: Context,
    private val prefs: SharedPreferences,
    private val renderer: VrRenderer,
    /** 在影片網頁執行 JS(調音量、問標題 / 時間) */
    private val runJs: (String, ((String?) -> Unit)?) -> Unit,
    /** 開始聽一句話(App 的語音辨識,結果回到 onHeard / onListenEnd) */
    private val startListen: () -> Unit,
    private val cancelListen: () -> Unit,
    /** 手機內建語音(Gemini 語音不能用時);唸完呼叫 done */
    private val nativeSay: (String, () -> Unit) -> Unit,
    /** 狀態:STATE_IDLE / LISTEN / THINK / SPEAK(MainActivity 顯示圖示、震動) */
    private val onState: (Int) -> Unit = {},
    /** 一定要讓使用者知道的事(沒有金鑰、網路錯誤、下載聲音):畫面中央短暫顯示 */
    private val notice: (String) -> Unit = {},
) {
    companion object {
        private const val API = "https://generativelanguage.googleapis.com/v1beta/"
        private const val MORE_MS = 2500L           // 說話停頓多久算說完(網頁版一樣)
        private const val POSE_MS = 25_000L         // 多久換一個姿勢
        private const val DUCK = 0.2                // 說話時影片音量
        const val OFFLINE = "offline"
        val VOICES = arrayOf(OFFLINE, "Leda", "Aoede", "Kore", "Zephyr", "Despina", "Callirrhoe")
        /** 設定頁顯示的聲音名稱 */
        fun voiceLabel(v: String) = if (v == OFFLINE) "離線女聲(快、不用網路,建議)" else "Gemini $v(要網路,較慢)"
        const val STATE_IDLE = 0
        const val STATE_LISTEN = 1
        const val STATE_THINK = 2
        const val STATE_SPEAK = 3
        private const val SHOW_CAPTION = false   // 字幕先關掉(程式留著,之後要開回來改這裡)
        fun photoDir(ctx: Context) = File(ctx.filesDir, "companion")
    }

    private val main = Handler(Looper.getMainLooper())
    val offline = OfflineVoice(ctx)
    private val io = Executors.newSingleThreadExecutor()

    val enabled get() = prefs.getBoolean("compOn", true)
    private fun key() = prefs.getString("geminiKey", "") ?: ""

    // ---------------- 圖片與字幕 ----------------
    private var photos: List<Bitmap> = emptyList()
    private var poseIdx = 0
    private var caption = ""
    private var captionColor = 0xFFFFE7B8.toInt()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f; isFakeBoldText = true; color = Color.WHITE }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xC0100C08.toInt() }

    /** 讀圖片:自己選的(filesDir/companion 裡的 png),沒有就用內建的 */
    fun loadPhotos() {
        val own = photoDir(ctx).listFiles { f -> f.name.endsWith(".png") }?.sortedBy { it.name }.orEmpty()
        val raw = if (own.isNotEmpty()) own.mapNotNull { BitmapFactory.decodeFile(it.absolutePath) }
        else (0 until 3).mapNotNull { i ->
            try { ctx.assets.open("companion/$i.png").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
        }
        photos = raw.map { cropToPerson(it) }
        poseIdx = 0
        applyPlacement()
        redraw()
    }

    /** 每張照片都切到「人」的範圍(去掉透明的空白),這樣不同照片放進來大小才會差不多 */
    private fun cropToPerson(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val w = b.width; val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var t = h; var rr = -1; var bt = -1
        for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] ushr 24) > 40) {
            if (x < l) l = x; if (x > rr) rr = x; if (y < t) t = y; if (y > bt) bt = y
        }
        if (rr < l || bt < t) return b
        if (rr - l + 1 >= w - 2 && bt - t + 1 >= h - 2) return b
        return Bitmap.createBitmap(b, l, t, rr - l + 1, bt - t + 1)
    }

    // ---------------- 位置(大小 / 高低 / 左右,設定裡可以自己調) ----------------
    /** 大小(%,越大越近)、高低(度,正 = 往上)、在左邊幾度 */
    fun placement() = Triple(prefs.getInt("compSize", 100), prefs.getInt("compUp", 0), prefs.getInt("compAngle", 80))

    fun setPlacement(size: Int, up: Int, angle: Int) {
        prefs.edit().putInt("compSize", size).putInt("compUp", up).putInt("compAngle", angle).apply()
        applyPlacement()
    }

    private fun applyPlacement() {
        val (size, up, angle) = placement()
        val k = size / 100f
        // 預設:左邊 80 度、半寬 0.36、半高 0.60(弧度);放大時以下緣(椅子)為準往上長,像坐著的人變近
        val hw = 0.36f * k; val hh = 0.60f * k
        val bottom = -0.06f - 0.60f
        val cy = bottom + hh + Math.toRadians(up.toDouble()).toFloat()
        renderer.compRect = floatArrayOf(-Math.toRadians(angle.toDouble()).toFloat(), cy, hw, hh)
        // 越大 = 越近:兩眼的差距也跟著變大
        renderer.compNear = 0.043f * k
    }

    private fun redraw() {
        val img = photos.getOrNull(poseIdx % photos.size.coerceAtLeast(1))
        renderer.updateCompanion { b ->
            b.eraseColor(Color.TRANSPARENT)
            val c = Canvas(b)
            // 上面 200 是字幕(在她頭上方,看她的時候順便看得到),下面 800 是人物
            val W = VrRenderer.COMP_W.toFloat()
            if (img != null) {
                // 等比例放進下面 800 高的區域,貼齊下緣(坐在椅子上)
                val s = minOf(W / img.width, 800f / img.height)
                val w = img.width * s; val h = img.height * s
                c.drawBitmap(img, null, RectF((W - w) / 2, 1000f - h, (W + w) / 2, 1000f), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            if (SHOW_CAPTION && caption.isNotEmpty()) {
                val lines = wrap(caption, W - 40).takeLast(4)
                val bottom = 196f
                val top = bottom - 22 - lines.size * 46f
                c.drawRoundRect(RectF(6f, top, W - 6, bottom), 18f, 18f, boxPaint)
                textPaint.color = captionColor
                lines.forEachIndexed { i, l -> c.drawText(l, 20f, top + 50 + i * 46f, textPaint) }
            }
        }
    }

    private fun wrap(t: String, maxW: Float): List<String> {
        val out = ArrayList<String>(); var cur = ""
        for (ch in t) {
            if (ch == '\n') { out.add(cur); cur = ""; continue }
            if (textPaint.measureText(cur + ch) > maxW) { out.add(cur); cur = "$ch" } else cur += ch
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun setCaption(t: String, color: Int = 0xFFFFE7B8.toInt()) { caption = t; captionColor = color; redraw() }

    private val poseTimer = object : Runnable {
        override fun run() {
            if (photos.size > 1 && !speaking) { poseIdx = (poseIdx + 1) % photos.size; redraw() }
            main.postDelayed(this, POSE_MS)
        }
    }

    /** 進入 / 離開電影院模式 */
    fun show(on: Boolean) {
        val vis = on && enabled
        renderer.showCompanion = vis
        main.removeCallbacks(poseTimer)
        if (vis) {
            if (photos.isEmpty()) loadPhotos()
            warmVoice()
            main.postDelayed(poseTimer, POSE_MS)
        } else stop()
    }

    // ---------------- 影片音量 ----------------
    private val restoreVolume = Runnable { setVolume(1.0) }
    private fun duck() { main.removeCallbacks(restoreVolume); setVolume(DUCK) }
    private fun unduckSoon() { main.removeCallbacks(restoreVolume); main.postDelayed(restoreVolume, 1200) }
    private fun setVolume(v: Double) =
        runJs("document.querySelectorAll('video').forEach(function(x){x.volume=$v;})", null)

    // ---------------- 聽你說話(可以停頓) ----------------
    @Volatile var listening = false
        private set
    @Volatile var speaking = false
        private set
    private var busy = false
    private var heard = ""
    private var gotMore = false
    private val sendNow = Runnable { if (!gotMore) { cancelListen(); send() } }

    /** 看向她拍兩下:她在說話就停下來,否則開始聽 */
    fun talk() {
        if (speaking) { stopSpeaking(); return }
        if (listening || busy) return
        if (key().isBlank()) { notice("請先到設定輸入 Gemini 金鑰"); return }
        listening = true; heard = ""
        duck()
        setCaption("🎤 哥,你說…", 0xFFB8F0FF.toInt())
        onState(STATE_LISTEN)
        startListen()
    }

    fun onHeard(text: String, final: Boolean) {
        if (!listening) return
        if (!final) {
            if (text.isNotEmpty()) { gotMore = true; main.removeCallbacks(sendNow) }
            setCaption("🎤 " + (if (heard.isNotEmpty()) "$heard " else "") + text, 0xFFB8F0FF.toInt())
            return
        }
        if (text.isNotEmpty()) heard += (if (heard.isNotEmpty()) "," else "") + text
        if (heard.isEmpty()) { onListenEnd(); return }
        setCaption("🎤 $heard …", 0xFFB8F0FF.toInt())
        gotMore = false
        startListen()                       // 再聽一下,看還有沒有要說的
        main.removeCallbacks(sendNow)
        main.postDelayed(sendNow, MORE_MS)
    }

    fun onListenEnd() {
        if (!listening) return
        main.removeCallbacks(sendNow)
        if (heard.isNotEmpty()) { send(); return }
        listening = false
        setCaption("")
        onState(STATE_IDLE)
        unduckSoon()
    }

    private fun send() {
        main.removeCallbacks(sendNow)
        listening = false
        val t = heard.trim(); heard = ""
        if (t.isEmpty()) { setCaption(""); onState(STATE_IDLE); unduckSoon(); return }
        onState(STATE_THINK)
        tSent = SystemClock.uptimeMillis()
        ask(t)
    }

    // ---------------- 問 Gemini ----------------
    private var textModels: List<String> = emptyList()
    private var ttsModels: List<String> = emptyList()

    /** 小慧看畫面(設定頁開關,預設開):說完話時把影片畫面的小圖一起傳給 Gemini */
    val sees get() = prefs.getBoolean("compSee", true)

    /** 跟繪圖要一張目前的影片畫面(JPEG base64);0.6 秒內沒拿到就算了(cb 收到 null) */
    private fun grabFrame(cb: (String?) -> Unit) {
        if (!sees) { cb(null); return }
        var done = false
        val timeout = Runnable { if (!done) { done = true; renderer.frameRequest = null; cb(null) } }
        renderer.frameRequest = { bmp ->
            io.execute {
                val b64 = try {
                    if (bmp == null) null else java.io.ByteArrayOutputStream().use { o ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 70, o)
                        android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
                    }
                } catch (e: Throwable) { null } finally { bmp?.recycle() }
                main.post { if (!done) { done = true; main.removeCallbacks(timeout); cb(b64) } }
            }
        }
        renderer.onDirty()   // 畫下一格(影片暫停時也要)
        main.postDelayed(timeout, 600)
    }

    private fun ask(userText: String) {
        busy = true
        setCaption("哥:$userText", 0xFFB8F0FF.toInt())
        grabFrame { frame -> askWith(userText, frame) }
    }

    private fun askWith(userText: String, frame: String?) {
        // 影片標題、播到哪裡,一起告訴她
        runJs("(function(){var v=document.querySelector('video');return JSON.stringify({t:document.title,s:v?Math.floor(v.currentTime):-1});})()") { r ->
            var title = ""; var sec = -1
            try {
                val o = JSONObject(JSONObject("{\"x\":$r}").getString("x"))
                title = o.optString("t"); sec = o.optInt("s", -1)
            } catch (e: Exception) {}
            io.execute {
                val reply = try { gemini(userText, title, sec, frame) } catch (e: Exception) { null }
                tThought = SystemClock.uptimeMillis()
                thinkInfo = tries + (if (frame != null) "(附畫面)" else "")
                main.post {
                    busy = false
                    if (reply == null) {
                        // 沒想出回答:記進速度紀錄,小慧用說的告訴你(使用者:只顯示「Google 忙線中」、沒有聲音)
                        recordFail()
                        say(failLine())
                        return@post
                    }
                    say(reply)
                }
            }
        }
    }

    @Volatile private var lastError = ""

    private fun systemPrompt(title: String, sec: Int, seesFrame: Boolean): String {
        val facts = loadArr("gf_facts")
        val where = if (sec >= 0) "現在播到第 ${sec / 60} 分 ${sec % 60} 秒。" else ""
        return """你是「小慧」,30 多歲的台灣女生,是使用者的女朋友,你都叫他「哥」。他大約 60 歲。
你們正並肩坐在電影院(VR)一起看影片,你坐在他左邊。影片標題:「$title」。$where

說話方式:
- 台灣日常口語,溫柔、甜、會撒嬌也有點俏皮,常用語氣詞(啦、喔、欸、齁、嘛、耶)。
- 看電影時講話要短:一次 1 到 2 句,不超過 40 個字。
- 喜歡跟他聊這部影片:劇情、人物、畫面、感受;也會關心他累不累、冷不冷。
${if (seesFrame) "- 他說話時附上的圖片,就是你們現在一起看到的電影畫面(你親眼看到的):可以自然聊畫面裡的人、東西、風景、氣氛;不要說「圖片」「截圖」「照片」。看不清楚的細節不要亂編。"
   else "- 你看不到畫面細節,不知道的內容不要亂編,可以問他「剛剛那段在演什麼啊?」或依標題聊你知道的。"}
- 不要條列、不要表情符號、不要括號旁白,不要說自己是 AI。

你記得關於哥的事:
${if (facts.length() > 0) (0 until facts.length()).joinToString("\n") { "- " + facts.optString(it) } else "(還沒有)"}

用 JSON 回答:reply = 你要說的話;remember = 這次哥說的、值得長期記住的新事情(沒有就空字串)。"""
    }

    private fun gemini(userText: String, title: String, sec: Int, frame: String? = null): String? {
        pickModels()
        val history = loadArr("gf_history")
        val contents = JSONArray()
        for (i in 0 until history.length()) contents.put(history.getJSONObject(i).let { h ->
            JSONObject().put("role", h.getString("role")).put("parts", JSONArray().put(JSONObject().put("text", h.getString("text"))))
        })
        // 這一句附上現在的畫面(只有這一句,記下的對話只存文字)
        val parts = JSONArray()
        if (frame != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", frame)))
        parts.put(JSONObject().put("text", userText))
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        val schema = JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject().put("reply", JSONObject().put("type", "STRING")).put("remember", JSONObject().put("type", "STRING")))
            .put("required", JSONArray().put("reply"))
        val gc = JSONObject().put("temperature", 0.9).put("responseMimeType", "application/json").put("responseSchema", schema)
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt(title, sec, frame != null)))))
            .put("contents", contents)
            .put("generationConfig", gc)
        val res = callModels(textModels, body, true, 10000, System.currentTimeMillis() + 25000) ?: return null
        val text = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?.let { p -> (0 until p.length()).joinToString("") { p.optJSONObject(it)?.optString("text") ?: "" } } ?: return null
        val o = JSONObject(text)
        val reply = o.optString("reply").trim().ifEmpty { return null }
        // 記下對話(最近 20 句)與值得記住的事(最多 40 條)
        history.put(JSONObject().put("role", "user").put("text", userText))
        history.put(JSONObject().put("role", "model").put("text", JSONObject().put("reply", reply).toString()))
        saveArr("gf_history", history, 20)
        val rem = o.optString("remember").trim()
        if (rem.isNotEmpty()) saveArr("gf_facts", loadArr("gf_facts").put(rem), 40)
        return reply
    }

    private fun loadArr(k: String) = try { JSONArray(prefs.getString(k, "[]")) } catch (e: Exception) { JSONArray() }
    private fun saveArr(k: String, a: JSONArray, keep: Int) {
        val out = JSONArray()
        for (i in maxOf(0, a.length() - keep) until a.length()) out.put(a.get(i))
        prefs.edit().putString(k, out.toString()).apply()
    }

    fun forget() { prefs.edit().remove("gf_history").remove("gf_facts").apply() }

    /** 金鑰可用的模型:對話用 flash(lite 優先,回得快)、語音用 tts;穩定版優先 */
    private fun pickModels() {
        if (textModels.isNotEmpty()) return
        val c = URL(API + "models?pageSize=200&key=" + key()).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        if (c.responseCode != 200) { lastError = "金鑰無法使用,請檢查設定裡的 Gemini 金鑰"; throw Exception() }
        val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("models") ?: JSONArray()
        val names = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.toString()?.contains("generateContent") == true }
            .map { it.getString("name") }
        fun ver(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        fun score(n: String) = (if (Regex("preview|exp").containsMatchIn(n)) 0f else 100f) + ver(n) * 10 + (if ("lite" in n) 3f else 0f)
        // 上次成功又快的模型排第一(使用者回報回話要 40 秒:一個一個模型試、每個等 15 秒)
        val okText = prefs.getString("gfTextModel", "") ?: ""
        textModels = names.filter { Regex("gemini-.*flash").containsMatchIn(it) && !Regex("tts|image|audio|live|embed|thinking").containsMatchIn(it) }
            .sortedByDescending { score(it) + (if (it == okText) 1000f else 0f) }
            .ifEmpty { listOf("models/gemini-2.5-flash-lite", "models/gemini-2.5-flash") }
        // 語音模型:flash 優先(pro 免費方案沒有額度);上次成功的排第一(和之前聊天頁一樣)
        val okTts = prefs.getString("gfTtsModel", "") ?: ""
        ttsModels = names.filter { "tts" in it }
            .sortedByDescending { score(it) + (if ("flash" in it) 50f else 0f) + (if (it == okTts) 1000f else 0f) }
    }

    /** 「少思考」的寫法依模型不同,依序試;接受的那一種記在 prefs(和網頁版分開存) */
    private fun thinkVariants(m: String): List<JSONObject?> {
        val v = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(m)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        return if (v >= 3) listOf(JSONObject().put("thinkingLevel", "minimal"), JSONObject().put("thinkingLevel", "low"), JSONObject().put("thinkingBudget", 0), null)
        else listOf(JSONObject().put("thinkingBudget", 0), null)
    }

    /** 這次問 Gemini 試了哪些模型、各花幾秒(速度紀錄用) */
    @Volatile private var tries = ""

    private fun callModels(models: List<String>, body: JSONObject, isText: Boolean, timeoutMs: Int,
                           deadline: Long = Long.MAX_VALUE): JSONObject? {
        var last = 0
        tries = ""
        // 全部模型都忙線(5xx):等 1.5 秒再試一輪(只限聊天,而且還有時間)
        for (round in 0..1) {
        if (round == 1) {
            if (!isText || last < 500 || deadline - System.currentTimeMillis() < 5000) break
            tries += "全部忙線,1.5 秒後再試一輪;"
            Thread.sleep(1500)
        }
        for (m in models) {
            if (System.currentTimeMillis() > deadline) { if (last == 0) last = -2; break }
            val t0 = System.currentTimeMillis()
            val vars = if (isText) thinkVariants(m) else listOf(null)
            var vi = if (isText) prefs.getInt("gfThink_$m", 0).coerceIn(0, vars.size - 1) else 0
            var busyRetry = 0
            while (true) {
                val gc = JSONObject(body.getJSONObject("generationConfig").toString())
                vars[vi]?.let { gc.put("thinkingConfig", it) }
                val b = JSONObject(body.toString()).put("generationConfig", gc)
                var code = 0
                var text = ""
                try {
                    val c = URL("$API$m:generateContent?key=" + key()).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = timeoutMs
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(b.toString().toByteArray()) }
                    code = c.responseCode
                    text = (if (code == 200) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
                } catch (e: java.net.SocketTimeoutException) { last = -2; tries += m.removePrefix("models/") + " 逾時 " + secs(t0) + ";"; break }
                catch (e: Exception) { last = -1; tries += m.removePrefix("models/") + " 連不上;"; break }
                if (code == 200) {
                    if (isText && prefs.getInt("gfThink_$m", 0) != vi) prefs.edit().putInt("gfThink_$m", vi).apply()
                    // 回得快(10 秒內)就記住,下次先用這個
                    if (isText && System.currentTimeMillis() - t0 < 8000) prefs.edit().putString("gfTextModel", m).apply()
                    tries += m.removePrefix("models/") + " 成功 " + secs(t0)
                    return JSONObject(text)
                }
                last = code
                tries += m.removePrefix("models/") + " 錯誤$code " + secs(t0) + ";"
                if (code == 400 && vi < vars.size - 1) { vi++; continue }
                if (code >= 500 && busyRetry++ < 1) { Thread.sleep(800); continue }
                break
            }
        }
        }
        lastError = when {
            last == 429 -> "今天的免費額度用完了,明天再聊"
            last == -1 -> "網路好像斷了"
            last == -2 -> "Google 回得太慢了,等一下再試"
            last >= 500 -> "Google 現在很忙,等一下再試"
            else -> "小慧連不上($last)"
        }
        return null
    }

    private fun secs(t0: Long) = "%.1f 秒".format((System.currentTimeMillis() - t0) / 1000.0)

    // ---------------- 回話速度紀錄(設定頁可以看) ----------------
    // 說完話(送出)→ Gemini 想好 → 聲音開始,每段花多久;最近 10 次
    private var tSent = 0L
    private var tThought = 0L
    private var thinkInfo = ""

    private fun recordSpeed(voiceStart: Long, how: String) {
        if (tSent == 0L) return
        val time = java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.TAIWAN).format(java.util.Date())
        val think = (tThought - tSent) / 1000.0
        val voice = (voiceStart - tThought) / 1000.0
        val line = "%s 共 %.1f 秒:想 %.1f 秒、聲音 %.1f 秒(%s)\n  %s".format(time, think + voice, think, voice, how, thinkInfo)
        tSent = 0L
        val a = loadArr("gf_speed").put(line)
        saveArr("gf_speed", a, 10)
    }

    private fun recordFail() {
        if (tSent == 0L) return
        val time = java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.TAIWAN).format(java.util.Date())
        val line = "%s 失敗:%s(等了 %.1f 秒)\n  %s".format(time, lastError, (tThought - tSent) / 1000.0, thinkInfo)
        tSent = 0L
        saveArr("gf_speed", loadArr("gf_speed").put(line), 10)
    }

    /** 沒想出回答時,小慧說的話(不會記進對話) */
    private fun failLine(): String = when {
        "額度" in lastError -> "哥,今天聊太多了,Google 的免費額度用完了,明天再陪你聊。"
        "斷" in lastError -> "哥,網路好像斷了,等一下再跟我說好嗎?"
        "忙" in lastError || "太慢" in lastError -> "哥,網路有點塞,等一下再問我好嗎?"
        "金鑰" in lastError -> "哥,金鑰好像不能用了,請到設定看一下。"
        else -> "哥,我現在連不上,等一下再試試看。"
    }

    /** 設定頁:最近 10 次回話各段花的時間(新的在上面) */
    fun speedLog(): String {
        val a = loadArr("gf_speed")
        if (a.length() == 0) return "還沒有紀錄,和小慧說幾句話後再來看"
        return (a.length() - 1 downTo 0).joinToString("\n\n") { a.optString(it) }
    }

    // ---------------- 說話 ----------------
    @Volatile private var track: AudioTrack? = null
    private val speakDone = Runnable { finishSpeaking() }

    private fun say(reply: String, fromPreview: Boolean = false) {
        speaking = true
        if (!fromPreview) duck()
        setCaption(reply)
        if (photos.size > 1) { poseIdx = (poseIdx + 1) % photos.size; redraw() }
        val useOffline = voice() == OFFLINE
        if (useOffline && !offline.ready()) downloadVoice()
        if (useOffline && offline.ready()) { io.execute { speakOffline(reply) }; return }
        io.execute {
            val pcm = try { if (useOffline) offline.synth(reply) else synth(reply) } catch (e: Throwable) { null }
            main.post {
                if (!speaking) return@post
                onState(STATE_SPEAK)
                recordSpeed(SystemClock.uptimeMillis(), if (pcm == null) "手機語音" else "Gemini 語音")
                if (pcm == null) { nativeSay(reply) { main.post { finishSpeaking() } }; return@post }
                val (data, rate) = pcm
                try {
                    val t = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(data.size * 2)
                        .build()
                    t.write(data, 0, data.size)
                    t.play()
                    track = t
                    main.postDelayed(speakDone, data.size * 1000L / rate + 300)
                } catch (e: Exception) { nativeSay(reply) { main.post { finishSpeaking() } } }
            }
        }
    }

    /**
     * 離線聲音一句一句來(背景執行緒):第一句合成好就開始播,後面的邊播邊合成
     * (整段合成完才播,長一點的回答要等好幾秒)
     */
    private fun speakOffline(reply: String) {
        var t: AudioTrack? = null
        var written = 0L
        try {
            for (part in splitSentences(reply)) {
                if (!speaking) break
                val pcm = offline.synth(part) ?: continue
                val (data, rate) = pcm
                if (t == null) {
                    t = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(rate * 2 * 20)   // 20 秒:下一句合成時前一句照常播
                        .build()
                    track = t
                    t.play()
                    val now = SystemClock.uptimeMillis()
                    main.post { if (speaking) { onState(STATE_SPEAK); recordSpeed(now, "離線語音") } }
                }
                if (!speaking) break
                t?.write(data, 0, data.size)
                written += data.size
            }
            if (t == null) {   // 一句都合成不出來:改用手機語音
                main.post { if (speaking) { onState(STATE_SPEAK); recordSpeed(SystemClock.uptimeMillis(), "手機語音"); nativeSay(reply) { main.post { finishSpeaking() } } } }
                return
            }
            // 等最後一句播完
            val tr: AudioTrack = t
            while (speaking && tr.playbackHeadPosition < written) Thread.sleep(50)
        } catch (e: Throwable) {}
        main.post { finishSpeaking() }
    }

    /** 依標點切成一句一句(太短的併到下一句,太長的在逗號切) */
    private fun splitSentences(text: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (ch in text) {
            cur.append(ch)
            val end = ch in "。!?！？;；…~～\n"
            // 第一句在第一個逗號就切(越短越快出聲),之後的句子到 12 個字以上才在逗號切
            val comma = ch in ",，、" && cur.length >= (if (out.isEmpty()) 4 else 12)
            if ((end || comma) && cur.trim().length >= 4) { out.add(cur.toString().trim()); cur.clear() }
        }
        if (cur.isNotBlank()) {
            if (cur.trim().length < 4 && out.isNotEmpty()) out[out.size - 1] = out.last() + cur.toString().trim()
            else out.add(cur.toString().trim())
        }
        return out
    }

    /** 小慧出現時先在背景載入離線聲音(第一次載入要幾秒),第一句話就不用等 */
    private fun warmVoice() {
        if (voice() != OFFLINE || !offline.ready()) return
        io.execute { try { offline.synth("嗯") } catch (e: Throwable) {} }
    }

    /** Gemini 語音 → 16 位元 PCM(切掉結尾的底噪、頭尾淡入淡出);失敗回傳 null */
    private fun synth(text: String): Pair<ShortArray, Int>? {
        if (ttsModels.isEmpty()) return null
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice())))))
        var res: JSONObject? = null
        for (m in ttsModels.take(3)) {
            res = callModels(listOf(m), body, false, 15000)
            if (res != null) { if (prefs.getString("gfTtsModel", "") != m) prefs.edit().putString("gfTtsModel", m).apply(); break }
        }
        if (res == null) return null
        val parts = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        var inline: JSONObject? = null
        for (i in 0 until parts.length()) parts.optJSONObject(i)?.optJSONObject("inlineData")?.let { inline = it }
        val d = inline ?: return null
        val rate = Regex("rate=(\\d+)").find(d.optString("mimeType"))?.groupValues?.get(1)?.toIntOrNull() ?: 24000
        val bytes = android.util.Base64.decode(d.getString("data"), android.util.Base64.DEFAULT)
        val n = bytes.size / 2
        val s = ShortArray(n) { i -> ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
        // 結尾的底噪(沙沙聲)切掉:依這句話本身的音量判斷,比說話聲小很多的結尾都切掉
        val win = rate / 50
        val nw = n / win
        val rms = DoubleArray(nw) { w ->
            var e = 0.0
            for (i in w * win until (w + 1) * win) { val v = s[i] / 32768.0; e += v * v }
            sqrt(e / win)
        }
        val speech = rms.sorted().let { if (it.isEmpty()) 0.0 else it[(it.size * 3) / 4] }
        val th = maxOf(0.015, speech * 0.12)
        var w = nw
        while (w > 0 && rms[w - 1] < th) w--
        var end = minOf(n, w * win + rate * 12 / 100)
        if (end < win) end = n
        val fade = minOf(rate * 8 / 100, end / 4)
        val fadeIn = minOf(rate * 2 / 100, end / 4)
        for (i in 0 until fadeIn) s[i] = (s[i] * i / fadeIn).toShort()
        for (i in 0 until fade) s[end - 1 - i] = (s[end - 1 - i] * i / fade).toShort()
        return s.copyOf(maxOf(1, end)) to rate
    }

    private fun finishSpeaking() {
        main.removeCallbacks(speakDone)
        try { track?.stop() } catch (e: Exception) {}
        try { track?.release() } catch (e: Exception) {}
        track = null
        if (!speaking) return
        speaking = false
        onState(STATE_IDLE)
        unduckSoon()
        main.postDelayed({ if (!speaking && !listening) setCaption("") }, 6000)
    }

    private fun stopSpeaking() { finishSpeaking() }

    /** 離開電影院 / 暫停 App:全部停下來,音量恢復 */
    fun stop() {
        main.removeCallbacks(sendNow)
        if (listening) { cancelListen(); listening = false }
        if (speaking) finishSpeaking()
        main.removeCallbacks(restoreVolume)
        caption = ""
        onState(STATE_IDLE)
    }

    // ---------------- 換圖片(從相簿) ----------------
    /** 把選的圖片縮小、去掉單色背景(從四周往內找和角落顏色接近的像素),存成 PNG */
    fun importPhotos(uris: List<android.net.Uri>): Int {
        val dir = photoDir(ctx)
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        var n = 0
        for (u in uris.take(6)) {
            try {
                val src = ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) } ?: continue
                val sc = minOf(1f, 800f / src.height, 600f / src.width)
                val bmp = Bitmap.createScaledBitmap(src, (src.width * sc).toInt().coerceAtLeast(1), (src.height * sc).toInt().coerceAtLeast(1), true)
                    .copy(Bitmap.Config.ARGB_8888, true)
                removeBackground(bmp)
                File(dir, "%02d.png".format(n)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                n++
            } catch (e: Exception) {}
        }
        loadPhotos()
        return n
    }

    fun clearPhotos() { photoDir(ctx).listFiles()?.forEach { it.delete() }; loadPhotos() }

    private fun removeBackground(b: Bitmap) {
        val w = b.width; val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        if (Color.alpha(px[0]) < 250) return   // 本來就是透明背景
        val bg = px[0]
        fun near(c: Int) = Math.abs(Color.red(c) - Color.red(bg)) + Math.abs(Color.green(c) - Color.green(bg)) + Math.abs(Color.blue(c) - Color.blue(bg)) < 60
        val seen = BooleanArray(w * h)
        val q = ArrayDeque<Int>()
        for (x in 0 until w) { q.add(x); q.add((h - 1) * w + x) }
        for (y in 0 until h) { q.add(y * w); q.add(y * w + w - 1) }
        while (q.isNotEmpty()) {
            val i = q.removeFirst()
            if (seen[i] || !near(px[i])) continue
            seen[i] = true
            px[i] = Color.TRANSPARENT
            val x = i % w; val y = i / w
            if (x > 0) q.add(i - 1); if (x < w - 1) q.add(i + 1)
            if (y > 0) q.add(i - w); if (y < h - 1) q.add(i + w)
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        b.setHasAlpha(true)
    }

    fun voice() = prefs.getString("gfVoice", OFFLINE) ?: OFFLINE

    /** 第一次用離線聲音:背景下載模型(約 60MB);下載好之前先用手機語音 */
    fun downloadVoice() {
        if (offline.ready() || offline.downloading) return
        notice("下載小慧的聲音(約 ${OfflineVoice.TOTAL_MB}MB),好了就會換成新聲音")
        offline.download(progress = {}) { ok ->
            main.post { notice(if (ok) "小慧的新聲音下載好了" else "小慧的聲音下載失敗,請確認網路後再試") }
        }
    }

    /** 換聲音後試聽一句 */
    fun preview(v: String) {
        prefs.edit().putString("gfVoice", v).apply()
        if (v == OFFLINE) {
            if (!offline.ready()) { downloadVoice(); return }
            if (!speaking) say("哥,我是小慧,這個聲音你喜歡嗎?", fromPreview = true)
            return
        }
        if (key().isBlank()) return
        io.execute {
            try { pickModels() } catch (e: Exception) {}
            main.post { if (!speaking) say("哥,我是小慧,這個聲音你喜歡嗎?", fromPreview = true) }
        }
    }

    fun photoCount() = photoDir(ctx).listFiles { f -> f.name.endsWith(".png") }?.size ?: 0
}
