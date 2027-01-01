package com.cck.vrweb

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

/**
 * 顯示在「看不見的虛擬螢幕」上的瀏覽器。
 * 它的畫面會被 VrRenderer 當成材質畫出來;觸控由 MainActivity 轉送進來。
 */
class WebPresentation(
    outer: Context, display: Display,
    private var screenW: Int, private var screenH: Int   // 網頁大小(像素);虛擬螢幕是正方形,網頁在左上角
) : Presentation(outer, display) {

    /** 改變網頁大小(直式 / 橫式):只重新排版,不會重新載入 */
    fun setPageSize(w: Int, h: Int) {
        val turned = w != screenW
        screenW = w
        screenH = h
        if (!::root.isInitialized) return
        for (i in 0 until root.childCount) root.getChildAt(i).layoutParams = pageParams()
        // 轉向後 WebView 可能留著原本的放大倍率,左右兩邊超出畫面:等重新排版後縮回整頁寬(最小倍率)
        if (turned) {
            handler.removeCallbacks(fitWidth)
            handler.postDelayed(fitWidth, 400)
            handler.postDelayed(fitWidth, 1200)   // 較慢的手機 / 網頁排版比較久
        }
    }

    private val fitWidth = Runnable { if (::webView.isInitialized && customView == null) webView.zoomBy(0.02f) }

    private fun pageParams() = FrameLayout.LayoutParams(screenW, screenH, android.view.Gravity.TOP or android.view.Gravity.START)

    companion object {
        const val APP_ORIGIN = "https://appassets.androidplatform.net"

        /** App 內建的空中遊覽頁面 */
        fun isFlight(url: String?) = url?.startsWith("$APP_ORIGIN/assets/flight.html") == true

        /**
         * YouTube 會把 App 內網頁的 VR 影片降級成平面 360p,所以 YouTube 用手機版 Chrome 的身分
         * (正常的手機版排版);VR 影片另外用上層的 VR 播放器(電腦版官方嵌入播放器)
         */
        fun isYouTube(url: String?): Boolean {
            val host = try { android.net.Uri.parse(url ?: return false).host ?: return false } catch (e: Exception) { return false }
            return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
        }

        private fun chromeMajor(base: String) = Regex("Chrome/(\\d+)").find(base)?.groupValues?.get(1) ?: "120"

        /** 手機版 Chrome 的識別字串;Chrome 版本沿用 WebView 本身的版本 */
        fun mobileChromeUserAgent(base: String) =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/${chromeMajor(base)}.0.0.0 Mobile Safari/537.36"

    }

    /** App 內建頁面(首頁、空中遊覽)要用的 Google 金鑰;由 MainActivity 提供 */
    var appKey: () -> String = { "" }
    /** 網頁影片進入 / 離開全螢幕 */
    var onFullscreen: (Boolean) -> Unit = {}
    /** 網址換了(含 YouTube 這類不重新載入的換頁) */
    var onUrlChanged: (String?) -> Unit = {}
    /** App 內建頁面的指令(網址 vrweb://指令),例如 vrweb://key = 設定金鑰 */
    var onAppCommand: (String) -> Unit = {}
    /** 網頁點了「用 DeoVR 開啟」(deovr://https://…json) */
    var onDeoVrLink: (String) -> Unit = {}
    /** Google 地圖回報的錯誤代碼(例如 BillingNotEnabledMapError),每種只通知一次 */
    var onMapError: (String) -> Unit = {}
    /** 網頁的繪製程序結束了;參數 = 最後的網址、是否是網頁自己當掉(false = 被系統關掉,多半是記憶體不足) */
    var onRendererGone: (String?, Boolean) -> Unit = { _, _ -> }
    @Volatile private var lastUrl: String? = null
    private val mapErrorsSeen = HashSet<String>()

    // 內建頁面用 https://appassets.androidplatform.net/assets/… 提供(金鑰可限定只給這個網址用)
    private val assetLoader by lazy {
        WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context)).build()
    }

    private var appUa = ""       // 一般網站:App 內網頁(拿掉 wv 標記)
    private var mobileUa = ""    // YouTube:手機版 Chrome

    /** 原本網頁的影片是否在全螢幕 */
    val isFullscreen get() = customView != null

    /**
     * 離開網頁影片的全螢幕:先請網頁自己離開(網頁和瀏覽器的全螢幕狀態才會一致,之後還能再全螢幕);
     * 網頁沒反應才直接收起全螢幕畫面
     */
    fun exitFullscreen() {
        if (customView == null || !::webView.isInitialized) return
        webView.evaluateJavascript("(function(){var d=document;if(d.fullscreenElement&&d.exitFullscreen)" +
                "{d.exitFullscreen();return 1;}if(d.webkitFullscreenElement&&d.webkitExitFullscreen)" +
                "{d.webkitExitFullscreen();return 1;}return 0;})()", null)
        val view = customView
        webView.postDelayed({
            if (customView != null && customView === view) {
                val cb = customCallback
                removeCustomView()
                cb?.onCustomViewHidden()
            }
        }, 600)
    }

    /** 不讓網頁自己用手機陀螺儀轉動 VR 影片視角(改由 App 依頭部方向控制) */
    private fun blockOrientation(w: WebView) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(w, BLOCK_ORIENTATION, YOUTUBE_ORIGINS)
            }
        } catch (e: Throwable) {}
    }

    /** 每個網頁和框架都放進找影片 / 轉交指令的小程式(影片在嵌入框架裡時,面板才控制得到) */
    private fun addVideoAgent() {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(webView, VIDEO_AGENT, setOf("*"))
        } catch (e: Throwable) {}
    }

    /** 依要前往的網址切換身分;有改變回傳 true(之後的載入才會套用) */
    private fun applyUa(url: String?): Boolean {
        val want = if (isYouTube(url)) mobileUa else appUa
        if (webView.settings.userAgentString == want) return false
        webView.settings.userAgentString = want
        return true
    }

    private var resumeSec = -1.0   // 重新載入後要跳回的播放位置(切換畫質用)
    private var resumePlay = true  // 跳回後是否繼續播(回到網頁時重新載入 = 停在那裡)

    /** 擋廣告(設定頁開關);改了之後下一個網頁開始生效 */
    @Volatile var adBlock = true
        set(on) {
            field = on
            if (::webView.isInitialized) applyAdScript()
        }
    @Volatile private var pageIsYouTube = false
    private var adScript: ScriptHandler? = null

    private fun applyAdScript() {
        try {
            if (adBlock && adScript == null &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                adScript = WebViewCompat.addDocumentStartJavaScript(webView, AdBlock.SCRIPT, setOf("*"))
            } else if (!adBlock) {
                adScript?.remove()
                adScript = null
            }
        } catch (e: Throwable) {}
    }

    private val emptyResponse get() =
        android.webkit.WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))

    /** 主畫面看得到的「跳過廣告」按鈕:用真的點擊按下(有些播放器不接受程式點擊) */
    fun tapSkipButton() {
        if (!adBlock || pageIsYouTube) return
        js(AdBlock.FIND_SKIP) { r ->
            try {
                if (r != null && r != "null") JSONArray(r).let { tap(it.optDouble(0).toFloat() * screenW, it.optDouble(1).toFloat() * screenH) }
            } catch (e: Exception) {}
        }
    }

    private lateinit var root: FrameLayout
    lateinit var webView: WebView
        private set
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingUrl: String? = null
    private val handler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 虛擬螢幕上的視窗不能搶輸入焦點,否則 App 上方網址列叫不出鍵盤
        window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }

        webView = WebView(context)
        // 網頁畫在虛擬螢幕上,系統可能以為它「看不見」而優先關掉;要求一律當成重要程序
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            // 雙指縮放(不顯示縮放按鈕)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            // 部分網站會擋 WebView 標記,移除後較像一般手機瀏覽器
            appUa = userAgentString.replace("; wv", "")
            mobileUa = mobileChromeUserAgent(userAgentString)
            // 字的大小固定 100%,不跟系統字型大小放大(放大會讓網頁排版擠在一起、字被切掉)
            textZoom = 100
            userAgentString = appUa
        }
        // YouTube:不讓網頁自己用手機陀螺儀轉動 VR 影片視角(改由 App 依頭部方向控制)
        blockOrientation(webView)
        applyAdScript()
        addVideoAgent()
        // 不在每次連線附上 App 名稱(X-Requested-With),網站較難認出是 App 內的網頁
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet())
            }
        } catch (e: Throwable) {}
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme ?: return true
                if (scheme == "vrweb") { onAppCommand(request.url.host ?: ""); return true }
                if (scheme == "deovr") { onDeoVrLink(request.url.toString()); return true }
                if (scheme != "http" && scheme != "https") return true  // 擋掉 intent:// 等跳 App 的連結
                // 擋廣告:點一下就跳到廣告網站的連結
                if (adBlock && !pageIsYouTube && AdBlock.isAd(request.url.host)) return true
                // 進出 YouTube 時換身分,用新身分重新載入
                if (request.isForMainFrame && applyUa(request.url.toString())) {
                    view.loadUrl(request.url.toString())
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                if (adBlock && !pageIsYouTube && !request.isForMainFrame && AdBlock.isAd(request.url.host)) return emptyResponse
                val r = assetLoader.shouldInterceptRequest(request.url) ?: return null
                // 模組程式(.mjs / .js)一定要標成 JavaScript,否則瀏覽器不會執行
                val path = request.url.path ?: ""
                if (path.endsWith(".mjs") || path.endsWith(".js")) r.mimeType = "text/javascript"
                return r
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                lastUrl = url
                pageIsYouTube = AdBlock.isYouTube(url?.let { android.net.Uri.parse(it).host })
                onUrlChanged(url)
            }

            // 網頁用掉太多記憶體被系統關掉時,回傳 true 讓 App 不要跟著閃退,改由 App 重建網頁
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onRendererGone(lastUrl, detail.didCrash())
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // 內建頁面:把金鑰交給網頁(只給 App 自己的頁面)
                if (url?.startsWith(APP_ORIGIN) == true) {
                    view.evaluateJavascript("window.vrSetKey&&vrSetKey(${JSONObject.quote(appKey())})", null)
                }
                // 有些網站禁止縮放,把限制拿掉,讓雙指可以放大縮小
                view.evaluateJavascript(ALLOW_ZOOM, null)
                // 切換畫質後重新載入:等影片出現,跳回原本的位置繼續播
                if (resumeSec >= 0) {
                    view.evaluateJavascript("(function(t,p){var n=0,h=setInterval(function(){n++;" +
                        "var v=document.querySelector('video');" +
                        "if(v&&v.readyState>0){if(t>1)v.currentTime=t;if(p&&v.play)v.play();clearInterval(h);}" +
                        "else if(n>40)clearInterval(h);},500);})($resumeSec,$resumePlay)", null)
                    resumeSec = -1.0
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            // Google 地圖把錯誤原因印在 console:抓出錯誤代碼交給 App 顯示
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                val code = Regex("([A-Za-z]+MapError)").find(m.message() ?: "")?.groupValues?.get(1)
                if (code != null && mapErrorsSeen.add(code)) onMapError(code)
                return false
            }
            // 網頁播放器按「全螢幕」時,Chromium 會交出一個播放器 View
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                removeCustomView()
                customView = view
                customCallback = callback
                root.addView(view, pageParams())
                onFullscreen(true)
            }
            override fun onHideCustomView() {
                removeCustomView()
                onFullscreen(false)
            }
        }

        root.addView(webView, pageParams())
        setContentView(root)

        pendingUrl?.let { applyUa(it); webView.loadUrl(it) }
        pendingUrl = null
    }

    private fun removeCustomView() {
        customView?.let { root.removeView(it) }
        customView = null
        customCallback = null
    }

    /** 載入網址,載入完成後跳到指定秒數繼續播放 */
    fun loadUrl(url: String, resumeAt: Double, play: Boolean = true) {
        resumeSec = resumeAt
        resumePlay = play
        loadUrl(url)
    }

    /**
     * 影片是否還蓋滿整頁(網站自己的播放器在全螢幕時把影片撐滿,
     * App 收起全螢幕後網站沒有還原版面 → VR 裡只看到攤平的影片,回不到網頁)
     */
    fun videoCoversPage(cb: (Boolean) -> Unit) {
        // 網站的 VR 播放器常把畫面畫在 canvas(或嵌入的播放器框架)上,不一定是 <video>:
        // 網頁還在全螢幕狀態,或有看得到的影片 / canvas / 框架幾乎蓋滿整頁 = 版面沒還原
        js("(function(){var d=document,W=window.innerWidth,H=window.innerHeight;if(!W||!H)return false;" +
            "if(d.fullscreenElement||d.webkitFullscreenElement)return true;" +
            "var l=d.querySelectorAll('video,canvas,iframe');for(var i=0;i<l.length;i++){" +
            "var r=l[i].getBoundingClientRect(),s=getComputedStyle(l[i]);" +
            "if(s.visibility==='hidden'||s.display==='none'||s.opacity==='0')continue;" +
            "if(r.left<=W*0.05&&r.top<=H*0.08&&r.right>=W*0.95&&r.bottom>=H*0.92)return true;}" +
            "return false;})()") { cb(it == "true") }
    }

    /** 請網站還原版面:再請網頁離開全螢幕,並送出真的 Esc 鍵(很多播放器按 Esc 會離開自己的全螢幕) */
    fun nudgeExitFullscreen() {
        if (!::webView.isInitialized) return
        webView.evaluateJavascript("(function(){var d=document;try{if(d.fullscreenElement&&d.exitFullscreen)d.exitFullscreen();" +
            "else if(d.webkitFullscreenElement&&d.webkitExitFullscreen)d.webkitExitFullscreen();}catch(e){}})()", null)
        val t = SystemClock.uptimeMillis()
        webView.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0))
        webView.dispatchKeyEvent(KeyEvent(t, t + 50, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
    }

    fun loadUrl(url: String) {
        if (::webView.isInitialized) { applyUa(url); webView.loadUrl(url) } else pendingUrl = url
    }

    fun reload() {
        if (::webView.isInitialized) webView.reload()
    }

    val currentTitle: String?
        get() = if (::webView.isInitialized) webView.title else null

    val currentUrl: String?
        get() = if (::webView.isInitialized) webView.url else null

    /** 返回鍵:先退出影片全螢幕,再回上一頁 */
    fun handleBack(): Boolean {
        if (customView != null) {
            val cb = customCallback
            removeCustomView()
            cb?.onCustomViewHidden()
            return true
        }
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    /** 直接轉送觸控事件(座標為虛擬螢幕像素) */
    fun dispatchTouch(ev: MotionEvent) {
        window?.decorView?.dispatchTouchEvent(ev)
    }

    /** 在 (x, y) 模擬點擊 count 次;count = 2 即雙擊(YouTube 等快轉 10 秒) */
    fun tap(x: Float, y: Float, count: Int = 1) {
        for (i in 0 until count) {
            handler.postDelayed({
                val down = SystemClock.uptimeMillis()
                send(down, down, MotionEvent.ACTION_DOWN, x, y)
                handler.postDelayed({
                    send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y)
                }, 40)
            }, i * 120L)
        }
    }

    private fun send(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        dispatchTouch(e)
        e.recycle()
    }

    // ---------------- 影片控制(直接操作網頁中的 <video>) ----------------

    class VideoStatus(val current: Double, val duration: Double, val paused: Boolean)

    private fun js(code: String, cb: ((String?) -> Unit)? = null) {
        if (!::webView.isInitialized) { cb?.invoke(null); return }
        webView.evaluateJavascript(code) { cb?.invoke(it) }
    }

    /** 回傳 null = 找不到影片 */
    fun videoStatus(cb: (VideoStatus?) -> Unit) {
        js("(function(){$FIND_VIDEO if(!v){$KID if(k)return [k.cur,k.dur,k.paused?1:0];return null;}" +
                "return [v.currentTime,isFinite(v.duration)?v.duration:0,v.paused?1:0];})()") { r ->
            val st = try {
                if (r == null || r == "null") null else JSONArray(r).let {
                    VideoStatus(it.optDouble(0, 0.0), it.optDouble(1, 0.0), it.optInt(2) == 1)
                }
            } catch (e: Exception) { null }
            cb(st)
        }
    }

    /** 快進/倒退秒數;找不到影片時改用左右側雙擊 */
    fun seekBy(sec: Int) {
        js("(function(){$FIND_VIDEO if(!v)return !!(window.__vrSend&&__vrSend('seekBy',$sec));" +
                "v.currentTime=Math.max(0,v.currentTime+($sec));return true;})()") { r ->
            if (r != "true") tap(screenW * (if (sec < 0) 0.2f else 0.8f), screenH * 0.5f, 2)
        }
    }

    fun seekTo(fraction: Float) {
        js("(function(){$FIND_VIDEO if(!v)return !!(window.__vrSend&&__vrSend('seekTo',$fraction));" +
                "if(!isFinite(v.duration))return false;v.currentTime=v.duration*$fraction;return true;})()")
    }

    /** 繼續播放(VR 置中倒數完) */
    fun play() {
        js("(function(){$FIND_VIDEO if(!v){if(window.__vrSend)__vrSend('play');return;}if(v.paused)v.play();})()")
    }

    /** 播放/暫停;找不到影片時點一下畫面中央 */
    fun togglePlay() {
        js("(function(){$FIND_VIDEO if(!v)return !!(window.__vrSend&&__vrSend('toggle'));" +
                "if(v.paused)v.play();else v.pause();return true;})()") { r ->
            if (r != "true") tap(screenW * 0.5f, screenH * 0.5f, 1)
        }
    }

    /** YouTube 的 360 / VR180 影片(網頁版只有單眼,可以控制看的方向) */
    /** 回傳投影格式(MESH = VR180、EQUIRECTANGULAR = 360 …);不是 VR 影片回傳空字串 */
    fun youtubeSpherical(cb: (String) -> Unit) {
        // 手機版頁面也要能判斷(可能沒有 setSphericalProperties),所以只看影片格式
        js("(function(){var mp=document.getElementById('movie_player');" +
            "var pr=(mp&&mp.getPlayerResponse&&mp.getPlayerResponse())||window.ytInitialPlayerResponse||{};" +
            "var fs=(pr.streamingData&&pr.streamingData.adaptiveFormats)||[],p='';" +
            "fs.forEach(function(f){if(!p&&f.projectionType&&f.projectionType!=='RECTANGULAR')p=f.projectionType;});" +
            "return p;})()") {
            cb(it?.trim('"')?.takeIf { s -> s != "null" } ?: "")
        }
    }

    /** 網頁上下捲動(VR 紅點碰到上下邊緣時) */
    fun scrollBy(dy: Int) {
        js("window.scrollBy(0,$dy)")
    }

    /**
     * VR 中影片快播完時先停在最後(不讓網頁自己跳走或接著播下一部),由 App 顯示「播完」選單。
     * on = false 時取消
     */
    fun endGuard(on: Boolean) {
        js("(function(on){window.__vrGuard=on;if(!on)return;" +
            "document.querySelectorAll('video').forEach(function(v){if(v.__vrG)return;v.__vrG=1;" +
            "v.addEventListener('timeupdate',function(){if(!window.__vrGuard)return;" +
            "if(isFinite(v.duration)&&v.duration>5&&!v.paused&&v.duration-v.currentTime<0.4)v.pause();});});})($on)")
    }

    /** 暫停網頁裡所有影片(回首頁時) */
    fun pauseAll() {
        js("document.querySelectorAll('video').forEach(function(v){v.pause();});" +
                "if(window.__vrSend)__vrSend('pause');")
    }

    /** 執行網頁裡的程式(空中遊覽的指令等),回傳結果字串 */
    fun run(code: String, cb: ((String?) -> Unit)? = null) = js(code, cb)

    /** 空中遊覽:轉頭控制 3D 地圖看的方向(度,向右為正、向上為正) */
    fun lookAt(right: Float, up: Float, tilt: Float = 0f) {
        js("window.vrLook&&vrLook($right,$up,$tilt)")
    }

    /**
     * 影片在網頁畫面中的位置 [x, y, 寬, 高](比例,y 向下);找不到回傳 null。
     * player = true 時取 YouTube 播放器整塊。
     */
    fun videoRect(player: Boolean, cb: (FloatArray?) -> Unit) {
        js("(function(pl){var e=null;" +
                "if(pl){e=document.getElementById('movie_player')||document.querySelector('.html5-video-player');}" +
                "if(!e){$FIND_VIDEO e=v;}" +
                "if(!e)return null;var r=e.getBoundingClientRect(),W=window.innerWidth,H=window.innerHeight;" +
                "if(!W||!H||r.width<20||r.height<20)return null;" +
                "var x=r.left,y=r.top,w=r.width,h=r.height;" +
                // <video> 內的實際畫面(扣掉上下或左右黑邊)
                "if(e.tagName==='VIDEO'&&e.videoWidth&&e.videoHeight){var a=e.videoWidth/e.videoHeight;" +
                "if(a>w/h){var nh=w/a;y+=(h-nh)/2;h=nh;}else{var nw=h*a;x+=(w-nw)/2;w=nw;}}" +
                "return [x/W,y/H,w/W,h/H];})($player)") { r ->
            val rect = try {
                if (r == null || r == "null") null else JSONArray(r).let { a ->
                    FloatArray(4) { a.optDouble(it, 0.0).toFloat() }
                }
            } catch (e: Exception) { null }
            cb(rect)
        }
    }

    /** 影片原始寬高(像素);找不到影片回傳 null */
    fun videoSize(cb: (Int, Int) -> Unit) {
        js("(function(){$FIND_VIDEO if(!v||!v.videoWidth)return null;return [v.videoWidth,v.videoHeight];})()") { r ->
            try {
                if (r != null && r != "null") {
                    val a = JSONArray(r)
                    cb(a.optInt(0), a.optInt(1))
                }
            } catch (e: Exception) {}
        }
    }

    /** 播放速度(1 = 正常) */
    fun setSpeed(rate: Float) {
        js("(function(){$FIND_VIDEO if(v)v.playbackRate=$rate;else if(window.__vrSend)__vrSend('speed',$rate);})()")
    }

    /** 網頁目前往下捲了多少(CSS 像素) */
    fun scrollTop(cb: (Float) -> Unit) {
        js("(window.scrollY||document.documentElement.scrollTop||0)") { r ->
            cb(r?.toFloatOrNull() ?: 0f)
        }
    }

    // ---------------- 網頁文字輸入框 ----------------

    /** (x, y) 是否點在文字輸入框上;是的話回呼 (目前內容, 提示文字, 是否密碼) */
    fun inputAt(x: Float, y: Float, cb: (String, String, Boolean) -> Unit) {
        js("(function(x,y){var d=window.devicePixelRatio||1,vv=window.visualViewport,s=vv?vv.scale:1;" +
                "var cx=(vv?vv.offsetLeft:0)+x/(d*s),cy=(vv?vv.offsetTop:0)+y/(d*s);" +
                "var e=document.elementFromPoint(cx,cy);" +
                "while(e&&e.shadowRoot){var i=e.shadowRoot.elementFromPoint(cx,cy);if(!i||i===e)break;e=i;}" +
                "if(!e)return null;var t=e.tagName,ty=(e.type||'').toLowerCase();" +
                "var ok=t==='TEXTAREA'||e.isContentEditable||" +
                "(t==='INPUT'&&/^(text|search|email|url|tel|number|password|)$/.test(ty));" +
                "if(!ok)return null;window.__vrInput=e;" +
                "return {v:(e.isContentEditable?e.textContent:e.value)||'',p:e.placeholder||e.getAttribute('aria-label')||'',pw:ty==='password'};" +
                "})($x,$y)") { r ->
            if (r == null || r == "null") return@js
            try {
                val o = JSONObject(r)
                cb(o.optString("v"), o.optString("p"), o.optBoolean("pw"))
            } catch (e: Exception) {}
        }
    }

    /** 把文字填進剛才點到的輸入框;submit = 同時按 Enter 送出 */
    fun setInputText(text: String, submit: Boolean) {
        js("(function(s,sub){var e=window.__vrInput;if(!e)return;e.focus();" +
                "if(e.isContentEditable){e.textContent=s;}else{" +
                "var pr=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;" +
                "Object.getOwnPropertyDescriptor(pr,'value').set.call(e,s);}" +
                "e.dispatchEvent(new Event('input',{bubbles:true}));" +
                "e.dispatchEvent(new Event('change',{bubbles:true}));" +
                "if(!sub)return;var o={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true};" +
                "var free=e.dispatchEvent(new KeyboardEvent('keydown',o));" +
                "e.dispatchEvent(new KeyboardEvent('keypress',o));e.dispatchEvent(new KeyboardEvent('keyup',o));" +
                "if(free&&e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}" +
                "})(${JSONObject.quote(text)},$submit)")
    }

    fun release() {
        handler.removeCallbacks(fitWidth)
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
    }
}

