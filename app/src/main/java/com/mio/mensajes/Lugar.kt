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
    private val spot = Regex("(?:Mi ubicacion|Marcador): (-?\\d{1,2}\\.\\d+), (-?\\d{1,3}\\.\\d+)")
    private val pool = Executors.newFixedThreadPool(2)
    private val maps = LruCache<String, Bitmap>(12)

    fun text(lat: Double, lon: Double) = String.format(Locale.US, "Mi ubicacion: %.6f, %.6f", lat, lon)

    fun find(body: String): Pair<Double, Double>? = spot.find(body)?.let {
        it.groupValues[1].toDouble() to it.groupValues[2].toDouble()
    }

    fun note(body: String) = body.replace(spot, "").trim()

    fun isPin(body: String) = spot.find(body)?.value?.startsWith("Marcador") == true

    fun marker(lat: Double, lon: Double) = String.format(Locale.US, "Marcador: %.6f, %.6f", lat, lon)

    const val ASK = "¿Me compartes tu ubicación?"
    private val places = LruCache<String, String>(40)

    // Ciudad, estado, código postal y país del punto
    private fun address(view: TextView, lat: Double, lon: Double) {
        val key = text(lat, lon)
        fun put(value: String) { view.text = value; view.visibility = if (value.isEmpty()) View.GONE else View.VISIBLE }
        places.get(key)?.let { put(it); return }
        put("")
        val app = view.context.applicationContext
        pool.execute {
            try {
                @Suppress("DEPRECATION")
                val a = android.location.Geocoder(app).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return@execute
                val city = listOfNotNull(a.locality ?: a.subAdminArea, a.adminArea, a.postalCode).joinToString(" ")
                val value = listOf(city, a.countryName.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n")
                places.put(key, value)
                view.post { put(value) }
            } catch (e: Exception) {}
        }
    }

    // Mapa para Check In: primero el plano y, apenas esté la captura, el 3D
    fun snapshot(c: Context, lat: Double, lon: Double, done: (Bitmap) -> Unit) {
        val app = c.applicationContext
        fun paint() = pool.execute {
            try {
                val image = draw(app, lat, lon, 768, 512, 0)
                main.post { done(image) }
            } catch (e: Exception) {}
        }
        val ready = file3d(c, lat, lon).exists()
        paint()
        if (!ready) render3d(c, lat, lon) { ok -> if (ok) paint() }
    }

    // Burbuja de solicitud de ubicación
    fun request(c: Context, mine: Boolean, name: String, dark: Boolean, answer: () -> Unit): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(if (dark) Color.rgb(22, 40, 58) else Color.rgb(236, 247, 255)); cornerRadius = px(c, 22).toFloat()
            }
            setPadding(px(c, 22), px(c, 16), px(c, 22), px(c, 14))
        }
        val dot = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val r = width / 2f
                paint.color = Color.argb(50, 10, 132, 255); canvas.drawCircle(r, r, r, paint)
                paint.color = Color.argb(80, 10, 132, 255); canvas.drawCircle(r, r, r * 0.68f, paint)
                paint.color = Color.WHITE; canvas.drawCircle(r, r, r * 0.42f, paint)
                paint.color = Color.rgb(10, 132, 255); canvas.drawCircle(r, r, r * 0.3f, paint)
            }
        }
        box.addView(dot, LinearLayout.LayoutParams(px(c, 52), px(c, 52)))
        fun line(value: String, bold: Boolean, top: Int) = box.addView(TextView(c).apply {
            text = value; textSize = 17f; gravity = Gravity.CENTER; setTextColor(Color.rgb(10, 132, 255))
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxWidth = px(c, 220)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(c, top) })
        line(if (mine) "Solicitada" else "Solicitud", true, 10)
        line(if (mine) tx("Ubicación de $name", "$name's Location") else tx("Toca para enviar la tuya", "Tap to send yours"), false, 0)
        if (!mine) box.setOnClickListener { answer() }
        return box
    }

    // Une las piezas de OpenStreetMap alrededor del punto y marca el centro
    private fun draw(c: Context, lat: Double, lon: Double, width: Int = 768, height: Int = 512, mark: Int = 1): Bitmap {
        val zoom = 16
        val tiles = (1 shl zoom).toDouble()
        val x = (lon + 180) / 360 * tiles
        val y = (1 - asinh(tan(lat * PI / 180)) / PI) / 2 * tiles
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        // Primero la captura 3D; si no hay, imagen plana de Mapbox y, sin clave, OpenStreetMap
        val solid = if (width == 768 && height == 512) BitmapFactory.decodeFile(file3d(c, lat, lon).path) else null
        val mapbox = solid ?: prefs(c).getString("mapbox", null)?.takeIf { it.isNotEmpty() }?.let { mapbox(it, lat, lon, width, height) }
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
        if (mark == 1) {
            paint.color = Color.argb(60, 10, 132, 255); canvas.drawCircle(cx, cy, 56f, paint)
            paint.color = Color.WHITE; canvas.drawCircle(cx, cy, 22f, paint)
            paint.color = Color.rgb(10, 132, 255); canvas.drawCircle(cx, cy, 16f, paint)
        } else if (mark == 2) pin(c, canvas, cx, cy, 1.6f)
        // La imagen de Mapbox ya trae su atribución
        if (mapbox != null) {
            if (solid != null) {
                paint.color = Color.argb(200, 255, 255, 255); paint.textSize = 18f
                val credit = "© Mapbox © OpenStreetMap"
                val wide = paint.measureText(credit) + 16
                paint.color = Color.argb(150, 0, 0, 0)
                canvas.drawRect(width - wide, height - 28f, width.toFloat(), height.toFloat(), paint)
                paint.color = Color.WHITE
                canvas.drawText(credit, width - wide + 8, height - 8f, paint)
            }
            return image
        }
        paint.color = Color.argb(200, 255, 255, 255)
        canvas.drawRect(width - 260f, height - 30f, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.DKGRAY; paint.textSize = 20f
        canvas.drawText("© OpenStreetMap", width - 250f, height - 8f, paint)
        return image
    }

    // Marcador rojo (mappin.xml) cuya punta queda en (x, y)
    private fun pin(c: Context, canvas: Canvas, x: Float, y: Float, k: Float) {
        val icon = c.getDrawable(R.drawable.mappin)?.mutate() ?: return
        icon.setTint(Color.rgb(255, 59, 48))
        val tall = 72 * k
        val wide = tall * 8.082f / 21.9613f
        // La punta del dibujo está un poco antes del borde inferior del XML
        val top = y - tall * 21.084f / 21.9613f
        icon.setBounds((x - wide / 2).toInt(), top.toInt(), (x + wide / 2).toInt(), (top + tall).toInt())
        // Dos pasadas: el XML viene un poco transparente
        repeat(2) { icon.draw(canvas) }
    }

    private const val PITCH = 50
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val waiting = LinkedHashMap<String, MutableList<(Boolean) -> Unit>>()
    private var rendering = false

    private fun file3d(c: Context, lat: Double, lon: Double) =
        java.io.File(c.filesDir, String.format(Locale.US, "map3d_%.6f_%.6f.jpg", lat, lon))

    private fun activity(c: Context): android.app.Activity? =
        c as? android.app.Activity ?: (c as? android.content.ContextWrapper)?.let { activity(it.baseContext) }

    // Dibuja el mapa 3D en un WebView oculto y guarda la captura (uno a la vez, hilo principal)
    private fun render3d(c: Context, lat: Double, lon: Double, done: (Boolean) -> Unit) {
        if (file3d(c, lat, lon).exists()) { done(true); return }
        val screen = activity(c)
        if (screen == null || prefs(c).getString("mapbox", null).isNullOrEmpty()) { done(false); return }
        val key = "$lat,$lon"
        waiting[key]?.let { it.add(done); return }
        waiting[key] = mutableListOf(done)
        next(screen)
    }

    private fun next(screen: android.app.Activity) {
        if (rendering) return
        val key = waiting.keys.firstOrNull() ?: return
        rendering = true
        val (lat, lon) = key.split(',').map { it.toDouble() }
        var view: android.webkit.WebView? = null
        fun finish(ok: Boolean) {
            view?.let {
                try { screen.windowManager.removeView(it) } catch (e: Exception) {}
                main.post { it.destroy() }
            }
            view = null
            rendering = false
            waiting.remove(key)?.forEach { it(ok) }
            if (!screen.isDestroyed) next(screen)
        }
        try {
            val token = prefs(screen).getString("mapbox", null).orEmpty()
            val base = "https://api.mapbox.com/mapbox-gl-js/v3.35.3/mapbox-gl"
            val point = String.format(Locale.US, "[%.6f,%.6f]", lon, lat)
            val html = """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<link href="$base.css" rel="stylesheet">
<style>html,body{margin:0}#map{width:360px;height:240px}</style></head><body><div id="map"></div>
<script src="$base.js"></script>
<script>
var shot = '';
mapboxgl.accessToken = ${org.json.JSONObject.quote(token)};
var map = new mapboxgl.Map({container: 'map', style: 'mapbox://styles/mapbox/standard',
  config: {basemap: {lightPreset: 'night'}}, center: $point, zoom: 15.6, pitch: $PITCH,
  interactive: false, preserveDrawingBuffer: true, fadeDuration: 0});
map.once('idle', function () { shot = map.getCanvas().toDataURL('image/jpeg', 0.92); });
</script></body></html>"""
            val web = android.webkit.WebView(screen)
            view = web
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            // En una ventana aparte y casi invisible: así ningún efecto de la pantalla lo captura ni lo desenfoca
            screen.windowManager.addView(web, android.view.WindowManager.LayoutParams(
                px(screen, 360), px(screen, 240),
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.TRANSLUCENT).apply { alpha = 0.01f })
            web.loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
            var tries = 0
            fun poll() {
                if (screen.isDestroyed || tries++ > 40) { finish(false); return }
                web.evaluateJavascript("typeof shot === 'string' ? shot : ''") { result ->
                    val data = try { org.json.JSONTokener(result).nextValue() as? String } catch (e: Exception) { null }
                    if (data == null || !data.startsWith("data:image")) main.postDelayed({ poll() }, 500)
                    else finish(try {
                        val bytes = android.util.Base64.decode(data.substringAfter(','), android.util.Base64.DEFAULT)
                        val shot = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
                        file3d(screen, lat, lon).outputStream().use {
                            Bitmap.createScaledBitmap(shot, 768, 512, true).compress(Bitmap.CompressFormat.JPEG, 92, it)
                        }
                        true
                    } catch (e: Exception) { false })
                }
            }
            main.postDelayed({ poll() }, 500)
        } catch (e: Exception) { finish(false) }
    }

    // Imagen del mapa para adjuntar al MMS; llega en el hilo principal
    fun snapshot(c: Context, lat: Double, lon: Double, marked: Boolean, done: (Bitmap?) -> Unit) {
        val app = c.applicationContext
        render3d(c, lat, lon) {
            pool.execute {
                val image = try { draw(app, lat, lon, mark = if (marked) 2 else 1) } catch (e: Exception) { null }
                main.post { done(image) }
            }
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
        android.app.AlertDialog.Builder(c).setTitle("Clave de Mapbox".tr)
            .setMessage("Pega tu token público (empieza por pk.). Déjalo vacío para usar OpenStreetMap.".tr)
            .setView(input)
            .setPositiveButton("Guardar".tr) { _, _ ->
                val token = input.text.toString().trim()
                if (token.isNotEmpty() && !token.startsWith("pk."))
                    Toast.makeText(c, "Usa el token público, el que empieza por pk.".tr, Toast.LENGTH_LONG).show()
                else {
                    prefs(c).edit().putString("mapbox", token).apply()
                    maps.evictAll()
                    saved()
                }
            }
            .setNegativeButton("Cancelar".tr, null).show()
    }

    private fun load(view: ImageView, lat: Double, lon: Double, width: Int = 768, height: Int = 512, mark: Int = 1) {
        val key = text(lat, lon) + " ${width}x$height $mark"
        view.tag = key
        val c = view.context.applicationContext
        fun paint() = pool.execute {
            try {
                val image = draw(c, lat, lon, width, height, mark)
                maps.put(key, image)
                view.post { if (view.tag == key) view.setImageBitmap(image) }
            } catch (e: Exception) {}
        }
        val cached = maps.get(key)
        if (cached != null) view.setImageBitmap(cached) else paint()
        // Las tarjetas pasan a 3D apenas esté lista la captura
        if (width == 768 && height == 512 && (cached == null || !file3d(c, lat, lon).exists()))
            render3d(view.context, lat, lon) { ok -> if (ok && view.tag == key) { maps.remove(key); paint() } }
    }

    private fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    // Tarjeta del chat y del cajón de texto
    fun card(c: Context, lat: Double, lon: Double, note: String, pinned: Boolean, dark: Boolean): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(if (dark) Color.rgb(44, 44, 46) else Color.rgb(229, 229, 234)); cornerRadius = px(c, 20).toFloat() }
            clipToOutline = true
            setOnClickListener {
                try {
                    c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon")))
                } catch (e: Exception) {
                    Toast.makeText(c, "No hay una app de mapas".tr, Toast.LENGTH_SHORT).show()
                }
            }
        }
        val map = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(160, 160, 164)) }
        box.addView(map, LinearLayout.LayoutParams(px(c, 240), px(c, 160)))
        val ink = if (dark) Color.WHITE else Color.BLACK
        val grey = if (dark) Color.rgb(174, 174, 178) else Color.rgb(99, 99, 102)
        fun line(value: String, size: Float, color: Int) = TextView(c).apply { text = value; textSize = size; setTextColor(color) }
        val info = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(c, 16), px(c, 10), px(c, 16), px(c, 12))
        }
        info.addView(line(note.ifEmpty { if (pinned) "Marcador".tr else "Ubicación".tr }, 17f, ink).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        val where = line("", 14f, grey)
        info.addView(where)
        info.addView(line("Mapas".tr, 14f, grey))
        box.addView(info, LinearLayout.LayoutParams(px(c, 240), -2))
        address(where, lat, lon)
        load(map, lat, lon, mark = if (pinned) 2 else 1)
        return box
    }

    // Mapa que se puede mover y acercar (Mapbox GL JS, estilo Standard de noche).
    // Queda encima de la imagen: si no carga, se sigue viendo la imagen
    private fun web(c: Context, token: String, lat: Double, lon: Double, nav: Int): android.webkit.WebView {
        val lift = 74 + (nav / c.resources.displayMetrics.density).toInt()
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
.mapboxgl-ctrl-bottom-left,.mapboxgl-ctrl-bottom-right{bottom:${lift}px}
.me{width:18px;height:18px;border-radius:50%;background:#0a84ff;border:4px solid #fff;box-shadow:0 0 0 18px rgba(10,132,255,.22)}
</style></head><body><div id="map"></div>
<script src="$base.js"></script>
<script>
mapboxgl.accessToken = ${org.json.JSONObject.quote(token)};
var map = new mapboxgl.Map({container: 'map', style: 'mapbox://styles/mapbox/standard',
  config: {basemap: {lightPreset: 'night'}}, center: $point, zoom: 15.16, pitch: $PITCH});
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
              share: (Double, Double, Boolean) -> Unit, close: () -> Unit): View {
        val round = px(c, 24).toFloat()
        val root = FrameLayout(c).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(44, 44, 46))
                cornerRadii = floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
        }
        val map = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(map, FrameLayout.LayoutParams(-1, -1))
        val screen = c.resources.displayMetrics
        val tall = 800 * (screen.heightPixels * 45 / 100 + nav) / screen.widthPixels
        val wait = TextView(c).apply { text = "Buscando ubicación…".tr; textSize = 16f; setTextColor(Color.WHITE) }
        root.addView(wait, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        val handle = FrameLayout(c)
        handle.addView(View(c).apply {
            background = GradientDrawable().apply { setColor(Color.argb(170, 90, 90, 94)); cornerRadius = px(c, 3).toFloat() }
        }, FrameLayout.LayoutParams(px(c, 44), px(c, 5), Gravity.CENTER))
        stretchable(root, handle, c.resources.displayMetrics.heightPixels * 8 / 10, close)
        root.addView(handle, FrameLayout.LayoutParams(-1, px(c, 28)))

        var found: Location? = null
        var live: android.webkit.WebView? = null
        var pinning = false
        var spotLat = 0.0
        var spotLon = 0.0
        fun interactive() {
            val here = found ?: return
            live?.let { root.removeView(it) }
            live = null
            val token = prefs(c).getString("mapbox", null)
            if (token.isNullOrEmpty()) return
            live = web(c, token, here.latitude, here.longitude, nav).also {
                root.addView(it, 1, FrameLayout.LayoutParams(-1, -1))
            }
        }
        // Marcador: se queda al centro y se mueve el mapa debajo
        val needle = object : View(c) {
            override fun onDraw(canvas: Canvas) {
                pin(c, canvas, width / 2f, height / 2f, c.resources.displayMetrics.density * 0.7f)
            }
        }.apply { visibility = View.GONE }
        root.addView(needle, 1, FrameLayout.LayoutParams(-1, -1))
        var x0 = 0f
        var y0 = 0f
        map.setOnTouchListener { v, e ->
            if (!pinning) return@setOnTouchListener false
            v.parent.requestDisallowInterceptTouchEvent(true)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY }
                android.view.MotionEvent.ACTION_MOVE -> { v.translationX = e.rawX - x0; v.translationY = e.rawY - y0 }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    // De píxeles de pantalla a coordenadas (zoom 16)
                    val k = maxOf(v.width / 800f, v.height / tall.toFloat())
                    val world = 256.0 * (1 shl 16)
                    val x = (spotLon + 180) / 360 * world - v.translationX / k
                    val y = (1 - asinh(tan(spotLat * PI / 180)) / PI) / 2 * world - v.translationY / k
                    spotLon = x / world * 360 - 180
                    spotLat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * y / world))))
                    v.translationX = 0f; v.translationY = 0f
                    load(map, spotLat, spotLon, 800, tall, 0)
                }
            }
            true
        }
        val drop = Icon(c, "mappin", Color.WHITE).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(170, 90, 90, 94)) }
            setOnClickListener {
                val here = found ?: return@setOnClickListener
                pinning = !pinning
                (background as GradientDrawable).setColor(if (pinning) Color.rgb(10, 132, 255) else Color.argb(170, 90, 90, 94))
                needle.visibility = if (pinning) View.VISIBLE else View.GONE
                spotLat = here.latitude; spotLon = here.longitude
                load(map, spotLat, spotLon, 800, tall, if (pinning) 0 else 1)
            }
        }
        root.addView(drop, FrameLayout.LayoutParams(px(c, 46), px(c, 46), Gravity.TOP or Gravity.START).apply {
            topMargin = px(c, 24); leftMargin = px(c, 18)
        })
        fun button(name: String, color: Int, tap: () -> Unit) = TextView(c).apply {
            text = name; textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = LiquidGlass(c.resources.displayMetrics.density, true, 26, color)
            setOnClickListener { tap() }
        }
        val row = LinearLayout(c)
        row.addView(button("Solicitar".tr, Color.rgb(72, 72, 74)) { ask() }, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(button("Enviar".tr, Color.rgb(10, 132, 255)) {
            val here = found
            if (here == null) Toast.makeText(c, "Aún no hay ubicación. Revisa que el GPS esté activo.".tr, Toast.LENGTH_SHORT).show()
            else {
                val web = live
                if (!pinning) share(here.latitude, here.longitude, false)
                else if (web == null) share(spotLat, spotLon, true)
                else web.evaluateJavascript("(function(){var p=map.getCenter();return p.lat+','+p.lng})()") { result ->
                    val at = result.trim('"').split(',').mapNotNull { it.toDoubleOrNull() }
                    if (at.size == 2) share(at[0], at[1], true)
                    else Toast.makeText(c, "El mapa aún no carga".tr, Toast.LENGTH_SHORT).show()
                }
            }
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = px(c, 10) })
        root.addView(row, FrameLayout.LayoutParams(-1, px(c, 52), Gravity.BOTTOM).apply {
            leftMargin = px(c, 28); rightMargin = px(c, 28); bottomMargin = px(c, 14) + nav
        })

        root.addView(TextView(c).apply {
            text = "Mapbox"; textSize = 13f; setTextColor(Color.WHITE)
            background = LiquidGlass(c.resources.displayMetrics.density, true, 14, Color.argb(120, 40, 40, 42))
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
