package com.cck.vrweb

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

/**
 * 把虛擬螢幕(網頁)的畫面當成 OES 材質畫出來。
 * 「有變化才重畫」:新影片畫面、面板 / 數字更新時呼叫 onDirty,由 GLSurfaceView 排一次重畫。
 * 4K 畫質時先把 OES 材質複製到一張有 Mipmap 的普通材質,縮小顯示才不會閃爍。
 * - 非 VR:整頁畫一份
 * - VR 平面模式(2D / 左右3D):左右眼各畫一份平面畫面
 * - VR180 / 上下VR 模式:把攤平的球面影片還原成球面,依頭部方向顯示(真正的虛擬實境)
 * VR 模式另外疊一層:游標 + 控制面板。
 */
class VrRenderer(
    private var srcW: Int,
    private var srcH: Int,
    private val onSurfaceReady: (SurfaceTexture) -> Unit
) : GLSurfaceView.Renderer {

    companion object {
        const val MODE_2D = 0
        const val MODE_SBS = 1       // 左右3D(平面)
        const val MODE_VR180 = 2     // 左右3D 半球影片(左半給左眼)
        const val MODE_TB360 = 3     // 上下3D 全景影片(上半給左眼,每半是 360 度攤平圖)
        const val MODE_YT = 4        // 環顧:網頁(YouTube VR 影片、空中遊覽)依頭的方向轉好單眼畫面,兩眼看同一張
        const val MODE_CURVE = 5     // 2D曲面:2D 影片貼在圍著自己的弧形巨幕上
        const val MODE_FISHEYE = 6   // 左右3D 魚眼影片(每隻眼一個圓形畫面,180~220 度)
        const val MODE_360 = 7       // 單眼 360:整張攤平圖,兩眼看同一張(沒有立體)

        /** 需要依頭部方向顯示的球面模式 */
        fun isSphere(m: Int) = m == MODE_VR180 || m == MODE_TB360 || m == MODE_FISHEYE || m == MODE_360
        /** 左右兩個半球(VR180、魚眼):左右切開、可以自動對齊 */
        fun isHalfSphere(m: Int) = m == MODE_VR180 || m == MODE_FISHEYE

        const val HUD = 256          // 倒數數字點陣圖大小
        const val COMP_W = 600            // 陪看圖片(上面 800 是人物,下面 200 是字幕)
        const val COMP_H = 1000
        private const val P3_W = 128      // 偽 3D:影片縮成 128×72 算清晰度
        private const val P3_H = 72
        private const val P3_UNIT = 7     // 偽 3D 景深圖 / 近景保護地圖的材質位置
        private const val SB_S = 160      // 近景保護:每隻眼縮成 160×160 比對
        private const val DEPTH_W = 320   // 深度分析:整個左右3D 畫面縮成 320×90(單眼 160×90)
        private const val DEPTH_H = 90
        const val CAP_W = 448             // 小慧看畫面的截圖寬度(Gemini 只需要小圖)
        private const val HUD_H = 0.18f  // 倒數數字高度(佔面板層高度比例)
        private val SCREEN_W = Math.toRadians(120.0).toFloat()  // 電影院螢幕寬度(弧長,半徑 1 時 = 120 度)

        // 影片用:可沿垂直軸翻轉(透視),uTilt > 0 時畫面右半往後倒
        private const val VIDEO_VS = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            uniform float uTilt;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPos.x * cos(uTilt), aPos.y, 0.0, 1.0 + aPos.x * sin(uTilt) * 0.6);
            }
        """

        private const val VS = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        // 影片材質的兩種來源:OES(網頁畫面直接用)或普通 2D 材質(4K 時複製出來、有 Mipmap)
        private const val OES_HEAD = """
            #extension GL_OES_EGL_image_external : require
            #define SAMPLER samplerExternalOES
            #define SAMPLE(p) texture2D(uTex, (uSt * vec4(p, 0.0, 1.0)).xy)
        """
        private const val TEX2D_HEAD = """
            #define SAMPLER sampler2D
            #define SAMPLE(p) texture2D(uTex, p)
        """

        // 平面影片:鏡片校正 + 取來源的某一塊(uSrc = 縮放 xy、位移 zw)
        private const val FS = """
            precision mediump float;
            uniform SAMPLER uTex;
            uniform mat4 uSt;
            uniform vec2 uK;
            uniform vec4 uSrc;
            uniform sampler2D uDepth;
            uniform float uShift;
            varying vec2 vUv;
            void main() {
                vec2 c = vUv - 0.5;
                float s2 = dot(c, c);
                vec2 uv = 0.5 + c * (1.0 + (uK.x + uK.y * s2) * s2);
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    return;
                }
                // 偽 3D:依景深圖左右錯開一點(近的東西兩眼往相反方向移)
                if (uShift != 0.0) uv.x = clamp(uv.x + uShift * (texture2D(uDepth, uv).r - 0.5), 0.0, 1.0);
                uv = uv * uSrc.xy + uSrc.zw;
                gl_FragColor = SAMPLE(uv);
            }
        """

        // 把 OES 畫面原樣複製到 2D 材質(4K Mipmap 用)
        private const val BLIT_FS = """
            precision mediump float;
            uniform SAMPLER uTex;
            uniform mat4 uSt;
            varying vec2 vUv;
            void main() {
                gl_FragColor = SAMPLE(vUv);
            }
        """

        // 球面影片:每個像素算出視線方向 → 經緯度 → 影片上的位置
        // uLon = 經度換算比例(180 度影片 = 1/π,360 度影片 = 1/2π)
        private const val FS_180 = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform SAMPLER uTex;
            uniform mat4 uSt;
            uniform mat3 uHead;
            uniform vec2 uTan;
            uniform vec2 uK;
            uniform vec4 uSrc;
            uniform float uLon;
            uniform float uYaw;
            uniform float uFish;   // > 0 = 魚眼(值 = 半個視角,弧度);0 = 攤平的經緯度格式
            uniform float uEnh;    // 畫質加強:銳利化強度(0 = 關)
            uniform float uClar;   // 畫質加強「強」:清晰感(較大範圍的明暗對比)
            uniform vec2 uTexel;   // 來源一個像素的大小(材質座標)
            uniform sampler2D uDepth;   // 近景保護:每塊額外的視差(0.5 = 不動)
            uniform float uShift;
            varying vec2 vUv;
            // 取樣限制在這隻眼睛的範圍內(不會取到另一眼的畫面)
            vec4 tap(vec2 p) {
                vec2 a = uSrc.zw;
                vec2 b = uSrc.zw + uSrc.xy;
                return SAMPLE(clamp(p, min(a, b) + uTexel * 0.5, max(a, b) - uTexel * 0.5));
            }
            float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
            // 放大:Catmull-Rom 曲線內插(5 次取樣),比一般的線性混合銳利
            vec4 catmull(vec2 uv) {
                vec2 sp = uv / uTexel;
                vec2 tc = floor(sp - 0.5) + 0.5;
                vec2 f = sp - tc;
                vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
                vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
                vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
                vec2 w3 = f * f * (-0.5 + 0.5 * f);
                vec2 w12 = w1 + w2;
                vec2 t0 = (tc - 1.0) * uTexel;
                vec2 t3 = (tc + 2.0) * uTexel;
                vec2 t12 = (tc + w2 / w12) * uTexel;
                vec4 r = tap(vec2(t12.x, t0.y)) * (w12.x * w0.y)
                       + tap(vec2(t0.x, t12.y)) * (w0.x * w12.y)
                       + tap(t12) * (w12.x * w12.y)
                       + tap(vec2(t3.x, t12.y)) * (w3.x * w12.y)
                       + tap(vec2(t12.x, t3.y)) * (w12.x * w3.y);
                float ws = w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
                return clamp(r / ws, 0.0, 1.0);
            }
            // 畫質加強:邊緣感知放大(沿著邊緣方向抹平鋸齒)+ 自適應銳利化(只加強原本就有的邊緣)
            vec4 enhance(vec2 uv) {
                vec3 base = catmull(uv).rgb;
                vec3 n = tap(uv + vec2(0.0, uTexel.y)).rgb;
                vec3 s = tap(uv - vec2(0.0, uTexel.y)).rgb;
                vec3 e = tap(uv + vec2(uTexel.x, 0.0)).rgb;
                vec3 w = tap(uv - vec2(uTexel.x, 0.0)).rgb;
                vec2 g = vec2(luma(e) - luma(w), luma(n) - luma(s));
                float gl = length(g);
                if (gl > 0.02) {
                    vec2 t = vec2(-g.y, g.x) / gl * uTexel * 0.75;
                    vec3 along = 0.5 * (tap(uv + t).rgb + tap(uv - t).rgb);
                    base = mix(base, along, 0.3 * clamp(gl * 4.0, 0.0, 1.0));
                }
                // 只銳利亮度(各顏色分開銳利會在邊緣出現彩色的鑲邊)
                float lb = luma(base);
                float ln = luma(n); float ls = luma(s); float le = luma(e); float lw = luma(w);
                float mn = min(min(min(ln, ls), min(le, lw)), lb);
                float mx = max(max(max(ln, ls), max(le, lw)), lb);
                float amp = sqrt(clamp(min(mn, 1.0 - mx) / max(mx, 0.0001), 0.0, 1.0));
                // 平坦的地方(天空、暗部的壓縮雜訊 / 色塊)差異很小:不銳化,避免把雜訊放大
                float detail = smoothstep(0.02, 0.06, mx - mn);
                float k = -amp * uEnh * detail;
                float sharp = (lb + k * (ln + ls + le + lw)) / (1.0 + 4.0 * k);
                if (uClar > 0.0) {
                    // 清晰感:和周圍(約 3 個像素外)的平均亮度比,拉開明暗差;很亮 / 很暗的地方少做,不會過曝死黑
                    vec2 r = uTexel * 2.5;
                    float around = 0.25 * (luma(tap(uv + r).rgb) + luma(tap(uv - r).rgb)
                        + luma(tap(uv + vec2(r.x, -r.y)).rgb) + luma(tap(uv + vec2(-r.x, r.y)).rgb));
                    sharp += clamp(uClar * (sharp - around), -0.04, 0.04) * 4.0 * lb * (1.0 - lb);   // 每點最多改一點點,高反差邊緣不會出黑框
                }
                return vec4(clamp(base + (sharp - lb), 0.0, 1.0), 1.0);
            }
            vec4 look(vec2 p) { return uEnh > 0.0 ? enhance(p) : SAMPLE(p); }
            void main() {
                vec2 c = vUv * 2.0 - 1.0;
                float s2 = dot(c, c) * 0.25;
                c *= 1.0 + (uK.x + uK.y * s2) * s2;
                vec3 d = uHead * vec3(c.x * uTan.x, c.y * uTan.y, 1.0);
                if (uFish > 0.0) {
                    // 等距魚眼:離正前方的角度 = 離圓心的距離
                    vec3 n = normalize(d);
                    float th = acos(clamp(n.z, -1.0, 1.0));
                    float r = th / uFish * 0.5;
                    if (r > 0.5) {
                        gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                        return;
                    }
                    float l = length(n.xy);
                    vec2 dir = l > 0.00001 ? n.xy / l : vec2(0.0);
                    vec2 fuv = vec2(0.5 + uYaw, 0.5) + dir * r;
                    if (uShift != 0.0) fuv.x = clamp(fuv.x + uShift * (texture2D(uDepth, fuv).r - 0.5), 0.0, 1.0);
                    gl_FragColor = look(fuv * uSrc.xy + uSrc.zw);
                    return;
                }
                float lon = atan(d.x, d.z);
                float lat = atan(d.y, length(d.xz));
                vec2 uv = vec2(lon * uLon + 0.5 + uYaw, lat / 3.14159265 + 0.5);
                if (uv.x < 0.0 || uv.x > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    return;
                }
                // 近景保護:太近的東西兩眼往回錯開一點(依兩眼比對出的真實前後)
                if (uShift != 0.0) uv.x = clamp(uv.x + uShift * (texture2D(uDepth, uv).r - 0.5), 0.0, 1.0);
                uv = uv * uSrc.xy + uSrc.zw;
                gl_FragColor = look(uv);
            }
        """

        // 曲面巨幕:影片貼在圓弧螢幕上(半徑 1 的圓柱,固定在空間中,轉頭看左右)
        // uArc = 螢幕的弧度(從圓心看張開的角度)、uH = 螢幕高度、uLift = 螢幕往上移
        // uZo = 自己站的位置(0 = 圓心,越大越靠近螢幕、螢幕看起來越大)
        private const val FS_CURVE = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform SAMPLER uTex;
            uniform mat4 uSt;
            uniform mat3 uHead;
            uniform vec2 uTan;
            uniform vec2 uK;
            uniform vec4 uSrc;
            uniform float uArc;
            uniform float uH;
            uniform float uLift;
            uniform float uZo;
            uniform float uDome;
            uniform float uEdge;
            uniform sampler2D uComp;
            uniform vec4 uCompRect;
            uniform float uShowComp;
            uniform float uCompShift;
            uniform sampler2D uDepth;
            uniform float uShift;
            varying vec2 vUv;
            // 電影院陪看:旁邊座位的小慧(圖片,依經緯度貼在空間中;預乘 alpha)
            vec4 companion(vec3 d) {
                if (uShowComp < 0.5) return vec4(0.0);
                float lon = atan(d.x, d.z);
                float lat = atan(d.y, length(d.xz));
                vec2 q = vec2((lon - uCompRect.x) / (2.0 * uCompRect.z) + 0.5, (lat - uCompRect.y) / (2.0 * uCompRect.w) + 0.5);
                if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) return vec4(0.0);
                return texture2D(uComp, vec2(q.x, 1.0 - q.y));
            }
            void main() {
                vec2 c = vUv * 2.0 - 1.0;
                float s2 = dot(c, c) * 0.25;
                c *= 1.0 + (uK.x + uK.y * s2) * s2;
                vec3 d = uHead * vec3(c.x * uTan.x, c.y * uTan.y, 1.0);
                // 她坐得很近:左右眼看到的位置差一點(左眼偏右、右眼偏左),看起來比螢幕近
                vec4 comp = companion(uHead * vec3((c.x + uCompShift) * uTan.x, c.y * uTan.y, 1.0));
                float cc = uZo * uZo - 1.0;
                float b = 2.0 * uZo * d.z;
                // 圓柱螢幕:從自己的位置 (0, 0, uZo) 沿視線找到螢幕上的點
                vec2 pc = vec2(0.0, 0.0);
                float a = d.x * d.x + d.z * d.z;
                if (a > 1e-6) {
                    float t = (-b + sqrt(b * b - 4.0 * a * cc)) / (2.0 * a);
                    pc = vec2(atan(t * d.x, uZo + t * d.z), t * d.y);
                } else {
                    pc = vec2(0.0, d.y > 0.0 ? 1e3 : -1e3);
                }
                // 上下彎曲:改用球形螢幕(上下也往自己彎),依比例混合
                if (uDome > 0.0) {
                    float a2 = dot(d, d);
                    float t2 = (-b + sqrt(b * b - 4.0 * a2 * cc)) / (2.0 * a2);
                    vec3 p = vec3(t2 * d.x, t2 * d.y, uZo + t2 * d.z);
                    vec2 ps = vec2(atan(p.x, p.z), asin(clamp(p.y, -1.0, 1.0)));
                    pc = mix(pc, ps, uDome);
                }
                // 邊緣拉伸:中間維持比例,越往兩邊拉得越寬
                float sx = clamp(pc.x / uArc * 2.0, -2.0, 2.0);
                float fx = (1.0 + uEdge) * sx - uEdge * sx * sx * sx;
                vec2 uv = vec2(abs(sx) > 1.0 ? -1.0 : fx * 0.5 + 0.5, (pc.y - uLift) / uH + 0.5);
                vec4 col = vec4(0.0, 0.0, 0.0, 1.0);
                if (!(uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0)) {
                    if (uShift != 0.0) uv.x = clamp(uv.x + uShift * (texture2D(uDepth, uv).r - 0.5), 0.0, 1.0);
                    col = SAMPLE(uv * uSrc.xy + uSrc.zw);
                }
                gl_FragColor = vec4(comp.rgb + col.rgb * (1.0 - comp.a), 1.0);
            }
        """

        // 游標 + 面板,套用相同的鏡片校正,輸出預乘 alpha
        private const val OVERLAY_FS = """
            precision mediump float;
            uniform sampler2D uPanel;
            uniform vec2 uK;
            uniform vec4 uRect;
            uniform float uShowPanel;
            uniform vec2 uCursor;
            uniform float uShowCursor;
            uniform float uAspect;
            uniform sampler2D uHud;
            uniform vec4 uHudRect;
            uniform float uShowHud;
            varying vec2 vUv;
            void main() {
                vec2 c = vUv - 0.5;
                float s2 = dot(c, c);
                vec2 uv = 0.5 + c * (1.0 + (uK.x + uK.y * s2) * s2);
                vec4 col = vec4(0.0);
                if (uShowHud > 0.5 && uv.x >= uHudRect.x && uv.x <= uHudRect.z && uv.y >= uHudRect.y && uv.y <= uHudRect.w) {
                    vec2 p = (uv - uHudRect.xy) / (uHudRect.zw - uHudRect.xy);
                    col = texture2D(uHud, vec2(p.x, 1.0 - p.y));
                }
                if (uShowPanel > 0.5 && uv.x >= uRect.x && uv.x <= uRect.z && uv.y >= uRect.y && uv.y <= uRect.w) {
                    vec2 p = (uv - uRect.xy) / (uRect.zw - uRect.xy);
                    vec4 pc = texture2D(uPanel, vec2(p.x, 1.0 - p.y));
                    col = pc + col * (1.0 - pc.a);
                }
                vec2 d = uv - uCursor;
                d.x *= uAspect;
                float len = length(d);
                if (uShowCursor > 0.5 && len < 0.012) {
                    col = len < 0.007 ? vec4(1.0, 0.25, 0.25, 1.0) : vec4(1.0);
                }
                gl_FragColor = col;
            }
        """
    }

    @Volatile var vrMode = false
    @Volatile var mode = MODE_2D
    @Volatile var ipd = 0f          // 左右間距偏移(佔單眼寬度比例,負 = 往中間靠)
    @Volatile var zoom = 1.4f       // 平面模式畫面放大倍率(超出單眼範圍的部分裁掉,填滿視野)
    @Volatile var distortion = 0.15f // 桶形校正強度(k1)
    @Volatile var distortion2 = 0f   // 第二項(k2,Cardboard 鏡片模型):主要影響邊緣,0 = 和以前一樣
    // 曲面巨幕(2D曲面模式;左右3D 設定弧度時也用)
    @Volatile var curve = 0f        // 螢幕的弧度(度);左右3D 為 0 = 一般平面畫面(跟著頭)
    @Volatile var curveSize = 1.4f  // 畫面大小:1.4 = 站在圓心,越大越靠近螢幕
    @Volatile var dome = 0f         // 上下彎曲 0~1(0 = 圓柱,1 = 球形)
    @Volatile var edge = 0f         // 邊緣拉伸 0~0.45

    /** 目前是曲面巨幕:畫面固定在空間中,需要頭部方向 */
    fun isCurved() = curve > 0.5f && (mode == MODE_CURVE || mode == MODE_SBS)
    @Volatile var lift = 0.05f      // 畫面往上移(佔高度比例),VR 盒子下緣較看不到
    @Volatile var viewAngle = 0f    // VR180 / 魚眼影片的視角(度;網站有寫就用網站的,例如 190、200);0 = 不知道
    @Volatile var fovDeg = 90f      // VR180 單眼水平視野(配合 VR 盒子鏡片)
    // 兩眼畫面中間的黑色空隙(佔整個寬度比例),避免看到另一眼畫面的雙影(每個模式各自設定)
    @Volatile var gap = 0.1f
    @Volatile var panelDepth = 0f   // 面板距離:兩眼面板往中間移(正 = 看起來較近,佔單眼寬度比例)
    @Volatile var showHud = false   // 畫面正中央的倒數數字
    /** 中央小框的大小倍率、往下移多少(佔畫面高度):小慧的麥克風 / 三個點用小一點、下面一點 */
    @Volatile var hudScale = 1f
    @Volatile var hudDown = 0f
    // VR 檢測:畫檢測圖(CalibArt)取代網頁;calibFrame = 用平面模式的畫面大小 / 高低(量畫面大小用)
    @Volatile var calib = false
    @Volatile var calibFrame = false
    @Volatile var calibLine = false
    @Volatile var calibSphere = false   // VR視野檢測:檢測圖當成 180 度球面影片,跟著頭轉
    // 依影片自動調整(MainActivity 慢慢改,避免畫面跳動):
    // autoZoom = 平面 2D 畫面大小的倍率(依影片比例);autoIpd = 左右3D 額外的左右間距(依影片深度)
    @Volatile var autoZoom = 1f
    @Volatile var autoIpd = 0f
    @Volatile var depthRequest = false
    /**
     * 偽 3D(2D 轉立體,只用在平面 2D 和電影院):強度(佔影片寬度,0 = 關);
     * pseudoGate = 現在適合用(MainActivity 設:正在看影片、不是網頁紅點)
     */
    @Volatile var pseudo3d = 0f
    /** 畫質加強(VR180 / 魚眼 / 360):銳利化強度,0 = 關;clarity = 「強」的清晰感 */
    @Volatile var enhance = 0f
    @Volatile var clarity = 0f
    /** 偽 3D 目前實際的強度(0~1,自動減弱後;顯示用) */
    val pseudoLevel get() = if (p3Live) pseudo.strength else 0f

    /**
     * 近景保護(VR180 / 魚眼):人物貼近鏡頭、兩眼視差超過舒適範圍時,超過的部分拉回幾成(0 = 關);
     * nearComfortDeg = 舒適範圍(度,比最遠的景物近多少以內不動)。兩眼比對用 StereoBoost;
     * boostGate = 現在適合用(MainActivity 設:不是網頁紅點)。(「立體加強」2.0.198 刪除)
     */
    @Volatile var boostGate = false
    @Volatile var nearGuard = 0f
    @Volatile var nearComfortDeg = 3f
    /** 近景保護目前最多拉回幾度(顯示用;0 = 沒有太近的東西) */
    @Volatile var nearPullDeg = 0f
        private set
    private var sbComfort = 0f      // 舒適範圍換成單眼寬度比例(依影片視角)
    private var sbDegPerEye = 180f
    private val boost = StereoBoost()
    private var sbFbo = 0
    private var sbTex = 0
    private var sbMapTex = 0
    private var sbLive = false
    private var sbAt = 0L
    private val sbBuf: ByteBuffer = ByteBuffer.allocateDirect(SB_S * 2 * SB_S * 4).order(ByteOrder.nativeOrder())
    private val sbWork: ByteBuffer = ByteBuffer.allocate(SB_S * 2 * SB_S * 4)
    private val sbBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var sbDirty = false
    @Volatile private var sbGen = 0
    private val sbBytes: ByteBuffer = ByteBuffer.allocateDirect(StereoBoost.GN * StereoBoost.GN).order(ByteOrder.nativeOrder())
    private val sbExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile var pseudoGate = false
    private val pseudo = PseudoDepth()
    private var p3Fbo = 0
    private var p3Tex = 0
    private var p3DepthTex = 0
    private var p3Live = false
    private var p3At = 0L
    private val p3Buf: ByteBuffer = ByteBuffer.allocateDirect(P3_W * P3_H * 4).order(ByteOrder.nativeOrder())
    private val p3Bytes: ByteBuffer = ByteBuffer.allocateDirect(PseudoDepth.GW * PseudoDepth.GH).order(ByteOrder.nativeOrder())
    /**
     * 小慧看畫面:設了之後下一格把目前的影片畫面縮成小圖(寬 CAP_W)交給這個函式(繪圖執行緒呼叫,失敗給 null),
     * 左右3D 只取左眼、上下只取上半
     */
    @Volatile var frameRequest: ((Bitmap?) -> Unit)? = null
    private var capFbo = 0
    private var capTex = 0
    /** 深度分析結果(在繪圖執行緒呼叫):左右3D 要加多少左右間距,最遠的景物才會剛好在無限遠;NaN = 看不出來 */
    @Volatile var onDepth: (Float) -> Unit = {}   // 畫面正中間的白線(把手機放正用,不受間距 / 空隙影響)
    @Volatile var showCursor = false
    @Volatile var showPanel = false
    @Volatile var cursorX = 0.5f    // 0~1,原始畫面座標
    @Volatile var cursorY = 0.5f

    /** 影片在網頁中的位置 [x, y, 寬, 高](佔網頁的比例,y 向上);整頁 = [0,0,1,1] */
    @Volatile var crop = floatArrayOf(0f, 0f, 1f, 1f)

    /**
     * 網頁在虛擬螢幕中的大小(像素)。虛擬螢幕是正方形,網頁放在左上角,
     * 直式 / 橫式只要改網頁大小,不用重建虛擬螢幕(網頁不會重新載入)。
     */
    @Volatile var pageW = 16
    @Volatile var pageH = 9

    /** 網頁在材質中的位置 [x, y, 寬, 高](材質比例,y 向上;網頁在虛擬螢幕左上角) */
    private fun pageRect(): FloatArray {
        val w = pageW.toFloat() / srcW
        val h = pageH.toFloat() / srcH
        return floatArrayOf(0f, 1f - h, w, h)
    }

    /** 網頁中的一塊(網頁比例)→ 材質中的位置 */
    private fun toTexture(c: FloatArray): FloatArray {
        val p = pageRect()
        return floatArrayOf(p[0] + c[0] * p[2], p[1] + c[1] * p[3], c[2] * p[2], c[3] * p[3])
    }

    /** 球面模式頭部方向:把「相機座標的視線」轉成「影片座標」的 3x3 矩陣(直行優先) */
    @Volatile var head = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    /** 需要重畫時呼叫(由 MainActivity 設成 glView.requestRender) */
    @Volatile var onDirty: () -> Unit = {}

    /** 4K 畫質時開啟 Mipmap(手機不支援時自動略過) */
    @Volatile var useMipmap = false

    private var maxTex = 4096

    private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var frameAvailable = false
    private val stMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    private var texId = 0
    private var viewW = 1
    private var viewH = 1

    /** 一組著色器程式與它的參數位置 */
    private class Prog(val id: Int) {
        val aPos = GLES20.glGetAttribLocation(id, "aPos")
        val aUv = GLES20.glGetAttribLocation(id, "aUv")
        val uSt = GLES20.glGetUniformLocation(id, "uSt")
        val uTex = GLES20.glGetUniformLocation(id, "uTex")
        val uK = GLES20.glGetUniformLocation(id, "uK")
        val uTilt = GLES20.glGetUniformLocation(id, "uTilt")
        val uSrc = GLES20.glGetUniformLocation(id, "uSrc")
        val uHead = GLES20.glGetUniformLocation(id, "uHead")
        val uTan = GLES20.glGetUniformLocation(id, "uTan")
        val uLon = GLES20.glGetUniformLocation(id, "uLon")
        val uYaw = GLES20.glGetUniformLocation(id, "uYaw")
        val uFish = GLES20.glGetUniformLocation(id, "uFish")
        val uArc = GLES20.glGetUniformLocation(id, "uArc")
        val uH = GLES20.glGetUniformLocation(id, "uH")
        val uLift = GLES20.glGetUniformLocation(id, "uLift")
        val uZo = GLES20.glGetUniformLocation(id, "uZo")
        val uDome = GLES20.glGetUniformLocation(id, "uDome")
        val uEdge = GLES20.glGetUniformLocation(id, "uEdge")
        val uComp = GLES20.glGetUniformLocation(id, "uComp")
        val uCompRect = GLES20.glGetUniformLocation(id, "uCompRect")
        val uShowComp = GLES20.glGetUniformLocation(id, "uShowComp")
        val uCompShift = GLES20.glGetUniformLocation(id, "uCompShift")
        val uDepth = GLES20.glGetUniformLocation(id, "uDepth")
        val uShift = GLES20.glGetUniformLocation(id, "uShift")
        val uEnh = GLES20.glGetUniformLocation(id, "uEnh")
        val uTexel = GLES20.glGetUniformLocation(id, "uTexel")
        val uClar = GLES20.glGetUniformLocation(id, "uClar")
    }

    // [0] = 直接用 OES 材質,[1] = 用 Mipmap 的 2D 材質
    private lateinit var flatProg: Array<Prog>
    private lateinit var sphereProg: Array<Prog>
    private lateinit var curveProg: Array<Prog>
    private lateinit var blitProg: Prog

    // Mipmap 用的複製材質
    private var mipSupported = false
    private var mipTex = 0
    private var fbo = 0
    private var mipW = 0
    private var mipH = 0
    private var mipFresh = false   // 複製材質已有目前畫面

    // 左右3D 深度分析用的小畫面
    private var depthFbo = 0
    private var depthTex = 0
    private val depthBuf: ByteBuffer = ByteBuffer.allocateDirect(DEPTH_W * DEPTH_H * 4).order(ByteOrder.nativeOrder())

    // 疊加層(游標 + 控制面板)
    private var overlay = 0
    private var panelTex = 0
    private var oPos = 0; private var oUv = 0
    private var oPanel = 0; private var oK = 0; private var oRect = 0; private var oShowPanel = 0
    private var oCursor = 0; private var oShowCursor = 0; private var oAspect = 0
    private var oHud = 0; private var oHudRect = 0; private var oShowHud = 0
    private var hudTex = 0
    private val hudBitmap = Bitmap.createBitmap(HUD, HUD, Bitmap.Config.ARGB_8888)
    private var hudDirty = false

    private val panelLock = Any()
    private val panelBitmap = Bitmap.createBitmap(VrMenu.W, VrMenu.H, Bitmap.Config.ARGB_8888)
    private var panelDirty = false
    private var calibTex = 0
    private var calibBitmap: Bitmap? = null   // 用到檢測時才建立(約 8MB)
    private var calibDirty = false

    // 電影院陪看:小慧的圖片 + 字幕(在主執行緒畫好,下一格上傳)
    @Volatile var showCompanion = false
    /** 圖片在空間中的位置:[中心經度, 中心緯度, 半寬, 半高](弧度;經度負 = 左邊) */
    // 坐在左邊隔壁(半身照):左邊約 80 度、臉大約和眼睛同高;圖片上面 200 是字幕(在她頭上方)
    @Volatile var compRect = floatArrayOf(-1.40f, -0.06f, 0.36f, 0.60f)
    /** 她離你多近:兩眼各偏移的角度(弧度);0.043 ≈ 0.75 公尺 */
    @Volatile var compNear = 0.043f
    private var compTex = 0
    private var compBitmap: Bitmap? = null
    private var compDirty = false

    fun updateCompanion(draw: (Bitmap) -> Unit) {
        synchronized(panelLock) {
            val b = compBitmap ?: Bitmap.createBitmap(COMP_W, COMP_H, Bitmap.Config.ARGB_8888).also { compBitmap = it }
            draw(b)
            compDirty = true
        }
        onDirty()
    }

    /** 單眼畫面的寬 / 高(VR 檢測畫圖用) */
    fun eyeAspect() = (viewW / 2f) / viewH.coerceAtLeast(1)

    /** 在主執行緒畫檢測圖;畫完後下一個畫格上傳成材質 */
    fun updateCalib(draw: (Bitmap) -> Unit) {
        synchronized(panelLock) {
            val b = calibBitmap ?: Bitmap.createBitmap(CalibArt.HALF * 2, CalibArt.HALF, Bitmap.Config.ARGB_8888)
                .also { calibBitmap = it }
            draw(b)
            calibDirty = true
        }
        onDirty()
    }

    /** 檢測結束:釋放檢測圖 */
    fun releaseCalib() {
        synchronized(panelLock) {
            calibBitmap?.recycle()
            calibBitmap = null
            calibDirty = false
        }
    }

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            ))
            position(0)
        }

    /** 將網頁等比例塞進 w*h 區域,回傳 [x, y, 寬, 高](置中) */
    fun fitRect(w: Float, h: Float): FloatArray {
        val a = pageW.toFloat() / pageH
        var rw = w
        var rh = w / a
        if (rh > h) { rh = h; rw = h * a }
        return floatArrayOf((w - rw) / 2f, (h - rh) / 2f, rw, rh)
    }

    /** 改變虛擬螢幕解析度(畫質;正方形) */
    fun setBufferSize(w: Int, h: Int) {
        srcW = w
        srcH = h
        surfaceTexture?.setDefaultBufferSize(w, h)
        mipFresh = false
        onDirty()
    }

    /** 在主執行緒畫倒數數字;畫完後下一個畫格上傳成材質 */
    fun updateHud(draw: (Bitmap) -> Unit) {
        synchronized(panelLock) {
            draw(hudBitmap)
            hudDirty = true
        }
        onDirty()
    }

    /** 在主執行緒畫面板;畫完後下一個畫格上傳成材質 */
    fun updatePanel(draw: (Bitmap) -> Unit) {
        synchronized(panelLock) {
            draw(panelBitmap)
            panelDirty = true
        }
        onDirty()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        flatProg = arrayOf(Prog(buildProgram(VIDEO_VS, OES_HEAD + FS)), Prog(buildProgram(VIDEO_VS, TEX2D_HEAD + FS)))
        sphereProg = arrayOf(Prog(buildProgram(VS, OES_HEAD + FS_180)), Prog(buildProgram(VS, TEX2D_HEAD + FS_180)))
        curveProg = arrayOf(Prog(buildProgram(VS, OES_HEAD + FS_CURVE)), Prog(buildProgram(VS, TEX2D_HEAD + FS_CURVE)))
        blitProg = Prog(buildProgram(VS, OES_HEAD + BLIT_FS))

        // 2D 材質的 Mipmap 需要非 2 次方尺寸支援(OpenGL ES 3 以上或對應擴充)
        val ver = GLES20.glGetString(GLES20.GL_VERSION) ?: ""
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        maxTex = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        mipSupported = (ver.contains("OpenGL ES 3") || ext.contains("GL_OES_texture_npot")) && maxTex >= 3840
        mipTex = 0
        fbo = 0
        mipW = 0
        mipH = 0
        mipFresh = false
        depthFbo = 0
        capFbo = 0
        p3Fbo = 0
        p3Live = false
        pseudo.reset()
        p3DepthTex = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        uploadPseudo()
        sbFbo = 0
        sbLive = false
        sbGen++
        boost.reset()
        sbMapTex = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        uploadBoost()

        overlay = buildProgram(VS, OVERLAY_FS)
        oPos = GLES20.glGetAttribLocation(overlay, "aPos")
        oUv = GLES20.glGetAttribLocation(overlay, "aUv")
        oPanel = GLES20.glGetUniformLocation(overlay, "uPanel")
        oK = GLES20.glGetUniformLocation(overlay, "uK")
        oRect = GLES20.glGetUniformLocation(overlay, "uRect")
        oShowPanel = GLES20.glGetUniformLocation(overlay, "uShowPanel")
        oCursor = GLES20.glGetUniformLocation(overlay, "uCursor")
        oShowCursor = GLES20.glGetUniformLocation(overlay, "uShowCursor")
        oAspect = GLES20.glGetUniformLocation(overlay, "uAspect")
        oHud = GLES20.glGetUniformLocation(overlay, "uHud")
        oHudRect = GLES20.glGetUniformLocation(overlay, "uHudRect")
        oShowHud = GLES20.glGetUniformLocation(overlay, "uShowHud")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texId = ids[0]
        GLES20.glGenTextures(1, ids, 0)
        panelTex = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenTextures(1, ids, 0)
        hudTex = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenTextures(1, ids, 0)
        calibTex = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, calibTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenTextures(1, ids, 0)
        compTex = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE6)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        // GL 環境重建後要重新上傳
        synchronized(panelLock) { panelDirty = true; hudDirty = true; calibDirty = calibBitmap != null; compDirty = compBitmap != null }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(texId).apply {
            setDefaultBufferSize(srcW, srcH)
            setOnFrameAvailableListener { frameAvailable = true; onDirty() }
        }
        surfaceTexture = st
        onSurfaceReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width
        viewH = height
    }

    /** 4K 時把目前網頁畫面複製到 2D 材質並產生 Mipmap */
    private fun updateMipmap(newFrame: Boolean): Boolean {
        if (!useMipmap || !mipSupported || srcW > maxTex || srcH > maxTex) return false
        if (mipTex == 0 || mipW != srcW || mipH != srcH) {
            val ids = IntArray(1)
            if (mipTex == 0) { GLES20.glGenTextures(1, ids, 0); mipTex = ids[0] }
            if (fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0] }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mipTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, srcW, srcH, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, mipTex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            if (!ok) { mipSupported = false; return false }
            mipW = srcW
            mipH = srcH
            mipFresh = false
        }
        if (newFrame || !mipFresh) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glViewport(0, 0, srcW, srcH)
            val p = blitProg
            GLES20.glUseProgram(p.id)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glUniform1i(p.uTex, 0)
            GLES20.glUniformMatrix4fv(p.uSt, 1, false, stMatrix, 0)
            bindQuad(p.aPos, p.aUv)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mipTex)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            mipFresh = true
        }
        return true
    }

    /** 這一格是否用 Mipmap 的 2D 材質(否則直接用 OES) */
    private var useMip = false

    private fun bindVideoTexture(p: Prog) {
        if (useMip) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mipTex)
            GLES20.glUniform1i(p.uTex, 3)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        } else {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glUniform1i(p.uTex, 0)
            GLES20.glUniformMatrix4fv(p.uSt, 1, false, stMatrix, 0)
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val newFrame = frameAvailable
        if (newFrame) {
            frameAvailable = false
            surfaceTexture?.updateTexImage()
            surfaceTexture?.getTransformMatrix(stMatrix)
        }
        useMip = updateMipmap(newFrame)

        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, viewW, viewH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (!vrMode) {
            val r = fitRect(viewW.toFloat(), viewH.toFloat())
            GLES20.glViewport(r[0].toInt(), r[1].toInt(), r[2].toInt(), r[3].toInt())
            val p = pageRect()
            drawVideo(0f, 0f, p[2], p[3], p[0], p[1])
            return
        }

        synchronized(panelLock) {
            if (panelDirty) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTex)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, panelBitmap, 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                panelDirty = false
            }
            if (hudDirty) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, hudBitmap, 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                hudDirty = false
            }
            val pb = compBitmap
            if (compDirty && pb != null) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE6)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compTex)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, pb, 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                compDirty = false
            }
            val cb = calibBitmap
            if (calibDirty && cb != null) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, calibTex)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, cb, 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                calibDirty = false
            }
        }

        val eyeW = viewW / 2
        val m = mode
        val halfGap = (gap * viewW / 2f).toInt().coerceIn(0, eyeW / 2)
        // 平面 2D 模式看整頁;其他模式只取網頁中的影片區域
        val c = toTexture(if (m == MODE_2D) floatArrayOf(0f, 0f, 1f, 1f) else crop)
        if (depthRequest && (m == MODE_SBS || isHalfSphere(m)) && !calib) {
            depthRequest = false
            analyzeDepth(c, m)
        }
        frameRequest?.let { cb ->
            frameRequest = null
            cb(try { captureFrame(c, m) } catch (e: Throwable) { null })
        }
        val p3 = pseudo3d > 0f && pseudoGate && !calib && (m == MODE_2D || m == MODE_CURVE)
        if (p3) {
            val now = SystemClock.uptimeMillis()
            if (!p3Live || now - p3At > 150) {
                p3At = now
                updatePseudo(c)
            }
            p3Live = true
        } else if (p3Live) {
            p3Live = false
            pseudo.reset()
        }
        val p3Shift = if (p3) pseudo3d * pseudo.strength else 0f
        val sb = nearGuard > 0f && boostGate && !calib && isHalfSphere(m)
        if (sb) {
            // 單眼畫面寬 = 影片視角(VR180 = 180 度,魚眼不知道時 190 度)
            val eyeDeg = if (viewAngle > 0f) viewAngle.coerceIn(90f, 270f) else if (m == MODE_FISHEYE) 190f else 180f
            val cf = nearComfortDeg / eyeDeg
            if (cf != sbComfort || eyeDeg != sbDegPerEye) { sbComfort = cf; sbDegPerEye = eyeDeg; sbDirty = true }
            val now = SystemClock.uptimeMillis()
            if (!sbLive) { sbLive = true; sbAt = 0L }
            if (now - sbAt > 250 && !sbBusy.get()) {
                sbAt = now
                updateBoost(c)
            }
            if (sbDirty) { sbDirty = false; uploadBoost() }
        } else if (sbLive) {
            sbLive = false
            sbGen++
            boost.reset()
            uploadBoost()
        }
        // 地圖存的是 0.5 + 額外視差 × 10(單眼寬度比例,StereoBoost.extra);左眼往右、右眼往左各移一半
        val sbShift = if (sb) -0.05f else 0f
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        for (eye in 0..1) {
            val r = fitRect(eyeW.toFloat(), viewH.toFloat())
            lastRectH = r[3]
            lastViewH = viewH
            val side = if (eye == 0) -1f else 1f
            // ipd < 0:兩眼畫面往中間靠;ipd > 0:往外拉開
            val extra = if (m == MODE_SBS && !isCurved()) autoIpd else 0f
            val shift = (ipd + extra) * eyeW * side
            val cx = eye * eyeW + eyeW / 2f + shift
            val cy = viewH / 2f
            // 中間空隙:左眼裁掉右緣、右眼裁掉左緣
            if (eye == 0) GLES20.glScissor(0, 0, eyeW - halfGap, viewH)
            else GLES20.glScissor(eyeW + halfGap, 0, eyeW - halfGap, viewH)

            if (calib) {
                // VR 檢測:整個單眼畫面(或平面模式的畫面範圍)畫檢測圖,套用目前的間距、空隙、鏡片校正
                if (calibSphere) {
                    GLES20.glViewport((cx - eyeW / 2f).toInt(), 0, eyeW, viewH)
                    drawCalibSphere(eyeW.toFloat() / viewH)
                    continue
                }
                if (calibFrame) {
                    val z = zoom
                    val vy = cy + lift * viewH
                    GLES20.glViewport((cx - r[2] * z / 2f).toInt(), (vy - r[3] * z / 2f).toInt(),
                        (r[2] * z).toInt(), (r[3] * z).toInt())
                } else GLES20.glViewport((cx - eyeW / 2f).toInt(), 0, eyeW, viewH)
                drawCalib(eye)
                if (eye == 1 && calibLine) {
                    GLES20.glScissor(viewW / 2 - 3, 0, 6, viewH)
                    GLES20.glClearColor(1f, 1f, 1f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                }
                continue
            }

            // 這隻眼睛取來源的哪一塊(左右3D 取左 / 右半,上下3D 取上 / 下半)
            var sx = c[2]; var sy = c[3]; var ox = c[0]; var oy = c[1]
            if (m == MODE_SBS || isHalfSphere(m)) {
                sx *= 0.5f
                if (eye == 1) ox += sx
            } else if (m == MODE_TB360) {
                sy *= 0.5f
                if (eye == 0) oy += sy   // y 向上:上半在 oy + 一半
            }

            if (isSphere(m)) {
                GLES20.glViewport((cx - eyeW / 2f).toInt(), 0, eyeW, viewH)
                // 不知道視角時:VR180 = 180 度,魚眼最常見的是 190 度
                val deg = if (viewAngle > 0f) viewAngle else if (m == MODE_FISHEYE) 190f else 180f
                val ang = Math.toRadians(deg.coerceIn(90f, 270f).toDouble())
                val lon = if (m == MODE_TB360 || m == MODE_360) 0.5 / Math.PI else 1.0 / ang
                // VR180 / 魚眼依影片自動對齊:左眼往左、右眼往右各轉一半,讓遠方景物左右重合
                val yaw = if (isHalfSphere(m)) side * autoIpd * 0.5f else 0f
                val fish = if (m == MODE_FISHEYE) (ang / 2).toFloat() else 0f
                drawSphere(sx, sy, ox, oy, eyeW.toFloat() / viewH, lon.toFloat(), yaw, fish, side * sbShift)
            } else if (isCurved()) {
                GLES20.glViewport((cx - eyeW / 2f).toInt(), 0, eyeW, viewH)
                drawCurve(sx, sy, ox, oy, eyeW.toFloat() / viewH, side, side * p3Shift)
            } else {
                val z = zoom * (if (m == MODE_2D) autoZoom else 1f)
                val vy = cy + lift * viewH
                val px = if (m == MODE_2D) panX * r[2] * z else 0f
                GLES20.glViewport(
                    (cx - r[2] * z / 2f - px).toInt(), (vy - r[3] * z / 2f).toInt(),
                    (r[2] * z).toInt(), (r[3] * z).toInt()
                )
                drawVideo(distortion, 0f, sx, sy, ox, oy, side * p3Shift, distortion2)
            }
            // 控制面板與游標不放大、不移動,確保完整看得到;
            // 面板距離:左眼往右、右眼往左移 = 面板看起來較近
            // 只有紅點(沒有面板)時放在和網頁同一個距離,才會「貼」在網頁上;
            // 置中倒數和面板用同一個距離(面板看起來不會雙影,倒數也就不會)
            val ocx = cx - side * (if (showPanel || showHud) panelDepth else 0f) * eyeW
            GLES20.glViewport((ocx - r[2] / 2f).toInt(), (cy - r[3] / 2f).toInt(), r[2].toInt(), r[3].toInt())
            drawOverlay()
        }
    }

    private fun bindQuad(pos: Int, uv: Int) {
        quad.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(pos)
        quad.position(2)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(uv)
    }

    private fun drawVideo(k: Float, tiltRad: Float, sx: Float, sy: Float, ox: Float, oy: Float, shift: Float = 0f, k2: Float = 0f) {
        val p = flatProg[if (useMip) 1 else 0]
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(p.id)
        bindVideoTexture(p)
        bindPseudo(p, shift)
        GLES20.glUniform2f(p.uK, k, k2)
        GLES20.glUniform1f(p.uTilt, tiltRad)
        GLES20.glUniform4f(p.uSrc, sx, sy, ox, oy)
        bindQuad(p.aPos, p.aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawSphere(sx: Float, sy: Float, ox: Float, oy: Float, aspect: Float, lonScale: Float, yaw: Float, fish: Float,
                           shift: Float = 0f) {
        val p = sphereProg[if (useMip) 1 else 0]
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(p.id)
        bindVideoTexture(p)
        GLES20.glUniform2f(p.uK, distortion, distortion2)
        GLES20.glUniformMatrix3fv(p.uHead, 1, false, head, 0)
        val tx = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
        GLES20.glUniform2f(p.uTan, tx, tx / aspect)
        GLES20.glUniform4f(p.uSrc, sx, sy, ox, oy)
        GLES20.glUniform1f(p.uLon, lonScale)
        GLES20.glUniform1f(p.uYaw, yaw)
        GLES20.glUniform1f(p.uFish, fish)
        GLES20.glUniform1f(p.uEnh, enhance)
        GLES20.glUniform1f(p.uClar, clarity)
        bindPseudo(p, shift, sbMapTex)
        GLES20.glUniform2f(p.uTexel, 1f / srcW.coerceAtLeast(1), 1f / srcH.coerceAtLeast(1))
        bindQuad(p.aPos, p.aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    // 最近一次畫的單眼範圍高度(像素),紅點換算網頁位置用
    @Volatile private var lastRectH = 1f
    @Volatile private var lastViewH = 1

    /**
     * VR 平面 2D 模式:疊加層(紅點)座標 → 網頁上的位置(0~1,y 向下)。
     * 網頁畫面有放大(zoom)與往上移(lift),紅點不放大不移動,所以要換算。
     */
    fun pageAt(cx: Float, cy: Float): FloatArray {
        val z = (zoom * autoZoom).coerceAtLeast(0.1f)
        val liftN = lift * lastViewH / lastRectH.coerceAtLeast(1f)
        return floatArrayOf(0.5f + panX + (cx - 0.5f) / z, 0.5f + (cy - 0.5f + liftN) / z)
    }

    /** VR 網頁放大時左右移動(網頁寬度的比例,正 = 看右邊) */
    @Volatile var panX = 0f

    /** 曲面巨幕:螢幕寬度 = 張開的角度,高度依影片比例 */
    private fun drawCurve(sx: Float, sy: Float, ox: Float, oy: Float, aspect: Float, side: Float = 0f, shift: Float = 0f) {
        val p = curveProg[if (useMip) 1 else 0]
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(p.id)
        bindVideoTexture(p)
        bindPseudo(p, shift)
        GLES20.glUniform2f(p.uK, distortion, distortion2)
        GLES20.glUniformMatrix3fv(p.uHead, 1, false, head, 0)
        val tx = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
        GLES20.glUniform2f(p.uTan, tx, tx / aspect)
        GLES20.glUniform4f(p.uSrc, sx, sy, ox, oy)
        // 曲面弧度只改彎曲程度:螢幕寬度(弧長 SCREEN_W)和到螢幕中央的距離固定,
        // 弧度越大 = 圓的半徑越小、兩邊越往自己包;以半徑為 1 換算給著色器
        val arc = Math.toRadians(curve.toDouble()).toFloat().coerceAtLeast(0.02f)
        val radius = SCREEN_W / arc
        val videoAspect = (sx * srcW) / (sy * srcH).coerceAtLeast(1e-6f)
        val h = SCREEN_W / videoAspect.coerceAtLeast(0.1f) / radius
        // 邊緣拉伸:螢幕往兩邊加寬(最多 330 度),中間的比例不變
        val e = edge.coerceIn(0f, 0.45f)
        val arcEff = (arc * (1f + e)).coerceAtMost(Math.toRadians(330.0).toFloat())
        GLES20.glUniform1f(p.uArc, arcEff)
        GLES20.glUniform1f(p.uEdge, e)
        GLES20.glUniform1f(p.uDome, dome.coerceIn(0f, 1f))
        GLES20.glUniform1f(p.uH, h)
        GLES20.glUniform1f(p.uLift, lift * h)
        // 曲面大小 = 和螢幕中央的距離:越大越靠近(螢幕越大、要轉頭才看得到兩端)
        val dist = (1.4f / curveSize).coerceIn(0.3f, 1.8f)
        // 站的位置要在圓裡面(弧度很大又站很遠時,最遠只退到靠近圓的邊)
        GLES20.glUniform1f(p.uZo, (1f - dist / radius).coerceAtLeast(-0.9f))
        // 陪看的小慧(只在電影院模式)
        val comp = showCompanion && mode == MODE_CURVE && compBitmap != null
        GLES20.glUniform1f(p.uShowComp, if (comp) 1f else 0f)
        if (comp) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE6)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, compTex)
            GLES20.glUniform1i(p.uComp, 6)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            val r = compRect
            GLES20.glUniform4f(p.uCompRect, r[0], r[1], r[2], r[3])
            val tx = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
            GLES20.glUniform1f(p.uCompShift, side * compNear / tx.coerceAtLeast(0.1f))
        }
        bindQuad(p.aPos, p.aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** 平面畫面(左右3D)單眼上下的視角(度):依 VR視野、畫面大小算,3D 立體頁的相機用這個,大小才會 1 比 1 */
    fun flatVfovDeg(): Float {
        val eyeW = viewW / 2f
        val r = fitRect(eyeW, viewH.toFloat())
        val ty = tan(Math.toRadians(fovDeg / 2.0)) / (eyeW / viewH.coerceAtLeast(1))
        val frac = r[3] * zoom / viewH.coerceAtLeast(1)
        return Math.toDegrees(2.0 * kotlin.math.atan(ty * frac)).toFloat()
    }

    /**
     * 平面 2D:影片內容佔網頁的 cw × ch(比例)時,畫面大小要乘幾倍。
     * 檢測量到的「畫面大小」= 16:9 畫面四個角剛好看得到 → 看得到的範圍當成圓(鏡片視野),
     * 影片對角線和它一樣長;寬銀幕會更寬、直式影片會更高,但不超出單眼畫面、也不比原本小。
     */
    fun fitZoomFactor(cw: Float, ch: Float): Float {
        if (cw <= 0.01f || ch <= 0.01f) return 1f
        val eyeW = viewW / 2f
        val r = fitRect(eyeW, viewH.toFloat())
        val wp = r[2]; val hp = r[3]
        val z0 = zoom
        var z = z0 * kotlin.math.hypot(wp, hp) / kotlin.math.hypot(cw * wp, ch * hp)
        z = minOf(z, eyeW / (cw * wp), viewH / (ch * hp))
        return (maxOf(z, z0) / z0).coerceIn(1f, 3f)
    }

    /**
     * 把左右3D 畫面縮小讀回來,算出最遠景物的視差,換算成要加的左右間距。
     * VR180:只取兩眼半球正中間的一塊(左右 90 度、上下 50 度,變形最小),
     * 回傳遠方景物左右差多少(佔單眼影片寬度),畫的時候兩眼各轉一半把它對齊
     */
    /** 把影片畫面(材質中的 c 範圍)畫到小框,讀回成 Bitmap(上下翻正) */
    private fun captureFrame(c: FloatArray, m: Int): Bitmap? {
        var sx = c[2]; var sy = c[3]; val ox = c[0]; var oy = c[1]
        if (m == MODE_SBS || isHalfSphere(m)) sx *= 0.5f
        else if (m == MODE_TB360) { sy *= 0.5f; oy += sy }
        // 實際比例:材質是 srcW × srcH,c 是比例
        val aspect = (sx * srcW) / (sy * srcH).coerceAtLeast(1e-3f)
        val w = CAP_W
        val h = (w / aspect).toInt().coerceIn(120, CAP_W)
        if (capFbo == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); capTex = ids[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, capTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, CAP_W, CAP_W, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glGenFramebuffers(1, ids, 0); capFbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, capFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, capTex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (!ok) { capFbo = 0; return null }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, capFbo)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, w, h)
        drawVideo(0f, 0f, sx, sy, ox, oy)
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        buf.rewind()
        val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buf)
        // GL 的第一列在最下面:上下翻過來
        val out = Bitmap.createBitmap(raw, 0, 0, w, h, android.graphics.Matrix().apply { preScale(1f, -1f) }, false)
        raw.recycle()
        return out
    }

    /** 偽 3D:景深圖材質固定在 P3_UNIT(沒開時 shift = 0,著色器不讀) */
    private fun bindPseudo(p: Prog, shift: Float, tex: Int = p3DepthTex) {
        if (p.uDepth < 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + P3_UNIT)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(p.uDepth, P3_UNIT)
        GLES20.glUniform1f(p.uShift, shift)
    }

    /** 把 PseudoDepth 的景深圖上傳成小材質(32×18 灰階) */
    private fun uploadPseudo() {
        p3Bytes.position(0)
        for (v in pseudo.grid) p3Bytes.put((v * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
        p3Bytes.position(0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + P3_UNIT)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p3DepthTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, PseudoDepth.GW, PseudoDepth.GH, 0,
            GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, p3Bytes)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    /** 近景保護的地圖上傳成 20×20 灰階材質(0.5 + 額外視差 × 10) */
    private fun uploadBoost() {
        sbBytes.position(0)
        val g = if (sbLive) nearGuard else 0f
        var pull = 0f
        for (v in boost.grid) {
            val e = StereoBoost.extra(v, g, sbComfort)
            if (g > 0f) pull = maxOf(pull, g * -(v + sbComfort).coerceAtMost(0f))
            sbBytes.put(((0.5f + e * 10f) * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
        }
        nearPullDeg = pull * sbDegPerEye
        sbBytes.position(0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + P3_UNIT)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sbMapTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, StereoBoost.GN, StereoBoost.GN, 0,
            GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, sbBytes)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    /** 近景保護:左右眼各縮成 160×160 讀回,在背景執行緒比對(約 250ms 一次,算完下一格上傳) */
    private fun updateBoost(c: FloatArray) {
        if (sbFbo == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); sbTex = ids[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sbTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SB_S * 2, SB_S, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glGenFramebuffers(1, ids, 0); sbFbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sbFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, sbTex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (!ok) { nearGuard = 0f; return }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sbFbo)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        val sx = c[2] * 0.5f
        for (eye in 0..1) {
            GLES20.glViewport(eye * SB_S, 0, SB_S, SB_S)
            drawVideo(0f, 0f, sx, c[3], c[0] + eye * sx, c[1])
        }
        sbBuf.position(0)
        GLES20.glReadPixels(0, 0, SB_S * 2, SB_S, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, sbBuf)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        sbBuf.position(0)
        sbWork.position(0)
        sbWork.put(sbBuf)
        val gen = sbGen
        sbBusy.set(true)
        try {
            sbExec.execute {
                try {
                    if (gen == sbGen) {
                        boost.update(sbWork, SB_S * 2, SB_S)
                        if (gen == sbGen) sbDirty = true
                    }
                } catch (e: Throwable) {
                    Log.w("VrRenderer", "stereo boost", e)
                } finally { sbBusy.set(false) }
            }
        } catch (e: Throwable) { sbBusy.set(false) }
    }

    /** 偽 3D:影片縮小讀回 → 算景深圖(約 150ms 一次) */
    private fun updatePseudo(c: FloatArray) {
        if (p3Fbo == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); p3Tex = ids[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p3Tex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, P3_W, P3_H, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glGenFramebuffers(1, ids, 0); p3Fbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, p3Fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, p3Tex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (!ok) { pseudo3d = 0f; return }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, p3Fbo)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, P3_W, P3_H)
        drawVideo(0f, 0f, c[2], c[3], c[0], c[1])
        p3Buf.position(0)
        GLES20.glReadPixels(0, 0, P3_W, P3_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, p3Buf)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        pseudo.update(p3Buf, P3_W, P3_H)
        uploadPseudo()
    }

    private fun analyzeDepth(c: FloatArray, m: Int) {
        if (depthFbo == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); depthTex = ids[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, depthTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, DEPTH_W, DEPTH_H, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glGenFramebuffers(1, ids, 0); depthFbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, depthFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, depthTex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (!ok) { onDepth(Float.NaN); return }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, depthFbo)
        if (isHalfSphere(m)) {
            val sx = c[2] * 0.5f
            for (eye in 0..1) {
                GLES20.glViewport(eye * DEPTH_W / 2, 0, DEPTH_W / 2, DEPTH_H)
                drawVideo(0f, 0f, sx * 0.5f, c[3] * 0.28f, c[0] + eye * sx + sx * 0.25f, c[1] + c[3] * 0.36f)
            }
        } else {
            GLES20.glViewport(0, 0, DEPTH_W, DEPTH_H)
            drawVideo(0f, 0f, c[2], c[3], c[0], c[1])
        }
        depthBuf.position(0)
        GLES20.glReadPixels(0, 0, DEPTH_W, DEPTH_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, depthBuf)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        val d = StereoDepth.farDisparity(depthBuf, DEPTH_W, DEPTH_H)
        if (d.isNaN()) { onDepth(Float.NaN); return }
        if (isHalfSphere(m)) {
            // 量的範圍是單眼的中間一半寬 → 換成整個單眼寬度的比例;最多修正約 ±5 度
            onDepth((d * 0.5f).coerceIn(-0.03f, 0.03f))
            return
        }
        // 視差(佔單眼影片寬度)→ 螢幕上的像素 → 左右間距(佔單眼寬度,兩眼各移一半)
        val eyeW = viewW / 2f
        val imgW = fitRect(eyeW, viewH.toFloat())[2] * zoom
        onDepth((-d * imgW / (2f * eyeW)).coerceIn(-0.05f, 0.05f))
    }

    private fun drawCalibSphere(aspect: Float) {
        val p = sphereProg[1]
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(p.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, calibTex)
        GLES20.glUniform1i(p.uTex, 4)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform2f(p.uK, distortion, distortion2)
        GLES20.glUniformMatrix3fv(p.uHead, 1, false, head, 0)
        val tx = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
        GLES20.glUniform2f(p.uTan, tx, tx / aspect)
        // 兩眼都用左半(同一張圖),上下翻過來
        GLES20.glUniform4f(p.uSrc, 0.5f, -1f, 0f, 1f)
        GLES20.glUniform1f(p.uLon, (1.0 / Math.PI).toFloat())
        GLES20.glUniform1f(p.uYaw, 0f)
        GLES20.glUniform1f(p.uFish, 0f)
        GLES20.glUniform1f(p.uEnh, 0f)
        GLES20.glUniform1f(p.uClar, 0f)
        bindPseudo(p, 0f, sbMapTex)
        bindQuad(p.aPos, p.aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawCalib(eye: Int) {
        val p = flatProg[1]   // 一般 2D 材質版本
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(p.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, calibTex)
        GLES20.glUniform1i(p.uTex, 4)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform2f(p.uK, distortion, distortion2)
        GLES20.glUniform1f(p.uTilt, 0f)
        // 點陣圖第一列在材質 y = 0(畫面下方),上下翻過來;左眼取左半、右眼取右半
        GLES20.glUniform4f(p.uSrc, 0.5f, -1f, if (eye == 0) 0f else 0.5f, 1f)
        bindQuad(p.aPos, p.aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawOverlay() {
        val panel = showPanel
        val cursor = showCursor
        val hud = showHud
        if (!panel && !cursor && !hud) return
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)  // 點陣圖是預乘 alpha
        GLES20.glUseProgram(overlay)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, panelTex)
        GLES20.glUniform1i(oPanel, 1)
        GLES20.glUniform2f(oK, distortion, distortion2)
        // 著色器座標 y 向上
        GLES20.glUniform4f(oRect, VrMenu.X0, 1f - VrMenu.Y1, VrMenu.X1, 1f - VrMenu.Y0)
        GLES20.glUniform1f(oShowPanel, if (panel) 1f else 0f)
        GLES20.glUniform2f(oCursor, cursorX, 1f - cursorY)
        GLES20.glUniform1f(oShowCursor, if (cursor) 1f else 0f)
        GLES20.glUniform1f(oAspect, pageW.toFloat() / pageH)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex)
        GLES20.glUniform1i(oHud, 2)
        // 倒數數字:正中央的正方形
        val hh = HUD_H * hudScale
        val hw = hh * pageH / pageW / 2f
        val cyHud = 0.5f - hudDown   // 著色器座標 y 向上
        GLES20.glUniform4f(oHudRect, 0.5f - hw, cyHud - hh / 2f, 0.5f + hw, cyHud + hh / 2f)
        GLES20.glUniform1f(oShowHud, if (hud) 1f else 0f)
        bindQuad(oPos, oUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    private fun buildProgram(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) Log.e("VrRenderer", GLES20.glGetShaderInfoLog(s))
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        return p
    }
}
