package io.github.mangi.eta.ui.screens.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalWheelGestureTest {

    @Test
    fun dragDownEmitsWheelUpAndDragUpEmitsWheelDown() {
        val gesture = TerminalWheelGesture(step = 20f)
        assertEquals(listOf(true), gesture.onDrag(20f))
        assertEquals(listOf(false), gesture.onDrag(-20f))
    }

    @Test
    fun subStepAccumulatesAcrossDragFramesAndKeepsRemainder() {
        val gesture = TerminalWheelGesture(step = 20f)
        assertEquals(emptyList<Boolean>(), gesture.onDrag(-9f))
        assertEquals(emptyList<Boolean>(), gesture.onDrag(-9f))
        assertEquals(listOf(false), gesture.onDrag(-2f))
        // 恰好用完一档后，余下的不足一档继续累计。
        assertEquals(emptyList<Boolean>(), gesture.onDrag(-5f))
        assertEquals(listOf(false), gesture.onDrag(-15f))
    }

    @Test
    fun resetDropsAccumulatedRemainder() {
        val gesture = TerminalWheelGesture(step = 20f)
        assertEquals(emptyList<Boolean>(), gesture.onDrag(12f))
        gesture.reset()
        assertEquals(emptyList<Boolean>(), gesture.onDrag(12f))
    }

    @Test
    fun nonPositiveStepOrZeroDeltaEmitsNothing() {
        assertTrue(TerminalWheelGesture(0f).onDrag(100f).isEmpty())
        assertTrue(TerminalWheelGesture(10f).onDrag(0f).isEmpty())
    }

    @Test
    fun largeDragEmitsMultipleWheelNotches() {
        val gesture = TerminalWheelGesture(step = 10f)
        assertEquals(listOf(false, false, false), gesture.onDrag(-35f))
        assertEquals(listOf(false), gesture.onDrag(-5f))
    }
}
