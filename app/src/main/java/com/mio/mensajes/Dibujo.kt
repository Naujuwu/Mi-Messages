package com.mio.mensajes

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

private const val PENCIL = 0; private const val CRAYON = 1; private const val FOUNTAIN = 2
private const val MARKER = 3; private const val BRUSH = 4; private const val ERASER = 5

private class Stroke(val pen: Int, val color: Int, val size: Float) { val points = ArrayList<PointF>() }
// type: 0 imagen (sticker, texto, firma, figura), 1 lupa
private class Item(val type: Int, val image: Bitmap?, var x: Float, var y: Float, var scale: Float = 1f)

private class Lienzo(c: Context, private val back: Int) : View(c) {
    val d = resources.displayMetrics.density
    var pen = FOUNTAIN
    var color = if (back == Color.WHITE) Color.BLACK else Color.WHITE
    var level = 1f
    var changed: () -> Unit = {}
    // Los cristales de encima vuelven a capturar el lienzo cuando se pinta algo
    var moved: () -> Unit = {}
    private fun redraw() { invalidate(); moved() }
    private val done = ArrayList<Any>()
    private val undone = ArrayList<Any>()
    private var drawing: Stroke? = null
    private var held: Item? = null
    private var lx = 0f
    private var ly = 0f
    private val zoom = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            held?.let { it.scale = (it.scale * g.scaleFactor).coerceIn(0.3f, 5f) }
            return true
        }
    })
    // Grano para el lápiz de cera
    private val grain = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b ->
        val r = java.util.Random(7)
        for (x in 0 until 64) for (y in 0 until 64) b.setPixel(x, y, Color.argb(if (r.nextInt(10) < 3) 30 else 235, 255, 255, 255))
    }

    fun empty() = done.isEmpty()
    fun canRedo() = undone.isNotEmpty()
    fun undo() { done.removeLastOrNull()?.let { undone.add(it) }; redraw(); changed() }
    fun redo() { undone.removeLastOrNull()?.let { done.add(it) }; redraw(); changed() }
    private fun push(a: Any) { done.add(a); undone.clear(); changed() }
    fun add(image: Bitmap?, type: Int = 0) { push(Item(type, image, width / 2f, height / 2f)); redraw() }

    private fun stroke(c: Canvas, s: Stroke) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = s.color
        }
        val w = d * s.size * when (s.pen) { PENCIL -> 2f; CRAYON -> 14f; FOUNTAIN -> 5f; MARKER -> 20f; BRUSH -> 16f; else -> 26f }
        p.strokeWidth = w
        when (s.pen) {
            PENCIL -> p.alpha = 210
            MARKER -> { p.alpha = 100; p.strokeCap = Paint.Cap.SQUARE }
            CRAYON -> {
                p.shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                p.colorFilter = PorterDuffColorFilter(s.color, PorterDuff.Mode.SRC_IN)
            }
            BRUSH -> { p.alpha = 150; p.maskFilter = BlurMaskFilter(w / 3, BlurMaskFilter.Blur.NORMAL) }
            ERASER -> p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        val pts = s.points
        if (s.pen == FOUNTAIN) {
            // La pluma adelgaza al ir rápido
            var last = w
            for (i in 1 until pts.size) {
                val speed = Math.hypot((pts[i].x - pts[i - 1].x).toDouble(), (pts[i].y - pts[i - 1].y).toDouble()).toFloat()
                last = last * 0.7f + w * (1.3f - speed / (30 * d)).coerceIn(0.35f, 1.3f) * 0.3f
                p.strokeWidth = last
                c.drawLine(pts[i - 1].x, pts[i - 1].y, pts[i].x, pts[i].y, p)
            }
            return
        }
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y); lineTo(pts[0].x + 0.1f, pts[0].y)
            for (i in 1 until pts.size) quadTo(pts[i - 1].x, pts[i - 1].y, (pts[i].x + pts[i - 1].x) / 2, (pts[i].y + pts[i - 1].y) / 2)
        }
        c.drawPath(path, p)
    }

    private fun strokes(c: Canvas) {
        val layer = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        done.forEach { if (it is Stroke) stroke(c, it) }
        drawing?.let { stroke(c, it) }
        c.restoreToCount(layer)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(back)
        strokes(c)
        done.filterIsInstance<Item>().forEach { item ->
            val save = c.save()
            val image = item.image
            if (image != null) {
                c.translate(item.x, item.y); c.scale(item.scale, item.scale)
                c.drawBitmap(image, -image.width / 2f, -image.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                val r = 60 * d * item.scale
                c.clipPath(Path().apply { addCircle(item.x, item.y, r, Path.Direction.CW) })
                c.scale(2f, 2f, item.x, item.y)
                c.drawColor(back); strokes(c)
                c.restoreToCount(save)
                c.drawCircle(item.x, item.y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 4 * d; color = Color.GRAY })
                return@forEach
            }
            c.restoreToCount(save)
        }
    }

    private fun at(x: Float, y: Float) = done.filterIsInstance<Item>().lastOrNull {
        val w = (it.image?.width?.toFloat() ?: (120 * d)) * it.scale / 2
        val h = (it.image?.height?.toFloat() ?: (120 * d)) * it.scale / 2
        Math.abs(x - it.x) < w && Math.abs(y - it.y) < h
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lx = e.x; ly = e.y; held = at(e.x, e.y)
                if (held == null) drawing = Stroke(pen, color, level).apply { points.add(PointF(e.x, e.y)) }
            }
            MotionEvent.ACTION_MOVE -> {
                held?.let { if (!zoom.isInProgress && e.pointerCount == 1) { it.x += e.x - lx; it.y += e.y - ly } }
                drawing?.points?.add(PointF(e.x, e.y))
                lx = e.x; ly = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drawing?.let { push(it) }; drawing = null; held = null }
        }
        if (held != null) zoom.onTouchEvent(e)
        redraw()
        return true
    }

    fun result(): Bitmap {
        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(full))
        return full
    }
}

