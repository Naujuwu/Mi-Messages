package com.mio.mensajes

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView

// Fotos enviadas juntas: tarjetas apiladas que se pasan deslizando
class PhotoStack(context: Context, private val uris: List<String>, private val mine: Boolean, private val empty: Int,
    private val open: (Int) -> Unit, private val hold: (Int) -> Unit, fraction: Float = 0.58f) : View(context) {
    private val d = resources.displayMetrics.density
    private val cardW = resources.displayMetrics.widthPixels * fraction
    private val cardH = cardW * 1.33f
    private val bitmaps = arrayOfNulls<Bitmap>(uris.size)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val timer = Handler(Looper.getMainLooper())
    private var current = 0
    private var shift = 0f
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var held = false
    private val longPress = Runnable { held = true; performHapticFeedback(0); hold(current) }

    init {
        uris.forEachIndexed { i, uri ->
            showPicture(ImageView(context), uri) { bitmaps[i] = it; invalidate() }
        }
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension((cardW + 92 * d).toInt(), (cardH + 28 * d).toInt())

    override fun onDraw(c: Canvas) {
        val n = uris.size
        val side = if (mine) -1f else 1f
        val cx = if (mine) width - cardW / 2 - 4 * d else cardW / 2 + 4 * d
        val cy = height / 2f
        if (n > 2) card(c, (current + 2) % n, cx - side * 16 * d, cy, 0.93f, -side * 4f)
        if (n > 1) card(c, (current + 1) % n, cx + side * 72 * d, cy + 4 * d, 0.86f, side * 8f)
        card(c, current, cx + shift, cy, 1f, shift / cardW * 12f)
    }

    private fun card(c: Canvas, i: Int, x: Float, y: Float, scale: Float, turn: Float) {
        val box = RectF(x - cardW / 2, y - cardH / 2, x + cardW / 2, y + cardH / 2)
        c.save()
        c.rotate(turn, x, y)
        c.scale(scale, scale, x, y)
        val bitmap = bitmaps[i]
        paint.color = if (bitmap == null) empty else Color.BLACK
        paint.shader = bitmap?.let {
            val k = maxOf(cardW / it.width, cardH / it.height)
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(k, k); postTranslate(x - it.width * k / 2, y - it.height * k / 2)
                })
            }
        }
        c.drawRoundRect(box, 24 * d, 24 * d, paint)
        paint.shader = null
        if (uris[i].endsWith("#video")) {
            paint.color = Color.argb(150, 0, 0, 0)
            c.drawCircle(x, y, 26 * d, paint)
            paint.color = Color.WHITE
            c.drawPath(Path().apply {
                moveTo(x - 8 * d, y - 12 * d); lineTo(x + 13 * d, y); lineTo(x - 8 * d, y + 12 * d); close()
            }, paint)
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.rawX; startY = e.rawY; dragging = false; held = false
                timer.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - startX
                val dy = e.rawY - startY
                if (!dragging && !held && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true; timer.removeCallbacks(longPress)
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { shift = dx; invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                timer.removeCallbacks(longPress)
                if (dragging) {
                    if (Math.abs(shift) > cardW * 0.22f) {
                        current = (current + if (shift < 0) 1 else uris.size - 1) % uris.size
                        shift = -shift * 0.4f
                    }
                    settle()
                } else if (!held) open(current)
            }
            MotionEvent.ACTION_CANCEL -> { timer.removeCallbacks(longPress); settle() }
        }
        return true
    }

    private fun settle() {
        android.animation.ValueAnimator.ofFloat(shift, 0f).apply {
            duration = 220
            addUpdateListener { shift = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { timer.removeCallbacks(longPress); super.onDetachedFromWindow() }
}
