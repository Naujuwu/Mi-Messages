package com.mio.mensajes

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.location.Geocoder
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

// Mapa 3D para elegir el destino de Check In: tocar, arrastrar el marcador o buscar
@Suppress("DEPRECATION")
fun pickDestination(a: Activity, dark: Boolean, token: String, here: Location?, start: Location?,
                    done: (String, Location) -> Unit) {
    val d = a.resources.displayMetrics.density
    fun px(v: Int) = (v * d).toInt()
    val fg = if (dark) Color.WHITE else Color.BLACK
    val main = Handler(Looper.getMainLooper())
    val dialog = Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar)
    val web = WebView(a)
    // Alto de la barra de navegación, para subir los créditos del mapa
    val navBottom = if (android.os.Build.VERSION.SDK_INT >= 30)
        a.window.decorView.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0 else 0
    val lift = 150 + (navBottom / d).toInt()
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true

    fun label(t: String, size: Float, color: Int = fg) = TextView(a).apply { text = t; textSize = size; setTextColor(color) }
    fun go(lat: Double, lon: Double) = web.evaluateJavascript(String.format(Locale.US, "go(%.6f,%.6f)", lat, lon), null)

    val first = start ?: here
    val lat = first?.latitude ?: 4.711
    val lon = first?.longitude ?: -74.072
    val me = here?.let { String.format(Locale.US, "[%.6f,%.6f]", it.longitude, it.latitude) } ?: "null"
    val base = "https://api.mapbox.com/mapbox-gl-js/v3.35.3/mapbox-gl"
    val point = String.format(Locale.US, "[%.6f,%.6f]", lon, lat)
    // El mismo dibujo de res/drawable/mappin.xml, en rojo
    val needle = "<svg width=\"20\" height=\"52\" viewBox=\"0 0 8.082 21.084\"><path fill=\"#ff3b30\" d=\"M7.72069 3.87675C7.72069 5.66229 6.51893 7.16737 4.87616 7.60194L4.87616 16.7857C4.87616 19.4566 4.2664 21.0842 3.85546 21.0842C3.45429 21.0842 2.83476 19.4469 2.83476 16.7857L2.83476 7.60194C1.19375 7.1576 0 5.66229 0 3.87675C0 1.74629 1.71699 0 3.85546 0C6.00546 0 7.72069 1.74629 7.72069 3.87675ZM1.43652 2.76308C1.43652 3.48183 2.0541 4.09765 2.76132 4.09765C3.48359 4.09765 4.07812 3.48183 4.07812 2.76308C4.07812 2.05234 3.48359 1.44629 2.76132 1.44629C2.0541 1.44629 1.43652 2.05234 1.43652 2.76308Z\"/></svg>"
    val html = """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<link href="$base.css" rel="stylesheet">
<style>html,body,#map{margin:0;height:100%}
.mapboxgl-ctrl-bottom-left,.mapboxgl-ctrl-bottom-right{bottom:${lift}px}
.pin{width:20px;height:52px}
.me{width:16px;height:16px;border-radius:50%;background:#0a84ff;border:4px solid #fff}</style></head><body><div id="map"></div>
<script src="$base.js"></script>
<script>
mapboxgl.accessToken = ${org.json.JSONObject.quote(token)};
var sel = '';
var map = new mapboxgl.Map({container: 'map', style: 'mapbox://styles/mapbox/standard',
  config: {basemap: {lightPreset: '${if (dark) "night" else "day"}'}}, center: $point, zoom: 16, pitch: 55});
var me = $me;
if (me) { var dot = document.createElement('div'); dot.className = 'me';
  new mapboxgl.Marker({element: dot}).setLngLat(me).addTo(map); }
var el = document.createElement('div'); el.className = 'pin'; el.innerHTML = '$needle';
var pin = new mapboxgl.Marker({element: el, anchor: 'bottom', draggable: true}).setLngLat($point).addTo(map);
// Zona de llegada: círculo de 100 m alrededor del marcador
function ring(p) { var c = [];
  for (var i = 0; i <= 64; i++) { var t = i / 64 * 2 * Math.PI;
    c.push([p.lng + 100 / (111320 * Math.cos(p.lat * Math.PI / 180)) * Math.cos(t), p.lat + 100 / 110540 * Math.sin(t)]); }
  return {type: 'Feature', geometry: {type: 'Polygon', coordinates: [c]}}; }
function moved() { var p = pin.getLngLat(); sel = p.lat.toFixed(6) + ',' + p.lng.toFixed(6);
  if (map.getSource('zone')) map.getSource('zone').setData(ring(p)); }
map.on('style.load', function () {
  map.addSource('zone', {type: 'geojson', data: ring(pin.getLngLat())});
  map.addLayer({id: 'fill', type: 'fill', source: 'zone', slot: 'middle', paint: {'fill-color': '#0a84ff', 'fill-opacity': 0.2}});
  map.addLayer({id: 'edge', type: 'line', source: 'zone', slot: 'middle', paint: {'line-color': '#0a84ff', 'line-width': 2}});
});
map.on('click', function (e) { pin.setLngLat(e.lngLat); moved(); });
pin.on('dragend', moved);
function go(lat, lon) { pin.setLngLat([lon, lat]); map.flyTo({center: [lon, lat], zoom: 16, pitch: 55}); moved(); }
moved();
</script></body></html>"""
    web.loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)

    var chosen: Location? = null
    var name = ""
    val address = label("Toca el mapa para poner el destino".tr, 16f)
    var last = ""
    fun poll() {
        if (!dialog.isShowing) return
        web.evaluateJavascript("typeof sel === 'string' ? sel : ''") { raw ->
            val value = raw.orEmpty().trim('"')
            val at = value.split(',').mapNotNull { it.toDoubleOrNull() }
            if (at.size == 2 && value != last) {
                last = value
                chosen = Location("").apply { latitude = at[0]; longitude = at[1] }
                name = String.format(Locale.US, "%.5f, %.5f", at[0], at[1])
                address.text = name
                Thread {
                    val found = try { Geocoder(a).getFromLocation(at[0], at[1], 1)?.firstOrNull()?.getAddressLine(0) }
                        catch (e: Exception) { null }
                    main.post { if (found != null && value == last) { name = found; address.text = found } }
                }.start()
            }
            main.postDelayed({ poll() }, 600)
        }
    }

    val root = FrameLayout(a)
    root.addView(web, FrameLayout.LayoutParams(-1, -1))

    val top = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    val close = Icon(a, "x", fg).apply { background = glassShape(d, dark, 24); setOnClickListener { dialog.dismiss() } }
    val field = EditText(a).apply {
        hint = "Buscar dirección o lugar".tr; isSingleLine = true; textSize = 16f
        setTextColor(fg); setHintTextColor(Color.rgb(142, 142, 147))
        background = glassShape(d, dark, 24); setPadding(px(18), 0, px(18), 0)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setOnEditorActionListener { v, _, _ ->
            val query = v.text.toString().trim()
            if (query.isNotEmpty()) Thread {
                val found = try { Geocoder(a).getFromLocationName(query, 1)?.firstOrNull() } catch (e: Exception) { null }
                main.post {
                    if (!dialog.isShowing) return@post
                    if (found == null) Toast.makeText(a, "No encontré ese lugar".tr, Toast.LENGTH_SHORT).show()
                    else go(found.latitude, found.longitude)
                }
            }.start()
            a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            true
        }
    }
    top.addView(close, LinearLayout.LayoutParams(px(46), px(46)).apply { rightMargin = px(10) })
    top.addView(field, LinearLayout.LayoutParams(0, px(46), 1f))
    root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(px(14), px(14), px(14), 0) })

    val card = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; setPadding(px(16), px(14), px(16), px(14))
        background = LiquidGlass(d, dark, 26)
    }
    card.addView(address.apply { maxLines = 2 })
    card.addView(label("Usar este destino".tr, 17f, Color.WHITE).apply {
        gravity = Gravity.CENTER; background = LiquidGlass(d, dark, 24, Color.rgb(10, 132, 255))
        setOnClickListener {
            val spot = chosen
            if (spot == null) Toast.makeText(a, "El mapa aún no carga".tr, Toast.LENGTH_SHORT).show()
            else { done(name, spot); dialog.dismiss() }
        }
    }, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(10) })
    root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(px(12), 0, px(12), px(12)) })

    if (here != null) root.addView(label("◎", 24f, Color.rgb(10, 132, 255)).apply {
        gravity = Gravity.CENTER; background = glassShape(d, dark, 24); contentDescription = "Mi ubicación".tr
        setOnClickListener { go(here.latitude, here.longitude) }
    }, FrameLayout.LayoutParams(px(46), px(46), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = px(14) })

    dialog.setContentView(root)
    // El mapa llega de borde a borde; solo los controles respetan las barras
    dialog.window?.let { w ->
        w.setLayout(-1, -1)
        w.decorView.setPadding(0, 0, 0, 0)
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = Color.TRANSPARENT
        w.attributes = w.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        var flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (!dark) flags = flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        w.decorView.systemUiVisibility = flags
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            w.isStatusBarContrastEnforced = false
            w.isNavigationBarContrastEnforced = false
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
    }
    root.setOnApplyWindowInsetsListener { _, insets ->
        val over: Int
        val under: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            over = bars.top; under = bars.bottom
        } else {
            over = insets.systemWindowInsetTop; under = insets.systemWindowInsetBottom
        }
        (top.layoutParams as FrameLayout.LayoutParams).topMargin = over + px(14)
        (card.layoutParams as FrameLayout.LayoutParams).bottomMargin = under + px(12)
        top.requestLayout(); card.requestLayout()
        insets
    }
    dialog.setOnDismissListener { main.post { web.destroy() } }
    dialog.show()
    BarraTexto.watch(dialog.window?.decorView)
    poll()
}
