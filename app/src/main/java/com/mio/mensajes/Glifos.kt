package com.mio.mensajes

import android.content.Context
import android.graphics.*

// Iconos propios hechos en KWGT (res/drawable-nodpi): máscaras blancas que se tiñen del color pedido
object Glifos {
    private val files = mapOf(
        "play" to R.drawable.ic_play, "pause" to R.drawable.ic_pause, "search" to R.drawable.ic_search,
        "bellon" to R.drawable.ic_bell, "bellfill" to R.drawable.ic_belloff, "belloff" to R.drawable.ic_belloff,
        "copy" to R.drawable.ic_copy, "bubblefill" to R.drawable.ic_bubble, "video" to R.drawable.ic_video,
        "phone" to R.drawable.ic_phone, "pin" to R.drawable.ic_pin, "pushpin" to R.drawable.ic_pin,
        "pinoff" to R.drawable.ic_pinoff, "trash" to R.drawable.ic_trash, "trashfill" to R.drawable.ic_trash,
        "filter" to R.drawable.ic_filter, "mail" to R.drawable.ic_mail, "compose" to R.drawable.ic_compose,
        "save" to R.drawable.ic_save)
    private val cache = HashMap<Int, Bitmap>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Dibuja el icono centrado en (cx, cy); "size" es su lado más largo. Devuelve false si no existe
    fun draw(context: Context, c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int): Boolean {
        val id = files[name] ?: return false
        val art = cache.getOrPut(id) {
            BitmapFactory.decodeResource(context.resources, id, BitmapFactory.Options().apply { inScaled = false })
        }
        val k = size / maxOf(art.width, art.height)
        val w = art.width * k
        val h = art.height * k
        paint.colorFilter = PorterDuffColorFilter(color or -0x1000000, PorterDuff.Mode.SRC_IN)
        paint.alpha = Color.alpha(color)
        c.drawBitmap(art, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), paint)
        return true
    }
}
