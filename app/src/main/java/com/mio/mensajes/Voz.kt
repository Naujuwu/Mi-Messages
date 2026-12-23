package com.mio.mensajes

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.*
import android.widget.*
import java.io.File

private fun voiceTime(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

// Un solo reproductor para el borrador y las burbujas
object VoicePlayer {
    private var player: MediaPlayer? = null
    var current: String? = null
        private set

    val playing get() = player?.isPlaying == true
    fun progress(uri: String): Float {
        val p = player ?: return 0f
        return if (current == uri && p.duration > 0) p.currentPosition.toFloat() / p.duration else 0f
    }

    fun toggle(c: Context, uri: String) {
        val p = player
        if (p != null && current == uri) { if (p.isPlaying) p.pause() else p.start(); return }
        stop()
        val fresh = MediaPlayer()
        try {
            fresh.setDataSource(c.applicationContext, Uri.parse(uri.substringBefore('#')))
            fresh.prepare()
            fresh.setOnCompletionListener { stop() }
            fresh.start()
            player = fresh; current = uri
        } catch (e: Exception) {
            fresh.release()
            Toast.makeText(c, "No se pudo reproducir el audio", Toast.LENGTH_SHORT).show()
        }
    }

    fun stop() { player?.release(); player = null; current = null }

    fun length(c: Context, uri: String): Long {
        val reader = android.media.MediaMetadataRetriever()
        return try {
            reader.setDataSource(c, Uri.parse(uri.substringBefore('#')))
            reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
        } catch (e: Exception) { 0L } finally { reader.release() }
    }
}

// Borrador de audio: se conserva aunque la pantalla se vuelva a dibujar
class VoiceNote(val chat: String, val file: File) {
    var ms = 0L
    val levels = ArrayList<Float>()

    // AMR permite unir grabaciones quitando la cabecera de la segunda
    fun add(part: File) {
        val bytes = part.readBytes()
        if (!file.exists() || file.length() == 0L) file.writeBytes(bytes)
        else if (bytes.size > 6) file.appendBytes(bytes.copyOfRange(6, bytes.size))
        part.delete()
    }
}

// Botón redondo con reproducir, pausa o detener
private class Shape(c: Context, var kind: String, private val color: Int, private val back: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val u = minOf(width, height) / 40f
        c.scale(u, u)
        p.color = back; c.drawCircle(20f, 20f, 20f, p)
        p.color = color
        when (kind) {
            "stop" -> c.drawRoundRect(14f, 14f, 26f, 26f, 2f, 2f, p)
            "pause" -> { c.drawRoundRect(14f, 13f, 18f, 27f, 1.5f, 1.5f, p); c.drawRoundRect(22f, 13f, 26f, 27f, 1.5f, 1.5f, p) }
            else -> c.drawPath(Path().apply { moveTo(15f, 12f); lineTo(29f, 20f); lineTo(15f, 28f); close() }, p)
        }
    }
}

// Línea punteada que crece con la voz
private class Waveform(c: Context, private val levels: List<Float>, private val on: Int, private val off: Int) : View(c) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var recording = false
    var progress = 0f

    override fun onDraw(c: Canvas) {
        val step = 4.5f * d
        val count = (width / step).toInt()
        if (count <= 0) return
        for (i in 0 until count) {
            val level: Float
            val lit: Boolean
            if (recording) {
                // Lo nuevo entra por la derecha
                val at = levels.size - count + i
                level = if (at >= 0) levels[at] else 0f
                lit = at >= 0
            } else {
                // La grabación completa se ajusta al ancho
                level = if (levels.isEmpty()) 0f else levels[(i.toLong() * levels.size / count).toInt()]
                lit = i < progress * count
            }
            p.color = if (lit) on else off
            val h = 4 * d + level * (height - 8 * d)
            val x = i * step
            c.drawRoundRect(x, (height - h) / 2, x + 2.3f * d, (height + h) / 2, 1.2f * d, 1.2f * d, p)
        }
    }
}

