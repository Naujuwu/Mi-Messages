package com.mio.mensajes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.net.Uri

// Fondos del chat. El número guardado en "wall_<contacto>" indica cuál es
object Fondos {
    const val NONE = 0
    const val SKY = 100
    const val WATER = 101
    const val AURORA = 102
    const val PHOTO = -1
    const val CUSTOM = 0x1000000 // color propio: CUSTOM + RGB

    // Los colores conservan los números 1..7 de los fondos ya guardados
    val colors = listOf(0x0A84FF, 0x5E5CE6, 0xBF5AF2, 0xFF375F, 0xFF9F0A, 0x30D158, 0x64D2FF)

    private var cached: Pair<String, Bitmap>? = null

    fun current(c: Context, key: String) = prefs(c).getInt("wall_$key", NONE)
    fun set(c: Context, key: String, value: Int) = prefs(c).edit().putInt("wall_$key", value).apply()
    fun photoFile(c: Context, key: String) = java.io.File(c.filesDir, "wall_$key.jpg")

    fun has(c: Context, key: String) = when (val value = current(c, key)) {
        PHOTO -> photoFile(c, key).exists()
        SKY, WATER, AURORA -> true
        else -> value in 1..colors.size || value >= CUSTOM
    }

    // Cada llamada entrega un dibujo nuevo, porque cada vista le pone su propio tamaño
    fun drawable(c: Context, key: String, dark: Boolean): Drawable? {
        if (!has(c, key)) return null
        val value = current(c, key)
        if (value != PHOTO) return art(value, dark)
        val picture = photo(c, key) ?: return null
        return Art { canvas, area ->
            val scale = maxOf(area.width().toFloat() / picture.width, area.height().toFloat() / picture.height)
            val w = area.width() / scale
            val h = area.height() / scale
            val left = (picture.width - w) / 2
            val top = (picture.height - h) / 2
            canvas.drawBitmap(picture, Rect(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt()),
                area, Paint(Paint.FILTER_BITMAP_FLAG))
            // Velo suave para que el texto se siga leyendo
            canvas.drawRect(area, Paint().apply {
                color = if (dark) Color.argb(70, 0, 0, 0) else Color.argb(45, 255, 255, 255)
            })
        }
    }

    // Fondos dibujados: colores, cielo, agua y aurora
    fun art(value: Int, dark: Boolean): Drawable = Art { canvas, area ->
        val w = area.width().toFloat()
        val h = area.height().toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun vertical(vararg tones: Int) {
            paint.shader = LinearGradient(0f, 0f, 0f, h, tones, null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }
        fun glow(x: Float, y: Float, radius: Float, color: Int) {
            paint.shader = RadialGradient(x * w, y * h, maxOf(1f, radius * h), color,
                color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }
        canvas.save()
        canvas.translate(area.left.toFloat(), area.top.toFloat())
        canvas.clipRect(0f, 0f, w, h)
        when (value) {
            SKY -> {
                vertical(rgb(0x0B1E3F), rgb(0x2F5D86), rgb(0xC9735A), rgb(0x5A2418))
                glow(0.5f, 0.72f, 0.28f, Color.argb(150, 255, 176, 92))
            }
            WATER -> {
                vertical(rgb(0x2B6C8F), rgb(0x3F8FB0), rgb(0x1D5474))
                paint.color = Color.argb(30, 255, 255, 255)
                for (i in 0..8) {
                    val y = h * (0.08f + i * 0.11f)
                    val wave = Path().apply {
                        moveTo(0f, y)
                        cubicTo(w * 0.25f, y - h * 0.04f, w * 0.55f, y + h * 0.05f, w, y - h * 0.01f)
                        lineTo(w, y + h * 0.025f)
                        cubicTo(w * 0.55f, y + h * 0.08f, w * 0.25f, y - h * 0.01f, 0f, y + h * 0.025f)
                        close()
                    }
                    canvas.drawPath(wave, paint)
                }
            }
            AURORA -> {
                vertical(rgb(0x020818), rgb(0x06223A), rgb(0x020A14))
                glow(0.15f, 0.25f, 0.42f, Color.argb(170, 20, 220, 160))
                glow(0.85f, 0.42f, 0.45f, Color.argb(160, 40, 120, 255))
                glow(0.4f, 0.68f, 0.35f, Color.argb(110, 130, 70, 230))
            }
            else -> if (value >= CUSTOM) vertical(rgb(value and 0xFFFFFF), rgb(value and 0xFFFFFF)) else {
                val base = if (dark) Color.BLACK else Color.WHITE
                vertical(base, mix(base, rgb(colors[(value - 1).coerceIn(0, colors.size - 1)]), 0.38f))
            }
        }
        canvas.restore()
    }

    // Copia la foto elegida, reducida y con la orientación correcta
    fun savePhoto(c: Context, key: String, uri: Uri): Boolean = try {
        val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > 2000) decoder.setTargetSize(info.size.width * 2000 / largest, info.size.height * 2000 / largest)
        }
        photoFile(c, key).outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        cached = null
        set(c, key, PHOTO)
        true
    } catch (e: Exception) { false }

    private fun photo(c: Context, key: String): Bitmap? {
        val file = photoFile(c, key)
        val id = "${file.path}:${file.lastModified()}"
        cached?.let { if (it.first == id) return it.second }
        return BitmapFactory.decodeFile(file.path)?.also { cached = id to it }
    }

    private fun rgb(value: Int) = Color.rgb(Color.red(value), Color.green(value), Color.blue(value))

    private fun mix(a: Int, b: Int, part: Float): Int {
        fun one(x: Int, y: Int) = (x + (y - x) * part).toInt()
        return Color.rgb(one(Color.red(a), Color.red(b)), one(Color.green(a), Color.green(b)), one(Color.blue(a), Color.blue(b)))
    }

    private class Art(private val paint: (Canvas, Rect) -> Unit) : Drawable() {
        override fun draw(canvas: Canvas) = paint(canvas, bounds)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.OPAQUE
    }
}
