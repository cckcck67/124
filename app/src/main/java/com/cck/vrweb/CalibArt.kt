package com.cck.vrweb

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * VR 檢測的畫面:點陣圖左半 = 左眼、右半 = 右眼(各 1024×1024,貼到單眼畫面上)。
 * aspect = 單眼畫面的寬 / 高,畫的時候先把橫向壓回去,圓才會是圓的。
 */
object CalibArt {
    const val STEP_INTRO = 0    // 基準一:手機放正(畫面正中間的白線對準盒子中間)
    const val STEP_COARSE = 1   // 基準二:左右間距粗調(兩個大框合成一個)
    const val STEP_IPD = 2      // 左右間距細調(上下兩條線對成一直線)
    const val STEP_LENS = 3
    const val STEP_GAP = 4
    const val STEP_FRAME = 5
    const val STEP_DONE = 6

    const val HALF = 1024
    private const val C = HALF / 2f

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    /**
     * 畫一個步驟。lines = 文字(第一行是標題),value = 目前數值(空字串不畫)
     */
    fun draw(b: Bitmap, step: Int, lines: List<String>, value: String, aspect: Float) {
        b.eraseColor(0xFF000000.toInt())
        val c = Canvas(b)
        for (eye in 0..1) {
            c.save()
            c.translate(eye * HALF.toFloat(), 0f)
            c.clipRect(0f, 0f, HALF.toFloat(), HALF.toFloat())
            c.scale(1f / aspect.coerceAtLeast(0.2f), 1f, C, C)
            // 壓回去之後,看得到的橫向範圍
            val halfW = C * aspect
            drawEye(c, step, eye, halfW)
            drawText(c, step, lines, value)
            c.restore()
        }
    }

    private fun drawEye(c: Canvas, step: Int, eye: Int, halfW: Float) {
        when (step) {
            STEP_INTRO -> {
                // 兩眼各自一個大字,確認左眼只看到「左」、右眼只看到「右」
                text.textSize = 300f
                text.color = if (eye == 0) 0xFF4F9BFF.toInt() else 0xFFFFA04F.toInt()
                c.drawText(if (eye == 0) "左" else "右", C, 760f, text)
            }
            STEP_COARSE -> {
                // 粗調:又大又粗的框,差很多時也看得出是兩個框
                line.color = Hud.TEXT
                line.strokeWidth = 26f
                c.drawRect(C - 230f, C - 230f, C + 230f, C + 230f, line)
                fill.color = 0xFFFF4040.toInt()
                c.drawCircle(C, C, 40f, fill)
            }
            STEP_IPD -> {
                // 細調:同心圓和橫線兩眼都有(幫眼睛對在一起);
                // 上面的黃線只給左眼、下面的只給右眼:間距對了,上下兩條線會對成一直線
                line.color = Hud.LINE
                line.strokeWidth = 4f
                for (r in floatArrayOf(70f, 140f, 210f)) c.drawCircle(C, C, r, line)
                line.color = Hud.TEXT
                line.strokeWidth = 6f
                c.drawLine(C - 230f, C, C + 230f, C, line)
                line.color = 0xFFFFE040.toInt()
                line.strokeWidth = 10f
                if (eye == 0) c.drawLine(C, C - 200f, C, C - 20f, line)
                else c.drawLine(C, C + 20f, C, C + 200f, line)
            }
            STEP_LENS -> {
                // 整面格子線:鏡片校正對了,線都是直的
                line.color = Hud.TEXT
                line.strokeWidth = 3f
                var x = C
                while (x < C + halfW + 64f) { c.drawLine(x, 0f, x, HALF.toFloat(), line); c.drawLine(2 * C - x, 0f, 2 * C - x, HALF.toFloat(), line); x += 85f }
                var y = C
                while (y < HALF + 64f) { c.drawLine(C - halfW, y, C + halfW, y, line); c.drawLine(C - halfW, 2 * C - y, C + halfW, 2 * C - y, line); y += 85f }
            }
            STEP_GAP -> {
                // 左眼藍、右眼橘:鼻子旁邊看到另一個顏色 = 另一眼的畫面漏過來
                fill.color = if (eye == 0) 0xFF0F3E8C.toInt() else 0xFF8C4A0F.toInt()
                c.drawRect(C - halfW, 0f, C + halfW, HALF.toFloat(), fill)
                line.color = if (eye == 0) 0xFF4F9BFF.toInt() else 0xFFFFA04F.toInt()
                line.strokeWidth = 3f
                var x = C - halfW
                while (x < C + halfW) { c.drawLine(x, 0f, x, HALF.toFloat(), line); x += 85f }
            }
            STEP_FRAME -> {
                // 畫面外框和四個角:四個角剛好都看得到 = 最大的畫面大小
                fill.color = 0xFF0A1C33.toInt()
                c.drawRect(C - halfW, 0f, C + halfW, HALF.toFloat(), fill)
                line.color = Hud.LINE
                line.strokeWidth = 10f
                c.drawRect(C - halfW + 5f, 5f, C + halfW - 5f, HALF - 5f, line)
                line.color = 0xFFFF4040.toInt()
                line.strokeWidth = 22f
                val l = C - halfW + 11f; val r = C + halfW - 11f; val t = 11f; val bt = HALF - 11f; val k = 130f
                for ((x, dx) in listOf(l to k, r to -k)) for ((y, dy) in listOf(t to k, bt to -k)) {
                    c.drawLine(x, y, x + dx, y, line)
                    c.drawLine(x, y, x, y + dy, line)
                }
            }
        }
    }

    private fun drawText(c: Canvas, step: Int, lines: List<String>, value: String) {
        if (lines.isEmpty()) return
        val center = step == STEP_DONE
        val intro = step == STEP_INTRO
        // 標題
        text.textSize = 64f
        text.color = Hud.BRIGHT
        var y = if (center) 300f else if (intro) 130f else 160f
        textBox(c, lines[0], y)
        // 說明
        text.textSize = 46f
        text.color = Hud.TEXT
        // 一般步驟的說明放在下方,行數多就往上移
        y = if (center) 420f else if (intro) 215f else 830f - 64f * (lines.size - 3)
        for (s in lines.drop(1)) { textBox(c, s, y); y += 64f }
        if (value.isNotEmpty()) {
            text.textSize = 52f
            text.color = Hud.GREEN
            textBox(c, value, if (center) y + 20f else 240f)
        }
    }

    /** 文字底下墊一塊半透明黑底,在格子線或顏色上也看得清楚 */
    private fun textBox(c: Canvas, s: String, y: Float) {
        val w = text.measureText(s) / 2f + 16f
        fill.color = 0xB0000000.toInt()
        c.drawRect(C - w, y - text.textSize, C + w, y + text.textSize * 0.3f, fill)
        c.drawText(s, C, y, text)
    }
}