// Un instrumento de la bandeja: el elegido sobresale
private class Pluma(c: Context, private val kind: Int, private val dark: Boolean) : View(c) {
    var ink = Color.BLACK
    override fun onDraw(c: Canvas) {
        val u = width / 40f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun poly(color: Int, vararg v: Float) {
            p.color = color
            c.drawPath(Path().apply {
                moveTo(v[0] * u, v[1] * u)
                for (i in 2 until v.size step 2) lineTo(v[i] * u, v[i + 1] * u)
                close()
            }, p)
        }
        val body = if (dark) Color.rgb(205, 205, 210) else Color.rgb(236, 236, 240)
        val low = height / u
        poly(body, 9f, 34f, 31f, 34f, 31f, low, 9f, low)
        when (kind) {
            PENCIL -> { poly(Color.rgb(225, 225, 228), 9f, 34f, 17f, 14f, 23f, 14f, 31f, 34f); poly(ink, 17f, 14f, 20f, 5f, 23f, 14f) }
            CRAYON -> poly(ink, 10f, 34f, 10f, 24f, 16f, 22f, 20f, 6f, 24f, 22f, 30f, 24f, 30f, 34f)
            FOUNTAIN -> { poly(Color.rgb(140, 142, 148), 14f, 34f, 11f, 20f, 20f, 3f, 29f, 20f, 26f, 34f); poly(Color.DKGRAY, 19.3f, 5f, 20.7f, 5f, 20.7f, 22f, 19.3f, 22f) }
            MARKER -> { poly(body, 9f, 34f, 13f, 20f, 27f, 20f, 31f, 34f); poly(ink, 14f, 20f, 14f, 10f, 26f, 5f, 26f, 20f) }
            BRUSH -> { poly(Color.rgb(150, 150, 155), 13f, 34f, 14f, 22f, 26f, 22f, 27f, 34f); poly(ink, 14f, 22f, 16f, 14f, 20f, 3f, 24f, 14f, 26f, 22f) }
            ERASER -> poly(Color.rgb(240, 130, 140), 9f, 34f, 9f, 14f, 14f, 9f, 26f, 9f, 31f, 14f, 31f, 34f)
        }
        poly(ink, 9f, 46f, 31f, 46f, 31f, 51f, 9f, 51f)
    }
}

