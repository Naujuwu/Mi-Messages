package com.mio.mensajes

import android.content.Context
import android.graphics.*
import android.media.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import java.io.File

private const val SKETCH = 0
private const val TAP = 1
private const val FIRE = 2
private const val KISS = 3
private const val BEAT = 4

// Un gesto grabado. Las posiciones van de 0 a 1 dentro del lienzo
class Touch(val kind: Int, val start: Long, val real: Long, val x: Float, val y: Float, val color: Int) {
    var length = 0L
    var broken = -1L
    var active = true
    val points = ArrayList<FloatArray>() // x, y, milisegundos

    fun life(): Long = when (kind) {
        SKETCH -> length
        TAP -> 700L
        KISS -> 1200L
        FIRE -> length + 500
        else -> if (broken >= 0) broken + 1300 else maxOf(length, 1200L) + 400
    }
}

private fun heart(x: Float, y: Float, s: Float) = Path().apply {
    moveTo(x, y + s * 0.8f)
    cubicTo(x - s * 1.5f, y - s * 0.2f, x - s * 0.6f, y - s * 1.1f, x, y - s * 0.35f)
    cubicTo(x + s * 0.6f, y - s * 1.1f, x + s * 1.5f, y - s * 0.2f, x, y + s * 0.8f)
    close()
}

private fun lips(x: Float, y: Float, s: Float) = Path().apply {
    moveTo(x - s, y)
    cubicTo(x - s * 0.5f, y - s * 0.7f, x - s * 0.15f, y - s * 0.55f, x, y - s * 0.3f)
    cubicTo(x + s * 0.15f, y - s * 0.55f, x + s * 0.5f, y - s * 0.7f, x + s, y)
    cubicTo(x + s * 0.4f, y + s * 0.8f, x - s * 0.4f, y + s * 0.8f, x - s, y)
    close()
    moveTo(x - s, y); quadTo(x, y + s * 0.25f, x + s, y)
}

