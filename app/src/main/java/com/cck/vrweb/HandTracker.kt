package com.cck.vrweb

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * VR 中用手操作:背面鏡頭(Camera2,小畫面)+ MediaPipe 手部辨識(App 內建模型 assets/hand_landmarker.task,不用網路)。
 * 在自己的背景執行緒拍照、辨識、判斷手勢,結果交給主執行緒的 onFrame(null = 沒看到手)。
 */
class HandTracker(private val act: Activity, private val onFrame: (Frame?) -> Unit) {

    /** 一張畫面的結果(座標都是鏡頭畫面比例 0~1,已轉正) */
    class Frame(
        val lm: FloatArray,        // 控制紅點那隻手:21 × (x, y)
        val other: FloatArray?,    // 另一隻手(只顯示),沒有 = null
        val aspect: Float,         // 鏡頭畫面寬 / 高
        val dotX: Float, val dotY: Float,     // 紅點(手掌中心,平滑過)
        val pickX: Float, val pickY: Float,   // 捏之前的紅點位置
        val pinch: Boolean,        // 正在捏
        val pinchStarted: Boolean, // 這一下剛捏下去
        val fovX: Float, val fovY: Float,     // 鏡頭的水平 / 垂直視角(弧度,已轉正)
        val capturedAt: Long,      // 這張畫面大約是什麼時候拍的(uptime 毫秒;扣掉頭的轉動要用當時的頭部方向)
    )

    companion object {
        const val MODEL = "hand_landmarker.task"
        private const val MIN_INTERVAL_MS = 45L   // 最多每秒約 20 次(省電、不燙)
        private const val CAPTURE_DELAY_MS = 40L  // 鏡頭拍到 → 這裡拿到畫面,大約慢這麼多
        private const val TAG = "HandTracker"
    }

    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var landmarker: HandLandmarker? = null
    @Volatile private var running = false
    private val gesture = HandGesture()
    private val picker = HandPicker()
    private var sensorOrientation = 90
    private var fovW = Math.toRadians(68.0).toFloat()   // 鏡頭感光元件長邊 / 短邊方向的視角
    private var fovH = Math.toRadians(53.0).toFloat()
    private var lastProc = 0L
    private var lastTs = 0L
    private var pixels = IntArray(0)
    private var frameBmp: Bitmap? = null
    private var seen = false