class VoiceBar(context: Context, private val note: VoiceNote, private val dark: Boolean, private val glass: () -> Glass,
    private val send: (File) -> Unit, private val close: () -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()
    private var recorder: MediaRecorder? = null
    private val part = File(context.cacheDir, "voice_part.amr")
    private var began = 0L
    private var wave: Waveform? = null
    private var clock: TextView? = null
    private var play: Shape? = null
    private val red = Color.rgb(255, 69, 69)
    private val fg = if (dark) Color.WHITE else Color.BLACK
    private val soft = if (dark) Color.argb(60, 255, 255, 255) else Color.argb(28, 0, 0, 0)

    private val tick = object : Runnable {
        override fun run() {
            val r = recorder
            if (r != null) {
                val loud = try { r.maxAmplitude } catch (e: Exception) { 0 }
                note.levels.add(Math.sqrt(loud / 32767.0).toFloat().coerceIn(0f, 1f))
                clock?.text = voiceTime(note.ms + SystemClock.elapsedRealtime() - began)
                wave?.invalidate()
                // Se detiene solo antes de pasar el tamaño máximo de un MMS
                if (note.file.length() + part.length() > carrierLimit() * 85 / 100) {
                    stop()
                    Toast.makeText(context, "Se alcanzó el máximo para un MMS", Toast.LENGTH_SHORT).show()
                } else postDelayed(this, 80)
            } else {
                val uri = Uri.fromFile(note.file).toString()
                wave?.progress = VoicePlayer.progress(uri); wave?.invalidate()
                val kind = if (VoicePlayer.playing && VoicePlayer.current == uri) "pause" else "play"
                play?.let { if (it.kind != kind) { it.kind = kind; it.invalidate() } }
                postDelayed(this, 60)
            }
        }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        clipToPadding = false
        setPadding(px(16), px(8), px(16), px(10))
    }

    fun record() {
        VoicePlayer.stop()
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            r.setAudioSamplingRate(8000); r.setAudioEncodingBitRate(12200)
            r.setOutputFile(part.absolutePath)
            r.prepare(); r.start()
        } catch (e: Exception) {
            r.release()
            Toast.makeText(context, "No se pudo usar el micrófono", Toast.LENGTH_SHORT).show()
            if (note.ms > 0) showPaused() else post { discard() }
            return
        }
        recorder = r
        began = SystemClock.elapsedRealtime()
        keepScreenOn = true
        showRecording()
    }

    // Deja la grabación en pausa
    fun stop() {
        if (!finish()) return
        if (note.ms > 0) showPaused() else post { discard() }
    }

    // Guarda lo grabado sin redibujar
    private fun finish(): Boolean {
        val r = recorder ?: return false
        recorder = null
        keepScreenOn = false
        try {
            r.stop()
            note.add(part)
            note.ms += SystemClock.elapsedRealtime() - began
        } catch (e: Exception) { part.delete() }
        r.release()
        return true
    }

    private fun discard() {
        recorder?.release(); recorder = null
        VoicePlayer.stop()
        part.delete(); note.file.delete()
        close()
    }

    private fun begin() { removeAllViews(); removeCallbacks(tick) }

    private fun showRecording() {
        begin()
        val pill = glass().apply { clear = true }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(22), 0, px(8), 0) }
        val bars = Waveform(context, note.levels, red, Color.argb(120, 255, 69, 69)).apply { recording = true }
        val time = TextView(context).apply { textSize = 16f; setTextColor(red); text = voiceTime(note.ms) }
        row.addView(bars, LayoutParams(0, px(30), 1f))
        row.addView(time, LayoutParams(-2, -2).apply { leftMargin = px(14); rightMargin = px(12) })
        row.addView(Shape(context, "stop", red, Color.argb(90, 255, 69, 69)).apply {
            contentDescription = "Detener grabación"; setOnClickListener { stop() }
        }, LayoutParams(px(40), px(40)))
        pill.addView(row, FrameLayout.LayoutParams(-1, -1))
        addView(pill, LayoutParams(0, px(52), 1f))
        wave = bars; clock = time; play = null
        post(tick)
    }

    fun showPaused() {
        begin()
        val cancel = glass().apply { clear = true; contentDescription = "Descartar audio"; setOnClickListener { discard() } }
        cancel.addView(Icon(context, "x", fg), FrameLayout.LayoutParams(px(40), px(40)))
        addView(cancel, LayoutParams(px(40), px(40)).apply { rightMargin = px(12) })

        val pill = glass().apply { clear = true }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), 0, px(8), 0) }
        val button = Shape(context, "play", fg, soft).apply {
            contentDescription = "Escuchar"
            setOnClickListener { VoicePlayer.toggle(context, Uri.fromFile(note.file).toString()) }
        }
        val gray = if (dark) Color.rgb(120, 120, 126) else Color.rgb(174, 174, 178)
        val bars = Waveform(context, note.levels, fg, gray)
        row.addView(button, LayoutParams(px(38), px(38)))
        row.addView(bars, LayoutParams(0, px(26), 1f).apply { leftMargin = px(12); rightMargin = px(10) })
        // "+" sigue grabando a continuación
        row.addView(TextView(context).apply {
            text = "+ ${voiceTime(note.ms)}"; textSize = 15f; setTextColor(fg); gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(soft); cornerRadius = 20 * d }
            setPadding(px(10), 0, px(10), 0); contentDescription = "Seguir grabando"
            setOnClickListener { record() }
        }, LayoutParams(-2, px(30)).apply { rightMargin = px(10) })
        row.addView(Icon(context, "up", Color.WHITE).apply {
            background = GradientDrawable().apply { setColor(Color.rgb(10, 132, 255)); cornerRadius = 20 * d }
            contentDescription = "Adjuntar audio"
            setOnClickListener {
                VoicePlayer.stop()
                removeCallbacks(tick)
                send(note.file)
                note.file.delete()
                close()
            }
        }, LayoutParams(px(42), px(32)))
        pill.addView(row, FrameLayout.LayoutParams(-1, -1))
        addView(pill, LayoutParams(0, px(52), 1f))
        wave = bars; clock = null; play = button
        post(tick)
    }

    override fun onDetachedFromWindow() {
        finish()
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}

