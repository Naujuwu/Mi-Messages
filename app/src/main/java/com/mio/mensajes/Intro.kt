package com.mio.mensajes

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.*
import android.widget.*

private class Step(val kind: String, val title: String, val subtitle: String, val detail: String,
    val permissions: Array<String>)

// Tarjetas que explican cada permiso antes de que Android lo pida
class Intro(private val activity: Activity, private val finished: () -> Unit) {
    private val steps = listOf(
        Step("camera", "Toma fotos al momento".tr, "Usa la cámara para capturar y adjuntar fotos en tus conversaciones.".tr,
            "Mensajes usará la cámara solo cuando tú elijas tomar una foto.".tr,
            arrayOf("android.permission.CAMERA")),
        Step("photos", "Comparte tus fotos".tr, "Elige imágenes de tu galería para enviarlas a tus contactos.".tr,
            "Mensajes usará el acceso a la galería para mostrarte tus fotos cuando quieras adjuntar una.".tr,
            when {
                Build.VERSION.SDK_INT >= 34 -> arrayOf("android.permission.READ_MEDIA_IMAGES",
                    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                Build.VERSION.SDK_INT >= 33 -> arrayOf("android.permission.READ_MEDIA_IMAGES")
                else -> arrayOf("android.permission.READ_EXTERNAL_STORAGE")
            }),
        Step("mic", "Envía tu voz".tr, "Graba mensajes de audio cuando no quieras escribir.".tr,
            "Mensajes usará el micrófono solo mientras tú estés grabando.".tr,
            arrayOf("android.permission.RECORD_AUDIO")),
        Step("location", "Di dónde estás".tr, "Comparte tu ubicación con un amigo desde la conversación.".tr,
            "Mensajes usará tu ubicación cuando tú decidas compartirla.".tr,
            arrayOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"))
    )
    private val prefs = activity.getSharedPreferences("app", Context.MODE_PRIVATE)
    private val dark = activity.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private var index = prefs.getInt("intro_step", 0)
    private var dialog: Dialog? = null
    private var waiting = false

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    // Con la galería basta un acceso (todas o algunas fotos); con la ubicación, la aproximada
    private fun granted(step: Step) =
        step.permissions.any { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun start() {
        while (index < steps.size && granted(steps[index])) index++
        if (index >= steps.size) {
            prefs.edit().putBoolean("intro_done", true).apply()
            close()
            finished()
            return
        }
        prefs.edit().putInt("intro_step", index).apply()
        val window = dialog ?: Dialog(activity, android.R.style.Theme_DeviceDefault_DayNight).also {
            it.requestWindowFeature(Window.FEATURE_NO_TITLE)
            it.setCancelable(false)
            dialog = it
        }
        window.setContentView(page(steps[index]))
        window.window?.apply {
            val behind = if (dark) Color.BLACK else Color.rgb(204, 204, 204)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(behind))
            setLayout(-1, -1)
            statusBarColor = behind
            navigationBarColor = if (dark) Color.rgb(28, 28, 30) else Color.WHITE
            @Suppress("DEPRECATION")
            if (!dark) decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.show()
        BarraTexto.watch(window.window?.decorView)
    }

    fun answered() {
        waiting = false
        next()
    }

    fun close() {
        dialog?.dismiss()
        dialog = null
    }

    private fun next() {
        index++
        prefs.edit().putInt("intro_step", index).apply()
        start()
    }

    private fun page(step: Step): View {
        val fg = if (dark) Color.WHITE else Color.BLACK
        val gray = Color.rgb(142, 142, 147)
        val blue = Color.rgb(10, 132, 255)
        fun text(t: String, size: Float, color: Int) = TextView(activity).apply {
            text = t; textSize = size; setTextColor(color)
        }
        fun button(t: String, back: Int, color: Int, action: () -> Unit) = text(t, 17f, color).apply {
            gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(back); cornerRadius = dp(30).toFloat() }
            elevation = dp(3).toFloat()
            setOnClickListener { action() }
        }

        val screen = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        screen.addView(IntroArt(activity, step.kind, dark), LinearLayout.LayoutParams(-1, 0, 1f))

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(32), dp(22), dp(32), dp(20))
            setBackgroundColor(if (dark) Color.rgb(28, 28, 30) else Color.WHITE)
        }
        body.addView(text(step.title, 22f, fg).apply { typeface = Typeface.DEFAULT_BOLD })
        body.addView(text(step.subtitle, 20f, gray).apply { setPadding(0, dp(4), 0, 0) })
        body.addView(Glyph(activity, step.kind, blue), LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            topMargin = dp(28); bottomMargin = dp(8)
        })
        body.addView(text(step.detail, 13f, gray))
        body.addView(button("Continuar".tr, blue, Color.WHITE) {
            if (!waiting) { waiting = true; activity.requestPermissions(step.permissions, REQUEST) }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(18) })
        body.addView(button("Ahora no".tr, if (dark) Color.rgb(44, 44, 46) else Color.WHITE, fg) {
            if (!waiting) next()
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        screen.addView(body, LinearLayout.LayoutParams(-1, -2))
        return screen
    }

    companion object { const val REQUEST = 4 }
}

// Dibujo del permiso: cámara, fotos, micrófono o ubicación
private fun glyph(c: Canvas, kind: String, x: Float, y: Float, size: Float, color: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = 2.4f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    c.save()
    c.translate(x, y); c.scale(size / 28f, size / 28f)
    when (kind) {
        "camera" -> {
            c.drawRoundRect(-12f, -7f, 12f, 10f, 4f, 4f, p)
            c.drawPath(Path().apply { moveTo(-6f, -7f); lineTo(-3f, -11f); lineTo(3f, -11f); lineTo(6f, -7f) }, p)
            c.drawCircle(0f, 1.5f, 5f, p)
        }
        "photos" -> {
            c.drawRoundRect(-12f, -10f, 12f, 10f, 4f, 4f, p)
            c.drawCircle(-5f, -3f, 2.2f, p)
            c.drawPath(Path().apply { moveTo(-9f, 10f); lineTo(3f, -1f); lineTo(12f, 6f) }, p)
        }
        "mic" -> {
            c.drawRoundRect(-4.5f, -12f, 4.5f, 3f, 4.5f, 4.5f, p)
            c.drawArc(-9f, -10f, 9f, 8f, 0f, 180f, false, p)
            c.drawLine(0f, 8f, 0f, 12f, p); c.drawLine(-5f, 12f, 5f, 12f, p)
        }
        else -> {
            c.drawPath(Path().apply {
                moveTo(0f, 12f)
                cubicTo(-6f, 5f, -9f, 1f, -9f, -3f)
                cubicTo(-9f, -8f, -5f, -12f, 0f, -12f)
                cubicTo(5f, -12f, 9f, -8f, 9f, -3f)
                cubicTo(9f, 1f, 6f, 5f, 0f, 12f)
            }, p)
            c.drawCircle(0f, -3f, 3f, p)
        }
    }
    c.restore()
}

private class Glyph(context: Context, private val kind: String, private val color: Int) : View(context) {
    override fun onDraw(c: Canvas) = glyph(c, kind, width / 2f, height / 2f, width.toFloat(), color)
}

// Parte superior de la tarjeta: un chat en miniatura con el permiso resaltado
private class IntroArt(context: Context, private val kind: String, private val dark: Boolean) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val round = 40 * resources.displayMetrics.density
        p.style = Paint.Style.FILL
        p.color = if (dark) Color.rgb(44, 44, 46) else Color.rgb(242, 242, 247)
        c.drawPath(Path().apply {
            addRoundRect(0f, 0f, w, h, floatArrayOf(round, round, round, round, 0f, 0f, 0f, 0f), Path.Direction.CW)
        }, p)

