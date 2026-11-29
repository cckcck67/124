package com.cck.vrweb

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * VR 檢測的畫面:點陣圖左半 = 左眼、右半 = 右眼(各 1024×1024,貼到單眼畫面上)。
 * aspect = 單眼畫面的寬 / 高,畫的時候先把橫向壓回去,圓才會是圓的。
 */
object CalibArt {
    const val STEP_INTRO = 0
    const val STEP_IPD = 1
    const val STEP_LENS = 2
    const val STEP_GAP = 3
    const val STEP_FRAME = 4
    const val STEP_DONE = 5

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
            STEP_IPD -> {
                // 十字 + 同心圓:兩眼一樣,對得準時只看到一個清楚的十字
                line.color = Hud.LINE
                line.strokeWidth = 4f
                for (r in floatArrayOf(70f, 140f, 210f)) c.drawCircle(C, C, r, line)
                line.color = Hud.TEXT
                line.strokeWidth = 6f
                c.drawLine(C - 230f, C, C + 230f, C, line)
                c.drawLine(C, C - 230f, C, C + 230f, line)
                fill.color = 0xFFFF4040.toInt()
                c.drawCircle(C, C, 9f, fill)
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
        val center = step == STEP_INTRO || step == STEP_DONE
        // 標題
        text.textSize = 64f
        text.color = Hud.BRIGHT
        var y = if (center) 300f else 160f
        textBox(c, lines[0], y)
        // 說明
        text.textSize = 46f
        text.color = Hud.TEXT
        y = if (center) 420f else 820f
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
