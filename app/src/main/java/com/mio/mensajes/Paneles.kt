package com.mio.mensajes

import android.view.ViewConfiguration
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

private fun Context.px(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun Context.shape(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color); cornerRadius = px(radius).toFloat()
}

// Forma de los iconos de iMessage, calcada de la plantilla de Apple (4:3)
private class IconOval(color: Int, line: Float = 0f) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        // Con grosor se dibuja solo el borde
        if (line > 0f) { style = android.graphics.Paint.Style.STROKE; strokeWidth = line }
    }
    private val path = android.graphics.Path()
    // Un cuarto del contorno (x, y de 0 a 1), del costado hacia arriba; los otros tres son su espejo
    private val quarter = floatArrayOf(1f, 0f, .996f, .1f, .984f, .2f, .97f, .3f, .945f, .4f, .912f, .5f, .864f, .6f,
        .802f, .7f, .738f, .78f, .663f, .85f, .591f, .9f, .509f, .94f, .432f, .97f, .348f, .99f, .25f, 1f)
    override fun onBoundsChange(b: android.graphics.Rect) {
        path.rewind()
        val points = quarter.toList().chunked(2)
        val contour = points.map { it[0] to it[1] } + points.reversed().map { -it[0] to it[1] } +
            points.map { -it[0] to -it[1] } + points.reversed().map { it[0] to -it[1] }
        contour.forEachIndexed { i, (x, y) ->
            val px = b.exactCenterX() + x * b.width() / 2f
            val py = b.exactCenterY() - y * b.height() / 2f
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }
    override fun draw(canvas: android.graphics.Canvas) = canvas.drawPath(path, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

private fun Context.text(value: String, size: Float, color: Int) = TextView(this).apply {
    text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER; includeFontPadding = false
}

// Tarjeta flotante de confirmación, abajo a la izquierda, como en iOS
fun deleteCard(c: Context, dark: Boolean, title: String, delete: () -> Unit): View {
    val card = FrameLayout(c).apply {
        isClickable = true
        setPadding(c.px(16), c.px(16), c.px(16), c.px(16))
        background = LiquidGlass(c.resources.displayMetrics.density, dark, 40, blur = BLUR_PANEL)
    }
    val button = c.text(title, 17f, if (dark) Color.rgb(255, 105, 97) else Color.rgb(255, 59, 48)).apply {
        typeface = Typeface.DEFAULT_BOLD
        background = LiquidGlass(c.resources.displayMetrics.density, dark, 26,
            if (dark) Color.argb(150, 58, 60, 66) else Color.argb(170, 225, 225, 232))
        setOnClickListener { delete() }
    }
    card.addView(button, FrameLayout.LayoutParams(-1, c.px(50)))
    return card
}

// Arrastre de un sticker desde el panel hasta una burbuja
interface StickerDrag {
    fun move(x: Float, y: Float)
    fun end(x: Float, y: Float, cancelled: Boolean)
}

// Panel inferior con pestañas: recientes, stickers, emojis y memojis
class StickerPanel(
    private val c: Context,
    private val dark: Boolean,
    private val groups: () -> List<Pair<String, List<String>>>,
    private val insert: (String) -> Unit,
    private val sendSticker: (String, Int?) -> Unit,
    private val addSticker: () -> Unit,
    private val close: () -> Unit
) : LinearLayout(c) {
    private val dim = if (dark) Color.argb(190, 255, 255, 255) else Color.argb(170, 0, 0, 0)
    private val fg = if (dark) Color.WHITE else Color.BLACK
    private var items: List<String> = emptyList()
    private var tab = 2
    // Los packs solo aparecen en chats con alguien que usa Mio Network
    var mio = false
        set(value) {
            if (field == value) return
            field = value
            if (!value && tab >= 4) tab = 2
            arrangeTabs()
            if (items.isNotEmpty()) select(tab)
        }
    var importPacks: () -> Unit = {}
    private var editing = false
    var dragFactory: ((String, Int?) -> StickerDrag)? = null
    var used: (String) -> Unit = {}
    private var moving: String? = null
    private var closeEditor: (() -> Unit)? = null
    private val editButton = c.text(tx("EDITAR", "EDIT"), 13f, dim).apply {
        typeface = Typeface.DEFAULT_BOLD
        background = c.shape(Color.argb(50, 142, 142, 147), 14)
        setOnClickListener { editing = !editing; if (editing) showOrder() else select(tab) }
    }

    private val memojis = ("🐵 🐶 🐱 🐭 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐔 🐧 🦄 🐙 🦖 🦈 🦉 🐺 " +
        "👽 🤖 👻 💀 💩 🤠 🥷 🧙 🧑‍🚀 🦸").split(" ")

    private val title = c.text("", 13f, dim).apply {
        gravity = Gravity.START; typeface = Typeface.DEFAULT_BOLD
        setPadding(c.px(10), c.px(8), 0, c.px(6))
    }
    private val tabs = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val value = items[i]
            // Encabezado de sección y huecos que completan sus filas
            if (value.startsWith("§") || value == "") return object : View(c) {
                private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = dim; typeface = Typeface.DEFAULT_BOLD
                    textSize = 13f * resources.displayMetrics.scaledDensity
                }
                override fun onDraw(canvas: android.graphics.Canvas) {
                    if (value != "") canvas.drawText(value.drop(1), c.px(10).toFloat(), height - c.px(10).toFloat(), paint)
                }
            }.apply { layoutParams = AbsListView.LayoutParams(-1, c.px(36)) }
            if (value.startsWith("/") && Packs.isPack(c, value)) return FrameLayout(c).apply {
                layoutParams = AbsListView.LayoutParams(-1, c.px(if (tab == 0) 58 else 96))
                setPadding(c.px(6), c.px(6), c.px(6), c.px(6))
                addView(ImageView(c).apply { setImageDrawable(Packs.drawable(value)) }, FrameLayout.LayoutParams(-1, -1))
            }
            if (value.startsWith("/")) return FrameLayout(c).apply {
                layoutParams = AbsListView.LayoutParams(-1, c.px(if (tab == 0) 58 else 112))
                setPadding(c.px(6), c.px(6), c.px(6), c.px(6))
                addView(ImageView(c).apply { setImageBitmap(BitmapFactory.decodeFile(value)) }, FrameLayout.LayoutParams(-1, -1))
                if (editing && tab == 1) addView(Icon(c, "minus", Color.WHITE).apply { background = c.shape(Color.GRAY, 11) },
                    FrameLayout.LayoutParams(c.px(22), c.px(22), Gravity.TOP or Gravity.END))
            }
            // El botón + usa vistas propias: nunca toca una casilla reciclada
            if (value == "＋") return FrameLayout(c).apply {
                layoutParams = AbsListView.LayoutParams(-1, c.px(112))
                addView(AddSign(c), FrameLayout.LayoutParams(c.px(84), c.px(84), Gravity.CENTER))
                getChildAt(0).background = c.shape(Color.argb(if (dark) 70 else 30, 120, 120, 128), 22)
            }
            val view = old as? TextView ?: c.text("", 34f, Color.BLACK)
            view.text = value
            view.setTextColor(fg)
            view.textSize = if (tab == 1 || tab == 3) 46f else 34f
            view.layoutParams = AbsListView.LayoutParams(-1, c.px(if (tab == 1 || tab == 3) 76 else 58))
            // Los memojis van sobre un círculo de color
            view.background = if (tab == 3) c.shape(circle(i), 38) else null
            return view
        }
    }
    private val grid = GridView(c).apply {
        adapter = this@StickerPanel.adapter; isVerticalScrollBarEnabled = false
        verticalSpacing = c.px(4); horizontalSpacing = c.px(4)
        clipChildren = false // los encabezados ocupan toda la fila
        setOnItemClickListener { _, _, i, _ ->
            val value = items[i]
            if (value == "" || value.startsWith("§")) return@setOnItemClickListener
            if (value == "＋") addSticker()
            else if (moving != null && tab == 1) {
                // Reordenar: el sticker elegido pasa al lugar tocado
                val order = mine().toMutableList()
                val to = order.indexOf(value)
                if (to >= 0 && order.remove(moving)) { order.add(to, moving!!); saveOrder(order) }
                moving = null; select(1)
            }
            else if (tab == 1 || tab == 3 || tab >= 4 || value.startsWith("/")) sendSticker(value, if (tab == 3) circle(i) else null)
            else insert(value)
        }
    }

    private val sections = listOf(tx("SMILEYS Y PERSONAS", "SMILEYS & PEOPLE"), tx("ANIMALES Y NATURALEZA", "ANIMALS & NATURE"), tx("COMIDA Y BEBIDA", "FOOD & DRINK"),
        tx("ACTIVIDAD", "ACTIVITY"), tx("VIAJES Y LUGARES", "TRAVEL & PLACES"), tx("OBJETOS", "OBJECTS"), tx("SÍMBOLOS", "SYMBOLS"), tx("BANDERAS", "FLAGS"))
    private val names = listOf("Recientes".tr, "Stickers", "Emojis", "Memojis")
    private val list = LinearLayout(c).apply { orientation = VERTICAL; visibility = View.GONE }

    private fun order(): MutableList<Int> {
        val saved = prefs(c).getString("tabOrder", "")!!.split(",").mapNotNull { it.toIntOrNull() }
        return (saved + listOf(0, 1, 2, 3)).filter { it in 0..3 }.distinct().toMutableList()
    }

    private fun arrangeTabs() {
        tabs.removeAllViews()
        order().forEach { i ->
            tabs.addView(TabIcon(c, i, fg).apply { tag = i; setOnClickListener { editing = false; select(i) } },
                LayoutParams(c.px(44), c.px(44)).apply { rightMargin = c.px(6) })
        }
        if (mio) {
            Packs.all(c).forEachIndexed { n, pack ->
                tabs.addView(ImageView(c).apply {
                    tag = 4 + n
                    setPadding(c.px(10), c.px(5), c.px(10), c.px(5))
                    setImageBitmap(BitmapFactory.decodeFile(Packs.stickers(pack)[0]))
                    setOnClickListener { editing = false; select(4 + n) }
                    setOnLongClickListener {
                        iosAlert(c, dark, tx("¿Eliminar este pack?", "Delete this pack?"), null, listOf(
                            Choice(tx("Eliminar", "Delete"), Color.rgb(255, 69, 58)) {
                                pack.deleteRecursively(); arrangeTabs(); select(2)
                            }, Choice(tx("Cancelar", "Cancel"))))
                        true
                    }
                }, LayoutParams(c.px(52), c.px(39)).apply { rightMargin = c.px(6) })
            }
            tabs.addView(Icon(c, "plus", dim, 20f).apply {
                setOnClickListener { importPacks() }
            }, LayoutParams(c.px(44), c.px(44)))
        }
        tabs.addView(editButton, LayoutParams(c.px(72), c.px(28)).apply { leftMargin = c.px(4) })
        mark()
    }

    // La sección elegida lleva el icono en negro (blanco en modo oscuro) sobre un cuadro gris
    private fun mark() {
        for (i in 0 until tabs.childCount) tabs.getChildAt(i).takeIf { it.tag is Int }?.let {
            it.isSelected = it.tag == tab
            // Los packs llevan su óvalo blanco sólido; el elegido suma dentro el mismo óvalo, reducido, en gris
            it.background = if (it.tag as Int >= 4) android.graphics.drawable.LayerDrawable(listOfNotNull(
                IconOval(Color.WHITE),
                if (it.isSelected) IconOval(Color.rgb(142, 142, 147), c.px(2).toFloat()) else null).toTypedArray()).apply {
                    if (numberOfLayers > 1) c.px(3).let { gap -> setLayerInset(1, gap, gap, gap, gap) }
                    setPadding(c.px(10), c.px(5), c.px(10), c.px(5))
                }
            else if (it.isSelected) c.shape(Color.argb(if (dark) 80 else 36, 120, 120, 128), 14) else null
        }
    }

    // Lista para cambiar el orden arrastrando cada fila
    private fun showOrder() {
        list.removeAllViews()
        val h = c.px(56)
        order().forEach { i ->
            val row = LinearLayout(c).apply { tag = i; gravity = Gravity.CENTER_VERTICAL; setPadding(c.px(14), 0, c.px(14), 0) }
            row.addView(TabIcon(c, i, fg).apply { isSelected = true }, LayoutParams(c.px(40), c.px(40)))
            row.addView(c.text(names[i], 17f, fg).apply { gravity = Gravity.START; setPadding(c.px(10), 0, 0, 0) }, LayoutParams(0, -2, 1f))
            row.addView(Icon(c, "line_3_horizontal", dim, 20f), LayoutParams(c.px(32), c.px(32)))
            var start = 0f
            row.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { start = e.rawY; v.elevation = c.px(6).toFloat(); v.parent.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_MOVE -> {
                        val at = list.indexOfChild(v)
                        val dy = e.rawY - start
                        val next = if (dy > h * 0.6f) at + 1 else if (dy < -h * 0.6f) at - 1 else at
                        if (next != at && next in 0 until list.childCount) {
                            // Se mueve la vecina para no interrumpir el arrastre
                            val other = list.getChildAt(next)
                            list.removeView(other); list.addView(other, at)
                            start += (next - at) * h
                        }
                        v.translationY = e.rawY - start
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().translationY(0f).setDuration(150).start(); v.elevation = 0f
                        val saved = (0 until list.childCount).joinToString(",") { "${list.getChildAt(it).tag}" }
                        prefs(c).edit().putString("tabOrder", saved).apply()
                        arrangeTabs()
                    }
                }
                true
            }
            list.addView(row, LayoutParams(-1, h))
        }
        title.text = tx("ORDEN DE LAS SECCIONES", "SECTION ORDER")
        title.visibility = View.VISIBLE
        editButton.text = tx("LISTO", "DONE")
        grid.visibility = View.GONE; list.visibility = View.VISIBLE
    }

    init {
        orientation = VERTICAL; isClickable = true
        setPadding(c.px(10), c.px(8), c.px(10), 0)
        clipToOutline = true
        val handle = View(c).apply { background = c.shape(Color.argb(110, 142, 142, 147), 3) }
        val top = FrameLayout(c).apply { setOnClickListener { close() } }
        stretchable(this, top, resources.displayMetrics.heightPixels * 7 / 10, close)
        top.addView(handle, FrameLayout.LayoutParams(c.px(38), c.px(5), Gravity.CENTER))
        addView(top, LayoutParams(-1, c.px(24)))
        arrangeTabs()
        editButton.background = c.shape(Color.argb(40, 142, 142, 147), 14)
        editButton.gravity = Gravity.CENTER
        // Con muchos packs la barra se desliza hacia los lados
        addView(android.widget.HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false; addView(tabs, FrameLayout.LayoutParams(-2, -1))
        }, LayoutParams(-1, c.px(46)))
        addView(title)
        addView(grid, LayoutParams(-1, 0, 1f))
        addView(list, LayoutParams(-1, 0, 1f))
        // Mantener presionado arrastra; soltar un sticker propio sin moverlo lo borra
        var drag: StickerDrag? = null
        var held = ""
        var x = 0f
        var y = 0f
        var fromX = 0f
        var fromY = 0f
        grid.setOnTouchListener { _, e ->
            x = e.rawX; y = e.rawY
            val d = drag ?: return@setOnTouchListener false
            if (e.actionMasked == MotionEvent.ACTION_MOVE) d.move(x, y)
            else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                drag = null; grid.isPressed = false
                val still = Math.hypot((x - fromX).toDouble(), (y - fromY).toDouble()) <
                    ViewConfiguration.get(c).scaledTouchSlop * 2
                val at = IntArray(2); getLocationOnScreen(at)
                // Soltar sin mover o dentro del panel no pone nada
                val cancelled = still || y >= at[1] || e.actionMasked == MotionEvent.ACTION_CANCEL
                d.end(x, y, cancelled)
                if (!cancelled) used(held)
                val path = held
                if (still && e.actionMasked == MotionEvent.ACTION_UP && path.startsWith("/") && tab == 1)
                    bubble(grid.getChildAt(items.indexOf(path) - grid.firstVisiblePosition) ?: grid, path)
            }
            true
        }
        grid.setOnItemLongClickListener { _, _, i, _ ->
            val value = items[i]
            val begin = dragFactory
            if (value == "＋" || value == "" || value.startsWith("§") || begin == null) false
            else {
                grid.parent.requestDisallowInterceptTouchEvent(true)
                held = value; fromX = x; fromY = y
                drag = begin(value, if (tab == 3) circle(i) else null).also { it.move(x, y) }
                true
            }
        }
    }

    private fun circle(i: Int) = Color.HSVToColor(90, floatArrayOf(i * 47f % 360, 0.7f, 1f))
    // Los nuevos van primero; los demás según el orden guardado
    private fun mine(): List<String> {
        val all = File(c.filesDir, "stickers").listFiles()?.map { it.path }?.sortedDescending() ?: emptyList()
        val order = prefs(c).getString("stickerOrder", "")!!.split("\n")
        return all.sortedBy { order.indexOf(it) }
    }

    private fun saveOrder(order: List<String>) =
        prefs(c).edit().putString("stickerOrder", order.joinToString("\n")).apply()

    // Burbuja oscura sobre el sticker: reordenar, añadir efecto o eliminar
    private fun bubble(anchor: View, path: String) {
        lateinit var window: android.widget.PopupWindow
        val row = BarraTexto.pildora(c, listOf<Triple<String, Int?, () -> Unit>>(
            Triple("Reordenar".tr, null) { window.dismiss(); moving = path; title.text = "TOCA EL NUEVO LUGAR" },
            Triple("Añadir efecto".tr, null) { window.dismiss(); effectEditor(path) },
            Triple("Eliminar".tr, Color.rgb(255, 69, 58)) { window.dismiss(); File(path).delete(); select(1) }))
        row.measure(0, 0)
        window = android.widget.PopupWindow(row, row.measuredWidth, row.measuredHeight, false)
        window.isOutsideTouchable = true
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        val at = IntArray(2); anchor.getLocationInWindow(at)
        val x = (at[0] + anchor.width / 2 - row.measuredWidth / 2)
            .coerceIn(c.px(8), maxOf(c.px(8), rootView.width - row.measuredWidth - c.px(8)))
        window.showAtLocation(this, Gravity.NO_GRAVITY, x, at[1] - c.px(52))
    }

    // Pantalla de efectos: el sticker en grande y las opciones debajo
    private fun effectEditor(path: String) {
        val source = BitmapFactory.decodeFile(path) ?: return
        val names = listOf("Original", "Contorno".tr, "Cómic".tr, "Inflado".tr, "Brillante".tr)
        val results = names.map { effect(source, it) }
        var chosen = 0
        val preview = ImageView(c).apply { setImageBitmap(source) }
        val cells = LinearLayout(c)
        fun mark() {
            for (i in 0 until cells.childCount) (cells.getChildAt(i) as LinearLayout).let {
                it.getChildAt(0).background = if (i == chosen) c.shape(Color.rgb(44, 44, 46), 14) else null
                (it.getChildAt(1) as android.widget.TextView).setTextColor(if (i == chosen) Color.WHITE else Color.GRAY)
            }
        }
        names.forEachIndexed { i, name ->
            cells.addView(LinearLayout(c).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(ImageView(c).apply { setImageBitmap(results[i]); setPadding(c.px(8), c.px(8), c.px(8), c.px(8)) },
                    LayoutParams(c.px(64), c.px(64)))
                addView(c.text(name, 13f, Color.GRAY).apply { gravity = Gravity.CENTER; setPadding(0, c.px(6), 0, 0) })
                setOnClickListener { chosen = i; preview.setImageBitmap(results[i]); mark() }
            }, LayoutParams(c.px(76), -2))
        }
        mark()
        fun button(name: String, run: () -> Unit) = c.text(name, 16f, Color.WHITE).apply {
            setPadding(c.px(16), c.px(4), c.px(16), c.px(8)); setOnClickListener { run() }
        }
        val screen = LinearLayout(c).apply {
            orientation = VERTICAL; isClickable = true
            addView(LinearLayout(c).apply {
                addView(button("Cancelar".tr) { closeEditor?.invoke() })
                addView(View(c), LayoutParams(0, 1, 1f))
                addView(button("Listo".tr) {
                    closeEditor?.invoke()
                    if (chosen != 0) {
                        File(File(c.filesDir, "stickers"), "${System.currentTimeMillis()}.png").outputStream()
                            .use { results[chosen].compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        select(1)
                    }
                })
            }, LayoutParams(-1, -2))
            addView(preview, LayoutParams(-1, 0, 1f).apply { setMargins(c.px(24), c.px(4), c.px(24), c.px(8)) })
            addView(android.widget.HorizontalScrollView(c).apply { isFillViewport = true; addView(cells.apply { gravity = Gravity.CENTER }) },
                LayoutParams(-1, -2).apply { bottomMargin = c.px(10) })
        }
        // El editor ocupa el propio panel, en lugar de la lista de stickers
        val hidden = (0 until childCount).map { getChildAt(it) }.map { it to it.visibility }
        hidden.forEach { (view, _) -> if (view !== getChildAt(0)) view.visibility = View.GONE }
        addView(screen, LayoutParams(-1, 0, 1f))
        closeEditor = {
            closeEditor = null
            removeView(screen)
            hidden.forEach { (view, was) -> view.visibility = was }
        }
    }

    private fun effect(source: android.graphics.Bitmap, name: String): android.graphics.Bitmap {
        if (name == "Original") return source
        val side = maxOf(source.width, source.height)
        val edge = maxOf(6, side / 18)
        val out = android.graphics.Bitmap.createBitmap(source.width + edge * 2, source.height + edge * 2,
            android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val at = edge.toFloat()
        if (name == "Contorno".tr || name == "Brillante".tr) {
            paint.colorFilter = android.graphics.PorterDuffColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
            for (i in 0 until 32) {
                val angle = i * Math.PI / 16
                canvas.drawBitmap(source, at + (Math.cos(angle) * edge * 0.8).toFloat(), at + (Math.sin(angle) * edge * 0.8).toFloat(), paint)
            }
            paint.colorFilter = null
        }
        if (name == "Inflado".tr) {
            // Sombra suave bajo la figura
            val offset = IntArray(2)
            val blur = android.graphics.Paint().apply {
                maskFilter = android.graphics.BlurMaskFilter(edge * 0.6f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            val shadow = source.extractAlpha(blur, offset)
            paint.color = Color.argb(150, 0, 0, 0)
            canvas.drawBitmap(shadow, at + offset[0], at + offset[1] + edge * 0.5f, paint)
            paint.color = Color.WHITE
        }
        if (name == "Cómic".tr) paint.colorFilter = android.graphics.ColorMatrixColorFilter(
            android.graphics.ColorMatrix().apply { setSaturation(1.5f) })
        canvas.drawBitmap(source, at, at, paint)
        paint.colorFilter = null
        if (name == "Cómic".tr) {
            val pixels = IntArray(out.width * out.height)
            out.getPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
            fun step(v: Int) = (v + 32) / 64 * 255 / 4
            for (i in pixels.indices) {
                val v = pixels[i]
                pixels[i] = Color.argb(Color.alpha(v), step(Color.red(v)), step(Color.green(v)), step(Color.blue(v)))
            }
            out.setPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
        }
        if (name == "Inflado".tr || name == "Brillante".tr) {
            // Reflejos de luz solo sobre la figura
            val clear = Color.argb(0, 255, 255, 255)
            val colors = if (name == "Inflado".tr) intArrayOf(Color.argb(140, 255, 255, 255), clear, Color.argb(70, 0, 0, 0))
                else intArrayOf(clear, Color.argb(110, 120, 220, 255), Color.argb(170, 255, 255, 255),
                    Color.argb(110, 255, 150, 220), clear)
            paint.shader = android.graphics.LinearGradient(0f, 0f, if (name == "Inflado".tr) 0f else out.width.toFloat(),
                out.height.toFloat(), colors, null, android.graphics.Shader.TileMode.CLAMP)
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP)
            canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        }
        return out
    }

    fun select(n: Int) {
        closeEditor?.invoke()
        tab = n; editing = false
        list.visibility = View.GONE; grid.visibility = View.VISIBLE
        val all = groups()
        items = when (n) {
            0 -> prefs(c).getString("recent", null)?.split(" ")
                ?.filter { it.isNotEmpty() && (!it.startsWith("/") || (File(it).exists() && (mio || !Packs.isPack(c, it)))) } ?: all[0].second
            1 -> listOf("＋") + mine()
            2 -> all.drop(1).flatMapIndexed { i, group ->
                val gaps = (5 - group.second.size % 5) % 5
                listOf("§" + sections.getOrElse(i) { "" }) + List(4) { "" } + group.second + List(gaps) { "" }
            }
            3 -> memojis
            else -> Packs.all(c).getOrNull(n - 4)?.let { Packs.stickers(it) } ?: emptyList()
        }
        title.text = listOf(tx("FRECUENTES", "FREQUENTLY USED"), "STICKERS", "EMOJIS", "MEMOJIS").getOrElse(n) { "PACK" }
        title.visibility = if (n == 2) View.GONE else View.VISIBLE
        grid.numColumns = if (n == 1) 3 else if (n == 3 || n >= 4) 4 else 5
        editButton.text = tx("EDITAR", "EDIT")
        mark()
        grid.adapter = adapter
    }
}

// Mientras se arrastra un panel, los mensajes no se recolocan (evita el lag)
var stretching = false

// Arrastrar el asa estira el panel, como el de fotos; hacia abajo se cierra
fun stretchable(target: View, handle: View, big: Int, close: () -> Unit) {
    val slop = ViewConfiguration.get(target.context).scaledTouchSlop
    var small = 0
    var start = 0f
    var from = 0
    var lastY = 0f
    var lastTime = 0L
    var speed = 0f
    var moved = false
    var anim: android.animation.ValueAnimator? = null
    fun size(h: Int) { target.layoutParams = target.layoutParams.apply { height = maxOf(1, h) } }
    fun glide(to: Int, done: () -> Unit = {}) {
        anim = android.animation.ValueAnimator.ofInt(target.height, to).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { size(it.animatedValue as Int) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) {
                    stretching = false
                    target.invalidate()
                    if (!cancelled) done()
                }
            })
            stretching = true
            start()
        }
    }
    handle.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                if (small == 0) small = target.height
                start = e.rawY; from = target.height; lastY = e.rawY; lastTime = e.eventTime; speed = 0f; moved = false
                v.parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (Math.abs(e.rawY - start) > slop) moved = true
                if (moved) stretching = true
                if (moved) size((from + start - e.rawY).toInt().coerceAtMost(maxOf(big, small)))
                val time = e.eventTime - lastTime
                if (time > 0) { speed = (e.rawY - lastY) / time; lastY = e.rawY; lastTime = e.eventTime }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!moved) { if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick() }
                else {
                    val top = maxOf(big, small)
                    val landing = target.height - speed * 180
                    if (landing > (small + top) / 2) glide(top)
                    else if (landing > small * 0.6f) glide(small)
                    else glide(1) { close(); if (!target.isShown) size(small) }
                }
            }
        }
        true
    }
}

