package com.cck.vrweb

/**
 * 藍牙遙控器:分辨「按一下」和「按住」(大顆、小顆送不同按鍵時用)。純計算,時間由外面給。
 *
 * 遙控器有兩種:
 * - 連點型:按一下立刻送出按下 + 放開,按住時隔一小段時間後開始一直連點
 * - 按住型:按下、放開照實送(按住時系統會重複送「按下」)
 * 第一次按住時學起來(learned),之後每一下只等到剛好分得出來就動作,按住就不會先多做一次「按一下」。
 * 還沒學到、或連點開始得太慢(> SLOW_MS)時:按下立刻動作,之後發現是按住就用 undo 還原,
 * 而且等的這段時間內第二個訊號不會再做一次。
 */
class RemoteKeys(private val host: Host) {
    interface Host {
        /** 按一下(at = 按下的時間) */
        fun tap(key: Int, at: Long)
        /** 剛才先做的那一下其實是按住:還原 */
        fun undo(key: Int)
        /** 按住:第一次 first = true,之後每個連點訊號一次 */
        fun hold(key: Int, first: Boolean)
        /** 可以按下去就先做(false = 要等到確定不是按住) */
        fun canEarly(key: Int): Boolean
        /** 會很快地一下一下按(面板、網頁):等待時間縮短,免得連按變慢 */
        fun quickTaps(): Boolean
        /** delay 毫秒後呼叫 onTimer(取代前一個;小於 0 = 取消) */
        fun timer(delay: Long)
        fun learned(value: Int)
    }

    companion object {
        const val UNKNOWN = 0
        const val REAL_HOLD = -1        // 按住型
        const val SLOW_MS = 250         // 連點開始得比這慢:不等,先做
        const val MARGIN_MS = 60L       // 學到的間隔再多等一點
        const val WINDOW_MS = 700L      // 第一下之後,多久內的第二個訊號可能是按住
        const val QUICK_MS = 300L       // 同上,面板 / 網頁中
        const val REPEAT_MS = 350L      // 第二下之後,多久內有第三下 = 按住
        const val PRESS_MS = 400L       // 按住型:按多久算按住
        const val HOLD_GAP_MS = 600L    // 按住中:多久沒有新訊號 = 放開
    }

    /** 0 = 還不知道、-1 = 按住型、> 0 = 連點型,第一下到第二個訊號的毫秒數 */
    var learned = UNKNOWN

    private var key = 0
    private var count = 0          // 這一串已經收到幾下(0 = 沒有)
    private var done = 0           // 其中已經動作的
    private var firstAt = 0L
    private var lastAt = 0L
    private var holding = false
    private var waitUp = false     // 按住型:等放開
    private var window = 0L

    fun down(k: Int, repeat: Boolean, now: Long) {
        if (holding && k == key && now - lastAt < HOLD_GAP_MS) {
            lastAt = now
            host.hold(k, false)
            return
        }
        if (repeat) {              // 系統的重複按下:真的一直按著
            if (learned != REAL_HOLD) learn(REAL_HOLD)
            if (k != key || (count == 0 && done == 0)) { key = k; done = 0 }
            startHold(now)
            return
        }
        holding = false
        if (count > 0 && k == key && !waitUp) {
            count++
            if (count == 2) {
                lastAt = now
                host.timer(REPEAT_MS)
            } else {
                val gap = (lastAt - firstAt).toInt().coerceAtLeast(1)
                learn(if (learned > gap) (learned + gap) / 2 else gap)
                startHold(now)
            }
            return
        }
        finish()                   // 換另一顆:前面的先做完
        key = k; count = 1; done = 0; firstAt = now; lastAt = now
        window = if (host.quickTaps()) QUICK_MS else WINDOW_MS
        val early = host.canEarly(k)
        when {
            learned == REAL_HOLD -> { waitUp = true; host.timer(PRESS_MS) }
            learned in 1..SLOW_MS -> host.timer(learned + MARGIN_MS)
            early -> { act(); host.timer(window) }
            learned > 0 -> host.timer(maxOf(QUICK_MS, learned + MARGIN_MS))
            else -> host.timer(window)
        }
    }

    fun up(k: Int) {
        if (learned != REAL_HOLD || k != key) return
        holding = false
        if (waitUp) finish()
    }

    fun onTimer(now: Long) {
        when {
            count == 0 -> {}
            waitUp -> startHold(now)
            count == 1 && done == 0 -> {
                act()
                // 這次連點可能來得比較晚:再留意一下
                if (host.canEarly(key) && window > now - firstAt) host.timer(window - (now - firstAt)) else reset()
            }
            else -> finish()
        }
    }

    private fun act() { done++; host.tap(key, firstAt) }

    private fun startHold(now: Long) {
        val undo = done > 0
        reset()
        done = 0
        holding = true
        lastAt = now
        if (undo) host.undo(key)
        host.hold(key, true)
    }

    /** 不是按住:還沒做的「按一下」補做 */
    private fun finish() {
        val n = count - done
        reset()
        repeat(n) { host.tap(key, lastAt) }
    }

    private fun reset() { count = 0; waitUp = false; host.timer(-1) }   // done 留著:按住型的重複訊號可能晚到

    private fun learn(v: Int) { if (v != learned) { learned = v; host.learned(v) } }
}
