package com.mio.mensajes

import android.widget.FrameLayout
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.widget.Magnifier
import android.text.Spannable
import android.text.Selection
import android.graphics.Rect
import android.view.MotionEvent
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.ColorFilter
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.CalendarContract
import android.util.Patterns
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** La barra de edición de toda la app: píldora de cristal y, con ›, el menú completo. */
object BarraTexto {
    private class Accion(val nombre: String, val icono: String? = null, val color: Int? = null, val run: () -> Unit)

    var extras: (TextView) -> List<Pair<String, () -> Unit>> = { emptyList() }
    var blocked: () -> Boolean = { false }
    private var current: Modo? = null

    /** Se llama al terminar la selección de este texto. */
    fun whenDone(text: TextView, run: () -> Unit) { (text.customSelectionActionModeCallback as? Modo)?.done = run }

    /** Un toque fuera del texto seleccionado cierra la barra y sus tiradores. */
    fun touched(x: Float, y: Float) {
        // Con el panel de efectos abierto, tocar sus botones no debe borrar la selección
        if (blocked()) return
        val modo = current ?: return
        val at = IntArray(2)
        modo.text.getLocationOnScreen(at)
        if (x < at[0] || x > at[0] + modo.text.width || y < at[1] || y > at[1] + modo.text.height) modo.dismiss()
    }
    /** Negrita, cursiva, subrayado y tachado (0..3); null si el campo no admite formato. */
    var format: (TextView) -> ((Int) -> Unit)? = { null }