// Bloques grises que ocupan el lugar del texto mientras carga
class Skeleton(c: Context, private val dark: Boolean, private val chat: Boolean, private val rows: Int, private val pins: Int = 0) : View(c) {
    private val top get() = (pins + 2) / 3 * 136 * resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val row = if (chat) 58 else 84
    private val pulse = android.animation.ValueAnimator.ofFloat(1f, 0.45f).apply {
        duration = 700
        repeatCount = android.animation.ValueAnimator.INFINITE
        repeatMode = android.animation.ValueAnimator.REVERSE
        addUpdateListener { alpha = it.animatedValue as Float }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); pulse.start() }
    override fun onDetachedFromWindow() { pulse.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), (top + rows * row * d).toInt())

    private fun bar(canvas: android.graphics.Canvas, x: Float, y: Float, w: Float, h: Float, r: Float) =
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint)

    override fun onDraw(canvas: android.graphics.Canvas) {
        paint.color = if (dark) Color.rgb(44, 44, 46) else Color.rgb(226, 226, 229)
        for (i in 0 until pins) {
            val x = width / 3f * (i % 3 + 0.5f)
            val y = i / 3 * 136 * d
            canvas.drawCircle(x, y + 56 * d, 46 * d, paint)
            bar(canvas, x - 32 * d, y + 112 * d, 64 * d, 12 * d, 5 * d)
        }
        for (i in 0 until rows) {
            val y = top + (i * row + 8) * d
            if (chat) {
                val w = width * floatArrayOf(0.62f, 0.45f, 0.7f, 0.38f)[i % 4]
                bar(canvas, if (i % 3 == 1) width - w - 12 * d else 12 * d, y, w, 42 * d, 20 * d)
            } else {
                canvas.drawCircle(46 * d, y + 30 * d, 26 * d, paint)
                bar(canvas, 86 * d, y + 8 * d, width * 0.36f, 14 * d, 5 * d)
                bar(canvas, 86 * d, y + 32 * d, width * 0.62f, 12 * d, 5 * d)
                bar(canvas, 86 * d, y + 51 * d, width * 0.45f, 12 * d, 5 * d)
            }
        }
    }
}

