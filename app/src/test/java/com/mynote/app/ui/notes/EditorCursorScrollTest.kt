package com.mynote.app.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorCursorScrollTest {

    @Test
    fun cursorBelowViewportScrollsDownLeavingMargin() {
        // 视口 1000，光标下边缘 900，底部留 100 => 目标 0？900 未超过 900，不滚
        assertNull(cursorRevealTarget(880f, 900f, 1000f, 0, 2000, 100f))
        // 光标下边缘 950，超过 900 => 目标 50
        assertEquals(50, cursorRevealTarget(930f, 950f, 1000f, 0, 2000, 100f))
    }

    @Test
    fun cursorAboveViewportScrollsUp() {
        assertEquals(250, cursorRevealTarget(350f, 370f, 1000f, 500, 2000, 100f))
    }

    @Test
    fun targetIsClampedToScrollRange() {
        assertEquals(2000, cursorRevealTarget(2900f, 2950f, 1000f, 0, 2000, 100f))
        assertEquals(0, cursorRevealTarget(5f, 25f, 1000f, 500, 2000, 100f))
    }

    @Test
    fun noScrollWhenViewportUnavailableOrAlreadyVisible() {
        assertNull(cursorRevealTarget(100f, 120f, 0f, 0, 100, 20f))
        assertNull(cursorRevealTarget(100f, 120f, 1000f, 0, 0, 20f))
        assertNull(cursorRevealTarget(300f, 320f, 1000f, 0, 2000, 20f))
    }

    @Test
    fun marginIsCappedForVeryShortViewport() {
        // 视口 80，margin 100 被压到 20；光标下边缘 65 时目标 5
        assertEquals(5, cursorRevealTarget(50f, 65f, 80f, 0, 200, 100f))
    }
}
