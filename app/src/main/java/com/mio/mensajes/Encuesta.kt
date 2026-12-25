package com.mio.mensajes

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// Encuestas: viajan como texto legible; los votos y opciones nuevas van por Mio Network
object Encuesta {
    data class Poll(val title: String, val options: List<String>)

    private const val HEAD = "Encuesta:"
    private const val DOT = "○ "
    private val orange = Color.rgb(255, 184, 77)

    fun parse(body: String): Poll? {
        if (!body.startsWith(HEAD)) return null
        val lines = body.split('\n')
        val options = lines.drop(1).filter { it.startsWith(DOT) }.map { it.removePrefix(DOT).trim() }
        return if (options.size < 2) null else Poll(lines[0].removePrefix(HEAD).trim(), options)
    }

    fun encode(title: String, options: List<String>) =
        "$HEAD ${title.replace('\n', ' ')}\n" + options.joinToString("\n") { DOT + it }

    private fun list(c: Context, key: String) =
        prefs(c).getString(key, "")!!.split('\n').filter { it.isNotEmpty() }

    private fun options(c: Context, date: Long, poll: Poll) =
        (poll.options + list(c, "choice_$date") + list(c, "choice_in_$date")).distinct()

    private fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    private fun shape(c: Context, color: Int, radius: Int) =
        GradientDrawable().apply { setColor(color); cornerRadius = px(c, radius).toFloat() }

