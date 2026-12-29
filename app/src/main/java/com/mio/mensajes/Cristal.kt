package com.mio.mensajes

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewTreeObserver

// Contorno de la burbuja en un solo trazo, con la cola a la derecha, sin picos en la unión
fun bubblePath(w: Float, h: Float, d: Float, tail: Boolean, inset: Float = 0f): Path {
    val right = w - 6 * d
    val bottom = h - inset
    val r = minOf(19 * d, (bottom - inset) / 2)
    if (!tail) return Path().apply { addRoundRect(inset, inset, right, bottom, r, r, Path.Direction.CW) }
    val corner = RectF(right - 2 * r, bottom - 2 * r, right, bottom)
    return Path().apply {
        moveTo(inset + r, inset)
        arcTo(RectF(right - 2 * r, inset, right, inset + 2 * r), 270f, 90f)
        lineTo(right, bottom - r)
        cubicTo(right, bottom - r * 0.4f, right + d, bottom - 3 * d, w - inset, bottom)
        // La cola vuelve a entrar en la esquina redonda a 60 grados
        quadTo(w - 9 * d, bottom + d / 2, right - r / 2, bottom - r * 0.134f)
        arcTo(corner, 60f, 30f)
        arcTo(RectF(inset, bottom - 2 * r, inset + 2 * r, bottom), 90f, 90f)
        arcTo(RectF(inset, inset, inset + 2 * r, inset + 2 * r), 180f, 90f)
        close()
    }
}

// Desenfoque para las burbujas transparentes: detrás solo está el fondo, así que se copia ya desenfocado
object Frost {
    private var picture: Bitmap? = null
    private var width = 1
    private var height = 1
    private val seen = java.util.WeakHashMap<View, Long>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun set(wall: Drawable?, w: Int, h: Int) {
        picture = null
        seen.clear()
        if (wall == null || w < 24 || h < 24) return
        width = w
        height = h
        val small = Bitmap.createBitmap(w / 4, h / 4, Bitmap.Config.ARGB_8888)
        wall.setBounds(0, 0, w, h)
        Canvas(small).apply { scale(small.width / w.toFloat(), small.height / h.toFloat()); wall.draw(this) }
        repeat(2) { blur(small) }
        picture = small
    }

    // Pinta el trozo de fondo que queda justo detrás de la vista, recortado con la forma dada
    fun draw(c: Canvas, view: View, shape: Path) {
        val image = picture ?: return
        val at = IntArray(2)
        view.getLocationInWindow(at)
        seen[view] = place(at)
        paint.shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(width / image.width.toFloat(), height / image.height.toFloat())
                postTranslate(-at[0].toFloat(), -at[1].toFloat())
            })
        }
        c.drawPath(shape, paint)
    }

    // Antes de cada cuadro: vuelve a dibujar las burbujas que se hayan movido
    fun follow() {
        val at = IntArray(2)
        for ((view, old) in seen.entries.toList()) {
            if (!view.isAttachedToWindow) continue
            view.getLocationInWindow(at)
            val now = place(at)
            // Se anota ya: una vista fuera de pantalla no se vuelve a dibujar y se invalidaría sin parar
            if (now != old) { seen[view] = now; view.invalidate() }
        }
    }

    private fun place(at: IntArray) = at[0].toLong() shl 32 or (at[1].toLong() and 0xFFFFFFFFL)

    private fun blur(image: Bitmap) {
        val w = image.width
        val h = image.height
        val from = IntArray(w * h)
        val to = IntArray(w * h)
        image.getPixels(from, 0, w, 0, 0, w, h)
        fun pass(source: IntArray, target: IntArray, dx: Int, dy: Int) {
            for (y in 0 until h) for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -2..2) {
                    val p = source[(y + k * dy).coerceIn(0, h - 1) * w + (x + k * dx).coerceIn(0, w - 1)]
                    r += p shr 16 and 255
                    g += p shr 8 and 255
                    b += p and 255
                }
                target[y * w + x] = (255 shl 24) or (r / 5 shl 16) or (g / 5 shl 8) or (b / 5)
            }
        }
        pass(from, to, 1, 0)
        pass(to, from, 0, 1)
        image.setPixels(from, 0, w, 0, 0, w, h)
    }
}

// Un solo nivel de desenfoque y un solo tono de cristal para toda la app
const val BLUR = 3.5f
// Paneles, diálogos y la ficha del contacto llevan más desenfoque
const val BLUR_PANEL = 9f

fun glassTint(dark: Boolean) = if (dark) android.graphics.Color.argb(130, 34, 36, 42)
    else android.graphics.Color.argb(120, 238, 238, 242)

