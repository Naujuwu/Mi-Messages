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