    private fun words(c: Context, value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(c).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun gray(dark: Boolean) = if (dark) Color.rgb(58, 58, 60) else Color.rgb(233, 233, 235)

    // Burbuja de la encuesta. face(true) es la foto de la otra persona y face(false) la mía
    fun card(c: Context, date: Long, poll: Poll, mine: Boolean, dark: Boolean, name: String,
             face: (Boolean) -> View, mark: (String, String) -> Unit, redraw: () -> Unit,
             menu: () -> Unit): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (mine) Gravity.END else Gravity.START
        }
        val wide = px(c, 240)
        val my = list(c, "vote_$date")
        val their = list(c, "vote_in_$date")
        options(c, date, poll).forEach { option ->
            val chosen = option in my
            val row = LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(c, 60)
                background = shape(c, if (chosen) orange else gray(dark), 30)
                setPadding(px(c, 22), px(c, 8), px(c, 14), px(c, 8))
                setOnLongClickListener { menu(); true }
                setOnClickListener {
                    val next = if (chosen) my - option else my + option
                    val value = next.joinToString("\n")
                    prefs(c).edit().putString("vote_$date", value).apply()
                    mark("vote", value)
                    redraw()
                }
            }
            row.addView(words(c, option, 17f, if (chosen) Color.WHITE else orange, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            listOf(false to chosen, true to (option in their)).forEach { (theirs, voted) ->
                if (voted) row.addView(face(theirs), LinearLayout.LayoutParams(px(c, 32), px(c, 32)).apply {
                    leftMargin = px(c, 4)
                })
            }
            if (!chosen && option !in their) row.addView(View(c).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(px(c, 2), orange) }
            }, LinearLayout.LayoutParams(px(c, 30), px(c, 30)))
            box.addView(row, LinearLayout.LayoutParams(wide, -2).apply { bottomMargin = px(c, 6) })
        }
        val links = LinearLayout(c)
        fun link(value: String, tap: () -> Unit) = links.addView(words(c, value, 13f, orange, true).apply {
            setPadding(px(c, 10), px(c, 4), px(c, 10), px(c, 8))
            setOnClickListener { tap() }
        })
        link("Detalles") { details(c, date, poll, dark, name, face) }
        link("Agregar opción") {
            add(c, options(c, date, poll)) { option ->
                val value = (list(c, "choice_$date") + option).joinToString("\n")
                prefs(c).edit().putString("choice_$date", value).apply()
                mark("choice", value)
                redraw()
            }
        }
        box.addView(links, LinearLayout.LayoutParams(-2, -2))
        if (poll.title.isNotEmpty()) box.addView(words(c, poll.title, 17f,
            if (mine) Color.WHITE else if (dark) Color.WHITE else Color.BLACK).apply {
            background = shape(c, if (mine) Color.rgb(10, 132, 255) else gray(dark), 20)
            setPadding(px(c, 15), px(c, 9), px(c, 15), px(c, 9))
            maxWidth = wide
        }, LinearLayout.LayoutParams(-2, -2))
        return box
    }

    private fun add(c: Context, current: List<String>, done: (String) -> Unit) {
        val input = EditText(c).apply { hint = "Opción ${current.size + 1}"; isSingleLine = true }
        AlertDialog.Builder(c).setTitle("Agregar opción").setView(input)
            .setPositiveButton("Agregar") { _, _ ->
                val value = input.text.toString().replace('\n', ' ').trim()
                if (value.isNotEmpty() && value !in current) done(value)
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // Pantalla "Detalles de la encuesta"
    private fun details(c: Context, date: Long, poll: Poll, dark: Boolean, name: String, face: (Boolean) -> View) {
        val ink = if (dark) Color.WHITE else Color.BLACK
        val panel = if (dark) Color.rgb(28, 28, 30) else Color.WHITE
        val dialog = Dialog(c, if (dark) android.R.style.Theme_DeviceDefault_NoActionBar
            else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(c, 18), px(c, 50), px(c, 18), px(c, 30))
        }
        val top = FrameLayout(c)
        top.addView(words(c, "‹", 34f, ink).apply { setOnClickListener { dialog.dismiss() } },
            FrameLayout.LayoutParams(px(c, 44), -2, Gravity.START or Gravity.CENTER_VERTICAL))
        top.addView(words(c, "Detalles de la encuesta", 17f, ink, true),
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        col.addView(top, LinearLayout.LayoutParams(-1, px(c, 56)))
        fun person(theirs: Boolean) = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(c, 10), 0, 0)
            addView(face(theirs), LinearLayout.LayoutParams(px(c, 40), px(c, 40)))
            addView(words(c, if (theirs) name else "Tú", 16f, ink).apply { setPadding(px(c, 14), 0, 0, 0) })
        }
        fun group() = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(c, panel, 24)
            setPadding(px(c, 18), px(c, 14), px(c, 18), px(c, 14))
            col.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(c, 14) })
        }
        val my = list(c, "vote_$date")
        val their = list(c, "vote_in_$date")
        options(c, date, poll).sortedByDescending { (if (it in my) 1 else 0) + (if (it in their) 1 else 0) }.forEach { option ->
            val card = group()
            val head = LinearLayout(c)
            head.addView(words(c, option, 18f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(words(c, "${(if (option in my) 1 else 0) + (if (option in their) 1 else 0)}", 18f, Color.GRAY))
            card.addView(head)
            if (option in my) card.addView(person(false))
            if (option in their) card.addView(person(true))
        }
        if (my.isEmpty() || their.isEmpty()) {
            val card = group()
            card.addView(words(c, "Sin votos", 18f, ink, true))
            if (their.isEmpty()) card.addView(person(true))
            if (my.isEmpty()) card.addView(person(false))
        }
        dialog.setContentView(ScrollView(c).apply {
            setBackgroundColor(if (dark) Color.BLACK else Color.rgb(242, 242, 247))
            isFillViewport = true
            addView(col)
        })
        dialog.show()
    }

    // Tarjeta para armar la encuesta, sobre el teclado
    fun compose(c: Context, dark: Boolean, send: (String) -> Unit) {
        val ink = if (dark) Color.WHITE else Color.BLACK
        val dialog = Dialog(c)
        val fields = ArrayList<EditText>()
        val rows = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun field(hintText: String) = EditText(c).apply {
            hint = hintText; textSize = 17f; isSingleLine = true
            setTextColor(ink); setHintTextColor(Color.GRAY)
            setPadding(px(c, 6), px(c, 14), px(c, 6), px(c, 14))
        }
        // Al escribir en la última opción aparece otra (máximo 12)
        fun more() {
            val input = field("Opción ${fields.size + 1}")
            fields.add(input)
            rows.addView(input, LinearLayout.LayoutParams(-1, -2))
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (input == fields.last() && !s.isNullOrEmpty() && fields.size < 12) more()
                }
            })
        }
        more(); more()
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(c, if (dark) Color.rgb(36, 36, 38) else Color.WHITE, 26)
            setPadding(px(c, 16), px(c, 8), px(c, 12), px(c, 10))
        }
        box.addView(words(c, "✕", 18f, Color.GRAY).apply {
            setPadding(px(c, 10), px(c, 4), px(c, 4), px(c, 4))
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
        val scroll = object : ScrollView(c) {
            override fun onMeasure(w: Int, h: Int) =
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(px(c, 230), View.MeasureSpec.AT_MOST))
        }
        scroll.addView(rows)
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        val bottom = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = field("Comentario").apply { background = null }
        bottom.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(words(c, "↑", 20f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = shape(c, Color.rgb(10, 132, 255), 18)
            setOnClickListener {
                val options = fields.map { it.text.toString().trim() }.filter { it.isNotEmpty() }.distinct()
                if (options.size < 2) Toast.makeText(c, "Escribe al menos dos opciones", Toast.LENGTH_SHORT).show()
                else { send(encode(title.text.toString().trim(), options)); dialog.dismiss() }
            }
        }, LinearLayout.LayoutParams(px(c, 44), px(c, 34)))
        box.addView(bottom)
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
        dialog.window?.setLayout(c.resources.displayMetrics.widthPixels - px(c, 24), -2)
        fields[0].requestFocus()
    }
}
