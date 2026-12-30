package com.mio.mensajes

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

// Eliminados: los mensajes se ocultan 30 días y se pueden recuperar.
// "gone" guarda "conversación|fecha del mensaje|fecha en que se borró"
class Bin(val thread: Long, val address: String, val dates: List<Long>, val at: Long)

private const val DAY = 86_400_000L

fun gone(c: Context): Set<String> = prefs(c).getStringSet("gone", emptySet()) ?: emptySet()

fun softDelete(c: Context, thread: String, date: Long) {
    prefs(c).edit().putStringSet("gone", gone(c) + "$thread|$date|${System.currentTimeMillis()}").apply()
}

private fun forget(c: Context, bin: Bin) {
    val dates = bin.dates.map { "${bin.thread}|$it|" }
    prefs(c).edit()
        .putStringSet("gone", gone(c).filterNot { entry -> dates.any { entry.startsWith(it) } }.toSet())
        .remove("del_" + key(bin.address)).remove("delat_" + key(bin.address)).apply()
}

fun erase(c: Context, bin: Bin) {
    bin.dates.forEach { deleteAt(c, "${bin.thread}", it) }
    forget(c, bin)
}

fun bins(c: Context): List<Bin> {
    val saved = prefs(c)
    val removed = gone(c).map { it.split("|") }.groupBy { it[0].toLong() }
    val threads = LinkedHashSet(removed.keys)
    loadMessages(c, null, null, true).forEach {
        if (it.date <= saved.getLong("del_" + key(it.address), 0L)) threads.add(it.thread)
    }
    val now = System.currentTimeMillis()
    return threads.mapNotNull { thread ->
        val all = loadMessages(c, "thread_id=?", arrayOf("$thread"), true)
        val address = all.firstOrNull()?.address ?: return@mapNotNull null
        val cut = saved.getLong("del_" + key(address), 0L)
        val times = removed[thread].orEmpty().associate { it[1].toLong() to it[2].toLong() }
        val dates = all.filter { it.date <= cut || it.date in times }.map { it.date }
        if (dates.isEmpty()) return@mapNotNull null
        var at = times.values.maxOrNull() ?: 0L
        if (cut > 0) {
            val stamp = "delat_" + key(address)
            if (!saved.contains(stamp)) saved.edit().putLong(stamp, now).apply()
            at = maxOf(at, saved.getLong(stamp, now))
        }
        val bin = Bin(thread, address, dates, at)
        // Pasados 30 días se borran para siempre
        if (now - at > 30 * DAY) { erase(c, bin); null } else bin
    }.sortedByDescending { it.at }
}

fun restore(c: Context, list: List<Bin>) = list.forEach { forget(c, it) }

fun fillBin(c: Context, box: LinearLayout, dark: Boolean, chosen: HashSet<Long>,
    name: (String) -> String, face: (String) -> View, redraw: () -> Unit) {
    val d = c.resources.displayMetrics.density
    fun px(v: Int) = (v * d).toInt()
    val fg = if (dark) Color.WHITE else Color.BLACK
    val dim = Color.rgb(142, 142, 147)
    fun text(t: String, size: Float, color: Int) = TextView(c).apply { text = t; textSize = size; setTextColor(color) }
    box.addView(text("Las conversaciones muestran los días que faltan para su eliminación. ".tr +
        "Pasados esos días, los mensajes se eliminan de forma permanente.".tr, 13f, dim).apply {
        gravity = Gravity.CENTER; setPadding(px(28), px(6), px(28), px(14))
    })
    val list = bins(c)
    list.forEach { bin ->
        val on = bin.thread in chosen
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), px(10), px(16), px(10))
            if (on) setBackgroundColor(Color.argb(60, 142, 142, 147))
            setOnClickListener { if (!chosen.remove(bin.thread)) chosen.add(bin.thread); redraw() }
        }
        row.addView(Icon(c, "check", if (on) Color.WHITE else Color.TRANSPARENT).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (on) setColor(Color.rgb(10, 132, 255)) else setStroke(px(2), dim)
            }
        }, LinearLayout.LayoutParams(px(24), px(24)).apply { rightMargin = px(14) })
        row.addView(face(bin.address), LinearLayout.LayoutParams(px(48), px(48)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, px(8), 0) }
        col.addView(text(name(bin.address), 17f, fg).apply { typeface = Typeface.DEFAULT_BOLD; isSingleLine = true })
        col.addView(text(if (bin.dates.size == 1) "1 mensaje" else "${bin.dates.size} mensajes", 15f, dim))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        val left = 30 - (System.currentTimeMillis() - bin.at) / DAY
        row.addView(text(if (left == 1L) tx("1 día", "1 day") else tx("$left días", "$left days"), 15f, dim))
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    if (list.isEmpty()) box.addView(text("No hay mensajes eliminados".tr, 16f, dim).apply {
        gravity = Gravity.CENTER; setPadding(0, px(60), 0, 0)
    })
}

// Recuperar o borrar lo elegido; sin selección se aplica a todo
fun binAction(c: Context, dark: Boolean, chosen: HashSet<Long>, recover: Boolean, after: () -> Unit) {
    val list = bins(c).filter { chosen.isEmpty() || it.thread in chosen }
    val count = list.sumOf { it.dates.size }
    if (count == 0) return
    val words = if (count == 1) "1 mensaje" else "$count mensajes"
    val run = {
        if (recover) restore(c, list) else list.forEach { erase(c, it) }
        chosen.clear(); after()
    }
    iosAlert(c, dark, if (recover) "Se recuperarán estos mensajes.".tr else "Se borrarán para siempre.".tr, null, listOf(
        Choice((if (recover) "Recuperar ".tr else "Borrar ".tr) + words,
            if (recover) Color.rgb(10, 132, 255) else Color.rgb(255, 69, 58), run),
        Choice("Cancelar".tr)))
}