// Acabado Liquid Glass para cualquier contorno: brillo superior, aro oscuro fino y filo de luz arriba y abajo
fun glassFinish(c: Canvas, shape: Path, d: Float, dark: Boolean, alpha: Float = 1f) {
    val box = RectF()
    shape.computeBounds(box, true)
    fun white(a: Int) = android.graphics.Color.argb((a * alpha).toInt(), 255, 255, 255)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = android.graphics.LinearGradient(0f, box.top, 0f, box.top + box.height() * 0.55f,
        white(if (dark) 7 else 70), white(0), Shader.TileMode.CLAMP)
    c.drawPath(shape, p)
    p.style = Paint.Style.STROKE
    // Los bordes van solo por fuera: se recorta el interior y queda la mitad exterior del trazo
    val save = c.save()
    c.clipOutPath(shape)
    p.color = android.graphics.Color.BLACK
    val side = minOf(0.5f, 24 * d / maxOf(1f, box.width()))
    // Negro a los lados
    val black = android.graphics.Color.argb(((if (dark) 150 else 55) * alpha).toInt(), 0, 0, 0)
    p.strokeWidth = 2.6f * d
    p.shader = android.graphics.LinearGradient(box.left, 0f, box.right, 0f,
        intArrayOf(black, 0, 0, black), floatArrayOf(0f, side, 1f - side, 1f), Shader.TileMode.CLAMP)
    c.drawPath(shape, p)
    // Blanco suave arriba y abajo
    val light = white(if (dark) 70 else 210)
    val edge = minOf(0.5f, 16 * d / maxOf(1f, box.height()))
    p.strokeWidth = 2.2f * d
    p.shader = android.graphics.LinearGradient(0f, box.top, 0f, box.bottom,
        intArrayOf(light, white(0), white(0), light), floatArrayOf(0f, edge, 1f - edge, 1f), Shader.TileMode.CLAMP)
    c.drawPath(shape, p)
    c.restoreToCount(save)
}

// Fondo de cristal para menús, barras y botones; "fill" permite botones de color.
// "top" redondea solo las esquinas de arriba (paneles que salen desde abajo)
class LiquidGlass(private val d: Float, private val dark: Boolean, private val radius: Int,
    private val fill: Int = glassTint(dark), private val top: Boolean = false,
    private val blur: Float = if (top) BLUR_PANEL else BLUR) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lens = Lente()
    private var opacity = 255
    private var watching = false
    private val spot = IntArray(2)
    private var last = 0
    private fun corner() = minOf(radius * d, bounds.width() / 2f, bounds.height() / 2f)

    // Si la vista o algo de detrás cambia, se vuelve a capturar en ese mismo cuadro
    private fun watch(view: View) {
        if (watching || !view.isAttachedToWindow) return
        watching = true
        last = behindState(view, spot)
        val observer = view.viewTreeObserver
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!view.isAttachedToWindow || view.background !== this@LiquidGlass) {
                    watching = false
                    if (observer.isAlive) observer.removeOnPreDrawListener(this)
                    return true
                }
                if (!view.isShown) return true
                val now = behindState(view, spot)
                if (now != last) { last = now; invalidateSelf() }
                return true
            }
        }
        observer.addOnPreDrawListener(listener)
        // Al cerrarse la vista (menús, hojas) se suelta enseguida, para que no se acumulen
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                if (observer.isAlive) observer.removeOnPreDrawListener(listener)
                v.viewTreeObserver.removeOnPreDrawListener(listener)
                watching = false
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    override fun draw(c: Canvas) {
        if (bounds.isEmpty) return
        val r = corner()
        val box = RectF(bounds)
        if (top) box.bottom += r + 2 * d
        val save = c.save()
        c.clipRect(bounds)
        val layer = if (opacity < 255) c.saveLayerAlpha(box, opacity) else -1
        val view = callback as? View
        var bent = false
        // Los botones de color macizo no dejan ver nada detrás
        if (view != null && Color.alpha(fill) < 250) {
            watch(view)
            val inner = c.save()
            c.clipPath(Path().apply { addRoundRect(box.left + 1.3f * d, box.top + 1.3f * d, box.right - 1.3f * d,
                box.bottom - 1.3f * d, r - 1.3f * d, r - 1.3f * d, Path.Direction.CW) })
            c.translate(box.left, box.top)
            bent = lens.draw(c, view, box.left, box.top, box.width(), box.height(), r, dark, blur * d)
            c.restoreToCount(inner)
        }
        box.inset(1.3f * d, 1.3f * d)
        val rim = maxOf(0f, r - 1.3f * d)
        val shape = Path().apply { addRoundRect(box, rim, rim, Path.Direction.CW) }
        // Con ahorro de batería no hay efecto: fondo casi macizo para que se lea
        paint.color = if (fill == glassTint(dark) && view != null && Ahorro.on(view.context)) {
            if (dark) Color.argb(240, 40, 40, 43) else Color.argb(240, 250, 250, 250)
        } else if (fill == glassTint(dark) && view != null && mapBehind(view)) {
            // Sin desenfoque sobre el mapa: un tinte más denso para que el texto se lea
            if (dark) Color.argb(215, 34, 36, 42) else Color.argb(225, 244, 244, 247)
        } else if (bent && blur == BLUR && fill == glassTint(dark) && bounds.height() <= 260 * d) {
            if (dark) Color.argb(75, 40, 40, 45) else Color.argb(110, 250, 250, 252)
        } else fill
        c.drawPath(shape, paint)
        glassFinish(c, shape, d, dark)
        if (layer != -1) c.restoreToCount(layer)
        c.restoreToCount(save)
    }

    override fun getOutline(o: android.graphics.Outline) {
        val r = corner()
        o.setRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom + if (top) r.toInt() else 0, r)
        o.alpha = 0.5f
    }
    override fun setAlpha(a: Int) { opacity = a; invalidateSelf() }
    override fun setColorFilter(f: android.graphics.ColorFilter?) { paint.colorFilter = f }
    @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

fun glassShape(d: Float, dark: Boolean, radius: Int) = LiquidGlass(d, dark, radius)

// Desenfoca lo que queda detrás de una ventana (Android 12 o más; el ahorro de batería puede apagarlo)
fun android.view.Window.frost(d: Float) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
    attributes = attributes.apply { blurBehindRadius = (BLUR_PANEL * d).toInt() }
}