// 找出頁面上最主要的影片:正在播放的優先,其次面積最大的
private const val FIND_VIDEO_MAIN =
    "var v=null,best=-1;[].forEach.call(document.querySelectorAll('video'),function(x){" +
    "var a=x.offsetWidth*x.offsetHeight+(x.paused?0:1e9);if(x.readyState>0&&a>best){best=a;v=x;}});"
// 也找藏在影子元件(shadow DOM)裡的影片(VIDEO_AGENT 提供 __vrFind)
private const val FIND_VIDEO = FIND_VIDEO_MAIN + "if(!v&&window.__vrFind)v=__vrFind();"
// 主網頁沒有影片時:影片在嵌入框架(iframe)裡,交給框架裡的 VIDEO_AGENT(k = 框架回報的狀態)
private const val KID = "var k=window.__vrKid&&__vrKid();"

/**
 * 每個網頁和框架(iframe)一開始就放進去:
 * - __vrFind():找影片(含影子元件 shadow DOM;找不到一般 <video> 時每 5 秒才掃一次影子元件,不拖慢網頁)
 * - 框架裡:有影片就每秒把「目前秒數、長度、是否暫停、大小」回報給最外層網頁;收到最外層的指令就照做,做完馬上回報
 * - 最外層:記住回報的框架(播放中的優先,其次最大的),__vrKid() = 最近 3 秒內的回報,__vrSend(指令, 參數) = 交給那個框架
 * 原因:有些網站的播放器放在別的網域的框架裡,App 的 evaluateJavascript 只跑在最外層,找不到影片
 * (使用者回報:面板沒有進度條、快進 10 秒沒用)
 */
