package com.example.gazev2.usage

import android.content.Context; import android.graphics.*; import android.util.AttributeSet; import android.view.View

/** gaze overlay：绿色大圆点（测试页用，无锚点） */
class GazeOverlayView @JvmOverloads constructor(c: Context, a: AttributeSet?=null, d: Int=0) : View(c,a,d) {
    private val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xFF00FF00.toInt(); style=Paint.Style.FILL }
    private var gx=0f; private var gy=0f; private var hasGaze=false

    fun setGaze(x: Float, y: Float) {
        gx = x.coerceIn(24f, width - 24f)
        gy = y.coerceIn(24f, height - 24f)
        hasGaze = x.isFinite() && y.isFinite()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (hasGaze) c.drawCircle(gx, gy, 24f, gp)
    }
}
