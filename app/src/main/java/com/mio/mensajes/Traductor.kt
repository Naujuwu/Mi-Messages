package com.mio.mensajes

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.LineBackgroundSpan
import android.text.style.RelativeSizeSpan
import android.util.LruCache
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

// Traducción dentro del teléfono. Cada chat recuerda en qué idioma escribe la otra persona
object Traductor {
    private const val MINE = "es"
    private val names = linkedMapOf("en" to "Inglés", "fr" to "Francés", "pt" to "Portugués", "it" to "Italiano",
        "de" to "Alemán", "ja" to "Japonés", "ko" to "Coreano", "zh" to "Chino")
    private val engines = HashMap<String, Translator>()
    private val cache = LruCache<String, String>(400)

    fun lang(c: Context, chat: String): String? = prefs(c).getString("tr_" + key(chat), null)

    fun name(code: String) = names[code] ?: code

    fun choose(c: Context, chat: String, done: () -> Unit) {
        val codes = names.keys.toList()
        val items = (listOf("No traducir") + codes.map { name(it) }).toTypedArray()
        AlertDialog.Builder(c).setTitle("¿En qué idioma te escribe?")
            .setItems(items) { _, i ->
                val edit = prefs(c).edit()
                if (i == 0) edit.remove("tr_" + key(chat)) else edit.putString("tr_" + key(chat), codes[i - 1])
                edit.apply()
                done()
            }.show()
    }

    private fun translate(c: Context, text: String, from: String, to: String, done: (String) -> Unit) {
        val id = "$from>$to:$text"
        cache.get(id)?.let { done(it); return }
        val engine = engines.getOrPut("$from>$to") {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
        }
        fun fail() = Toast.makeText(c, "No se pudo traducir. La primera vez necesita internet.", Toast.LENGTH_SHORT).show()
        engine.downloadModelIfNeeded()
            .addOnSuccessListener {
                engine.translate(text)
                    .addOnSuccessListener { cache.put(id, it); done(it) }
                    .addOnFailureListener { fail() }
            }
            .addOnFailureListener { fail() }
    }

    // De mi idioma al de la otra persona
    fun outgoing(c: Context, chat: String, text: String, done: (String) -> Unit) {
        val code = lang(c, chat) ?: return
        translate(c, text, MINE, code, done)
    }

    private fun entry(chat: String, sent: String) = "tro_${key(chat)}_${sent.trim().hashCode()}"

    fun remember(c: Context, chat: String, sent: String, original: String) {
        prefs(c).edit().putString(entry(chat, sent), original).apply()
    }

    // Original en gris, raya y traducción, como en iOS
    fun show(view: TextView, chat: String, mine: Boolean, body: String) {
        val c = view.context
        val code = lang(c, chat) ?: return
        if (body.isBlank() || body == PHOTO_TEXT || body == VIDEO_TEXT || body == AUDIO_TEXT) return
        if (Links.first(body) != null || Lugar.find(body) != null) return
        if (mine) {
            val original = prefs(c).getString(entry(chat, body), null) ?: return
            paint(view, body, original)
        } else translate(c, body, code, MINE) {
            if (!it.equals(body, true)) paint(view, body, it)
        }
    }

    private fun paint(view: TextView, small: String, big: String) {
        val color = view.currentTextColor
        val faint = Color.argb(150, Color.red(color), Color.green(color), Color.blue(color))
        val out = SpannableStringBuilder(small)
        out.setSpan(RelativeSizeSpan(0.8f), 0, out.length, 0)
        out.setSpan(ForegroundColorSpan(faint), 0, out.length, 0)
        out.append("\n")
        val gap = out.length
        out.append(" \n")
        out.setSpan(RelativeSizeSpan(0.7f), gap, out.length, 0)
        out.setSpan(Rule(faint), gap, gap + 1, 0)
        out.append(big)
        view.text = out
    }

    private class Rule(private val color: Int) : LineBackgroundSpan {
        override fun drawBackground(canvas: Canvas, paint: Paint, left: Int, right: Int, top: Int, baseline: Int,
                                    bottom: Int, text: CharSequence, start: Int, end: Int, lineNumber: Int) {
            val before = paint.color
            paint.color = color
            val middle = (top + bottom) / 2f
            canvas.drawRect(left.toFloat(), middle, right.toFloat(), middle + 2f, paint)
            paint.color = before
        }
    }
}
