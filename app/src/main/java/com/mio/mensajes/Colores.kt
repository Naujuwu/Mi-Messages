package com.mio.mensajes

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

// Selector de color estilo iOS: cuadrícula, espectro y controles
fun pickColor(a: Activity, dark: Boolean, initial: Int, done: (Int) -> Unit) {
    val d = a.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    val fg = if (dark) Color.WHITE else Color.BLACK
    val soft = if (dark) Color.argb(60, 140, 140, 150) else Color.argb(40, 100, 100, 110)
    var color = initial or (0xFF shl 24)
    fun shape(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
    fun text(t: String, size: Float) = TextView(a).apply { text = t; textSize = size; setTextColor(fg); gravity = Gravity.CENTER }

    val dialog = Dialog(a)
    val panel = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(20))
        background = LiquidGlass(d, dark, 32, blur = BLUR_PANEL)
    }
    val preview = View(a)
    val refresh = ArrayList<() -> Unit>()
    fun choose(value: Int) {
        color = value or (0xFF shl 24)
        preview.background = shape(color, 14)
        refresh.forEach { it() }
    }

    val head = FrameLayout(a)
    fun button(t: String, side: Int, run: () -> Unit) = head.addView(text(t, 16f).apply {
        background = LiquidGlass(d, dark, 20, soft); setPadding(dp(14), 0, dp(14), 0); minWidth = dp(40)
        setOnClickListener { run() }
    }, FrameLayout.LayoutParams(-2, dp(40), side))
    button("✕", Gravity.START) { dialog.dismiss() }
    head.addView(text("Colores".tr, 18f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD },
        FrameLayout.LayoutParams(-2, dp(40), Gravity.CENTER))
    button("Listo".tr, Gravity.END) { dialog.dismiss(); done(color and 0xFFFFFF) }
    panel.addView(head)

    val grid = ColorGrid(a) { choose(it) }
    val spectrum = Spectrum(a) { choose(it) }
    val sliders = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    listOf(tx("Rojo", "Red") to 16, tx("Verde", "Green") to 8, tx("Azul", "Blue") to 0).forEach { (name, shift) ->
        val title = text(name, 14f).apply { gravity = Gravity.START }
        val bar = SeekBar(a).apply { max = 255 }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) choose((color and (0xFF shl shift).inv()) or (value shl shift))
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        refresh.add {
            val value = (color shr shift) and 0xFF
            bar.progress = value; title.text = "$name  $value"
        }
        sliders.addView(title)
        sliders.addView(bar, LinearLayout.LayoutParams(-1, dp(52)))
    }

    val pages = listOf<View>(grid, spectrum, sliders)
    val body = FrameLayout(a).apply { pages.forEach { addView(it, FrameLayout.LayoutParams(-1, -1)) } }
    val tabs = LinearLayout(a).apply { background = LiquidGlass(d, dark, 20, soft); setPadding(dp(3), dp(3), dp(3), dp(3)) }
    fun select(n: Int) {
        pages.forEachIndexed { i, v -> v.visibility = if (i == n) View.VISIBLE else View.INVISIBLE }
        for (i in 0 until tabs.childCount) tabs.getChildAt(i).background =
            if (i == n) shape(if (dark) Color.rgb(99, 99, 102) else Color.WHITE, 17) else null
    }
    listOf("Cuadrícula".tr, "Espectro".tr, "Controles".tr).forEachIndexed { i, name ->
        tabs.addView(text(name, 14f).apply { setOnClickListener { select(i) } }, LinearLayout.LayoutParams(0, dp(34), 1f))
    }
    panel.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    panel.addView(body, LinearLayout.LayoutParams(-1, dp(280)).apply { topMargin = dp(14) })

    // Color actual y colores guardados
    val bottom = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    val saved = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    fun stored() = (prefs(a).getString("colors_saved", null) ?: "0,689407,3196249,16763904,16726832")
        .split(',').mapNotNull { it.toIntOrNull() }
    fun fill() {
        saved.removeAllViews()
        fun add(v: View) = saved.addView(v, LinearLayout.LayoutParams(dp(34), dp(34)).apply { leftMargin = dp(8) })
        stored().forEach { value ->
            add(View(a).apply {
                background = shape(value or (0xFF shl 24), 17).apply { setStroke(dp(1), soft) }
                setOnClickListener { choose(value) }
            })
        }
        add(text("+", 20f).apply {
            background = shape(soft, 17); includeFontPadding = false
            setOnClickListener {
                val list = (stored() - (color and 0xFFFFFF) + (color and 0xFFFFFF)).takeLast(5)
                prefs(a).edit().putString("colors_saved", list.joinToString(",")).apply()
                fill()
            }
        })
    }
    fill()
    bottom.addView(preview, LinearLayout.LayoutParams(dp(56), dp(56)))
    bottom.addView(saved, LinearLayout.LayoutParams(0, -2, 1f))
    panel.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

    select(0)
    choose(color)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    dialog.setContentView(panel)
    dialog.window?.let {
        it.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        it.setGravity(Gravity.BOTTOM)
        it.setWindowAnimations(R.style.Suave)
        it.frost(d)
    }
    dialog.show()
    BarraTexto.watch(dialog.window?.decorView)
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}

private abstract class Touchable(context: Context, private val pick: (Int) -> Unit) : View(context) {
    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) =
                o.setRoundRect(0, 0, v.width, v.height, 14 * resources.displayMetrics.density)
        }
    }
    abstract fun at(x: Float, y: Float): Int
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width > 0 && height > 0 && e.actionMasked != MotionEvent.ACTION_CANCEL)
            pick(at((e.x / width).coerceIn(0f, 0.999f), (e.y / height).coerceIn(0f, 0.999f)))
        return true
    }
}

private class ColorGrid(context: Context, pick: (Int) -> Unit) : Touchable(context, pick) {
    private val hues = floatArrayOf(195f, 220f, 255f, 280f, 335f, 5f, 22f, 40f, 50f, 58f, 66f, 100f)
    private val paint = Paint()
    private fun cell(column: Int, row: Int): Int {
        if (row == 0) { val g = 255 - column * 255 / 11; return Color.rgb(g, g, g) }
        val s = if (row <= 5) 1f else floatArrayOf(0.7f, 0.5f, 0.3f, 0.13f)[row - 6]
        val v = if (row <= 5) floatArrayOf(0.29f, 0.42f, 0.57f, 0.74f, 1f)[row - 1] else 1f
        return Color.HSVToColor(floatArrayOf(hues[column], s, v))
    }
    override fun at(x: Float, y: Float) = cell((x * 12).toInt(), (y * 10).toInt())
    override fun onDraw(c: Canvas) {
        for (column in 0 until 12) for (row in 0 until 10) {
            paint.color = cell(column, row)
            c.drawRect(width * column / 12f, height * row / 10f, width * (column + 1) / 12f, height * (row + 1) / 10f, paint)
        }
    }
}

private class Spectrum(context: Context, pick: (Int) -> Unit) : Touchable(context, pick) {
    private val paint = Paint()
    private val hues = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360, 1f, 1f)) }
    override fun at(x: Float, y: Float) = Color.HSVToColor(floatArrayOf(x * 360,
        if (y < 0.5f) y * 2 else 1f, if (y < 0.5f) 1f else 2 - y * 2))
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.shader = LinearGradient(0f, 0f, w, 0f, hues, null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = LinearGradient(0f, 0f, 0f, h,
            intArrayOf(Color.WHITE, 0x00FFFFFF, 0x00000000, Color.BLACK), floatArrayOf(0f, 0.5f, 0.5f, 1f),
            Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
    }
}