// Iconos de las pestañas: 0 recientes, 1 stickers, 2 emojis, 3 memojis
class TabIcon(c: Context, private val kind: Int, private val color: Int) : View(c) {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; strokeWidth = 2.8f
    }
    private val line = android.graphics.Paint.Style.STROKE
    override fun onDraw(c: android.graphics.Canvas) {
        val u = minOf(width, height) / 40f
        c.translate((width - 40 * u) / 2, (height - 40 * u) / 2); c.scale(u, u)
        // Negro (o blanco) solo si está seleccionado; los demás en gris
        val tone = if (isSelected) color else Color.rgb(142, 142, 147)
        p.color = tone; p.style = line
        when (kind) {
            0 -> Glifos.draw(context, c, "clock", 20f, 20f, 24f, tone)
            1 -> { c.save(); c.scale(0.84f, 0.84f, 20f, 20f); c.drawPath(android.graphics.Path().apply {
                moveTo(32f, 20f); arcTo(8f, 8f, 32f, 32f, 0f, -270f, false)
                cubicTo(21f, 24f, 25f, 20f, 32f, 20f); lineTo(20f, 32f)
            }, p); c.restore() }
            2 -> Glifos.draw(context, c, "face_smiling", 20f, 20f, 24f, tone)
            else -> Glifos.draw(context, c, "memoji", 20f, 20f, 22f, tone)
        }
    }
}

