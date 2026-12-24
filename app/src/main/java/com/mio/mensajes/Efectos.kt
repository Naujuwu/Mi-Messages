package com.mio.mensajes

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sin

// Formato y efectos de texto como en iOS. El SMS viaja en texto plano:
// el estilo se guarda en este teléfono y solo se ve dentro de esta app.
object Efectos {
    private val formats = listOf("bold", "italic", "underline", "strikethrough")
    private val effects = listOf("Big", "Small", "Shake", "Nod", "Explode", "Ripple", "Bloom", "Jitter")
    private const val FIRST_MOVING = 6 // los anteriores no se animan

    // kind: 0..3 formato, 4..11 efecto; index desfasa la animación letra a letra
    private class Fx(val kind: Int, val index: Int = 0) : MetricAffectingSpan() {
        override fun updateMeasureState(p: TextPaint) = style(p, false)
        override fun updateDrawState(p: TextPaint) = style(p, true)

        private fun style(p: TextPaint, moving: Boolean) {
            val size = p.textSize
            when (kind) {
                0 -> p.isFakeBoldText = true
                1 -> p.textSkewX = -0.22f
                2 -> p.isUnderlineText = true
                3 -> p.isStrikeThruText = true
                4 -> p.textSize = size * 1.45f
                5 -> p.textSize = size * 0.75f
            }
            if (!moving || kind < FIRST_MOVING) return
            val t = (System.currentTimeMillis() % 100000) / 1000.0
            val loop = t % 2.0
            fun wave(speed: Double, phase: Double) = sin(t * speed + phase).toFloat()
            when (kind) {
                6 -> if (loop < 0.8) p.baselineShift += (size * 0.10f * wave(55.0, index * 2.0)).toInt()
                7 -> if (loop < 1.0) p.baselineShift += (size * 0.16f * abs(wave(9.4, 0.0))).toInt()
                8 -> if (loop < 0.7) {
                    val force = sin(loop / 0.7 * Math.PI).toFloat()
                    p.baselineShift += (size * 0.22f * force * sin(index * 2.4).toFloat()).toInt()
                    p.textSize = size * (1f + 0.15f * force)
                }
                9 -> p.baselineShift -= (size * 0.18f * maxOf(0f, wave(5.0, -index * 0.55))).toInt()
                10 -> p.textSize = size * (1f + 0.16f * maxOf(0f, wave(4.0, -index * 0.45)))
                11 -> p.baselineShift += (size * 0.05f * wave(37.0, index * 4.7)).toInt()
            }
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("efectos", Context.MODE_PRIVATE)
    private fun entry(chat: String, text: String) = "$chat|${text.hashCode()}|${text.length}"

    private fun toggle(text: Editable, start: Int, end: Int, kind: Int) {
        val inside = text.getSpans(start, end, Fx::class.java)
        val active = inside.any { it.kind == kind }
        // Formatos combinables; efecto animado solo uno, como en iOS
        inside.filter { if (kind < 4) it.kind == kind else it.kind >= 4 }.forEach { text.removeSpan(it) }
        if (!active) text.setSpan(Fx(kind), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    // Guarda el estilo de lo que se va a enviar
    fun save(c: Context, chat: String, typed: Editable) {
        val all = typed.toString()
        val clean = all.trim()
        val lead = all.length - all.trimStart().length
        val data = typed.getSpans(0, typed.length, Fx::class.java).mapNotNull {
            val a = (typed.getSpanStart(it) - lead).coerceIn(0, clean.length)
            val b = (typed.getSpanEnd(it) - lead).coerceIn(0, clean.length)
            if (a < b) "$a,$b,${it.kind}" else null
        }.joinToString(";")
        if (data.isEmpty()) prefs(c).edit().remove(entry(chat, clean)).apply()
        else prefs(c).edit().putString(entry(chat, clean), data).apply()
    }

    // Pone el estilo guardado en una burbuja enviada y anima si hace falta
    fun show(view: TextView, chat: String, text: String) {
        val data = prefs(view.context).getString(entry(chat, text.trim()), null) ?: return
        val styled = SpannableString(text)
        var moving = false
        data.split(";").forEach { part ->
            val (a, b, kind) = part.split(",").map { it.toInt() }
            if (b > text.length) return@forEach
            if (kind < FIRST_MOVING) styled.setSpan(Fx(kind), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            else {
                moving = true
                // Un span por letra visible, sin partir los emojis
                val letters = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
                var from = a
                var i = 0
                while (from < b) {
                    val to = letters.following(from).let { if (it < 0 || it > b) b else it }
                    styled.setSpan(Fx(kind, i++), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    from = to
                }
            }
        }
        view.text = SpannedString(styled)
        if (!moving) return
        val tick = object : Runnable {
            override fun run() { view.invalidate(); view.postDelayed(this, 33) }
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { v.removeCallbacks(tick) }
        })
        if (view.isAttachedToWindow) view.post(tick)
    }

    // Panel: B I U S arriba y los efectos en dos columnas
    fun panel(c: Context, field: android.widget.EditText, dark: Boolean): View {
        val d = c.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun round(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = radius * d
        }
        val fg = if (dark) Color.WHITE else Color.BLACK
        val card = if (dark) Color.rgb(58, 58, 60) else Color.rgb(251, 251, 251)
        fun apply(kind: Int) {
            val a = minOf(field.selectionStart, field.selectionEnd)
            val b = maxOf(field.selectionStart, field.selectionEnd)
            if (a >= 0 && a < b) toggle(field.editableText, a, b, kind)
        }
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(8), px(6), px(8), px(8))
            background = round(if (dark) Color.rgb(36, 36, 38) else Color.rgb(228, 229, 232), 24)
        }
        val top = LinearLayout(c)
        formats.forEachIndexed { i, name ->
            val cell = FrameLayout(c).apply { setOnClickListener { apply(i) } }
            cell.addView(Icon(c, name, fg), FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER))
            top.addView(cell, LinearLayout.LayoutParams(0, px(40), 1f))
        }
        root.addView(top)
        effects.chunked(2).forEachIndexed { row, pair ->
            val line = LinearLayout(c)
            pair.forEachIndexed { column, name ->
                line.addView(TextView(c).apply {
                    text = name; setTextColor(fg); gravity = Gravity.CENTER
                    textSize = when (name) { "Big" -> 26f; "Small" -> 13f; else -> 17f }
                    background = round(card, 18)
                    setOnClickListener { apply(4 + row * 2 + column) }
                }, LinearLayout.LayoutParams(0, px(44), 1f).apply { setMargins(px(4), px(3), px(4), px(3)) })
            }
            root.addView(line)
        }
        return root
    }
}
