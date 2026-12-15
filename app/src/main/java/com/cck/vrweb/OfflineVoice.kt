package com.cck.vrweb

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 小慧的離線聲音:sherpa-onnx + Matcha 中文女聲(csukuangfj/matcha-icefall-zh-baker)+ vocos 聲碼器,約 130MB。
 * 使用者說 Gemini 語音太慢 → 改在手機上合成,不用網路(第一次要下載模型,之後都不用)。
 * 2.0.173 先用 MeloTTS(vits-melo-tts-zh_en):聲音自然但太慢(小米 9 第一句要 8~12 秒;
 * 官方在 Raspberry Pi 4 量的 RTF:Melo 2.5、Matcha 0.39)→ 2.0.178 換成 Matcha。
 * 模型放在 filesDir/tts/matcha;合成在呼叫者的背景執行緒(CinemaMate 的 io)。
 */
class OfflineVoice(private val ctx: Context) {
    companion object {
        private const val HF = "https://huggingface.co/csukuangfj/matcha-icefall-zh-baker/resolve/main/"
        /** 存檔名 → 下載網址(聲碼器只放在 sherpa-onnx 的 GitHub Releases) */
        private val FILES = listOf(
            "model-steps-3.onnx" to HF + "model-steps-3.onnx",
            "lexicon.txt" to HF + "lexicon.txt",
            "tokens.txt" to HF + "tokens.txt",
            "date.fst" to HF + "date.fst",
            "phone.fst" to HF + "phone.fst",
            "number.fst" to HF + "number.fst",
            "vocos-22khz-univ.onnx" to "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos-22khz-univ.onnx",
        )
        const val TOTAL_MB = 130
        private const val DONE = ".done"
    }

    private val dir = File(ctx.filesDir, "tts/matcha")

    init {
        // 舊版的 MeloTTS 模型(約 60MB)用不到了
        try { File(ctx.filesDir, "tts/melo").let { if (it.exists()) it.deleteRecursively() } } catch (e: Throwable) {}
    }
    private var tts: OfflineTts? = null
    @Volatile var downloading = false
        private set

    /** 模型已經下載好 */
    fun ready() = File(dir, DONE).exists()

    /**
     * 背景下載模型(已經在下載就不重複);progress = 已下載 MB,done(成功?) 在背景執行緒呼叫
     */
    fun download(progress: (Int) -> Unit, done: (Boolean) -> Unit) {
        if (ready()) { done(true); return }
        if (downloading) return
        downloading = true
        Thread {
            var ok = false
            try {
                dir.mkdirs()
                var got = 0L
                for ((name, url) in FILES) {
                    val f = File(dir, name)
                    if (f.exists() && f.length() > 0) { got += f.length(); continue }
                    val tmp = File(dir, "$name.part")
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000
                    c.readTimeout = 30000
                    c.instanceFollowRedirects = true
                    try {
                        if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode} $name")
                        c.inputStream.use { input ->
                            tmp.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var lastMb = -1
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    got += n
                                    val mb = (got / 1_048_576).toInt()
                                    if (mb != lastMb) { lastMb = mb; progress(mb) }
                                }
                            }
                        }
                    } finally { c.disconnect() }
                    if (!tmp.renameTo(f)) throw java.io.IOException("rename $name")
                }
                File(dir, DONE).writeText("ok")
                ok = true
            } catch (e: Throwable) {
                android.util.Log.e("OfflineVoice", "download failed", e)
            }
            downloading = false
            done(ok)
        }.start()
    }

    /** 合成一句話 → 16 位元 PCM 和取樣率;模型還沒好 / 失敗回傳 null(在背景執行緒呼叫) */
    @Synchronized
    fun synth(text: String, speed: Float = 1.0f): Pair<ShortArray, Int>? {
        if (!ready()) return null
        val t = tts ?: try {
            val d = dir.absolutePath
            OfflineTts(null, OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    matcha = OfflineTtsMatchaModelConfig(
                        acousticModel = "$d/model-steps-3.onnx", vocoder = "$d/vocos-22khz-univ.onnx",
                        lexicon = "$d/lexicon.txt", tokens = "$d/tokens.txt",
                    ),
                    numThreads = 4,
                ),
                ruleFsts = "$d/phone.fst,$d/date.fst,$d/number.fst",
                maxNumSentences = 1,
            )).also { tts = it }
        } catch (e: Throwable) {
            android.util.Log.e("OfflineVoice", "load failed", e)
            return null
        }
        return try {
            val a = t.generate(text, 0, speed)
            val f = a.samples
            if (f.isEmpty()) return null
            val s = ShortArray(f.size) { i -> (f[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
            // 頭尾淡入淡出,避免「啪」一聲
            val rate = a.sampleRate
            val fade = minOf(rate / 50, s.size / 4)
            for (i in 0 until fade) {
                s[i] = (s[i] * i / fade).toShort()
                s[s.size - 1 - i] = (s[s.size - 1 - i] * i / fade).toShort()
            }
            s to rate
        } catch (e: Throwable) {
            android.util.Log.e("OfflineVoice", "synth failed", e)
            null
        }
    }

    /** 刪掉模型(設定頁:重新下載 / 省空間) */
    @Synchronized
    fun delete() {
        try { tts?.release() } catch (e: Throwable) {}
        tts = null
        dir.deleteRecursively()
    }

    @Synchronized
    fun release() {
        try { tts?.release() } catch (e: Throwable) {}
        tts = null
    }
}