// Signo "+" fino y gris del botón para añadir stickers
private class AddSign(c: Context) : View(c) {
    private val d = resources.displayMetrics.density
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(142, 142, 147); strokeWidth = 2.6f * d; strokeCap = android.graphics.Paint.Cap.ROUND
    }
    override fun onDraw(c: android.graphics.Canvas) {
        val x = width / 2f
        val y = height / 2f
        val half = 13 * d
        c.drawLine(x - half, y, x + half, y, p)
        c.drawLine(x, y - half, x, y + half, p)
    }
}

class Choice(val text: String, val color: Int? = null, val run: () -> Unit = {})

// Cuadro centrado estilo iOS, en lugar de los diálogos de Android
fun iosAlert(c: Context, dark: Boolean, title: String, body: View?, choices: List<Choice>,
    dim: Boolean = true) { // dim: panel más oscuro cuando detrás hay colores vivos
    val d = c.resources.displayMetrics.density
    fun px(v: Int) = (v * d).toInt()
    fun shape(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius * d }
    val fg = if (dark) Color.WHITE else Color.BLACK
    val dialog = android.app.Dialog(c)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    val card = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(16), px(18), px(16), px(16))
        background = LiquidGlass(d, dark, 34,
            if (!dim) glassTint(dark) else if (dark) Color.argb(225, 30, 31, 35)
            else Color.argb(232, 246, 246, 248), blur = BLUR_PANEL)
    }
    card.addView(TextView(c).apply {
        text = title; textSize = 17f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        setPadding(px(8), 0, px(8), px(6))
    })
    if (body != null) card.addView(body, LinearLayout.LayoutParams(-1, -2))
    choices.forEach { choice ->
        card.addView(TextView(c).apply {
            text = choice.text; textSize = 17f; setTextColor(choice.color ?: fg)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = LiquidGlass(d, dark, 24, if (dim && dark) Color.argb(110, 52, 54, 60)
                else if (dark) Color.argb(150, 58, 60, 66) else Color.argb(170, 225, 225, 232))
            setOnClickListener { dialog.dismiss(); choice.run() }
        }, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(8) })
    }
    dialog.setContentView(card)
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
    dialog.window?.setWindowAnimations(R.style.Suave)
    dialog.window?.frost(d)
    dialog.show()
    BarraTexto.watch(dialog.window?.decorView)
    dialog.window?.setLayout(minOf(px(300), c.resources.displayMetrics.widthPixels - px(48)), -2)
}