    /** La misma píldora para otros menús flotantes (stickers). */
    fun pildora(c: Context, items: List<Triple<String, Int?, () -> Unit>>): View {
        fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.argb(244, 34, 34, 36)); cornerRadius = dp(30).toFloat()
                setStroke(dp(1), Color.argb(60, 255, 255, 255))
            }
        }
        items.forEachIndexed { i, (name, color, run) ->
            if (i > 0) row.addView(View(c).apply { setBackgroundColor(Color.argb(60, 142, 142, 147)) },
                LinearLayout.LayoutParams(dp(1), dp(20)))
            row.addView(TextView(c).apply {
                text = name; textSize = 15f; setTextColor(color ?: Color.WHITE); isSingleLine = true
                gravity = Gravity.CENTER; setPadding(dp(13), 0, dp(13), 0); setOnClickListener { run() }
            }, LinearLayout.LayoutParams(-2, dp(44)))
        }
        return row
    }

    /** Cada texto que reciba el foco en esta ventana usa la barra. */
    fun watch(root: View?) {
        if (root == null) return
        root.viewTreeObserver.addOnGlobalFocusChangeListener(ViewTreeObserver.OnGlobalFocusChangeListener { _, now ->
            if (now is TextView) attach(now)
        })
        (root.findFocus() as? TextView)?.let { attach(it) }
    }

    fun attach(text: TextView) {
        if (text.customSelectionActionModeCallback is Modo) return
        val modo = Modo(text)
        text.customSelectionActionModeCallback = modo
        text.customInsertionActionModeCallback = modo
        // Si el texto desaparece de la pantalla, sus ventanas se van con él
        text.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) = modo.dismiss()
        })
        selectors(text)
    }

    // Tiradores, cursor y marcado propios
    private fun selectors(text: TextView) {
        val d = text.resources.displayMetrics.density
        val blue = Color.rgb(10, 132, 255)
        // Android fija la punta a 3/4 (izquierdo), 1/4 (derecho) o al centro del dibujo
        fun handle(tip: Float) = object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue }
            override fun draw(canvas: Canvas) {
                val x = bounds.left + bounds.width() * tip
                canvas.drawRect(x - d, bounds.top.toFloat(), x + d, bounds.top + 10 * d, paint)
                canvas.drawCircle(x, bounds.top + 14 * d, 7 * d, paint)
            }
            override fun getIntrinsicWidth() = (28 * d).toInt()
            override fun getIntrinsicHeight() = (30 * d).toInt()
            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        fun none() = GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize(1, 1) }
        text.setTextSelectHandleLeft(none())
        text.setTextSelectHandleRight(none())
        text.setTextSelectHandle(handle(0.5f))
        if (text is EditText) {
            text.highlightColor = Color.argb(90, 10, 132, 255)
            text.textCursorDrawable = GradientDrawable().apply { setColor(blue); setSize((2 * d).toInt(), 0) }
        }
    }

    private class Modo(val text: TextView) : ActionMode.Callback {
        private var bar: PopupWindow? = null
        private var mode: ActionMode? = null
        private var open = false
        var done: (() -> Unit)? = null

        fun dismiss() {
            if (current === this) current = null
            clear()
            val running = mode ?: return
            (text.text as? Spannable)?.let { Selection.setSelection(it, to().coerceAtMost(it.length)) }
            running.finish()
        }

        private fun clear() {
            text.removeCallbacks(show)
            text.viewTreeObserver.removeOnPreDrawListener(watcher)
            hide(); first.hide(); second.hide(); lens?.dismiss()
        }
        private var right = 0
        private var last = Triple(-1, -1, 0)
        private val show = Runnable { draw() }
        private val first = Tirador(true)
        private val second = Tirador(false)
        private var lens: Magnifier? = null
        private val watcher = ViewTreeObserver.OnPreDrawListener {
            first.place(); second.place()
            val now = state()
            if (now != last) {
                if (now.first != last.first || now.second != last.second) open = false
                last = now; later()
            }
            true
        }

        private fun state(): Triple<Int, Int, Int> {
            val at = IntArray(2)
            text.getLocationInWindow(at)
            return Triple(text.selectionStart, text.selectionEnd, at[1] - text.scrollY)
        }

        private fun later() {
            hide()
            text.removeCallbacks(show)
            text.postDelayed(show, 280)
        }
        private val c get() = text.context
        private val dark get() = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        private val ink get() = if (dark) Color.WHITE else Color.BLACK
        private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()

        override fun onCreateActionMode(m: ActionMode, menu: Menu): Boolean {
            // Solo una barra a la vez en toda la app
            current?.let { if (it !== this) it.dismiss() }
            current = this
            mode = m; open = false; menu.clear()
            text.viewTreeObserver.removeOnPreDrawListener(watcher)
            last = state()
            text.viewTreeObserver.addOnPreDrawListener(watcher)
            later()
            return true
        }

        // El menú del sistema queda vacío: solo se ven los tiradores y esta barra
        override fun onPrepareActionMode(m: ActionMode, menu: Menu): Boolean {
            menu.clear()
            if (bar == null) later()
            return true
        }

        override fun onActionItemClicked(m: ActionMode, item: MenuItem) = false

        override fun onDestroyActionMode(m: ActionMode) {
            mode = null
            if (current === this) current = null
            clear()
            done?.also { done = null; it() }
        }

        private fun hide() { bar?.dismiss(); bar = null }
        private fun from() = minOf(text.selectionStart, text.selectionEnd).coerceAtLeast(0)
        private fun to() = maxOf(text.selectionStart, text.selectionEnd).coerceAtLeast(0)
        private fun chosen() = text.text.substring(from(), to())
        private fun close() { hide(); mode?.finish() }

        private fun go(i: Intent) {
            close()
            try { c.startActivity(i) } catch (e: Exception) {
                Toast.makeText(c, "No hay app para esto".tr, Toast.LENGTH_SHORT).show()
            }
        }

        private fun system(name: String, icon: String?, id: Int, keep: Boolean = false) =
            Accion(name, icon) { hide(); text.onTextContextMenuItem(id); if (!keep) mode?.finish() }

        /** Acciones según lo seleccionado: enlace, correo, teléfono, dirección o fecha. */
        private fun smart(s: String): List<Accion> {
            val list = ArrayList<Accion>()
            val t = s.trim()
            val mail = Patterns.EMAIL_ADDRESS.matcher(t)
            val web = Patterns.WEB_URL.matcher(t)
            val phone = Regex("\\+?\\d[\\d ()-]{5,}\\d").find(t)?.value
            if (mail.find()) {
                val found = mail.group()
                list.add(Accion("Correo".tr) { go(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$found"))) })
            } else if (web.find()) {
                val found = web.group()
                list.add(Accion("Abrir enlace".tr) {
                    go(Intent(Intent.ACTION_VIEW, Uri.parse(if ("://" in found) found else "https://$found")))
                })
            }
            if (phone != null && phone.count { it.isDigit() } in 7..15) {
                list.add(Accion("Llamar".tr) { go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))) })
                list.add(Accion("Añadir contacto".tr) {
                    go(Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/contact").putExtra("phone", phone))
                })
            }
            if (Regex("(?i)\\b(calle|carrera|cra|cll|avenida|av|diagonal|transversal)\\b\\.? *\\d").containsMatchIn(t))
                list.add(Accion("Ver en mapa".tr) { go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(t)))) })
            if (Regex("(?i)(\\b\\d{1,2}:\\d{2}\\b|\\b\\d{1,2}/\\d{1,2}\\b|\\b(mañana|lunes|martes|miércoles|jueves|viernes|sábado|domingo)\\b)")
                    .containsMatchIn(t))
                list.add(Accion("Crear evento".tr) {
                    go(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, t))
                })
            return list
        }

        /** Lo que ofrecen otras apps del teléfono para un texto (Traducir, asistentes...). */
        private fun apps(s: String): List<Accion> {
            val base = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            return c.packageManager.queryIntentActivities(base, 0).map { info ->
                Accion(info.loadLabel(c.packageManager).toString()) {
                    go(Intent(base).setComponent(ComponentName(info.activityInfo.packageName, info.activityInfo.name))
                        .putExtra(Intent.EXTRA_PROCESS_TEXT, s).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true))
                }
            }
        }

        /** Tirador propio: el del inicio con el círculo arriba y el del final abajo. */
        private inner class Tirador(val start: Boolean) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 132, 255) }
            private var window: PopupWindow? = null
            private var line = 0
            private var grabX = 0f
            private var grabY = 0f
            private val view = object : View(text.context) {
                override fun onDraw(canvas: Canvas) {
                    val x = width / 2f
                    val dot = if (start) dp(8).toFloat() else height - dp(8).toFloat()
                    canvas.drawRect(x - dp(1), if (start) dot else 0f, x + dp(1), if (start) height.toFloat() else dot, paint)
                    canvas.drawCircle(x, dot, dp(7).toFloat(), paint)
                }

                override fun onTouchEvent(e: MotionEvent): Boolean {
                    drag(e)
                    return true
                }
            }

            fun hide() { window?.dismiss(); window = null }

            fun place() {
                val layout = text.layout
                if (layout == null || !text.isAttachedToWindow || from() == to() || blocked()) return hide()
                val offset = if (start) from() else to()
                line = layout.getLineForOffset(offset)
                val x = text.totalPaddingLeft - text.scrollX + layout.getPrimaryHorizontal(offset).toInt()
                val top = text.totalPaddingTop - text.scrollY + layout.getLineTop(line)
                val tall = layout.getLineBottom(line) - layout.getLineTop(line)
                // Si el texto se desplazó y ese extremo ya no se ve, se oculta
                val seen = Rect()
                if (!text.getLocalVisibleRect(seen) || top + tall / 2 + text.scrollY !in seen.top..seen.bottom) return hide()
                val at = IntArray(2)
                text.getLocationInWindow(at)
                val wide = dp(36)
                val height = tall + dp(16)
                val left = at[0] + x - wide / 2
                val y = at[1] + top - if (start) dp(16) else 0
                val shown = window
                if (shown == null) window = PopupWindow(view, wide, height, false).apply {
                    inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                    isClippingEnabled = false
                    showAtLocation(text, Gravity.NO_GRAVITY, left, y)
                } else shown.update(left, y, wide, height)
                view.invalidate()
            }

            private fun drag(e: MotionEvent) {
                val layout = text.layout ?: return
                val at = IntArray(2)
                text.getLocationOnScreen(at)
                val originX = at[0] + text.totalPaddingLeft - text.scrollX
                val originY = at[1] + text.totalPaddingTop - text.scrollY
                when (e.actionMasked) {
                    // Se recuerda dónde se agarró para que el texto no salte bajo el dedo
                    MotionEvent.ACTION_DOWN -> {
                        grabX = e.rawX - originX - layout.getPrimaryHorizontal(if (start) from() else to())
                        grabY = e.rawY - originY - (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val row = layout.getLineForVertical((e.rawY - originY - grabY).toInt())
                        val offset = layout.getOffsetForHorizontal(row, e.rawX - originX - grabX)
                        val words = text.text as? Spannable ?: return
                        if (start) Selection.setSelection(words, offset.coerceIn(0, maxOf(0, to() - 1)), to())
                        else Selection.setSelection(words, from(), offset.coerceIn(minOf(from() + 1, words.length), words.length))
                        // Lupa sobre el extremo que se mueve
                        val now = if (start) from() else to()
                        val current = layout.getLineForOffset(now)
                        @Suppress("DEPRECATION")
                        val glass = lens ?: Magnifier(text).also { lens = it }
                        glass.show(text.totalPaddingLeft - text.scrollX + layout.getPrimaryHorizontal(now),
                            text.totalPaddingTop - text.scrollY + (layout.getLineTop(current) + layout.getLineBottom(current)) / 2f)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> lens?.dismiss()
                }
            }
        }

        private fun change(name: String, turn: (String) -> String) = Accion(name) {
            val a = from()
            val b = to()
            hide()
            (text as? EditText)?.text?.replace(a, b, turn(chosen()))
            mode?.finish()
        }

        private fun draw() {
            hide()
            if (mode == null || current !== this || !text.isAttachedToWindow || text.layout == null || blocked()) return
            val edit = text is EditText
            val selected = from() != to()
            val s = if (selected) chosen() else ""
            val main = ArrayList<Accion>()
            if (edit && selected) main.add(system("Cortar".tr, "✂︎", android.R.id.cut))
            if (selected) main.add(system("Copiar".tr, "document_on_document", android.R.id.copy))
            if (edit && c.getSystemService(ClipboardManager::class.java).hasPrimaryClip())
                main.add(system("Pegar".tr, "document_on_clipboard", android.R.id.paste))
            if (to() - from() < text.length()) main.add(system("Seleccionar todo".tr, "select_out", android.R.id.selectAll, keep = true))
            val first = ArrayList<Accion>()
            if (selected) extras(text).forEach { (name, run) -> first.add(Accion(name) { hide(); run() }) }
            val more = ArrayList<Accion>()
            if (selected) {
                more.add(Accion("Compartir…".tr) {
                    go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "Compartir".tr))
                })
                more.addAll(smart(s))
                more.add(Accion("Buscar".tr) {
                    go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(s))))
                })
                if (edit) {
                    more.add(change("MAYÚSCULAS".tr) { it.uppercase() })
                    more.add(change("minúsculas".tr) { it.lowercase() })
                    more.add(change("Capitalizar".tr) { t -> t.lowercase().replace(Regex("(^|\\s)\\p{L}")) { it.value.uppercase() } })
                }
                more.addAll(apps(s))
            }
            if (edit && text.length() > 0) {
                more.add(system("Deshacer".tr, null, android.R.id.undo, keep = true))
                more.add(system("Rehacer".tr, null, android.R.id.redo, keep = true))
            }
            if (main.isEmpty() && more.isEmpty()) return
            val screen = c.resources.displayMetrics
            val view = if (open) panel(main, first + more) else pill(first + main + more, screen.widthPixels - dp(24))
            view.measure(View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.AT_MOST), 0)
            val height = if (open) minOf(view.measuredHeight, screen.heightPixels / 2) else view.measuredHeight
            // Encima de la selección; si no cabe, debajo
            val at = IntArray(2)
            text.getLocationInWindow(at)
            val layout = text.layout
            val top = at[1] + text.totalPaddingTop - text.scrollY + layout.getLineTop(layout.getLineForOffset(from()))
            val bottom = at[1] + text.totalPaddingTop - text.scrollY + layout.getLineBottom(layout.getLineForOffset(to()))
            var y = top - height - dp(30) // deja libre el tirador de arriba
            if (y < dp(40)) y = minOf(bottom + dp(40), screen.heightPixels - height - dp(40)).coerceAtLeast(dp(40))
            // La píldora se centra en la selección; el menú sale desde su lado derecho
            val line = layout.getLineForOffset(from())
            val end = if (layout.getLineForOffset(to()) == line) layout.getPrimaryHorizontal(to()) else layout.getLineRight(line)
            val middle = at[0] + text.totalPaddingLeft - text.scrollX +
                ((layout.getPrimaryHorizontal(from()) + end) / 2).toInt()
            val x = (if (open) right - view.measuredWidth else middle - view.measuredWidth / 2)
                .coerceIn(dp(8), maxOf(dp(8), text.rootView.width - view.measuredWidth - dp(8)))
            if (!open) right = x + view.measuredWidth
            view.alpha = 0f; view.scaleX = 0.92f; view.scaleY = 0.92f
            bar = PopupWindow(view, view.measuredWidth, height, false).apply {
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                isClippingEnabled = false
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                if (open) {
                    // Un toque fuera del menú vuelve a la píldora
                    isOutsideTouchable = true
                    setTouchInterceptor { _, e ->
                        if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { open = false; later(); true } else false
                    }
                }
                showAtLocation(text, Gravity.NO_GRAVITY, x, y)
            }
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start()
        }

        // Mismo cristal que el resto de la app: ve la pantalla principal aunque sea otra ventana
        private fun glass(radius: Int) = LiquidGlass(c.resources.displayMetrics.density, dark, radius)

        // Icono XML centrado dentro de su celda
        private fun symbol(name: String) = FrameLayout(c).apply {
            addView(Icon(c, name, ink, 29f), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }

        private fun words(t: String, size: Float, color: Int = ink) = TextView(c).apply {
            this.text = t; textSize = size; setTextColor(color); isSingleLine = true
        }

        private fun line(vertical: Boolean) = View(c).apply {
            setBackgroundColor(Color.argb(60, 142, 142, 147))
            layoutParams = if (vertical) LinearLayout.LayoutParams(dp(1), dp(20))
            else LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(22), dp(6), dp(22), dp(6)) }
        }

        private fun pill(all: List<Accion>, width: Int): View {
            val row = LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(2), dp(6), dp(2)); background = glass(30)
            }
            var used = dp(64)
            var shown = 0
            for (a in all) {
                val cell = words(a.nombre, 15f).apply {
                    gravity = Gravity.CENTER; setPadding(dp(13), 0, dp(13), 0); setOnClickListener { a.run() }
                }
                cell.measure(0, 0)
                if (shown == 4 || used + cell.measuredWidth > width) break
                if (shown++ > 0) row.addView(line(true))
                row.addView(cell, LinearLayout.LayoutParams(-2, dp(44)))
                used += cell.measuredWidth
            }
            if (shown < all.size) row.addView(words("›", 26f).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(40, 142, 142, 147)) }
                setOnClickListener { open = true; draw() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            return row
        }

        private fun panel(main: List<Accion>, more: List<Accion>): View {
            val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(10)) }
            val top = LinearLayout(c)
            main.forEach { a ->
                top.addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    val icon = a.icono ?: "•"
                    // Sin XML (tijeras) se queda el símbolo de texto
                    if (icon.length > 3) addView(symbol(icon), LinearLayout.LayoutParams(-1, dp(30)))
                    else addView(words(icon, 22f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, dp(30)))
                    addView(words(a.nombre.replace("Seleccionar todo".tr, "Todo".tr), 12f).apply { gravity = Gravity.CENTER })
                    setOnClickListener { a.run() }
                }, LinearLayout.LayoutParams(0, dp(58), 1f))
            }
            if (main.isNotEmpty()) { column.addView(top); column.addView(line(false)) }
            val apply = format(text)
            if (apply != null && from() != to()) {
                val styles = LinearLayout(c)
                listOf("bold", "italic", "underline", "strikethrough").forEachIndexed { i, name ->
                    styles.addView(symbol(name).apply { setOnClickListener { apply(i) } },
                        LinearLayout.LayoutParams(0, dp(44), 1f))
                }
                column.addView(styles); column.addView(line(false))
            }
            more.forEach { a ->
                column.addView(words(a.nombre, 17f, a.color ?: ink).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(26), 0, dp(26), 0); setOnClickListener { a.run() }
                }, LinearLayout.LayoutParams(-1, dp(44)))
            }
            return ScrollView(c).apply {
                background = glass(30); clipToOutline = true; isVerticalScrollBarEnabled = false
                addView(column, android.widget.FrameLayout.LayoutParams(dp(260), -2))
            }
        }
    }
}