private fun drawTouch(c: Canvas, r: RectF, e: Touch, age: Long, p: Paint) {
    val w = r.width()
    val x = r.left + e.x * w
    val y = r.top + e.y * r.height()
    val left = e.life() - age
    val alpha = (left / 400f).coerceIn(0f, 1f)
    p.reset(); p.isAntiAlias = true
    p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
    p.strokeWidth = w * 0.011f
    p.color = e.color
    when (e.kind) {
        SKETCH -> {
            val path = Path()
            e.points.forEachIndexed { i, q ->
                if (q[2] > age) return@forEachIndexed
                val px = r.left + q[0] * w; val py = r.top + q[1] * r.height()
                if (i == 0) { path.moveTo(px, py); path.lineTo(px + 0.1f, py) } else path.lineTo(px, py)
            }
            c.drawPath(path, p)
        }
        TAP -> if (left > 0) {
            val grow = minOf(1f, age / 350f)
            p.alpha = (255 * alpha).toInt(); p.strokeWidth = w * 0.018f * (1.2f - grow)
            c.drawCircle(x, y, w * (0.03f + 0.09f * grow), p)
        }
        KISS -> if (left > 0) {
            p.color = Color.rgb(255, 45, 85); p.alpha = (255 * alpha).toInt()
            c.drawPath(lips(x, y, w * 0.12f * (0.6f + 0.4f * minOf(1f, age / 200f))), p)
        }
        FIRE -> if (left > 0) {
            val size = w * 0.11f * minOf(1f, 0.4f + age / 500f)
            intArrayOf(Color.rgb(255, 40, 0), Color.rgb(255, 120, 0), Color.rgb(255, 215, 40)).forEachIndexed { ring, color ->
                val path = Path()
                for (i in 0..40) {
                    val a = i / 40.0 * Math.PI * 2
                    val wave = 1 + 0.28 * Math.sin(a * (5 + ring) + age / (70.0 + ring * 20))
                    val d = size * (1f - ring * 0.28f) * wave.toFloat()
                    val px = x + (Math.cos(a) * d).toFloat(); val py = y + (Math.sin(a) * d).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                p.color = color; p.alpha = (255 * alpha).toInt()
                c.drawPath(path, p)
            }
        }
        BEAT -> if (left > 0) {
            val whole = e.broken < 0 || age < e.broken
            val beat = if (whole) Math.pow(Math.abs(Math.sin(age / 260.0)), 4.0).toFloat() else 0f
            val s = w * 0.12f * (1f + 0.2f * beat)
            p.color = Color.rgb(255, 45, 85); p.alpha = (255 * alpha).toInt(); p.strokeWidth = w * 0.016f
            if (whole) c.drawPath(heart(x, y, s), p) else {
                // Dos mitades que se separan y caen
                val t = minOf(1f, (age - e.broken) / 900f)
                for (side in intArrayOf(-1, 1)) {
                    c.save()
                    c.translate(side * w * 0.06f * t, w * 0.1f * t * t)
                    c.rotate(side * 18f * t, x, y + s * 0.8f)
                    c.clipRect(if (side < 0) x - s * 2 else x, y - s * 2, if (side < 0) x else x + s * 2, y + s * 2)
                    c.drawPath(heart(x, y, s), p)
                    c.drawPath(Path().apply {
                        moveTo(x + side * w * 0.004f, y - s * 0.35f); lineTo(x + side * s * 0.22f, y)
                        lineTo(x + side * w * 0.004f, y + s * 0.3f); lineTo(x, y + s * 0.8f)
                    }, p)
                    c.restore()
                }
            }
        }
    }
}

// Convierte los gestos en un video corto para enviarlo por MMS
fun touchVideo(context: Context, events: List<Touch>): ByteArray {
    val width = 480; val height = 608; val fps = 20
    val file = File(context.cacheDir, "touch.mp4")
    val total = minOf(10000L, events.maxOf { it.start + it.life() } + 300)
    val codec = MediaCodec.createEncoderByType("video/avc")
    var muxer: MediaMuxer? = null
    try {
        codec.configure(MediaFormat.createVideoFormat("video/avc", width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 350_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val out = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = out
        val info = MediaCodec.BufferInfo()
        var track = -1
        var written = 0L
        fun drain(end: Boolean) {
            var waits = 0
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (end) 10_000L else 0L)
                if (i == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!end || ++waits > 200) return }
                else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = out.addTrack(codec.outputFormat); out.start() }
                else if (i >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0) {
                        info.presentationTimeUs = written++ * 1_000_000 / fps
                        out.writeSampleData(track, codec.getOutputBuffer(i)!!, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
        val paint = Paint()
        val box = RectF(0f, 0f, width.toFloat(), height.toFloat())
        for (frame in 0..(total * fps / 1000).toInt()) {
            val time = frame * 1000L / fps
            val c = surface.lockHardwareCanvas()
            c.drawColor(Color.BLACK)
            events.forEach {
                // El primer cuadro muestra todo: sirve de miniatura
                if (frame == 0) drawTouch(c, box, it, if (it.kind == SKETCH) it.length else minOf(it.life() / 2, 500L), paint)
                else if (time >= it.start) drawTouch(c, box, it, time - it.start, paint)
            }
            surface.unlockCanvasAndPost(c)
            Thread.sleep(20)
            drain(false)
        }
        codec.signalEndOfInputStream()
        drain(true)
        out.stop()
        return file.readBytes()
    } finally {
        try { muxer?.release() } catch (e: Exception) {}
        codec.release()
    }
}

// Panel: compacto con colores a los lados; estirado con colores arriba y lienzo grande
class TouchPanel(context: Context, close: () -> Unit, send: (List<Touch>) -> Unit) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    val handle = View(context)

    init {
        addView(Pad(context, send), LayoutParams(-1, -1))
        addView(handle, LayoutParams(-1, (28 * d).toInt()))
        stretchable(this, handle, resources.displayMetrics.heightPixels * 78 / 100, close)
    }

    private inner class Pad(context: Context, private val send: (List<Touch>) -> Unit) : View(context) {
        private val palette = intArrayOf(Color.rgb(0, 186, 255), Color.rgb(12, 255, 0), Color.rgb(255, 0, 255),
            Color.rgb(237, 28, 36), Color.rgb(255, 126, 0), Color.rgb(255, 250, 0), Color.WHITE)
        private var color = palette[0]
        private val events = ArrayList<Touch>()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()
        private val dots = Array(7) { PointF() }
        private val sendAt = PointF()
        private var help = false
        private var end = 0L      // fin de la línea de tiempo del video
        private var lastReal = 0L
        private val timer = Handler(Looper.getMainLooper())
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var current: Touch? = null
        private var fingers = 0
        private var downAt = 0L
        private var downX = 0f
        private var downY = 0f
        private var moved = false
        private var drawing = false
        private val hold = Runnable {
            if (drawing && !moved && current == null) {
                current = add(if (fingers > 1) BEAT else FIRE, downX, downY)
                performHapticFeedback(0); invalidate()
            }
        }

        private fun add(kind: Int, x: Float, y: Float): Touch {
            val now = SystemClock.uptimeMillis()
            val gap = if (events.isEmpty()) 100L else minOf(400L, maxOf(0L, now - lastReal))
            return Touch(kind, end + gap, now, (x - box.left) / box.width(), (y - box.top) / box.height(), color)
                .also { events.add(it) }
        }

        private fun finish(e: Touch) {
            val now = SystemClock.uptimeMillis()
            if (e.kind == FIRE || e.kind == BEAT) e.length = now - e.real
            e.active = false
            end = e.start + e.life(); lastReal = now
        }

        private fun arrange() {
            val w = width.toFloat(); val h = height.toFloat()
            if (h > 440 * d) {
                for (i in 0..6) dots[i].set(w * (i + 0.7f) / 7.4f, 66 * d)
                val cw = minOf(w - 16 * d, (h - 105 * d - 70 * d) * 0.8f)
                box.set((w - cw) / 2, 105 * d, (w + cw) / 2, 105 * d + cw / 0.8f)
                sendAt.set(w - 34 * d, minOf(h - 30 * d, box.bottom + 34 * d))
            } else {
                val cw = maxOf(1f, minOf((h - 70 * d) * 0.8f, w * 0.52f))
                box.set((w - cw) / 2, 36 * d, (w + cw) / 2, 36 * d + cw / 0.8f)
                val mid = box.centerY()
                for (i in 0..2) dots[i].set(30 * d, mid + (i * 42 - 33) * d)
                for (i in 3..6) dots[i].set(62 * d, mid + ((i - 3) * 42 - 54) * d)
                sendAt.set((box.right + w) / 2, mid)
            }
        }

        override fun onDraw(c: Canvas) {
            arrange()
            p.reset(); p.isAntiAlias = true
            p.color = Color.rgb(26, 26, 26)
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 34 * d, 34 * d, p)
            p.color = Color.argb(150, 142, 142, 147)
            c.drawRoundRect(width / 2f - 20 * d, 8 * d, width / 2f + 20 * d, 13 * d, 3 * d, 3 * d, p)
            palette.forEachIndexed { i, tone ->
                p.color = tone; p.alpha = if (help) 45 else 255
                c.drawCircle(dots[i].x, dots[i].y, 13 * d, p)
                if (tone == color) { p.color = Color.BLACK; c.drawCircle(dots[i].x, dots[i].y, 4.5f * d, p) }
            }
            p.color = Color.BLACK
            c.drawRoundRect(box, 20 * d, 20 * d, p)
            if (help) { drawHelp(c); return }
            val now = SystemClock.uptimeMillis()
            var animating = false
            c.save()
            c.clipRect(box)
            events.forEach {
                val age = if (it.kind == SKETCH) it.length else now - it.real
                if (it.active && it.kind != SKETCH) { it.length = age; animating = true }
                else if (it.kind != SKETCH && age < it.life()) animating = true
                drawTouch(c, box, it, age, p)
            }
            c.restore()
            if (events.isEmpty()) {
                p.reset(); p.isAntiAlias = true; p.color = Color.rgb(105, 106, 110)
                c.drawCircle(box.right - 22 * d, box.bottom - 22 * d, 13 * d, p)
                p.color = Color.WHITE; p.textSize = 18 * d; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
                c.drawText("i", box.right - 22 * d, box.bottom - 16 * d, p)
            } else {
                cross(c)
                p.style = Paint.Style.FILL; p.color = Color.rgb(0, 122, 255)
                c.drawCircle(sendAt.x, sendAt.y, 17 * d, p)
                p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 2.6f * d; p.strokeCap = Paint.Cap.ROUND
                c.drawLine(sendAt.x, sendAt.y + 8 * d, sendAt.x, sendAt.y - 8 * d, p)
                c.drawLine(sendAt.x, sendAt.y - 8 * d, sendAt.x - 6 * d, sendAt.y - 2 * d, p)
                c.drawLine(sendAt.x, sendAt.y - 8 * d, sendAt.x + 6 * d, sendAt.y - 2 * d, p)
            }
            if (animating) postInvalidateDelayed(30)
        }

        private fun cross(c: Canvas) {
            p.reset(); p.isAntiAlias = true; p.color = Color.rgb(120, 120, 124)
            p.strokeWidth = 2.6f * d; p.strokeCap = Paint.Cap.ROUND
            val x = box.left + 20 * d; val y = box.top + 20 * d
            c.drawLine(x - 6 * d, y - 6 * d, x + 6 * d, y + 6 * d, p)
            c.drawLine(x + 6 * d, y - 6 * d, x - 6 * d, y + 6 * d, p)
        }

        private fun drawHelp(c: Canvas) {
            cross(c)
            val unit = minOf(box.width() / 300f, box.height() / 375f)
            p.reset(); p.isAntiAlias = true; p.color = Color.WHITE
            p.textSize = 28 * unit; p.textAlign = Paint.Align.CENTER
            c.drawText("Digital Touch", box.centerX(), box.top + 62 * unit, p)
            p.textAlign = Paint.Align.LEFT
            listOf(Triple("✍️", "Boceto".tr, "Dibuja con un dedo.".tr), Triple("👆", "Toque".tr, "Toca con un dedo.".tr),
                Triple("🔥", "Bola de fuego".tr, "Mantén un dedo.".tr), Triple("💋", "Beso".tr, "Toca con dos dedos.".tr),
                Triple("❤️", "Latido".tr, "Mantén dos dedos.".tr), Triple("💔", "Corazón roto".tr, "Mantén dos dedos y baja.".tr))
                .forEachIndexed { i, row ->
                    val y = box.top + (105 + i * 45) * unit
                    p.color = Color.WHITE; p.textSize = 24 * unit
                    c.drawText(row.first, box.left + 22 * unit, y + 14 * unit, p)
                    p.textSize = 14 * unit; p.color = Color.rgb(142, 142, 147)
                    c.drawText(row.second, box.left + 72 * unit, y, p)
                    p.color = Color.WHITE
                    c.drawText(row.third, box.left + 72 * unit, y + 18 * unit, p)
                }
        }

        private fun near(x: Float, y: Float, px: Float, py: Float) = Math.hypot((x - px).toDouble(), (y - py).toDouble()) < 24 * d

        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent.requestDisallowInterceptTouchEvent(true)
            val x = e.x; val y = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drawing = false
                    val tone = palette.indices.firstOrNull { near(x, y, dots[it].x, dots[it].y) }
                    val onCross = near(x, y, box.left + 20 * d, box.top + 20 * d)
                    if (help) { if (onCross) help = false }
                    else if (tone != null) color = palette[tone]
                    else if (events.isNotEmpty() && onCross) { events.clear(); end = 0 }
                    else if (events.isNotEmpty() && near(x, y, sendAt.x, sendAt.y)) { send(events.toList()) }
                    else if (events.isEmpty() && near(x, y, box.right - 22 * d, box.bottom - 22 * d)) help = true
                    else if (box.contains(x, y)) {
                        drawing = true; moved = false; fingers = 1; current = null
                        downX = x; downY = y; downAt = SystemClock.uptimeMillis()
                        timer.postDelayed(hold, 450)
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (drawing && !moved && current == null) fingers = 2
                MotionEvent.ACTION_MOVE -> if (drawing) {
                    val item = current
                    if (item != null && item.kind == SKETCH) {
                        item.length = SystemClock.uptimeMillis() - item.real
                        item.points.add(floatArrayOf((x - box.left) / box.width(), (y - box.top) / box.height(), item.length.toFloat()))
                    } else if (item != null && item.kind == BEAT) {
                        if (item.broken < 0 && y - downY > 50 * d) item.broken = SystemClock.uptimeMillis() - item.real
                    } else if (item == null && fingers == 1 && Math.hypot((x - downX).toDouble(), (y - downY).toDouble()) > slop) {
                        moved = true; timer.removeCallbacks(hold)
                        current = add(SKETCH, downX, downY).also {
                            it.points.add(floatArrayOf(it.x, it.y, 0f))
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drawing) {
                    timer.removeCallbacks(hold)
                    val item = current
                    if (item != null) finish(item)
                    else if (e.actionMasked == MotionEvent.ACTION_UP) finish(add(if (fingers > 1) KISS else TAP, downX, downY))
                    drawing = false; current = null
                }
            }
            invalidate()
            return true
        }

        override fun onDetachedFromWindow() { timer.removeCallbacks(hold); super.onDetachedFromWindow() }
    }
}
