package com.mio.mensajes

import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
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
    var onEnd: (() -> Unit)? = null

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
    }

    private class Modo(val text: TextView) : ActionMode.Callback {
        private var bar: PopupWindow? = null
        private var mode: ActionMode? = null
        private var open = false
        private val c get() = text.context
        private val dark get() = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        private val ink get() = if (dark) Color.WHITE else Color.BLACK
        private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()

        override fun onCreateActionMode(m: ActionMode, menu: Menu): Boolean {
            mode = m; open = false; menu.clear()
            text.post { draw() }
            return true
        }

        // El menú del sistema queda vacío: solo se ven los tiradores y esta barra
        override fun onPrepareActionMode(m: ActionMode, menu: Menu): Boolean {
            menu.clear(); text.post { draw() }
            return true
        }

        override fun onActionItemClicked(m: ActionMode, item: MenuItem) = false

        override fun onDestroyActionMode(m: ActionMode) {
            mode = null; hide()
            onEnd?.also { onEnd = null; it() }
        }

        private fun hide() { bar?.dismiss(); bar = null }
        private fun from() = minOf(text.selectionStart, text.selectionEnd).coerceAtLeast(0)
        private fun to() = maxOf(text.selectionStart, text.selectionEnd).coerceAtLeast(0)
        private fun chosen() = text.text.substring(from(), to())
        private fun close() { hide(); mode?.finish() }

        private fun go(i: Intent) {
            close()
            try { c.startActivity(i) } catch (e: Exception) {
                Toast.makeText(c, "No hay app para esto", Toast.LENGTH_SHORT).show()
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
                list.add(Accion("Correo") { go(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$found"))) })
            } else if (web.find()) {
                val found = web.group()
                list.add(Accion("Abrir enlace") {
                    go(Intent(Intent.ACTION_VIEW, Uri.parse(if ("://" in found) found else "https://$found")))
                })
            }
            if (phone != null && phone.count { it.isDigit() } in 7..15) {
                list.add(Accion("Llamar") { go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))) })
                list.add(Accion("Añadir contacto") {
                    go(Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/contact").putExtra("phone", phone))
                })
            }
            if (Regex("(?i)\\b(calle|carrera|cra|cll|avenida|av|diagonal|transversal)\\b\\.? *\\d").containsMatchIn(t))
                list.add(Accion("Ver en mapa") { go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(t)))) })
            if (Regex("(?i)(\\b\\d{1,2}:\\d{2}\\b|\\b\\d{1,2}/\\d{1,2}\\b|\\b(mañana|lunes|martes|miércoles|jueves|viernes|sábado|domingo)\\b)")
                    .containsMatchIn(t))
                list.add(Accion("Crear evento") {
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

        private fun draw() {
            hide()
            if (mode == null || !text.isAttachedToWindow || text.layout == null || blocked()) return
            val edit = text is EditText
            val selected = from() != to()
            val s = if (selected) chosen() else ""
            val main = ArrayList<Accion>()
            if (edit && selected) main.add(system("Cortar", "✂︎", android.R.id.cut))
            if (selected) main.add(system("Copiar", "⧉", android.R.id.copy))
            if (edit && c.getSystemService(ClipboardManager::class.java).hasPrimaryClip())
                main.add(system("Pegar", "📋", android.R.id.paste))
            if (to() - from() < text.length()) main.add(system("Seleccionar todo", "▣", android.R.id.selectAll, keep = true))
            val first = ArrayList<Accion>()
            if (selected) extras(text).forEach { (name, run) -> first.add(Accion(name) { hide(); run() }) }
            val more = ArrayList<Accion>()
            if (selected) {
                more.add(Accion("Compartir…") {
                    go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "Compartir"))
                })
                more.addAll(smart(s))
                more.add(Accion("Buscar") {
                    go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(s))))
                })
                more.addAll(apps(s))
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
            var y = top - height - dp(10)
            if (y < dp(40)) y = minOf(bottom + dp(36), screen.heightPixels - height - dp(40)).coerceAtLeast(dp(40))
            bar = PopupWindow(view, view.measuredWidth, height, false).apply {
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
                isClippingEnabled = false
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                showAtLocation(text, Gravity.NO_GRAVITY, ((text.rootView.width - view.measuredWidth) / 2).coerceAtLeast(0), y)
            }
        }

        private fun glass(radius: Int) = GradientDrawable().apply {
            setColor(if (dark) Color.argb(244, 34, 34, 36) else Color.argb(248, 250, 250, 252))
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), if (dark) Color.argb(60, 255, 255, 255) else Color.argb(30, 0, 0, 0))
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
                    addView(words(a.icono ?: "•", 22f).apply { gravity = Gravity.CENTER })
                    addView(words(a.nombre.replace("Seleccionar todo", "Todo"), 12f).apply { gravity = Gravity.CENTER })
                    setOnClickListener { a.run() }
                }, LinearLayout.LayoutParams(0, dp(58), 1f))
            }
            if (main.isNotEmpty()) { column.addView(top); column.addView(line(false)) }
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
