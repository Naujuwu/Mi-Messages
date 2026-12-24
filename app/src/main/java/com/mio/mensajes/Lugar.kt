package com.mio.mensajes

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.net.Uri
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

// Ubicación: viaja como coordenadas en texto (sin enlace) y aquí se dibuja como mapa
object Lugar {
    private val spot = Regex("Mi ubicacion: (-?\\d{1,2}\\.\\d+), (-?\\d{1,3}\\.\\d+)")
    private val pool = Executors.newFixedThreadPool(2)
    private val maps = LruCache<String, Bitmap>(12)

    fun text(lat: Double, lon: Double) = String.format(Locale.US, "Mi ubicacion: %.6f, %.6f", lat, lon)

    fun find(body: String): Pair<Double, Double>? = spot.find(body)?.let {
        it.groupValues[1].toDouble() to it.groupValues[2].toDouble()
    }

    fun note(body: String) = body.replace(spot, "").trim()

    // Une las piezas de OpenStreetMap alrededor del punto y marca el centro
    private fun draw(c: Context, lat: Double, lon: Double, width: Int = 768, height: Int = 512): Bitmap {
        val zoom = 16
        val tiles = (1 shl zoom).toDouble()
        val x = (lon + 180) / 360 * tiles
        val y = (1 - asinh(tan(lat * PI / 180)) / PI) / 2 * tiles
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        // Con clave de Mapbox se usa su mapa; si falla o no hay clave, OpenStreetMap
        val mapbox = prefs(c).getString("mapbox", null)?.takeIf { it.isNotEmpty() }?.let { mapbox(it, lat, lon, width, height) }
        canvas.drawColor(Color.rgb(232, 232, 226))
        val left = x * 256 - width / 2
        val top = y * 256 - height / 2
        if (mapbox != null) canvas.drawBitmap(mapbox, null, android.graphics.Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        else for (tx in floor(left / 256).toInt()..floor((left + width) / 256).toInt()) {
            for (ty in floor(top / 256).toInt()..floor((top + height) / 256).toInt()) {
                val file = java.io.File(c.cacheDir, "map_${zoom}_${tx}_$ty.png")
                if (!file.exists()) {
                    val link = URL("https://tile.openstreetmap.org/$zoom/$tx/$ty.png").openConnection() as HttpURLConnection
                    link.setRequestProperty("User-Agent", "MiMessages/5.0 (com.mio.mensajes)")
                    link.connectTimeout = 10000
                    link.readTimeout = 10000
                    try {
                        val data = link.inputStream.use { it.readBytes() }
                        file.writeBytes(data)
                    } finally {
                        link.disconnect()
                    }
                }
                BitmapFactory.decodeFile(file.path)?.let {
                    canvas.drawBitmap(it, (tx * 256 - left).toFloat(), (ty * 256 - top).toFloat(), null)
                }
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = width / 2f
        val cy = height / 2f
        paint.color = Color.argb(60, 10, 132, 255); canvas.drawCircle(cx, cy, 56f, paint)
        paint.color = Color.WHITE; canvas.drawCircle(cx, cy, 22f, paint)
        paint.color = Color.rgb(10, 132, 255); canvas.drawCircle(cx, cy, 16f, paint)
        // La imagen de Mapbox ya trae su atribución
        if (mapbox != null) return image
        paint.color = Color.argb(200, 255, 255, 255)
        canvas.drawRect(width - 260f, height - 30f, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.DKGRAY; paint.textSize = 20f
        canvas.drawText("© OpenStreetMap", width - 250f, height - 8f, paint)
        return image
    }

    // Imagen del mapa para adjuntar al MMS; llega en el hilo principal
    fun snapshot(c: Context, lat: Double, lon: Double, done: (Bitmap?) -> Unit) {
        val app = c.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        pool.execute {
            val image = maps.get(text(lat, lon) + " 768x512") ?: try { draw(app, lat, lon) } catch (e: Exception) { null }
            main.post { done(image) }
        }
    }

    private fun mapbox(token: String, lat: Double, lon: Double, width: Int, height: Int): Bitmap? = try {
        val url = "https://api.mapbox.com/styles/v1/mapbox/navigation-night-v1/static/" +
            String.format(Locale.US, "%.6f,%.6f,15.16/%dx%d@2x", lon, lat, width / 2, height / 2) + "?access_token=" + Uri.encode(token)
        val link = URL(url).openConnection() as HttpURLConnection
        link.connectTimeout = 10000
        link.readTimeout = 10000
        try { link.inputStream.use { BitmapFactory.decodeStream(it) } } finally { link.disconnect() }
    } catch (e: Exception) { null }

    private fun askToken(c: Context, saved: () -> Unit) {
        val input = android.widget.EditText(c).apply { hint = "pk.…"; isSingleLine = true }
        android.app.AlertDialog.Builder(c).setTitle("Clave de Mapbox")
            .setMessage("Pega tu token público (empieza por pk.). Déjalo vacío para usar OpenStreetMap.")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val token = input.text.toString().trim()
                if (token.isNotEmpty() && !token.startsWith("pk."))
                    Toast.makeText(c, "Usa el token público, el que empieza por pk.", Toast.LENGTH_LONG).show()
                else {
                    prefs(c).edit().putString("mapbox", token).apply()
                    maps.evictAll()
                    saved()
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun load(view: ImageView, lat: Double, lon: Double, width: Int = 768, height: Int = 512) {
        val key = text(lat, lon) + " ${width}x$height"
        maps.get(key)?.let { view.setImageBitmap(it); return }
        val c = view.context.applicationContext
        pool.execute {
            try {
                val image = draw(c, lat, lon, width, height)
                maps.put(key, image)
                view.post { view.setImageBitmap(image) }
            } catch (e: Exception) {}
        }
    }

    private fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    // Tarjeta del chat y del cajón de texto
    fun card(c: Context, lat: Double, lon: Double, note: String): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.rgb(44, 44, 46)); cornerRadius = px(c, 20).toFloat() }
            clipToOutline = true
            setOnClickListener {
                try {
                    c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon")))
                } catch (e: Exception) {
                    Toast.makeText(c, "No hay una app de mapas", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val map = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(60, 60, 62)) }
        box.addView(map, LinearLayout.LayoutParams(px(c, 240), px(c, 160)))
        box.addView(TextView(c).apply {
            text = note.ifEmpty { "Mi ubicación" }; textSize = 15f; setTextColor(Color.WHITE)
            setPadding(px(c, 14), px(c, 8), px(c, 14), px(c, 8))
        }, LinearLayout.LayoutParams(px(c, 240), -2))
        load(map, lat, lon)
        return box
    }

    // Mapa que se puede mover y acercar (Mapbox GL JS, estilo Standard de noche).
    // Queda encima de la imagen: si no carga, se sigue viendo la imagen
    private fun web(c: Context, token: String, lat: Double, lon: Double): android.webkit.WebView {
        val view = android.webkit.WebView(c)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.setBackgroundColor(Color.TRANSPARENT)
        // Arrastrar mueve el mapa, no el panel
        view.setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        val base = "https://api.mapbox.com/mapbox-gl-js/v3.35.3/mapbox-gl"
        val point = String.format(Locale.US, "[%.6f,%.6f]", lon, lat)
        val html = """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<link href="$base.css" rel="stylesheet">
<style>
html,body,#map{margin:0;height:100%}
.mapboxgl-ctrl-bottom-left,.mapboxgl-ctrl-bottom-right{bottom:74px}
.me{width:18px;height:18px;border-radius:50%;background:#0a84ff;border:4px solid #fff;box-shadow:0 0 0 18px rgba(10,132,255,.22)}
</style></head><body><div id="map"></div>
<script src="$base.js"></script>
<script>
mapboxgl.accessToken = ${org.json.JSONObject.quote(token)};
var map = new mapboxgl.Map({container: 'map', style: 'mapbox://styles/mapbox/standard',
  config: {basemap: {lightPreset: 'night'}}, center: $point, zoom: 15.16});
var me = document.createElement('div');
me.className = 'me';
new mapboxgl.Marker({element: me}).setLngLat($point).addTo(map);
</script></body></html>"""
        view.loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { view.post { view.destroy() } }
        })
        return view
    }

    // Panel que ocupa el lugar del teclado
    fun panel(c: Context, nav: Int, locate: ((Location) -> Unit) -> Unit, ask: () -> Unit,
              share: (Double, Double) -> Unit, close: () -> Unit): View {
        val round = px(c, 24).toFloat()
        val root = FrameLayout(c).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(44, 44, 46))
                cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
        }
        val map = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(map, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = nav })
        val screen = c.resources.displayMetrics
        val tall = 800 * (screen.heightPixels * 45 / 100) / screen.widthPixels
        val wait = TextView(c).apply { text = "Buscando ubicación…"; textSize = 16f; setTextColor(Color.WHITE) }
        root.addView(wait, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        val handle = FrameLayout(c)
        handle.addView(View(c).apply {
            background = GradientDrawable().apply { setColor(Color.argb(170, 90, 90, 94)); cornerRadius = px(c, 3).toFloat() }
        }, FrameLayout.LayoutParams(px(c, 44), px(c, 5), Gravity.CENTER))
        var start = 0f
        handle.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) start = e.rawY
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP && e.rawY - start > px(c, 30)) close()
            true
        }
        root.addView(handle, FrameLayout.LayoutParams(-1, px(c, 28)))

        var found: Location? = null
        var live: android.webkit.WebView? = null
        fun interactive() {
            val here = found ?: return
            live?.let { root.removeView(it) }
            live = null
            val token = prefs(c).getString("mapbox", null)
            if (token.isNullOrEmpty()) return
            live = web(c, token, here.latitude, here.longitude).also {
                root.addView(it, 1, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = nav })
            }
        }
        fun button(name: String, color: Int, tap: () -> Unit) = TextView(c).apply {
            text = name; textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(color); cornerRadius = px(c, 26).toFloat() }
            setOnClickListener { tap() }
        }
        val row = LinearLayout(c)
        row.addView(button("Solicitar", Color.rgb(72, 72, 74)) { ask() }, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(button("Compartir", Color.rgb(10, 132, 255)) {
            val here = found
            if (here == null) Toast.makeText(c, "Aún no hay ubicación. Revisa que el GPS esté activo.", Toast.LENGTH_SHORT).show()
            else share(here.latitude, here.longitude)
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = px(c, 10) })
        root.addView(row, FrameLayout.LayoutParams(-1, px(c, 52), Gravity.BOTTOM).apply {
            leftMargin = px(c, 28); rightMargin = px(c, 28); bottomMargin = px(c, 14) + nav
        })

        root.addView(TextView(c).apply {
            text = "Mapbox"; textSize = 13f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.argb(170, 40, 40, 42)); cornerRadius = px(c, 14).toFloat() }
            setPadding(px(c, 12), px(c, 6), px(c, 12), px(c, 6))
            setOnClickListener { askToken(c) { found?.let { load(map, it.latitude, it.longitude, 800, tall); interactive() } } }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = px(c, 30); rightMargin = px(c, 14) })

        locate { here ->
            found = here
            wait.visibility = View.GONE
            load(map, here.latitude, here.longitude, 800, tall)
            interactive()
        }
        return root
    }
}
