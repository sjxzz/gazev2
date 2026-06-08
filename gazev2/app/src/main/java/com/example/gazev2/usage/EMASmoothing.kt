package com.example.gazev2.usage

/** EMA 低通平滑：alpha=0.3 压瞬移，enabled 可关（阶段2分析用） */
class EMASmoothing(var alpha: Float = 0.3f) {
    var enabled = true  // 1.C 验收确认: EMA α=0.3 有效减少抖动
    private var lx = Float.NaN; private var ly = Float.NaN

    fun smooth(x: Float, y: Float): Pair<Float, Float> {
        if (!enabled) return x to y
        if (lx.isNaN()) { lx = x; ly = y }
        else { lx = alpha * x + (1 - alpha) * lx; ly = alpha * y + (1 - alpha) * ly }
        return lx to ly
    }

    fun reset() { lx = Float.NaN; ly = Float.NaN }
}
