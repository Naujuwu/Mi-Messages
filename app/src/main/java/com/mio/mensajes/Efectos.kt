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

    // El estilo viaja al final del SMS en caracteres invisibles:
    // marca y luego, por tramo, tipo (2 cifras), inicio (5) y fin (5) en base 4
    private const val MARK = "\u2063\u2063"
    private const val DIGITS = "\u200B\u200C\u200D\u2060"
    private const val SIZE = 12

    private fun code(value: Int, length: Int) =
        String(CharArray(length) { DIGITS[(value shr (2 * (length - 1 - it))) and 3] })

    private fun number(t: String) = t.fold(0) { n, c -> n * 4 + DIGITS.indexOf(c) }

    private fun start(raw: String): Int {
        val at = raw.lastIndexOf(MARK)
        if (at < 0) return -1
        val tail = raw.substring(at + MARK.length)
        return if (tail.isNotEmpty() && tail.length % SIZE == 0 && tail.all { it in DIGITS }) at else -1
    }

    fun clean(raw: String): String {
        val at = start(raw)
        return if (at < 0) raw else raw.substring(0, at)
    }

    private fun ranges(raw: String): List<IntArray> {
        val at = start(raw)
        if (at < 0) return emptyList()
        return raw.substring(at + MARK.length).chunked(SIZE).map {
            intArrayOf(number(it.substring(2, 7)), number(it.substring(7)), number(it.substring(0, 2)))
        }.filter { it[2] < 4 + effects.size }
    }

    // Lo que se añade al mensaje antes de enviarlo
    fun pack(typed: Editable): String {
        val all = typed.toString()
        val clean = all.trim()
        val lead = all.length - all.trimStart().length
        val found = ArrayList<IntArray>()
        typed.getSpans(0, typed.length, Fx::class.java)
            .sortedWith(compareBy<Fx>({ it.kind }, { typed.getSpanStart(it) }))
            .forEach {
                val from = (typed.getSpanStart(it) - lead).coerceIn(0, clean.length)
                val to = (typed.getSpanEnd(it) - lead).coerceIn(0, clean.length)
                val last = found.lastOrNull()
                if (last != null && last[2] == it.kind && from <= last[1]) last[1] = maxOf(last[1], to)
                else if (from < to) found.add(intArrayOf(from, to, it.kind))
            }
        if (found.isEmpty()) return ""
        return MARK + found.joinToString("") { code(it[2], 2) + code(it[0], 5) + code(it[1], 5) }
    }

    // Devuelve al campo el estilo de un mensaje programado
    fun restore(field: android.widget.EditText, raw: String) {
        val text = field.editableText
        ranges(raw).forEach { (a, b, kind) -> if (b <= text.length) put(text, a, b, kind) }
        animate(field)
    }

    fun restyle(view: TextView, raw: String) = paintText(view, ranges(raw), view.text, 0)

    // base: lo que se ve, si es un recorte; shift: dónde queda el mensaje dentro de él
    fun show(view: TextView, m: Msg, text: String, base: CharSequence = text, shift: Int = 0) {
        var found = ranges(m.raw)
        // Los enviados antes de este cambio tienen el estilo guardado en el teléfono
        if (found.isEmpty() && m.type != android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX)
            found = prefs(view.context).getString(entry(key(m.address), text.trim()), null)?.split(";")
                ?.map { part -> part.split(",").map { it.toInt() }.toIntArray() } ?: emptyList()
        paintText(view, found, base, shift)
        Detectar.apply(view, m.date)
    }

    private fun paintText(view: TextView, found: List<IntArray>, base: CharSequence, shift: Int) {
        if (found.isEmpty()) return
        val styled = SpannableString(base)
        found.forEach { (a, b, kind) ->
            val from = (a + shift).coerceIn(0, base.length)
            val to = (b + shift).coerceIn(0, base.length)
            if (from < to) put(styled, from, to, kind)
        }
        view.text = SpannedString(styled)
        // Sombra invisible: amplía el área de recorte del texto para cursivas y animaciones
        view.setShadowLayer(18 * view.resources.displayMetrics.density, 0f, 0f, Color.TRANSPARENT)
        if (!moving(view)) return
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { animate(view) }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        animate(view)
    }

    // Panel: B I U S arriba y los efectos en dos columnas
    fun panel(c: Context, field: android.widget.EditText, dark: Boolean, close: () -> Unit): View {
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
        val handle = android.widget.FrameLayout(c)
        handle.addView(View(c).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(110, 142, 142, 147)); cornerRadius = 3 * c.resources.displayMetrics.density
            }
        }, android.widget.FrameLayout.LayoutParams((40 * c.resources.displayMetrics.density).toInt(),
            (5 * c.resources.displayMetrics.density).toInt(), Gravity.CENTER))
        root.addView(handle, 0, LinearLayout.LayoutParams(-1, (20 * c.resources.displayMetrics.density).toInt()))
        stretchable(root, handle, c.resources.displayMetrics.heightPixels * 8 / 10, close)
        return root
    }
}
