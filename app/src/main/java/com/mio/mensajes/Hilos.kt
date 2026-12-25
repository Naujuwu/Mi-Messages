package com.mio.mensajes

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.LinearLayout

// Las respuestas viajan en el SMS como ↪ “cita” y debajo el texto
private val ANSWER = Regex("^↪ “(.*?)”\n(.*)$", RegexOption.DOT_MATCHES_ALL)

fun answerParts(body: String): Pair<String, String>? =
    ANSWER.find(body)?.let { it.groupValues[1] to it.groupValues[2] }

fun plainBody(body: String) = answerParts(body)?.second ?: body

// Cita corta con la que se reconoce el mensaje original
fun quoteOf(body: String) = plainBody(body).lines().joinToString(" ").let { if (it.length > 60) it.take(60) + "…" else it }

// Une la cita (o el mensaje de arriba) con la respuesta por una línea a la izquierda
class ThreadBox(context: Context, color: Int) : LinearLayout(context) {
    var from: View? = null
    var to: View? = null
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND
    }

    init { orientation = VERTICAL; setWillNotDraw(false) }

    override fun onDraw(c: Canvas) {
        val end = to ?: return
        val x = 18 * d
        val top = from?.let { it.top + it.height / 2f } ?: 2 * d
        val bottom = end.top + end.height / 2f
        val r = minOf(14 * d, (bottom - top) / 2)
        if (r <= 0) return
        c.drawPath(Path().apply {
            moveTo(x + 14 * d, top); quadTo(x, top, x, top + r)
            lineTo(x, bottom - r); quadTo(x, bottom, x + 14 * d, bottom)
        }, paint)
    }
}

// Deslizar un mensaje hacia la derecha para responderlo, como en iMessage
class SwipeReply(context: Context, private val color: Int, private val reply: () -> Unit) : android.widget.FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var x0 = 0f
    private var y0 = 0f
    private var pull = 0f

    init { clipChildren = false; setWillNotDraw(false) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? android.view.ViewGroup)?.clipChildren = false
    }

    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY }
        if (e.actionMasked != android.view.MotionEvent.ACTION_MOVE) return false
        val dx = e.rawX - x0
        val drag = dx > slop && dx > 2 * Math.abs(e.rawY - y0)
        if (drag) parent.requestDisallowInterceptTouchEvent(true)
        return drag
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY }
            android.view.MotionEvent.ACTION_MOVE -> {
                val next = (e.rawX - x0).coerceIn(0f, 64 * d)
                if (pull < 48 * d && next >= 48 * d) performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                pull = next
                if (pull > slop) parent.requestDisallowInterceptTouchEvent(true)
                getChildAt(0).translationX = pull
                invalidate()
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val go = e.actionMasked == android.view.MotionEvent.ACTION_UP && pull >= 48 * d
                pull = 0f
                getChildAt(0).animate().translationX(0f).setDuration(200).start()
                invalidate()
                if (go) reply()
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        if (pull <= 0) return
        val shown = minOf(1f, pull / (48 * d))
        val x = pull / 2
        val y = height / 2f
        paint.color = Color.argb((70 * shown).toInt(), 142, 142, 147)
        c.drawCircle(x, y, 17 * d * shown, paint)
        val tint = Color.argb((255 * shown).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        Glifos.draw(context, c, "reply_fill", x, y, 19 * d * shown, tint)
    }
}

// Texto corto para listas, avisos y citas: sin opciones sueltas ni coordenadas
fun shortText(body: String): String {
    val text = plainBody(body)
    if (text.startsWith("Encuesta:")) return "📊 " + text.substringBefore('\n').substringBefore(" ○ ")
    if (Lugar.find(text) == null) return text
    return "📍 " + Lugar.note(text).ifEmpty { if (Lugar.isPin(text)) "Marcador" else "Ubicación" }
}
