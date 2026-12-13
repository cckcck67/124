package com.cck.vrweb

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 手勢測試(assets/handtest.html):用手機背面鏡頭 + MediaPipe 手部辨識,
 * 看鏡頭能不能透過 VR 盒子看到手、辨識速度、手機溫度,以及「捏一下點選」好不好用。
 * 網頁需要的:相機(App 先取得相機權限)、電池溫度、震動、轉橫式、複製結果。
 */
@SuppressLint("SetJavaScriptEnabled")
class HandTest(
    private val act: Activity,
    private val onClose: () -> Unit,
    private val onLandscape: (Boolean) -> Unit,
) {
    companion object {
        const val URL = WebPresentation.APP_ORIGIN + "/assets/handtest.html"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(act)).build()
    private var closed = false

    val web: WebView = WebView(act).apply {
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)
        }
        webChromeClient = object : WebChromeClient() {
            // 網頁要用鏡頭:只給相機(App 已經有相機權限)
            override fun onPermissionRequest(request: PermissionRequest) {
                handler.post {
                    if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                        request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    else request.deny()
                }
            }
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                android.util.Log.d("HandTest", "${m.message()} (${m.lineNumber()})")
                return true
            }
        }
        addJavascriptInterface(Bridge(), "Hand")
    }

    fun start() = web.loadUrl(URL)

    /** 返回鍵:網頁在盒子畫面時先回到結果頁;已經在結果頁就關閉 */
    fun back() {
        if (closed) return
        web.evaluateJavascript("window.handBack ? handBack() : false") { r -> if (r != "true") close() }
    }

    fun close() {
        if (closed) return
        closed = true
        onLandscape(false)
        // 先換成空白頁,鏡頭才會關掉
        web.loadUrl("about:blank")
        web.removeJavascriptInterface("Hand")
        handler.postDelayed({ web.destroy() }, 300)
        onClose()
    }

    inner class Bridge {
        /** 電池溫度(度)與手機的過熱狀態(0 = 正常 … 6 = 即將關機;Android 10 以前是 -1) */
        @JavascriptInterface
        fun temp(): String {
            val b = act.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val t = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -10) ?: -10) / 10.0
            val thermal = if (Build.VERSION.SDK_INT >= 29)
                (act.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else -1
            return "{\"battery\":$t,\"thermal\":$thermal}"
        }

        /**
         * 系統開放給 App 的鏡頭:方向、焦距、視角、能不能縮小到 1 倍以下(= 廣角)、組合鏡頭裡的實體鏡頭;
         * 另外試 0~9 號裡沒列出來的(有些手機把廣角藏起來,只給指定的 App 用)
         */
        @JavascriptInterface
        fun cameras(): String {
            val cm = act.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val sb = StringBuilder()
            fun describe(id: String, c: CameraCharacteristics): String {
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "背面"
                    CameraCharacteristics.LENS_FACING_FRONT -> "前面"
                    else -> "其他"
                }
                val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
                val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val fov = if (f != null && f > 0 && size != null)
                    "水平視角 ${Math.toDegrees(2 * atan(size.width / (2.0 * f))).roundToInt()} 度、" +
                    "對角 ${Math.toDegrees(2 * atan(hypot(size.width.toDouble(), size.height.toDouble()) / (2.0 * f))).roundToInt()} 度"
                else "視角不明"
                var s = "鏡頭 $id:$facing,焦距 ${f ?: "?"}mm,$fov"
                if (Build.VERSION.SDK_INT >= 30) {
                    c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                        s += ",縮放 ${it.lower}~${it.upper} 倍" + if (it.lower < 0.99f) "(可以用廣角)" else ""
                    }
                }
                return s
            }
            val listed = try { cm.cameraIdList.toList() } catch (e: Exception) { emptyList() }
            sb.append("系統列出的鏡頭:${listed.joinToString()}\n")
            for (id in listed) {
                try {
                    val c = cm.getCameraCharacteristics(id)
                    sb.append(describe(id, c)).append('\n')
                    if (Build.VERSION.SDK_INT >= 28) {
                        for (pid in c.physicalCameraIds) {
                            try { sb.append("  └ 實體").append(describe(pid, cm.getCameraCharacteristics(pid))).append('\n') }
                            catch (e: Exception) { sb.append("  └ 實體鏡頭 $pid:讀不到\n") }
                        }
                    }
                } catch (e: Exception) { sb.append("鏡頭 $id:讀不到(${e.message})\n") }
            }
            for (i in 0..9) {
                val id = i.toString()
                if (id in listed) continue
                // 先讀完再寫,讀不到的不留下半句
                try { val d = describe(id, cm.getCameraCharacteristics(id)); sb.append("沒列出但讀得到:").append(d).append('\n') }
                catch (e: Exception) {}
            }
            return sb.toString().trimEnd()
        }

        @JavascriptInterface
        fun vibrate(ms: Int) {
            try {
                @Suppress("DEPRECATION")
                val v = act.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(ms.coerceIn(1, 500).toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
            } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun landscape(on: Boolean) { handler.post { if (!closed) onLandscape(on) } }

        @JavascriptInterface
        fun copy(text: String) {
            handler.post {
                val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("手勢測試結果", text))
                android.widget.Toast.makeText(act, "已複製結果,可以貼到對話裡", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun close() { handler.post { this@HandTest.close() } }
    }
}