fun drawingScreen(c: Activity, dark: Boolean, done: (Bitmap) -> Unit) {
    val d = c.resources.displayMetrics.density
    fun px(v: Int) = (v * d).toInt()
    val fg = if (dark) Color.WHITE else Color.BLACK
    val dialog = Dialog(c, if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
    val pad = Lienzo(c, if (dark) Color.BLACK else Color.WHITE)
    fun glass(r: Int) = LiquidGlass(d, dark, r)
    fun text(t: String, size: Float, color: Int = fg) = TextView(c).apply {
        text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
    }
    val root = FrameLayout(c)
    var under = 0 // alto de la barra de navegación
    root.addView(pad, FrameLayout.LayoutParams(-1, -1))

    // Barra superior: cerrar, deshacer, rehacer y listo
    val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), px(10), px(16), 0) }
    val close = Icon(c, "x", fg, 20f).apply { background = glass(22); setOnClickListener { dialog.dismiss() } }
    top.addView(close, LinearLayout.LayoutParams(px(44), px(44)))
    top.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
    val history = LinearLayout(c).apply { background = glass(22) }
    val undo = Icon(c, "arrow_uturn_backward_circle", fg, 22f).apply { setOnClickListener { pad.undo() } }
    val redo = Icon(c, "arrow_uturn_forward_circle", fg, 22f).apply { setOnClickListener { pad.redo() } }
    history.addView(undo, LinearLayout.LayoutParams(px(48), px(44)))
    history.addView(redo, LinearLayout.LayoutParams(px(48), px(44)))
    top.addView(history)
    val ok = Icon(c, "check", Color.WHITE, 22f).apply {
        background = LiquidGlass(d, dark, 22, Color.argb(205, 10, 132, 255))
        setOnClickListener { if (!pad.empty()) done(pad.result()); dialog.dismiss() }
    }
    top.addView(ok, LinearLayout.LayoutParams(px(44), px(44)).apply { leftMargin = px(8) })
    root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
    pad.changed = { undo.alpha = if (pad.empty()) 0.3f else 1f; redo.alpha = if (pad.canRedo()) 1f else 0.3f }
    pad.changed()

    // Menú flotante de cristal sobre la bandeja
    fun popup(content: View, width: Int): PopupWindow {
        content.background = LiquidGlass(d, dark, 28, if (dark) Color.argb(165, 40, 40, 43) else Color.argb(185, 248, 248, 250))
        return PopupWindow(content, width, -2, true).apply {
            elevation = 12 * d
            showAtLocation(root, Gravity.BOTTOM or Gravity.END, px(16), under + px(114))
        }
    }

    val tray = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; background = glass(40); setPadding(px(14), 0, px(10), 0); clipToOutline = true }
    val pens = listOf(PENCIL, CRAYON, FOUNTAIN, MARKER, BRUSH, ERASER).map { Pluma(c, it, dark) }
    fun refresh() = pens.forEachIndexed { i, v ->
        v.ink = pad.color; v.translationY = if (i == pad.pen) 0f else 16 * d; v.invalidate()
    }
    pens.forEachIndexed { i, v ->
        v.setOnClickListener {
            if (pad.pen == i) {
                // Tocar otra vez el elegido cambia el grosor
                pad.level = if (pad.level >= 2f) 0.5f else pad.level * 2
                Toast.makeText(c, "Grosor: ".tr + if (pad.level < 1f) "fino" else if (pad.level > 1f) "grueso" else "medio", Toast.LENGTH_SHORT).show()
            }
            pad.pen = i; refresh()
        }
        tray.addView(v, LinearLayout.LayoutParams(0, px(78), 1f).apply { topMargin = px(14) })
    }
    val wheel = View(c).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; gradientType = GradientDrawable.SWEEP_GRADIENT
            colors = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)
        }
    }
    wheel.setOnClickListener {
        pickColor(c, dark, pad.color and 0xFFFFFF) { pad.color = it or (0xFF shl 24); refresh() }
    }
    tray.addView(wheel, LinearLayout.LayoutParams(px(32), px(32)).apply { leftMargin = px(8) })

    fun picture(w: Int, h: Int, draw: (Canvas, Paint) -> Unit): Bitmap {
        val b = Bitmap.createBitmap(px(w), px(h), Bitmap.Config.ARGB_8888)
        draw(Canvas(b), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pad.color; style = Paint.Style.STROKE; strokeWidth = 4 * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
        return b
    }
    fun stickers() {
        val files = java.io.File(c.filesDir, "stickers").listFiles()?.toList() ?: emptyList()
        if (files.isEmpty()) return Toast.makeText(c, "Aún no tienes stickers".tr, Toast.LENGTH_SHORT).show()
        val grid = GridLayout(c).apply { columnCount = 3; setPadding(px(10), px(10), px(10), px(10)) }
        var window: PopupWindow? = null
        files.forEach { file ->
            val image = BitmapFactory.decodeFile(file.path) ?: return@forEach
            grid.addView(ImageView(c).apply {
                setImageBitmap(image)
                setOnClickListener { pad.add(Bitmap.createScaledBitmap(image, px(120), px(120) * image.height / image.width, true)); window?.dismiss() }
            }, GridLayout.LayoutParams().apply { width = px(80); height = px(80); setMargins(px(4), px(4), px(4), px(4)) })
        }
        window = popup(ScrollView(c).apply { addView(grid) }, -2)
    }
    fun write() {
        val field = EditText(c).apply { hint = "Texto".tr; setTextColor(fg) }
        iosAlert(c, dark, "Agregar texto".tr, field, listOf(Choice("Agregar".tr) {
            val t = field.text.toString()
            if (t.isNotBlank()) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pad.color; textSize = 30 * d; typeface = Typeface.DEFAULT_BOLD }
                val b = Bitmap.createBitmap(p.measureText(t).toInt() + px(12), px(44), Bitmap.Config.ARGB_8888)
                Canvas(b).drawText(t, 6 * d, 33 * d, p)
                pad.add(b)
            }
        }, Choice("Cancelar".tr)))
    }
    fun sign() {
        val area = Lienzo(c, if (dark) Color.rgb(20, 20, 22) else Color.WHITE).apply { color = pad.color }
        val box = FrameLayout(c).apply { addView(area, FrameLayout.LayoutParams(-1, px(140))) }
        iosAlert(c, dark, "Firma".tr, box, listOf(Choice("Agregar".tr) {
            if (!area.empty()) pad.add(area.result())
        }, Choice("Cancelar".tr)))
    }
    fun shapes() = iosAlert(c, dark, "Agregar figura".tr, null, listOf(
        Choice("Cuadro".tr) { pad.add(picture(140, 140) { k, p -> k.drawRoundRect(4 * d, 4 * d, 136 * d, 136 * d, 8 * d, 8 * d, p) }) },
        Choice("Círculo".tr) { pad.add(picture(140, 140) { k, p -> k.drawCircle(70 * d, 70 * d, 66 * d, p) }) },
        Choice("Línea".tr) { pad.add(picture(160, 40) { k, p -> k.drawLine(4 * d, 20 * d, 156 * d, 20 * d, p) }) },
        Choice("Flecha".tr) { pad.add(picture(160, 40) { k, p ->
            k.drawLine(4 * d, 20 * d, 156 * d, 20 * d, p)
            k.drawLine(156 * d, 20 * d, 138 * d, 6 * d, p); k.drawLine(156 * d, 20 * d, 138 * d, 34 * d, p) }) },
        Choice("Cancelar".tr)))

    val plus = Icon(c, "plus", fg, 22f).apply {
        background = glass(20)
    }
    plus.setOnClickListener {
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(8), px(8), px(8), px(8)) }
        var window: PopupWindow? = null
        listOf<Triple<String, String, () -> Unit>>(
            Triple("sticker", "Agregar sticker".tr) { stickers() }, Triple("character_textbox", "Agregar texto".tr) { write() },
            Triple("signature", "Agregar firma".tr) { sign() }, Triple("square_on_circle", "Agregar figura".tr) { shapes() },
            Triple("character_magnify", "Agregar lupa".tr) { pad.add(null, 1) }
        ).forEach { (icon, name, run) ->
            list.addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, px(14), 0)
                addView(Icon(c, icon, fg), LinearLayout.LayoutParams(px(40), px(40)))
                addView(text(name, 17f).apply { setPadding(px(10), 0, 0, 0) })
                setOnClickListener { window?.dismiss(); run() }
            }, LinearLayout.LayoutParams(-1, px(48)))
        }
        window = popup(list, px(230))
    }
    tray.addView(plus, LinearLayout.LayoutParams(px(40), px(40)).apply { leftMargin = px(8) })
    root.addView(tray, FrameLayout.LayoutParams(-1, px(92), Gravity.BOTTOM).apply {
        leftMargin = px(16); rightMargin = px(16); bottomMargin = px(16)
    })
    refresh()
    dialog.setContentView(root)
    dialog.window?.setLayout(-1, -1)
    dialog.window?.setWindowAnimations(R.style.Suave)
    // El lienzo llega de borde a borde; solo los controles respetan las barras
    dialog.window?.let { w ->
        w.decorView.setPadding(0, 0, 0, 0)
        w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = Color.TRANSPARENT
        w.isStatusBarContrastEnforced = false
        w.isNavigationBarContrastEnforced = false
        w.attributes = w.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (!dark) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        w.decorView.systemUiVisibility = flags
        if (android.os.Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
    }
    root.setOnApplyWindowInsetsListener { _, insets ->
        val over: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            over = bars.top; under = bars.bottom
        } else {
            over = insets.systemWindowInsetTop; under = insets.systemWindowInsetBottom
        }
        (top.layoutParams as FrameLayout.LayoutParams).topMargin = over
        (tray.layoutParams as FrameLayout.LayoutParams).bottomMargin = under + px(10)
        top.requestLayout(); tray.requestLayout()
        insets
    }
    val glasses = listOf(close, history, ok, tray, plus)
    pad.moved = { glasses.forEach { it.background?.invalidateSelf() } }
    val behind = Lente.page
    Lente.page = java.lang.ref.WeakReference<View>(root)
    dialog.setOnDismissListener { Lente.page = behind }
    dialog.show()
    BarraTexto.watch(dialog.window?.decorView)
}