        // Lienzo de 260 x 290 que se ajusta al espacio disponible
        val u = minOf(w * 0.68f / 260f, h * 0.84f / 290f)
        c.save()
        c.translate((w - 260 * u) / 2, (h - 290 * u) / 2)
        c.scale(u, u)
        val soft = if (dark) Color.rgb(58, 58, 60) else Color.rgb(229, 229, 234)
        p.color = if (dark) Color.BLACK else Color.WHITE
        p.setShadowLayer(18f, 0f, 6f, Color.argb(35, 0, 0, 0))
        c.drawRoundRect(0f, 0f, 260f, 290f, 34f, 34f, p)
        p.clearShadowLayer()

        // Bubble dibuja desde la esquina 0,0: se mueve el lienzo hasta su sitio
        fun bubble(color: Int, mine: Boolean, x: Float, y: Float, bw: Int, bh: Int) {
            c.save(); c.translate(x, y)
            Bubble(color, mine, true, 1f).apply { setBounds(0, 0, bw, bh) }.draw(c)
            c.restore()
        }
        bubble(soft, false, 12f, 36f, 154, 50)
        val tint = when (kind) {
            "camera" -> Color.rgb(10, 132, 255)
            "photos" -> Color.rgb(52, 199, 89)
            "mic" -> Color.rgb(255, 69, 58)
            else -> Color.rgb(255, 214, 10)
        }
        val pale = Color.argb(45, Color.red(tint), Color.green(tint), Color.blue(tint))
        bubble(pale, true, 96f, 100f, 152, 100)
        p.color = tint
        c.drawCircle(170f, 150f, 27f, p)
        glyph(c, kind, 170f, 150f, 30f, if (kind == "location") Color.rgb(60, 30, 0) else Color.WHITE)

        p.color = soft
        c.drawRoundRect(190f, 208f, 248f, 213f, 3f, 3f, p)
        c.drawCircle(30f, 244f, 18f, p)
        p.color = Color.rgb(142, 142, 147); p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f
        c.drawLine(23f, 244f, 37f, 244f, p); c.drawLine(30f, 237f, 30f, 251f, p)
        p.color = soft; p.strokeWidth = 1.4f
        c.drawRoundRect(60f, 224f, 248f, 264f, 20f, 20f, p)
        p.style = Paint.Style.FILL
        c.drawRoundRect(78f, 278f, 182f, 282f, 2f, 2f, p)
        c.restore()
    }
}
