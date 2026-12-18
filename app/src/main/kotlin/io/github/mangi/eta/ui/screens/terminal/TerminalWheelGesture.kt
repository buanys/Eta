package io.github.mangi.eta.ui.screens.terminal

/**
 * 备用屏幕里的拖动到滚轮换算：拖动是连续像素，滚轮是离散事件。
 * 手指向下拖（deltaY 为正）翻看更早内容，对应滚轮向上；向上拖对应滚轮向下。
 * 不足一档的余量保留到后续拖动，抬手时由调用方 [reset]。
 */
internal class TerminalWheelGesture(private val step: Float) {
    private var accumulated = 0f

    fun reset() {
        accumulated = 0f
    }

    /** 返回本次拖动应发出的滚轮方向；true 为滚轮向上（看更早的内容）。 */
    fun onDrag(deltaY: Float): List<Boolean> {
        if (step <= 0f || deltaY == 0f) return emptyList()
        accumulated += deltaY
        val events = ArrayList<Boolean>()
        while (accumulated >= step) {
            accumulated -= step
            events += true
        }
        while (accumulated <= -step) {
            accumulated += step
            events += false
        }
        return events
    }
}
