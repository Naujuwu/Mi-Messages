package com.mio.mensajes

import android.app.Activity
import android.app.AlarmManager
import android.app.Dialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Date

// Check In: si no confirmas 15 minutos después de la hora, se envía un aviso al contacto
object CheckIn {
    private const val GRACE = 15 * 60 * 1000L
    private val yellow = Color.rgb(255, 214, 10)

    class Plan(val at: Long, val place: String?) // place nulo = temporizador

    private fun hour(c: Context, at: Long) = android.text.format.DateFormat.getTimeFormat(c).format(Date(at))

    fun active(c: Context, to: String) = prefs(c).getString("checkin_${key(to)}", null)?.split('\t')
        ?.takeIf { it.size == 3 }

    private fun pending(c: Context, to: String, action: String) = PendingIntent.getBroadcast(c, 0,
        Intent(c, CheckInReceiver::class.java).setAction(action).setData(Uri.fromParts("checkin", to, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun start(c: Context, to: String, plan: Plan) {
        if (active(c, to) != null) finish(c, to, null)
        val time = hour(c, plan.at)
        send(c, to, if (plan.place == null) "🟡 Check In: temporizador, confirmo sobre las $time."
            else "🟡 Check In: voy a ${plan.place}, llego sobre las $time.")
        val warning = Later.add(c, to, "⚠️ Check In: no he confirmado que estoy bien. Debía hacerlo a las $time" +
            (plan.place?.let { " al llegar a $it" } ?: "") + ". Intenta comunicarte conmigo.", plan.at + GRACE)
        prefs(c).edit().putString("checkin_${key(to)}", "$warning\t${plan.at}\t${plan.place.orEmpty()}").apply()
        val alarms = c.getSystemService(AlarmManager::class.java)
        val ask = pending(c, to, "ask")
        if (android.os.Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.at, ask)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.at, ask)
    }

    // Quita el aviso pendiente y, si hay mensaje, se lo cuenta al contacto
    fun finish(c: Context, to: String, message: String?) {
        val now = active(c, to) ?: return
        now[0].toLongOrNull()?.let { Later.remove(c, it) }
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, to, "ask"))
        c.getSystemService(NotificationManager::class.java).cancel("checkin", key(to).hashCode())
        prefs(c).edit().remove("checkin_${key(to)}").apply()
        // Con destino, confirmar significa que ya llegó
        if (message != null) send(c, to,
            if (message == FINE && now[2].isNotEmpty()) "✅ Check In: llegué a ${now[2]}." else message)
    }

