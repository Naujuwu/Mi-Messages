package com.mio.mensajes

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView

// Lista del chat: al tirar de derecha a izquierda aparece la hora de cada mensaje
class TimeScroll(context: Context, private val color: Int) : ScrollView(context) {
    var times: () -> List<Pair<View, Long>> = { emptyList() }
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val format = android.text.format.DateFormat.getTimeFormat(context)
    private val area = Rect()
    private var x0 = 0f
    private var y0 = 0f
    private var allowed = false
    private var timing = false
    private var pull = 0f
    var indicator = false
    private var moved = 0L

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (indicator) { moved = android.os.SystemClock.uptimeMillis(); invalidate() }
    }

    // Pequeña píldora a la derecha que aparece al deslizar y luego se desvanece
    private fun drawIndicator(c: Canvas) {
        if (!indicator || moved == 0L) return
        val content = getChildAt(0) ?: return
        val range = content.height + paddingTop + paddingBottom - height
        if (range <= 0) return
        val idle = android.os.SystemClock.uptimeMillis() - moved
        val alpha = (1f - (idle - 700) / 300f).coerceIn(0f, 1f)
        if (alpha <= 0f) return
        val top = maxOf(paddingTop.toFloat(), 100 * d)
        val bottom = height - maxOf(paddingBottom.toFloat(), 80 * d)
        val size = 36 * d
        if (bottom - top <= size) return
        val y = scrollY + top + (bottom - top - size) * (scrollY.toFloat() / range).coerceIn(0f, 1f)
        paint.color = android.graphics.Color.argb((170 * alpha).toInt(), 142, 142, 147)
        c.drawRoundRect(width - 6 * d, y, width - 3 * d, y + size, 1.5f * d, 1.5f * d, paint)
        if (idle < 700) postInvalidateDelayed(700 - idle) else postInvalidateOnAnimation()
    }

    // Las fotos apiladas y las tiras horizontales conservan su propio gesto
    private fun sideways(view: View, x: Int, y: Int): Boolean {
        if (view is PhotoStack || view is HorizontalScrollView) return true
        if (view !is ViewGroup) return false
        val px = x + view.scrollX
        val py = y + view.scrollY
        return (0 until view.childCount).map { view.getChildAt(it) }.any {
            px >= it.left && px < it.right && py >= it.top && py < it.bottom && sideways(it, px - it.left, py - it.top)
        }
    }

    private fun starts(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            x0 = e.rawX; y0 = e.rawY; timing = false
            allowed = !sideways(this, e.x.toInt(), e.y.toInt())
        }
        if (e.actionMasked != MotionEvent.ACTION_MOVE || !allowed) return false
        val dx = x0 - e.rawX
        if (dx <= slop || dx <= 2 * Math.abs(e.rawY - y0)) return false
        timing = true
        parent.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (starts(e)) return true
        return super.onInterceptTouchEvent(e)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!timing && starts(e)) {
            val cancel = MotionEvent.obtain(e)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(cancel); cancel.recycle()
        }
        if (!timing) return super.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_MOVE) show((x0 - e.rawX - slop).coerceIn(0f, 76 * d))
        else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            timing = false
            ValueAnimator.ofFloat(pull, 0f).apply {
                duration = 260
                addUpdateListener { show(it.animatedValue as Float) }
                start()
            }
        }
        return true
    }

    // Solo se corren los mensajes alineados a la derecha (los míos)
    private fun shift(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            val side = (child.layoutParams as? LinearLayout.LayoutParams)?.gravity ?: -1
            if (side != -1 && side and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK == Gravity.END) child.translationX = -pull
            else if (child is ViewGroup && child.width >= group.width - group.paddingLeft - group.paddingRight) shift(child)
        }
    }

    private fun show(value: Float) {
        pull = value
        (getChildAt(0) as? ViewGroup)?.let { shift(it) }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        drawIndicator(canvas)
        if (pull <= 0f) return
        paint.color = color
        paint.textSize = 12 * d
        paint.alpha = (255 * minOf(1f, pull / (60 * d))).toInt()
        times().forEach { (view, date) ->
            if (!view.isAttachedToWindow) return@forEach
            var up = view.parent
            while (up != null && up !== this) up = up.parent
            if (up == null) return@forEach
            area.set(0, 0, view.width, view.height)
            offsetDescendantRectToMyCoords(view, area)
            canvas.drawText(format.format(java.util.Date(date)), width + 8 * d - pull,
                area.centerY() + scrollY + 4 * d, paint)
        }
    }
}