const val VIDEO_AGENT = """(function(){
if(window.__vrAgent)return;window.__vrAgent=1;
var shadowAt=0,shadowV=null;
function deep(root,out){var e=root.querySelectorAll('*');for(var i=0;i<e.length;i++){var r=e[i].shadowRoot;
  if(r){var l=r.querySelectorAll('video');for(var j=0;j<l.length;j++)out.push(l[j]);deep(r,out);}}return out;}
function pick(list){var v=null,best=-1;for(var i=0;i<list.length;i++){var x=list[i];
  var a=x.offsetWidth*x.offsetHeight+(x.paused?0:1e9);if(x.readyState>0&&a>best){best=a;v=x;}}return v;}
window.__vrFind=function(){var v=pick(document.querySelectorAll('video'));if(v)return v;
  var now=Date.now();if(now-shadowAt>5000){shadowAt=now;shadowV=document.body?pick(deep(document,[])):null;}
  return shadowV&&shadowV.isConnected?shadowV:null;};
var top=window.top;
if(window!==top){
  var report=function(){var v=__vrFind();if(!v)return;try{top.postMessage({__vr:'st',cur:v.currentTime,
    dur:isFinite(v.duration)?v.duration:0,paused:v.paused,area:v.offsetWidth*v.offsetHeight},'*');}catch(e){}};
  setInterval(report,1000);
  window.addEventListener('message',function(e){var d=e.data;if(!d||d.__vr!=='cmd')return;var v=__vrFind();if(!v)return;
    try{if(d.op==='toggle'){if(v.paused)v.play();else v.pause();}
    else if(d.op==='play'){if(v.paused)v.play();}
    else if(d.op==='pause'){v.pause();}
    else if(d.op==='seekBy'){v.currentTime=Math.max(0,v.currentTime+d.arg);}
    else if(d.op==='seekTo'){if(isFinite(v.duration))v.currentTime=v.duration*d.arg;}
    else if(d.op==='speed'){v.playbackRate=d.arg;}}catch(x){}
    setTimeout(report,100);});
}else{
  window.addEventListener('message',function(e){var d=e.data;if(!d||d.__vr!=='st'||!e.source)return;
    var k=window.__vrKids,now=Date.now(),sc=(d.area||0)+(d.paused?0:1e9);
    if(!k||now-k.t>2500||k.src===e.source||sc>=k.sc)
      window.__vrKids={src:e.source,cur:d.cur,dur:d.dur,paused:d.paused,sc:sc,t:now};});
  window.__vrKid=function(){var k=window.__vrKids;return k&&Date.now()-k.t<3000?k:null;};
  window.__vrSend=function(op,arg){var k=window.__vrKid();if(!k)return false;
    try{k.src.postMessage({__vr:'cmd',op:op,arg:arg},'*');}catch(e){return false;}
    if(op==='toggle')k.paused=!k.paused;else if(op==='pause')k.paused=true;else if(op==='play')k.paused=false;
    return true;};
}
})();"""

private val YOUTUBE_ORIGINS = setOf("https://youtube.com", "https://*.youtube.com", "https://www.youtube-nocookie.com")

// 擋掉網頁的陀螺儀事件(在網頁自己的程式之前先攔下)
private const val BLOCK_ORIENTATION =
    "['deviceorientation','deviceorientationabsolute','devicemotion'].forEach(function(t){" +
    "window.addEventListener(t,function(e){e.stopImmediatePropagation();},true);});"

// 拿掉網頁「禁止縮放」的設定(user-scalable=no、maximum-scale=1)
private const val ALLOW_ZOOM =
    "(function(){var m=document.querySelector('meta[name=viewport]');if(!m)return;" +
    "var c=m.getAttribute('content')||'';" +
    "c=c.replace(/user-scalable\\s*=\\s*(no|0)/i,'user-scalable=yes')" +
    ".replace(/maximum-scale\\s*=\\s*[0-9.]+/i,'maximum-scale=5')" +
    ".replace(/minimum-scale\\s*=\\s*[0-9.]+/i,'minimum-scale=0.25');" +   // 內容比畫面寬時可以縮小看全部
    "m.setAttribute('content',c);})()"