    fun ask(c: Context, to: String) {
        if (active(c, to) == null) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("checkin", "Check In", NotificationManager.IMPORTANCE_HIGH))
        nm.notify("checkin", key(to).hashCode(), Notification.Builder(c, "checkin")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Check In: ¿estás bien?")
            .setContentText("Confirma en 15 minutos o se enviará un aviso.")
            .addAction(Notification.Action.Builder(null,
                if (active(c, to)?.get(2).isNullOrEmpty()) "Estoy bien" else "Ya llegué", pending(c, to, "ok")).build())
            .setContentIntent(PendingIntent.getActivity(c, key(to).hashCode(),
                Intent(c, MainActivity::class.java).setData(Uri.fromParts("smsto", to, null)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build())
    }

    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun shape(c: Context, color: Int, radius: Int) =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(c, radius).toFloat() }
    private fun text(c: Context, t: String, size: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    // Tarjeta amarilla dentro del chat
    fun card(c: Context, dark: Boolean, title: String, detail: String,
             first: String, one: () -> Unit, second: String, two: () -> Unit): View {
        val ink = if (dark) Color.rgb(255, 232, 150) else Color.rgb(90, 55, 0)
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = shape(c, if (dark) Color.rgb(58, 48, 14) else Color.rgb(252, 246, 214), 24)
            setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
        }
        box.addView(Icon(c, "check", Color.BLACK).apply {
            background = shape(c, yellow, 20)
        }, LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)))
        box.addView(text(c, title, 17f, ink, true).apply { setPadding(0, dp(c, 8), 0, 0) })
        box.addView(text(c, detail, 15f, ink).apply { gravity = Gravity.CENTER })
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER }
        listOf(first to one, second to two).forEach { (name, run) ->
            row.addView(text(c, name, 15f, Color.BLACK, true).apply {
                gravity = Gravity.CENTER; background = shape(c, yellow, 20)
                setPadding(dp(c, 24), 0, dp(c, 24), 0); setOnClickListener { run() }
            }, LinearLayout.LayoutParams(-2, dp(c, 40)).apply { leftMargin = dp(c, 6); rightMargin = dp(c, 6) })
        }
        box.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(c, 12) })
        return box
    }

    fun time(c: Context, at: Long) = hour(c, at)

    // Último destino y duración usados; la primera vez, temporizador de 1 hora
    fun last(c: Context): Pair<String?, Long> =
        prefs(c).getString("checkin_last_place", null) to prefs(c).getLong("checkin_last_wait", 60 * 60_000L)

    fun remember(c: Context, place: String?, wait: Long) {
        val edit = prefs(c).edit().putLong("checkin_last_wait", wait)
        if (place == null) edit.remove("checkin_last_place") else edit.putString("checkin_last_place", place)
        edit.apply()
    }

    // "Calle 1, Ciudad, Región, País" se muestra como "Calle 1 • Ciudad"
    fun short(place: String) = place.split(", ").take(2).joinToString(" • ")

    private val going = Regex("^🟡 Check In: voy a (.+), llego sobre las (.+?)\\.?$")
    private val timing = Regex("^🟡 Check In: temporizador, confirmo sobre las (.+?)\\.?$")
    private val arrived = Regex("^✅ Check In: llegué a (.+)\\.$")
    private val missed = Regex("^⚠️ Check In: no he confirmado que estoy bien\\. Debía hacerlo a las (.+?)" +
        "(?: al llegar a (.+))?\\. Intenta comunicarte conmigo\\.$")
    private const val FINE = "✅ Check In: estoy bien."
    private const val CANCELLED = "Check In cancelado."

    // El mensaje viaja como texto (también llega por SMS) y en el chat se dibuja como tarjeta
    fun message(c: Context, body: String, mine: Boolean, dark: Boolean): View? {
        val said = body.trim()
        var place: String? = null
        var button = true
        val detail = going.find(said)?.let {
            place = it.groupValues[1]; short(it.groupValues[1]) + "\nSobre las " + it.groupValues[2]
        } ?: timing.find(said)?.let { "Temporizador\nSobre las " + it.groupValues[1] }
            ?: arrived.find(said)?.let {
                place = it.groupValues[1]; button = false
                (if (mine) "Llegué a " else "Llegó a ") + short(it.groupValues[1])
            }
            ?: missed.find(said)?.let {
                place = it.groupValues[2].ifEmpty { null }
                "Sin confirmar a las " + it.groupValues[1] + (place?.let { p -> "\n" + short(p) } ?: "")
            }
            ?: when (said) {
                FINE -> { button = false; if (mine) "Estoy bien" else "Está bien" }
                CANCELLED -> { button = false; "Terminado" }
                else -> return null
            }

        val ink = if (mine) { if (dark) Color.rgb(255, 232, 150) else Color.rgb(74, 46, 0) }
            else if (dark) Color.WHITE else Color.BLACK
        val fill = if (mine) { if (dark) Color.rgb(58, 48, 14) else Color.rgb(252, 246, 214) }
            else if (dark) Color.rgb(38, 38, 41) else Color.rgb(225, 225, 229)
        val d = c.resources.displayMetrics.density
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = object : android.graphics.drawable.Drawable() {
                private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = fill }
                override fun draw(canvas: android.graphics.Canvas) {
                    val w = bounds.width().toFloat()
                    canvas.save()
                    // La cola va a la derecha en los enviados y a la izquierda en los recibidos
                    if (!mine) canvas.scale(-1f, 1f, w / 2, 0f)
                    canvas.drawPath(bubblePath(w, bounds.height().toFloat(), d, true), paint)
                    canvas.restore()
                }
                override fun setAlpha(a: Int) { paint.alpha = a }
                override fun setColorFilter(f: android.graphics.ColorFilter?) { paint.colorFilter = f }
                @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            }
            setPadding(dp(c, if (mine) 18 else 24), dp(c, 18), dp(c, if (mine) 24 else 18), dp(c, 18))
            minimumWidth = dp(c, 250)
        }
        box.addView(Icon(c, "check", Color.BLACK).apply {
            background = shape(c, yellow, 22)
        }, LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)))
        box.addView(text(c, "Check In", 16f, ink, true).apply { setPadding(0, dp(c, 10), 0, 0) })
        box.addView(text(c, detail, 16f, ink).apply { gravity = Gravity.CENTER; maxWidth = dp(c, 220) })
        if (button) box.addView(text(c, "Detalles".tr, 15f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER; background = shape(c, yellow, 20)
            setPadding(dp(c, 30), 0, dp(c, 30), 0)
            setOnClickListener { details(c, dark, body, place) }
        }, LinearLayout.LayoutParams(-2, dp(c, 40)).apply { topMargin = dp(c, 16) })
        return box
    }

    private fun details(c: Context, dark: Boolean, body: String, place: String?) {
        val full = text(c, body, 15f, if (dark) Color.WHITE else Color.BLACK).apply {
            setPadding(dp(c, 8), 0, dp(c, 8), dp(c, 6))
        }
        val choices = ArrayList<Choice>()
        if (place != null) choices.add(Choice("Abrir en Mapas".tr) {
            try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))) }
            catch (e: Exception) { android.widget.Toast.makeText(c, "No hay una app de mapas".tr, android.widget.Toast.LENGTH_SHORT).show() }
        })
        choices.add(Choice("Cerrar".tr))
        iosAlert(c, dark, "Check In", full, choices)
    }

    // Vista previa dentro del cajón de texto: se envía con la flecha
    fun draft(c: Context, dark: Boolean, detail: String, change: () -> Unit, remove: () -> Unit): View {
        val ink = if (dark) Color.rgb(255, 232, 150) else Color.rgb(74, 46, 0)
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = shape(c, if (dark) Color.rgb(58, 48, 14) else Color.rgb(252, 246, 214), 24)
            setPadding(dp(c, 16), dp(c, 18), dp(c, 16), dp(c, 18))
        }
        box.addView(Icon(c, "check", Color.BLACK).apply {
            background = shape(c, yellow, 22)
        }, LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)))
        box.addView(text(c, "Check In", 16f, ink, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(c, 10), 0, 0)
        })
        box.addView(text(c, detail, 16f, ink).apply { gravity = Gravity.CENTER })
        box.addView(text(c, "Editar".tr, 15f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER; background = shape(c, yellow, 20)
            setPadding(dp(c, 34), 0, dp(c, 34), 0); setOnClickListener { change() }
        }, LinearLayout.LayoutParams(-2, dp(c, 40)).apply { topMargin = dp(c, 18) })
        val frame = android.widget.FrameLayout(c)
        frame.addView(box, android.widget.FrameLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(c, 28), dp(c, 8), dp(c, 28), dp(c, 8))
        })
        // La X descarta la vista previa
        frame.addView(Icon(c, "x", Color.WHITE).apply {
            background = android.graphics.drawable.InsetDrawable(shape(c, Color.rgb(142, 142, 147), 12), dp(c, 6))
            contentDescription = "Quitar Check In".tr; setOnClickListener { remove() }
        }, android.widget.FrameLayout.LayoutParams(dp(c, 36), dp(c, 36), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(c, 16); rightMargin = dp(c, 36)
        })
        return frame
    }

    // Pantalla completa: "Al llegar".tr o "Con temporizador".tr
    fun screen(a: Activity, dark: Boolean, name: String, done: (Plan) -> Unit) {
        val fg = if (dark) Color.WHITE else Color.BLACK
        val gray = Color.rgb(142, 142, 147)
        val back = if (dark) Color.rgb(28, 28, 30) else Color.rgb(242, 242, 247)
        val cell = if (dark) Color.rgb(44, 44, 46) else Color.WHITE
        val blue = Color.rgb(10, 132, 255)
        val dialog = Dialog(a)
        val navBottom = if (android.os.Build.VERSION.SDK_INT >= 30)
            a.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0 else 0
        // Sólido y redondeado solo arriba: no depende del desenfoque del teléfono
        fun sheet() = android.graphics.drawable.GradientDrawable().apply {
            setColor(back)
            val r = dp(a, 30).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        val page = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 24) + navBottom)
            background = sheet()
        }
        var arrive = true
        var place: Pair<String, Location>? = null
        var mode = 0
        var extra = 0

        val speeds = listOf(tx("Auto", "Car") to 30.0, tx("Transporte público", "Transit") to 18.0, tx("Caminando", "Walking") to 4.8)
        fun here(): Location? {
            if (a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                return null
            val lm = a.getSystemService(LocationManager::class.java)
            return lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        }
        val real = HashMap<Int, Int>()
        // Ruta real si ya llegó; si no, estimación por distancia en línea recta
        fun minutes(i: Int): Int? {
            real[i]?.let { return it }
            val from = here() ?: return null
            val to = place?.second ?: return null
            return maxOf(1, (from.distanceTo(to) / 1000.0 * 1.3 / speeds[i].second * 60).toInt())
        }

        val head = FrameLayout(a)
        fun round(t: String, fill: Int, color: Int, side: Int, run: () -> Unit) = head.addView(
            text(a, t, 20f, color).apply {
                gravity = Gravity.CENTER; background = LiquidGlass(a.resources.displayMetrics.density, dark, 24, fill); setOnClickListener { run() }
            }, FrameLayout.LayoutParams(dp(a, 46), dp(a, 46), side))
        head.addView(text(a, "Check In", 18f, fg, true),
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val tabs = LinearLayout(a).apply {
            background = shape(a, if (dark) Color.rgb(50, 50, 52) else Color.rgb(225, 225, 230), 22)
            setPadding(dp(a, 3), dp(a, 3), dp(a, 3), dp(a, 3))
        }
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

        val now = java.util.Calendar.getInstance()
        val hours = Wheel(a, (0..23).map { "$it h" }, false, fg, gray, Paint.Align.CENTER)
        val mins = Wheel(a, (0..11).map { "${it * 5} min" }, true, fg, gray, Paint.Align.CENTER)
        hours.select(1); mins.select(0)
        listOf(hours, mins).forEach { w ->
            w.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        }
        fun timer() = (hours.index * 60 + mins.index * 5) * 60_000L
        val note = text(a, "", 13f, gray).apply { setPadding(dp(a, 8), dp(a, 8), dp(a, 8), 0) }
        fun warn(at: Long) {
            note.text = tx("Se te preguntará a las ${hour(a, at)}. Si no respondes en 15 minutos, se avisará a $name.", "You'll be asked at ${hour(a, at)}. If you don't answer in 15 minutes, $name will be notified.")
        }
        hours.changed = { warn(System.currentTimeMillis() + timer()) }
        mins.changed = { warn(System.currentTimeMillis() + timer()) }

        fun section(t: String) = body.addView(text(a, t, 14f, gray, true).apply {
            setPadding(dp(a, 8), dp(a, 18), 0, dp(a, 8))
        })
        lateinit var fill: () -> Unit
        val token = prefs(a).getString("mapbox", null).orEmpty()
        // Tiempos reales por calles (Mapbox); el transporte público sigue siendo aproximado
        fun routes() {
            val from = here() ?: return
            val target = place ?: return
            if (token.isEmpty()) return
            listOf(0 to "driving-traffic", 2 to "walking").forEach { (i, profile) ->
                Thread {
                    val minutes = try {
                        val url = java.net.URL(String.format(java.util.Locale.US,
                            "https://api.mapbox.com/directions/v5/mapbox/%s/%.6f,%.6f;%.6f,%.6f?overview=false&access_token=%s",
                            profile, from.longitude, from.latitude, target.second.longitude, target.second.latitude,
                            Uri.encode(token)))
                        val link = url.openConnection() as java.net.HttpURLConnection
                        link.connectTimeout = 8000; link.readTimeout = 8000
                        val json = link.inputStream.bufferedReader().use { it.readText() }
                        val seconds = org.json.JSONObject(json).getJSONArray("routes").getJSONObject(0).getDouble("duration")
                        maxOf(1, Math.ceil(seconds / 60).toInt())
                    } catch (e: Exception) { null }
                    a.runOnUiThread {
                        if (minutes != null && place === target && dialog.isShowing) { real[i] = minutes; fill() }
                    }
                }.start()
            }
        }
        fun chose(name: String, spot: Location) {
            place = name to spot; extra = 0; real.clear()
            // Si algo falla al pintar el destino, se muestra en vez de quedar la pantalla igual
            try {
                arrive = true; fill(); routes()
                Toast.makeText(a, tx("Destino: $name", "Destination: $name"), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(a, tx("No se pudo poner el destino: $e", "Couldn't set the destination: $e"), Toast.LENGTH_LONG).show()
            }
        }
        fun search() {
            if (token.isNotEmpty()) { pickDestination(a, dark, token, here(), place?.second, ::chose); return }
            val field = EditText(a).apply { hint = "Dirección o lugar".tr; isSingleLine = true }
            android.app.AlertDialog.Builder(a).setTitle("Destino".tr).setView(field)
                .setNegativeButton("Cancelar".tr, null)
                .setPositiveButton("Buscar".tr) { _, _ ->
                    val query = field.text.toString().trim()
                    if (query.isNotEmpty()) Thread {
                        val found = try {
                            @Suppress("DEPRECATION")
                            android.location.Geocoder(a).getFromLocationName(query, 1)?.firstOrNull()
                        } catch (e: Exception) { null }
                        a.runOnUiThread {
                            if (found == null) Toast.makeText(a, "No encontré ese lugar".tr, Toast.LENGTH_SHORT).show()
                            else chose(query, Location("").apply { latitude = found.latitude; longitude = found.longitude })
                        }
                    }.start()
                }.show()
        }
        fill = {
            body.removeAllViews()
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).background =
                if ((i == 0) == arrive) shape(a, if (dark) Color.rgb(99, 99, 102) else Color.WHITE, 19) else null
            (note.parent as? ViewGroup)?.removeView(note)
            if (arrive) {
                section(tx("DESTINO", "DESTINATION"))
                val box = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL; background = shape(a, cell, 22); clipToOutline = true
                }
                val target = place
                if (target != null) {
                    val map = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    val frame = FrameLayout(a)
                    frame.addView(map, FrameLayout.LayoutParams(-1, -1))
                    // Zona de llegada y marcador rojo sobre el centro del mapa
                    frame.addView(android.view.View(a).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL; setColor(Color.argb(45, 10, 132, 255)); setStroke(dp(a, 2), blue)
                        }
                        scaleY = 0.64f
                    }, FrameLayout.LayoutParams(dp(a, 110), dp(a, 110), Gravity.CENTER))
                    frame.addView(Icon(a, "mappin", Color.WHITE).apply {
                        background = shape(a, Color.rgb(255, 45, 85), 22); elevation = dp(a, 4).toFloat()
                    }, FrameLayout.LayoutParams(dp(a, 44), dp(a, 44), Gravity.CENTER))
                    box.addView(frame, LinearLayout.LayoutParams(-1, dp(a, 170)))
                    Lugar.snapshot(a, target.second.latitude, target.second.longitude) { map.setImageBitmap(it) }
                }
                val row = LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(a, 16), dp(a, 12), dp(a, 12), dp(a, 12))
                }
                row.addView(text(a, target?.first ?: "Elige a dónde vas".tr, 17f, fg), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text(a, if (target == null) "Elegir".tr else "Cambiar".tr, 15f, Color.WHITE, true).apply {
                    background = shape(a, blue, 18); setPadding(dp(a, 16), dp(a, 7), dp(a, 16), dp(a, 7))
                    setOnClickListener { search() }
                })
                box.addView(row)
                body.addView(box)
                section("Tiempo estimado de viaje".tr)
                val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = shape(a, cell, 22) }
                speeds.forEachIndexed { i, way ->
                    val item = LinearLayout(a).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(a, 18), dp(a, 10), dp(a, 18), dp(a, 10))
                        setOnClickListener { mode = i; fill() }
                    }
                    val estimate = minutes(i)?.let { "${it + extra} min" } ?: tx("Sin estimación (30 min)", "No estimate (30 min)")
                    item.addView(Icon(a, listOf("car_fill", "tram_fill", "figure_walk")[i], fg),
                        LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)).apply { rightMargin = dp(a, 12) })
                    item.addView(text(a, "${way.first}\n$estimate", 16f, fg), LinearLayout.LayoutParams(0, -2, 1f))
                    if (mode == i) item.addView(Icon(a, "check", blue), LinearLayout.LayoutParams(dp(a, 32), dp(a, 32)))
                    list.addView(item)
                }
                list.addView(text(a, "Añadir 15 minutos".tr + (if (extra > 0) " (+$extra)" else ""), 16f, blue).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(a, 14), 0, dp(a, 14))
                    setOnClickListener { extra += 15; fill() }
                })
                body.addView(list)
                warn(System.currentTimeMillis() + ((minutes(mode) ?: 30) + extra) * 60_000L)
            } else {
                section(tx("TEMPORIZADOR", "TIMER"))
                val wheels = LinearLayout(a).apply { background = shape(a, cell, 22) }
                listOf(hours, mins).forEach {
                    (it.parent as? ViewGroup)?.removeView(it)
                    wheels.addView(it, LinearLayout.LayoutParams(0, -1, 1f))
                }
                body.addView(wheels, LinearLayout.LayoutParams(-1, dp(a, 210)))
                warn(System.currentTimeMillis() + timer())
            }
            body.addView(note)
        }

        round("✕", cell, fg, Gravity.START) { dialog.dismiss() }
        val ok = Icon(a, "check", Color.WHITE).apply { background = LiquidGlass(a.resources.displayMetrics.density, dark, 24, blue) }
        head.addView(ok, FrameLayout.LayoutParams(dp(a, 46), dp(a, 46), Gravity.END))
        ok.setOnClickListener {
            val target = place
            if (arrive && target == null) Toast.makeText(a, "Elige el destino".tr, Toast.LENGTH_SHORT).show()
            else if (!arrive && timer() == 0L) Toast.makeText(a, "Elige un tiempo".tr, Toast.LENGTH_SHORT).show()
            else {
                dialog.dismiss()
                val wait = if (arrive) ((minutes(mode) ?: 30) + extra) * 60_000L else timer()
                done(Plan(System.currentTimeMillis() + wait, if (arrive) target?.first else null))
            }
        }
        listOf("Al llegar".tr, "Con temporizador".tr).forEachIndexed { i, t ->
            tabs.addView(text(a, t, 15f, fg, true).apply {
                gravity = Gravity.CENTER; setOnClickListener { arrive = i == 0; fill() }
            }, LinearLayout.LayoutParams(0, dp(a, 38), 1f))
        }
        page.addView(head)
        page.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 14) })
        page.addView(ScrollView(a).apply { addView(body); isVerticalScrollBarEnabled = false },
            LinearLayout.LayoutParams(-1, 0, 1f))
        fill()

        // Primera vez: explicación con "Continuar".tr
        val root = FrameLayout(a).apply { addView(page) }
        if (!prefs(a).getBoolean("checkin_intro", false)) {
            page.visibility = View.INVISIBLE
            val intro = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(a, 28), 0, dp(a, 28), dp(a, 24) + navBottom); background = sheet()
            }
            intro.addView(Icon(a, "check", Color.BLACK).apply {
                background = shape(a, yellow, 45)
            }, LinearLayout.LayoutParams(dp(a, 90), dp(a, 90)))
            intro.addView(text(a, "Avisa que llegaste bien con Check In".tr, 26f, fg, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(a, 28), 0, dp(a, 14))
            })
            intro.addView(text(a, tx("Confirmas al llegar o al terminar el temporizador. Si no lo haces, se envía ", "Confirm when you arrive or when the timer ends. If you don't, we send ") +
                tx("un aviso. Tu teléfono debe estar encendido y con señal; no sustituye a una llamada de emergencia.", "an alert. Your phone must be on with signal; this doesn't replace an emergency call."),
                15f, gray).apply { gravity = Gravity.CENTER })
            intro.addView(text(a, "Continuar".tr, 17f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = shape(a, blue, 26)
                setOnClickListener {
                    prefs(a).edit().putBoolean("checkin_intro", true).apply()
                    root.removeView(intro); page.visibility = View.VISIBLE
                }
            }, LinearLayout.LayoutParams(-1, dp(a, 52)).apply { topMargin = dp(a, 40) })
            root.addView(intro)
        }
        if (a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION), 77)

        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.window?.let {
            it.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            it.setGravity(Gravity.BOTTOM)
            it.setWindowAnimations(R.style.Suave)
            it.navigationBarColor = back
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                it.setDecorFitsSystemWindows(false)
                it.attributes = it.attributes.apply { fitInsetsTypes = 0 }
                it.navigationBarColor = Color.TRANSPARENT
                it.isNavigationBarContrastEnforced = false
                it.insetsController?.setSystemBarsAppearance(
                    if (dark) 0 else android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            }
        }
        dialog.show()
        BarraTexto.watch(dialog.window?.decorView)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, a.resources.displayMetrics.heightPixels * 92 / 100)
    }
}

class CheckInReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val to = i.data?.schemeSpecificPart ?: return
        if (i.action == "ok") CheckIn.finish(c, to, "✅ Check In: estoy bien.") else CheckIn.ask(c, to)
    }
}