// Mensaje de audio dentro del chat
class VoiceBubble(context: Context, private val uri: String, private val mine: Boolean, tail: Boolean,
    private val color: Int, private val ink: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ms = VoicePlayer.length(context, uri)
    private val random = java.util.Random(uri.hashCode().toLong())
    private val levels = List(64) { random.nextFloat() }

    init { background = Bubble(color, mine, tail, d) }

    // Como en iOS: botón redondo, onda fina con puntos en los extremos y duración
    override fun onDraw(c: Canvas) {
        val start = (if (mine) 12 else 18) * d
        val end = width - (if (mine) 20 else 14) * d
        val mid = height / 2f
        val cx = start + 17 * d
        p.color = ink; p.alpha = 255
        c.drawCircle(cx, mid, 17 * d, p)
        p.color = if (mine) color else (color or -0x1000000)
        if (VoicePlayer.playing && VoicePlayer.current == uri) {
            c.drawRoundRect(cx - 6 * d, mid - 7 * d, cx - 2 * d, mid + 7 * d, d, d, p)
            c.drawRoundRect(cx + 2 * d, mid - 7 * d, cx + 6 * d, mid + 7 * d, d, d, p)
        } else c.drawPath(Path().apply {
            moveTo(cx - 5 * d, mid - 8 * d); lineTo(cx + 9 * d, mid); lineTo(cx - 5 * d, mid + 8 * d); close()
        }, p)

        val time = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)
        p.textSize = 14 * resources.displayMetrics.scaledDensity
        val timeAt = end - p.measureText(time)
        p.color = ink; p.alpha = 190
        c.drawText(time, timeAt, mid - (p.ascent() + p.descent()) / 2, p)

        val left = cx + 27 * d
        val step = 3.4f * d
        val count = maxOf(1, ((timeAt - 10 * d - left) / step).toInt())
        val progress = VoicePlayer.progress(uri)
        for (i in 0 until count) {
            // Sube hacia el centro; en las puntas quedan puntos
            val at = i.toFloat() / count
            val shape = if (at < 0.18f || at > 0.84f) 0f else 1f
            val h = 2 * d + shape * (4 + 20 * levels[i % levels.size]) * d
            p.alpha = if (progress > 0f && at >= progress) 100 else 255
            val x = left + i * step
            c.drawRoundRect(x, mid - h / 2, x + 2 * d, mid + h / 2, d, d, p)
        }
        p.alpha = 255
        if (VoicePlayer.current == uri) postInvalidateDelayed(60)
    }
}
