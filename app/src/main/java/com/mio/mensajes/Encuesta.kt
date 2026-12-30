package com.mio.mensajes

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
             menu: () -> Unit, add: (List<String>) -> Unit): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (mine) Gravity.END else Gravity.START
        }
        val wide = px(c, 240)
        val my = list(c, "vote_$date")
        val their = list(c, "vote_in_$date")
        // Como en iOS: la más votada ocupa todo el ancho y las demás en proporción; sin votos quedan cortas
        fun votes(option: String) = (if (option in my) 1 else 0) + (if (option in their) 1 else 0)
        val all = options(c, date, poll)
        val most = all.maxOfOrNull { votes(it) } ?: 0
        all.forEach { option ->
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
            val name = words(c, option, 17f, if (chosen) Color.WHITE else orange, true)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            // Como en iOS: fotos encimadas; primero la otra persona y la mía (o el círculo) al final
            val back = if (chosen) orange else gray(dark)
            var placed = 0
            fun stack(view: View, ring: Int) {
                val holder = FrameLayout(c).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(back) }
                    setPadding(px(c, ring), px(c, ring), px(c, ring), px(c, ring))
                }
                holder.addView(view, FrameLayout.LayoutParams(-1, -1))
                row.addView(holder, LinearLayout.LayoutParams(px(c, 32), px(c, 32)).apply {
                    leftMargin = px(c, if (placed++ == 0) 6 else -10)
                })
            }
            if (option in their) stack(face(true), 2)
            if (chosen) stack(face(false), 2)
            else stack(View(c).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(px(c, 2), orange) }
            }, 1)
            // Texto, márgenes y círculo; nunca menos que la píldora corta ni más que el límite
            val natural = name.paint.measureText(option).toInt() + px(c, 22 + 6 + 32 + 14 + 2)
            val short = natural.coerceIn(px(c, 140), wide)
            val width = if (most == 0) short else short + (wide - short) * votes(option) / most
            box.addView(row, LinearLayout.LayoutParams(width, -2).apply { bottomMargin = px(c, 6) })
        }
        val links = LinearLayout(c)
        fun link(value: String, tap: () -> Unit) = links.addView(words(c, value, 13f, orange, true).apply {
            setPadding(px(c, 10), px(c, 4), px(c, 10), px(c, 8))
            setOnClickListener { tap() }
        })
        link("Detalles".tr) { details(c, date, poll, dark, name, face) }
        link("Agregar opción".tr) { add(options(c, date, poll)) }
        box.addView(links, LinearLayout.LayoutParams(-2, -2))
        if (poll.title.isNotEmpty()) box.addView(words(c, poll.title, 17f,
            if (mine) Color.WHITE else if (dark) Color.WHITE else Color.BLACK).apply {
            background = shape(c, if (mine) Color.rgb(10, 132, 255) else gray(dark), 20)
            setPadding(px(c, 15), px(c, 9), px(c, 15), px(c, 9))
            maxWidth = wide
        }, LinearLayout.LayoutParams(-2, -2))
        return box
    }

    // Guarda opciones nuevas y devuelve la lista completa que se envía a la otra persona
    fun addChoices(c: Context, date: Long, added: List<String>): String {
        val value = (list(c, "choice_$date") + added).distinct().joinToString("\n")
        prefs(c).edit().putString("choice_$date", value).apply()
        return value
    }

    // Pantalla "Detalles de la encuesta".tr
    fun details(c: Context, date: Long, poll: Poll, dark: Boolean, name: String, face: (Boolean) -> View) {
        val ink = if (dark) Color.WHITE else Color.BLACK
        val panel = if (dark) Color.rgb(28, 28, 30) else Color.WHITE
        val dialog = Dialog(c, if (dark) android.R.style.Theme_DeviceDefault_NoActionBar
            else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val page = if (dark) Color.BLACK else Color.rgb(242, 242, 247)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(page))
            statusBarColor = page; navigationBarColor = page
            @Suppress("DEPRECATION")
            if (!dark) decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(c, 16), px(c, 8), px(c, 16), px(c, 30))
            // El botón queda a 14 dp bajo la barra de estado, igual que en el chat
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                dialog.window?.setDecorFitsSystemWindows(false)
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                    view.setPadding(px(c, 16), bars.top + px(c, 8), px(c, 16), bars.bottom + px(c, 30))
                    insets
                }
            }
        }
        val top = FrameLayout(c)
        top.addView(Icon(c, "back", ink).apply {
            contentDescription = "Atrás".tr
            background = LiquidGlass(c.resources.displayMetrics.density, dark, 22)
            setOnClickListener { dialog.dismiss() }
        }, FrameLayout.LayoutParams(px(c, 44), px(c, 44), Gravity.START or Gravity.CENTER_VERTICAL))
        top.addView(words(c, "Detalles de la encuesta".tr, 17f, ink, true),
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        col.addView(top, LinearLayout.LayoutParams(-1, px(c, 56)))
        fun person(theirs: Boolean) = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(c, 10), 0, 0)
            addView(face(theirs), LinearLayout.LayoutParams(px(c, 40), px(c, 40)))
            addView(words(c, if (theirs) name else "Tú".tr, 16f, ink).apply { setPadding(px(c, 14), 0, 0, 0) })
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
            card.addView(words(c, "Sin votos".tr, 18f, ink, true))
            if (their.isEmpty()) card.addView(person(true))
            if (my.isEmpty()) card.addView(person(false))
        }
        dialog.setContentView(ScrollView(c).apply {
            setBackgroundColor(page)
            isFillViewport = true
            addView(col)
        })
        dialog.window?.setWindowAnimations(R.style.Suave)
        dialog.show()
        BarraTexto.watch(dialog.window?.decorView)
    }

    // Campos de la encuesta, dentro de la barra de texto. "values" conserva lo escrito si la pantalla se redibuja
    fun form(c: Context, dark: Boolean, values: MutableList<String>, locked: Int, close: () -> Unit): View {
        val ink = if (dark) Color.WHITE else Color.BLACK
        val line = if (dark) Color.argb(45, 255, 255, 255) else Color.argb(35, 0, 0, 0)
        val rows = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        var count = 0
        // Al escribir en la última opción aparece otra (máximo 12)
        fun more() {
            val index = count++
            if (values.size <= index) values.add("")
            val input = EditText(c).apply {
                hint = tx("Opción ${index + 1}", "Option ${index + 1}"); setText(values[index]); textSize = 17f; isSingleLine = true
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                setTextColor(ink); setHintTextColor(Color.argb(170, Color.red(ink), Color.green(ink), Color.blue(ink))); background = null
                setPadding(0, px(c, 12), 0, px(c, 12))
            }
            // Las opciones que ya existen se ven, pero no se editan
            if (index < locked) { input.isEnabled = false; input.setTextColor(Color.argb(170, Color.red(ink), Color.green(ink), Color.blue(ink))) }
            rows.addView(input, LinearLayout.LayoutParams(-1, -2))
            rows.addView(View(c).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, maxOf(1, px(c, 1) / 2)))
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    values[index] = s.toString()
                    if (index == count - 1 && !s.isNullOrEmpty() && count < 12) more()
                }
            })
            if (index == locked) input.post {
                input.requestFocus()
                (c.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .showSoftInput(input, 0)
            }
        }
        val saved = values.size
        repeat(maxOf(2, saved)) { more() }
        val scroll = object : ScrollView(c) {
            override fun onMeasure(w: Int, h: Int) =
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(px(c, 200), View.MeasureSpec.AT_MOST))
        }
        scroll.addView(rows)
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(c, 18), px(c, 4), px(c, 8), 0)
        }
        box.addView(words(c, "✕", 16f, Color.argb(210, Color.red(ink), Color.green(ink), Color.blue(ink))).apply {
            setPadding(px(c, 10), px(c, 6), px(c, 6), px(c, 2))
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { rightMargin = px(c, 10) })
        return box
    }
}
