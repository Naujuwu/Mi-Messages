package com.mio.mensajes

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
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

private fun Context.text(value: String, size: Float, color: Int) = TextView(this).apply {
    text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER; includeFontPadding = false
}

// Tarjeta flotante de confirmación, abajo a la izquierda, como en iOS
fun deleteCard(c: Context, dark: Boolean, title: String, delete: () -> Unit): View {
    val card = FrameLayout(c).apply {
        isClickable = true; elevation = c.px(12).toFloat()
        setPadding(c.px(16), c.px(16), c.px(16), c.px(16))
        background = c.shape(if (dark) Color.rgb(32, 32, 33) else Color.rgb(245, 245, 247), 40).apply {
            setStroke(c.px(1), if (dark) Color.argb(35, 255, 255, 255) else Color.argb(25, 0, 0, 0))
        }
    }
    val button = c.text(title, 17f, if (dark) Color.rgb(255, 105, 97) else Color.rgb(255, 59, 48)).apply {
        typeface = Typeface.DEFAULT_BOLD
        background = c.shape(if (dark) Color.rgb(61, 61, 62) else Color.rgb(228, 228, 232), 26)
        setOnClickListener { delete() }
    }
    card.addView(button, FrameLayout.LayoutParams(-1, c.px(50)))
    return card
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
    private val dim = Color.rgb(142, 142, 147)
    private val fg = if (dark) Color.WHITE else Color.BLACK
    private var items: List<String> = emptyList()
    private var tab = 2
    private var editing = false
    private val editButton = c.text("EDITAR", 13f, dim).apply {
        typeface = Typeface.DEFAULT_BOLD
        background = c.shape(Color.argb(50, 142, 142, 147), 14)
        setOnClickListener { editing = !editing; select(1) }
    }

    private val stickers = ("❤️ 😍 🥰 😘 😂 🤣 🥳 😎 🤩 😭 🥺 😡 👍 👎 👏 🙏 💪 🔥 🎉 🎂 🌹 💐 ⭐ 💯 " +
        "💔 💕 ✨ 🎁 🍕 ☕ 🌈 ☀️").split(" ")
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
            if (value.startsWith("/")) return FrameLayout(c).apply {
                layoutParams = AbsListView.LayoutParams(-1, c.px(76))
                addView(ImageView(c).apply { setImageBitmap(BitmapFactory.decodeFile(value)) }, FrameLayout.LayoutParams(-1, -1))
                if (editing) addView(c.text("✕", 13f, Color.WHITE).apply { background = c.shape(Color.GRAY, 11) },
                    FrameLayout.LayoutParams(c.px(22), c.px(22), Gravity.TOP or Gravity.END))
            }
            val view = old as? TextView ?: c.text("", 34f, Color.BLACK)
            view.text = if (editing && value != "＋" && value != "↺") "$value✕" else value
            view.setTextColor(fg)
            view.textSize = if (editing) 30f else if (tab == 1 || tab == 3) 46f else 34f
            view.layoutParams = AbsListView.LayoutParams(-1, c.px(if (tab == 1 || tab == 3) 76 else 58))
            // Los memojis van sobre un círculo de color
            view.background = if (tab == 3) c.shape(circle(i), 38) else null
            return view
        }
    }
    private val grid = GridView(c).apply {
        adapter = this@StickerPanel.adapter; isVerticalScrollBarEnabled = false
        verticalSpacing = c.px(4); horizontalSpacing = c.px(4)
        setOnItemClickListener { _, _, i, _ ->
            val value = items[i]
            if (editing) remove(value)
            else if (tab == 1 || tab == 3) sendSticker(value, if (tab == 3) circle(i) else null)
            else insert(value)
        }
    }

    init {
        orientation = VERTICAL; isClickable = true
        setPadding(c.px(10), c.px(8), c.px(10), 0)
        background = c.shape(if (dark) Color.rgb(28, 28, 30) else Color.rgb(246, 246, 248), 34)
        clipToOutline = true
        val handle = View(c).apply { background = c.shape(Color.argb(110, 142, 142, 147), 3) }
        val top = FrameLayout(c).apply { setOnClickListener { close() } }
        top.addView(handle, FrameLayout.LayoutParams(c.px(38), c.px(5), Gravity.CENTER))
        addView(top, LayoutParams(-1, c.px(18)))
        listOf("🕘", "🏷️", "😀", "🐵").forEachIndexed { i, icon ->
            tabs.addView(c.text(icon, 22f, fg).apply { setOnClickListener { editing = false; select(i) } },
                LayoutParams(c.px(46), c.px(42)).apply { rightMargin = c.px(4) })
        }
        tabs.addView(editButton, LayoutParams(c.px(72), c.px(28)).apply { leftMargin = c.px(4) })
        addView(tabs, LayoutParams(-1, c.px(46)))
        addView(title)
        addView(grid, LayoutParams(-1, 0, 1f))
    }

    private fun circle(i: Int) = Color.HSVToColor(90, floatArrayOf(i * 47f % 360, 0.7f, 1f))
    private fun hidden() = prefs(c).getStringSet("hiddenStickers", emptySet())!!
    private fun mine() = File(c.filesDir, "stickers").listFiles()?.map { it.path }?.sortedDescending() ?: emptyList()

    // En modo editar: tocar quita el sticker, ＋ añade una foto y ↺ recupera los quitados
    private fun remove(value: String) {
        when {
            value == "＋" -> { addSticker(); return }
            value == "↺" -> prefs(c).edit().remove("hiddenStickers").apply()
            value.startsWith("/") -> File(value).delete()
            else -> prefs(c).edit().putStringSet("hiddenStickers", hidden() + value).apply()
        }
        select(1)
    }

    fun select(n: Int) {
        tab = n
        val all = groups()
        items = when (n) {
            0 -> all[0].second
            1 -> mine() + (stickers - hidden()).let { if (editing) listOf("＋", "↺") + it else it }
            2 -> all.drop(1).flatMap { it.second }
            else -> memojis
        }
        title.text = listOf("FRECUENTES", "STICKERS", "EMOJIS", "MEMOJIS")[n]
        grid.numColumns = if (n == 1 || n == 3) 4 else 5
        editButton.visibility = if (n == 1) View.VISIBLE else View.GONE
        editButton.text = if (editing) "LISTO" else "EDITAR"
        for (i in 0 until 4) tabs.getChildAt(i).background =
            if (i == n) c.shape(Color.argb(60, 142, 142, 147), 14) else null
        grid.adapter = adapter
    }
}

// Bloques grises que ocupan el lugar del texto mientras carga
class Skeleton(c: Context, private val dark: Boolean, private val chat: Boolean, private val rows: Int) : View(c) {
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
        setMeasuredDimension(MeasureSpec.getSize(w), (rows * row * d).toInt())

    private fun bar(canvas: android.graphics.Canvas, x: Float, y: Float, w: Float, h: Float, r: Float) =
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint)

    override fun onDraw(canvas: android.graphics.Canvas) {
        paint.color = if (dark) Color.rgb(44, 44, 46) else Color.rgb(226, 226, 229)
        for (i in 0 until rows) {
            val y = (i * row + 8) * d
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
