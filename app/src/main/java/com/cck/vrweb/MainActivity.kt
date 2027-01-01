package com.cck.vrweb

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.GestureDetector
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity(), SensorEventListener {

    companion object {
        // 畫質:網頁長邊的像素(網頁 16:9,直式時長邊在上下)。DPI 跟著解析度等比例調整,
        // 網頁排版都和 1280x720@240 相同。虛擬螢幕是長邊 x 長邊的正方形,轉向時只改網頁大小
        val QUALITY_W = intArrayOf(1280, 1920, 2560, 3840)
        val QUALITY_DPI = intArrayOf(240, 360, 480, 720)
        val QUALITY_NAMES = arrayOf("720p", "1080p", "1440p", "4K")
        const val QUALITY_4K = 3
        const val QUALITY_DEFAULT = 2
        const val ECO_SCALE = 0.67f        // 省力模式:VR 繪圖解析度(長寬各乘這個)
        const val WEB_ZOOM_MIN = 0.6f      // VR 網頁縮放範圍(1 = 整頁剛好塞滿單眼畫面)
        const val WEB_ZOOM_MAX = 3f
        const val WEB_ZOOM_DEFAULT = 0.8f  // 塞滿時左右兩邊落在鏡片邊緣,看不清楚也點不到

        /** 讀存好的畫質;2.0.210 以前沒有 720p(prefs quality 的 0 = 1080p),要往後移一格 */
        fun loadQuality(p: SharedPreferences): Int {
            val q = if (p.contains("quality2")) p.getInt("quality2", QUALITY_DEFAULT) else p.getInt("quality", QUALITY_DEFAULT - 1) + 1
            return q.coerceIn(0, QUALITY_NAMES.size - 1)
        }

        /** VR 網頁放大時左右最多能移多少;縮小(整頁都看得到)時不用移 */
        fun maxPan(zoom: Float) = (0.5f - 0.5f / zoom).coerceAtLeast(0f)

        /** App 內建首頁 */
        /** 網頁瀏覽的起始頁、空中遊覽(App 內建頁面) */
        const val WEB_START = WebPresentation.APP_ORIGIN + "/assets/start.html"
        const val FLIGHT_URL = WebPresentation.APP_ORIGIN + "/assets/flight.html"

        // 目前的功能畫面
        const val SCREEN_HOME = 0
        const val SCREEN_WEB = 1
        const val SCREEN_FLIGHT = 2
        const val SCREEN_VIDEO = 3

        const val REQ_PICK_VIDEO = 11
        const val REQ_PICK_COMP = 12
        const val REQ_YOUTUBE = 12
        const val WEB_YAW_RANGE = 0.9f     // VR 網頁紅點:左右轉頭約 ±26 度走完整個寬
        const val WEB_PITCH_RANGE = 0.6f   //             上下約 ±17 度走完整個高(低頭 50 度才會叫出面板)
        const val WEB_BAR_HOLD_MS = 1500L  // VR 網頁:網頁在最上面時紅點停在上緣多久叫出工具列
        const val BT_HID_HOST = 4          // BluetoothProfile.HID_HOST(系統隱藏的常數):藍牙鍵盤、拍照遙控器這類
        const val LENS_MIN = -0.6f         // 鏡片校正範圍(再小畫面角落會摺回來)
        const val LENS_MAX = 1.5f
        const val MAX_ADJ = 300            // 最多記住幾部影片的調整
        const val PICK_SHOW_MS = 2500L     // VR 檢測「左右間距比較」:每個選項顯示多久
        const val PICK_ROUNDS = 5          //             比幾輪(每輪差距減半)
        const val PICK_FIRST_STEP = 0.032f //             第一輪的差距(佔單眼寬度;五輪最多可移約 ±0.06)
        const val WEB_ZOOM_EDGE = 0.03f    //             左右邊緣拍兩下縮放:紅點要貼到最邊(頭轉過頭紅點停在 0.02 / 0.98)
        const val WEB_ZOOM_MAX_Y = 0.8f    //             最下面 20% 不縮放(全螢幕等按鈕在右下角)
        const val WEB_EDGE = 0.05f         //             紅點貼到最邊緣這一小段才捲動 / 縮放
        val KNOCK_LEVELS = floatArrayOf(2.5f, 4f, 6f)        // 拍盒子靈敏度:高 / 中 / 低(加速度門檻 m/s²)
        val KNOCK_NAMES = arrayOf("高(輕拍就有反應)", "中", "低(要拍用力一點)")

        const val SENSOR_PERIOD_US = 10_000   // 頭部感應器約每秒 100 次,在背景執行緒處理
        const val REMOTE_TAP_MS = 400L        // 藍牙遙控器:只有一種訊號時,連按兩下的間隔
        const val REMOTE_FF_MS = 500L         //           大顆按住:每 0.5 秒快轉 10 秒

        // 低頭控制面板(單位:弧度,以水平線為準)
        // 叫出面板的角度(弧度,相對於正前方)
        const val SIT_OPEN = 0.611f      // 坐姿:低頭約 35 度打開(原本 50 度,使用者要靠中間一點)
        const val SIT_OPEN_YT = 0.785f   // 坐姿(空中遊覽):約 45 度(會低頭看地面,不要誤開)
        const val LIE_OPEN = 0.471f      // 躺平:抬頭約 27 度打開(使用者:20 度太低)
        const val LIE_OPEN_YT = 0.489f   // 躺平(空中遊覽):抬頭約 28 度打開
        const val OPEN_MIN = 0.314f      // 往面板方向置中過:扣掉已經移過去的角度,最少約 18 度
        const val CLOSE_RATIO = 0.7f     // 回到打開角度的 7 成以內就關閉
        const val MENU_Y_RANGE = 0.44f   // 面板一端到另一端 = 頭轉約 25 度
        const val OPEN_GRACE_MS = 500L   // 面板剛打開的這段時間不觸發任何按鈕
        const val MENU_YAW_RANGE = 1.35f // 面板左端到右端 = 轉頭約 77 度
        const val CURSOR_TAU = 0.06f     // 游標平滑的時間常數(秒),越大越穩、越慢
        const val RECENTER_DELAY_MS = 3000L  // 按「置中」後倒數 3 秒,給時間抬頭看正前方
        const val ENTER_DELAY_MS = 5000L     // 進入 VR 後倒數 5 秒置中,給時間把手機放進盒子
        const val DWELL_MS = 1200L       // 看著按鈕多久觸發
        const val DWELL_BAR_MS = 1500L   // 看著進度條同一點多久跳轉
        const val REPEAT_MS = 500L       // 音量鍵持續看著時的重複間隔
        const val FWD_REPEAT_MS = 800L   // 快進鍵持續看著時的重複間隔

        const val TICK_MS = 400L         // 定時檢查網頁捲動 / 影片位置
        const val RECT_SLOW_MS = 2000L   // 影片位置穩定後多久查一次
        const val UPDATE_CHECK_MS = 30 * 60 * 1000L
        const val PULL_SHOW_PX = 120f    // 網頁在最上面時再往下拉多少就叫出網址列
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var audio: AudioManager
    private lateinit var sensorManager: SensorManager
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: VrRenderer
    private lateinit var topBar: LinearLayout
    private lateinit var barButton: Button      // 網址列收起時右上角的「≡」,按一下叫出網址列
    private var barScrollY = 0f                 // 叫出網址列時網頁捲到哪裡(再往下捲才收起)
    private lateinit var urlInput: EditText
    private lateinit var gesture: GestureDetector

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: WebPresentation? = null
    private var displaySurface: Surface? = null
    private var quality = QUALITY_DEFAULT   // QUALITY_* 的索引,預設 1440p
    private var srcW = QUALITY_W[QUALITY_DEFAULT]          // 虛擬螢幕(正方形)
    private var srcH = QUALITY_W[QUALITY_DEFAULT]
    private var pageW = QUALITY_W[QUALITY_DEFAULT]         // 網頁大小(橫式 16:9 或直式 9:16)
    private var pageH = QUALITY_W[QUALITY_DEFAULT] * 9 / 16

    private var screen = SCREEN_HOME         // 目前的功能畫面
    private var pendingUrl: String? = null   // 網頁元件還沒建立時要載入的網址
    private val videoServer by lazy { LocalVideoServer(applicationContext) }
    @Volatile private var vrMode = false

    // 頭部感應器在背景執行緒處理,算好的結果交給主執行緒更新面板
    private var sensorThread: HandlerThread? = null
    @Volatile private var sensorAz = 0f
    @Volatile private var sensorDown = 0f
    @Volatile private var sensorRoll = 0f   // 歪頭(弧度):右耳靠右肩為正
    @Volatile private var menuStepPosted = false
    private var lastCursorAt = 0L
    private val headBuf = arrayOf(FloatArray(9), FloatArray(9))   // 兩份輪流用,避免每次產生新陣列
    private var headIdx = 0
    private var ticking = false
    private var lastScrollY = 0f
    private var barShown = true         // 網址列:網頁捲到最上面後再往下拉才出現,往下捲就收起

    // 頭部方向
    private val rot = FloatArray(9)
    @Volatile private var reverseLandscape = false
    // 參考方向(右、上、前):VR180 的影片方向,以及判斷「低頭」的基準。
    // 進入 VR 時 = 水平面、目前面向;置中後 = 當時頭的完整方向(可躺著看)
    private val refR = FloatArray(3)
    private val refU = FloatArray(3)
    private val refF = FloatArray(3)
    @Volatile private var needLevelRef = true
    // 進 VR(或換坐姿 / 躺平)後第一次置中 = 自然的正前方;之後再置中時記下新的正前方往下移了多少(弧度)
    @Volatile private var needBase = true
    private val baseU = FloatArray(3)
    @Volatile private var centerDown = 0f
    @Volatile private var recenter = false
    @Volatile private var recenterAt = 0L
    @Volatile private var lastAz = 0f

    // 控制面板
    private val menu = VrMenu()
    private var menuOpen = false
    private var menuOpenedAt = 0L
    private var menuAz = 0f           // 面板打開時的面向 = 面板正中間
    private var hoverStart = 0L
    private var hoverAnchorX = 0f
    private var dwellDone = false
    private var lastPanelDraw = 0L
    private var lastStatusPoll = 0L

    // 2D 模式點擊偵測(用來判斷是否點到網頁文字框)
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var downScrollY = 0f
    private var inputDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("vr", MODE_PRIVATE)
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        // 已移除的立體照功能留下的深度模型(約 27MB),刪掉釋放空間
        java.io.File(filesDir, "depth.onnx").delete()
        java.io.File(filesDir, "diag.txt").delete()   // 已移除的診斷紀錄
        installCrashLog()

        quality = loadQuality(prefs)
        srcW = QUALITY_W[quality]
        srcH = QUALITY_W[quality]
        renderer = VrRenderer(srcW, srcH) { st -> handler.post { attachSurface(st) } }
        updatePageSize()
        renderer.useMipmap = quality >= QUALITY_4K
        renderer.distortion = prefs.getFloat("k", 0.15f)
        renderer.distortion2 = prefs.getFloat("k2", 0f)
        VrMenu.lying = prefs.getBoolean("lying", false)

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            // 有變化才重畫:新影片畫面、轉頭(球面模式)、面板更新時才排重畫,靜止時不耗電
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        glView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> glView.post { updateRenderScale() } }
        renderer.onDirty = { redraw() }
        renderer.onDepth = { d -> handler.post { if (!d.isNaN()) autoIpdTarget = d } }
        setMode(prefs.getInt("mode", VrRenderer.MODE_2D).coerceIn(0, VrMenu.MODE_NAMES.size - 1))

        buildUi()
        setupGestures()
        hideSystemBars()
        goHome()

    }

    /** 排一次重畫(畫面元件建立前呼叫會略過;任何執行緒都可以呼叫) */
    private fun redraw() {
        if (::glView.isInitialized) glView.requestRender()
    }

    /** 背景檢查有沒有新版本(VR 模式中不打擾;回到 App 時最多每 30 分鐘檢查一次) */
    private var lastUpdateCheck = 0L

    private fun checkUpdateSoon() {
        val now = SystemClock.uptimeMillis()
        if (lastUpdateCheck != 0L && now - lastUpdateCheck < UPDATE_CHECK_MS) return
        lastUpdateCheck = now
        handler.postDelayed({
            if (!vrMode && !isFinishing) Updater(this) { hideSystemBars() }.check()
        }, 3000)
    }

    // ---------------- 介面 ----------------

    private lateinit var starButton: Button
    private var ytVrVideo = false                    // 目前網頁是 YouTube 的 360 / VR180 影片
    private lateinit var titleLabel: TextView
    private lateinit var overlayHost: FrameLayout      // 首頁 / 設定 / 我的影片(蓋在網頁上方)

    private fun buildUi() {
        urlInput = EditText(this).apply {
            setSingleLine()
            hint = "網址 / 關鍵字(yt 開頭 = 搜尋 YouTube)"
            // 深色底、白字(原本白底白字,打的字看不到)
            background = HudFrameDrawable(resources.displayMetrics.density, 7f, padH = 12f, padV = 9f)
            setTextColor(Hud.TEXT)
            setHintTextColor(Hud.SUB)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, _, _ -> go(); true }
            setOnClickListener { showKeyboard() }
            setOnFocusChangeListener { _, has -> if (has) showKeyboard() }
        }
        starButton = iconButton("star", desc = "書籤") { showBookmarks() }
        titleLabel = TextView(this).apply {
            setTextColor(Hud.TEXT)
            setShadowLayer(8f, 0f, 0f, Hud.LINE)
            textSize = 18f
            setSingleLine()
            gravity = Gravity.CENTER
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = HudBarDrawable(resources.displayMetrics.density)
            setPadding(dp(4), dp(2), dp(4), dp(4))
            addView(iconButton("back", desc = "返回") { navBack() })
            addView(iconButton("home", desc = "首頁") { goHome() })
            addView(urlInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(titleLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(starButton)
            addView(iconButton("vr", desc = "VR") { setVr(true) })
        }
        // 叫出網址列:原本用文字「≡」,改成和其他按鈕一樣的線條圖示(介面健檢 C2)
        barButton = Button(this).apply {
            contentDescription = "網址列"
            foreground = HudIconDrawable("menu", dp(28))
            foregroundGravity = Gravity.CENTER
            background = HudFrameDrawable(resources.displayMetrics.density, 7f, padH = 0f, padV = 0f)
            alpha = 0.7f
            setOnClickListener { showBar() }
        }
        overlayHost = FrameLayout(this)

        // 網址列疊在畫面上,出現/隱藏時網頁大小不變
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(glView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(topBar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(barButton, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP or Gravity.END).apply {
                // 往中間讓出一格:網頁右上角常有「X」(關閉)按鈕,不要擋住
                topMargin = dp(10); rightMargin = dp(72)
            })
            addView(overlayHost, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
    }

    // ---------------- 首頁 / 設定 / 我的影片 ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showOverlay(v: View?) {
        overlayHost.removeAllViews()
        v?.isClickable = true   // 擋住觸控,不會點到下面的網頁
        if (v != null) overlayHost.addView(v, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlayHost.visibility = if (v != null) View.VISIBLE else View.GONE
    }

    /** 上方標題列:左邊返回(首頁時是 App 名稱和英文小標),中間裝飾線,右邊可放一顆按鈕 */
    private fun header(title: String, back: Boolean, right: View?, sub: String? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(4))
            if (back) addView(iconButton("back", "返回") { goHome() })
            // 標題欄佔剩下的寬度(直式手機也不會把右邊按鈕擠出畫面)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(10), 0)
                addView(TextView(context).apply {
                    text = title
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(0xFFD6F2FF.toInt())
                    textSize = if (back) 22f else 30f
                    letterSpacing = if (back) 0.05f else 0.15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setShadowLayer(dp(10).toFloat(), 0f, 0f, Hud.LINE)
                })
                if (sub != null) addView(TextView(context).apply {
                    text = sub
                    setSingleLine()
                    setTextColor(Hud.TAG)
                    textSize = 10f
                    letterSpacing = 0.2f
                    typeface = android.graphics.Typeface.MONOSPACE
                })
                addView(HudLineView(context), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (right != null) addView(right)
        }

    /** 首頁的大卡片 */
    private fun tile(title: String, sub: String, icon: String, tag: String, enabled: Boolean, onClick: () -> Unit) =
        HudTile(this, title, sub, icon, tag, enabled).apply { setOnClickListener { onClick() } }

    /** 整頁的科幻背景 */
    private fun hudPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = HudScreenDrawable(resources.displayMetrics.density)
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }

    /** 首頁:功能選單,右上角是設定 */
    private fun buildHome(): View {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tiles = listOf(
            tile("網頁瀏覽", "YouTube・各種網站", "globe", "", true) { goWeb() },
            tile("空中遊覽", "3D 地圖飛行・街景散步", "balloon", "", true) { goFlight() },
            tile("我的影片", "手機裡的 3D / 360 影片", "video", "", true) { showMyVideos() },
        )
        // 上排兩張、下排一張整排寬(「繼續觀看」使用者說多餘,2026-12-23 拿掉;接著播做在「我的影片」裡)
        for (cards in listOf(tiles.take(2), tiles.drop(2))) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (t in cards) row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(6), dp(6), dp(6), dp(6))
            })
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        return hudPage().apply {
            addView(header("VR 網頁播放器", false, iconButton("wrench", "設定") { showSettings() }))
            addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(dp(14), 0, dp(14), 0)
            })
            // 最下面:左邊藍牙遙控器有沒有連上,右邊版本(介面健檢 B2:英文裝飾字改成有用的中文)
            addView(FrameLayout(context).apply {
                setPadding(dp(24), dp(2), dp(24), dp(12))
                addView(TextView(context).apply {
                    homeRemoteLabel = this
                    textSize = Hud.SP_SUB
                    updateRemoteLabel()
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START))
                addView(TextView(context).apply {
                    text = "版本 " + versionName()
                    setTextColor(Hud.SUB)
                    textSize = Hud.SP_SUB
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END))
            })
        }
    }

    // ---------------- 首頁:藍牙遙控器連線狀態 ----------------
    private var homeRemoteLabel: TextView? = null

    /**
     * 現在有沒有連著的藍牙遙控器。
     * Android 11 以下直接問系統「藍牙輸入裝置(HID)」有沒有連線:只看輸入裝置的名稱會把手機本身的裝置
     * 誤認成遙控器(使用者:遙控器還沒開就顯示已連線)。Android 12 以上問這個要跳權限,
     * 改看有沒有會送小顆按鍵(Enter)的外接裝置
     */
    @android.annotation.SuppressLint("WrongConstant", "MissingPermission")
    private fun remoteConnected(): Boolean = try {
        val bt = (getSystemService(BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
        if (Build.VERSION.SDK_INT <= 30 && bt != null) {
            bt.isEnabled && bt.getProfileConnectionState(BT_HID_HOST) == android.bluetooth.BluetoothProfile.STATE_CONNECTED
        } else android.view.InputDevice.getDeviceIds().any { id ->
            val d = android.view.InputDevice.getDevice(id)
            d != null && isRemoteDevice(d) && d.hasKeys(remoteSmall())[0]
        }
    } catch (e: Exception) { false }

    /** 首頁顯示時每 2 秒更新一次連線狀態 */
    private val remoteTicker = object : Runnable {
        override fun run() {
            if (homeRemoteLabel?.isAttachedToWindow == true) updateRemoteLabel()
            handler.postDelayed(this, 2000)
        }
    }

    private fun updateRemoteLabel() {
        val tv = homeRemoteLabel ?: return
        val on = remoteConnected()
        tv.text = android.text.SpannableString("●  遙控器:" + if (on) "已連線" else "未連線").apply {
            setSpan(android.text.style.ForegroundColorSpan(if (on) Hud.GREEN else Hud.DIM), 0, 1, 0)
        }
        tv.setTextColor(if (on) Hud.TEXT else Hud.SUB)
    }

    // ---------------- 我的影片:記住看到哪裡 ----------------

    /** 播放中每 5 秒記一次(prefs vpos:檔案位置 → [秒數, 長度]),我的影片清單點了就從這裡接著播 */
    private fun saveVideoPos(pos: Double, dur: Double) {
        val u = curLocal?.first ?: return
        try {
            val m = org.json.JSONObject(prefs.getString("vpos", "{}") ?: "{}")
            m.put(u, org.json.JSONArray().put(pos).put(dur))
            prefs.edit().putString("vpos", m.toString()).apply()
        } catch (e: Exception) {}
    }

    private var curLocal: Pair<String, String>? = null   // 正在播的本機影片(檔案位置, 名稱)

    private fun settingRow(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = Hud.SP_BODY
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(Hud.TEXT)
        background = HudFrameDrawable(resources.displayMetrics.density, 10f, padH = 20f, padV = 14f)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    /** 設定頁的一列(上下留空隙) */
    private fun LinearLayout.addRow(v: View) = addView(v, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(5), 0, dp(5)) })

    /** 設定頁(以後的設定都放這裡) */
    // ---------------- VR 中的螢幕亮度 ----------------
    // 長時間高亮度看傷眼睛、手機也熱(使用者要求)。prefs vrBright:-1 = 跟手機設定,1~100 = 固定(百分比)
    private fun vrBrightnessText(): String {
        val v = prefs.getInt("vrBright", -1)
        return if (v < 0) "跟手機設定" else "固定 $v%"
    }

    /** 進出 VR 時套用 / 恢復(只影響這個 App 的畫面,不改手機的系統設定) */
    private fun applyVrBrightness(preview: Int? = null) {
        val v = preview ?: if (vrMode) prefs.getInt("vrBright", -1) else -1
        val lp = window.attributes
        lp.screenBrightness = if (v < 0) android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else v.coerceIn(1, 100) / 100f
        window.attributes = lp
    }

    /** 拖動時螢幕跟著變亮變暗,看著舒服就好 */
    private fun chooseVrBrightness() {
        val cur = prefs.getInt("vrBright", -1)
        var v = if (cur < 0) 30 else cur
        val tv = TextView(this).apply { textSize = 17f; setTextColor(Hud.TEXT) }
        fun label() { tv.text = "VR 中的亮度:$v%(拖動時螢幕會跟著變,看著舒服就好)" }
        label()
        val sb = android.widget.SeekBar(this).apply {
            max = 99; progress = v - 1
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    v = p + 1; label(); applyVrBrightness(v)
                }
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
            })
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
            addView(tv)
            addView(sb)
        }
        applyVrBrightness(v)
        val dlg = AlertDialog.Builder(this)
            .setTitle("VR 中的亮度")
            .setView(box)
            .setPositiveButton("用這個亮度") { _, _ -> prefs.edit().putInt("vrBright", v).apply() }
            .setNeutralButton("跟手機設定") { _, _ -> prefs.edit().putInt("vrBright", -1).apply() }
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnDismissListener { applyVrBrightness(); hideSystemBars(); showSettings() }
        dlg.show()
    }

    /** 設定頁目前展開的分類(一次只開一類;-1 = 全部收起) */
    private var settingsOpen = -1
    private var settingsScroll: ScrollView? = null
    private var settingsFocus = false     // 剛點開一個分類:捲到那個分類

    /**
     * 設定頁:分類,點一下展開 / 收起(使用者說欄位太多,要把相關的放在一起)。
     * 子項目縮排在分類下面;改了設定後重畫,同一類保持展開
     */
    private fun showSettings() {
        // 重畫時保持原本捲到的位置(使用者:點開分類後跳回最上面)
        val keepY = settingsScroll?.takeIf { it.isAttachedToWindow }?.scrollY ?: 0
        var openHeader: View? = null
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        /**
         * 一列設定(介面健檢 E1):第一行 名稱(大)+ 目前的值(亮色;開 / 關用綠點 / 灰點),第二行灰色說明。
         * 仍然是一顆按鈕(整列點一下)
         */
        fun child(name: String, value: String?, desc: String?, onClick: () -> Unit) {
            val sb = android.text.SpannableStringBuilder(name)
            if (value != null) {
                sb.append("    ")
                val st = sb.length
                val v = when (value) { "開" -> "● 開"; "關" -> "○ 關"; else -> value }
                sb.append(v)
                val col = when (value) { "開" -> Hud.GREEN; "關" -> Hud.DIM; else -> Hud.BRIGHT }
                sb.setSpan(android.text.style.ForegroundColorSpan(col), st, sb.length, 0)
                sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, sb.length, 0)
            }
            if (!desc.isNullOrEmpty()) {
                sb.append("\n")
                val st = sb.length
                sb.append(desc)
                sb.setSpan(android.text.style.ForegroundColorSpan(Hud.SUB), st, sb.length, 0)
                sb.setSpan(android.text.style.AbsoluteSizeSpan(Hud.SP_SUB.toInt(), true), st, sb.length, 0)
            }
            list.addView(settingRow("", onClick).apply { text = sb; textSize = Hud.SP_BODY },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(dp(28), dp(3), 0, dp(3)) })
        }
        var idx = 0
        fun section(title: String, summary: String, rows: () -> Unit) {
            val i = idx++
            val open = settingsOpen == i
            val headText = android.text.SpannableStringBuilder((if (open) "▾ " else "▸ ") + title).apply {
                append("\n")
                val st = length
                append(summary)
                setSpan(android.text.style.ForegroundColorSpan(Hud.SUB), st, length, 0)
                setSpan(android.text.style.AbsoluteSizeSpan(Hud.SP_SUB.toInt(), true), st, length, 0)
            }
            val head = settingRow("") {
                settingsOpen = if (open) -1 else i
                settingsFocus = !open
                showSettings()
            }.apply { setTextColor(Hud.BRIGHT); text = headText; textSize = Hud.SP_TITLE }
            list.addRow(head)
            if (open) openHeader = head
            if (open) rows()
        }

        section("VR 與畫面", "畫質、省力模式、VR 檢測、依影片自動調整") {
            child("畫質", QUALITY_NAMES[quality], "越高越清楚,但越耗電、越燙") { chooseQuality() }
            child("省力模式", if (prefs.getBoolean("eco", false)) "開" else "關",
                "VR 畫面會跳、不順時打開:畫面稍微模糊,手機比較不吃力") {
                prefs.edit().putBoolean("eco", !prefs.getBoolean("eco", false)).apply()
                updateRenderScale()
                showSettings()
            }
            child("VR 檢測", if (prefs.getBoolean("calibrated", false)) "已完成" else "尚未檢測",
                "左右間距、鏡片、空隙、畫面大小;點一下重新檢測") { startCalibration() }
            child("依影片自動調整", if (prefs.getBoolean("autoAdjust", true)) "開" else "關",
                "2D 畫面大小、左右3D 深度、VR180 左右對齊") {
                prefs.edit().putBoolean("autoAdjust", !prefs.getBoolean("autoAdjust", true)).apply()
                showSettings()
            }
            child("每部影片記住調整", if (perVideoOn()) "開" else "關",
                "模式、左右間距、VR視野、畫面大小、鏡片校正;關掉後調整會套用到全部影片") {
                prefs.edit().putBoolean("perVideo", !perVideoOn()).apply()
                showSettings()
            }
            if (adjAll.length() > 0) child("清除記住的調整", "${adjAll.length()} 部", "全部影片回到預設") {
                val dlg = AlertDialog.Builder(this@MainActivity)
                    .setTitle("清除 ${adjAll.length()} 部影片記住的調整?")
                    .setPositiveButton("清除") { _, _ ->
                        for (k in adjAll.keys().asSequence().toList()) adjAll.remove(k)
                        prefs.edit().remove("vadj").apply()
                        showSettings()
                    }
                    .setNegativeButton("取消", null)
                    .create()
                dlg.setOnDismissListener { hideSystemBars() }
                dlg.show()
            }
        }
        section("操作方式", "拍盒子兩下") {
            child("拍盒子兩下的靈敏度", KNOCK_NAMES[prefs.getInt("knock", 1).coerceIn(0, 2)], "VR 中拍兩下 = 點選") {
                val dlg = AlertDialog.Builder(this@MainActivity)
                    .setTitle("拍盒子兩下(VR 中代替點選)")
                    .setSingleChoiceItems(KNOCK_NAMES, prefs.getInt("knock", 1).coerceIn(0, 2)) { d, k ->
                        prefs.edit().putInt("knock", k).apply()
                        knockThreshold = KNOCK_LEVELS[k]
                        d.dismiss()
                        showSettings()
                    }
                    .create()
                dlg.setOnDismissListener { hideSystemBars() }
                dlg.show()
            }
        }
        section("網頁與影片", "擋廣告、DeoVR 影片畫質") {
            child("擋廣告", if (prefs.getBoolean("adBlock", true)) "開" else "關",
                "小窗廣告、彈出視窗、自動按「跳過廣告」") {
                val on = !prefs.getBoolean("adBlock", true)
                prefs.edit().putBoolean("adBlock", on).apply()
                presentation?.adBlock = on
                toast(if (on) "擋廣告已開啟,重新整理網頁後生效" else "擋廣告已關閉,重新整理網頁後生效")
                showSettings()
            }
            child("DeoVR 影片畫質", if (prefs.getInt("deovrMaxH", 1080) <= 1080) "1080p" else "最高",
                if (prefs.getInt("deovrMaxH", 1080) <= 1080) "建議,不燙不頓" else "手機解得動的最大") {
                prefs.edit().putInt("deovrMaxH", if (prefs.getInt("deovrMaxH", 1080) <= 1080) 4096 else 1080).apply()
                showSettings()
            }
        }
        section("空中遊覽", "Google 金鑰:" + if (prefs.getString("mapsKey", "").isNullOrBlank()) "未設定" else "已設定") {
            child("Google 金鑰", if (prefs.getString("mapsKey", "").isNullOrBlank()) "未設定" else "已設定", "空中遊覽的 3D 地圖、街景要用") { askMapsKey() }
            child("Google 金鑰教學", null, "申請、帳單與用量上限") { showKeyHelp() }
        }
        section("電影院陪看(小慧)", (if (companion.enabled) "開" else "關") + ",聲音、位置、看畫面、Gemini 金鑰") {
            child("小慧", if (companion.enabled) "開" else "關", "開關、換照片") { showCompanionSettings() }
            child("聲音", CinemaMate.voiceLabel(companion.voice()), "點一下選擇、試聽") { chooseCompanionVoice() }
            child("大小和位置", null, "拉近、放大、高低") { adjustCompanion() }
            child("看畫面", if (companion.sees) "開" else "關", "說話時把影片畫面給她看,比較聊得起來") {
                prefs.edit().putBoolean("compSee", !companion.sees).apply()
                showSettings()
            }
            child("Gemini 金鑰", if (prefs.getString("geminiKey", "").isNullOrBlank()) "未設定" else "已設定", "小慧聊天要用") { askGeminiKey() }
            child("回話速度紀錄", null, "哪一段比較慢") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("小慧回話速度(最近 10 次)")
                    .setMessage(companion.speedLog())
                    .setPositiveButton("好", null)
                    .create().apply { setOnDismissListener { hideSystemBars() } }.show()
            }
        }
        val crashes = if (crashFile.exists()) crashFile.readText().split("\n【").count { it.isNotBlank() } else 0
        section("螢幕亮度", "VR 中:" + vrBrightnessText()) {
            child("VR 中的亮度", vrBrightnessText(), "點一下調整;拖動時螢幕會跟著變") { chooseVrBrightness() }
        }
        section("其他", "閃退紀錄、檢查更新(目前版本 ${versionName()})") {
            child("閃退紀錄", if (crashes == 0) "沒有" else "$crashes 筆", null) { showCrashLog() }
            child("檢查更新", null, "目前版本 ${versionName()}") {
                Updater(this@MainActivity) { hideSystemBars() }.check(manual = true)
            }
        }
        showOverlay(hudPage().apply {
            addView(header("設定", true, null))
            val sv = ScrollView(context).apply { addView(list) }
            settingsScroll = sv
            addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            sv.post {
                val h = openHeader
                if (settingsFocus && h != null) sv.scrollTo(0, h.top) else sv.scrollTo(0, keepY)
                settingsFocus = false
            }
        })
        subScreen = true
    }

    private var subScreen = false   // 設定 / 我的影片(從首頁打開)


    // ---------------- 閃退紀錄 ----------------

    private val crashFile get() = java.io.File(filesDir, "crash.txt")

    /** App 閃退時把原因記在手機裡(只留最近幾筆),設定頁可以看,方便查原因 */
    private fun installCrashLog() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                logEvent("閃退(${t.name})", sw.toString().take(4000))
            } catch (ignored: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    /** 加一筆紀錄:時間、版本、當時狀態(哪個畫面、VR、直式 / 橫式、畫質) */
    private fun logEvent(title: String, detail: String) {
        try {
            val time = java.text.SimpleDateFormat("MM/dd HH:mm:ss", java.util.Locale.TAIWAN).format(java.util.Date())
            val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
            val state = "畫面=$screen VR=$vrMode ${if (portrait) "直式" else "橫式"} 畫質=${QUALITY_NAMES[quality]} " +
                    "模式=${renderer.mode} 全螢幕=${presentation?.isFullscreen}"
            val entry = "【$time 版本 ${versionName()}】$title\n$state\n$detail\n\n"
            val old = if (crashFile.exists()) crashFile.readText() else ""
            crashFile.writeText((entry + old).take(20000))
        } catch (ignored: Throwable) {}
    }

    private fun showCrashLog() {
        val text = if (crashFile.exists()) crashFile.readText() else ""
        val tv = TextView(this).apply {
            this.text = text.ifEmpty { "沒有紀錄" }
            setTextIsSelectable(true)
            textSize = Hud.SP_SUB   // 介面健檢 E2:原本 12
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val b = AlertDialog.Builder(this)
            .setTitle("閃退紀錄")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("關閉", null)
        if (text.isNotEmpty()) {
            b.setNeutralButton("複製") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("閃退紀錄", text))
                toast("已複製,可以貼給開發者")
            }
            b.setNegativeButton("清除") { _, _ -> crashFile.delete(); showSettings() }
        }
        val dlg = b.create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    /**
     * 我的影片:從手機選影片加入清單,點一下播放。
     * 介面健檢 D1 / D2:每列有縮圖、格式、長度、看到幾分,右邊一顆看得到的「移除」(長按也可以)
     */
    private fun showMyVideos() {
        val items = removeMissingVideos()
        val vpos = try { org.json.JSONObject(prefs.getString("vpos", "{}") ?: "{}") } catch (e: Exception) { org.json.JSONObject() }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(16))
        }
        fun askRemove(i: Int) {
            val dlg = AlertDialog.Builder(this)
                .setTitle("從清單移除?")
                .setMessage(items[i].second + "\n(只從清單移除,不會刪除手機裡的檔案)")
                .setPositiveButton("移除") { _, _ ->
                    val keep = loadMyVideos().filter { it.first != items[i].first }
                    saveMyVideos(keep)
                    try {
                        contentResolver.releasePersistableUriPermission(
                            Uri.parse(items[i].first), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e: Exception) {}
                    showMyVideos()
                }
                .setNegativeButton("取消", null)
                .create()
            dlg.setOnDismissListener { hideSystemBars() }
            dlg.show()
        }
        for (i in items.indices) {
            val (u, name) = items[i]
            val thumb = android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF04122A.toInt())
                setImageDrawable(HudIconDrawable("video", dp(36)))
            }
            val info = TextView(this).apply {
                textSize = Hud.SP_SUB
                setTextColor(Hud.SUB)
            }
            val pos = vpos.optJSONArray(u)?.optDouble(0, 0.0) ?: 0.0
            val len = vpos.optJSONArray(u)?.optDouble(1, 0.0) ?: 0.0
            val finished = len > 0 && pos > len - maxOf(10.0, len * 0.02).coerceAtMost(len * 0.5)   // 幾乎看完:下次從頭播
            val seen = if (finished) 0.0 else pos
            fun showInfo(meta: VideoMeta?) {
                val parts = ArrayList<String>()
                if (meta != null) { parts.add(meta.format); if (meta.durSec > 0) parts.add("長 " + VrMenu.fmt(meta.durSec)) }
                if (seen > 1) parts.add("從 " + VrMenu.fmt(seen) + " 接著播") else if (finished) parts.add("已看完")
                info.text = parts.joinToString("・").ifEmpty { "點一下播放" }
            }
            showInfo(null)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = HudFrameDrawable(resources.displayMetrics.density, 10f, padH = 12f, padV = 10f)
                isClickable = true
                contentDescription = name
                setOnClickListener { playVideo(Uri.parse(u), name, if (seen > 1) seen else -1.0) }
                setOnLongClickListener { askRemove(i); true }
                addView(thumb, LinearLayout.LayoutParams(dp(128), dp(72)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), 0, dp(8), 0)
                    addView(TextView(context).apply {
                        text = name
                        textSize = Hud.SP_BODY
                        setTextColor(Hud.TEXT)
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(info)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(button("移除") { askRemove(i) }.apply { textSize = Hud.SP_SUB })
            }
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(5), 0, dp(5)) })
            loadVideoMeta(u, name) { meta, bmp ->
                if (bmp != null) thumb.setImageBitmap(bmp)
                showInfo(meta)
            }
        }
        showOverlay(hudPage().apply {
            addView(header("我的影片", true, iconButton("plus", "加入") { pickVideos() }))
            if (items.isEmpty()) addView(TextView(context).apply {
                text = "還沒有影片\n按右上角「＋ 加入」從手機選擇\n(左右3D、VR180、360 影片進 VR 會自動判斷格式)"
                setTextColor(Hud.SUB)
                textSize = Hud.SP_BODY
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            else addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        subScreen = true
        screen = SCREEN_HOME
        updateTopBar()
    }

    // ---- 我的影片的縮圖與資料(背景讀,縮圖存 filesDir/thumbs,資料存 prefs vmeta)----
    // vmeta:檔案位置 → [寬, 高, 秒, 模式(-1 = 一般影片), 視角]
    private class VideoMeta(val format: String, val durSec: Double)
    private val thumbExec by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    private fun formatName(mode: Int) = when (mode) {
        VrRenderer.MODE_TB360 -> "上下3D 360"
        in VrMenu.MODE_NAMES.indices -> VrMenu.MODE_NAMES[mode]
        else -> "一般影片"
    }

    private fun readTag(u: Uri): VideoFormat.Tag? = try {
        contentResolver.openFileDescriptor(u, "r")?.use { fd ->
            java.io.FileInputStream(fd.fileDescriptor).use { VideoFormat.readTag(it.channel) }
        }
    } catch (e: Exception) { null }

    private fun loadVideoMeta(u: String, name: String, done: (VideoMeta?, android.graphics.Bitmap?) -> Unit) {
        val key = Integer.toHexString(u.hashCode())
        val file = java.io.File(java.io.File(filesDir, "thumbs"), "$key.jpg")
        val cached = try { org.json.JSONObject(prefs.getString("vmeta", "{}") ?: "{}").optJSONArray(u) } catch (e: Exception) { null }
        thumbExec.execute {
            var meta: VideoMeta? = null
            var bmp: android.graphics.Bitmap? = null
            try {
                if (cached != null && cached.length() >= 5 && file.exists()) {
                    meta = VideoMeta(formatName(cached.optInt(3, -1)), cached.optDouble(2, 0.0))
                    bmp = android.graphics.BitmapFactory.decodeFile(file.path)
                } else {
                    val mr = android.media.MediaMetadataRetriever()
                    try {
                        mr.setDataSource(this, Uri.parse(u))
                        var w = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        var h = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        val rot = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                        val dur = (mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                        val at = (minOf(dur * 0.1, 10.0) * 1_000_000).toLong()
                        val frame = mr.getFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        val luma = frame?.let { f ->
                            val px = IntArray(128 * 64)
                            android.graphics.Bitmap.createScaledBitmap(f, 128, 64, true).getPixels(px, 0, 128, 0, 0, 128, 64)
                            IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
                        }
                        val fmt = VideoFormat.decide(readTag(Uri.parse(u)), name, w, h, luma, 128, 64)
                        val fm = fmt?.mode ?: -1
                        meta = VideoMeta(formatName(fm), dur)
                        if (frame != null) {
                            // 3D / VR 影片只取一隻眼(左半或上半),縮圖才不會是兩張並排
                            val src = when {
                                fm == VrRenderer.MODE_SBS || VrRenderer.isHalfSphere(fm) -> android.graphics.Bitmap.createBitmap(frame, 0, 0, frame.width / 2, frame.height)
                                fm == VrRenderer.MODE_TB360 -> android.graphics.Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height / 2)
                                else -> frame
                            }
                            val tw = 320
                            val th = (tw * src.height / src.width.coerceAtLeast(1)).coerceIn(1, 640)
                            bmp = android.graphics.Bitmap.createScaledBitmap(src, tw, th, true)
                            file.parentFile?.mkdirs()
                            file.outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
                        }
                        val all = try { org.json.JSONObject(prefs.getString("vmeta", "{}") ?: "{}") } catch (e: Exception) { org.json.JSONObject() }
                        all.put(u, org.json.JSONArray().put(w).put(h).put(dur).put(fm).put((fmt?.angle ?: 0f).toDouble()))
                        prefs.edit().putString("vmeta", all.toString()).apply()
                    } finally { try { mr.release() } catch (e: Exception) {} }
                }
            } catch (e: Throwable) {
                android.util.Log.w("MyVideos", "thumbnail", e)
            }
            val m = meta; val b = bmp
            handler.post { done(m, b) }
        }
    }

    private fun loadMyVideos(): List<Pair<String, String>> = try {
        val a = org.json.JSONArray(prefs.getString("myVideos", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> o.optString("u") to o.optString("n") } }
    } catch (e: Exception) { emptyList() }

    /**
     * 清單只記錄影片在手機裡的位置(不複製檔案)。打開「我的影片」時逐一檢查:
     * 影片被搬走、刪除(打不開)就從清單移除,並告訴使用者移除了幾個。
     */
    private fun removeMissingVideos(): List<Pair<String, String>> {
        val all = loadMyVideos()
        val ok = all.filter { (u, _) ->
            try {
                val fd = contentResolver.openFileDescriptor(Uri.parse(u), "r")
                fd?.close()
                fd != null
            } catch (e: java.io.FileNotFoundException) { false
            } catch (e: SecurityException) { false
            } catch (e: IllegalArgumentException) { false
            } catch (e: Exception) { true }   // 其他錯誤(暫時讀不到)先保留
        }
        if (ok.size != all.size) {
            for ((u, _) in all - ok.toSet()) try {
                contentResolver.releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {}
            saveMyVideos(ok)
            toast("有 ${all.size - ok.size} 部影片已被移動或刪除,已從清單移除")
        }
        return ok
    }

    private fun saveMyVideos(list: List<Pair<String, String>>) {
        val a = org.json.JSONArray()
        for ((u, n) in list) a.put(org.json.JSONObject().put("u", u).put("n", n))
        prefs.edit().putString("myVideos", a.toString()).apply()
    }

    private fun pickVideos() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("video/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_PICK_VIDEO)
        } catch (e: Exception) { toast("找不到檔案選擇器") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_COMP && resultCode == RESULT_OK && data != null) {
            val picked = mutableListOf<Uri>()
            data.clipData?.let { c -> for (k in 0 until c.itemCount) picked.add(c.getItemAt(k).uri) }
            data.data?.let { if (it !in picked) picked.add(it) }
            toast("處理照片中…")
            Thread {
                val n = companion.importPhotos(picked)
                handler.post { toast(if (n > 0) "已換上 $n 張照片" else "照片讀取失敗") }
            }.start()
            return
        }
        if (requestCode != REQ_PICK_VIDEO || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { c -> for (k in 0 until c.itemCount) uris.add(c.getItemAt(k).uri) }
        data.data?.let { if (it !in uris) uris.add(it) }
        val list = loadMyVideos().toMutableList()
        for (u in uris) {
            // 保留讀取權限,下次開 App 還能播放
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            if (list.any { it.first == u.toString() }) continue
            list.add(u.toString() to displayName(u))
        }
        saveMyVideos(list)
        showMyVideos()
    }

    private fun displayName(u: Uri): String {
        try {
            contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0) ?: "影片"
            }
        } catch (e: Exception) {}
        return u.lastPathSegment ?: "影片"
    }

    /**
     * 提示訊息。手機畫面用 App 自己的大字提示框(停 3.5 秒,點一下關掉;介面健檢 F1:系統的小提示一閃就過、字小);
     * VR 中照舊用系統提示(VR 裡的重要訊息另外用 showMessage 畫在畫面中央)
     */
    private fun toast(msg: String) {
        if (vrMode) { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show(); return }
        bigNotice(msg, "")
    }

    private var noticeView: View? = null
    private val hideNotice = Runnable { noticeView?.let { (it.parent as? ViewGroup)?.removeView(it) }; noticeView = null }

    private fun bigNotice(title: String, msg: String, ms: Long = 3500L) {
        if (vrMode) { android.widget.Toast.makeText(this, if (msg.isEmpty()) title else "$title\n$msg", android.widget.Toast.LENGTH_LONG).show(); return }
        handler.removeCallbacks(hideNotice)
        hideNotice.run()
        val root = window.decorView as? FrameLayout ?: return
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = HudFrameDrawable(resources.displayMetrics.density, 12f, padH = 24f, padV = 18f)
            elevation = dp(8).toFloat()
            addView(TextView(context).apply {
                text = title
                textSize = Hud.SP_TITLE
                setTextColor(Hud.TEXT)
                gravity = Gravity.CENTER
                setShadowLayer(dp(6).toFloat(), 0f, 0f, Hud.LINE)
            })
            if (msg.isNotEmpty()) addView(TextView(context).apply {
                text = msg
                textSize = Hud.SP_SUB
                setTextColor(Hud.SUB)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
            setOnClickListener { handler.removeCallbacks(hideNotice); hideNotice.run() }
        }
        // 底色:卡片框是透明的,墊一層深藍才看得清楚
        val holder = FrameLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF0061027.toInt()); cornerRadius = dp(12).toFloat()
            }
            addView(card)
        }
        root.addView(holder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(24), 0, dp(24), dp(48)) })
        noticeView = holder
        handler.postDelayed(hideNotice, ms)
    }

    // ---------------- 切換功能 ----------------

    /** 回首頁:網頁瀏覽的影片先暫停(網頁保留);空中遊覽 / 我的影片直接關掉 */
    private fun goHome() {
        if (vrMode) setVr(false)
        when (screen) {
            SCREEN_WEB -> {
                presentation?.pauseAll()
                saveWebUrl()
            }
            SCREEN_FLIGHT, SCREEN_VIDEO -> loadInWeb("about:blank")
        }
        screen = SCREEN_HOME
        subScreen = false
        hideKeyboard()
        showOverlay(buildHome())
        updateTopBar()
    }

    /** 一般網頁(App 內建頁面、我的影片的播放頁不算;舊版留下的內建首頁網址也不算) */
    private fun isWebPage(url: String?) = url != null && url.startsWith("http") &&
            !url.startsWith("http://127.0.0.1") && !url.startsWith(WebPresentation.APP_ORIGIN)

    private fun saveWebUrl() {
        presentation?.currentUrl?.takeIf { isWebPage(it) }?.let { prefs.edit().putString("url", it).apply() }
    }

    /** 網頁瀏覽:回到上次的網頁(第一次是起始頁) */
    private fun goWeb() {
        val cur = presentation?.currentUrl ?: pendingUrl
        screen = SCREEN_WEB
        subScreen = false
        showOverlay(null)
        menu.buttons = VrMenu.VIDEO_BUTTONS
        applySettings()
        if (!isWebPage(cur) && cur != WEB_START) openUrl(prefs.getString("url", null)?.takeIf { isWebPage(it) } ?: WEB_START)
        showBar()
    }

    private fun goFlight() {
        screen = SCREEN_FLIGHT
        subScreen = false
        showOverlay(null)
        titleLabel.text = "空中遊覽"
        menu.buttons = VrMenu.FLIGHT_BUTTONS
        applySettings()
        loadInWeb(FLIGHT_URL)
        updateTopBar()
    }


    private fun playVideo(uri: Uri, name: String, resumeAt: Double = -1.0) {
        curLocal = uri.toString() to name
        screen = SCREEN_VIDEO
        subScreen = false
        showOverlay(null)
        titleLabel.text = name
        menu.buttons = VrMenu.VIDEO_BUTTONS
        applySettings()
        loadInWeb(videoServer.playerUrl(uri, name), resumeAt)
        updateTopBar()
    }

    /** 網址列的「←」:網頁上一頁;空中遊覽回目的地選單;我的影片回清單 */
    private fun navBack() {
        when (screen) {
            SCREEN_WEB -> when {
                presentation?.handleBack() != true -> goHome()
            }
            SCREEN_FLIGHT -> {
                val p = presentation
                if (p == null) goHome()
                else p.run("(window.vrBack?vrBack():false)") { r -> if (r != "true") goHome() }
            }
            SCREEN_VIDEO -> { goHome(); showMyVideos() }
            else -> goHome()
        }
    }

    // ---------------- 直式 / 橫式 ----------------

    /** 螢幕長邊 / 短邊(小米9 約 2.17);拿不到時用 16:9 */
    private fun screenRatio(): Float {
        val (w, h) = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
            else android.util.DisplayMetrics().also {
                @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(it)
            }.let { it.widthPixels to it.heightPixels }
        } catch (e: Exception) { 16 to 9 }
        if (w <= 0 || h <= 0) return 16f / 9f
        return (maxOf(w, h).toFloat() / minOf(w, h)).coerceIn(1.3f, 2.4f)
    }

    /**
     * 網頁大小跟著手機方向與螢幕比例,填滿整個螢幕(VR 一律橫式 16:9);
     * 只改排版,網頁不會重新載入
     */
    private fun updatePageSize() {
        val long = QUALITY_W[quality]
        val short = if (vrMode) long * 9 / 16 else (long / screenRatio()).toInt()
        val portrait = !vrMode &&
                resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        pageW = if (portrait) short else long
        pageH = if (portrait) long else short
        renderer.pageW = pageW
        renderer.pageH = pageH
        presentation?.setPageSize(pageW, pageH)
        redraw()
    }

    /**
     * 省力模式:VR 中用較低的解析度畫,再由系統放大到整個螢幕(處理器較慢的手機才不會跳幀)。
     * 比例跟著畫面元件目前的寬高,轉向時重算;2D 瀏覽網頁維持原本解析度(字才清楚)
     */
    private var ecoW = 0
    private var ecoH = 0

    private fun updateRenderScale() {
        val eco = vrMode && prefs.getBoolean("eco", false) && glView.width > 0 && glView.height > 0
        val w = if (eco) (glView.width * ECO_SCALE).toInt() else 0
        val h = if (eco) (glView.height * ECO_SCALE).toInt() else 0
        if (w == ecoW && h == ecoH) return
        ecoW = w
        ecoH = h
        if (eco) glView.holder.setFixedSize(w, h) else glView.holder.setSizeFromLayout()
        redraw()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (pendingVr && newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            pendingVr = false
            handler.postDelayed({ if (!vrMode) setVr(true) }, 800)   // 等網頁換成橫式排版
        }
        if (vrMode) reverseLandscape = displayRotation() == Surface.ROTATION_270
        updatePageSize()
    }

    /** 網址列「畫質」:選好後重新載入目前網頁(回到原本的播放位置) */
    private fun chooseQuality() {
        hideKeyboard()
        val names = arrayOf("720p(最順,手機較慢時用)", "1080p", "1440p(預設)", "4K")
        val dlg = AlertDialog.Builder(this)
            .setTitle("畫質(越高越清楚,但越耗電)")
            .setSingleChoiceItems(names, quality) { d, i ->
                d.dismiss()
                setQuality(i)
                if (subScreen && screen == SCREEN_HOME) showSettings()   // 更新設定頁上的數值
            }
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 17f
        setTextColor(Hud.TEXT)
        setShadowLayer(6f, 0f, 0f, Hud.LINE)
        background = HudFrameDrawable(resources.displayMetrics.density, 8f)
        stateListAnimator = null
        minWidth = dp(52)
        minimumWidth = dp(52)
        setOnClickListener { onClick() }
    }

    /** 科幻風格的小按鈕:線條圖示(+ 文字) */
    private fun iconButton(icon: String, text: String = "", desc: String = text, onClick: () -> Unit) =
        button(text, onClick).apply {
            setCompoundDrawables(HudIconDrawable(icon, dp(24)), null, null, null)
            compoundDrawablePadding = if (text.isEmpty()) 0 else dp(8)
            contentDescription = desc
        }

    // ---------------- 各模式設定(VR 面板的「設定」頁用 − / + 調整) ----------------

    /** 一個設定項目;數值依模式分開存(key 前面加 "m模式_"),def 是沒存過時的預設值 */
    private class Setting(
        val key: String, val name: String, val step: Float, val min: Float, val max: Float,
        val format: String, val def: (Int) -> Float, val label: ((Float) -> String)? = null, val apply: (Float) -> Unit
    ) {
        fun show(v: Float) = label?.invoke(v) ?: format.format(v)
    }

    private fun offLightMid(v: Float) = when (v.roundToInt()) { 1 -> "淡"; 2 -> "中"; 3 -> "強"; else -> "關" }

    // 偽 3D(2D 轉立體):關 / 淡 / 中,平面 2D 和電影院各自存,預設關
    private val pseudoSetting by lazy {
        Setting("p3d", "偽3D", 1f, 0f, 3f, "%.0f", { 0f }, ::offLightMid) {
            renderer.pseudo3d = when (it.roundToInt()) { 1 -> 0.004f; 2 -> 0.008f; 3 -> 0.016f; else -> 0f }
        }
    }

    // 鏡片校正(桶形):依 VR 盒子的鏡片調整,所有模式共用一個值(存在 "k")
    // 面板上調的只記在這部影片(isPerVideo:使用者拿來修正上下變形的影片);盒子本身的值由 VR 檢測決定。
    // 顯示成整數(0.15 → +15);負數 = 往反方向彎
    private fun lensText(v: Float) = "%+d".format((v * 100).roundToInt())
    private val lensSetting by lazy {
        Setting("lens", "鏡片校正", 0.05f, LENS_MIN, LENS_MAX, "%.2f", { prefs.getFloat("k", 0.15f) }, ::lensText) { renderer.distortion = it; redraw() }
    }

    private val flatSettings by lazy { listOf(
        Setting("zoom", "畫面大小", 0.05f, 1f, 2.5f, "%.2f倍", { prefs.getFloat("zoom", 1.4f) }) { renderer.zoom = it },
        Setting("lift", "畫面高低", 0.01f, -0.3f, 0.3f, "%+.2f", { prefs.getFloat("lift", 0.05f) }) { renderer.lift = it },
        Setting("ipd", "左右間距", 0.005f, -0.3f, 0.1f, "%+.3f", { prefs.getFloat("ipd2", defaultIpd()) }) { renderer.ipd = it },
        Setting("gap", "中間空隙", 0.005f, 0f, 0.2f, "%.3f", { prefs.getFloat("gapFlat", 0.1f) }) { renderer.gap = it },
        Setting("depth", "面板距離", 0.005f, -0.1f, 0.1f, "%+.3f", { prefs.getFloat("panelDepth", 0f) }) { renderer.panelDepth = it },
        lensSetting,
    ) }

    // 曲面巨幕的設定(電影院;左右3D 也放在一般設定下面)
    private fun curveExtra(minArc: Float, defArc: Float) = listOf(
        Setting("arc", "曲面弧度", 10f, minArc, 180f, "%.0f度", { defArc }) { renderer.curve = it; redraw() },
        Setting("csize", "曲面大小", 0.1f, 1f, 4.5f, "%.1f倍", { 1.8f }) { renderer.curveSize = it; redraw() },
        Setting("dome", "上下彎曲", 10f, 0f, 100f, "%.0f%%", { 0f }) { renderer.dome = it / 100f; redraw() },
        Setting("edge", "邊緣拉伸", 5f, 0f, 45f, "%.0f%%", { 0f }) { renderer.edge = it / 100f; redraw() },
    )

    private val curveSettings by lazy {
        curveExtra(30f, 120f) + flatSettings.filter { it.key != "zoom" } + pseudoSetting
    }

    private val flat2dSettings by lazy { flatSettings + pseudoSetting }

    // 左右3D:一般平面設定 + 曲面設定(曲面弧度 0 = 平面)
    private val sbsSettings by lazy { flatSettings + curveExtra(0f, 0f) }

    private val sphereSettings by lazy { listOf(
        Setting("fov", "VR視野", 2f, 60f, 130f, "%.0f度", { prefs.getFloat("fov", 90f) }) { renderer.fovDeg = it },
        Setting("ipd", "左右間距", 0.005f, -0.3f, 0.1f, "%+.3f", { prefs.getFloat("ipd2", defaultIpd()) }) { renderer.ipd = it },
        Setting("gap", "中間空隙", 0.005f, 0f, 0.2f, "%.3f", { prefs.getFloat("gapSphere", 0.03f) }) { renderer.gap = it },
        Setting("depth", "面板距離", 0.005f, -0.1f, 0.1f, "%+.3f", { prefs.getFloat("panelDepth", 0f) }) { renderer.panelDepth = it },
        lensSetting,
        // 畫質加強:1080p 等低畫質 VR180 放大時邊緣比較銳利(關 / 淡 / 中 / 強,預設關;強 = 更銳利 + 清晰感)
        Setting("enh", "畫質加強", 1f, 0f, 3f, "%.0f", { 0f }, ::offLightMid) {
            val v = it.roundToInt()
            renderer.enhance = when (v) { 1 -> 0.09f; 2 -> 0.16f; 3 -> 0.22f; else -> 0f }
            renderer.clarity = if (v == 3) 0.3f else 0f
        },
    ) }

    // VR180 / 魚眼多一項「近景保護」(關 / 中 / 強,預設中):人物貼近鏡頭時,
    // 比 3 度(強 2 度)還近的部分拉回一半(強 75%),減少雙影。
    // (「立體加強」2.0.195 加、2.0.198 使用者要求刪除:轉頭回來畫面會跑偏)
    private val halfSphereSettings by lazy { sphereSettings +
        Setting("nguard", "近景保護", 1f, 0f, 2f, "%.0f", { 1f },
            { v -> when (v.roundToInt()) { 1 -> "中"; 2 -> "強"; else -> "關" } }) {
            val v = it.roundToInt()
            renderer.nearGuard = when (v) { 1 -> 0.5f; 2 -> 0.75f; else -> 0f }
            renderer.nearComfortDeg = if (v == 2) 2f else 3f
        } }

    // 播放速度(所有模式共用,不存)
    private val speeds = floatArrayOf(0.5f, 1f, 1.5f)
    private var speedIndex = 1

    // 空中遊覽自己的設定(和影片的 VR 設定分開存,不會互相影響)
    private var flyGain = 0.7f
    private var flySpeed = 1f
    private var flyAlt = 1f

    private val flightSettings by lazy {
        listOf(
            Setting("gain", "轉頭比例", 0.05f, 0.2f, 1.5f, "%.2f", { 0.7f }) { flyGain = it; lastYtYaw = 999f },
            Setting("speed", "飛行速度", 0.25f, 0.25f, 3f, "%.2f倍", { 1f }) { flySpeed = it; sendFlightConfig() },
            Setting("alt", "飛行高度", 0.05f, 0.13f, 4f, "%.2f倍", { 1f }) { flyAlt = it; sendFlightConfig() },
        ) + flatSettings
    }

    private var wasLanded = false

    /** 面板第一層的「飛快 / 飛高 ±」:改空中遊覽的速度 / 高度設定 */
    private fun bumpFlight(key: String, dir: Int) {
        val st = flightSettings.firstOrNull { it.key == key } ?: return
        // 飛高 / 飛低:每按一次高度變 1.3 倍,看得出差別
        val cur = settingValue(st)
        val v = (if (key == "alt") (if (dir > 0) cur * 1.3f else cur / 1.3f) else cur + dir * st.step)
            .coerceIn(st.min, st.max)
        prefs.edit().putFloat(prefKey(st), v).apply()
        st.apply(v)
        pollStatus()
    }

    private fun sendFlightConfig() {
        if (screen == SCREEN_FLIGHT) presentation?.run("window.vrFlightConfig&&vrFlightConfig($flySpeed,$flyAlt,$vrMode,$flyGain)")
    }

    private fun modeSettings(m: Int) = when {
        VrRenderer.isHalfSphere(m) -> halfSphereSettings
        VrRenderer.isSphere(m) -> sphereSettings
        m == VrRenderer.MODE_CURVE -> curveSettings
        m == VrRenderer.MODE_SBS -> sbsSettings
        m == VrRenderer.MODE_2D -> flat2dSettings
        else -> flatSettings
    }

    /** 目前功能用的設定:空中遊覽有自己的一組,其他依 VR 模式 */
    private fun currentSettings() = if (screen == SCREEN_FLIGHT) flightSettings else modeSettings(renderer.mode)

    private fun prefKey(st: Setting) =
        if (st.key == "lens") "k"   // 鏡片是盒子的特性,不分模式
        else if (screen == SCREEN_FLIGHT) "fly_${st.key}" else "m${renderer.mode}_${st.key}"

    /** 這個模式的預設值(所有影片共用) */
    private fun baseValue(st: Setting) = prefs.getFloat(prefKey(st), st.def(renderer.mode))

    private fun settingValue(st: Setting): Float {
        val d = if (isPerVideo(st)) videoRecord()?.optDouble(prefKey(st), 0.0)?.toFloat() ?: 0f else 0f
        return (baseValue(st) + d).coerceIn(st.min, st.max)
    }

    // ---------------- 每部影片記住自己的調整 ----------------
    // prefs vadj = {影片: {mode: 自己選的模式, m2_ipd: 和預設差多少, t: 最後改的時間}},最多 MAX_ADJ 部。
    // 只記左右間距、VR視野、畫面大小、鏡片校正(跟影片拍法有關);存「和預設的差」,重新做 VR 檢測後仍然適用。
    // 空隙、面板距離等是盒子的特性,所有影片共用
    private val adjAll: org.json.JSONObject by lazy {
        try { org.json.JSONObject(prefs.getString("vadj", "{}") ?: "{}") } catch (e: Exception) { org.json.JSONObject() }
    }
    private var deovrKey: String? = null       // App 播放器正在播的 DeoVR 影片(影片檔網址每次不同,不能當記號)
    private var modeDoneKey: String? = null    // 已經決定好模式的影片

    private fun perVideoOn() = prefs.getBoolean("perVideo", true)

    private fun isPerVideo(st: Setting) = perVideoOn() && (st.key == "ipd" || st.key == "fov" || st.key == "zoom" || st.key == "lens") && videoKey() != null

    /** 目前影片的記號;不是在看影片時 null */
    private fun videoKey(): String? = when (screen) {
        SCREEN_VIDEO -> curLocal?.let { "L:" + it.first }
        SCREEN_WEB -> {
            val url = presentation?.currentUrl
            when {
                DeoVr.isPlayer(url) -> deovrKey
                isWebPage(url) -> "W:" + webVideoId(url!!)
                else -> null
            }
        }
        else -> null
    }

    private fun webVideoId(url: String): String {
        val u = Uri.parse(url)
        val v = if (u.host?.endsWith("youtube.com") == true) try { u.getQueryParameter("v") } catch (e: Exception) { null } else null
        return if (v != null) "youtube:$v" else url.substringBefore('#')
    }

    private fun videoRecord(): org.json.JSONObject? = if (perVideoOn()) videoKey()?.let { adjAll.optJSONObject(it) } else null

    private fun editRecord(f: (org.json.JSONObject) -> Unit) {
        val k = videoKey() ?: return
        val o = adjAll.optJSONObject(k) ?: org.json.JSONObject()
        f(o)
        o.put("t", System.currentTimeMillis())
        adjAll.put(k, o)
        while (adjAll.length() > MAX_ADJ) adjAll.remove(adjAll.keys().asSequence().minByOrNull { adjAll.optJSONObject(it)?.optLong("t") ?: 0L } ?: break)
        prefs.edit().putString("vadj", adjAll.toString()).apply()
    }

    /** 從面板選模式:記在這部影片;平面 / 電影院是看一般影片的習慣,也當成之後的預設 */
    private fun chooseMode(m: Int) {
        val per = perVideoOn() && videoKey() != null
        if (per) editRecord { it.put("mode", m) }
        modeDoneKey = videoKey()   // 自己選了,不要再自動判斷蓋掉
        if (!per || m == VrRenderer.MODE_2D || m == VrRenderer.MODE_CURVE) prefs.edit().putInt("mode", m).apply()
        setMode(m)
    }

    /** 換影片了:有記錄就用記錄的模式,沒有就自動判斷;並套用這部影片的調整 */
    private fun applyVideoMode(p: WebPresentation) {
        val key = videoKey()
        val saved = videoRecord()?.optInt("mode", -1) ?: -1
        if (saved in VrMenu.MODE_NAMES.indices) {
            modeDoneKey = key
            setMode(saved)
            renderer.viewAngle = if (DeoVr.isPlayer(p.currentUrl)) deovrAngle else localFormat()?.angle ?: 0f
        } else {
            // 還找不到影片時會重試:設定只在換影片時套用一次(重套會讓近景保護、偽 3D 重新開始,畫面閃一下)
            if (key != tryKey) { tryKey = key; tryCount = 0; applySettings() }
            if (++tryCount > 10) modeDoneKey = key   // 影片在別的框架裡、讀不到大小:不再一直問網頁
            else detectByAspect(p)
        }
    }
    private var tryKey: String? = null
    private var tryCount = 0

    /** 我的影片:清單讀到的格式(檔案標記 / 檔名 / 畫面) */
    private fun localFormat(): VideoFormat.Result? {
        if (screen != SCREEN_VIDEO) return null
        val u = curLocal?.first ?: return null
        val a = try { org.json.JSONObject(prefs.getString("vmeta", "{}") ?: "{}").optJSONArray(u) } catch (e: Exception) { null } ?: return null
        val m = a.optInt(3, -1)
        return if (m >= 0) VideoFormat.Result(m, a.optDouble(4, 0.0).toFloat()) else null
    }

    /** 套用目前功能 / 模式自己存的設定 */
    private fun applySettings() {
        // 電影院等非球面模式也用檢測量到的 VR視野(球面模式由自己的設定覆蓋)
        renderer.fovDeg = prefs.getFloat("fov", 90f)
        renderer.pseudo3d = 0f   // 只有平面 2D / 電影院的設定裡有偽 3D
        renderer.enhance = 0f    // 只有球面模式(VR180 / 魚眼 / 360)有畫質加強
        renderer.clarity = 0f
        renderer.nearGuard = 0f     // 只有 VR180 / 魚眼有近景保護
        for (st in currentSettings()) st.apply(settingValue(st))
        if (webCursor) renderer.zoom = webZoom   // 正在用紅點操作網頁:大小以網頁的縮放為準
        redraw()
    }

    /** 切換模式:套用這個模式自己存的設定 */
    private fun setMode(m: Int) {
        if (m != renderer.mode) resetAuto()
        refreshCropSoon()
        renderer.mode = m
        menu.mode = m
        applySettings()
        updateCompanion()
    }

    /** 設定頁第 i 項 + / −(影片時最後一項是播放速度) */
    private fun adjustSetting(i: Int, dir: Int) {
        val list = currentSettings()
        if (screen != SCREEN_FLIGHT && i == list.size) {
            speedIndex = (speedIndex + dir).coerceIn(0, speeds.size - 1)
            presentation?.setSpeed(speeds[speedIndex])
            return
        }
        val st = list.getOrNull(i) ?: return
        val v = (settingValue(st) + dir * st.step).coerceIn(st.min, st.max)
        if (isPerVideo(st)) editRecord { it.put(prefKey(st), (v - baseValue(st)).toDouble()) }
        else prefs.edit().putFloat(prefKey(st), v).apply()
        st.apply(v)
        redraw()
    }

    private fun refreshSettingRows() {
        val rows = currentSettings().map { it.name to it.show(settingValue(it)) }
        menu.settingsNote = currentSettings().filter { isPerVideo(it) }.joinToString("、") { it.name }
            .let { if (it.isEmpty()) "" else "$it:只改這部影片,會記住" }
        menu.settingRows = if (screen == SCREEN_FLIGHT) rows else rows + ("速度" to "${speeds[speedIndex]}x")
    }

    /**
     * 依螢幕實際寬度算出兩眼畫面要往中間靠多少,
     * 讓兩個畫面中心距離接近一般 VR 盒子的鏡片距離(約 63mm)。
     */
    private fun defaultIpd(): Float {
        val m = resources.displayMetrics
        val w = maxOf(m.widthPixels, m.heightPixels).toFloat()
        val dpi = (m.xdpi + m.ydpi) / 2f
        if (dpi <= 0f) return -0.05f
        val eyeW = w / 2f
        val lensPx = 63f / 25.4f * dpi
        return (-(eyeW - lensPx) / 2f / eyeW).coerceIn(-0.25f, 0f)
    }

    private fun go() {
        val t = urlInput.text.toString().trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.startsWith("yt ") -> "https://m.youtube.com/results?search_query=" + Uri.encode(t.substring(3))
            t.contains(".") && !t.contains(" ") -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
        openUrl(url)
    }

    private fun openUrl(url: String) {
        urlInput.setText(if (url == WEB_START) "" else url)
        loadInWeb(url)
        hideKeyboard()
        // 前往新網址後先收起網址列,在網頁最上面再往下拉才出現(起始頁不收)
        barShown = url == WEB_START
        barScrollY = 0f
        updateTopBar()
    }

    /** 在網頁元件載入網址(還沒建立時等建立後再載入) */
    private fun loadInWeb(url: String, resumeAt: Double = -1.0) {
        val p = presentation
        if (p == null) pendingUrl = url
        else if (resumeAt > 1) p.loadUrl(url, resumeAt, true)   // 我的影片接著播:載入後跳到原本的秒數
        else p.loadUrl(url)
    }

    /** 網址列:網頁瀏覽時依捲動顯示;空中遊覽、我的影片只留返回 / 首頁 / VR;首頁與 VR 時隱藏 */
    private fun updateTopBar() {
        if (vrMode) { topBar.visibility = View.GONE; barButton.visibility = View.GONE; return }
        val web = screen == SCREEN_WEB
        urlInput.visibility = if (web) View.VISIBLE else View.GONE
        starButton.visibility = if (web) View.VISIBLE else View.GONE
        titleLabel.visibility = if (web) View.GONE else View.VISIBLE
        val show = when (screen) {
            SCREEN_HOME -> false
            SCREEN_WEB -> urlInput.hasFocus() || barShown
            else -> true
        }
        topBar.visibility = if (show) View.VISIBLE else View.GONE
        barButton.visibility = if (screen == SCREEN_WEB && !show) View.VISIBLE else View.GONE
    }

    /** 叫出網址列(右上角「≡」、往下拉);之後網頁再往下捲才收起 */
    private fun showBar() {
        barScrollY = lastScrollY
        barShown = true
        updateTopBar()
    }

    // ---------------- Google 金鑰(空中遊覽) ----------------

    /** 輸入 Google 地圖的 API 金鑰;只存在手機裡,不會放到 GitHub */
    /** Gemini 金鑰(電影院陪看);只存在手機裡 */
    private fun askGeminiKey() {
        hideKeyboard()
        val et = EditText(this).apply {
            setSingleLine()
            hint = "貼上 Gemini API 金鑰"
            setText(prefs.getString("geminiKey", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val box = FrameLayout(this).apply { setPadding(48, 24, 48, 0); addView(et) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Gemini 金鑰(電影院陪看)")
            .setMessage("到 aistudio.google.com/apikey 建立金鑰後貼上。金鑰只存在這支手機裡。")
            .setView(box)
            .setPositiveButton("儲存") { _, _ ->
                prefs.edit().putString("geminiKey", et.text.toString().trim()).apply()
                if (subScreen && screen == SCREEN_HOME) showSettings()
            }
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    // ---------------- 和小慧聊天:聽你說話(語音辨識)、手機內建語音 ----------------
    private var recognizer: android.speech.SpeechRecognizer? = null

    private fun askMicPermission() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7)
    }


    /** 開始聽一句話(中文);聽到的字一邊傳給網頁(vrHeard),說完傳最後結果;沒聽到 → vrListenEnd */
    private fun startListening() {
        if (!renderer.showCompanion) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askMicPermission()
            listenEnd("perm")
            return
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("這支手機沒有語音辨識功能")
            listenEnd("none")
            return
        }
        val r = recognizer ?: android.speech.SpeechRecognizer.createSpeechRecognizer(this).also { recognizer = it }
        fun first(b: Bundle?) = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                val t = first(b)
                if (t.isNotEmpty()) heardText(t, false)
            }
            override fun onResults(b: Bundle?) {
                heardText(first(b), true)
            }
            override fun onError(error: Int) {
                // 離線辨識沒有中文語言包(12 / 13)或網路類錯誤:改用線上辨識,記住下次直接用線上
                if (!prefs.getBoolean("asrOnline", false) && error in intArrayOf(12, 13, 2, 4)) {
                    prefs.edit().putBoolean("asrOnline", true).apply()
                    handler.post { startListening() }
                    return
                }
                listenEnd("e$error")
            }
        })
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "zh-TW")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // 先用手機上的離線辨識(快、不用網路);沒有中文語言包時 onError 改線上
            .putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, !prefs.getBoolean("asrOnline", false))
            // 說話停頓久一點才算說完(有些手機的語音辨識會照做;網頁另外會再等 2.5 秒接著聽)
            .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
        muteBeep()
        try { r.startListening(i) } catch (e: Exception) { listenEnd("x") }
    }

    /** 語音辨識開始時會「嗶」一聲(系統沒有開關):開始前把聲音靜音不到 1 秒,蓋掉提示音 */
    private val beepStreams = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)
    private val unmuteBeep = Runnable {
        for (s in beepStreams) try { audio.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) {}
    }
    private fun muteBeep() {
        handler.removeCallbacks(unmuteBeep)
        for (s in beepStreams) try { audio.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0) } catch (e: Exception) {}
        handler.postDelayed(unmuteBeep, 800)
    }

    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false

    /** 手機內建中文語音(Gemini 語音不能用時);唸完告訴網頁(window.vrSaid) */
    private fun speak(text: String, id: String) {
        val t = tts
        if (t == null) {
            tts = android.speech.tts.TextToSpeech(this) { status ->
                ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = java.util.Locale.TAIWAN
                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { said(utteranceId) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { said(utteranceId) }
                    })
                    speak(text, id)
                } else logEvent("語音朗讀無法使用", "TextToSpeech 初始化失敗:$status")
            }
            return
        }
        if (!ttsReady) return
        t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun said(id: String?) {
        if (id == "comp") handler.post { compSaid?.invoke(); compSaid = null }
    }

    /** 語音辨識的結果:聊天頁 → 網頁;電影院陪看 → 小慧 */
    private fun heardText(t: String, final: Boolean) {
        handler.post { companion.onHeard(t, final) }
    }
    private fun listenEnd(reason: String) {
        handler.post { companion.onListenEnd() }
    }

    // ---------------- 電影院陪看(小慧) ----------------
    private var compSaid: (() -> Unit)? = null
    private val companion by lazy {
        CinemaMate(this, prefs, renderer,
            runJs = { js, cb -> val p = presentation; if (p == null) cb?.invoke(null) else p.run(js) { r -> cb?.invoke(r) } },
            startListen = { handler.post { startListening() } },
            cancelListen = { handler.post { recognizer?.cancel() } },
            nativeSay = { text, done -> compSaid = done; speak(text, "comp") },
            onState = { st -> handler.post { showCompState(st) } },
            notice = { msg -> handler.post { compNotice(msg) } })
    }

    /** 電影院模式(看網頁影片 / 我的影片)且在 VR 中:顯示陪看的小慧 */
    private fun updateCompanion() {
        val on = vrMode && !calibrating && renderer.mode == VrRenderer.MODE_CURVE &&
                (screen == SCREEN_WEB || screen == SCREEN_VIDEO)
        if (on != renderer.showCompanion || !on) companion.show(on)
    }

    private fun chooseCompanionVoice() {
        val vs = CinemaMate.VOICES
        val labels = vs.map { CinemaMate.voiceLabel(it) }.toTypedArray()
        val d2 = AlertDialog.Builder(this)
            .setTitle("小慧的聲音(選了會唸一句試聽)")
            .setSingleChoiceItems(labels, vs.indexOf(companion.voice()).coerceAtLeast(0)) { d, k ->
                companion.preview(vs[k])
                d.dismiss()
                showSettings()
            }
            .create()
        d2.setOnDismissListener { hideSystemBars() }
        d2.show()
    }

    /** 小慧的大小 / 高低 / 左右:拉了馬上套用(戴上盒子就看得到),每張照片已自動切到人的範圍 */
    private fun adjustCompanion() {
        val (size0, up0, ang0) = companion.placement()
        var size = size0; var up = up0; var ang = ang0
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 8) }
        fun slider(label: (Int) -> String, min: Int, max: Int, v: Int, set: (Int) -> Unit) {
            val tv = TextView(this).apply { textSize = 17f; text = label(v) }
            val sb = android.widget.SeekBar(this).apply {
                this.max = max - min; progress = v - min
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        tv.text = label(p + min); set(p + min); companion.setPlacement(size, up, ang)
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
                })
            }
            box.addView(tv); box.addView(sb, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 28 })
        }
        slider({ "大小(越大越近):$it%" }, 50, 200, size) { size = it }
        slider({ "高低:" + (if (it > 0) "往上 $it 度" else if (it < 0) "往下 ${-it} 度" else "預設") }, -20, 20, up) { up = it }
        slider({ "在左邊幾度:$it 度(越小越靠近螢幕)" }, 40, 100, ang) { ang = it }
        val dlg = AlertDialog.Builder(this)
            .setTitle("小慧的大小和位置")
            .setView(box)
            .setPositiveButton("好", null)
            .setNeutralButton("恢復預設") { _, _ -> companion.setPlacement(100, 0, 80); toast("已恢復預設") }
            .setNegativeButton("取消") { _, _ -> companion.setPlacement(size0, up0, ang0) }
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private fun showCompanionSettings() {
        val n = companion.photoCount()
        val items = arrayOf(
            "電影院陪看:" + if (companion.enabled) "開(點一下關閉)" else "關(點一下打開)",
            "從相簿選小慧的照片(可選多張,會輪流換姿勢)",
            "改回預設圖片" + if (n > 0) "(目前用自選的 $n 張)" else "(目前就是預設)",
            "清除小慧陪看時記得的事",
        )
        val dlg = AlertDialog.Builder(this)
            .setTitle("電影院陪看(小慧)")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> { prefs.edit().putBoolean("compOn", !companion.enabled).apply(); showSettings() }
                    1 -> {
                        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        @Suppress("DEPRECATION")
                        startActivityForResult(Intent.createChooser(i, "選擇小慧的照片"), REQ_PICK_COMP)
                    }
                    2 -> { companion.clearPhotos(); toast("已改回預設圖片") }
                    3 -> { companion.forget(); toast("已清除") }
                }
            }
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private fun stopChatAudio() {
        tts?.stop()
        recognizer?.cancel()
        handler.removeCallbacks(unmuteBeep)
        unmuteBeep.run()   // 一定要恢復聲音
    }

    private fun askMapsKey() {
        hideKeyboard()
        val et = EditText(this).apply {
            setSingleLine()
            hint = "貼上 Google API 金鑰"
            setText(prefs.getString("mapsKey", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val box = FrameLayout(this).apply { setPadding(48, 24, 48, 0); addView(et) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Google 金鑰(空中遊覽用)")
            .setView(box)
            .setPositiveButton("儲存") { _, _ ->
                prefs.edit().putString("mapsKey", et.text.toString().trim()).apply()
                if (screen == SCREEN_FLIGHT) presentation?.reload()   // 重新載入,讓頁面拿到新金鑰
                if (subScreen && screen == SCREEN_HOME) showSettings()
            }
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    /** Google 地圖拒絕這把金鑰的原因,用白話說明怎麼處理(VR 中不跳出) */
    private fun showMapError(code: String) {
        val why = when (code) {
            "BillingNotEnabledMapError" -> "這把金鑰所屬的 Google Cloud 專案沒有綁定帳單(付款方式)。\n" +
                "街景和 2D 地圖需要綁定帳單才能正常顯示(每月有免費額度)。\n\n" +
                "處理:Google Cloud 控制台 → 帳單 → 把這個專案連結到帳單帳戶。"
            "ApiNotActivatedMapError" -> "這把金鑰的專案沒有啟用「Maps JavaScript API」。\n\n" +
                "處理:Google Cloud 控制台 → API 和服務 → 程式庫 → 搜尋 Maps JavaScript API → 啟用。"
            "ApiTargetBlockedMapError" -> "金鑰的「API 限制」沒有包含這個功能需要的 API。\n\n" +
                "處理:Google Cloud 控制台 → API 和服務 → 憑證 → 這把金鑰 → API 限制,勾選 Maps JavaScript API(或先改成不限制)。"
            "RefererNotAllowedMapError" -> "金鑰的「網站限制」不允許這個 App 的網址。\n\n" +
                "處理:金鑰的應用程式限制加入 https://appassets.androidplatform.net/*(或先改成無限制)。"
            "InvalidKeyMapError" -> "金鑰無效,請到設定重新貼上金鑰。"
            "ExpiredKeyMapError" -> "金鑰已過期,請重新產生後貼上。"
            "OverQuotaMapError" -> "超過 Google 地圖的使用額度。"
            else -> "Google 地圖回報錯誤。"
        }
        if (vrMode) { toast("Google 地圖錯誤:$code(退出 VR 後看說明)"); pendingMapError = code; return }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Google 地圖錯誤")
            .setMessage("$why\n\n(錯誤代碼:$code)")
            .setPositiveButton("知道了", null)
            .setNeutralButton("看教學") { _, _ -> showKeyHelp() }
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private var pendingMapError: String? = null

    /** Google 金鑰申請、綁定帳單、設定用量上限的教學(在電腦上照著做比較方便) */
    private fun showKeyHelp() {
        val text = """
一、申請金鑰(約 10 分鐘,建議用電腦)
1. 開 console.cloud.google.com,用 Google 帳號登入。
2. 上方「選取專案」→「新增專案」,名稱隨意(例如 VR遊覽)→ 建立,並切換到這個專案。
3. 左上 ☰ →「API 和服務」→「程式庫」,搜尋並「啟用」:
   ・Maps JavaScript API(2D 地圖、街景)
   ・Map Tiles API(3D 空拍)
4. 「API 和服務」→「憑證」→「建立憑證」→「API 金鑰」,複製金鑰。
5. 點這把金鑰 →「應用程式限制」選「網站」,加入:
   https://appassets.androidplatform.net/*
   「API 限制」勾選上面兩個 API → 儲存。(別人拿到金鑰也不能亂用)
6. 回到本 App:設定 →「Google 金鑰」→ 貼上 → 儲存。

二、綁定帳單(街景、2D 地圖正常顯示需要)
1. ☰ →「帳單」→「連結帳單帳戶」→「建立帳單帳戶」。
2. 國家選台灣,填信用卡資料 → 完成,確認專案已連結到這個帳單帳戶。
3. Google 地圖每個功能每月有免費用量;自己和家人試用通常用不完。實際額度以 Google「Maps Platform 價格」頁面為準。

三、設定用量上限(保證不會被收錢,最重要)
1. ☰ →「API 和服務」→「已啟用的 API 和服務」→ 點「Maps JavaScript API」→「配額與系統限制」。
2. 找名稱有「per day / 每天」的項目(例如每天地圖載入次數、街景載入次數)→ 勾選 →「編輯配額」→ 設成小數字,例如 300 → 送出。
3. 「Map Tiles API」也照同樣方式,每天的上限設小一點(例如 300)。
   超過上限只會當天載不出來,不會繼續計費。
4. 再加一道提醒:☰ →「帳單」→「預算與快訊」→「建立預算」→ 金額填 NT$30 → 50%、90%、100% 寄信通知。
   (預算只會寄信提醒,不會自動停用;真正擋住費用的是第 1~3 步的每天上限)

畫面名稱可能和這裡寫的略有不同,卡住時截圖給開發者看。""".trimIndent()
        val dlg = AlertDialog.Builder(this)
            .setTitle("Google 金鑰教學")
            .setMessage(text)
            .setPositiveButton("設定金鑰") { _, _ -> askMapsKey() }
            .setNegativeButton("關閉", null)
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    // ---------------- 書籤 ----------------

    private class Bookmark(var title: String, var url: String)

    private fun loadBookmarks(): MutableList<Bookmark> {
        val list = mutableListOf<Bookmark>()
        try {
            val a = org.json.JSONArray(prefs.getString("bookmarks", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                list.add(Bookmark(o.optString("t"), o.optString("u")))
            }
        } catch (e: Exception) {}
        return list
    }

    private fun saveBookmarks(list: List<Bookmark>) {
        val a = org.json.JSONArray()
        for (b in list) a.put(org.json.JSONObject().put("t", b.title).put("u", b.url))
        prefs.edit().putString("bookmarks", a.toString()).apply()
    }

    /** 書籤清單:點一下開啟,長按編輯 / 刪除 */
    private fun showBookmarks() {
        hideKeyboard()
        val list = loadBookmarks()
        val names = list.map { it.title.ifBlank { it.url } }.toTypedArray()
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (list.isEmpty()) "書籤(還沒有書籤)" else "書籤(長按可編輯)")
            .setItems(names) { _, i -> openUrl(list[i].url) }
            .setPositiveButton("加入目前網頁") { _, _ ->
                val url = presentation?.currentUrl ?: urlInput.text.toString()
                if (url.isNotBlank()) editBookmark(list, -1, Bookmark(presentation?.currentTitle ?: "", url))
            }
            .setNegativeButton("關閉", null)
            .create()
        dlg.setOnShowListener {
            dlg.listView?.setOnItemLongClickListener { _, _, i, _ ->
                dlg.dismiss()
                editBookmark(list, i, list[i])
                true
            }
        }
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    /** 新增(index = -1)或編輯書籤的名稱與網址 */
    private fun editBookmark(list: MutableList<Bookmark>, index: Int, b: Bookmark) {
        val title = EditText(this).apply { setSingleLine(); hint = "名稱"; setText(b.title) }
        val url = EditText(this).apply {
            setSingleLine(); hint = "網址"; setText(b.url)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(title)
            addView(url)
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (index < 0) "加入書籤" else "編輯書籤")
            .setView(box)
            .setPositiveButton("儲存") { _, _ ->
                val u = url.text.toString().trim()
                if (u.isEmpty()) return@setPositiveButton
                val nb = Bookmark(title.text.toString().trim(), u)
                if (index < 0) list.add(nb) else list[index] = nb
                saveBookmarks(list)
            }
            .setNegativeButton("取消", null)
        if (index >= 0) builder.setNeutralButton("刪除") { _, _ ->
            list.removeAt(index)
            saveBookmarks(list)
        }
        val dlg = builder.create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private fun showKeyboard() {
        urlInput.requestFocus()
        urlInput.post {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(urlInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlInput.windowToken, 0)
        urlInput.clearFocus()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // ---------------- 虛擬螢幕 ----------------

    private fun attachSurface(st: SurfaceTexture) {
        val surface = Surface(st)
        displaySurface = surface
        virtualDisplay?.let { it.surface = surface; return }
        createDisplay(pendingUrl ?: "about:blank", -1.0)   // 開啟 App 先到首頁(網頁先空白)
        pendingUrl = null
    }

    /** 建立虛擬螢幕與上面的網頁(私有虛擬螢幕:只顯示本 App 內容,不需要螢幕錄製權限) */
    private fun createDisplay(url: String, resumeAt: Double) {
        val surface = displaySurface ?: return
        val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val vd = dm.createVirtualDisplay(
            "vr-web", srcW, srcH, QUALITY_DPI[quality], surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        )
        virtualDisplay = vd
        presentation = WebPresentation(this, vd.display, pageW, pageH).also {
            it.adBlock = prefs.getBoolean("adBlock", true)
            it.appKey = { prefs.getString("mapsKey", "") ?: "" }
            it.onAppCommand = { cmd ->
                when (cmd) {
                    "key" -> askMapsKey()
                    "keyhelp" -> showKeyHelp()
                    else -> if (cmd.startsWith("deovr")) cmd.removePrefix("deovr").toIntOrNull()?.let { openDeoVrItem(it) }
                }
            }
            it.onDeoVrLink = { link -> handler.post { openDeoVrLink(link) } }
            it.onMapError = { code -> handler.post { showMapError(code) } }
            it.onRendererGone = { url, crashed -> handler.post { onWebCrashed(url, crashed) } }
            it.onUrlChanged = { url -> refreshCropSoon(); checkYouTubeVr(url); onDeoVrUrl(url) }
            it.onFullscreen = { on -> onWebFullscreen(on) }
            it.show()
            it.loadUrl(url, resumeAt)
        }
    }

    /**
     * 切換畫質:Android 的網頁視窗不支援直接改解析度,
     * 所以重建虛擬螢幕並重新載入目前網頁,載入後跳回原本的播放位置。
     */
    private fun setQuality(q: Int) {
        if (q == quality) return
        quality = q
        prefs.edit().putInt("quality2", q).apply()
        srcW = QUALITY_W[q]
        srcH = QUALITY_W[q]
        updatePageSize()
        recreateWeb()
    }

    /** 重建虛擬螢幕與網頁(換畫質 / 瀏覽器身分),回到目前網頁與播放位置 */
    private fun recreateWeb() {
        val p = presentation ?: return recreateWeb("about:blank", -1.0)
        // 先問網頁目前播放到哪裡,重新載入後跳回去
        p.videoStatus { st -> recreateWeb(p.currentUrl ?: "about:blank", st?.current ?: -1.0) }
    }

    /**
     * 網頁被系統關掉(記憶體不足):重建網頁回到原本的網址和播放位置,App 不閃退。
     * App 在背景時(例如切到 YouTube App)系統本來就會先關掉背景的網頁,這不算問題:
     * 不記錄、不提示,等回到 App 再重新載入。空白頁被關掉什麼都不用做(使用者回報的紀錄大多是這兩種)
     */
    private var lastCrashAt = 0L
    private var appVisible = false
    private var pendingRecover: Pair<String, Double>? = null
    // 最近一次知道的影片位置(每 5 秒記一次),網頁被關掉後重新載入時接回去
    private var lastPosUrl: String? = null
    private var lastPos = -1.0
    private var lastPosAt = 0L

    private fun rememberVideoPos() {
        val now = SystemClock.uptimeMillis()
        if (now - lastPosAt < 5000) return
        lastPosAt = now
        val p = presentation ?: return
        val url = p.currentUrl ?: return
        if (url == "about:blank") return
        p.videoStatus { st ->
            if (st != null && st.current > 1) {
                lastPosUrl = url; lastPos = st.current
                if (screen == SCREEN_VIDEO) saveVideoPos(st.current, st.duration)
            }
        }
    }

    private fun onWebCrashed(url: String?, crashed: Boolean) {
        val blank = url.isNullOrEmpty() || url == "about:blank"
        val pos = if (!blank && url == lastPosUrl) lastPos else -1.0
        if (!crashed && (blank || !appVisible)) {
            if (blank) recreateWeb("about:blank", -1.0)
            else pendingRecover = url!! to pos   // 回到 App 時再載入(onResume)
            return
        }
        val now = SystemClock.uptimeMillis()
        val again = now - lastCrashAt < 60_000
        lastCrashAt = now
        // 記下當時手機剩多少記憶體,分辨是真的不夠還是網頁自己當掉
        val mem = try {
            val mi = android.app.ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(mi)
            "手機剩餘記憶體:${mi.availMem / 1048576}MB / ${mi.totalMem / 1048576}MB${if (mi.lowMemory) "(偏低)" else ""}"
        } catch (e: Throwable) { "" }
        logEvent(if (crashed) "網頁自己當掉" else "網頁被系統關掉(記憶體不足)", "網址:" + (url ?: "") + "\n" + mem)
        if (vrMode) setVr(false)
        // 一分鐘內又被關掉:先停在空白頁,避免一直重開
        recreateWeb(if (again) "about:blank" else (url ?: "about:blank"), if (again) -1.0 else pos)
        val tip = if (quality >= QUALITY_4K) "建議到設定把畫質改成 1440p。" else "可以關掉其他 App 再試。"
        toast("手機記憶體不足,網頁被系統關掉,已重新載入。$tip")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 手機記憶體很緊時提醒(4K 畫質最吃記憶體)
        @Suppress("DEPRECATION")
        if (level == TRIM_MEMORY_RUNNING_CRITICAL && quality >= QUALITY_4K && !memTipShown) {
            memTipShown = true
            toast("手機記憶體快不夠了,建議把畫質改成 1440p")
        }
    }
    private var memTipShown = false

    private fun recreateWeb(url: String, at: Double) {
        val q = quality
        presentation?.release()
        presentation?.dismiss()
        virtualDisplay?.release()
        presentation = null
        virtualDisplay = null
        renderer.setBufferSize(srcW, srcH)
        renderer.useMipmap = q >= QUALITY_4K
        createDisplay(url, at)
    }

    // ---------------- 定時檢查 ----------------

    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            if (screen == SCREEN_WEB || screen == SCREEN_VIDEO) rememberVideoPos()
            val p = presentation
            if (p != null) {
                if (screen == SCREEN_FLIGHT) sendFlightConfig()
                if (vrMode && !menuOpen && !calibrating) checkVideoEnd()          // 影片播完:跳出重播 / 回到網頁 / 離開 VR
                if (!vrMode && screen == SCREEN_WEB) {
                    // 網頁捲到最上面才顯示網址列
                    p.scrollTop { y ->
                        lastScrollY = y
                        if (y < barScrollY) barScrollY = y
                        if (barShown && y > 4f && y > barScrollY + 40f && !urlInput.hasFocus()) {   // 往下捲就收起網址列
                            barShown = false
                            updateTopBar()
                        }
                    }
                }
                // VR 中換了影片(或從網頁回到影片):套用那部影片記住的模式和調整,沒有就自動判斷
                if (vrMode && !calibrating && !webCursor && screen != SCREEN_FLIGHT) {
                    val k = videoKey()
                    if (k != null && k != modeDoneKey && SystemClock.uptimeMillis() - lastModeTry >= 1500) {
                        lastModeTry = SystemClock.uptimeMillis()
                        applyVideoMode(p)
                    }
                }
                if (vrMode && !calibrating) autoAdjust(p)
                if (vrMode && webCursor && !menuOpen) p.scrollTop { y -> lastScrollY = y }   // 工具列:要知道網頁是否在最上面
                val now = SystemClock.uptimeMillis()
                // 影片位置穩定(連續 3 次沒變)後改成約 2 秒查一次,減少打擾網頁播放(會造成每隔幾秒頓一下)
                val rectEvery = if (rectStable >= 3) RECT_SLOW_MS else 0L
                if (renderer.vrMode && renderer.mode != VrRenderer.MODE_2D && now - lastRectAt >= rectEvery) {
                    lastRectAt = now
                    // 找出影片在網頁中的位置,VR 畫面只取影片本身
                    // YouTube 環顧:取整個播放器(畫面由 YouTube 自己轉好)
                    p.videoRect(renderer.mode == VrRenderer.MODE_YT) { r ->
                        val c = toCrop(r)
                        val old = renderer.crop
                        val same = (0..3).all { abs(c[it] - old[it]) < 0.002f }
                        rectStable = if (same) rectStable + 1 else 0
                        if (!same) { renderer.crop = c; redraw() }
                    }
                }
                // 擋廣告:主畫面出現「跳過廣告」按鈕就按下(網頁瀏覽才需要)
                if (screen == SCREEN_WEB && now - lastSkipAt >= 1500) {
                    lastSkipAt = now
                    p.tapSkipButton()
                }
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private var lastRectAt = 0L
    private var rectStable = 0      // 影片位置連續幾次沒變
    private var lastSkipAt = 0L

    /** 換模式、進出 VR、換網頁後要馬上重新找影片位置 */
    private fun refreshCropSoon() { rectStable = 0; lastRectAt = 0L }

    /** 網頁回報的影片位置(y 向下)→ 渲染用的 [x, y, 寬, 高](y 向上);找不到影片 = 整頁 */
    private fun toCrop(r: FloatArray?): FloatArray {
        if (r == null) return floatArrayOf(0f, 0f, 1f, 1f)
        // 影片捲到畫面邊緣(或外面)時位置會接近 1,要留至少 0.05 的寬高,否則範圍不成立而閃退
        val x = r[0].coerceIn(0f, 0.95f)
        val y = r[1].coerceIn(0f, 0.95f)
        val w = r[2].coerceIn(0.05f, 1f - x)
        val h = r[3].coerceIn(0.05f, 1f - y)
        return floatArrayOf(x, 1f - y - h, w, h)
    }

    // ---------------- 模式切換 ----------------

    private var pendingVr = false
    private var lastModeTry = 0L
    private var pausedForRotate = false   // 直式進 VR:轉橫式前暫停了影片
    private var skipRotate = false
    @Volatile private var resumeAfterCenter = false   // 進 VR 時暫停的影片,置中倒數完再繼續

    private fun setVr(on: Boolean) {
        // 直式直接進 VR 會錯亂(手機轉向和網頁重新排版同時發生):
        // 影片先暫停,先轉成橫式、等網頁排好,再進 VR(和橫式進 VR 一樣)
        if (on && !vrMode && pendingVr && !skipRotate) return   // 正在轉橫式,再按一次 VR 不重複
        if (on && !vrMode && !skipRotate &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            pendingVr = true
            pausedForRotate = false
            if (screen == SCREEN_WEB || screen == SCREEN_VIDEO) presentation?.videoStatus { st ->
                if (st != null && !st.paused && pendingVr) { presentation?.pauseAll(); pausedForRotate = true }
            }
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            // 2.5 秒還沒轉好(系統不讓轉):不再等,直接進 VR
            handler.postDelayed({
                if (pendingVr) { pendingVr = false; skipRotate = true; setVr(true); skipRotate = false }
            }, 2500)
            return
        }
        pendingVr = false
        resetAuto()
        refreshCropSoon()
        if (!on) { stopWebCursor(); resumeAfterCenter = false }
        if (!on && calibrating) {   // 檢測中離開 VR(不是按完成):當成取消
            calibrating = false
            renderer.calib = false
            renderer.calibFrame = false
            renderer.releaseCalib()
            renderer.distortion2 = prefs.getFloat("k2", 0f)   // 不在模式設定裡,自己恢復
            handler.post { applySettings() }
        }
        endShown = false
        presentation?.endGuard(on && screen != SCREEN_FLIGHT)
        vrMode = on
        applyVrBrightness()
        renderer.vrMode = on
        renderer.showCursor = false
        setMenu(false)
        // VR 一律橫式;離開 VR 後跟著手機方向
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                               else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        updatePageSize()
        updateRenderScale()
        updateTopBar()
        menu.buttons = when (screen) {
            SCREEN_FLIGHT -> VrMenu.FLIGHT_BUTTONS
            SCREEN_WEB -> VrMenu.WEB_VIDEO_BUTTONS
            else -> VrMenu.VIDEO_BUTTONS
        }
        sendFlightConfig()   // 空中遊覽:告訴網頁現在是 VR(轉頭看)還是 2D(手勢)
        menu.infoText = null
        reverseLandscape = displayRotation() == Surface.ROTATION_270
        needLevelRef = true
        needBase = true
        centerDown = 0f
        recenterAt = 0L
        renderer.showHud = false
        hideKeyboard()
        hideSystemBars()
        if (!on) presentation?.let { p ->
            when {
                // 一般影片在全螢幕中:離開全螢幕、停在目前的時間點(和 VR 播放器一樣回到網頁)
                screen == SCREEN_WEB && p.isFullscreen -> { p.exitFullscreen(); p.pauseAll() }
            }
        }
        if (!on) pendingMapError?.let { code -> pendingMapError = null; handler.post { showMapError(code) } }
        if (on && calibrating) {
            calLastAt = SystemClock.uptimeMillis()
        } else if (on) {
            if (!prefs.getBoolean("calibrated", false) && !calTipShown) {
                calTipShown = true
                toast("建議先到「設定 → VR 檢測」,調好左右間距和鏡片")
            }
            // 影片正在播:先暫停,置中倒數完再繼續播(倒數時不會錯過內容)
            resumeAfterCenter = false
            val wasPlaying = pausedForRotate   // 轉橫式時暫停的影片,置中後也要繼續
            pausedForRotate = false
            if (screen == SCREEN_WEB || screen == SCREEN_VIDEO) presentation?.videoStatus { st ->
                if (st != null && (!st.paused || wasPlaying) && vrMode) { presentation?.pauseAll(); resumeAfterCenter = true }
            }
            autoDetectMode()
            maybeOpenDeoVr(presentation?.currentUrl)
            startRecenterCountdown(ENTER_DELAY_MS)   // 倒數時把手機放進盒子、看正前方
        }
        updateCompanion()
        redraw()
    }

    /**
     * 依影片比例猜格式:約 2:1 → VR180(左右兩個半球),約 1:1 → 上下VR;
     * 其他比例若原本是球面模式就回到 2D,否則維持(2D / 左右3D 看不出來)。猜錯可用面板「模式」改。
     */
    private fun autoDetectMode() {
        val p = presentation ?: return
        // 空中遊覽:轉頭控制 3D 地圖看的方向(用環顧模式,整頁顯示)
        if (screen == SCREEN_FLIGHT) {
            if (renderer.mode != VrRenderer.MODE_YT) setMode(VrRenderer.MODE_YT)
            handler.postDelayed({ if (vrMode) showMessage("移動頭部體驗", "", 2500) }, ENTER_DELAY_MS + 300)
            return
        }
        // YouTube 的 360 / VR180 影片 → 環顧(轉頭控制 YouTube 看的方向)
        // 先在背景直接問 YouTube 這部影片的格式(最準);問不到再從網頁裡判斷
        modeDoneKey = null
        tryKey = null
        applyVideoMode(p)
        // YouTube 的 VR 影片:App 裡只能平面看,提醒按全螢幕會改用 YouTube App
        if (screen == SCREEN_WEB && ytVrVideo) handler.postDelayed({
            if (vrMode) showMessage("VR 影片", "退出 VR 後按全螢幕,改用 YouTube App", 3500)
        }, ENTER_DELAY_MS + 300)
    }

    // ---------------- YouTube 影片格式 ----------------

    private val projCache = HashMap<String, String>()

    /** 網址中的 YouTube 影片編號;不是影片頁回傳 null */
    private fun youtubeId(url: String?): String? {
        if (!WebPresentation.isYouTube(url)) return null
        val u = Uri.parse(url)
        u.getQueryParameter("v")?.let { return it }
        val seg = u.pathSegments
        if (u.host == "youtu.be") return seg.firstOrNull()
        if (seg.size >= 2 && seg[0] in listOf("shorts", "embed", "live")) return seg[1]
        return null
    }

    /**
     * 背景向 YouTube 查影片格式:"MESH" = VR180、"EQUIRECTANGULAR" = 360、"" = 一般影片;
     * 查不到(沒網路等)回傳 null。結果會記住,同一部影片只查一次。
     */
    private fun youtubeProjection(url: String?, cb: (String?) -> Unit) {
        val id = youtubeId(url) ?: return cb("")
        projCache[id]?.let { return cb(it) }
        Thread {
            val r = try {
                val c = java.net.URL("https://www.youtube.com/watch?v=" + Uri.encode(id) + "&hl=en")
                    .openConnection() as java.net.HttpURLConnection
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                c.setRequestProperty("Accept-Language", "en")
                c.connectTimeout = 10000
                c.readTimeout = 15000
                val html = c.inputStream.bufferedReader().use { it.readText() }
                if (!html.contains("\"streamingData\"")) null   // 沒拿到播放資料,改用網頁判斷
                else Regex("\"projectionType\":\"(\\w+)\"").findAll(html)
                    .map { it.groupValues[1] }.firstOrNull { it != "RECTANGULAR" } ?: ""
            } catch (e: Exception) { null }
            handler.post {
                if (r != null) projCache[id] = r
                cb(r)
            }
        }.start()
    }

    /**
     * 網址換了:如果是 YouTube 的 360 / VR180 影片,網址列出現「VR 播放器」按鈕(自己按才開)。
     * 全螢幕不再自動轉向或切換,和一般瀏覽器一樣。
     */
    private fun checkYouTubeVr(url: String?) {
        val id = youtubeId(url)
        if (id == null) {
            ytVrVideo = false
            return
        }
        fun apply(proj: String?) {
            if (youtubeId(presentation?.currentUrl) != id) return   // 已經換到別的網頁
            val vr = !proj.isNullOrEmpty()
            if (vr == ytVrVideo) return
            ytVrVideo = vr
            if (vr && screen == SCREEN_WEB && !vrMode) toast("這是 VR 影片:按全螢幕會改用 YouTube App 播放")
        }
        // 先在背景問 YouTube(最準);問不到(沒網路等)等網頁載入後從網頁裡判斷
        youtubeProjection(url) { proj ->
            if (proj != null) apply(proj)
            else handler.postDelayed({ presentation?.youtubeSpherical { apply(it) } }, 3000)
        }
    }

    /**
     * 網頁影片按全螢幕:YouTube 的 360 / VR180 影片改用 YouTube App 播放
     * (App 裡的 YouTube 網頁播放器轉動範圍受限);其他影片照一般瀏覽器全螢幕
     */
    private fun onWebFullscreen(on: Boolean) {
        refreshCropSoon()
        val p = presentation ?: return
        // VR 中用紅點點開影片的全螢幕:結束網頁操作,回到看影片
        if (on && vrMode && webCursor) {
            stopWebCursor()
            endShown = false
            handler.postDelayed({ if (vrMode) autoDetectMode() }, 600)
            return
        }
        if (!on || vrMode || screen != SCREEN_WEB) return
        val url = p.currentUrl
        val id = youtubeId(url) ?: return
        youtubeProjection(url) { proj ->
            if (proj.isNullOrEmpty() || !p.isFullscreen || vrMode || youtubeId(p.currentUrl) != id) return@youtubeProjection
            // 剛交給 YouTube App 又馬上觸發(例如回來時網頁還在全螢幕)就不重複開
            val now = SystemClock.uptimeMillis()
            if (now - lastYtAppAt < 3000) return@youtubeProjection
            lastYtAppAt = now
            openInYouTubeApp(p, id)
        }
    }

    private var lastYtAppAt = 0L

    /**
     * 用 YouTube App 從目前的時間點全螢幕播放(App 裡的影片離開全螢幕並暫停)。
     * 也請 YouTube App 播完就關閉,回到這個 App(要看 YouTube App 的版本支不支援)
     */
    private fun openInYouTubeApp(p: WebPresentation, id: String) {
        p.videoStatus { st ->
            val t = (st?.current ?: 0.0).toInt()
            val uri = Uri.parse("https://www.youtube.com/watch?v=" + Uri.encode(id) + if (t > 0) "&t=${t}s" else "")
            val intent = Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.youtube")
                .putExtra("force_fullscreen", true)
                .putExtra("finish_on_ended", true)
            // 用「等結果」的方式開啟:YouTube App 會開在這個 App 的同一疊畫面裡,關閉後回到這裡
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_YOUTUBE)
            } catch (e: Exception) {
                toast("找不到 YouTube App")
                return@videoStatus
            }
            // 網頁離開全螢幕(請網頁自己離開,之後還能再全螢幕)並暫停
            p.exitFullscreen()
            p.pauseAll()
        }
    }

    private fun detectByAspect(p: WebPresentation) {
        // DeoVR 影片:網站有寫格式(魚眼和 VR180 比例一樣,不能用比例猜)
        if (DeoVr.isPlayer(p.currentUrl) && deovrMode >= 0) {
            modeDoneKey = videoKey()
            if (renderer.mode != deovrMode) setMode(deovrMode)
            renderer.viewAngle = deovrAngle
            return
        }
        val key = videoKey()
        val local = localFormat()
        if (local != null) {
            modeDoneKey = key
            if (local.mode != renderer.mode) setMode(local.mode)
            renderer.viewAngle = local.angle
            return
        }
        p.videoSize { w, h ->
            if (w <= 0 || h <= 0 || videoKey() != key || modeDoneKey == key && key != null) return@videoSize
            modeDoneKey = key
            renderer.viewAngle = 0f
            // 看不出來的(一般 16:9):用平常看影片的模式(上次自己選的 2D / 電影院;沒開「每部影片記住」時也包括左右3D)
            val usual = prefs.getInt("mode", VrRenderer.MODE_2D)
            val ok = usual == VrRenderer.MODE_2D || usual == VrRenderer.MODE_CURVE || (usual == VrRenderer.MODE_SBS && !perVideoOn())
            val m = VideoFormat.fromRatio(w.toFloat() / h)?.mode ?: if (ok) usual else VrRenderer.MODE_2D
            if (m != renderer.mode) setMode(m)
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation ?: Surface.ROTATION_90
        else windowManager.defaultDisplay.rotation
    } catch (e: Exception) {
        // 少數裝置/環境拿不到 display 時,不要讓 App 閃退
        try { windowManager.defaultDisplay.rotation } catch (e2: Exception) { Surface.ROTATION_90 }
    }

    // ---------------- 觸控 ----------------

    private fun setupGestures() {
        gesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onSelect(); return true }
            override fun onDoubleTap(e: MotionEvent) = true
            override fun onLongPress(e: MotionEvent) { recenter = true }
        })

        glView.setOnTouchListener { _, ev ->
            if (vrMode) gesture.onTouchEvent(ev) else forward2D(ev)
            true
        }
    }

    /** 2D 模式:把每根手指的座標換算成虛擬螢幕座標,直接操作網頁(雙指可縮放) */
    private fun forward2D(ev: MotionEvent) {
        val action = ev.actionMasked
        val r = renderer.fitRect(glView.width.toFloat(), glView.height.toFloat())
        val n = ev.pointerCount
        val props = Array(n) { MotionEvent.PointerProperties().also { p -> ev.getPointerProperties(it, p) } }
        val coords = Array(n) { i ->
            MotionEvent.PointerCoords().also { c ->
                ev.getPointerCoords(i, c)
                c.x = (c.x - r[0]) / r[2] * pageW
                c.y = (c.y - r[1]) / r[3] * pageH
            }
        }
        val x = coords[0].x
        val y = coords[0].y
        val e = MotionEvent.obtain(ev.downTime, ev.eventTime, ev.action, n, props, coords,
            ev.metaState, ev.buttonState, 1f, 1f, ev.deviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        presentation?.dispatchTouch(e)
        e.recycle()
        if (n > 1) return   // 雙指縮放時不做下面的單指判斷

        // 網頁已在最上面時再往下拉 → 叫出網址列(不會一捲到頂就擋住網頁)
        if (action == MotionEvent.ACTION_DOWN) downScrollY = lastScrollY
        // 影片全螢幕時:從螢幕上半部往下拉就叫出來(下面的網頁不一定在最上面)
        val full = presentation?.isFullscreen == true
        if (action == MotionEvent.ACTION_MOVE && !barShown && ev.y - downY > PULL_SHOW_PX &&
            ((downScrollY <= 4f && lastScrollY <= 4f) || (full && downY < glView.height / 2f))) {
            showBar()
        }

        // 點一下(不是滑動)網頁文字框 → 跳出輸入視窗,用手機鍵盤打字
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.x; downY = ev.y; downAt = ev.eventTime
        } else if (action == MotionEvent.ACTION_UP &&
            abs(ev.x - downX) < 30 && abs(ev.y - downY) < 30 && ev.eventTime - downAt < 600) {
            handler.postDelayed({
                if (vrMode || inputDialog?.isShowing == true) return@postDelayed
                presentation?.inputAt(x, y) { value, hint, password -> askWebInput(value, hint, password) }
            }, 250)
        }
    }

    private fun askWebInput(value: String, hint: String, password: Boolean) {
        if (vrMode || inputDialog?.isShowing == true) return
        val et = EditText(this).apply {
            setSingleLine()
            setText(value)
            setSelection(text.length)
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or
                    (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        val box = FrameLayout(this).apply {
            setPadding(48, 24, 48, 0)
            addView(et)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("輸入文字")
            .setView(box)
            .setPositiveButton("送出") { _, _ -> presentation?.setInputText(et.text.toString(), true) }
            .setNeutralButton("只填入") { _, _ -> presentation?.setInputText(et.text.toString(), false) }
            .setNegativeButton("取消", null)
            .create()
        et.setOnEditorActionListener { _, _, _ ->
            presentation?.setInputText(et.text.toString(), true)
            dlg.dismiss()
            true
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dlg.setOnDismissListener { hideSystemBars() }
        inputDialog = dlg
        dlg.show()
        et.requestFocus()
    }

    /** VR 模式點一下螢幕 / 按遙控器確認鍵 */
    private fun onSelect() {
        if (calibrating) { calibNext(); return }
        when {
            menuOpen -> if (menu.hover != VrMenu.NONE) activate(menu.hover)
            else -> presentation?.togglePlay()      // 沒開面板時點一下 = 播放/暫停
        }
    }

    // ---------------- 藍牙拍照遙控器(AB Shutter 這類,兩顆按鈕)----------------
    // 對手機來說是藍牙鍵盤:大顆(iOS)多半送「音量+」,小顆(Android)多半送 Enter(也有送音量+的)。
    // VR 中(2.0.194 使用者重新指定):大顆按一下 = 拍盒子兩下(點選 / 播放暫停),大顆按住(遙控器會一直連點)= 一直快轉;
    // 小顆按一下 = 置中,小顆按住 = 叫出 / 收起面板(頭轉離面板就自動收起)。
    // 按一下和按住的分辨在 RemoteKeys:會記住遙控器按住時的習慣,只等剛好分得出來的時間。
    // 先大後小、小顆按住跟小慧說話 2.0.194 拿掉(不好辨別)。
    // 兩顆送的一樣:按一下點選、兩下面板、三下置中。
    // 只攔遙控器;手機自己的音量鍵照常。小米 9 上這種遙控器 InputDevice.isExternal 是 false(使用者回報),
    // 所以看裝置名稱:手機本身的按鍵叫 gpio-keys / qpnp_pon 這類,設定時記下遙控器的名稱(prefs remoteName)
    // 用預設對應(大顆 = 音量+、小顆 = Enter;使用者的 i Shutter 就是這樣)。設定頁的設定 / 測試頁 2.0.190 拿掉了
    // (使用者說沒作用);prefs remoteBig / remoteSmall 以前設過的照樣有效
    private var menuByButton = false     // 面板是遙控器叫出的(不用低頭;頭轉離面板才關)
    private var menuOutSince = 0L         // 頭轉離遙控器叫出的面板的時間(0 = 還在面板上)
    private var menuTiltRef = 0f          // 叫出時的低頭角度(紅點上下以此為中心)
    private var remoteFfAt = 0L
    private var remoteCount = 0           // 兩顆送一樣的遙控器:連按幾下
    private var remoteUndo: (() -> Unit)? = null     // 發現是按住時,把先做的那一下還原
    private var remoteDevice: String? = null         // learned 是哪一個遙控器的
    private val remoteFlush = Runnable {
        val n = remoteCount
        remoteCount = 0
        when { n >= 3 -> remoteRecenter(); n == 2 -> remotePanel(); n == 1 -> remoteClick(SystemClock.uptimeMillis()) }
    }
    private val remoteTimer = Runnable { remoteKeys.onTimer(SystemClock.uptimeMillis()) }

    private fun remoteRecenter() { buzz(); startRecenterCountdown() }

    /** 分辨按一下 / 按住在 RemoteKeys;這裡是各自要做的事 */
    private val remoteKeys: RemoteKeys = RemoteKeys(object : RemoteKeys.Host {
        override fun tap(key: Int, at: Long) {
            remoteUndo = null
            if (!vrMode) return
            if (key == remoteBig()) {
                val playing = !menuOpen && !webCursor && !calibrating && (screen == SCREEN_WEB || screen == SCREEN_VIDEO)
                val talk = renderer.showCompanion && (lastAz < -0.45f || companion.speaking || companion.listening)
                remoteClick(at)
                // 播放 / 暫停可以再切回來;按面板按鈕、點網頁不能還原(按住在那裡也沒有作用)
                if (playing && !talk) remoteUndo = { presentation?.togglePlay() }
            } else if (!menuOpen && !calibrating) {
                // 按按鈕時頭已經看著正前方,不用倒數。發現是按住也不還原:還原看起來像置中兩次
                buzz()
                recenter = true
            } else remoteRecenter()
        }
        override fun undo(key: Int) { remoteUndo?.invoke(); remoteUndo = null }
        override fun hold(key: Int, first: Boolean) { if (vrMode) remoteHoldStep(key, first) }
        // 面板開著 / 檢測中的小顆:等確定不是按住(按住 = 收起面板)
        override fun canEarly(key: Int) = key == remoteBig() || (!menuOpen && !calibrating)
        override fun quickTaps() = menuOpen || webCursor || calibrating
        override fun timer(delay: Long) {
            handler.removeCallbacks(remoteTimer)
            if (delay >= 0) handler.postDelayed(remoteTimer, delay)
        }
        override fun learned(value: Int) { prefs.edit().putInt("remoteHold:$remoteDevice", value).apply() }
    })

    /** 按住的每一下:大顆 = 一直快轉(每 0.5 秒 10 秒);小顆 = 叫出 / 收起面板(按住一次只做一次) */
    private fun remoteHoldStep(key: Int, first: Boolean) {
        if (key == remoteBig()) {
            val now = SystemClock.uptimeMillis()
            if (first || now - remoteFfAt >= REMOTE_FF_MS) {
                remoteFfAt = now
                if (screen == SCREEN_FLIGHT || webCursor) return
                presentation?.seekBy(10)
                showMessage("快轉 ▶▶", "", 900)
            }
        } else if (first) remotePanel()
    }

    private fun remoteBig() = prefs.getInt("remoteBig", KeyEvent.KEYCODE_VOLUME_UP)
    private fun remoteSmall() = prefs.getInt("remoteSmall", KeyEvent.KEYCODE_ENTER)

    /** 手機本身的按鍵 / 感應器(音量鍵、電源鍵、指紋、觸控…)的裝置名稱 */
    private val builtInKeys = Regex("gpio|pon|qpnp|keypad|touch|fingerprint|uinput|hall|hbtp|sec_key|ts_|goodix|fts|synaptics",
        RegexOption.IGNORE_CASE)

    /** 是不是遙控器(不是螢幕鍵盤、不是手機本身的按鍵) */
    private fun isRemoteDevice(dev: android.view.InputDevice?): Boolean {
        if (dev == null || dev.isVirtual) return false
        val name = dev.name ?: ""
        val saved = prefs.getString("remoteName", "") ?: ""
        if (saved.isNotEmpty() && name == saved) return true
        if (Build.VERSION.SDK_INT >= 29 && dev.isExternal) return true
        return name.isNotEmpty() && !builtInKeys.containsMatchIn(name)
    }

    /**
     * VR 中(手機在盒子裡,手機本身的按鍵按不到):小顆的鍵(Enter)一律算遙控器;
     * 大顆的鍵(音量+)除非確定是手機本身的音量鍵(gpio-keys 這類)也算。
     * 2.0.186 只認「外接 / 名稱不像手機按鍵」的裝置,使用者回報小顆連按兩下變成暫停又播放(沒攔到)
     */
    private fun isRemoteKey(e: KeyEvent): Boolean {
        val c = e.keyCode
        val big = remoteBig(); val small = remoteSmall()
        if (c != big && c != small) return false
        if (c == KeyEvent.KEYCODE_ENTER || (c == small && c != KeyEvent.KEYCODE_VOLUME_UP && c != KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        val name = e.device?.name ?: ""
        return !builtInKeys.containsMatchIn(name) || isRemoteDevice(e.device)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (vrMode && isRemoteKey(event)) { onRemoteKey(event); return true }
        return super.dispatchKeyEvent(event)
    }

    /** 遙控器的按鍵:兩顆不同 → RemoteKeys 分辨按一下 / 按住;兩顆一樣 → 數連按幾下 */
    private fun onRemoteKey(e: KeyEvent) {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (remoteBig() == remoteSmall()) {
            if (!down) return
            remoteCount++
            handler.removeCallbacks(remoteFlush)
            handler.postDelayed(remoteFlush, REMOTE_TAP_MS)
            return
        }
        val name = e.device?.name ?: ""
        if (name != remoteDevice) {
            remoteDevice = name
            remoteKeys.learned = prefs.getInt("remoteHold:$name", RemoteKeys.UNKNOWN)
        }
        if (down) remoteKeys.down(e.keyCode, e.repeatCount > 0, SystemClock.uptimeMillis())
        else if (e.action == KeyEvent.ACTION_UP) remoteKeys.up(e.keyCode)
    }

    /** 等於拍盒子兩下(用按下那一刻的紅點位置) */
    private fun remoteClick(at: Long) {
        knockFirstUptime = at
        onBoxDoubleTap()
    }

    /** 叫出 / 收起面板(不用低頭);網頁紅點模式叫出網頁工具列 */
    private fun remotePanel() {
        if (!vrMode || calibrating) return
        if (menuOpen) { setMenu(false); panelArmed = false; return }
        if (webCursor) { openWebBar(); return }
        setMenu(true)
        menuByButton = true
        menuOutSince = 0L
        menuTiltRef = if (VrMenu.lying) -sensorDown else sensorDown
        renderer.cursorX = 0.5f
        renderer.cursorY = (VrMenu.Y0 + VrMenu.Y1) / 2f
    }

    // ---------------- 藍牙搖桿 / 遙控器 ----------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!vrMode) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> presentation?.seekBy(-10)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> presentation?.seekBy(10)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> presentation?.togglePlay()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> onSelect()
            KeyEvent.KEYCODE_DPAD_UP -> changeVolume(AudioManager.ADJUST_RAISE)
            KeyEvent.KEYCODE_DPAD_DOWN -> changeVolume(AudioManager.ADJUST_LOWER)
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            calibrating -> endCalibration(false)       // VR 檢測:取消,不儲存
            vrMode -> setVr(false)
            subScreen -> goHome()                       // 設定 / 我的影片 → 首頁
            screen != SCREEN_HOME -> navBack()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------------- 頭部追蹤 ----------------

    /** 背景執行緒(VR-Sensor):算頭部方向,球面模式直接更新渲染用的矩陣 */
    override fun onSensorChanged(event: SensorEvent) {
        if (!vrMode) return
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) { detectKnock(event); return }
        val r = rot
        SensorManager.getRotationMatrixFromVector(r, event.values)
        // 手機裝置座標軸在世界座標(東、北、上)中的方向
        val xw0 = r[0]; val xw1 = r[3]; val xw2 = r[6]
        val yw0 = r[1]; val yw1 = r[4]; val yw2 = r[7]
        // 橫放、螢幕朝向眼睛:視線 = 裝置 -Z;畫面右 / 上依橫放方向決定
        val f0 = -r[2]; val f1 = -r[5]; val f2 = -r[8]
        val s = if (reverseLandscape) 1f else -1f
        val r0 = s * yw0; val r1 = s * yw1; val r2 = s * yw2
        val u0 = -s * xw0; val u1 = -s * xw1; val u2 = -s * xw2

        if (needLevelRef) {
            // 水平面上、目前面向的方向當正前方
            val yaw = atan2(f0, f1)
            val sy = sin(yaw); val cy = cos(yaw)
            refR[0] = cy; refR[1] = -sy; refR[2] = 0f
            refU[0] = 0f; refU[1] = 0f; refU[2] = 1f
            refF[0] = sy; refF[1] = cy; refF[2] = 0f
            needLevelRef = false
        }
        val at = recenterAt
        if (recenter || (at > 0 && SystemClock.uptimeMillis() >= at)) {
            // 目前頭的完整方向當正前方(躺著看天花板也可以)
            refR[0] = r0; refR[1] = r1; refR[2] = r2
            refU[0] = u0; refU[1] = u1; refU[2] = u2
            refF[0] = f0; refF[1] = f1; refF[2] = f2
            if (needBase) {
                needBase = false
                baseU[0] = u0; baseU[1] = u1; baseU[2] = u2
                centerDown = 0f
            } else centerDown = -asin(dot(baseU, f0, f1, f2).coerceIn(-1f, 1f))
            recenter = false
            recenterAt = 0L
            renderer.showHud = false
            if (screen == SCREEN_FLIGHT) handler.post { presentation?.run("window.vrRecentered&&vrRecentered()") }
            if (resumeAfterCenter) { resumeAfterCenter = false; handler.post { if (vrMode) presentation?.play() } }
            redraw()
        }

        if (VrRenderer.isSphere(renderer.mode) || renderer.isCurved() || renderer.calibSphere) {
            // 相機座標(右、上、前) → 參考座標(右、上、前),直行優先;兩份陣列輪流寫,不產生新物件
            headIdx = 1 - headIdx
            val h = headBuf[headIdx]
            h[0] = dot(refR, r0, r1, r2); h[1] = dot(refU, r0, r1, r2); h[2] = dot(refF, r0, r1, r2)
            h[3] = dot(refR, u0, u1, u2); h[4] = dot(refU, u0, u1, u2); h[5] = dot(refF, u0, u1, u2)
            h[6] = dot(refR, f0, f1, f2); h[7] = dot(refU, f0, f1, f2); h[8] = dot(refF, f0, f1, f2)
            renderer.head = h
            redraw()   // 球面模式畫面跟著頭轉
        }

        // 視線在參考座標中的左右角度與低頭角度,交給主執行緒處理面板
        sensorAz = atan2(dot(refR, f0, f1, f2), dot(refF, f0, f1, f2))
        sensorDown = -asin(dot(refU, f0, f1, f2).coerceIn(-1f, 1f))
        // 頭往右歪時,畫面的「右」會往下:右方向在參考「上」的分量為負
        sensorRoll = -asin(dot(refU, r0, r1, r2).coerceIn(-1f, 1f))
        if (!menuStepPosted) {
            menuStepPosted = true
            handler.post(menuStep)
        }
    }

    /** 主執行緒:依最新的頭部角度開關面板、移動紅點、處理注視 */
    private val menuStep = Runnable {
        menuStepPosted = false
        if (!vrMode) return@Runnable
        val az = sensorAz
        val down = sensorDown
        lastAz = az
        if (calibrating) { calibTick(az, down); return@Runnable }
        // 面板打開時畫面不動,紅點才不會因為網頁忙著轉畫面而亂飄
        if (renderer.mode == VrRenderer.MODE_YT && !menuOpen) youtubeLook(az, down)

        // ---- 影片播完的選單:不用低頭,紅點跟著頭在選單上移動 ----
        if (menuOpen && menu.knockPage) {
            var eYaw = az - menuAz
            if (eYaw > PI) eYaw -= (2 * PI).toFloat()
            if (eYaw < -PI) eYaw += (2 * PI).toFloat()
            val ex = (0.5f + eYaw / MENU_YAW_RANGE * (VrMenu.X1 - VrMenu.X0)).coerceIn(VrMenu.X0, VrMenu.X1)
            val ey = ((VrMenu.Y0 + VrMenu.Y1) / 2f + (down - endDown) / MENU_Y_RANGE * (VrMenu.Y1 - VrMenu.Y0))
                .coerceIn(VrMenu.Y0, VrMenu.Y1)
            smoothCursor(ex, ey)
            updateMenu(SystemClock.uptimeMillis())
            redraw()
            return@Runnable
        }

        // ---- VR 網頁(紅點操作):不叫出面板,抬頭 / 低頭只用來捲動網頁 ----
        if (webCursor && !menuOpen) {
            updateWebCursor(az, down)
            return@Runnable
        }

        // ---- 控制面板:坐姿低頭打開、躺平抬頭打開,回到正前方附近就關閉 ----
        val lying = VrMenu.lying
        val tilt = if (lying) -down else down
        val yt = renderer.mode == VrRenderer.MODE_YT
        val openBase = if (!lying) (if (yt) SIT_OPEN_YT else SIT_OPEN) else if (yt) LIE_OPEN_YT else LIE_OPEN
        // 看影片時往上 / 往下重新置中過:面板留在原來的方位,不會跟著越移越遠
        val moved = (if (lying) -centerDown else centerDown).coerceAtLeast(0f)
        val openAt = (openBase - moved).coerceAtLeast(minOf(OPEN_MIN, openBase))
        val closeAt = openAt * CLOSE_RATIO
        // 遙控器小顆按鈕叫出的面板:不用低頭,紅點以叫出時的頭為中心;
        // 頭轉離面板(紅點超出面板一段)0.5 秒就自動收起
        if (menuOpen && menuByButton) {
            var bYaw = az - menuAz
            if (bYaw > PI) bYaw -= (2 * PI).toFloat()
            if (bYaw < -PI) bYaw += (2 * PI).toFloat()
            val rawX = 0.5f + bYaw / MENU_YAW_RANGE * (VrMenu.X1 - VrMenu.X0)
            val bDir = if (lying) -1f else 1f
            val rawY = (VrMenu.Y0 + VrMenu.Y1) / 2f + bDir * (tilt - menuTiltRef) / MENU_Y_RANGE * (VrMenu.Y1 - VrMenu.Y0)
            val mx = (VrMenu.X1 - VrMenu.X0) * 0.2f
            val my = (VrMenu.Y1 - VrMenu.Y0) * 0.25f
            val now = SystemClock.uptimeMillis()
            if (rawX < VrMenu.X0 - mx || rawX > VrMenu.X1 + mx || rawY < VrMenu.Y0 - my || rawY > VrMenu.Y1 + my) {
                if (menuOutSince == 0L) menuOutSince = now
                else if (now - menuOutSince > 500L) {
                    menuOutSince = 0L
                    setMenu(false)
                    panelArmed = false
                    return@Runnable
                }
            } else menuOutSince = 0L
            smoothCursor(rawX.coerceIn(VrMenu.X0, VrMenu.X1), rawY.coerceIn(VrMenu.Y0, VrMenu.Y1))
            updateMenu(SystemClock.uptimeMillis())
            redraw()
            return@Runnable
        }
        if (!panelArmed && tilt < closeAt) panelArmed = true   // 頭抬回來之後,低頭才會再叫出面板
        if (!menuOpen && tilt > openAt && panelArmed) setMenu(true)
        else if (menuOpen && tilt < closeAt) setMenu(false)
        if (!menuOpen) {
            if (webCursor) updateWebCursor(az, down)
            return@Runnable
        }

        var dYaw = az - menuAz
        if (dYaw > PI) dYaw -= (2 * PI).toFloat()
        if (dYaw < -PI) dYaw += (2 * PI).toFloat()
        val tx = (0.5f + dYaw / MENU_YAW_RANGE * (VrMenu.X1 - VrMenu.X0)).coerceIn(VrMenu.X0, VrMenu.X1)
        // 剛打開時游標在空白列;頭再轉多一點,游標往面板外側(坐姿往下、躺平往上)移動
        val dir = if (lying) -1f else 1f
        val ty = (VrMenu.START_Y + dir * (tilt - openAt) / MENU_Y_RANGE * (VrMenu.Y1 - VrMenu.Y0))
            .coerceIn(VrMenu.Y0, VrMenu.Y1)
        smoothCursor(tx, ty)
        updateMenu(SystemClock.uptimeMillis())
        redraw()
    }

    /** 紅點依經過時間平滑移動,不受感應器頻率影響 */
    private fun smoothCursor(tx: Float, ty: Float) {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastCursorAt).coerceIn(1L, 100L)) / 1000f
        lastCursorAt = now
        val k = 1f - kotlin.math.exp(-dt / CURSOR_TAU)
        renderer.cursorX += (tx - renderer.cursorX) * k
        renderer.cursorY += (ty - renderer.cursorY) * k
    }

    // ---------------- 影片播完選單 / VR 中用紅點操作網頁 ----------------

    private var endShown = false      // 這部影片已經跳出過「播完」選單
    private var endDown = 0f          // 選單打開時的低頭角度(紅點上下以此為中心)
    private var lastEndPoll = 0L

    /** VR 中定時檢查影片是否播完(停在最後):跳出重播 / 回到網頁 / 離開 VR */
    private fun checkVideoEnd() {
        val now = SystemClock.uptimeMillis()
        // 全螢幕看影片時 2 秒查一次就夠(網頁快播完時 endGuard 自己會先停在最後)
        if (now - lastEndPoll < (if (presentation?.isFullscreen == true) 2000 else 700)) return
        lastEndPoll = now
        if (screen != SCREEN_WEB && screen != SCREEN_VIDEO) return
        if (renderer.mode == VrRenderer.MODE_YT || webCursor) return
        val p = presentation ?: return
        p.endGuard(true)   // 新出現的影片也要裝上
        p.videoStatus { st ->
            if (st == null || !vrMode || webCursor) return@videoStatus
            val atEnd = st.paused && st.duration > 5 && st.current >= st.duration - 0.8
            if (!atEnd) { if (st.current < st.duration - 2) endShown = false; return@videoStatus }
            if (endShown || (menuOpen && !menu.endPage)) return@videoStatus
            endShown = true
            openEndPanel()
        }
    }

    private fun openEndPanel() {
        setMenu(true)
        menu.endPage = true
        endDown = sensorDown
        menuAz = lastAz
        renderer.cursorX = 0.5f
        renderer.cursorY = (VrMenu.Y0 + VrMenu.Y1) / 2f
        redrawPanel(force = true)
        showMessage("影片播完了", "看著圖示,拍盒子兩下", 3000)
    }

    // VR 中操作網頁:紅點跟著頭,碰到上下邊緣捲動,快速拍盒子兩下 = 點選
    private var webCursor = false
    private var panelArmed = true   // 從面板按「網頁」後先不要馬上又叫出面板
    private var webRefAz = 0f
    private var webRefDown = 0f
    private var lastScrollAt = 0L

    private var webZoom = 1f        // VR 網頁的放大倍率(1 = 整頁剛好塞滿單眼畫面;記在 prefs webZoom)
    private var edgeSince = 0L      // 紅點停在邊緣多久了(停一下才開始捲動,避免一靠近就動)

    private fun startWebCursor() {
        webCursor = true
        modeDoneKey = null   // 回到影片時重新套用那部影片的模式
        tryKey = null
        webZoom = prefs.getFloat("webZoom", WEB_ZOOM_DEFAULT).coerceIn(WEB_ZOOM_MIN, WEB_ZOOM_MAX)
        renderer.zoom = webZoom
        renderer.panX = 0f
        webRefAz = 0f      // 紅點中心 = 正前方(從面板低頭選的時候,頭抬回來紅點就在中間)
        webRefDown = 0f
        renderer.cursorX = 0.5f
        renderer.cursorY = 0.5f
        renderer.showCursor = true
        showMessage("紅點跟著頭", "上下邊緣捲動・左右邊緣拍兩下縮放", 4000)
        redraw()
    }

    /**
     * 回到網頁後,影片還蓋滿整頁(網站沒有還原自己的全螢幕版面):
     * 1 秒後檢查 → 再請網站離開全螢幕 + 按 Esc → 再 1.2 秒還是一樣就重新載入網頁,停在剛才的秒數
     */
    private fun restoreWebLayout(p: WebPresentation) {
        handler.postDelayed({
            if (!webCursor || presentation !== p) return@postDelayed
            p.videoCoversPage { stuck ->
                if (!stuck || !webCursor) return@videoCoversPage
                p.nudgeExitFullscreen()
                handler.postDelayed({
                    if (!webCursor || presentation !== p) return@postDelayed
                    p.videoCoversPage { still ->
                        if (!still || !webCursor) return@videoCoversPage
                        val url = p.currentUrl ?: return@videoCoversPage
                        p.videoStatus { st ->
                            if (!webCursor) return@videoStatus
                            p.loadUrl(url, st?.current ?: 0.0, play = false)
                            showMessage("重新整理網頁", "影片停在剛才的地方", 2500)
                        }
                    }
                }, 1200)
            }
        }, 1000)
    }

    // ---------------- DeoVR:改用 App 播放器 ----------------

    private var deovrPageUrl: String? = null   // 正在播的 DeoVR 影片原本的網頁
    private var deovrLeftUrl: String? = null   // 剛從播放器回到的網頁(不要又自動打開)
    private var deovrMode = -1                 // 網站寫的格式對應的模式
    private var deovrAngle = 0f
    private var deovrLoading: String? = null

    private fun onDeoVrUrl(url: String?) {
        if (!DeoVr.isPlayer(url)) {
            renderer.viewAngle = 0f
            if (url != deovrLeftUrl) deovrLeftUrl = null
        }
        maybeOpenDeoVr(url)
    }

    /** VR 中在 DeoVR 的影片網頁:讀出原始影片檔和格式,改用 App 播放器播 */
    private fun maybeOpenDeoVr(url: String?) {
        if (!vrMode || screen != SCREEN_WEB || !DeoVr.isVideoPage(url) || url == deovrLeftUrl || url == deovrLoading) return
        val p = presentation ?: return
        val ua = p.webView.settings.userAgentString
        val maxH = prefs.getInt("deovrMaxH", 1080)
        deovrLoading = url
        Thread {
            val info = try { DeoVr.fetch(url!!, ua) } catch (e: Exception) { null }
            val src = info?.let { DeoVr.pick(it.sources, maxH) }
            handler.post {
                deovrLoading = null
                if (!vrMode || presentation !== p || p.currentUrl != url) return@post
                if (info == null) return@post   // 不是影片網頁:照常用網站
                when {
                    src == null -> showMessage("用網站的播放器", "找不到影片檔(可能要會員)", 3000)
                    info.mode == null -> showMessage("${info.formatName}影片", "App 還不支援,用網站的播放器", 3500)
                    else -> playDeoVr(info, url)
                }
            }
        }.start()
    }

    /** 用 App 播放器播一部 DeoVR 格式的影片;backUrl = 按「網頁」/「回到網頁」回去的網頁 */
    private fun playDeoVr(info: DeoVr.Info, backUrl: String?) {
        val p = presentation ?: return
        val src = DeoVr.pick(info.sources, prefs.getInt("deovrMaxH", 1080))
        val mode = info.mode
        when {
            src == null -> deoNote("找不到影片檔", "可能要會員")
            mode == null -> deoNote("${info.formatName}影片", "App 還不支援這種格式")
            else -> {
                deovrPageUrl = backUrl
                deovrMode = mode
                deovrAngle = info.viewAngle.toFloat()
                // 影片檔網址每次不同:用影片網頁的網址當記號,從清單 / JSON 來的用片名
                deovrKey = "D:" + (if (DeoVr.isVideoPage(backUrl)) backUrl else info.title)
                modeDoneKey = videoKey()   // 新網頁載入前不要動模式
                stopWebCursor()
                endShown = false
                p.loadUrl(DeoVr.playerUrl(src, info.title))
                setMode(mode)
                renderer.viewAngle = deovrAngle
                deoNote("App 播放器 ${src.height}p", info.formatName)
            }
        }
    }

    private fun deoNote(line1: String, line2: String) {
        if (vrMode) showMessage(line1, line2, 3000) else toast(if (line2.isEmpty()) line1 else "$line1:$line2")
    }

    // 「用 DeoVR 開啟」的連結(deovr://https://…json,很多 VR 影片網站有):一部影片直接播,清單先列出來
    private var deovrList: List<DeoVr.Item> = emptyList()

    private fun openDeoVrLink(link: String) {
        val target = DeoVr.deeplinkTarget(link) ?: return
        val p = presentation ?: return
        val ua = p.webView.settings.userAgentString
        val back = p.currentUrl
        deoNote("讀取 VR 影片資料…", "")
        Thread {
            val r = try { DeoVr.fetchJson(target, ua) } catch (e: Throwable) { null }
            handler.post {
                if (presentation !== p) return@post
                when (r) {
                    is DeoVr.Info -> playDeoVr(r, back)
                    is List<*> -> {
                        val scenes = r.filterIsInstance<DeoVr.Scene>()
                        if (scenes.isEmpty()) { deoNote("清單是空的", ""); return@post }
                        deovrList = scenes.flatMap { it.items }
                        stopWebCursor()
                        val site = Uri.parse(target).host?.removePrefix("www.") ?: ""
                        p.loadUrl(DeoVr.listPageUrl(scenes, "VR 影片清單 $site"))
                    }
                    else -> deoNote("讀不到影片資料", "可能要先登入網站")
                }
            }
        }.start()
    }

    /** 清單頁點了第 i 部 */
    private fun openDeoVrItem(i: Int) {
        val item = deovrList.getOrNull(i) ?: return
        val p = presentation ?: return
        val back = p.currentUrl
        item.info?.let { playDeoVr(it, back); return }
        val ju = item.jsonUrl ?: return
        val ua = p.webView.settings.userAgentString
        deoNote("讀取影片資料…", "")
        Thread {
            val r = try { DeoVr.fetchJson(ju, ua) } catch (e: Throwable) { null }
            handler.post {
                if (presentation !== p) return@post
                if (r is DeoVr.Info) playDeoVr(r, back) else deoNote("讀不到這部影片", "可能要會員或已下架")
            }
        }.start()
    }

    /** VR 網頁工具列:和播完選單一樣,紅點跟著頭在面板上移動,拍盒子兩下點選 */
    private fun openWebBar() {
        webBarArmed = false
        topHoldSince = 0L
        setMenu(true)
        menu.webBar = true
        endDown = sensorDown
        menuAz = lastAz
        renderer.cursorX = 0.5f
        renderer.cursorY = (VrMenu.Y0 + VrMenu.Y1) / 2f
        redrawPanel(force = true)
        showMessage("工具列", "看著按鈕,拍盒子兩下", 2000)
    }

    private var topHoldSince = 0L      // 網頁在最上面、紅點停在上緣從什麼時候開始
    private var webBarArmed = true     // 工具列收起後,紅點要先離開上緣才能再叫出

    /** VR 網頁放大 / 縮小一段,並記住(下次進網頁、重開 App 都用這個大小) */
    private fun zoomWeb(bigger: Boolean) {
        webZoom = (if (bigger) webZoom * 1.15f else webZoom / 1.15f).coerceIn(WEB_ZOOM_MIN, WEB_ZOOM_MAX)
        prefs.edit().putFloat("webZoom", webZoom).apply()
        renderer.zoom = webZoom
        val m = maxPan(webZoom)
        renderer.panX = renderer.panX.coerceIn(-m, m)
        redraw()
    }

    private fun stopWebCursor() {
        if (!webCursor) return
        webCursor = false
        refreshCropSoon()
        renderer.panX = 0f
        applySettings()   // 回到這個模式原本的畫面大小
        renderer.showCursor = menuOpen
        redraw()
    }

    // 紅點最近的位置(拍盒子會晃到手機,點選時用拍之前的位置)
    private val cursorHist = ArrayDeque<FloatArray>()

    private fun cursorBefore(ms: Long): FloatArray {
        val target = SystemClock.uptimeMillis() - ms
        var best: FloatArray? = null
        for (h in cursorHist) if (h[2] <= target) best = h
        return best ?: floatArrayOf(renderer.cursorX, renderer.cursorY, 0f)
    }

    private fun updateWebCursor(az: Float, down: Float) {
        var dYaw = az - webRefAz
        if (dYaw > PI) dYaw -= (2 * PI).toFloat()
        if (dYaw < -PI) dYaw += (2 * PI).toFloat()
        val tx = (0.5f + dYaw / WEB_YAW_RANGE).coerceIn(0.02f, 0.98f)
        val ty = (0.5f + (down - webRefDown) / WEB_PITCH_RANGE).coerceIn(0.02f, 0.98f)
        smoothCursor(tx, ty)
        renderer.showCursor = true
        cursorHist.addLast(floatArrayOf(renderer.cursorX, renderer.cursorY, SystemClock.uptimeMillis().toFloat()))
        while (cursorHist.size > 120) cursorHist.removeFirst()
        // 紅點貼到最邊緣、停一下(0.35 秒)才動:上 / 下 = 捲動網頁;放大時左 / 右 = 左右移動
        val now = SystemClock.uptimeMillis()
        val cx = renderer.cursorX
        val cy = renderer.cursorY
        val edge = cy < WEB_EDGE || cy > 1f - WEB_EDGE || (webZoom > 1.01f && (cx < WEB_EDGE || cx > 1f - WEB_EDGE))
        // 網頁已經在最上面,紅點還停在上緣 1.5 秒 = 叫出工具列(我的最愛、重新整理、上一頁、離開VR)
        if (cy > 0.2f) webBarArmed = true
        if (cy < WEB_EDGE && lastScrollY <= 2f && webBarArmed) {
            if (topHoldSince == 0L) topHoldSince = now
            else if (now - topHoldSince > WEB_BAR_HOLD_MS) { openWebBar(); return }
        } else topHoldSince = 0L
        if (!edge) edgeSince = 0L
        else if (edgeSince == 0L) edgeSince = now
        if (edge && now - edgeSince > 350 && now - lastScrollAt > 50) {
            lastScrollAt = now
            if (cy < WEB_EDGE || cy > 1f - WEB_EDGE) {
                val px = (pageH * 0.012f).toInt().coerceAtLeast(4)
                presentation?.scrollBy(if (cy < WEB_EDGE) -px else px)
            } else {
                val maxPan = maxPan(webZoom)
                renderer.panX = (renderer.panX + (if (cx > 0.5f) 0.008f else -0.008f)).coerceIn(-maxPan, maxPan)
            }
        }
        redraw()
    }

    // ---------------- 快速拍盒子兩下 = 點選 ----------------

    private val knockGravity = FloatArray(3)
    private var knockInit = false
    private var knockLast = 0L
    private var knockFirst = 0L

    /** 背景執行緒:加速度突然尖峰兩次(間隔 0.12~0.6 秒)= 拍了盒子兩下 */
    private fun detectKnock(e: SensorEvent) {
        val a = e.values
        if (!knockInit) {
            for (i in 0..2) knockGravity[i] = a[i]
            knockInit = true
            return
        }
        var sum = 0f
        for (i in 0..2) {
            knockGravity[i] = 0.9f * knockGravity[i] + 0.1f * a[i]
            val hp = a[i] - knockGravity[i]
            sum += hp * hp
        }
        val t = e.timestamp / 1_000_000L
        if (kotlin.math.sqrt(sum) < knockThreshold || t - knockLast < 90) return
        knockLast = t
        if (t - knockFirst in 120L..600L) {
            knockFirstUptime = SystemClock.uptimeMillis() - (t - knockFirst)
            knockFirst = 0L
            handler.post { onBoxDoubleTap() }
        } else knockFirst = t
    }

    private var knockThreshold = 4f
    @Volatile private var knockFirstUptime = 0L

    private fun onBoxDoubleTap() {
        if (!vrMode) return
        buzz()
        if (calibrating) { calibNext(knockFirstUptime); return }
        val p = presentation ?: return
        if (menuOpen) {   // 面板 / 播完選單:直接按下紅點指著的按鈕
            val t = menu.hover
            if (t != VrMenu.NONE) {
                activate(t)
                dwellDone = true
                menu.dwell = 0f
                redrawPanel(force = true)
            }
            return
        }
        if (webCursor) {
            // 拍盒子兩下大約花 0.3~0.6 秒,手機會跟著晃:用第一下之前的紅點位置
            val pos = cursorBefore(SystemClock.uptimeMillis() - knockFirstUptime + 80)
            val cx = pos[0]
            // 紅點在右邊緣拍兩下 = 放大網頁,左邊緣 = 縮小。
            // 只在紅點貼到最邊(WEB_ZOOM_EDGE)、而且不在最下面 20% 時:影片右下角的全螢幕按鈕要點得到
            if ((cx > 1f - WEB_ZOOM_EDGE || cx < WEB_ZOOM_EDGE) && pos[1] < WEB_ZOOM_MAX_Y) {
                zoomWeb(cx > 0.5f)
                return
            }
            // 網頁:在紅點的位置點一下
            val uv = renderer.pageAt(pos[0], pos[1])
            if (uv[0] in 0f..1f && uv[1] in 0f..1f) p.tap(uv[0] * pageW, uv[1] * pageH)
            return
        }
        if (screen == SCREEN_FLIGHT) { p.run("window.vrKnock&&vrKnock()"); return }   // 空中遊覽 / 街景:轉身或前進
        // 電影院陪看:看向左邊的小慧拍兩下 = 跟她說話(她在說話時 = 打斷)
        if (renderer.showCompanion && (lastAz < -0.45f || companion.speaking || companion.listening)) { companion.talk(); return }
        if (screen == SCREEN_WEB || screen == SCREEN_VIDEO) p.togglePlay()   // 看影片時:播放 / 暫停
    }

    /** 短短震兩下,讓使用者知道拍盒子有收到 */
    private fun buzz() {
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator
            v.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 30, 60, 30), -1))
        } catch (e: Exception) {}
    }

    // 環顧(空中遊覽):把頭的方向傳給網頁(最多約每秒 30 次,沒變就不送)
    private var lastYtAt = 0L
    private var lastYtYaw = 999f
    private var lastYtPitch = 999f
    private var lastYtRoll = 999f

    private fun youtubeLook(az: Float, down: Float) {
        val now = SystemClock.uptimeMillis()
        if (now - lastYtAt < 33) return
        // 空中遊覽:頭轉的角度 × 轉頭比例 = 地圖看的方向
        // 3D 立體:頭轉多少畫面就轉多少(1 比 1,才不會暈);空中遊覽可調比例
        val gain = flyGain
        val right = Math.toDegrees(az.toDouble()).toFloat() * gain
        val up = (-Math.toDegrees(down.toDouble()).toFloat() * gain).coerceIn(-89f, 89f)
        // 歪頭(耳朵靠肩膀)
        val tilt = Math.toDegrees(sensorRoll.toDouble()).toFloat()
        if (abs(right - lastYtYaw) < 0.2f && abs(up - lastYtPitch) < 0.2f && abs(tilt - lastYtRoll) < 0.2f) return
        lastYtAt = now
        lastYtYaw = right
        lastYtPitch = up
        lastYtRoll = tilt
        presentation?.lookAt(right, up, tilt)
    }

    private fun dot(a: FloatArray, x: Float, y: Float, z: Float) = a[0] * x + a[1] * y + a[2] * z

    // ---------------- 控制面板 ----------------

    private fun setMenu(open: Boolean) {
        if (menuOpen == open && renderer.showPanel == open) return
        menuByButton = false
        menuOpen = open
        renderer.showPanel = open
        renderer.showCursor = open   // 紅點只跟著面板出現
        renderer.cursorX = 0.5f
        renderer.cursorY = VrMenu.START_Y   // 從最上排空位開始,不會直接落在按鈕上
        menuOpenedAt = SystemClock.uptimeMillis()
        menuAz = lastAz
        menu.hover = VrMenu.NONE
        menu.popup = VrMenu.NONE
        menu.settingsPage = false
        menu.endPage = false
        menu.webBar = false
        menu.favPage = false
        menu.dwell = 0f
        dwellDone = false
        redraw()
        if (open) {
            menu.volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            menu.volumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            pollStatus()
            redrawPanel(force = true)
        }
    }

    private fun updateMenu(now: Long) {
        val cx = renderer.cursorX
        val t = if (now - menuOpenedAt < OPEN_GRACE_MS) VrMenu.NONE else menu.hitTest(cx, renderer.cursorY)
        if (t != menu.hover) {
            menu.hover = t
            hoverStart = now
            hoverAnchorX = cx
            dwellDone = false
        }
        if (t == VrMenu.BAR) {
            menu.hoverFrac = menu.barFraction(cx)
            // 進度條要看著同一點不動才計時
            if (abs(cx - hoverAnchorX) > 0.015f) {
                hoverAnchorX = cx
                hoverStart = now
                dwellDone = false
            }
        }
        val need = if (t == VrMenu.BAR) DWELL_BAR_MS else DWELL_MS
        // 播完選單:只用拍盒子兩下點選(看著不會自動按下)
        menu.dwell = if (t == VrMenu.NONE || dwellDone || menu.knockPage) 0f
        else ((now - hoverStart).toFloat() / need).coerceIn(0f, 1f)

        if (t != VrMenu.NONE && !dwellDone && menu.dwell >= 1f) {
            activate(t)
            if (t == VrMenu.BTN_VOL_DOWN || t == VrMenu.BTN_VOL_UP) {
                hoverStart = now - need + REPEAT_MS   // 繼續看著 = 持續調整
            } else if (t == VrMenu.BTN_FWD) {
                hoverStart = now - need + FWD_REPEAT_MS   // 繼續看著 = 一直快進
            } else if (t >= VrMenu.SET_MINUS) {
                hoverStart = now - need + REPEAT_MS   // 設定的 − / + 繼續看著 = 持續調整
            } else {
                dwellDone = true
            }
            menu.dwell = 0f
        }

        if (now - lastStatusPoll > 500) pollStatus()
        redrawPanel()
    }

    private fun activate(target: Int) {
        val p = presentation ?: return
        if (menu.favPage && target >= VrMenu.FAV) {   // 我的最愛:打開這個網頁
            val b = loadBookmarks().getOrNull(menu.favStart + target - VrMenu.FAV)
            setMenu(false)
            if (b != null) {
                openUrl(b.url)
                showMessage("開啟", b.title.ifBlank { "我的最愛" }, 2000)
            }
            return
        }
        when (target) {
            // VR 網頁工具列
            VrMenu.BTN_BAR_FAV -> {
                menu.webBar = false
                menu.favPage = true
                menu.favNames = loadBookmarks().map { it.title.ifBlank { it.url } }
                menu.favStart = 0
                menu.hover = VrMenu.NONE
            }
            VrMenu.BTN_FAV_MORE -> {
                menu.favStart = if (menu.favStart + VrMenu.FAV_PER_PAGE >= menu.favNames.size) 0
                                else menu.favStart + VrMenu.FAV_PER_PAGE
                menu.hover = VrMenu.NONE
            }
            VrMenu.BTN_FAV_RETURN -> {
                menu.favPage = false
                menu.webBar = true
                menu.hover = VrMenu.NONE
            }
            VrMenu.BTN_BAR_RELOAD -> { setMenu(false); p.reload(); return }
            VrMenu.BTN_BAR_BACK -> {
                setMenu(false)
                if (!p.handleBack()) showMessage("沒有上一頁", "", 1500)
                return
            }
            VrMenu.BTN_BAR_SMALLER -> zoomWeb(false)   // 工具列留著,可以連續按
            VrMenu.BTN_BAR_BIGGER -> zoomWeb(true)
            VrMenu.BTN_BAR_EXIT -> { setMenu(false); setVr(false); return }
            VrMenu.BTN_BAR_CLOSE -> { setMenu(false); return }
            VrMenu.BAR -> {
                p.seekTo(menu.hoverFrac)
                menu.current = menu.hoverFrac * menu.duration
            }
            // 坐姿 / 躺平切換:同時開始置中倒數,讓正前方跟著新姿勢
            VrMenu.BTN_POSTURE -> {
                VrMenu.lying = !VrMenu.lying
                prefs.edit().putBoolean("lying", VrMenu.lying).apply()
                needBase = true
                centerDown = 0f
                startRecenterCountdown()
                setMenu(false)
                return
            }
            VrMenu.BTN_FWD -> p.seekBy(10)
            // 影片播完選單
            VrMenu.BTN_END_REPLAY -> {
                setMenu(false)
                endShown = false
                p.seekTo(0f)
                handler.postDelayed({ p.togglePlay() }, 300)
                return
            }
            VrMenu.BTN_WEB, VrMenu.BTN_END_WEB -> {
                setMenu(false)
                panelArmed = false
                // DeoVR 影片(App 播放器):回到原本的 DeoVR 網頁
                if (DeoVr.isPlayer(p.currentUrl) && deovrPageUrl != null) {
                    p.pauseAll()
                    deovrLeftUrl = deovrPageUrl
                    if (!p.handleBack()) p.loadUrl(deovrPageUrl!!)
                    setMode(VrRenderer.MODE_2D)
                    startWebCursor()
                    return
                }
                p.exitFullscreen()
                p.pauseAll()
                if (renderer.mode != VrRenderer.MODE_2D) setMode(VrRenderer.MODE_2D)
                startWebCursor()
                restoreWebLayout(p)
                return
            }
            VrMenu.BTN_END_EXIT -> {
                setMenu(false)
                setVr(false)
                return
            }
            // 空中遊覽
            VrMenu.BTN_FLY_PAUSE -> { p.run("window.vrFlight&&vrFlight('pause')"); menu.flyPaused = !menu.flyPaused }
            VrMenu.BTN_FLY_RESTART -> p.run("window.vrFlight&&vrFlight('restart')")
            VrMenu.BTN_FLY_NEXT -> p.run("window.vrFlight&&vrFlight('next')")
            VrMenu.BTN_FLY_LAND -> p.run("window.vrFlight&&vrFlight('land')")
            VrMenu.BTN_WALK_FWD -> { p.run("window.vrFlight&&vrFlight('fwd')"); pollStatus() }
            VrMenu.BTN_WALK_BACK -> { p.run("window.vrFlight&&vrFlight('turn')"); pollStatus() }
            VrMenu.BTN_WALK_AUTO -> { p.run("window.vrFlight&&vrFlight('auto')"); menu.walking = !menu.walking }
            VrMenu.BTN_WALK_SLOWER -> { p.run("window.vrFlight&&vrFlight('slower')"); pollStatus() }
            VrMenu.BTN_WALK_FASTER -> { p.run("window.vrFlight&&vrFlight('faster')"); pollStatus() }
            VrMenu.BTN_WALK_HOME -> p.run("window.vrFlight&&vrFlight('home')")
            VrMenu.BTN_FLY_SLOWER -> bumpFlight("speed", -1)
            VrMenu.BTN_FLY_FASTER -> bumpFlight("speed", 1)
            VrMenu.BTN_FLY_LOWER -> bumpFlight("alt", -1)
            VrMenu.BTN_FLY_HIGHER -> bumpFlight("alt", 1)
            VrMenu.BTN_VOL_DOWN -> changeVolume(AudioManager.ADJUST_LOWER)
            VrMenu.BTN_VOL_UP -> changeVolume(AudioManager.ADJUST_RAISE)
            // 置中:倒數 3 秒,期間轉頭看想要的正前方,再以當時的方向為準
            VrMenu.BTN_RECENTER -> startRecenterCountdown()
            // 模式:在上方拉出選項(再看一次收起)
            VrMenu.BTN_MODE -> menu.popup = if (menu.popup == target) VrMenu.NONE else target
            // 設定:切換到設定頁(只列出目前模式用得到的項目)
            VrMenu.BTN_SETTINGS -> {
                refreshSettingRows()
                menu.setPage = 0
                menu.settingsPage = true
            }
            // 設定頁項目多時分頁(固定兩欄,字才能放大):下一頁,最後一頁回第一頁
            VrMenu.BTN_SET_PAGE -> menu.setPage = (menu.setPage + 1) % menu.setPages()
            else -> when {
                target >= VrMenu.SET_MINUS -> {
                    adjustSetting(VrMenu.setIndex(target), if (VrMenu.isSetMinus(target)) -1 else 1)
                    refreshSettingRows()
                }
                target >= VrMenu.OPTION && menu.popup == VrMenu.BTN_MODE -> {
                    chooseMode(VrMenu.MODE_ORDER[target - VrMenu.OPTION])   // 套用這個模式自己的設定
                    menu.popup = VrMenu.NONE
                }
            }
        }
        handler.postDelayed({ pollStatus() }, 300)
        redrawPanel(force = true)
    }

    // ---------------- 畫面中央提示 ----------------

    private val msgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = VrRenderer.HUD * 0.17f
        isFakeBoldText = true
        color = 0xFFFFFFFF.toInt()
    }

    private val hideMsg = Runnable { hideMessage() }

    /** 畫面正中央的提示(兩行);hideAfter > 0 時自動消失 */
    private fun showMessage(line1: String, line2: String, hideAfter: Long = 0L) {
        handler.removeCallbacks(hideMsg)
        renderer.hudScale = 1f
        renderer.hudDown = 0f
        renderer.updateHud { b ->
            b.eraseColor(0)
            val c = Canvas(b)
            val h = VrRenderer.HUD.toFloat()
            msgPaint.color = 0xCC000000.toInt()
            c.drawCircle(h / 2, h / 2, h / 2 - 4, msgPaint)
            msgPaint.color = 0xFFFFFFFF.toInt()
            if (line2.isEmpty()) c.drawText(line1, h / 2, h / 2 + msgPaint.textSize * 0.35f, msgPaint)
            else {
                c.drawText(line1, h / 2, h / 2 - msgPaint.textSize * 0.25f, msgPaint)
                c.drawText(line2, h / 2, h / 2 + msgPaint.textSize * 0.95f, msgPaint)
            }
        }
        renderer.showHud = true
        if (hideAfter > 0) handler.postDelayed(hideMsg, hideAfter)
    }

    // ---------------- 小慧的狀態圖示(不顯示字幕,改成畫面中央的圖示) ----------------
    private val compPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    /** 聽你說話:震一下 + 麥克風圖示;想回答:三個點;說話 / 沒事:收起 */
    private fun showCompState(st: Int) {
        if (!vrMode) return
        when (st) {
            CinemaMate.STATE_LISTEN -> {
                try {
                    @Suppress("DEPRECATION")
                    (getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator)
                        .vibrate(android.os.VibrationEffect.createOneShot(60, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                } catch (e: Exception) {}
                drawCompIcon(true)
            }
            CinemaMate.STATE_THINK -> drawCompIcon(false)
            else -> if (compIconShown) { compIconShown = false; hideMessage() }
        }
    }
    private var compIconShown = false

    private fun drawCompIcon(mic: Boolean) {
        handler.removeCallbacks(hideMsg)
        compIconShown = true
        // 使用者:圖示小一點、下面一點(不擋影片中央)
        renderer.hudScale = 0.55f
        renderer.hudDown = 0.22f
        renderer.updateHud { b ->
            b.eraseColor(0)
            val c = Canvas(b)
            val h = VrRenderer.HUD.toFloat()
            val p = compPaint
            p.style = android.graphics.Paint.Style.FILL
            p.color = 0xCC000000.toInt()
            c.drawCircle(h / 2, h / 2, h / 2 - 4, p)
            if (mic) {
                // 紅色麥克風 = 正在聽你說話
                p.color = 0xFFFF5A5A.toInt()
                c.drawRoundRect(android.graphics.RectF(h * 0.40f, h * 0.20f, h * 0.60f, h * 0.56f), h * 0.1f, h * 0.1f, p)
                p.style = android.graphics.Paint.Style.STROKE
                p.strokeWidth = h * 0.045f
                p.strokeCap = android.graphics.Paint.Cap.ROUND
                c.drawArc(android.graphics.RectF(h * 0.32f, h * 0.30f, h * 0.68f, h * 0.66f), 0f, 180f, false, p)
                c.drawLine(h / 2, h * 0.66f, h / 2, h * 0.76f, p)
                c.drawLine(h * 0.40f, h * 0.78f, h * 0.60f, h * 0.78f, p)
                p.color = 0x88FF5A5A.toInt()
                p.strokeWidth = h * 0.02f
                c.drawCircle(h / 2, h / 2, h / 2 - 10, p)
            } else {
                // 三個點 = 小慧在想
                p.color = 0xFFA8DCFF.toInt()
                for (k in -1..1) c.drawCircle(h / 2 + k * h * 0.17f, h / 2, h * 0.06f, p)
            }
        }
        renderer.showHud = true
        redraw()
    }

    /** 小慧一定要讓你知道的事(沒有金鑰、下載聲音…):VR 中畫面中央短暫顯示,2D 用 toast */
    private fun compNotice(msg: String) {
        if (!vrMode) { toast(msg); return }
        compIconShown = false
        val cut = msg.indexOfFirst { it == ',' || it == '\uFF0C' }   // 逗號後面放第二行
        if (cut in 3 until msg.length - 1) showMessage(msg.substring(0, cut), msg.substring(cut + 1).trim(), 4000)
        else showMessage(msg, "", 4000)
    }

    private fun hideMessage() {
        handler.removeCallbacks(hideMsg)
        if (recenterAt == 0L) renderer.showHud = false
        redraw()
    }

    // ---------------- 依影片自動調整 ----------------
    // 用 VR 檢測存下來的數值當基準:2D 依影片比例放大(寬銀幕、直式影片用滿看得到的範圍),
    // 左右3D 分析左右兩半的畫面,讓最遠的景物剛好在無限遠(眼睛不用往外分開,前面的東西浮出來)。
    // 都是慢慢變,不會突然跳動;設定頁的 −/+ 是在自動的結果上再微調。

    private var autoZoomTarget = 1f
    @Volatile private var autoIpdTarget = 0f
    private var lastDepthAt = 0L

    private fun resetAuto() {
        autoZoomTarget = 1f
        autoIpdTarget = 0f
        renderer.autoZoom = 1f
        renderer.autoIpd = 0f
    }

    /** 定時呼叫(TICK_MS):更新目標,畫面數值往目標慢慢靠近 */
    private fun autoAdjust(p: WebPresentation) {
        val on = prefs.getBoolean("autoAdjust", true)
        val m = renderer.mode
        // 偽 3D 只在看影片時:平面 2D 要影片全螢幕(網頁文字不要立體),電影院本來就只有影片
        renderer.pseudoGate = !webCursor && screen != SCREEN_FLIGHT &&
            ((m == VrRenderer.MODE_2D && p.isFullscreen) || m == VrRenderer.MODE_CURVE)
        renderer.boostGate = !webCursor && screen != SCREEN_FLIGHT && VrRenderer.isHalfSphere(m)
        if (on && m == VrRenderer.MODE_2D && !webCursor && p.isFullscreen) {
            p.videoRect(false) { r ->
                autoZoomTarget = if (r == null || (r[2] > 0.97f && r[3] > 0.97f)) 1f else renderer.fitZoomFactor(r[2], r[3])
            }
        } else autoZoomTarget = 1f
        val now = SystemClock.uptimeMillis()
        if (on && m == VrRenderer.MODE_SBS && !renderer.isCurved()) {
            if (now - lastDepthAt > 1000) { lastDepthAt = now; renderer.depthRequest = true }
        } else if (on && VrRenderer.isHalfSphere(m) && !webCursor) {
            // VR180:兩眼畫面對不齊的影片自動對齊(2 秒分析一次,慢慢轉過去)
            if (now - lastDepthAt > 2000) { lastDepthAt = now; renderer.depthRequest = true }
        } else autoIpdTarget = 0f
        var changed = false
        val z = renderer.autoZoom
        if (z != autoZoomTarget) {
            renderer.autoZoom = z + (autoZoomTarget - z).coerceIn(-0.04f, 0.04f)   // 每秒最多 0.1 倍
            changed = true
        }
        val d = renderer.autoIpd
        if (d != autoIpdTarget) {
            renderer.autoIpd = d + (autoIpdTarget - d).coerceIn(-0.002f, 0.002f)   // 每秒最多 0.005(很慢,不會暈)
            changed = true
        }
        if (changed) redraw()
    }

    // ---------------- VR 檢測 ----------------
    // 戴著盒子一步一步調:頭往左 / 右轉一點 = 數值慢慢變小 / 變大(轉越多變越快),拍盒子兩下 = 確定下一步。
    // 量好的是「人和盒子」的設定,存成所有模式共用的預設值,各模式原本個別調過的值清掉(之後只要微調)。

    // 檢測的數值(calVal 的順序)
    private class CalValue(val name: String, val min: Float, val max: Float, val format: String, val scale: Float = 1f) {
        fun show(v: Float) = format.format(v * scale)
    }
    private val calValues = arrayOf(
        CalValue("左右間距", -0.3f, 0.1f, "%+.3f"),
        CalValue("鏡片校正", LENS_MIN, LENS_MAX, "%+.0f", 100f),
        CalValue("中間空隙", 0f, 0.2f, "%.3f"),
        CalValue("畫面大小", 1f, 2.5f, "%.2f倍"),
        CalValue("VR視野", 60f, 130f, "%.0f度"),
        CalValue("邊緣校正", -0.3f, 0.6f, "%+.0f", 100f),
    )

    /** 可以調整的步驟(第 1 步起):調哪一個數值、說明、最快每秒變多少;pitch = 用抬頭 / 低頭調(不是左右轉) */
    private class CalItem(val title: String, val value: Int, val hint: String, val rate: Float,
                          val lines: List<String>? = null, val pitch: Boolean = false)
    private val calItems = arrayOf(
        CalItem("左右間距(只用左眼)", 0, "", 0.01f, listOf(
            "閉上右眼,只用左眼看格子",
            "左右兩邊的格子一樣大、彎的樣子一樣 = 對了",
            "頭往左或往右轉一點來調整,調好拍兩下")),
        // 比較間距(STEP_PICK):不用轉頭調,幾個間距輪流顯示,看到最舒服的那個拍兩下(pickChoose)
        CalItem("左右間距比較(兩眼)", 0, "", 0f),
        CalItem("鏡片校正(中間)", 1, "中間的格子線都是直的(不凸也不凹)", 0.12f),
        CalItem("鏡片校正(邊緣)", 5, "四周邊緣的格子線也是直的", 0.12f),
        CalItem("中間空隙", 2, "", 0.03f, listOf(
            "左眼是藍色、右眼是橘色",
            "閉上右眼,用左眼看靠鼻子那一側",
            "有橘色 → 頭往右轉(空隙加大)",
            "沒有橘色 → 頭往左轉(空隙縮小)",
            "調到剛好看不到橘色,拍兩下")),
        // VR視野(一排紅圓)使用者看不出差別,已從流程拿掉;要恢復就把 STEP_FOV 和這一項加回來
        CalItem("畫面大小", 3, "四個紅色的角剛好都看得到", 0.25f),
    )

    private var calibrating = false
    private var calTipShown = false
    private var calStep = CalibArt.STEP_INTRO
    private var calBaseAz = 0f       // 這一步開始時的面向(頭往左右轉多少,以此為準)
    private var calLastAt = 0L
    private var calLastDraw = 0L
    private val calVal = FloatArray(6)

    /** 鏡片中心距離(公釐)→ 左右間距:兩眼畫面中心的距離 = 鏡片距離 */
    private fun ipdForLens(mm: Float): Float {
        val m = resources.displayMetrics
        val w = maxOf(m.widthPixels, m.heightPixels).toFloat()
        val dpi = (m.xdpi + m.ydpi) / 2f
        if (dpi <= 0f) return defaultIpd()
        val eyeW = w / 2f
        val lensPx = mm / 25.4f * dpi
        return ((lensPx - eyeW) / 2f / eyeW).coerceIn(-0.3f, 0.1f)
    }

    /** 先問 VR 盒子的鏡片距離(用尺量兩個鏡片中心),再開始檢測 */
    private fun startCalibration() {
        val input = EditText(this).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 22f
            hint = "例如 68"
            setText(prefs.getFloat("lensMm", 63f).let { if (it % 1f == 0f) it.toInt().toString() else it.toString() })
            selectAll()
        }
        // 外面包一層留邊(直接放進對話框時,輸入框會被擠到看不見)
        val box = FrameLayout(this).apply { setPadding(48, 24, 48, 0); addView(input) }
        val dlg = AlertDialog.Builder(this)
            .setTitle("VR 盒子的鏡片距離(公釐)")
            .setMessage("用尺量兩個鏡片「中心到中心」的距離,例如 68。\n不知道就用 63(一般盒子)。")
            .setView(box)
            .setPositiveButton("開始檢測") { _, _ ->
                val mm = input.text.toString().toFloatOrNull()?.coerceIn(45f, 85f) ?: 63f
                prefs.edit().putFloat("lensMm", mm).apply()
                beginCalibration(ipdForLens(mm))
            }
            .setNegativeButton("取消", null)
            .create()
        dlg.setOnDismissListener { hideSystemBars() }
        dlg.show()
    }

    private fun beginCalibration(ipd: Float) {
        calVal[0] = ipd
        calVal[1] = prefs.getFloat("k", 0.15f)
        calVal[2] = prefs.getFloat("gapFlat", 0.1f)
        calVal[3] = prefs.getFloat("zoom", 1.4f)
        calVal[4] = prefs.getFloat("fov", 90f)
        calVal[5] = prefs.getFloat("k2", 0f)
        for (i in calVal.indices) calVal[i] = calVal[i].coerceIn(calValues[i].min, calValues[i].max)
        calibrating = true
        calStep = CalibArt.STEP_INTRO
        showOverlay(null)
        subScreen = false
        renderer.lift = prefs.getFloat("m${VrRenderer.MODE_2D}_lift", prefs.getFloat("lift", 0.05f))
        applyCalib()
        drawCalib()
        renderer.calib = true
        setVr(true)
    }

    /** 結束檢測;save = 按完最後一步(儲存),否則取消 */
    private fun endCalibration(save: Boolean) {
        if (save) {
            val e = prefs.edit()
            // 各模式(和空中遊覽)個別存過的間距 / 空隙 / 大小 / 視野清掉,改用檢測的結果
            val own = Regex("^(m\\d+|fly)_(ipd|gap|zoom)$")
            for (k in prefs.all.keys) if (own.matches(k)) e.remove(k)
            e.putFloat("ipd2", calVal[0])
                .putFloat("k", calVal[1])
                .putFloat("k2", calVal[5])
                .putFloat("gapFlat", calVal[2])
                .putFloat("gapSphere", calVal[2])
                .putFloat("zoom", calVal[3])
                .putBoolean("calibrated", true)
                .apply()
        }
        calibrating = false
        pendingVr = false
        renderer.calib = false
        renderer.calibFrame = false
        renderer.calibSphere = false
        renderer.calibLine = false
        renderer.releaseCalib()
        renderer.distortion2 = prefs.getFloat("k2", 0f)
        if (vrMode) setVr(false)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        applySettings()
        showSettings()
        if (save) toast("VR 檢測完成,已儲存")
    }

    /** 把檢測中的數值直接套到畫面上 */
    private fun applyCalib() {
        renderer.ipd = calVal[0]
        renderer.distortion = calVal[1]
        renderer.distortion2 = calVal[5]
        renderer.gap = calVal[2]
        renderer.zoom = calVal[3]
        renderer.fovDeg = calVal[4]
        renderer.calibFrame = calStep == CalibArt.STEP_FRAME
        renderer.calibSphere = calStep == CalibArt.STEP_FOV
        renderer.calibLine = calStep == CalibArt.STEP_INTRO
    }

    // ---- 左右間距比較(像配眼鏡「1 比較清楚還是 2」)----
    // 每一輪:1 = 目前 − 差距、2 = 目前 + 差距、「一樣」= 目前,每 PICK_SHOW_MS 輪流換;
    // 看到最舒服(最清楚、不重影、眼睛最輕鬆)的那個拍兩下 → 以它為準,差距減半,共 PICK_ROUNDS 輪
    private var pickRound = 0
    private var pickStep = 0f
    private var pickBase = 0f
    private var pickPhase = 0           // 0 = 1(較近)、1 = 2(較遠)、2 = 一樣
    private var pickPrevPhase = 0
    private var pickPhaseAt = 0L

    private fun pickValue(phase: Int) = when (phase) {
        0 -> pickBase - pickStep
        1 -> pickBase + pickStep
        else -> pickBase
    }.coerceIn(calValues[0].min, calValues[0].max)

    private fun startPick() {
        pickRound = 0
        pickStep = PICK_FIRST_STEP
        pickBase = calVal[0]
        pickPhase = 0
        pickPrevPhase = 0
        pickPhaseAt = SystemClock.uptimeMillis()
        showPickPhase()
        handler.removeCallbacks(pickTicker)
        handler.postDelayed(pickTicker, PICK_SHOW_MS)
    }

    private val pickTicker = object : Runnable {
        override fun run() {
            if (!calibrating || calStep != CalibArt.STEP_PICK) return
            pickPrevPhase = pickPhase
            pickPhase = (pickPhase + 1) % 3
            pickPhaseAt = SystemClock.uptimeMillis()
            showPickPhase()
            handler.postDelayed(this, PICK_SHOW_MS)
        }
    }

    private fun showPickPhase() {
        calVal[0] = pickValue(pickPhase)
        applyCalib()
        drawCalib()
        redraw()
    }

    /** 拍兩下(at = 開始拍的時間):選那時候顯示的那一個 */
    private fun pickChoose(at: Long) {
        val now = SystemClock.uptimeMillis()
        val t = if (at <= 0L || now - at > 1500L) now else at
        val phase = if (t < pickPhaseAt) pickPrevPhase else pickPhase
        pickBase = pickValue(phase)
        pickStep /= 2f
        pickRound++
        if (pickRound >= PICK_ROUNDS) {
            handler.removeCallbacks(pickTicker)
            calVal[0] = pickBase
            calibAdvance()   // 不能呼叫 calibNext():還在比較這一步,會又回到這裡無限重複而閃退
            return
        }
        pickPhase = 0
        pickPrevPhase = 0
        pickPhaseAt = now
        showPickPhase()
        handler.removeCallbacks(pickTicker)
        handler.postDelayed(pickTicker, PICK_SHOW_MS)
    }

    private fun calibNext(at: Long = 0L) {
        if (calStep == CalibArt.STEP_PICK) { pickChoose(at); return }
        calibAdvance()
    }

    /** 真的換到下一步 */
    private fun calibAdvance() {
        calStep++
        calBaseAz = lastAz
        if (calStep > CalibArt.STEP_DONE) { endCalibration(true); return }
        // VR視野:紅圓放在現在看的方向(以目前的頭為正前方)
        if (calStep == CalibArt.STEP_FOV) recenter = true
        if (calStep == CalibArt.STEP_PICK) { startPick(); return }
        applyCalib()
        drawCalib()
        redraw()
    }

    /** 每次頭部方向更新:頭轉離這一步開始的方向超過 5 度(視野那步:抬頭 / 低頭超過 8 度),數值就往那邊慢慢變 */
    private fun calibTick(az: Float, down: Float) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - calLastAt).coerceIn(0L, 100L) / 1000f
        calLastAt = now
        val i = calStep - 1
        if (i !in calItems.indices) return
        val item = calItems[i]
        if (item.rate <= 0f) return   // 比較間距:不用轉頭調
        val m: Float
        val dir: Float
        if (item.pitch) {
            // 置中後低頭角度以正前方為 0;抬頭 = 加大視野(兩旁的圓變小)
            val up = -Math.toDegrees(down.toDouble()).toFloat()
            m = ((kotlin.math.abs(up) - 8f) / 17f).coerceIn(0f, 1f)
            dir = kotlin.math.sign(up)
        } else {
            var d = Math.toDegrees((az - calBaseAz).toDouble()).toFloat()
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            m = ((kotlin.math.abs(d) - 5f) / 20f).coerceIn(0f, 1f)
            dir = kotlin.math.sign(d)
        }
        if (m <= 0f) return
        val v = calValues[item.value]
        // 轉一點點 = 很慢(好微調),轉 25 度 = 最快
        calVal[item.value] = (calVal[item.value] + dir * m * m * item.rate * dt).coerceIn(v.min, v.max)
        applyCalib()
        if (now - calLastDraw > 150) drawCalib()
        redraw()
    }

    private fun drawCalib() {
        calLastDraw = SystemClock.uptimeMillis()
        val step = calStep
        val lines: List<String>
        var value = ""
        when (step) {
            CalibArt.STEP_INTRO -> lines = listOf("把手機放正",
                "左右移動手機,", "讓中間白線對準盒子正中間",
                "左眼只看到「左」、右眼只看到「右」",
                "放好後拍盒子兩下(返回鍵 = 取消)")
            CalibArt.STEP_PICK -> {
                lines = listOf("$step/${calItems.size} 左右間距比較(兩眼一起看)  第 ${pickRound + 1}/$PICK_ROUNDS 次",
                    "畫面會輪流換成 1、2、一樣",
                    "哪一個格子最清楚、不重影、眼睛最輕鬆?",
                    "看到那一個的時候拍兩下")
                value = when (pickPhase) { 0 -> "1"; 1 -> "2"; else -> "一樣" }
            }
            CalibArt.STEP_DONE -> lines = listOf("檢測完成") +
                    listOf(0, 1, 5, 2, 3).map { calValues[it].name + " " + calValues[it].show(calVal[it]) } +
                    listOf("拍盒子兩下儲存")
            else -> {
                val item = calItems[step - 1]
                lines = listOf("$step/${calItems.size} ${item.title}") +
                        (item.lines ?: listOf("頭往左或往右轉一點來調整", "調到${item.hint},拍兩下"))
                val v = calValues[item.value]
                value = v.show(calVal[item.value])
            }
        }
        val aspect = if (step == CalibArt.STEP_FOV) 1f else if (step == CalibArt.STEP_FRAME) pageW.toFloat() / pageH.coerceAtLeast(1) else renderer.eyeAspect()
        renderer.updateCalib { b -> CalibArt.draw(b, step, lines, value, aspect) }
    }

    // ---------------- 置中倒數 ----------------

    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = VrRenderer.HUD * 0.7f
        isFakeBoldText = true
    }

    private fun startRecenterCountdown(delay: Long = RECENTER_DELAY_MS) {
        recenterAt = SystemClock.uptimeMillis() + delay
        handler.removeCallbacks(countdown)
        handler.post(countdown)
    }

    /** 畫面正中央倒數(5、4…或 3、2、1),時間到由感測器那邊完成置中並隱藏數字 */
    private val countdown = object : Runnable {
        override fun run() {
            if (recenterAt == 0L || !vrMode) { renderer.showHud = false; return }
            val left = recenterAt - SystemClock.uptimeMillis()
            if (left <= 0) return
            val n = ((left + 999) / 1000).toInt()
            renderer.updateHud { b -> drawCountdown(b, n) }
            renderer.hudScale = 1f
            renderer.hudDown = 0f
            renderer.showHud = true
            handler.postDelayed(this, (left - (n - 1) * 1000L).coerceIn(20L, 1000L))
        }
    }

    private fun drawCountdown(b: android.graphics.Bitmap, n: Int) {
        b.eraseColor(0)
        val c = Canvas(b)
        val h = VrRenderer.HUD.toFloat()
        hudPaint.style = Paint.Style.FILL
        hudPaint.color = 0xAA000000.toInt()
        c.drawCircle(h / 2, h / 2, h / 2 - 4, hudPaint)
        val y = h / 2 - (hudPaint.descent() + hudPaint.ascent()) / 2
        hudPaint.style = Paint.Style.STROKE
        hudPaint.strokeWidth = 14f
        hudPaint.color = 0xFF000000.toInt()
        c.drawText(n.toString(), h / 2, y, hudPaint)
        hudPaint.style = Paint.Style.FILL
        hudPaint.color = 0xFFFFFFFF.toInt()
        c.drawText(n.toString(), h / 2, y, hudPaint)
    }

    private fun changeVolume(direction: Int) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)  // VR 中不顯示系統音量條
        menu.volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        redrawPanel(force = true)
    }

    private fun pollStatus() {
        lastStatusPoll = SystemClock.uptimeMillis()
        if (screen == SCREEN_FLIGHT) {
            presentation?.run("(window.vrFlightState?vrFlightState():null)") { r ->
                val o = try { if (r == null || r == "null") null else org.json.JSONObject(r) } catch (e: Exception) { null }
                menu.hasVideo = false
                menu.flyPaused = o?.optBoolean("paused") == true
                menu.flyLanded = o?.optBoolean("landed") == true
                menu.walking = o?.optBoolean("walking") == true
                // 剛降落到街景:提示一下
                if (menu.flyLanded && !wasLanded && vrMode) showMessage("移動頭部體驗", "", 3000)
                wasLanded = menu.flyLanded
                // 降落到街景:面板換成散步用的按鈕;起飛後換回飛行按鈕
                val want = if (menu.flyLanded) VrMenu.WALK_BUTTONS else VrMenu.FLIGHT_BUTTONS
                if (!menu.buttons.contentEquals(want)) { menu.buttons = want; menu.hover = VrMenu.NONE }
                menu.infoText = if (o == null) "空中遊覽:請先在 2D 畫面選擇目的地" else if (menu.flyLanded)
                    "街景  " + o.optString("road").ifEmpty { o.optString("name") } +
                        (if (menu.walking) "  自動走中" else "") + "  每 ${o.optInt("walkSec", 4)} 秒一步"
                else
                    "空中遊覽  " + o.optString("name") + when {
                        menu.flyLanded -> "  已降落(街景)"
                        o.optBoolean("arrived") -> "  已抵達"
                        else -> ""
                    } + (if (menu.flyPaused && !menu.flyLanded) "  已暫停" else "") +
                    (if (o.optBoolean("loading")) "  地圖載入中…" else "") +
                    "  速度 %.2f倍  高度 %.1f倍".format(flySpeed, flyAlt)
                redrawPanel(force = true)
            }
            return
        }
        menu.infoText = null
        // 偽 3D / 近景保護開著時,資訊列顯示目前實際的強度(畫面看不出前後時會自動減弱)
        menu.extraInfo = when {
            renderer.pseudo3d > 0f -> "偽3D ${(renderer.pseudoLevel * 100).roundToInt()}%"
            // 近景保護只在真的有作用時顯示(資訊列不要塞太多,介面健檢 A3)
            renderer.nearGuard > 0f && renderer.boostGate && renderer.nearPullDeg >= 0.5f ->
                "近景保護 拉回%.0f度".format(renderer.nearPullDeg)
            else -> ""
        }
        presentation?.videoStatus { st ->
            menu.hasVideo = st != null
            if (st != null) {
                menu.current = st.current
                menu.duration = st.duration
                menu.paused = st.paused
            }
            redrawPanel(force = true)
        }
    }

    private fun redrawPanel(force: Boolean = false) {
        if (!menuOpen) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastPanelDraw < 33) return   // 最多約每秒 30 次
        lastPanelDraw = now
        renderer.updatePanel { menu.draw(it) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------------- 生命週期 ----------------

    override fun onResume() {
        super.onResume()
        appVisible = true
        handler.removeCallbacks(remoteTicker)
        handler.post(remoteTicker)
        pendingRecover?.let { (url, pos) ->
            pendingRecover = null
            recreateWeb(url, pos)
            toast("網頁剛才在背景被系統關掉(手機記憶體不夠),已重新載入" + if (pos > 0) "並接回原本的位置" else "")
        }
        glView.onResume()
        val s = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        // 感應器在背景執行緒接收,不佔用主執行緒(網頁與面板)
        val t = HandlerThread("VR-Sensor").also { it.start() }
        sensorThread = t
        s?.let { sensorManager.registerListener(this, it, SENSOR_PERIOD_US, Handler(t.looper)) }
        // 加速度:偵測快速拍盒子兩下(要取樣快一點才抓得到短短的尖峰)
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager.registerListener(this, it, 5_000, Handler(t.looper))
        }
        knockInit = false
        knockThreshold = KNOCK_LEVELS[prefs.getInt("knock", 1).coerceIn(0, KNOCK_LEVELS.size - 1)]
        redraw()
        ticking = true
        handler.post(tick)
        checkUpdateSoon()
    }

    override fun onPause() {
        appVisible = false
        handler.removeCallbacks(remoteTicker)
        if (renderer.showCompanion) companion.stop()
        stopChatAudio()
        if (screen == SCREEN_WEB) saveWebUrl()
        sensorManager.unregisterListener(this)
        sensorThread?.quitSafely()
        sensorThread = null
        ticking = false
        handler.removeCallbacks(tick)
        glView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tts?.shutdown()
        recognizer?.destroy()
        presentation?.release()
        presentation?.dismiss()
        virtualDisplay?.release()
        super.onDestroy()
    }
}
