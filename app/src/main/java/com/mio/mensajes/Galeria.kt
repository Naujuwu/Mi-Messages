package com.mio.mensajes

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ContentUris
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.*
import android.view.animation.PathInterpolator
import android.widget.*
import java.util.concurrent.Executors

const val MAX_PICKS = 20
private val loader = Executors.newFixedThreadPool(3)
private val thumbs = LruCache<String, Bitmap>(80)

// Miniatura de una foto o video del teléfono (los videos terminan en "#video")
fun thumbnail(view: ImageView, item: String) {
    view.tag = item
    view.setImageBitmap(thumbs.get(item))
    if (thumbs.get(item) != null) return
    loader.execute {
        val bitmap = try {
            view.context.contentResolver.loadThumbnail(Uri.parse(item.substringBefore('#')), Size(400, 400), null)
        } catch (e: Exception) { null } ?: return@execute
        thumbs.put(item, bitmap)
        Handler(Looper.getMainLooper()).post { if (view.tag == item) view.setImageBitmap(bitmap) }
    }
}

class GalleryPanel(c: Context, private val picks: MutableList<String>, private val changed: () -> Unit,
    private val close: () -> Unit) : LinearLayout(c) {
    private val d = resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()
    private val screen = resources.displayMetrics.heightPixels
    private val small = minOf(px(340), screen / 2)
    private val big = screen * 7 / 10
    private var items = listOf<String>()
    private val times = HashMap<String, String>()

    private val header = FrameLayout(c).apply { visibility = View.GONE }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val tile = old as? Tile ?: Tile(context)
            tile.show(items[i])
            return tile
        }
    }

    private inner class Tile(c: Context) : FrameLayout(c) {
        private val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(58, 58, 60)) }
        private val shade = View(c).apply { setBackgroundColor(Color.argb(90, 0, 0, 0)) }
        private val time = TextView(c).apply { setTextColor(Color.WHITE); textSize = 12f; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
        private val badge = TextView(c).apply {
            setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.rgb(10, 132, 255)); setStroke(px(2), Color.WHITE)
            }
        }
        init {
            addView(image, LayoutParams(-1, -1)); addView(shade, LayoutParams(-1, -1))
            addView(time, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(px(6), 0, 0, px(5)) })
            addView(badge, LayoutParams(px(26), px(26), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(6), px(6)) })
        }
        fun show(item: String) {
            thumbnail(image, item)
            time.text = times[item] ?: ""
            val n = picks.indexOf(item)
            badge.text = "${n + 1}"
            badge.visibility = if (n < 0) View.GONE else View.VISIBLE
            shade.visibility = badge.visibility
        }
        // Cuadradas
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
    }

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(Color.rgb(28, 28, 30)); cornerRadius = px(34).toFloat() }
        clipToOutline = true
        val handle = FrameLayout(c)
        handle.addView(View(c).apply {
            background = GradientDrawable().apply { setColor(Color.argb(150, 160, 160, 168)); cornerRadius = px(3).toFloat() }
        }, FrameLayout.LayoutParams(px(58), px(5), Gravity.CENTER))
        var start = 0f
        var from = 0
        var lastY = 0f
        var lastTime = 0L
        var speed = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.cancel()
                    start = e.rawY; from = height; lastY = e.rawY; lastTime = e.eventTime; speed = 0f
                }
                // El panel sigue al dedo
                MotionEvent.ACTION_MOVE -> {
                    setHeight((from + start - e.rawY).toInt().coerceIn(1, big))
                    val time = e.eventTime - lastTime
                    if (time > 0) { speed = (e.rawY - lastY) / time; lastY = e.rawY; lastTime = e.eventTime }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Al soltar, se proyecta el impulso y se acomoda en la posición más cercana
                    val landing = height - speed * 180
                    val target = if (landing > (small + big) / 2) big else if (landing > small * 0.6f) small else 0
                    if (target == 0) glide(0) { close() } else glide(target)
                }
            }
            true
        }
        addView(handle, LayoutParams(-1, px(26)))
        header.addView(TextView(c).apply {
            text = "Selecciona hasta $MAX_PICKS"; setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(-1, -1))
        header.addView(TextView(c).apply {
            text = "✓"; setTextColor(Color.WHITE); textSize = 22f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(10, 132, 255)) }
            setOnClickListener { glide(small) }
        }, FrameLayout.LayoutParams(px(44), px(44), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = px(14) })
        addView(header, LayoutParams(-1, px(54)))
        addView(GridView(c).apply {
            numColumns = 3; horizontalSpacing = px(2); verticalSpacing = px(2); adapter = this@GalleryPanel.adapter
            setOnItemClickListener { _, _, i, _ ->
                val item = items[i]
                if (!picks.remove(item)) {
                    if (picks.size < MAX_PICKS) picks.add(item)
                    else Toast.makeText(context, "Máximo $MAX_PICKS", Toast.LENGTH_SHORT).show()
                }
                this@GalleryPanel.adapter.notifyDataSetChanged(); changed()
            }
        }, LayoutParams(-1, 0, 1f))
        load()
    }

    fun refresh() = adapter.notifyDataSetChanged()

    private var anim: ValueAnimator? = null

    private fun setHeight(h: Int) {
        // El encabezado aparece de forma gradual entre el tamaño chico y el grande
        val p = ((h - small).toFloat() / (big - small)).coerceIn(0f, 1f)
        header.visibility = if (p > 0f) View.VISIBLE else View.GONE
        header.alpha = p
        header.layoutParams = header.layoutParams.apply { height = (px(54) * p).toInt() }
        layoutParams = layoutParams.apply { height = maxOf(1, h) }
    }

    private fun glide(target: Int, done: () -> Unit = {}) {
        anim?.cancel()
        anim = ValueAnimator.ofInt(layoutParams.height, target).apply {
            duration = 340
            interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
            addUpdateListener { setHeight(it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled && isAttachedToWindow) done() }
            })
            start()
        }
    }

    // Entra deslizándose desde abajo
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { glide(small) }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    fun startHeight() = 1

    private fun load() {
        loader.execute {
            val found = ArrayList<String>()
            val length = HashMap<String, String>()
            try {
                context.contentResolver.query(MediaStore.Files.getContentUri("external"),
                    arrayOf("_id", "media_type", "duration"), "media_type IN (1,3)", null, "date_added DESC")?.use {
                    while (it.moveToNext() && found.size < 1000) {
                        val video = it.getInt(1) == 3
                        val table = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        val item = ContentUris.withAppendedId(table, it.getLong(0)).toString() + if (video) "#video" else ""
                        found.add(item)
                        if (video) { val s = it.getLong(2) / 1000; length[item] = "%d:%02d".format(s / 60, s % 60) }
                    }
                }
            } catch (_: Exception) {}
            post { times.putAll(length); items = found; adapter.notifyDataSetChanged() }
        }
    }
}
