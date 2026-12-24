package com.mio.mensajes

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.Spannable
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

    // Las animaciones llevan un span por letra visible, sin partir los emojis
    private fun put(text: Spannable, a: Int, b: Int, kind: Int) {
        if (kind < FIRST_MOVING) {
            text.setSpan(Fx(kind), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
        val letters = java.text.BreakIterator.getCharacterInstance().apply { setText(text.toString()) }
        var from = a
        var i = 0
        while (from < b) {
            val to = letters.following(from).let { if (it < 0 || it > b) b else it }
            text.setSpan(Fx(kind, i++), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            from = to
        }
    }

    private val running = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())

    private fun moving(view: TextView) = (view.text as? Spanned)
        ?.let { t -> t.getSpans(0, t.length, Fx::class.java).any { it.kind >= FIRST_MOVING } } ?: false

    // Redibuja mientras el texto tenga algún efecto animado
    private fun animate(view: TextView) {
        if (!moving(view) || !running.add(view)) return
        // El campo de escritura guarda el dibujo en caché; por software se repinta siempre
        if (view is android.widget.EditText) view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        view.post(object : Runnable {
            override fun run() {
                if (moving(view) && view.isAttachedToWindow) {
                    view.invalidate(); view.postDelayed(this, 33)
                } else {
                    running.remove(view)
                    if (view is android.widget.EditText) view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            }
        })
    }

    private fun toggle(text: Editable, start: Int, end: Int, kind: Int) {
        val inside = text.getSpans(start, end, Fx::class.java)
        val active = inside.any { it.kind == kind }
        // Formatos combinables; efecto animado solo uno, como en iOS
        inside.filter { if (kind < 4) it.kind == kind else it.kind >= 4 }.forEach { text.removeSpan(it) }
        if (!active) put(text, start, end, kind)
    }

    // Guarda el estilo de lo que se va a enviar
    fun save(c: Context, chat: String, typed: Editable) {
        val all = typed.toString()
        val clean = all.trim()
        val lead = all.length - all.trimStart().length
        val ranges = ArrayList<IntArray>()
        typed.getSpans(0, typed.length, Fx::class.java)
            .sortedWith(compareBy<Fx>({ it.kind }, { typed.getSpanStart(it) }))
            .forEach {
                val from = (typed.getSpanStart(it) - lead).coerceIn(0, clean.length)
                val to = (typed.getSpanEnd(it) - lead).coerceIn(0, clean.length)
                val last = ranges.lastOrNull()
                if (last != null && last[2] == it.kind && from <= last[1]) last[1] = maxOf(last[1], to)
                else if (from < to) ranges.add(intArrayOf(from, to, it.kind))
            }
        val data = ranges.joinToString(";") { "${it[0]},${it[1]},${it[2]}" }
        if (data.isEmpty()) prefs(c).edit().remove(entry(chat, clean)).apply()
        else prefs(c).edit().putString(entry(chat, clean), data).apply()
    }

    // Pone el estilo guardado en una burbuja enviada y anima si hace falta
    // base: lo que se ve, si es un recorte; shift: dónde queda el mensaje dentro de él
    fun show(view: TextView, chat: String, text: String, base: CharSequence = text, shift: Int = 0) {
        val data = prefs(view.context).getString(entry(chat, text.trim()), null) ?: return
        val styled = SpannableString(base)
        data.split(";").forEach { part ->
            val (a, b, kind) = part.split(",").map { it.toInt() }
            val from = (a + shift).coerceIn(0, base.length)
            val to = (b + shift).coerceIn(0, base.length)
            if (from < to) put(styled, from, to, kind)
        }
        view.text = SpannedString(styled)
        if (!moving(view)) return
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { animate(view) }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        animate(view)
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
            if (a >= 0 && a < b) {
                toggle(field.editableText, a, b, kind)
                animate(field)
            }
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
                    val kind = 4 + row * 2 + column
                    text = if (kind < FIRST_MOVING) name
                        else SpannableString(name).also { put(it, 0, name.length, kind) }
                    setTextColor(fg); gravity = Gravity.CENTER
                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) { animate(v as TextView) }
                        override fun onViewDetachedFromWindow(v: View) {}
                    })
                    textSize = when (name) { "Big" -> 26f; "Small" -> 13f; else -> 17f }
                    background = round(card, 18)
                    setOnClickListener { apply(4 + row * 2 + column) }
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(px(4), px(3), px(4), px(3)) })
            }
            root.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return root
    }
}
