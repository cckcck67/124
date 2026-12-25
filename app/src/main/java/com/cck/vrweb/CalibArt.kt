package com.cck.vrweb

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * VR 檢測的畫面:點陣圖左半 = 左眼、右半 = 右眼(各 1024×1024,貼到單眼畫面上)。
 * aspect = 單眼畫面的寬 / 高,畫的時候先把橫向壓回去,圓才會是圓的。
 */
object CalibArt {
    const val STEP_INTRO = 0    // 手機放正(畫面正中間的白線對準盒子中間)
    const val STEP_SYM = 1      // 左右間距確認:只給左眼看格子,左右對稱 = 畫面中心對準鏡片中心
    const val STEP_PICK = 2     // 左右間距比較:兩眼看同一張格子圖,幾個間距輪流顯示,選看起來最舒服的
    const val STEP_LENS = 3
    const val STEP_EDGE = 4     // 鏡片校正(邊緣):和 STEP_LENS 同一張格子圖
    const val STEP_GAP = 5
    const val STEP_FRAME = 6
    const val STEP_DONE = 7
    const val STEP_FOV = 99     // VR視野(一排一樣大的圓):看不出差別,目前不在流程裡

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
            // VR視野那一步是 180 度的球面圖(經緯度),不用壓
            val a = if (step == STEP_FOV) 1f else aspect.coerceAtLeast(0.2f)
            c.scale(1f / a, 1f, C, C)
            // 壓回去之後,看得到的橫向範圍
            val halfW = C * a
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
            STEP_SYM -> {
                // 只給左眼:整面格子 + 中間十字。畫面中心對準鏡片中心時,左右兩邊的格子一樣大、彎得一樣
                if (eye == 0) {
                    line.color = Hud.TEXT
                    line.strokeWidth = 3f
                    var x = C
                    while (x < C + halfW + 64f) { c.drawLine(x, 0f, x, HALF.toFloat(), line); c.drawLine(2 * C - x, 0f, 2 * C - x, HALF.toFloat(), line); x += 85f }
                    var y = C
                    while (y < HALF + 64f) { c.drawLine(C - halfW, y, C + halfW, y, line); c.drawLine(C - halfW, 2 * C - y, C + halfW, 2 * C - y, line); y += 85f }
                    line.color = 0xFFFF4040.toInt()
                    line.strokeWidth = 8f
                    c.drawLine(C, C - 120f, C, C + 120f, line)
                    c.drawLine(C - 120f, C, C + 120f, C, line)
                }
            }
            STEP_FOV -> {
                // 180 度球面圖:水平線上每 20 度一個圓,每個圓實際上一樣大(半徑 6 度)
                val px = HALF / 180f   // 每度幾個像素
                line.color = Hud.LINE
                line.strokeWidth = 3f
                c.drawLine(0f, C, HALF.toFloat(), C, line)
                fill.color = 0xFFFF4040.toInt()
                for (lon in -80..80 step 20) c.drawCircle(C + lon * px, C, 6f * px, fill)
            }
            STEP_LENS, STEP_EDGE, STEP_PICK -> {
                // 整面格子線:鏡片校正對了,線都是直的(比較間距那步兩眼都看這張,位置一樣 = 在很遠的地方)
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
        if (step == STEP_PICK) {
            // 比較間距:正中間大大的號碼(現在顯示的是哪一個),說明放下面
            text.textSize = 54f; text.color = Hud.BRIGHT
            textBox(c, lines[0], 170f)
            if (value.isNotEmpty()) { text.textSize = 220f; text.color = Hud.GREEN; textBox(c, value, C + 80f) }
            text.textSize = 44f; text.color = Hud.TEXT
            var py = 760f
            for (s in lines.drop(1)) { textBox(c, s, py); py += 62f }
            return
        }
        if (step == STEP_FOV) {
            // 球面圖:文字放在水平線附近(上下太遠會被拉寬)
            text.textSize = 40f; text.color = Hud.BRIGHT
            textBox(c, lines[0], 330f)
            if (value.isNotEmpty()) { text.color = Hud.GREEN; textBox(c, value, 390f) }
            text.textSize = 34f; text.color = Hud.TEXT
            var fy = 610f
            for (s in lines.drop(1)) { textBox(c, s, fy); fy += 48f }
            return
        }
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
