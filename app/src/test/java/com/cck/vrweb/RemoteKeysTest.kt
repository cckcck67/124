package com.cck.vrweb

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteKeysTest {
    private val big = 24
    private val small = 66
    private val log = ArrayList<String>()
    private var now = 1000L
    private var due = -1L
    private var early = true
    private var quick = false
    private val k: RemoteKeys = RemoteKeys(object : RemoteKeys.Host {
        override fun tap(key: Int, at: Long) { log.add("tap$key") }
        override fun undo(key: Int) { log.add("undo$key") }
        override fun hold(key: Int, first: Boolean) { log.add(if (first) "HOLD$key" else "hold") }
        override fun canEarly(key: Int) = early
        override fun quickTaps() = quick
        override fun timer(delay: Long) { due = if (delay < 0) -1 else now + delay }
        override fun learned(value: Int) {}
    })

    private fun pass(ms: Long) {
        val end = now + ms
        while (due in 0..end) { now = maxOf(now, due); due = -1; k.onTimer(now) }
        now = end
    }
    private fun click(key: Int) { k.down(key, false, now); k.up(key) }
    private fun take(): String { pass(2000); val s = log.joinToString(" "); log.clear(); return s }
    /** 連點型按住:第一下後 gap 毫秒開始,每 step 毫秒一下 */
    private fun clickHold(key: Int, gap: Long, step: Long = 100, n: Int = 5) { click(key); pass(gap); repeat(n) { click(key); pass(step) } }

    @Test fun tapIsImmediateBeforeLearning() {
        click(big); assertEquals("tap24", log.joinToString(" ")); assertEquals("tap24", take())
        click(small); assertEquals("tap66", take())
    }

    @Test fun fastRepeaterHoldHasNoExtraTapOnceLearned() {
        clickHold(small, 110); assertEquals("tap66 undo66 HOLD66 hold hold hold", take())
        clickHold(small, 120); assertEquals("HOLD66 hold hold hold", take())
        clickHold(big, 105); assertEquals("HOLD24 hold hold hold", take())
        click(big); pass(180); assertEquals("tap24", take())
    }

    @Test fun slowRepeaterActsOnlyOnce() {
        repeat(3) {
            clickHold(big, 500); assertEquals("tap24 undo24 HOLD24 hold hold hold", take())
            click(big); assertEquals("tap24", log.joinToString(" ")); take()
        }
    }

    @Test fun realHoldLearnedFromKeyRepeat() {
        fun press(key: Int) { k.down(key, false, now); pass(500); repeat(4) { k.down(key, true, now); pass(50) }; k.up(key) }
        press(big); assertEquals("tap24 undo24 HOLD24 hold hold hold", take())
        press(big); assertEquals("HOLD24 hold hold hold hold", take())
        press(small); assertEquals("HOLD66 hold hold hold hold", take())
        k.down(small, false, now); pass(80); assertEquals(0, log.size); k.up(small)
        assertEquals("tap66", log.joinToString(" ")); assertEquals("tap66", take())
    }

    @Test fun realHoldInPanelWhereTapWaits() {
        early = false; quick = true
        k.down(small, false, now); pass(500); k.down(small, true, now); k.up(small)
        assertEquals("tap66 undo66 HOLD66", take())
        k.down(small, false, now); pass(500); k.down(small, true, now); k.up(small)
        assertEquals("HOLD66 hold", take())
    }

    @Test fun twoTapsAndSwitchingKeys() {
        click(big); pass(250); click(big); assertEquals("tap24 tap24", take())
        click(big); pass(100); click(small); assertEquals("tap24 tap66", take())
        quick = true
        repeat(3) { click(big); pass(400) }; assertEquals("tap24 tap24 tap24", take())
    }

    @Test fun lateRepeatAfterLearningStillHolds() {
        clickHold(big, 100); take()
        clickHold(big, 230); assertEquals("tap24 undo24 HOLD24 hold hold hold", take())
        clickHold(big, 230); assertEquals("HOLD24 hold hold hold", take())
    }
}
