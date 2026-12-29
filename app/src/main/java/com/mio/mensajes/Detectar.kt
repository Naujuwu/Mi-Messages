package com.mio.mensajes

import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.text.SpannableString
import android.text.style.UnderlineSpan
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.TextView
import java.util.Calendar

// Subraya fechas, horas, teléfonos, correos y enlaces; al tocarlos abre la app que corresponde
object Detectar {
    var locked = false // mientras se seleccionan mensajes, tocar solo selecciona

    private enum class Kind { TIME, DATE, PHONE, MAIL, WEB }
    private class Hit(val from: Int, val to: Int, val kind: Kind, val value: String)

    private val months = listOf("enero|january", "febrero|february", "marzo|march", "abril|april", "mayo|may",
        "junio|june", "julio|july", "agosto|august", "septiembre|setiembre|september", "octubre|october",
        "noviembre|november", "diciembre|december")
    private val days = listOf("domingo|sunday", "lunes|monday", "martes|tuesday", "miércoles|miercoles|wednesday",
        "jueves|thursday", "viernes|friday", "sábado|sabado|saturday")
    private val month = months.joinToString("|")

    private fun word(body: String) = Regex("(?<![\\p{L}\\d])(?:$body)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)

    private val time = word("(?:[01]?\\d|2[0-3]):[0-5]\\d(?:\\s?[ap]\\.?\\s?m\\.?)?|(?:1[0-2]|0?[1-9])\\s?[ap]\\.?m\\.?|(?<=a las )(?:1[0-2]|[1-9])")
    private val date = word("\\d{1,2}/\\d{1,2}(?:/(?:\\d{4}|\\d{2}))?|\\d{1,2} de (?:$month)(?: de \\d{4})?|" +
        "(?:$month) \\d{1,2}(?:st|nd|rd|th)?(?:,? \\d{4})?|pasado mañana|(?<!la )mañana|hoy|tomorrow|tonight|today|" +
        days.joinToString("|"))

    private fun find(text: String): List<Hit> {
        val found = ArrayList<Hit>()
        fun add(from: Int, to: Int, kind: Kind) {
            if (found.none { from < it.to && to > it.from }) found.add(Hit(from, to, kind, text.substring(from, to)))
        }
        val mail = android.util.Patterns.EMAIL_ADDRESS.matcher(text)
        while (mail.find()) add(mail.start(), mail.end(), Kind.MAIL)
        val web = android.util.Patterns.WEB_URL.matcher(text)
        while (web.find()) {
            val u = web.group()
            if (u.startsWith("http", true) || u.startsWith("www.", true) || u.contains("/") && u.contains("."))
                add(web.start(), web.end(), Kind.WEB)
        }
        date.findAll(text).forEach { add(it.range.first, it.range.last + 1, Kind.DATE) }
        time.findAll(text).forEach { add(it.range.first, it.range.last + 1, Kind.TIME) }
        val phone = android.util.Patterns.PHONE.matcher(text)
        while (phone.find()) if (phone.group().count { it.isDigit() } in 7..15) add(phone.start(), phone.end(), Kind.PHONE)
        return found
    }

    // Fecha del evento, contando "mañana" o "viernes" desde el día en que llegó el mensaje
    private fun moment(text: String, hit: Hit, sent: Long): Pair<Long, Boolean> {
        val all = find(text)
        val day = if (hit.kind == Kind.DATE) hit.value else all.firstOrNull { it.kind == Kind.DATE }?.value
        val hour = if (hit.kind == Kind.TIME) hit.value else all.firstOrNull { it.kind == Kind.TIME }?.value
        val at = Calendar.getInstance().apply { timeInMillis = sent; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        day?.lowercase()?.let { d ->
            val numbers = Regex("\\d+").findAll(d).map { it.value.toInt() }.toList()
            val named = months.indexOfFirst { m -> m.split("|").any { d.contains(it) } }
            val weekday = days.indexOfFirst { n -> n.split("|").any { d == it } }
            fun year(n: Int?) { if (n != null) at.set(Calendar.YEAR, if (n < 100) 2000 + n else n) }
            if (d == "pasado mañana") at.add(Calendar.DAY_OF_YEAR, 2)
            else if (d == "mañana" || d == "tomorrow") at.add(Calendar.DAY_OF_YEAR, 1)
            else if (weekday >= 0) at.add(Calendar.DAY_OF_YEAR, (weekday + 1 - at.get(Calendar.DAY_OF_WEEK) + 6) % 7 + 1)
            else if (named >= 0 && numbers.isNotEmpty()) {
                year(numbers.getOrNull(1)); at.set(Calendar.MONTH, named); at.set(Calendar.DAY_OF_MONTH, numbers[0])
            } else if (d.contains("/") && numbers.size >= 2) {
                year(numbers.getOrNull(2)); at.set(Calendar.MONTH, numbers[1] - 1); at.set(Calendar.DAY_OF_MONTH, numbers[0])
            }
        }
        if (hour == null) return at.timeInMillis to true
        val h = hour.lowercase()
        val parts = Regex("\\d+").findAll(h).map { it.value.toInt() }.toList()
        var value = parts[0]
        if (h.contains("p") && value < 12) value += 12
        else if (h.contains("a") && value == 12) value = 0
        else if (!h.contains("a") && value in 1..6) value += 12 // "3:30" suele ser de la tarde
        at.set(Calendar.HOUR_OF_DAY, value); at.set(Calendar.MINUTE, parts.getOrElse(1) { 0 })
        return at.timeInMillis to false
    }

    private fun run(view: TextView, text: String, hit: Hit, sent: Long) {
        val intent = when (hit.kind) {
            Kind.PHONE -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", hit.value, null))
            Kind.MAIL -> Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${hit.value}"))
            Kind.WEB -> Intent(Intent.ACTION_VIEW, Uri.parse(if (hit.value.startsWith("http", true)) hit.value else "https://${hit.value}"))
            else -> {
                val (at, allDay) = moment(text, hit, sent)
                Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, text.take(60))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, at + 3600000L)
                    .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            }
        }
        try { view.context.startActivity(intent) } catch (e: Exception) {
            android.widget.Toast.makeText(view.context, "No hay una app para abrirlo".tr, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun apply(view: TextView, sent: Long) {
        if (view.background == null) return // solo burbujas, no las listas
        val text = view.text.toString()
        val hits = find(text)
        if (hits.isEmpty()) return
        val styled = SpannableString(view.text)
        hits.forEach { styled.setSpan(UnderlineSpan(), it.from, it.to, 0) }
        view.text = styled
        var x = 0f
        var y = 0f
        view.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { x = e.x; y = e.y }
            val slop = ViewConfiguration.get(view.context).scaledTouchSlop
            val tap = e.actionMasked == MotionEvent.ACTION_UP && !locked &&
                e.eventTime - e.downTime < ViewConfiguration.getLongPressTimeout() &&
                Math.abs(e.x - x) < slop && Math.abs(e.y - y) < slop
            val layout = view.layout
            if (!tap || layout == null) return@setOnTouchListener false
            val px = e.x - view.totalPaddingLeft
            val line = layout.getLineForVertical((e.y - view.totalPaddingTop).toInt())
            val offset = layout.getOffsetForHorizontal(line, px)
            val hit = hits.firstOrNull { offset >= it.from && offset <= it.to && px >= layout.getLineLeft(line) && px <= layout.getLineRight(line) }
                ?: return@setOnTouchListener false
            val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
            view.onTouchEvent(cancel); cancel.recycle()
            run(view, text, hit, sent)
            true
        }
    }
}
