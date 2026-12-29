package com.mio.mensajes

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors

// Sección #imágenes: GIF de GIPHY. La clave gratuita se pega una vez en el teléfono
object Gifs {
    private val pool = Executors.newFixedThreadPool(4)

    private fun fetch(url: String): ByteArray {
        val link = URL(url).openConnection() as HttpURLConnection
        link.connectTimeout = 10000
        link.readTimeout = 15000
        try {
            if (link.responseCode != 200) throw java.io.IOException("HTTP ${link.responseCode}")
            return link.inputStream.use { it.readBytes() }
        } finally {
            link.disconnect()
        }
    }

    fun drawable(data: ByteArray): Drawable {
        val image = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(data)))
        (image as? AnimatedImageDrawable)?.start()
        return image
    }

    private val categories = listOf("yay", "molesto", "omg", "me da igual", "jaja", "pulgar arriba", "feliz",
        "adiós", "enojado", "gatos", "bailando", "emocionado", "celebración")

    // Hoja grande: categorías, y resultados mientras se escribe
    private fun sheet(c: Context, picked: (ByteArray) -> Unit) {
        fun px(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        fun box(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = px(radius).toFloat() }
        val dialog = android.app.Dialog(c, android.R.style.Theme_Translucent_NoTitleBar)
        val screen = FrameLayout(c).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)) }
        // Solo se redondean las esquinas de arriba: abajo se une con la barra de navegación
        val body = FrameLayout(c).apply {
            val r = px(28).toFloat()
            background = LiquidGlass(c.resources.displayMetrics.density, true, 28, top = true)
            clipToOutline = true
        }
        screen.addView(body, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(40) })

        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(10), px(20), px(90)) }
        val listScroll = ScrollView(c).apply { addView(list) }
        val results = panel(c, 0, { data -> dialog.dismiss(); picked(data) }, { dialog.dismiss() }, false)
        results.visibility = View.GONE
        body.addView(listScroll, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(28) })
        body.addView(results, FrameLayout.LayoutParams(-1, -1))

        val handle = FrameLayout(c)
        handle.addView(View(c).apply { background = box(Color.rgb(99, 99, 102), 3) },
            FrameLayout.LayoutParams(px(44), px(5), Gravity.CENTER))
        var start = 0f
        handle.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) start = e.rawY
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP && e.rawY - start > px(40)) dialog.dismiss()
            true
        }
        body.addView(handle, FrameLayout.LayoutParams(-1, px(28)))

        val input = EditText(c).apply {
            hint = "Buscar imágenes".tr; isSingleLine = true; textSize = 18f; background = null
            setTextColor(Color.WHITE); setHintTextColor(Color.rgb(150, 150, 155))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val clear = Icon(c, "xmark_circle", Color.WHITE).apply { visibility = View.GONE; setOnClickListener { input.setText("") } }
        val pill = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), 0, px(10), 0)
            background = glassShape(c.resources.displayMetrics.density, true, 26)
            addView(Icon(c, "search", Color.WHITE), LinearLayout.LayoutParams(px(26), px(26)))
            addView(input, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = px(10) })
            addView(clear, LinearLayout.LayoutParams(px(30), px(30)))
        }
        val out = FrameLayout(c).apply {
            background = glassShape(c.resources.displayMetrics.density, true, 26)
            addView(Icon(c, "x", Color.WHITE), FrameLayout.LayoutParams(px(46), px(46), Gravity.CENTER))
            setOnClickListener { dialog.dismiss() }
        }
        val bottom = LinearLayout(c)
        bottom.addView(pill, LinearLayout.LayoutParams(0, -1, 1f))
        bottom.addView(out, LinearLayout.LayoutParams(px(52), -1).apply { leftMargin = px(10) })
        body.addView(bottom, FrameLayout.LayoutParams(-1, px(52), Gravity.BOTTOM).apply {
            leftMargin = px(14); rightMargin = px(14); bottomMargin = px(12)
        })

        @Suppress("UNCHECKED_CAST")
        val load = results.tag as (String) -> Unit
        var last = ""
        val search = Runnable {
            val query = input.text.toString().trim()
            if (query.isNotEmpty() && query != last) { last = query; load(query) }
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                input.removeCallbacks(search)
                val empty = s.isNullOrBlank()
                clear.visibility = if (empty) View.GONE else View.VISIBLE
                listScroll.visibility = if (empty) View.VISIBLE else View.GONE
                results.visibility = if (empty) View.GONE else View.VISIBLE
                // Espera a que se deje de escribir para no gastar búsquedas
                if (!empty) input.postDelayed(search, 900)
            }
        })
        input.setOnEditorActionListener { _, _, _ -> input.removeCallbacks(search); search.run(); true }

        list.addView(TextView(c).apply {
            text = "Categorías".tr; textSize = 32f; setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(0, px(14), 0, px(10))
        })
        categories.forEach { name ->
            list.addView(TextView(c).apply {
                text = name; textSize = 22f; setTextColor(Color.rgb(255, 55, 95)); setPadding(0, px(13), 0, px(13))
                setOnClickListener { input.setText(name); input.setSelection(name.length); input.removeCallbacks(search); search.run() }
            })
        }

        // Solo los controles respetan las barras del sistema y el teclado
        screen.setOnApplyWindowInsetsListener { _, insets ->
            val over: Int
            val under: Int
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                over = bars.top; under = bars.bottom
            } else {
                over = insets.systemWindowInsetTop
                under = insets.systemWindowInsetBottom
            }
            (body.layoutParams as FrameLayout.LayoutParams).topMargin = over + px(40)
            (bottom.layoutParams as FrameLayout.LayoutParams).bottomMargin = under + px(12)
            list.setPadding(px(20), px(10), px(20), px(90) + under)
            results.setPadding(0, 0, 0, under)
            body.requestLayout()
            insets
        }
        dialog.setContentView(screen)
        dialog.window?.apply {
            setLayout(-1, -1)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            // La barra de navegación toma el color de la hoja en vez del negro del tema
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            // La hoja llega hasta el borde inferior, sin franja aparte
            navigationBarColor = Color.TRANSPARENT
            statusBarColor = Color.TRANSPARENT
            decorView.setPadding(0, 0, 0, 0)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                isNavigationBarContrastEnforced = false
                isStatusBarContrastEnforced = false
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
            else decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        dialog.window?.setWindowAnimations(R.style.Suave)
        dialog.show()
        BarraTexto.watch(dialog.window?.decorView)
    }

    fun panel(c: Context, nav: Int, picked: (ByteArray) -> Unit, close: () -> Unit, docked: Boolean = true): View {
        fun px(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        fun box(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = px(radius).toFloat() }
        fun say(text: String) = Toast.makeText(c, text, Toast.LENGTH_SHORT).show()

        val root = FrameLayout(c).apply {
            val r = px(24).toFloat()
            background = LiquidGlass(c.resources.displayMetrics.density, true, 24, top = true)
            clipToOutline = true
        }
        val grid = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, px(72) + nav)
        }
        val scroll = ScrollView(c).apply { addView(grid); isVerticalScrollBarEnabled = false; clipToPadding = false }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(28) })

        // La rayita de arriba cierra el panel al deslizarla hacia abajo
        val handle = FrameLayout(c)
        handle.addView(View(c).apply { background = box(Color.rgb(99, 99, 102), 3) },
            FrameLayout.LayoutParams(px(44), px(5), Gravity.CENTER))
        stretchable(root, handle, c.resources.displayMetrics.heightPixels * 8 / 10, close)
        root.addView(handle, FrameLayout.LayoutParams(-1, px(28)))
        root.addView(TextView(c).apply { text = "Powered by GIPHY"; textSize = 10f; setTextColor(Color.GRAY) },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = px(7); rightMargin = px(20) })

        val search = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), 0, px(18), 0)
            background = glassShape(c.resources.displayMetrics.density, true, 26)
            addView(Icon(c, "search", Color.rgb(190, 190, 195)), LinearLayout.LayoutParams(px(26), px(26)))
            addView(TextView(c).apply { text = "Buscar imágenes".tr; textSize = 18f; setTextColor(Color.rgb(190, 190, 195)) },
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(10) })
        }
        root.addView(search, FrameLayout.LayoutParams(-1, px(50), Gravity.BOTTOM).apply {
            leftMargin = px(28); rightMargin = px(28); bottomMargin = px(12) + nav
        })

        var round = 0
        var busy = false

        fun message(text: String, tap: (() -> Unit)? = null) {
            grid.removeAllViews()
            grid.addView(TextView(c).apply {
                this.text = text; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(px(24), px(40), px(24), px(40))
                if (tap != null) setOnClickListener { tap() }
            })
        }

        fun choose(url: String, smaller: String) {
            if (busy) return
            busy = true
            say("Descargando…".tr)
            pool.execute {
                val data = try {
                    // Los MMS admiten archivos pequeños
                    fetch(url).let { if (it.size > 600_000) fetch(smaller) else it }
                } catch (e: Exception) { null }
                root.post {
                    busy = false
                    if (data == null) say("No se pudo descargar el GIF".tr) else picked(data)
                }
            }
        }

        fun fill(items: List<Triple<String, String, String>>, mine: Int) {
            grid.removeAllViews()
            val side = (c.resources.displayMetrics.widthPixels - px(12)) / 3
            items.chunked(3).forEach { group ->
                val row = LinearLayout(c)
                group.forEachIndexed { i, (preview, full, smaller) ->
                    val cell = ImageView(c).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(Color.rgb(44, 44, 46))
                        setOnClickListener { choose(full, smaller) }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(side, side).apply { if (i > 0) leftMargin = px(6) })
                    pool.execute {
                        if (mine != round) return@execute
                        try {
                            val image = drawable(fetch(preview))
                            cell.post { if (mine == round) cell.setImageDrawable(image) }
                        } catch (e: Exception) {}
                    }
                }
                grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(6) })
            }
        }

        var load: (String) -> Unit = {}

        fun askKey() {
            val input = EditText(c).apply { hint = "API Key"; isSingleLine = true }
            AlertDialog.Builder(c).setTitle("Clave de GIPHY".tr)
                .setMessage("Créala gratis en developers.giphy.com (tipo API) y pégala aquí.".tr)
                .setView(input)
                .setPositiveButton("Guardar".tr) { _, _ ->
                    prefs(c).edit().putString("giphy", input.text.toString().trim()).apply()
                    load("")
                }
                .setNegativeButton("Cancelar".tr, null).show()
        }

        load = load@{ query ->
            val mine = ++round
            val key = prefs(c).getString("giphy", null)
            if (key.isNullOrEmpty()) {
                message("Toca aquí para poner tu clave de GIPHY".tr) { askKey() }
                return@load
            }
            message("Cargando…".tr)
            pool.execute {
                val items = try {
                    val base = "https://api.giphy.com/v1/gifs/"
                    val end = "api_key=${Uri.encode(key)}&limit=24&rating=pg-13"
                    val url = if (query.isEmpty()) "${base}trending?$end"
                        else "${base}search?$end&lang=es&q=${Uri.encode(query)}"
                    val data = JSONObject(String(fetch(url))).getJSONArray("data")
                    (0 until data.length()).map {
                        val images = data.getJSONObject(it).getJSONObject("images")
                        val small = images.getJSONObject("fixed_width_downsampled").getString("url")
                        Triple(small, images.getJSONObject("fixed_width").getString("url"), small)
                    }
                } catch (e: Exception) { null }
                root.post {
                    if (mine != round) return@post
                    if (items == null) message("No se pudo cargar. Revisa internet o toca para cambiar la clave.".tr) { askKey() }
                    else if (items.isEmpty()) message("Sin resultados".tr)
                    else fill(items, mine)
                }
            }
        }

        search.setOnClickListener { sheet(c, picked) }

        // Dentro de la hoja grande solo queda la cuadrícula
        if (docked) load("")
        else { search.visibility = View.GONE; handle.visibility = View.GONE; root.background = null }
        root.tag = load
        return root
    }
}
