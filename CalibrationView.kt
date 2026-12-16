package com.friends.chessassistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

class CalibrationView(
    ctx: Context,
    initial: RectF,
    private val onSave: (RectF) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(ctx) {

    private val rect = RectF(initial)
    private val d = ctx.resources.displayMetrics.density
    private val handleR = 14 * d

    private val dim = Paint().apply { color = 0x33000000 }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFEB3B.toInt(); style = Paint.Style.STROKE; strokeWidth = 2 * d
    }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFEB3B.toInt(); strokeWidth = 1 * d
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF5722.toInt() }

    private var mode = 0
    private var lx = 0f
    private var ly = 0f

    init {
        setWillNotDraw(false)
        layoutDirection = View.LAYOUT_DIRECTION_RTL

        val title = TextView(ctx).apply {
            text = "افتحي الموقع والقطع في وضع البداية، وظبّطي الإطار الأصفر على حواف الرقعة بالظبط.\nاسحبي النقطة الحمرا فوق-شمال والنقطة الحمرا تحت-يمين."
            setTextColor(Color.WHITE)
            setBackgroundColor(0xCC000000.toInt())
            setPadding((12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            textSize = 14f
            gravity = Gravity.CENTER
        }
        addView(title, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC000000.toInt())
            setPadding(0, (8 * d).toInt(), 0, (24 * d).toInt())
        }
        row.addView(Button(ctx).apply {
            text = "حفظ ✔"
            setOnClickListener { onSave(RectF(rect)) }
        })
        row.addView(Button(ctx).apply {
            text = "إلغاء"
            setOnClickListener { onCancel() }
        })
        addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        c.drawRect(rect, stroke)
        for (k in 1..7) {
            val x = rect.left + rect.width() * k / 8f
            val y = rect.top + rect.height() * k / 8f
            c.drawLine(x, rect.top, x, rect.bottom, grid)
            c.drawLine(rect.left, y, rect.right, y, grid)
        }
        c.drawCircle(rect.left, rect.top, handleR, handle)
        c.drawCircle(rect.right, rect.bottom, handleR, handle)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lx = e.x; ly = e.y
                val dTL = hypot(e.x - rect.left, e.y - rect.top)
                val dBR = hypot(e.x - rect.right, e.y - rect.bottom)
                mode = when {
                    dTL <= dBR && dTL < handleR * 4 -> 1
                    dBR < dTL && dBR < handleR * 4 -> 2
                    rect.contains(e.x, e.y) -> 3
                    else -> 0
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lx
                val dy = e.y - ly
                lx = e.x; ly = e.y
                when (mode) {
                    1 -> { rect.left += dx; rect.top += dy }
                    2 -> { rect.right += dx; rect.bottom += dy }
                    3 -> rect.offset(dx, dy)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
        }
        return true
    }
}
