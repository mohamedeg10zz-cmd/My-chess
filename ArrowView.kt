package com.friends.chessassistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class ArrowView(ctx: Context) : View(ctx) {
    private var x1 = 0f
    private var y1 = 0f
    private var x2 = 0f
    private var y2 = 0f
    private var cell = 0f
    private var has = false

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB300C853.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x6600C853
        style = Paint.Style.FILL
    }

    fun setArrow(ax: Float, ay: Float, bx: Float, by: Float, cellSize: Float) {
        x1 = ax; y1 = ay; x2 = bx; y2 = by; cell = cellSize
        has = true
        invalidate()
    }

    fun clear() {
        has = false
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (!has) return
        val h = cell / 2f
        c.drawRect(x1 - h, y1 - h, x1 + h, y1 + h, fill)
        c.drawRect(x2 - h, y2 - h, x2 + h, y2 + h, fill)
        line.strokeWidth = cell * 0.14f
        val ang = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val head = cell * 0.38f
        // stop the shaft a bit before the tip so the head looks clean
        val sx = x2 - (head * 0.7f * cos(ang)).toFloat()
        val sy = y2 - (head * 0.7f * sin(ang)).toFloat()
        c.drawLine(x1, y1, sx, sy, line)
        val p = Path()
        p.moveTo(x2, y2)
        p.lineTo(
            x2 - (head * cos(ang - 0.45)).toFloat(),
            y2 - (head * sin(ang - 0.45)).toFloat()
        )
        p.lineTo(
            x2 - (head * cos(ang + 0.45)).toFloat(),
            y2 - (head * sin(ang + 0.45)).toFloat()
        )
        p.close()
        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE600C853.toInt(); style = Paint.Style.FILL }
        c.drawPath(p, headPaint)
    }
}