    fun start() {
        if (running) return
        running = true
        val t = HandlerThread("Hand").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        bg = h
        h.post {
            try { open() } catch (e: Throwable) {
                Log.e(TAG, "start failed", e)
                closeAll()
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        val h = bg ?: return
        h.post {
            closeAll()
            thread?.quitSafely()
        }
    }

    private fun closeAll() {
        try { session?.close() } catch (e: Throwable) {}
        try { device?.close() } catch (e: Throwable) {}
        try { reader?.close() } catch (e: Throwable) {}
        try { landmarker?.close() } catch (e: Throwable) {}
        session = null; device = null; reader = null; landmarker = null
    }

    @SuppressLint("MissingPermission")   // 呼叫前 MainActivity 已確認有相機權限
    private fun open() {
        // 模型讀進記憶體(不受 APK 壓縮影響)
        val bytes = act.assets.open(MODEL).use { it.readBytes() }
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buf.put(bytes)
        buf.rewind()
        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buf).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(2)   // 兩隻手都顯示;紅點跟先出現的那隻(HandPicker)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build()
        landmarker = HandLandmarker.createFromOptions(act, opts)
        if (!running) { closeAll(); return }

        val cm = act.getSystemService(Activity.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: throw IllegalStateException("沒有背面鏡頭")
        val ch = cm.getCameraCharacteristics(id)
        sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
        val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (focal != null && focal > 0f && phys != null) {
            // 輸出是 4:3:以感光元件寬為準,高 = 寬 × 3/4
            fovW = (2 * kotlin.math.atan(phys.width / (2.0 * focal))).toFloat()
            fovH = (2 * kotlin.math.atan(phys.width * 0.75 / (2.0 * focal))).toFloat()
        }
        // 選 4:3、最接近 640×480 的大小(之後再縮一半給辨識用)
        val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
        val size = sizes?.filter { abs(it.width * 3 - it.height * 4) < 8 && it.width <= 1280 }
            ?.minByOrNull { abs(it.width - 640) } ?: sizes?.minByOrNull { abs(it.width - 640) }
        val w = size?.width ?: 640
        val h = size?.height ?: 480
        val r = ImageReader.newInstance(w, h, ImageFormat.YUV_420_888, 2)
        reader = r
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (e: Throwable) { null } ?: return@setOnImageAvailableListener
            try { process(img) } catch (e: Throwable) { Log.e(TAG, "process", e) } finally { img.close() }
        }, bg)
        cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                if (!running) { d.close(); return }
                device = d
                @Suppress("DEPRECATION")
                d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (!running) { s.close(); return }
                        session = s
                        val rb = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        rb.addTarget(r.surface)
                        try { s.setRepeatingRequest(rb.build(), null, bg) } catch (e: Throwable) { Log.e(TAG, "repeat", e) }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) { Log.e(TAG, "configure failed") }
                }, bg)
            }
            override fun onDisconnected(d: CameraDevice) { d.close(); if (device === d) device = null }
            override fun onError(d: CameraDevice, error: Int) {
                Log.e(TAG, "camera error $error")
                d.close()
                if (device === d) device = null
            }
        }, bg)
    }

    /** 背景執行緒:一張鏡頭畫面 → 辨識 → 手勢 → 交給主執行緒 */
    private fun process(img: Image) {
        val lmk = landmarker ?: return
        if (!running) return
        val now = SystemClock.uptimeMillis()
        if (now - lastProc < MIN_INTERVAL_MS) return
        lastProc = now
        val capturedAt = now - CAPTURE_DELAY_MS
        var bmp = toBitmap(img)
        // 轉正:鏡頭感光元件的方向 − 螢幕方向(VR 是橫式,小米 9 通常不用轉)
        @Suppress("DEPRECATION")
        val dispDeg = when (act.windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
        }
        val rot = (sensorOrientation - dispDeg + 360) % 360
        if (rot != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
        val ts = if (now <= lastTs) lastTs + 1 else now
        lastTs = ts
        val res = lmk.detectForVideo(BitmapImageBuilder(bmp).build(), ts)
        val hands = res.landmarks()
        if (hands.isEmpty()) {
            gesture.lost()
            picker.lost()
            if (seen) { seen = false; post(null) }
            return
        }
        seen = true
        val all = hands.take(2).map { h ->
            FloatArray(42).also { a -> h.forEachIndexed { i, p -> if (i < 21) { a[i * 2] = p.x(); a[i * 2 + 1] = p.y() } } }
        }
        val (idx, changed) = picker.pick(all)
        if (changed) gesture.lost()   // 換了一隻手控制:捏的狀態重新開始
        val lm = all[idx]
        val other = if (all.size >= 2) all[1 - idx] else null
        val wl = res.worldLandmarks().getOrNull(idx)?.let { pts ->
            FloatArray(63).also { a -> pts.forEachIndexed { i, p -> if (i < 21) { a[i * 3] = p.x(); a[i * 3 + 1] = p.y(); a[i * 3 + 2] = p.z() } } }
        }
        val aspect = bmp.width.toFloat() / bmp.height
        val started = gesture.update(lm, wl, now, aspect)
        val pick = gesture.dotBefore(now)
        val turned = rot == 90 || rot == 270
        post(Frame(lm, other, aspect, gesture.dotX, gesture.dotY, pick[0], pick[1], gesture.pinch, started,
            if (turned) fovH else fovW, if (turned) fovW else fovH, capturedAt))
    }

    private fun post(f: Frame?) {
        main.post { if (running) onFrame(f) }
    }

    /** YUV 鏡頭畫面 → 縮一半的 ARGB 圖(辨識模型本身只用約 200×200,不需要大圖) */
    private fun toBitmap(img: Image): Bitmap {
        val w = img.width / 2
        val h = img.height / 2
        if (pixels.size != w * h) pixels = IntArray(w * h)
        val yp = img.planes[0]; val up = img.planes[1]; val vp = img.planes[2]
        val yb = yp.buffer; val ub = up.buffer; val vb = vp.buffer
        val yRow = yp.rowStride; val yPix = yp.pixelStride
        val uRow = up.rowStride; val uPix = up.pixelStride
        val vRow = vp.rowStride; val vPix = vp.pixelStride
        for (j in 0 until h) {
            val sy = j * 2
            val yOff = sy * yRow
            val uOff = (sy / 2) * uRow
            val vOff = (sy / 2) * vRow
            for (i in 0 until w) {
                val sx = i * 2
                val y = (yb.get(yOff + sx * yPix).toInt() and 0xFF)
                val u = (ub.get(uOff + (sx / 2) * uPix).toInt() and 0xFF) - 128
                val v = (vb.get(vOff + (sx / 2) * vPix).toInt() and 0xFF) - 128
                val r = (y + (1436 * v shr 10)).coerceIn(0, 255)
                val g = (y - (352 * u shr 10) - (731 * v shr 10)).coerceIn(0, 255)
                val b = (y + (1815 * u shr 10)).coerceIn(0, 255)
                pixels[j * w + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bm = frameBmp?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frameBmp = it }
        bm.setPixels(pixels, 0, w, 0, 0, w, h)
        return bm
    }
}
