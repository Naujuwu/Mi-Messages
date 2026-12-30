package com.mio.mensajes

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions

import android.app.*
import android.app.role.RoleManager
import android.content.*
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.speech.RecognizerIntent
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.text.format.DateUtils
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.*
import android.widget.*

fun send(c: Context, to: String, text: String) {
    val v = ContentValues().apply {
        put(Sms.ADDRESS, to); put(Sms.BODY, text); put(Sms.TYPE, Sms.MESSAGE_TYPE_OUTBOX)
        put(Sms.DATE, System.currentTimeMillis()); put(Sms.READ, 1)
    }
    val uri = c.contentResolver.insert(Sms.CONTENT_URI, v) ?: return
    // La burbuja aparece ya, sin esperar a releer todos los mensajes
    addNow(Msg(android.provider.Telephony.Threads.getOrCreateThreadId(c, to), to, text,
        v.getAsLong(Sms.DATE), Sms.MESSAGE_TYPE_OUTBOX, true))
    Red.deliver(c, to, text, v.getAsLong(Sms.DATE), uri) { sendSms(c, to, text, uri) }
}

private fun sendSms(c: Context, to: String, text: String, uri: Uri) {
    try {
        val sm = smsManager()
        val parts = sm.divideMessage(text)
        val done = PendingIntent.getBroadcast(c, 0, Intent(c, SentReceiver::class.java).setData(uri),
            PendingIntent.FLAG_IMMUTABLE)
        val list = ArrayList<PendingIntent?>(parts.map { null })
        list[list.lastIndex] = done
        sm.sendMultipartTextMessage(to, null, parts, list, null)
    } catch (e: Exception) { setType(c, uri, Sms.MESSAGE_TYPE_FAILED) }
}

fun setType(c: Context, uri: Uri, type: Int) {
    c.contentResolver.update(uri, ContentValues().apply { put(Sms.TYPE, type) }, null, null)
}

class SentReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val uri = i.data ?: return
        setType(c, uri, if (resultCode == Activity.RESULT_OK) Sms.MESSAGE_TYPE_SENT else Sms.MESSAGE_TYPE_FAILED)
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val msgs = Sms.Intents.getMessagesFromIntent(i)
        val from = msgs.firstOrNull()?.originatingAddress ?: return
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        c.contentResolver.insert(Sms.Inbox.CONTENT_URI, ContentValues().apply {
            put(Sms.ADDRESS, from); put(Sms.BODY, body); put(Sms.DATE, System.currentTimeMillis())
        })
        notify(c, from, body)
    }
}

fun key(n: String) = n.filter { it.isDigit() }.takeLast(10).ifEmpty { n }
fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

fun marked(c: Context, name: String): Set<String> = prefs(c).getStringSet(name, emptySet()) ?: emptySet()
fun toggle(c: Context, name: String, k: String) {
    val set = HashSet(marked(c, name))
    if (!set.remove(k)) set.add(k)
    prefs(c).edit().putStringSet(name, set).apply()
}

fun notify(c: Context, from: String, raw: String) {
    val body = shortText(Efectos.clean(raw))
    if (prefs(c).getBoolean("mute_" + key(from), false) || key(from) in marked(c, "junk")) return
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("sms", "Mensajes".tr, NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(c, from.hashCode(),
        Intent(c, MainActivity::class.java).setData(Uri.fromParts("smsto", from, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    nm.notify(from.hashCode(), Notification.Builder(c, "sms").setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle(from).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
        .setContentIntent(open).setAutoCancel(true).build())
}

class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val data = i.getByteArrayExtra("data") ?: return
        try { downloadMms(c, data) } catch (e: Exception) { notify(c, "MMS", "No se pudo descargar.".tr) }
    }
}

class ReplyService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val to = i?.data?.schemeSpecificPart
        val text = i?.getStringExtra(Intent.EXTRA_TEXT)
        if (to != null && text != null) send(this, to, text)
        stopSelf(id); return START_NOT_STICKY
    }
}

data class Msg(val thread: Long, val address: String, val raw: String, val date: Long, val type: Int, val read: Boolean, val image: String? = null) {
    val body = Efectos.clean(raw)
}
data class Who(val name: String, val photo: String?)

class Bubble(private val color: Int, private val mine: Boolean, val tail: Boolean, private val d: Float,
    private val dashed: Boolean = false, private val rim: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@Bubble.color }
    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat(); val t = 6 * d
        val r = minOf(19 * d, h / 2)
        c.save()
        if (!mine) c.scale(-1f, 1f, w / 2, h / 2)
        if (dashed) {
            val path = Path().apply { addRoundRect(d, d, w - t, h - d, r, r, Path.Direction.CW) }
            if (tail) path.op(Path().apply {
                moveTo(w - t, h - 16 * d)
                quadTo(w - t, h - 4 * d, w - d, h - d)
                quadTo(w - 10 * d, h, w - 18 * d, h - 5 * d)
                close()
            }, Path.Op.UNION)
            paint.style = Paint.Style.FILL; paint.color = color; paint.alpha = 22; c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.3f * d; paint.alpha = 210
            paint.pathEffect = DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
            c.drawPath(path, paint)
            c.restore(); return
        }
        if (rim) {
            c.restore()
            val path = bubblePath(w, h, d, tail, d / 2)
            if (!mine) path.transform(Matrix().apply { setScale(-1f, 1f, w / 2, h / 2) })
            (callback as? View)?.let { Frost.draw(c, it, path) }
            paint.style = Paint.Style.FILL; paint.shader = null; paint.color = color; c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = d; paint.color = Color.WHITE
            paint.shader = LinearGradient(0f, 0f, w, h, intArrayOf(Color.argb(110, 255, 255, 255),
                Color.argb(30, 255, 255, 255), Color.argb(90, 255, 255, 255)), null, Shader.TileMode.CLAMP)
            c.drawPath(path, paint)
            return
        }
        c.drawPath(bubblePath(w, h, d, tail), paint)
        c.restore()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// Foto o video con la forma de la burbuja
class PhotoView(context: Context, private val mine: Boolean, private val tail: Boolean, private val video: Boolean,
    private val empty: Int) : ImageView(context) {
    var sticker = false
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    override fun onDraw(c: Canvas) {
        val moving = drawable as? android.graphics.drawable.AnimatedImageDrawable
        if (sticker) { super.onDraw(c); return } // también los animados, sin recorte
        val w = width.toFloat(); val h = height.toFloat()
        val path = bubblePath(w, h, d, tail)
        if (!mine) path.transform(Matrix().apply { setScale(-1f, 1f, w / 2, h / 2) })
        if (moving != null) {
            val iw = maxOf(1, moving.intrinsicWidth); val ih = maxOf(1, moving.intrinsicHeight)
            val k = maxOf(w / iw, h / ih)
            c.save()
            c.clipPath(path)
            c.translate((w - iw * k) / 2, (h - ih * k) / 2)
            c.scale(k, k)
            moving.setBounds(0, 0, iw, ih)
            moving.draw(c)
            c.restore()
            return
        }
        val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        paint.color = if (bitmap == null) empty else Color.BLACK
        paint.shader = bitmap?.let {
            val k = maxOf(w / it.width, h / it.height)
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((w - it.width * k) / 2, (h - it.height * k) / 2) })
            }
        }
        c.drawPath(path, paint)
        if (video) {
            paint.shader = null; paint.color = Color.argb(150, 0, 0, 0)
            c.drawCircle(w / 2, h / 2, 26 * d, paint)
            paint.color = Color.WHITE
            c.drawPath(Path().apply { moveTo(w / 2 - 8 * d, h / 2 - 12 * d); lineTo(w / 2 + 13 * d, h / 2); lineTo(w / 2 - 8 * d, h / 2 + 12 * d); close() }, paint)
        }
    }
}

class Icon(context: Context, private val kind: String, var color: Int,
    private val fixed: Float? = null) : View(context) { // fixed: tamaño a medida para igualar iconos
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun onDraw(c: Canvas) {
        // La flecha de enviar va en una píldora más ancha que alta: se centra por la altura
        val u = if (kind == "up") height / 37f else width / 44f
        if (kind == "up") c.translate((width - 44 * u) / 2, (height - 44 * u) / 2)
        c.scale(u, u)
        // La x y la flecha de detalle conservan su peso visual dentro del botón
        val size = fixed ?: when (kind) {
            "x" -> 19f
            "compose" -> 18.5f
            "filter" -> 22f
            "search" -> 23f
            "video" -> 18.5f
            "wave" -> 19f
            "phone_fill" -> 19.5f
            "video_fill" -> 16f
            "envelope_fill" -> 16.5f
            else -> 25f
        }
        val tint = if (kind == "chevron") Color.argb(190, Color.red(color), Color.green(color), Color.blue(color)) else color
        if (Glifos.draw(context, c, kind, 22f, 22f, size, tint)) return
        // Solo quedan a mano los que no tienen XML: enviar y sticker
        p.color = color; p.strokeWidth = if (kind == "up") 3.2f else 2.4f
        when (kind) {
            "up" -> c.drawPath(Path().apply { moveTo(22f, 32f); lineTo(22f, 13f); moveTo(14f, 20f); lineTo(22f, 12f); lineTo(30f, 20f) }, p)
            "sticker" -> {
                c.drawArc(9f, 9f, 35f, 35f, 135f, 315f, false, p)
                c.drawPath(Path().apply { moveTo(35f, 22f); quadTo(23f, 21f, 22f, 9f) }, p)
                c.drawLine(8f, 34f, 18f, 34f, p); c.drawLine(13f, 29f, 13f, 39f, p)
            }
        }
    }
}

class Glass(context: Context, private val source: View, private val dark: Boolean, private val fade: Int,
    private val corner: Int = 24) : FrameLayout(context) {
    var backdrop: Drawable? = null // fondo del chat que debe verse a través del cristal
    private val d = resources.displayMetrics.density
    var strength = BLUR // cuánto desenfoca
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("glass") else null
    private var liquid: Any? = null
    private var soft: RenderEffect? = null
    var clear = false // cristal transparente estilo iOS 27
        set(value) { field = value; if (value) elevation = 0f } // sin sombra: se veía oscura a través del cristal
    init {
        setWillNotDraw(false); elevation = if (fade == 0) 6 * d else 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, minOf(v.height / 2f, corner * d)); o.alpha = 0.5f
            }
        }
    }
    // Si algo de detrás cambia, se vuelve a capturar en ese mismo cuadro
    private val spot = IntArray(2)
    private var last = 0
    private val follow = android.view.ViewTreeObserver.OnPreDrawListener {
        if (isShown) {
            val now = behindState(this, spot)
            if (now != last) { last = now; invalidate() }
        }
        true
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        super.onDetachedFromWindow()
    }

    // Difuminado de los bordes: oscuro en modo oscuro y claro en modo claro, sin desenfoque
    private fun drawFade(c: Canvas) {
        val h = height.toFloat()
        val base = if (dark) 0 else 255
        val strength = if (backdrop != null) 0.65f else 1f // con fondo de chat, más ligero
        fun tone(a: Int) = Color.argb((a * strength).toInt(), base, base, base)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        paint.shader = LinearGradient(0f, if (fade > 0) 0f else h, 0f, if (fade > 0) h else 0f,
            intArrayOf(tone(215), tone(165), tone(95), tone(35), tone(0)),
            floatArrayOf(0f, 0.3f, 0.55f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), h, paint)
        paint.shader = null
    }

    override fun onDraw(c: Canvas) {
        if (fade == 1 || fade == -1) { drawFade(c); return }
        val w = width.toFloat(); val h = height.toFloat()
        val rad = if (fade == 0) minOf(h / 2, corner * d) else 0f
        val shape = Path().apply { addRoundRect(0f, 0f, w, h, rad, rad, Path.Direction.CW) }
        val layer = if (fade == 0) c.save() else c.saveLayer(0f, 0f, w, h, null)
        // El cuerpo deja un margen para que los bordes queden por fuera
        if (fade == 0) c.clipPath(Path().apply { addRoundRect(1.3f * d, 1.3f * d, w - 1.3f * d, h - 1.3f * d, rad, rad, Path.Direction.CW) })
        else c.clipPath(shape)
        val blur = Build.VERSION.SDK_INT >= 31 && node != null && c.isHardwareAccelerated && !Ahorro.on(context)
        // Dentro de la captura de otro cristal se reutiliza lo ya grabado
        if (Build.VERSION.SDK_INT >= 31 && node != null && blur && capturing == 0) {
            val a = IntArray(2); val b = IntArray(2)
            source.getLocationInWindow(a); getLocationInWindow(b)
            node.setPosition(0, 0, width, height)
            val r = node.beginRecording()
            r.clipRect(0, 0, width, height)
            r.drawColor(if (dark) Color.BLACK else Color.WHITE)
            backdrop?.let { it.setBounds(-b[0], -b[1], rootView.width - b[0], rootView.height - b[1]); it.draw(r) }
            capturing++
            try {
                if (source.rootView === rootView) drawBehind(this, r)
                else { r.translate((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat()); drawView(source, r) }
            } finally { capturing--; node.endRecording() }
            val radius = (if (fade == 2) BLUR_PANEL else strength) * d
            // El mismo desenfoque suave en todo; los cristales además refractan
            node.setRenderEffect(if (Build.VERSION.SDK_INT >= 33 && fade == 0) {
                val lens = liquid as? Liquid ?: Liquid().also { liquid = it }
                lens.effect(w, h, rad, d, radius)
            } else soft ?: RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP).also { soft = it })
        }
        if (Build.VERSION.SDK_INT >= 31 && node != null && blur && capturing == 0 && node.hasDisplayList()) c.drawRenderNode(node)
        paint.style = Paint.Style.FILL
        val refracts = Build.VERSION.SDK_INT >= 33 && fade == 0
        paint.color = if (blur && refracts && strength == BLUR) { if (dark) Color.argb(75, 40, 40, 45) else Color.argb(110, 250, 250, 252) }
            else if (blur) glassTint(dark)
            else if (dark) Color.argb(240, 40, 40, 43) else Color.argb(240, 250, 250, 250)
        // Arriba y abajo solo desenfoque, sin velo blanco ni negro
        if (fade == 2) paint.color = if (!blur) paint.color
            else if (dark) Color.argb(140, 0, 0, 0) else Color.argb(160, 255, 255, 255)
        if (fade == 0 || fade == 2) c.drawPaint(paint)
        if (fade == 1 || fade == -1) {
            val mask = Paint().apply {
                shader = LinearGradient(0f, if (fade > 0) h * 0.3f else h * 0.7f, 0f, if (fade > 0) h else 0f,
                    Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            c.drawRect(0f, 0f, w, h, mask)
        }
        c.restoreToCount(layer)
        if (fade != 0) return
        val rim = Path().apply { addRoundRect(1.3f * d, 1.3f * d, w - 1.3f * d, h - 1.3f * d, rad, rad, Path.Direction.CW) }
        glassFinish(c, rim, d, dark)
    }
}

// Tarjeta de vista previa: se mueve y cambia de tamaño sin volver a medir su contenido.
class Card(context: Context) : FrameLayout(context) {
    val rect = RectF()
    var radius = 0f
    var color = Color.BLACK
    var wall: android.graphics.drawable.Drawable? = null
    var wallAlpha = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    init { setWillNotDraw(false) }
    override fun onDraw(c: Canvas) {
        paint.color = color
        c.drawRoundRect(rect, radius, radius, paint)
        val picture = wall ?: return
        if (wallAlpha <= 0f || rect.isEmpty) return
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.save(); c.clipPath(path)
        c.saveLayerAlpha(rect, (255 * wallAlpha.coerceAtMost(1f)).toInt())
        picture.setBounds(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
        picture.draw(c)
        c.restore(); c.restore()
    }
    override fun dispatchDraw(c: Canvas) {
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.save(); c.clipPath(path); super.dispatchDraw(c); c.restore()
    }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN && !rect.contains(e.x, e.y)) return false
        super.dispatchTouchEvent(e)
        return true
    }
}

// Iconos redondos del menú "+"
class AppIcon(context: Context, private val kind: String) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun fill(color: Int) { p.style = Paint.Style.FILL; p.color = color }
    private fun stroke(color: Int, w: Float) { p.style = Paint.Style.STROKE; p.color = color; p.strokeWidth = w }
    override fun onDraw(c: Canvas) {
        c.scale(width / 44f, width / 44f)
        fill(Color.parseColor(when (kind) {
            "camera" -> "#8E8E93"; "photos" -> "#30B0C7"; "audio" -> "#FF5E3A"; "images" -> "#FF2D55"
            "checkin" -> "#FFD60A"; "poll" -> "#FF9F0A"; "drawing" -> "#FFFFFF"; "location" -> "#34C759"; "touch" -> "#111113"; "memoji" -> "#5E5CE6"; "sticker" -> "#34C759"
            else -> "#0A84FF"
        }))
        c.drawCircle(22f, 22f, 22f, p)
        val white = Color.WHITE
        when (kind) {
            "camera" -> {
                stroke(white, 2.6f); c.drawRoundRect(10f, 15f, 34f, 32f, 4f, 4f, p)
                c.drawLine(17f, 12f, 27f, 12f, p); c.drawCircle(22f, 23.5f, 5f, p)
            }
            "photos" -> {
                stroke(white, 2.6f); c.drawRoundRect(10f, 12f, 34f, 32f, 4f, 4f, p)
                c.drawPath(Path().apply { moveTo(12f, 29f); lineTo(19f, 21f); lineTo(24f, 27f); lineTo(27f, 24f); lineTo(32f, 29f) }, p)
                fill(white); c.drawCircle(28f, 18f, 2.4f, p)
            }
            "audio" -> {
                stroke(white, 2.6f)
                floatArrayOf(4f, 10f, 20f, 14f, 8f, 4f).forEachIndexed { i, h ->
                    c.drawLine(12f + i * 4, 22f - h / 2, 12f + i * 4, 22f + h / 2, p)
                }
            }
            "images" -> { stroke(white, 3f); c.drawCircle(20f, 20f, 8f, p); c.drawLine(26f, 26f, 32f, 32f, p) }
            "checkin" -> { stroke(Color.BLACK, 4f); c.drawPath(Path().apply { moveTo(13f, 23f); lineTo(19f, 30f); lineTo(31f, 14f) }, p) }
            "store" -> {
                stroke(white, 2.8f); c.drawLine(15f, 32f, 24f, 14f, p); c.drawLine(20f, 14f, 29f, 32f, p); c.drawLine(11f, 27f, 33f, 27f, p)
            }
            "drawing" -> {
                stroke(Color.rgb(200, 200, 205), 1f); c.drawCircle(22f, 22f, 21.5f, p)
                stroke(Color.BLACK, 3.6f)
                c.drawPath(Path().apply { moveTo(11f, 27f); cubicTo(20f, 6f, 25f, 14f, 21f, 23f); cubicTo(17f, 34f, 26f, 32f, 29f, 24f); quadTo(31f, 21f, 33f, 28f) }, p)
            }
            "poll" -> {
                fill(white)
                c.drawRoundRect(12f, 13f, 32f, 18f, 2.5f, 2.5f, p)
                c.drawRoundRect(12f, 20f, 26f, 25f, 2.5f, 2.5f, p)
                c.drawRoundRect(12f, 27f, 29f, 32f, 2.5f, 2.5f, p)
            }
            "location" -> {
                fill(white); c.drawCircle(22f, 22f, 12f, p); fill(Color.rgb(10, 132, 255)); c.drawCircle(22f, 22f, 8.5f, p)
            }
            "touch" -> {
                fill(Color.rgb(255, 55, 95))
                c.drawPath(Path().apply {
                    moveTo(22f, 33f); cubicTo(4f, 22f, 12f, 6f, 22f, 16f); cubicTo(32f, 6f, 40f, 22f, 22f, 33f); close()
                }, p)
            }
            "memoji" -> {
                stroke(white, 2.6f); c.drawCircle(22f, 22f, 12f, p); c.drawArc(16f, 17f, 28f, 29f, 25f, 130f, false, p)
                fill(white); c.drawCircle(18f, 19f, 1.8f, p); c.drawCircle(26f, 19f, 1.8f, p)
            }
            "sticker" -> {
                stroke(white, 2.6f)
                c.drawPath(Path().apply { moveTo(24f, 33f); cubicTo(6f, 36f, 6f, 8f, 22f, 10f); cubicTo(32f, 10f, 35f, 18f, 34f, 23f); close() }, p)
                c.drawPath(Path().apply { moveTo(24f, 33f); quadTo(24f, 23f, 34f, 23f) }, p)
            }
            else -> {
                stroke(white, 2.6f); c.drawCircle(22f, 22f, 12f, p)
                c.drawLine(22f, 15f, 22f, 22f, p); c.drawLine(22f, 22f, 27f, 25f, p)
            }
        }
    }
}

// Fila que se desliza para mostrar botones a la izquierda y a la derecha
class SwipeRow(context: Context, private val front: View, private val pressed: Int) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val back = GradientDrawable().apply { cornerRadius = 28 * d; setColor(Color.TRANSPARENT) }
    val leading = LinearLayout(context)
    val trailing = LinearLayout(context)
    private var downX = 0f
    private var downY = 0f
    private var start = 0f
    private var dragging = false
    private var full = false

    // Botón deslizable: ancho normal y lo que hace al tirar hasta el final
    class Action(val width: Int, val stays: Boolean, val run: () -> Unit)

    init {
        addView(leading, LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        addView(trailing, LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        front.background = back
        addView(front, LayoutParams(-1, -2))
        move(0f)
    }

    private fun move(x: Float) {
        front.translationX = x
        back.setColor(if (x == 0f) Color.TRANSPARENT else pressed)
        paint(leading, x, 0); paint(trailing, -x, trailing.childCount - 1)
    }

    // Ancho de los botones sin estirar
    private fun natural(box: LinearLayout): Int {
        var total = box.paddingLeft + box.paddingRight
        for (i in 0 until box.childCount) {
            val lp = box.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            total += ((box.getChildAt(i).tag as? Action)?.width ?: lp.width) + lp.leftMargin + lp.rightMargin
        }
        return total
    }

    private fun main(box: LinearLayout) = box.getChildAt(if (box === leading) 0 else box.childCount - 1)

    private fun isFull(box: LinearLayout, shown: Float) =
        box.childCount > 0 && shown > maxOf(width * 0.55f, natural(box) + 40 * d)

    private fun paint(box: LinearLayout, shown: Float, main: Int) {
        box.visibility = if (shown > 0f) View.VISIBLE else View.INVISIBLE
        val size = natural(box)
        val t = (shown / maxOf(1, size)).coerceIn(0f, 1f)
        val extra = maxOf(0f, shown - size).toInt()
        val far = isFull(box, shown)
        for (i in 0 until box.childCount) box.getChildAt(i).apply {
            alpha = if (far && i != main) 0.5f * t else t
            scaleX = 0.5f + 0.5f * t; scaleY = 0.5f + 0.5f * t
            val action = tag as? Action
            if (i == main && action != null && layoutParams.width != action.width + extra) {
                layoutParams.width = action.width + extra
                requestLayout()
            }
        }
    }

    fun settle(target: Float, done: () -> Unit = {}) {
        val from = front.translationX
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { move(from + (target - from) * it.animatedFraction) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { move(target); done() }
            })
            start()
        }
        if (target != 0f) opened = this else if (opened === this) opened = null
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; start = front.translationX; dragging = false
                opened?.let { if (it !== this) it.settle(0f) }
                // Si está abierta, tocar la conversación solo la cierra
                return start != 0f && e.x >= start && e.x <= width + start
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.rawY - downY) * 1.3f) {
                    dragging = true; parent.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = e.rawX - downX
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.rawY - downY)) {
                    dragging = true; parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    val x = (start + dx).coerceIn(if (trailing.childCount > 0) -width.toFloat() else 0f,
                        if (leading.childCount > 0) width.toFloat() else 0f)
                    move(x)
                    val now = isFull(leading, x) || isFull(trailing, -x)
                    if (now != full) { full = now; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val x = front.translationX
                val box = if (x > 0f) leading else trailing
                val action = if (box.childCount > 0) main(box).tag as? Action else null
                if (e.actionMasked == MotionEvent.ACTION_UP && dragging && action != null && isFull(box, Math.abs(x))) {
                    // Tirón completo: eliminar sale de la pantalla; leído / no leído regresa a su sitio
                    val end = if (action.stays) 0f else if (x > 0f) width.toFloat() else -width.toFloat()
                    settle(end) { action.run() }
                } else {
                    val lead = natural(leading)
                    val trail = natural(trailing)
                    settle(if (!dragging) 0f
                        else if (leading.childCount > 0 && x > lead / 2f) lead.toFloat()
                        else if (trailing.childCount > 0 && x < -trail / 2f) -trail.toFloat()
                        else 0f)
                }
                full = false
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (opened === this) opened = null
    }

    companion object { private var opened: SwipeRow? = null }
}

// Burbuja de pensamiento con la carita o el emoji elegido
class Thought(context: Context, val mine: Boolean, private val dark: Boolean) : View(context) {
    var emoji: String? = null
        set(value) { field = value; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var joined = true // unida a la barra: el cristal lo pinta TapbackGlass
        set(value) { field = value; invalidate() }
    // Círculos de la burbuja, en las coordenadas de la vista
    fun outline(): Path {
        val shape = Path()
        listOf(Triple(46f, 36f, 31f), Triple(21f, 64f, 10f), Triple(9f, 81f, 6f)).forEach { (x, y, r) ->
            shape.op(Path().apply { addCircle(x, y, r, Path.Direction.CW) }, Path.Op.UNION)
        }
        shape.transform(Matrix().apply {
            if (!mine) postScale(-1f, 1f, 40f, 45f)
            postScale(width / 80f, height / 90f)
        })
        return shape
    }
    override fun onDraw(c: Canvas) {
        if (!joined) {
            val d = resources.displayMetrics.density
            val shape = outline()
            p.style = Paint.Style.FILL; p.color = glassTint(dark); c.drawPath(shape, p)
            glassFinish(c, shape, d, dark)
        }
        c.scale(width / 80f, height / 90f)
        p.style = Paint.Style.FILL
        val x = if (mine) 46f else 34f
        val value = emoji
        if (value != null) {
            p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
            if (value == "HAHA") {
                p.color = Color.rgb(10, 132, 255)
                p.textSize = 19f; p.typeface = Typeface.DEFAULT_BOLD
                c.drawText("HA", x, 34f, p); c.drawText("HA", x, 53f, p)
            } else {
                p.textSize = 32f
                c.drawText(value, x, 36f - (p.ascent() + p.descent()) / 2, p)
            }
        } else {
            p.color = if (dark) Color.rgb(199, 199, 204) else Color.rgb(99, 99, 102); p.style = Paint.Style.STROKE; p.strokeWidth = 3.5f
            c.drawCircle(x, 36f, 17f, p)
            p.style = Paint.Style.FILL
            c.drawCircle(x - 6f, 30f, 2.8f, p); c.drawCircle(x + 6f, 30f, 2.8f, p)
            c.drawArc(x - 10f, 29f, x + 10f, 47f, 0f, 180f, true, p)
        }
    }
}

// La barra de reacciones y la burbuja de la carita son una sola pieza de cristal
class TapbackGlass(context: Context, private val bar: View, private val thought: Thought,
    private val dark: Boolean) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val lens = Lente()

    private val liquid by lazy { Liquid() }

    // La barra y los tres círculos de la carita, medidos dentro de la zona capturada
    private fun pieces(box: RectF): FloatArray {
        val r = RectF()
        place(Path().apply { addRect(0f, 0f, bar.width.toFloat(), bar.height.toFloat(), Path.Direction.CW) }, bar)
            .computeBounds(r, true)
        return floatArrayOf(r.left - box.left, r.top - box.top, r.right - box.left, r.bottom - box.top)
    }
    private fun circles(box: RectF): FloatArray {
        val out = FloatArray(9) { -10000f }
        out[2] = 0f; out[5] = 0f; out[8] = 0f
        if (!thought.joined) return out
        listOf(floatArrayOf(46f, 36f, 31f), floatArrayOf(21f, 64f, 10f), floatArrayOf(9f, 81f, 6f)).forEachIndexed { i, o ->
            val x = (if (thought.mine) o[0] else 80f - o[0]) * thought.width / 80f
            val point = floatArrayOf(x, o[1] * thought.height / 90f)
            thought.matrix.mapPoints(point)
            out[i * 3] = point[0] + thought.left - box.left
            out[i * 3 + 1] = point[1] + thought.top - box.top
            out[i * 3 + 2] = o[2] * thought.width / 80f * thought.scaleX
        }
        return out
    }

    // Posición de la barra, la carita y todo lo que hay detrás
    private var last = 0
    private fun state(): Int {
        val group = parent as? ViewGroup ?: return 0
        val views = (0 until group.indexOfChild(this)).map { group.getChildAt(it) } + bar + thought
        return views.map { listOf(it.x, it.y, it.scaleX, it.scaleY, it.alpha, it.width, it.height, it.visibility) }
            .hashCode() * 31 + thought.joined.hashCode()
    }
    private val follow = android.view.ViewTreeObserver.OnPreDrawListener {
        val now = state()
        if (now != last) { last = now; invalidate() }
        true
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        super.onDetachedFromWindow()
    }

    // Lleva una figura al lugar, tamaño y escala que tiene su vista en este cuadro
    private fun place(shape: Path, v: View) = shape.apply {
        transform(v.matrix)
        offset(v.left.toFloat(), v.top.toFloat())
    }

    override fun onDraw(c: Canvas) {
        if (bar.visibility != View.VISIBLE) return
        val shape = place(Path().apply {
            addRoundRect(0f, 0f, bar.width.toFloat(), bar.height.toFloat(), 30 * d, 30 * d, Path.Direction.CW)
        }, bar)
        if (thought.joined) shape.op(place(thought.outline(), thought), Path.Op.UNION)
        // La captura cubre las dos piezas juntas, para que no se note ningún corte entre ellas
        val box = RectF()
        shape.computeBounds(box, true)
        val save = c.save()
        c.clipPath(shape)
        c.translate(box.left, box.top)
        val bent = bar.alpha >= 0.99f &&
            lens.draw(c, this, box.left, box.top, box.width(), box.height(), 0f, dark, BLUR * d) {
                liquid.joined(pieces(box), circles(box), d, BLUR * d)
            }
        c.restoreToCount(save)
        p.style = Paint.Style.FILL
        p.color = if (bent) { if (dark) Color.argb(75, 40, 40, 45) else Color.argb(110, 250, 250, 252) }
            else if (Ahorro.on(context)) { if (dark) Color.argb(240, 40, 40, 43) else Color.argb(240, 250, 250, 250) }
            else glassTint(dark)
        p.alpha = (p.alpha * bar.alpha).toInt()
        c.drawPath(shape, p)
        glassFinish(c, shape, d, dark, bar.alpha)
    }
}

// Descarga título e imagen de un enlace y los guarda en memoria
object Links {
    class Preview(val title: String, val image: Bitmap?, val about: String = "")
    private val cache = HashMap<String, Preview>()
    private val waiting = HashMap<String, ArrayList<(Preview) -> Unit>>()
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun first(text: String): String? {
        val f = android.util.Patterns.WEB_URL.matcher(text)
        while (f.find()) {
            val u = f.group()
            if (f.start() > 0 && text[f.start() - 1] == '@') continue
            if (u.startsWith("http", true) || u.startsWith("www.", true) || u.contains("/")) return u
        }
        return null
    }

    fun full(u: String) = when {
        u.startsWith("https://", true) -> u
        u.startsWith("http://", true) -> "https://" + u.substring(7)
        else -> "https://$u"
    }

    fun host(u: String) = Uri.parse(full(u)).host?.removePrefix("www.") ?: u
    fun cached(u: String) = cache[u]

    fun load(u: String, done: (Preview) -> Unit) {
        cache[u]?.let { done(it); return }
        waiting[u]?.let { it.add(done); return }
        waiting[u] = arrayListOf(done)
        pool.execute {
            val result = try { fetch(full(u)) } catch (e: Exception) { null }
            main.post {
                val value = result ?: Preview(host(u), null)
                // Si falló, no se guarda: se vuelve a intentar la próxima vez
                if (result != null) cache[u] = value
                waiting.remove(u)?.forEach { it(value) }
            }
        }
    }

    private fun bytes(url: String, limit: Int): ByteArray {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 5000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; MiMensajes)")
        try {
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() < limit) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            }
        } finally { c.disconnect() }
    }

    private fun picture(url: String): Bitmap? = try {
        val data = bytes(url, 4_000_000)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 900) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
    } catch (e: Exception) { null }

    // Nombre del servicio si el enlace es una canción, álbum o lista; si no, null
    fun music(u: String): String? {
        val uri = Uri.parse(full(u))
        val path = uri.pathSegments
        return when (uri.host?.removePrefix("www.")) {
            "open.spotify.com" -> "Spotify".takeIf { path.any { it == "track" || it == "album" || it == "playlist" } }
            "spotify.link" -> "Spotify"
            "music.youtube.com" -> "YouTube Music".takeIf { uri.getQueryParameter("v") != null }
            "music.apple.com" -> "Apple Music".takeIf { appleId(uri) != null }
            else -> null
        }
    }

    private fun appleId(uri: Uri) = (uri.getQueryParameter("i") ?: uri.lastPathSegment)?.takeIf { id -> id.isNotEmpty() && id.all { it.isDigit() } }

    private fun json(url: String) = org.json.JSONObject(String(bytes(url, 300_000)))

    // Portada, nombre y artista (el artista va en "about")
    private fun song(url: String, service: String): Preview? {
        val uri = Uri.parse(url)
        if (service == "Apple Music") {
            val country = uri.pathSegments.firstOrNull()?.takeIf { it.length == 2 } ?: "us"
            val item = json("https://itunes.apple.com/lookup?id=${appleId(uri)}&country=$country").getJSONArray("results").getJSONObject(0)
            return Preview(item.optString("trackName").ifEmpty { item.getString("collectionName") },
                picture(item.getString("artworkUrl100").replace("100x100", "300x300")), item.getString("artistName"))
        }
        if (service == "YouTube Music") {
            val id = uri.getQueryParameter("v") ?: return null
            val data = json("https://www.youtube.com/oembed?format=json&url=" + Uri.encode("https://www.youtube.com/watch?v=$id"))
            // mqdefault no tiene franjas negras: el cuadro central es la portada
            return Preview(data.getString("title"), picture("https://i.ytimg.com/vi/$id/mqdefault.jpg"),
                data.getString("author_name").removeSuffix(" - Topic"))
        }
        val page = String(bytes(url, 600_000))
        fun meta(name: String) = Regex("<meta[^>]*property=\"og:$name\"[^>]*content=\"([^\"]*)\"").find(page)
            ?.let { android.text.Html.fromHtml(it.groupValues[1], 0).toString() }
        val title = meta("title")
        val cover = meta("image")
        if (title != null && cover != null) {
            val artist = if (url.contains("/playlist/")) "" else meta("description")?.substringBefore(" · ") ?: ""
            return Preview(title, picture(cover), artist)
        }
        val data = json("https://open.spotify.com/oembed?url=" + Uri.encode(url))
        return Preview(data.getString("title"), picture(data.getString("thumbnail_url")))
    }

    private fun fetch(url: String): Preview {
        music(url)?.let { service -> song(url, service)?.let { return it } }
        val uri = Uri.parse(url)
        val h = uri.host?.removePrefix("www.")?.removePrefix("m.") ?: ""
        val video = if (h == "youtu.be") uri.pathSegments.firstOrNull()
            else if (h == "youtube.com" || h == "music.youtube.com") uri.getQueryParameter("v")
                ?: uri.pathSegments.getOrNull(1)?.takeIf { uri.pathSegments[0] == "shorts" }
            else null
        if (video != null) {
            val json = org.json.JSONObject(String(bytes("https://www.youtube.com/oembed?format=json&url=" + Uri.encode(url), 100_000)))
            return Preview(json.getString("title"), picture("https://i.ytimg.com/vi/$video/hqdefault.jpg"))
        }
        // X no entrega datos en la página: se usa su servicio oficial de publicaciones incrustadas
        if ((h == "x.com" || h == "twitter.com" || h == "mobile.twitter.com") && uri.pathSegments.contains("status")) {
            val address = "https://twitter.com" + uri.encodedPath
            val json = org.json.JSONObject(String(bytes("https://publish.twitter.com/oembed?omit_script=1&url=" + Uri.encode(address), 100_000)))
            val body = Regex("<p[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).find(json.getString("html"))?.groupValues?.get(1) ?: ""
            val post = android.text.Html.fromHtml(body, 0).toString().replace(Regex("pic\\.twitter\\.com/\\S+"), "").trim()
            return Preview("${json.getString("author_name")} en X", null, post)
        }
        val page = String(bytes(url, 600_000))
        val tags = Regex("<meta\\s[^>]*>", RegexOption.IGNORE_CASE).findAll(page).map { it.value }.toList()
        fun meta(name: String): String? {
            val tag = tags.firstOrNull { Regex("(property|name)\\s*=\\s*[\"']$name[\"']", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                ?: return null
            return Regex("content\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).find(tag)
                ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        }
        val raw = meta("og:title")
            ?: Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)
            ?: host(url)
        val title = android.text.Html.fromHtml(raw, 0).toString().trim()
        val image = meta("og:image")?.let { picture(full(java.net.URL(java.net.URL(url), it.replace("&amp;", "&")).toString())) }
        val about = android.text.Html.fromHtml(meta("og:description") ?: meta("description") ?: "", 0).toString().trim()
        return Preview(title, image, about)
    }
}

class Toggle(context: Context, private var on: Boolean, private val dark: Boolean, changed: (Boolean) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pos = if (on) 1f else 0f
    init {
        setOnClickListener {
            on = !on; changed(on)
            ValueAnimator.ofFloat(pos, if (on) 1f else 0f).apply {
                duration = 220
                addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            }.start()
        }
    }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val gap = h * 0.08f
        val off = if (dark) Color.rgb(72, 72, 76) else Color.rgb(187, 187, 190)
        paint.color = ArgbEvaluator().evaluate(pos, off, Color.rgb(52, 199, 89)) as Int
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
        val thumb = w * 0.6f
        val x = gap + pos * (w - thumb - 2 * gap)
        paint.color = Color.WHITE
        c.drawRoundRect(x, gap, x + thumb, h - gap, h / 2, h / 2, paint)
    }
}

private var crashWatched = false

class MainActivity : Activity() {
    private var chat: String? = null
    private var draft = ""
    private var query = ""
    private var onlyUnread = false
    private var searching = false
    private var picked: HashSet<Long>? = null
    private var folder = 0
    private val binChosen = HashSet<Long>() // conversaciones marcadas en Eliminados
    private var editing = false
    private var stage: FrameLayout? = null
    private var section = ""
    private var mediaFilter = 0 // Fotos del contacto: 0 todo, 1 fotos, 2 videos, 3 capturas
    private val screenshots = HashMap<String, Boolean>()
    private var jump = 0L
    private val expanded = HashSet<Long>()
    private var list: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var badge: TextView? = null
    private var filterBadge: TextView? = null
    private var scheduler: ((Later?) -> Unit)? = null
    private var seenThread: String? = null
    private var seenLast = 0L
    private var limit = 60
    private var limitChat: String? = null
    private var hasOlder = false
    private var loadingOlder = false
    private var riseAfter = 0L
    private var riseStart = 0L
    private var riseShift = 0
    private var dotsAfter = 0L
    private var dotsUntil = 0L
    private var dotsFor: String? = null // chat que ya muestra la burbuja
    private var dotsLast = 0L
    private var field: EditText? = null
    private var openPanel: ((Int) -> Unit)? = null
    private var openDrawing: (() -> Unit)? = null
    private var openGifs: (() -> Unit)? = null
    private var openPlace: (() -> Unit)? = null
    private var openTouch: (() -> Unit)? = null
    private var attachSketch: (() -> Unit)? = null
    // Encuesta a medio armar en la barra de texto
    private var openPoll: (() -> Unit)? = null
    private var openCheck: (() -> Unit)? = null
    // Check In a medio armar en la barra de texto
    private var checkChat: String? = null
    private var checkWait: Long? = null
    private var checkPlace: String? = null
    private var pollChat: String? = null
    private val pollOptions = mutableListOf<String>()
    private var pollTarget: Msg? = null // encuesta a la que se le agregan opciones
    private var pollLocked = 0
    private var pollClosed: (() -> Unit)? = null
    private var openChoice: ((Msg, List<String>) -> Unit)? = null
    private var animateDock = false // se acaba de adjuntar algo: el cajón sube con animación
    // Adjuntos en espera: se pueden juntar varios
    private class Pending(val image: Bitmap? = null, val photo: Boolean = false,
        val data: ByteArray? = null, val type: String = "", val mio: Boolean = false)
    private val queued = ArrayList<Pending>()
    private var pendingChat: String? = null
    private fun addPending(to: String?, item: Pending) {
        if (pendingChat != to) queued.clear()
        pendingChat = to; queued.add(item)
        attachSketch?.invoke()
    }
    private val picks = ArrayList<String>()
    private var pickChat: String? = null
    private var openGallery: (() -> Unit)? = null
    private var openVoice: (() -> Unit)? = null
    private var voiceNote: VoiceNote? = null
    private var pauseVoice: (() -> Unit)? = null

    private fun showGallery() {
        val needed = if (Build.VERSION.SDK_INT >= 34) arrayOf("android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
            else if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO")
            else arrayOf("android.permission.READ_EXTERNAL_STORAGE")
        if (needed.any { checkSelfPermission(it) == 0 }) openGallery?.invoke() else requestPermissions(needed, 43)
    }

    // Cada foto o video se envía como un MMS; el comentario va con el primero
    private fun sendPicks(to: String, items: List<String>, caption: String, link: String? = null) {
        Thread {
            var text = caption
            var failed = 0
            items.forEach { item ->
                try {
                    val source = Uri.parse(item.substringBefore('#'))
                    val data: ByteArray
                    val type: String
                    if (item.endsWith("#video")) {
                        type = contentResolver.getType(source) ?: "video/mp4"
                        val size = contentResolver.openFileDescriptor(source, "r")!!.use { it.statSize }
                        if (size > carrierLimit()) { failed++; return@forEach }
                        data = contentResolver.openInputStream(source)!!.use { it.readBytes() }
                    } else if (contentResolver.getType(source) == "image/gif") {
                        type = "image/gif"
                        data = contentResolver.openInputStream(source)!!.use { it.readBytes() }
                        if (data.size > maxOf(carrierLimit(), 900_000)) { failed++; return@forEach }
                    } else {
                        type = "image/jpeg"
                        data = jpeg(decode(ImageDecoder.createSource(contentResolver, source), 2048), text)
                    }
                    val words = text
                    text = ""
                    runOnUiThread { sendMms(this, to, data, type, words); fill() }
                } catch (e: Exception) { failed++ }
            }
            val left = text
            runOnUiThread {
                if (left.isNotBlank()) { send(this, to, left); fill() }
                // El enlace va en su propio mensaje para que llegue con su vista previa
                if (link != null) { send(this, to, link); fill() }
                if (failed > 0) Toast.makeText(this, tx("$failed sin enviar: el archivo es muy grande o no se pudo leer", "$failed not sent: the file is too large or couldn't be read"), Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    // Audio o Digital Touch adjunto: espera en la barra hasta tocar la flecha
    private fun attachClip(to: String, data: ByteArray, type: String) {
        VoicePlayer.stop()
        addPending(to, Pending(data = data, type = type))
    }

    private fun sendPending(to: String, item: Pending, note: String, caption: (String) -> String) {
        val image = item.image
        val data = item.data
        if (image != null) {
            val words = caption(note)
            if (item.photo) Thread {
                val bytes = jpeg(image, words)
                runOnUiThread { sendMms(this, to, bytes, "image/jpeg", words); fill() }
            }.start() else sendMms(this, to, png(image), "image/png", words)
        } else if (data != null && item.type == "geo") {
            val message = (if (note.isEmpty()) "" else "$note\n") + String(data)
            val words = if (focus == null) message else caption(message)
            Lugar.find(message)?.let { (lat, lon) ->
                Lugar.snapshot(this, lat, lon, Lugar.isPin(message)) { map ->
                    if (map == null) Toast.makeText(this, "No se pudo crear el mapa. Revisa internet.".tr, Toast.LENGTH_SHORT).show()
                    else { sendMms(this, to, jpeg(map, words), "image/jpeg", words); fill() }
                }
            }
        } else if (data != null) {
            val words = if (focus == null) note else caption(note.ifEmpty {
                if (item.type.startsWith("audio/")) AUDIO_TEXT else if (item.type.startsWith("image/")) PHOTO_TEXT else VIDEO_TEXT
            })
            sendMms(this, to, data, item.type, words, item.mio)
        }
    }

    private fun clipCell(data: ByteArray, clipType: String, remove: () -> Unit): View {
        val audio = clipType.startsWith("audio/")
        val file = java.io.File(cacheDir, "clip${data.contentHashCode()}" + if (audio) ".amr" else ".mp4").apply { writeBytes(data) }
        val cell = FrameLayout(this)
        if (audio) {
            val uri = Uri.fromFile(file).toString()
            val bubble = VoiceBubble(this, uri, true, false, blue, Color.WHITE)
            bubble.setOnClickListener { VoicePlayer.toggle(this, uri); bubble.invalidate() }
            cell.addView(bubble, FrameLayout.LayoutParams(dp(250), dp(56)).apply { rightMargin = dp(34) })
        } else if (clipType == "geo") {
            Lugar.find(String(data))?.let { (lat, lon) ->
                cell.addView(Lugar.card(this, lat, lon, "", Lugar.isPin(String(data)), dark), FrameLayout.LayoutParams(-2, -2))
            }
        } else if (clipType.startsWith("image/")) {
            val gif = ImageView(this).apply {
                setImageDrawable(Gifs.drawable(data)); adjustViewBounds = true; maxWidth = dp(220)
                background = round(if (clipType == "image/gif") Color.BLACK else Color.TRANSPARENT).apply { cornerRadius = dp(20).toFloat() }; clipToOutline = true
            }
            cell.addView(gif, FrameLayout.LayoutParams(-2, dp(170)))
        } else {
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = round(Color.BLACK).apply { cornerRadius = dp(20).toFloat() }; clipToOutline = true
            }
            try {
                val reader = android.media.MediaMetadataRetriever()
                reader.setDataSource(file.path)
                image.setImageBitmap(reader.getFrameAtTime(0))
                reader.release()
            } catch (e: Exception) {}
            // Tocar la miniatura reproduce el video antes de enviarlo
            image.setOnClickListener {
                val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                val video = android.widget.VideoView(this)
                video.setVideoPath(file.path)
                video.setOnCompletionListener { dialog.dismiss() }
                val frame = FrameLayout(this)
                frame.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                frame.setOnClickListener { dialog.dismiss() }
                dialog.window?.setWindowAnimations(R.style.Suave)
                dialog.setContentView(frame); dialog.show(); video.start()
            }
            cell.addView(image, FrameLayout.LayoutParams(dp(134), dp(170)))
        }
        cell.addView(Icon(this, "x", if (audio) fg else Color.WHITE).apply {
            if (!audio) background = android.graphics.drawable.InsetDrawable(round(Color.argb(130, 0, 0, 0)), dp(7))
            setOnClickListener { VoicePlayer.stop(); vanish(cell, remove) }
        }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END))
        return cell
    }

    // Deja la imagen en el cajón de texto; se envía al tocar la flecha
    private fun attachImage(image: Bitmap, photo: Boolean) {
        addPending(chat, Pending(image = image, photo = photo))
    }
    private var closePanel: (() -> Boolean)? = null
    private var stickerPanel: StickerPanel? = null
    private var stickerTarget: Msg? = null // mensaje elegido con "Añadir sticker".tr
    private val stickerImages = HashMap<String, Bitmap?>()
    private var intro: Intro? = null
    private val glasses = ArrayList<Glass>()
    private val people = HashMap<String, Who>()
    private val es = Locale("es", "CO")
    private val blue = Color.rgb(10, 132, 255)
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) Color.BLACK else Color.WHITE
    private val fg get() = if (dark) Color.WHITE else Color.BLACK
    private val soft get() = if (dark) Color.rgb(38, 38, 41) else Color.rgb(233, 233, 235)
    private val line get() = if (dark) Color.rgb(44, 44, 46) else Color.rgb(220, 220, 222)
    private val dim: Int get() = if (!wallOn()) Color.rgb(142, 142, 147)
        else if (dark) Color.argb(190, 255, 255, 255) else Color.argb(170, 0, 0, 0)
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) {
            refreshMessages(this@MainActivity) { fill() }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        BarraTexto.blocked = { effectsPanel?.parent != null }
        BarraTexto.format = { v ->
            val input = if (v === editBox) editBox else field
            if (input != null && v === input) ({ kind: Int ->
                Efectos.toggle(input.text, minOf(input.selectionStart, input.selectionEnd),
                    maxOf(input.selectionStart, input.selectionEnd), kind)
            }) else null
        }
        BarraTexto.extras = { v ->
            val input = field
            if (input != null && v === input) listOf("Efectos de texto".tr to { openEffects?.invoke(input); Unit })
            else emptyList()
        }
        watchCrashes()
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false); window.isNavigationBarContrastEnforced = false
        } else { window.statusBarColor = bg; window.navigationBarColor = bg }
        @Suppress("DEPRECATION")
        if (!dark) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        chat = b?.getString("chat")
        Lente.page = java.lang.ref.WeakReference(findViewById<View>(android.R.id.content))
        restoreMessages(this)
        Later.scheduleAll(this)
        if (b == null) read(intent)
        show()
        BarraTexto.watch(window.decorView)
        // Primero las tarjetas de permisos; al terminar, lo de SMS
        if (prefs(this).getBoolean("intro_done", false)) setup()
        else intro = Intro(this) { intro = null; setup() }.also { it.start() }
    }
    private fun setup() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleHeld(RoleManager.ROLE_SMS))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), 1)
        else ask()
    }
    override fun onActivityResult(r: Int, c: Int, d: Intent?) {
        if (r in 50..52) { if (c == RESULT_OK) received(r, d); return }
        if (r == 61) { if (c == RESULT_OK && d != null) packsPicked(d); return }
        if (r == 60) {
            val to = prefs(this).getString("wallFor", null) ?: return
            val uri = d?.data
            if (c != RESULT_OK || uri == null) return
            if (!Fondos.savePhoto(this, key(to), uri))
                Toast.makeText(this, "No se pudo usar la foto".tr, Toast.LENGTH_SHORT).show()
            else { showBehind(); profile(to, 1, 0) }
            return
        }
        if (r != 3) { ask(); return }
        val said = d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        field?.let { it.append(if (it.text.isEmpty()) said else " $said") }
    }
    // Guarda el error si la app se cierra y lo muestra al volver a abrir
    private fun watchCrashes() {
        val file = java.io.File(filesDir, "error.txt")
        if (!crashWatched) {
            crashWatched = true
            val system = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try { file.writeText("Android ${Build.VERSION.SDK_INT}\n${error.stackTraceToString().take(6000)}") } catch (_: Exception) {}
                system?.uncaughtException(thread, error)
            }
        }
        if (file.exists()) window.decorView.postDelayed({
            if (isFinishing || !file.exists()) return@postDelayed
            val report = file.readText()
            file.delete()
            val text = label(report.take(1500), 12f, dim)
            iosAlert(this, dark, "La app se cerró".tr, ScrollView(this).apply {
                addView(text); layoutParams = LinearLayout.LayoutParams(-1, dp(220))
            }, listOf(Choice("Copiar error".tr, blue) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("error", report))
            }, Choice("Cerrar".tr)))
        }, 600)
    }

    private fun ask() = requestPermissions(arrayOf("android.permission.READ_SMS", "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS", "android.permission.READ_CONTACTS", "android.permission.POST_NOTIFICATIONS"), 2)
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        if (r == Intro.REQUEST) { intro?.answered(); return }
        if (r == 44) { if (g.any { it == 0 }) openVoice?.invoke(); return }
        if (r == 43) { if (g.any { it == 0 }) openGallery?.invoke(); return }
        if (r == 42) { if (g.any { it == 0 }) takePhoto(); return }
        if (r == 41) { if (g.any { it == 0 }) shareLocation(); return }
        people.clear(); pictures.clear(); watch(); refreshMessages(this) { fill() }; fill() }
    private fun watch() {
        contentResolver.unregisterContentObserver(observer)
        listOf("content://mms-sms/", "content://sms/").forEach {
            try { contentResolver.registerContentObserver(Uri.parse(it), true, observer) } catch (_: Exception) {}
        }
    }
    override fun onResume() { super.onResume(); Red.visible = true; Red.changed = { fill() }; Red.listen(this); watch(); refreshMessages(this) { fill() }; fill() }
    override fun onPause() { super.onPause(); Red.visible = false; Red.changed = null; pauseVoice?.invoke(); VoicePlayer.stop(); contentResolver.unregisterContentObserver(observer) }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putString("chat", chat) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); read(i); show() }
    private fun read(i: Intent) {
        i.data?.schemeSpecificPart?.substringBefore('?')?.takeIf { it.isNotBlank() }?.let { chat = it }
        linked = null
        draft = i.getStringExtra("sms_body") ?: i.getStringExtra(Intent.EXTRA_TEXT) ?: ""
    }
    @Deprecated("") override fun onBackPressed() {
        closeEdit?.let { it(); return }
        if (sheet != null) dismiss?.invoke() ?: closeProfile() else if (closePanel?.invoke() == true) Unit else if (focus != null) closeThread() else if (picked != null) { picked = null; show() } else if (chat != null) { chat = null; show() } else if (searching) closeSearch() else if (folder != 0) { folder = 0; show() } else super.onBackPressed()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(30).toFloat() }
    private fun label(t: String, size: Float, color: Int = fg) = TextView(this).apply { text = t; textSize = size; setTextColor(color) }
    private fun bold(t: String, size: Float) = label(t, size).apply { typeface = Typeface.DEFAULT_BOLD }
    private fun button(kind: String, color: Int, back: Int, action: () -> Unit) =
        Icon(this, kind, color).apply { background = LiquidGlass(resources.displayMetrics.density, dark, 30, back); springy(this); setOnClickListener { action() } }

    private fun who(a: String) = people.getOrPut(a) {
        try {
            contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(a)),
                arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_URI), null, null, null)
                ?.use { if (it.moveToFirst()) Who(it.getString(0) ?: a, it.getString(1)) else null } ?: Who(a, null)
        } catch (e: Exception) { Who(a, null) }
    }

    private val pictures = HashMap<String, android.graphics.Bitmap>()
    private fun picture(uri: String): android.graphics.Bitmap? = pictures[uri] ?: try {
        val source = android.graphics.ImageDecoder.createSource(contentResolver, Uri.parse(uri))
        android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width; val h = info.size.height
            val scale = minOf(1f, 480f / minOf(w, h))
            decoder.setTargetSize((w * scale).toInt(), (h * scale).toInt())
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }.let { circle(it) }.also { pictures[uri] = it }
    } catch (e: Exception) { null }

    private fun circle(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setTranslate(-(src.width - side) / 2f, -(src.height - side) / 2f) })
            }
        }
        Canvas(out).drawCircle(side / 2f, side / 2f, side / 2f, paint)
        return out
    }

    private fun avatar(a: String, size: Int): View {
        val w = who(a)
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(142, 146, 160)) }
        val bitmap = w.photo?.let { picture(it) }
        if (bitmap != null) return ImageView(this).apply {
            setImageBitmap(bitmap); scaleType = ImageView.ScaleType.CENTER_CROP
            background = circle; clipToOutline = true
        }
        val initials = w.name.split(" ").filter { it.firstOrNull()?.isLetter() == true }.take(2)
            .joinToString("") { it.take(1).uppercase() }
        return label(initials.ifEmpty { "👤" }, size / 2.6f, Color.WHITE).apply {
            gravity = Gravity.CENTER; background = circle; typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun service(a: String) = if (who(a).name != a) "iMessage" else "Número Desconocido".tr

    private fun format(d: Long, p: String) = SimpleDateFormat(p, es).format(Date(d))
    private fun stamp(d: Long): CharSequence {
        val now = System.currentTimeMillis()
        val date = when {
            DateUtils.isToday(d) -> "Hoy".tr
            DateUtils.isToday(d + DateUtils.DAY_IN_MILLIS) -> "Ayer".tr
            now - d < 6 * DateUtils.DAY_IN_MILLIS -> format(d, "EEEE").replaceFirstChar { it.uppercase() }
            format(d, "yyyy") == format(now, "yyyy") -> format(d, "EEE, d MMM").replaceFirstChar { it.uppercase() }
            else -> format(d, "d MMM yyyy")
        }
        return SpannableStringBuilder("$date ${tx("a las", "at")} ${format(d, "h:mm a")}").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, date.length, 0)
        }
    }

    private fun day(d: Long): String {
        val now = System.currentTimeMillis()
        return when {
            DateUtils.isToday(d) -> "hoy"
            DateUtils.isToday(d + DateUtils.DAY_IN_MILLIS) -> "ayer"
            now - d < 6 * DateUtils.DAY_IN_MILLIS -> format(d, "EEEE")
            else -> format(d, "dd/MM/yyyy")
        }
    }

    // Los botones se encogen un poco al tocarlos
    private fun sp(value: Int) = (value * resources.displayMetrics.scaledDensity).toInt()

    private fun springy(v: View) {
        // Que los contenedores no lo recorten cuando crece
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                var up = view.parent
                var level = 0
                while (up is ViewGroup && level++ < 4) { up.clipChildren = false; up = up.parent }
            }
            override fun onViewDetachedFromWindow(view: View) {}
        })
        // Los botones pequeños crecen más que las barras anchas
        v.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left == oldRight - oldLeft) return@addOnLayoutChangeListener
            val grow = if (right - left > dp(150)) 1.04f else 1.2f
            fun to(size: Float, time: Long) = android.animation.ObjectAnimator.ofPropertyValuesHolder(v,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, size),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, size)).apply {
                    duration = time; interpolator = android.view.animation.OvershootInterpolator(2f)
                }
            v.stateListAnimator = android.animation.StateListAnimator().apply {
                addState(intArrayOf(android.R.attr.state_pressed), to(grow, 160))
                addState(intArrayOf(), to(1f, 320))
            }
        }
    }

    // Aparece creciendo con un pequeño rebote
    private fun pop(v: View) {
        v.scaleX = 0.6f; v.scaleY = 0.6f; v.alpha = 0f
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240)
            .setInterpolator(android.view.animation.OvershootInterpolator()).start()
    }

    // Los paneles suben desde abajo
    private fun slideUp(v: View) {
        v.translationY = dp(90).toFloat(); v.alpha = 0f
        v.animate().translationY(0f).alpha(1f).setDuration(240)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    // Deslizar la cabecera del chat hacia la derecha vuelve atrás
    private var swipeX = 0f
    private var swipeY = 0f
    private var swipeAt = 0L
    private var swipeReady = false
    private var swiping = false

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val root = findViewById<FrameLayout>(android.R.id.content)
        val page = pageView
        val behind = homePage
        if (e.actionMasked == MotionEvent.ACTION_DOWN) BarraTexto.touched(e.rawX, e.rawY)
        if (swallow) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false
            return true
        }
        // Mientras se arrastra un sticker, un segundo dedo lo agranda o lo encoge
        val held = activeDrag
        if (held != null && e.pointerCount > 1 && e.actionMasked != MotionEvent.ACTION_CANCEL) {
            val x = e.rawX
            val y = e.rawY
            val span = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> { pinchSpan = span; pinchScale = held.scale }
                MotionEvent.ACTION_MOVE -> {
                    if (pinchSpan > 0f) held.resize(pinchScale * span / pinchSpan)
                    held.move(x, y)
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    pinchSpan = 0f
                    // Si se levanta primero el dedo que arrastra, el sticker queda puesto
                    if (e.actionIndex == 0) {
                        held.end(x, y, false)
                        val stop = MotionEvent.obtain(e)
                        stop.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(stop); stop.recycle()
                        swallow = true
                    }
                }
            }
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val top = if (Build.VERSION.SDK_INT >= 30)
                    window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.top ?: 0 else dp(24)
                swipeX = e.rawX; swipeY = e.rawY; swipeAt = e.eventTime; swiping = false
                swipeReady = chat != null && sheet == null && picked == null && e.rawY < top + dp(110)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - swipeX
                if (!swiping && swipeReady && dx > dp(24) && dx > 2 * Math.abs(e.rawY - swipeY)) {
                    swiping = true
                    // El botón bajo el dedo ya no cuenta como tocado
                    val stop = MotionEvent.obtain(e)
                    stop.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(stop); stop.recycle()
                    if (focus == null && behind != null && behind.parent == null) root.addView(behind, 0)
                }
                if (swiping && page != null) {
                    page.translationX = maxOf(0f, dx)
                    if (behind?.parent === root) behind?.translationX = -(page.width - maxOf(0f, dx)) * 0.25f
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (swiping && page != null) {
                swiping = false
                val dx = e.rawX - swipeX
                val fast = dx / maxOf(1L, e.eventTime - swipeAt) > 0.9f
                val preview = behind?.takeIf { it.parent === root }
                if (e.actionMasked == MotionEvent.ACTION_UP && (dx > page.width / 3 || fast)) {
                    preview?.animate()?.translationX(0f)?.setDuration(200)?.setInterpolator(soft3)?.start()
                    page.animate().translationX(page.width.toFloat()).setDuration(200).setInterpolator(soft3).withEndAction {
                        closePanel?.invoke()
                        // Si el destino ya está a la vista, se cambia sin repetir la animación
                        instant = preview != null
                        onBackPressed()
                        instant = false
                        page.translationX = 0f
                    }.start()
                } else {
                    page.animate().translationX(0f).setDuration(220).setInterpolator(soft3).start()
                    preview?.animate()?.translationX(-page.width * 0.25f)?.setDuration(220)
                        ?.withEndAction { root.removeView(preview); preview?.translationX = 0f }?.start()
                }
                return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    private var shownChat: String? = null
    private var pageView: View? = null
    private var homePage: View? = null  // se ve detrás al volver deslizando
    private var instant = false

    private val soft3 = android.view.animation.DecelerateInterpolator(1.6f)

    // La página anterior sigue visible mientras entra la nueva: nada aparece de golpe
    private fun transition(old: View?, to: String?) {
        val root = findViewById<FrameLayout>(android.R.id.content)
        val page = root.getChildAt(0) ?: return
        pageView = page
        if (shownChat == null && to != null) homePage = old
        if (old == null || old === page || instant) { instant = false; return }
        (old.parent as? ViewGroup)?.removeView(old)
        old.animate().cancel()
        val width = resources.displayMetrics.widthPixels.toFloat()
        fun done() { old.animate().setListener(null); root.removeView(old); old.translationX = 0f; old.alpha = 1f }
        if (to != null && shownChat != to) {
            root.addView(old, 0)
            page.translationX = width
            page.animate().translationX(0f).setDuration(300).setInterpolator(soft3).start()
            old.animate().translationX(-width * 0.25f).setDuration(300).setInterpolator(soft3).withEndAction { done() }.start()
        } else if (to == null && shownChat != null) {
            root.addView(old)
            page.translationX = -width * 0.25f
            page.animate().translationX(0f).setDuration(280).setInterpolator(soft3).start()
            old.animate().translationX(width).setDuration(280).setInterpolator(soft3).withEndAction { done() }.start()
        } else {
            root.addView(old)
            old.animate().alpha(0f).setDuration(220).withEndAction { done() }.start()
        }
    }

    // ---- Posición del chat: distancia hasta el final, para no moverse al redibujar ----
    private var restore: Int? = null
    private var backGap = 0
    private var pending = 0
    private var holder: ViewTreeObserver.OnPreDrawListener? = null
    private var frozen = false // el chat no sigue al teclado mientras está el menú

    private fun gapNow(): Int {
        val view = scroll ?: return 0
        val content = view.getChildAt(0) ?: return 0
        return if (view.height == 0) pending else maxOf(0, content.height - view.height - view.scrollY)
    }

    // Mantiene la posición aunque cambien el teclado, la barra o las fotos que van cargando
    private fun hold(gap: Int) {
        val view = scroll ?: return
        var keep = gap
        var size = -1 to -1
        val until = SystemClock.uptimeMillis() + 1500
        pending = gap
        holder = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (holder !== this || view !== scroll || SystemClock.uptimeMillis() > until) {
                    window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                    if (holder === this) holder = null
                    return true
                }
                val height = view.getChildAt(0).height
                if (size != height to view.height) {
                    size = height to view.height
                    view.scrollTo(0, maxOf(0, height - view.height - keep))
                } else keep = maxOf(0, height - view.height - view.scrollY)
                return true
            }
        }
        window.decorView.viewTreeObserver.addOnPreDrawListener(holder!!)
        view.invalidate()
    }

    private fun show() {
        val old = pageView
        if (chat == null || chat != shownChat) restore = null
        else if (restore == null) restore = gapNow()
        if (chat != null) fillCount = 0
        holder = null; frozen = false
        closeProfile()
        scheduler = null; openPanel = null; closePanel = null; openDrawing = null; openGifs = null; openPlace = null; openTouch = null; attachSketch = null; openPoll = null; openCheck = null; openChoice = null; openGallery = null; openVoice = null; pauseVoice = null
        VoicePlayer.stop()
        seenThread = null; riseStart = 0L; dotsAfter = 0L; dotsFor = null
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8)); clipChildren = false }
        scroll = TimeScroll(this, onWall()).apply {
            addView(list); isVerticalScrollBarEnabled = false
            indicator = chat != null // barrita de desplazamiento solo dentro de los chats
            times = { rowTimes.entries.map { it.key to it.value } }
        }
        val to = chat
        if (focus != null && to != focusChat) { focus = null; focusShot = null; replying = null }
        if (to == null) homeScreen() else chatScreen(to)
        transition(old, to)
        shownChat = to
    }

    private fun homeScreen() {
        glasses.clear()
        val content = list!!
        content.setBackgroundColor(bg)
        val screen = FrameLayout(this).apply { setBackgroundColor(bg) }
        screen.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll!!.clipToPadding = false
        fun glass(fade: Int = 0) = Glass(this, content, dark, fade).also { glasses.add(it); springy(it) }
        val topFade = glass(2)
        val bottomFade = glass(-1)
        screen.addView(topFade, FrameLayout.LayoutParams(-1, dp(90), Gravity.TOP))
        screen.addView(bottomFade, FrameLayout.LayoutParams(-1, dp(80), Gravity.BOTTOM))

        val head = FrameLayout(this).apply { clipToPadding = false }
        stage = screen
        val pins = folder == 0 && marked(this, "pins").isNotEmpty()
        if (!pins) editing = false
        val compact = pins || folder != 0
        val small = bold(folderName(), 17f).apply { gravity = Gravity.CENTER; alpha = if (compact) 1f else 0f }
        head.addView(small, FrameLayout.LayoutParams(-1, dp(44)))
        if (pins) {
            val toggleEdit = { editing = !editing; show() }
            if (editing) head.addView(button("check", Color.WHITE, blue, toggleEdit),
                FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START).apply { leftMargin = dp(16) })
            else {
                val edit = glass().apply { setOnClickListener { toggleEdit() } }
                edit.addView(label("Editar".tr, 16f).apply { gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0) },
                    FrameLayout.LayoutParams(-2, -1))
                head.addView(edit, FrameLayout.LayoutParams(-2, dp(44), Gravity.START).apply { leftMargin = dp(16) })
            }
        }
        val filter = glass()
        filter.setOnClickListener { filterMenu(filter) }
        if (onlyUnread) filter.addView(View(this).apply { background = round(blue) }, FrameLayout.LayoutParams(dp(44), dp(44)))
        filter.addView(Icon(this, "filter", if (onlyUnread) Color.WHITE else fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        if (!editing) head.addView(filter, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END).apply { rightMargin = dp(16) })
        filterBadge = null
        if (!editing && folder == 0) {
            head.clipChildren = false
            filterBadge = bold("", 12f).apply {
                setTextColor(if (dark) Color.rgb(99, 99, 102) else Color.WHITE)
                background = round(if (dark) Color.rgb(246, 244, 238) else Color.rgb(72, 72, 74))
                gravity = Gravity.CENTER; includeFontPadding = false; elevation = dp(10).toFloat()
                minWidth = dp(20); setPadding(dp(5), 0, dp(5), 0); visibility = View.GONE
            }
            head.addView(filterBadge, FrameLayout.LayoutParams(-2, dp(20), Gravity.END).apply {
                rightMargin = dp(12); topMargin = -dp(4)
            })
        }
        screen.addView(head, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipToPadding = false }
        val pill = glass()
        val search = EditText(this).apply {
            iosEdit(this)
            hint = "Buscar".tr; setText(query); textSize = 17f; setTextColor(fg); setHintTextColor(dim)
            isSingleLine = true; background = null; setPadding(dp(44), 0, dp(44), 0)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        val clear = Icon(this, "x", dim).apply { setOnClickListener { search.setText("") } }
        clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s.toString(); section = ""
                clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                fill(); scroll?.scrollTo(0, 0)
            }
        })
        pill.addView(search, FrameLayout.LayoutParams(-1, -1))
        pill.addView(Icon(this, "search", dim), FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER_VERTICAL).apply { leftMargin = dp(4) })
        pill.addView(clear, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(4) })
        bar.addView(pill, LinearLayout.LayoutParams(0, dp(44), 1f))
        val write = glass().apply { setOnClickListener { if (searching) closeSearch() else compose() } }
        fun mode() {
            head.visibility = if (searching) View.GONE else View.VISIBLE
            write.removeAllViews()
            write.addView(Icon(this, if (searching) "x" else "compose", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        }
        mode()
        bar.addView(write, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(10) })
        screen.isFocusableInTouchMode = true
        search.setOnFocusChangeListener { _, focus ->
            if (focus && !searching) {
                searching = true; mode(); small.alpha = 0f; fill(); scroll?.scrollTo(0, 0)
                content.setPadding(0, content.paddingTop - dp(48), 0, content.paddingBottom)
            }
        }
        screen.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        if (folder == 2) {
            bar.removeAllViews()
            val recover = glass().apply { setOnClickListener { binAction(this@MainActivity, dark, binChosen, true) { show() } } }
            recover.addView(label("Recuperar".tr, 16f).apply { gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0) },
                FrameLayout.LayoutParams(-2, -1))
            bar.addView(recover, LinearLayout.LayoutParams(-2, dp(44)))
            bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val trash = glass().apply { setOnClickListener { binAction(this@MainActivity, dark, binChosen, false) { show() } } }
            trash.addView(Icon(this, "trash", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
            bar.addView(trash, LinearLayout.LayoutParams(dp(44), dp(44)))
        }

        var top = 0
        var bottom = 0
        val rule = View(this).apply {
            setBackgroundColor(if (dark) Color.argb(40, 255, 255, 255) else Color.argb(30, 0, 0, 0)); alpha = 0f
        }
        screen.addView(rule, FrameLayout.LayoutParams(-1, maxOf(1, dp(1) / 2), Gravity.TOP))
        val morph = bold(folderName(), 34f).apply { includeFontPadding = false; pivotX = 0f; pivotY = 0f }
        screen.addView(morph, FrameLayout.LayoutParams(-2, -2))
        fun place() {
            morph.visibility = if (compact || searching) View.GONE else View.VISIBLE
            val y = scroll?.scrollY ?: 0
            val t = (y / dp(40).toFloat()).coerceIn(0f, 1f)
            rule.translationY = (top + dp(64)).toFloat()
            rule.alpha = if (searching) 0f else t
            topFade.alpha = rule.alpha
            val scale = 1f - 0.5f * t
            morph.scaleX = scale; morph.scaleY = scale
            val w = if (morph.width > 0) morph.width else morph.paint.measureText(morph.text.toString()).toInt()
            val h = if (morph.height > 0) morph.height else dp(40)
            val endX = (screen.width - w * 0.5f) / 2f
            val endY = top + dp(12) + (dp(44) - h * 0.5f) / 2f
            morph.translationX = dp(16) * (1 - t) + endX * t
            val startY = (top + dp(60)).toFloat()
            morph.translationY = startY + (endY - startY) * t
        }
        morph.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        scroll!!.setOnScrollChangeListener { _, _, y, _, _ ->
            small.alpha = if (!searching && compact) 1f else 0f
            place(); redraw()
        }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scroll?.post { place(); redraw() } }
        setContentView(screen)
        insets(screen) { t, b ->
            top = t; bottom = b
            head.setPadding(0, t + dp(12), 0, 0); bar.setPadding(dp(24), dp(8), dp(24), b + dp(10))
            topFade.layoutParams = topFade.layoutParams.apply { height = t + dp(64) }
            bottomFade.layoutParams = bottomFade.layoutParams.apply { height = b + dp(64) }
            content.setPadding(0, top + dp(if (searching) 12 else 60), 0, bottom + dp(72))
            place()
        }
        fill()
    }

    // Ajusta antes de pintar y descarta ese cuadro: así nunca se ve el chat a medio acomodar
    private fun beforeDraw(v: View, run: () -> Unit) {
        v.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                v.viewTreeObserver.removeOnPreDrawListener(this)
                if (!v.isAttachedToWindow) return true
                run()
                return false
            }
        })
    }

    private fun insets(v: View, apply: (Int, Int) -> Unit) {
        v.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30 && !frozen) {
                val r = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                apply(r.top, r.bottom)
            }
            i
        }
        // La barra y los mensajes suben y bajan junto con el teclado
        if (Build.VERSION.SDK_INT >= 30 && v is ViewGroup) v.setWindowInsetsAnimationCallback(
            object : android.view.WindowInsetsAnimation.Callback(
                android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                var from = 0
                var to = 0
                fun now() = v.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())?.bottom ?: 0
                fun move(y: Float) {
                    if (frozen) return
                    for (k in 0 until v.childCount) {
                        val child = v.getChildAt(k)
                        val g = (child.layoutParams as? FrameLayout.LayoutParams)?.gravity ?: -1
                        if (child is ScrollView || (g != -1 && g and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM))
                            child.translationY = y
                    }
                }
                override fun onPrepare(animation: android.view.WindowInsetsAnimation) { from = now() }
                override fun onStart(animation: android.view.WindowInsetsAnimation,
                    bounds: android.view.WindowInsetsAnimation.Bounds): android.view.WindowInsetsAnimation.Bounds {
                    to = now(); move((to - from).toFloat())
                    return bounds
                }
                override fun onProgress(insets: WindowInsets,
                    running: MutableList<android.view.WindowInsetsAnimation>): WindowInsets {
                    val at = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()).bottom
                    move((to - at).toFloat())
                    return insets
                }
                override fun onEnd(animation: android.view.WindowInsetsAnimation) { move(0f) }
            })
        v.requestApplyInsets()
    }

    // Los cambios de tamaño y lo que entra o sale se animan
    private fun smooth(resize: Boolean) = LayoutTransition().apply {
        setAnimateParentHierarchy(false)
        if (resize) enableTransitionType(LayoutTransition.CHANGING)
        for (kind in intArrayOf(LayoutTransition.APPEARING, LayoutTransition.DISAPPEARING, LayoutTransition.CHANGING,
            LayoutTransition.CHANGE_APPEARING, LayoutTransition.CHANGE_DISAPPEARING)) setStartDelay(kind, 0)
        setDuration(220)
    }

    private fun vanish(v: View, then: () -> Unit) {
        v.animate().scaleX(0.4f).scaleY(0.4f).alpha(0f).setDuration(180).withEndAction { then() }.start()
    }

    private var fillKey = ""
    private var fillCount = 0

    // Altura del teclado (se aprende la primera vez que se abre)
    private fun keyboardHeight() = prefs(this).getInt("keyboard", dp(300))

    private fun redraw() = glasses.forEach { it.invalidate() }

    private fun chatScreen(to: String) {
        glasses.clear()
        val content = list!!
        content.setBackgroundColor(bg)
        val screen = FrameLayout(this).apply { setBackgroundColor(bg) }
        screen.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll!!.clipToPadding = false
        val colored = Fondos.has(this, key(to))
        val shot = if (focus != null) focusShot else null
        val metrics = resources.displayMetrics
        Frost.set(Fondos.drawable(this, key(to), dark),
            window.decorView.width.takeIf { it > 0 } ?: metrics.widthPixels,
            window.decorView.height.takeIf { it > 0 } ?: metrics.heightPixels)
        screen.viewTreeObserver.addOnPreDrawListener { Frost.follow(); true }
        fun glass(fade: Int = 0) = Glass(this, content, dark, fade).also {
            if (colored) it.backdrop = Fondos.drawable(this, key(to), dark)
            if (shot != null) it.backdrop = android.graphics.drawable.BitmapDrawable(resources, shot)
            glasses.add(it); springy(it)
        }
        val topFade = glass(1)
        val bottomFade = glass(-1)
        screen.addView(topFade, FrameLayout.LayoutParams(-1, dp(90), Gravity.TOP))
        screen.addView(bottomFade, FrameLayout.LayoutParams(-1, dp(80), Gravity.BOTTOM))
        val head = FrameLayout(this).apply { clipToPadding = false; clipChildren = false }
        stage = screen
        header(head, to) { glass() }
        screen.addView(head, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bar = LinearLayout(this).apply { gravity = Gravity.BOTTOM; clipToPadding = false }
        val plus = glass().apply { clear = true; setOnClickListener { attachments(anchor = (this as ViewGroup).getChildAt(0)) } }
        plus.addView(Icon(this, "plus", fg), FrameLayout.LayoutParams(dp(42), dp(42)))
        bar.addView(plus, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) })
        val pill = glass().apply { clear = true; clipToOutline = true }
        val faint = if (dark) Color.argb(150, 235, 235, 245) else dim
        val input = Entrada(this) { takeImage(it) }.apply {
            iosEdit(this)
            hint = service(to); setText(draft); textSize = 17f; setTextColor(fg); setHintTextColor(faint)
            background = null; minHeight = dp(42); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(9), dp(56), dp(9))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val wave = Icon(this, "wave", faint).apply {
            contentDescription = "Grabar audio".tr; setOnClickListener { openVoice?.invoke() }
        }
        var clearPreview: () -> Unit = {}
        var laterAt: Long? = null
        var laterId: Long? = null
        var closeLater: () -> Unit = {}
        var sentCheck: () -> Unit = {}
        val up = button("up", Color.WHITE, blue) {
            val t = joined(input.text.toString(), linked)
            val at = laterAt
            val files = if (pendingChat == to) queued.toList() else emptyList()
            val chosen = if (pickChat == to) picks.toList() else emptyList()
            val target = pollTarget
            val wait = checkWait?.takeIf { checkChat == to }
            if (wait != null) {
                if (at != null) Toast.makeText(this, "El Check In no se puede programar".tr, Toast.LENGTH_SHORT).show()
                else {
                    Paso.start("Check In: tocó enviar")
                    // La hora cuenta desde que se envía
                    CheckIn.start(this, to, CheckIn.Plan(System.currentTimeMillis() + wait, checkPlace))
                    CheckIn.remember(this, checkPlace, wait)
                    Paso.mark("1. mensaje enviado y aviso programado")
                    checkWait = null; checkPlace = null
                    // Si hay otros adjuntos, el texto se queda con ellos
                    if (files.isEmpty() && chosen.isEmpty() && pollChat != to) {
                        if (t.isNotBlank()) send(this, to, t)
                        clearPreview(); input.setText(""); draft = ""
                    }
                    attachSketch?.invoke()
                    sentCheck()
                    fill()
                    Paso.mark("2. chat redibujado")
                    window.decorView.postDelayed({ Paso.done() }, 4000)
                }
            } else if (pollChat == to && target != null) {
                val old = pollOptions.take(pollLocked)
                val added = pollOptions.drop(pollLocked).map { it.trim() }.filter { it.isNotEmpty() && it !in old }.distinct()
                if (added.isEmpty()) Toast.makeText(this, "Escribe la nueva opción".tr, Toast.LENGTH_SHORT).show()
                else {
                    Red.mark(this, target, "choice", Encuesta.addChoices(this, target.date, added))
                    val comment = input.text.toString().trim()
                    if (comment.isNotEmpty()) send(this, to, comment)
                    pollChat = null; pollTarget = null; pollLocked = 0; pollOptions.clear()
                    pollClosed?.invoke()
                    input.setText(""); draft = ""; fill()
                }
            } else if (pollChat == to) {
                val options = pollOptions.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (at != null) Toast.makeText(this, "La encuesta no se puede programar".tr, Toast.LENGTH_SHORT).show()
                else if (options.size < 2) Toast.makeText(this, "Escribe al menos dos opciones".tr, Toast.LENGTH_SHORT).show()
                else {
                    send(this, to, Encuesta.encode(input.text.toString().trim(), options))
                    pollChat = null; pollOptions.clear()
                    pollClosed?.invoke()
                    clearPreview(); input.setText(""); draft = ""; fill()
                }
            } else if (files.isNotEmpty() || chosen.isNotEmpty()) {
                if (at != null) Toast.makeText(this, "Los adjuntos no se pueden programar".tr, Toast.LENGTH_SHORT).show()
                else {
                    VoicePlayer.stop()
                    // El texto acompaña solo al primer adjunto
                    var note = if (chosen.isEmpty()) t else ""
                    if (chosen.isNotEmpty()) sendPicks(to, chosen, threadCaption(input.text.toString().trim()), linked)
                    files.forEach { item -> sendPending(to, item, note, ::threadCaption); note = "" }
                    queued.clear()
                    if (chosen.isNotEmpty()) { picks.clear(); closePanel?.invoke() }
                    attachSketch?.invoke()
                    clearPreview(); input.setText(""); draft = ""; fill()
                }
            } else if (t.isNotBlank()) {
                val quoted = replying?.takeIf { key(it.first) == key(to) }
                val out = if (focus != null) threadCaption(t) else if (quoted == null) t else "↪ “${quoted.second}”\n$t"
                if (effectsPanel?.parent != null) closePanel?.invoke()
                val coded = out + Efectos.pack(input.text)
                if (at == null) send(this, to, coded) else {
                    if (at <= System.currentTimeMillis()) {
                        Toast.makeText(this, "Elige una hora futura".tr, Toast.LENGTH_SHORT).show(); return@button
                    }
                    laterId?.let { Later.remove(this, it) }
                    Later.add(this, to, coded, at)
                }
                val wasReply = quoted != null
                if (wasReply && focus == null) replying = null
                clearPreview(); input.setText(""); draft = ""; closeLater(); if (wasReply && focus == null) { restore = 0; show() } else fill()
            }
        }
        fun toggle() {
            val empty = input.text.isBlank() && linked == null && (queued.isEmpty() || pendingChat != to) && (picks.isEmpty() || pickChat != to) && pollChat != to && (checkWait == null || checkChat != to)
            if (!empty && up.visibility != View.VISIBLE) pop(up)
            if (empty && wave.visibility != View.VISIBLE) pop(wave)
            wave.visibility = if (empty) View.VISIBLE else View.GONE
            up.visibility = if (empty) View.GONE else View.VISIBLE
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                draft = s.toString(); toggle()
                chat?.let { if (input.hasFocus()) Red.typing(this@MainActivity, it, draft.isNotBlank()) }
            }
        })
        toggle()
        field = input
        dropTarget(input); dropTarget(screen)
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutTransition = smooth(true) }
        // Cabecera punteada con la hora programada
        val chip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(dp(12), 0, dp(4), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat(); setColor(Color.argb(20, 10, 132, 255))
                setStroke(dp(1), if (wallOn()) fg else blue, dp(5).toFloat(), dp(4).toFloat())
            }
        }
        val tint = if (wallOn()) fg else blue // el azul se pierde sobre fondos de color
        val chipText = label("", 15f, tint)
        chip.addView(Icon(this, "clock_fill", tint), LinearLayout.LayoutParams(sp(24), sp(24)).apply { rightMargin = dp(4) })
        chip.addView(chipText, LinearLayout.LayoutParams(0, -2, 1f))
        val chipClose = Icon(this, "x", tint)
        chip.addView(chipClose, LinearLayout.LayoutParams(dp(34), dp(34)))
        stack.addView(chip, LinearLayout.LayoutParams(-1, dp(34)).apply { leftMargin = dp(8); rightMargin = dp(8); topMargin = dp(8) })
        replying?.takeIf { focus == null && key(it.first) == key(to) }?.let { quoted ->
            val answer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(4), 0) }
            answer.addView(Icon(this, "reply", blue), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
            answer.addView(label(shortText(quoted.second), 14f, dim).apply {
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            answer.addView(Icon(this, "x", dim).apply {
                setOnClickListener { replying = null; answer.visibility = View.GONE }
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
            stack.addView(answer, LinearLayout.LayoutParams(-1, dp(36)))
        }
        // Un solo carrusel: dibujo, fotos, videos y vista previa del enlace
        val linkSlot = FrameLayout(this).apply { visibility = View.GONE }
        clearPreview = composerPreview(stack, input, linked, linkSlot) { linked = it; toggle(); attachSketch?.invoke() }
        val line = FrameLayout(this)
        line.addView(input, FrameLayout.LayoutParams(-1, -2))
        line.addView(wave, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.BOTTOM))
        line.addView(up, FrameLayout.LayoutParams(dp(42), dp(32), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(5); bottomMargin = dp(5)
        })
        val pollSlot = FrameLayout(this)
        stack.addView(pollSlot)
        val checkSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stack.addView(checkSlot)
        stack.addView(line)
        val shots = LinearLayout(this)
        val cards = LinearLayout(this)
        cards.addView(shots)
        cards.addView(linkSlot, LinearLayout.LayoutParams(dp(220), dp(170)).apply { leftMargin = dp(4); rightMargin = dp(4) })
        val strip = HorizontalScrollView(this).apply {
            addView(cards); isHorizontalScrollBarEnabled = false
            background = round(Color.TRANSPARENT).apply { cornerRadius = dp(20).toFloat() }; clipToOutline = true
        }
        stack.addView(strip, 0, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(8); rightMargin = dp(8); topMargin = dp(8)
        })
        val hint = input.hint
        var gallery: GalleryPanel? = null
        var count = 0
        fun showSketch() {
            shots.removeAllViews()
            val chosen = if (pickChat == to) picks.toList() else emptyList()
            input.hint = if (pollChat == to) "Comentario".tr else if (chosen.isEmpty()) hint else "Añade un comentario o envía".tr
            checkSlot.removeAllViews()
            val wait = checkWait?.takeIf { checkChat == to }
            if (wait != null) {
                input.hint = ""
                val detail = CheckIn.short(checkPlace ?: "Temporizador".tr) + "\nSobre las " +
                    CheckIn.time(this, System.currentTimeMillis() + wait)
                checkSlot.addView(CheckIn.draft(this, dark, detail, {
                    CheckIn.screen(this, dark, who(to).name) { plan ->
                        checkWait = maxOf(60_000L, plan.at - System.currentTimeMillis())
                        checkPlace = plan.place; checkChat = to
                        animateDock = true; showSketch()
                    }
                }, { checkWait = null; checkPlace = null; showSketch() }), LinearLayout.LayoutParams(-1, -2))
                // Línea que separa la vista previa del texto
                checkSlot.addView(View(this).apply { setBackgroundColor(Color.argb(50, 142, 142, 147)) },
                    LinearLayout.LayoutParams(-1, dp(1)))
            }
            val files = if (pendingChat == to) queued.toList() else emptyList()
            files.forEach { item ->
                val image = item.image
                if (image == null) {
                    shots.addView(clipCell(item.data!!, item.type) { queued.remove(item); showSketch() },
                        LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4); rightMargin = dp(4) })
                    return@forEach
                }
                val flat = !item.photo && image.width == 320 // stickers y emojis van sin fondo
                val tall = dp(if (flat) 120 else 170)
                val cell = FrameLayout(this)
                cell.addView(ImageView(this).apply {
                    setImageBitmap(image); adjustViewBounds = true; maxWidth = dp(220)
                    if (!flat) { background = round(Color.BLACK).apply { cornerRadius = dp(20).toFloat() }; clipToOutline = true }
                }, FrameLayout.LayoutParams(-2, tall))
                cell.addView(Icon(this, "x", Color.WHITE).apply {
                    background = android.graphics.drawable.InsetDrawable(round(Color.argb(130, 0, 0, 0)), dp(7))
                    setOnClickListener { vanish(cell) { queued.remove(item); showSketch() } }
                }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
                shots.addView(cell, LinearLayout.LayoutParams(-2, tall).apply { leftMargin = dp(4); rightMargin = dp(4) })
            }
            chosen.forEach { item ->
                val cell = FrameLayout(this)
                cell.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = round(Color.DKGRAY).apply { cornerRadius = dp(20).toFloat() }; clipToOutline = true
                    thumbnail(this, item)
                }, FrameLayout.LayoutParams(-1, -1))
                cell.addView(Icon(this, "x", Color.WHITE).apply {
                    background = android.graphics.drawable.InsetDrawable(round(Color.argb(130, 0, 0, 0)), dp(7))
                    setOnClickListener { vanish(cell) { picks.remove(item); gallery?.refresh(); showSketch() } }
                }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END))
                shots.addView(cell, LinearLayout.LayoutParams(dp(150), dp(170)).apply { leftMargin = dp(4); rightMargin = dp(4) })
            }
            // Solo el enlace ocupa todo el ancho; acompañado es una tarjeta del carrusel
            val alone = chosen.isEmpty() && files.isEmpty()
            linkSlot.layoutParams = linkSlot.layoutParams.apply {
                width = if (alone) resources.displayMetrics.widthPixels - dp(104) else dp(220)
            }
            strip.visibility = if (alone && linked == null) View.GONE else View.VISIBLE
            val total = shots.childCount + if (linked != null) 1 else 0
            if (total > count) {
                animateDock = true
                slideUp(if (shots.childCount > 0) shots.getChildAt(shots.childCount - 1) else linkSlot)
                strip.post { strip.smoothScrollTo(cards.width, 0) }
            }
            count = total
            val wasHidden = up.visibility != View.VISIBLE
            val empty = input.text.isBlank() && linked == null && files.isEmpty() && chosen.isEmpty() && pollChat != to && wait == null
            wave.visibility = if (empty) View.VISIBLE else View.GONE
            up.visibility = if (empty) View.GONE else View.VISIBLE
            if (wasHidden && !empty) pop(up)
        }
        attachSketch = { showSketch() }
        fun showPoll() {
            pollSlot.removeAllViews()
            if (pollChat == to) pollSlot.addView(Encuesta.form(this, dark, pollOptions, pollLocked) {
                pollChat = null; pollTarget = null; pollLocked = 0; pollOptions.clear()
                input.requestFocus(); showPoll(); showSketch()
            })
        }
        openPoll = {
            closePanel?.invoke()
            if (pollChat != to || pollTarget != null) pollOptions.clear()
            pollTarget = null; pollLocked = 0
            pollChat = to; animateDock = true
            showPoll(); showSketch()
        }
        openChoice = { message, current ->
            if (current.size >= 12) Toast.makeText(this, "Máximo 12 opciones".tr, Toast.LENGTH_SHORT).show()
            else {
                closePanel?.invoke()
                pollOptions.clear(); pollOptions.addAll(current); pollOptions.add("")
                pollTarget = message; pollLocked = current.size
                pollChat = to; animateDock = true
                showPoll(); showSketch()
            }
        }
        pollClosed = { input.requestFocus(); animateDock = true; showPoll(); showSketch() }
        showPoll()
        showSketch()
        pill.addView(stack, FrameLayout.LayoutParams(-1, -2))
        bar.addView(pill, LinearLayout.LayoutParams(0, -2, 1f))
        val marks = picked
        if (marks != null) {
            bar.removeAllViews()
            fun tool(kind: String, run: (View) -> Unit) = glass().apply {
                setOnClickListener { if (marks.isNotEmpty()) run(this) }
                addView(Icon(this@MainActivity, kind, fg), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            }
            val thread = android.provider.Telephony.Threads.getOrCreateThreadId(this, to).toString()
            bar.addView(tool("trash") {
                confirmDelete(if (marks.size == 1) "Eliminar mensaje".tr else "Eliminar ${marks.size} mensajes", it) {
                    marks.forEach { softDelete(this, thread, it) }
                    picked = null; show()
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            bar.addView(tool("share") {
                val text = load("thread_id=?", arrayOf(thread)).asReversed().filter { it.date in marks }.joinToString("\n") { it.body }
                open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir".tr))
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val dock = LinearLayout(this).also { dockView = it }.apply {
            layoutTransition = smooth(false); orientation = LinearLayout.VERTICAL; clipToPadding = false }
        dock.addView(bar, LinearLayout.LayoutParams(-1, -2))

        // Ruedas de fecha y hora
        val panel = Glass(this, content, dark, 0, 32).also {
            it.strength = BLUR_PANEL
            if (colored) it.backdrop = Fondos.drawable(this, key(to), dark)
            glasses.add(it); it.visibility = View.GONE
        }
        panel.addView(View(this).apply {
            background = round(if (dark) Color.argb(40, 255, 255, 255) else Color.argb(18, 0, 0, 0))
        }, FrameLayout.LayoutParams(-1, dp(36), Gravity.CENTER_VERTICAL).apply { leftMargin = dp(10); rightMargin = dp(10) })
        val dayWheel = Wheel(this, (0..365).map { dayName(addDays(it)) }, false, fg, dim, Paint.Align.RIGHT)
        val hourWheel = Wheel(this, (1..12).map { "$it" }, true, fg, dim, Paint.Align.CENTER)
        val minuteWheel = Wheel(this, (0..59).map { "%02d".format(it) }, true, fg, dim, Paint.Align.CENTER)
        val halfWheel = Wheel(this, listOf("am", "pm"), false, fg, dim, Paint.Align.CENTER)
        val wheels = LinearLayout(this).apply { setPadding(dp(18), 0, dp(12), 0) }
        listOf(dayWheel to 2.4f, hourWheel to 1f, minuteWheel to 1f, halfWheel to 1.1f).forEach { (w, weight) ->
            wheels.addView(w, LinearLayout.LayoutParams(0, -1, weight))
        }
        panel.addView(wheels, FrameLayout.LayoutParams(-1, -1))
        dock.addView(panel, LinearLayout.LayoutParams(-1, dp(260)).apply {
            leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(8)
        })
        val stickers = StickerPanel(this, dark, { emojiGroups() }, { value ->
            val from = minOf(input.selectionStart, input.selectionEnd).coerceAtLeast(0)
            val until = maxOf(input.selectionStart, input.selectionEnd).coerceAtLeast(0)
            val target = stickerTarget
            if (target != null) putSticker(target, value, null) else input.text.replace(from, until, value)
            remember(value)
        }, { value, circle ->
            val target = stickerTarget
            if (value.startsWith("/")) remember(value)
            if (target != null) putSticker(target, value, circle)
            else if (Packs.isPack(this, value)) addPending(chat,
                Pending(data = java.io.File(value).readBytes(), type = Packs.type(value), mio = true))
            else {
            val image = if (value.startsWith("/")) android.graphics.BitmapFactory.decodeFile(value)
                else emojiImage(value, circle).also { remember(value) }
            if (image != null) attachImage(image, false)
        } }, { pickImage(52) }, { closePanel?.invoke() })
        stickers.dragFactory = { value, circle -> Drag(sticker(value, circle), null, -1) }
        stickers.used = { remember(it) }
        stickers.importPacks = { importPacks() }
        Red.has(this, to) { stickers.mio = it }
        stickerPanel = stickers
        stickers.visibility = View.GONE
        val stickerGlass = Glass(this, content, dark, 0, 34).apply {
            strength = BLUR_PANEL
            addView(stickers, FrameLayout.LayoutParams(-1, minOf(dp(360), resources.displayMetrics.heightPixels / 2)))
            clipToOutline = true
        }
        if (colored) stickerGlass.backdrop = Fondos.drawable(this, key(to), dark)
        glasses.add(stickerGlass)
        // Sin panel no ocupa ni los márgenes
        val stickerBox = object : FrameLayout(this) {
            override fun onMeasure(width: Int, height: Int) {
                super.onMeasure(width, height)
                if (stickers.visibility == View.GONE) setMeasuredDimension(measuredWidth, 0)
            }
        }
        stickerBox.addView(stickerGlass, FrameLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(6); rightMargin = dp(6); bottomMargin = dp(6)
        })
        dock.addView(stickerBox, LinearLayout.LayoutParams(-1, -2))
        // Check In: tarjeta sobre la barra, con borrador o con el que está en curso
        var checkCard: View? = null
        fun checkShow(view: View?) {
            checkCard?.let { dock.removeView(it) }
            checkCard = view
            if (view != null) dock.addView(view, 0, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(8)
            })
        }
        fun checkActive() {
            val now = CheckIn.active(this, to) ?: return checkShow(null)
            val at = now[1].toLongOrNull() ?: 0L
            checkShow(CheckIn.card(this, dark, "Check In activo".tr,
                CheckIn.short(now[2].ifEmpty { "Temporizador".tr }) + "\nSobre las " + CheckIn.time(this, at),
                if (now[2].isEmpty()) "Estoy bien" else "Ya llegué", { CheckIn.finish(this, to, "✅ Check In: estoy bien."); checkShow(null); fill() },
                "Cancelar".tr, { CheckIn.finish(this, to, "Check In cancelado."); checkShow(null); fill() }))
        }
        sentCheck = { checkActive() }
        openCheck = {
            if (CheckIn.active(this, to) != null) checkActive()
            else {
                closePanel?.invoke(); panel.visibility = View.GONE
                val (place, wait) = CheckIn.last(this)
                checkPlace = place; checkWait = wait; checkChat = to
                animateDock = true; attachSketch?.invoke()
            }
        }
        dock.post { checkActive() }
        openPanel = { tab ->
            closePanel?.invoke()
            panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            stickers.select(tab); stickers.visibility = View.VISIBLE; slideUp(stickers)
        }
        var canvasPanel: View? = null
        closePanel = {
            val open = stickers.visibility == View.VISIBLE || canvasPanel != null
            if (open) (dock.parent as? ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it, android.transition.AutoTransition().setDuration(200)) }
            stickers.visibility = View.GONE
            stickerTarget = null
            canvasPanel?.let { dock.removeView(it) }; canvasPanel = null
            open
        }
        openEffects = { target ->
            closePanel?.invoke(); panel.visibility = View.GONE
            // Misma altura que el teclado, sin contar la barra de navegación
            val nav = if (Build.VERSION.SDK_INT >= 30)
                dock.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0 else 0
            val height = maxOf(dp(300), prefs(this).getInt("keyboard", 0) - nav - dp(6))
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            canvasPanel = Efectos.panel(this, target, dark) { closePanel?.invoke() }.also {
                effectsPanel = it
                // El fondo sigue por debajo de la barra de navegación, de borde a borde
                it.background = LiquidGlass(resources.displayMetrics.density, dark, 24, top = true)
                it.setPadding(dp(14), dp(6), dp(14), dp(14) + nav)
                slideUp(it)
                dock.addView(it, LinearLayout.LayoutParams(-1, height + dp(6) + nav).apply {
                    bottomMargin = -nav
                })
            }
        }
        openGifs = {
            closePanel?.invoke(); panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            val nav = if (Build.VERSION.SDK_INT >= 30)
                dock.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0 else 0
            canvasPanel = Gifs.panel(this, nav, { data ->
                attachClip(to, data, "image/gif")
            }, { closePanel?.invoke() }).also {
                slideUp(it)
                dock.addView(it, LinearLayout.LayoutParams(-1, resources.displayMetrics.heightPixels * 45 / 100 + nav).apply {
                    bottomMargin = -nav
                })
            }
        }
        openPlace = {
            closePanel?.invoke(); panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            val nav = if (Build.VERSION.SDK_INT >= 30)
                dock.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0 else 0
            canvasPanel = Lugar.panel(this, nav, { done -> locate(done) }, {
                closePanel?.invoke()
                send(this, to, Lugar.ASK)
                fill()
            }, { lat, lon, _ ->
                // Un punto elegido en el mapa se envía igual que la ubicación propia
                attachClip(to, Lugar.text(lat, lon).toByteArray(), "geo")
            }, { closePanel?.invoke() }).also {
                slideUp(it)
                dock.addView(it, LinearLayout.LayoutParams(-1, resources.displayMetrics.heightPixels * 45 / 100 + nav).apply {
                    bottomMargin = -nav
                })
            }
        }
        openDrawing = {
            closePanel?.invoke(); panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            drawingScreen(this, dark) { attachImage(it, true) }
        }
        openTouch = {
            closePanel?.invoke(); panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            var busy = false
            canvasPanel = TouchPanel(this, { closePanel?.invoke() }) { events ->
                if (!busy) {
                    busy = true
                    val panelNow = canvasPanel
                    panelNow?.animate()?.alpha(0.5f)?.setDuration(150)?.start()
                    Thread {
                        try {
                            val video = touchVideo(this, events)
                            runOnUiThread {
                                // Se adjunta sin cerrar el panel, listo para otro
                                busy = false; panelNow?.alpha = 1f
                                attachClip(to, video, "video/mp4")
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                busy = false; panelNow?.alpha = 1f
                                Toast.makeText(this, "No se pudo crear el Digital Touch".tr, Toast.LENGTH_LONG).show()
                            }
                        }
                    }.start()
                }
            }.also {
                slideUp(it)
                dock.addView(it, LinearLayout.LayoutParams(-1, dp(300)).apply {
                    leftMargin = dp(6); rightMargin = dp(6); bottomMargin = dp(6)
                })
            }
        }
        openGallery = {
            closePanel?.invoke(); panel.visibility = View.GONE
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            if (pickChat != to) picks.clear()
            pickChat = to
            val view = GalleryPanel(this, picks, {
                showSketch()
            }, { closePanel?.invoke() })
            gallery = view
            slideUp(view)
            dock.addView(view, LinearLayout.LayoutParams(-1, view.startHeight()).apply {
                leftMargin = dp(6); rightMargin = dp(6); bottomMargin = dp(6)
            })
            val before = closePanel
            closePanel = {
                closePanel = before
                gallery = null
                val shown = view.parent != null
                if (shown) (dock.parent as? ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it, android.transition.AutoTransition().setDuration(200)) }
                dock.removeView(view)
                before?.invoke() == true || shown
            }
        }
        // Grabación de audio: ocupa el lugar de la barra de texto
        fun showVoice(note: VoiceNote, start: Boolean) {
            closePanel?.invoke(); closeLater()
            lateinit var voice: VoiceBar
            voice = VoiceBar(this, note, dark, { glass() }, { file ->
                attachClip(to, file.readBytes(), "audio/amr")
            }, {
                voiceNote = null
                (dock.parent as? ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it, android.transition.AutoTransition().setDuration(200)) }
                dock.removeView(voice); bar.visibility = View.VISIBLE
            })
            bar.visibility = View.GONE
            pauseVoice = { voice.stop() }
            dock.addView(voice, 0, LinearLayout.LayoutParams(-1, -2))
            if (start) voice.record() else voice.showPaused()
        }
        openVoice = {
            if (checkSelfPermission("android.permission.RECORD_AUDIO") != 0)
                requestPermissions(arrayOf("android.permission.RECORD_AUDIO"), 44)
            else if (bar.visibility == View.VISIBLE) {
                val file = java.io.File(cacheDir, "voice.amr").apply { delete() }
                val note = VoiceNote(to, file)
                voiceNote = note
                showVoice(note, true)
            }
        }
        voiceNote?.takeIf { it.chat == to && it.ms > 0 && it.file.exists() && picked == null }?.let { showVoice(it, false) }
        screen.addView(dock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        fun setWheels(at: Long) {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
            val days = (0..365).firstOrNull { DateUtils.isToday(at - addDays(it) + System.currentTimeMillis()) } ?: 0
            dayWheel.select(days)
            hourWheel.select((c.get(java.util.Calendar.HOUR) + 11) % 12)
            minuteWheel.select(c.get(java.util.Calendar.MINUTE))
            halfWheel.select(c.get(java.util.Calendar.AM_PM))
        }
        fun showTime(at: Long) {
            laterAt = at
            val value = SpannableStringBuilder("${pretty(at)}  ›")
            value.setSpan(CapSpan(this@MainActivity, "chev", 1f), value.length - 1, value.length, 0)
            chipText.text = value
        }
        fun picked() {
            var at = java.util.Calendar.getInstance().apply {
                timeInMillis = addDays(dayWheel.index)
                set(java.util.Calendar.HOUR_OF_DAY, (hourWheel.index + 1) % 12 + 12 * halfWheel.index)
                set(java.util.Calendar.MINUTE, minuteWheel.index)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            // No se puede programar en el pasado
            if (at <= System.currentTimeMillis()) {
                at = (System.currentTimeMillis() / 60000 + 1) * 60000
                setWheels(at)
            }
            showTime(at)
        }
        listOf(dayWheel, hourWheel, minuteWheel, halfWheel).forEach { it.changed = { picked() } }
        fun openWheels() {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(input.windowToken, 0)
            val nav = if (Build.VERSION.SDK_INT >= 30)
                window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0 else 0
            panel.layoutParams = panel.layoutParams.apply { height = keyboardHeight() - nav - dp(8) }
            panel.visibility = View.VISIBLE
        }
        closeLater = { laterAt = null; laterId = null
            if (panel.visibility == View.VISIBLE) (dock.parent as? ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it, android.transition.AutoTransition().setDuration(200)) }
            chip.visibility = View.GONE; panel.visibility = View.GONE }
        chip.setOnClickListener { openWheels() }
        chipClose.setOnClickListener {
            if (laterId != null) { input.setText(""); draft = "" }
            closeLater()
        }
        input.setOnClickListener { panel.visibility = View.GONE; closePanel?.invoke() }
        scheduler = { item ->
            closePanel?.invoke()
            laterId = item?.id
            if (item != null) {
                input.setText(Efectos.clean(item.text)); Efectos.restore(input, item.text)
                input.setSelection(input.length())
            }
            val at = item?.at ?: java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.HOUR_OF_DAY, 1)
                set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            setWheels(at); showTime(at); chip.visibility = View.VISIBLE; openWheels()
        }

        var top = 0
        var typing = false
        fun pad() { content.setPadding(0, top + dp(116), 0, dock.height + dp(4)) }
        screen.viewTreeObserver.addOnPreDrawListener {
            if (!stretching && dock.height > 0 && dock.layoutTransition?.isRunning != true && content.paddingBottom != dock.height + dp(4)) pad()
            true
        }
        dock.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            // El cajón parte de donde estaba y se desliza a su nuevo alto, sin saltos
            val moved = if (animateDock && oldB > oldT) (b - t) - (oldB - oldT) else 0
            if (b - t != oldB - oldT) {
                animateDock = false
                if (moved != 0) {
                    dock.translationY = moved.toFloat()
                    dock.animate().translationY(0f).setDuration(280).setInterpolator(soft3).setUpdateListener { redraw() }.start()
                }
            }
            if (!stretching && b - t != oldB - oldT) beforeDraw(dock) {
                val keep = gapNow()
                pad()
                bottomFade.layoutParams = bottomFade.layoutParams.apply { height = dock.paddingBottom + dp(70) }
                if (jump == 0L && holder == null) hold(keep)
                // Los mensajes se mueven junto con el cajón
                val messages = list
                if (moved != 0 && messages != null) messages.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        messages.viewTreeObserver.removeOnPreDrawListener(this)
                        messages.translationY = moved.toFloat()
                        messages.animate().translationY(0f).setDuration(280).setInterpolator(soft3).start()
                        return true
                    }
                })
                scroll?.post { if (dock.findFocus() == null) input.requestFocus() }
            }
        }
        scroll!!.setOnScrollChangeListener { _, _, y, _, oldY ->
            redraw()
            // Al subir hasta arriba carga los anteriores
            if (y < oldY && y < dp(300)) loadOlder()
        }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scroll?.post { redraw() } }
        setContentView(screen)
        insets(screen) { t, b ->
            top = t; head.setPadding(0, t + dp(8), 0, 0); bar.setPadding(dp(24), dp(8), dp(24), dp(10)); dock.setPadding(0, 0, 0, b)
            val keyboard = b > dp(180)
            if (keyboard) prefs(this).edit().putInt("keyboard", b).apply()
            if (keyboard && !typing) { panel.visibility = View.GONE; closePanel?.invoke() }
            typing = keyboard
            input.maxHeight = maxOf(dp(88), resources.displayMetrics.heightPixels - t - b - dp(140))
            topFade.layoutParams = topFade.layoutParams.apply { height = t + dp(86) }
            pad()
        }
        if (colored) {
            screen.background = Fondos.drawable(this, key(to), dark); content.setBackgroundColor(Color.TRANSPARENT)
        }
        if (focus != null) {
            scroll!!.isFillViewport = true
            if (shot != null) {
                screen.background = android.graphics.drawable.BitmapDrawable(resources, shot)
                content.setBackgroundColor(Color.TRANSPARENT)
            }
        }
        fill()
    }

    private fun videoMenu(anchor: View, to: String) {
        val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", to, null))
        menu(anchor, listOf(
            Item("phone", "Llamada de audio".tr, null, section = true) { open(dial) },
            Item("video", "Videollamada".tr, null, section = true) {
                open(Intent(dial).putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", 3))
            },
            null,
            // La pantalla se comparte desde Meet: una app de SMS no puede transmitirla
            Item(null, "Compartir mi pantalla".tr, null, section = true) {
                open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.google.android.apps.tachyon"))
            },
            // Deja el pedido escrito para que tú lo envíes
            Item(null, "Solicitar que comparta\nsu pantalla".tr, null, section = true) {
                field?.let { if (it.text.isNullOrBlank()) it.setText("¿Puedes compartirme tu pantalla?".tr) }
            }), width = 290, inset = 14)
    }

    private fun header(frame: FrameLayout, to: String, glass: () -> Glass) {
        fun at(w: Int, gravity: Int, top: Int, side: Int = 0) = FrameLayout.LayoutParams(w, dp(44), gravity).apply {
            topMargin = dp(top); leftMargin = dp(side); rightMargin = dp(side)
        }
        val back = glass().apply { clear = true; setOnClickListener { onBackPressed() } }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; layoutTransition = LayoutTransition() }
        row.addView(Icon(this, "back", fg), LinearLayout.LayoutParams(dp(44), dp(44)))
        badge = bold("", 15f).apply {
            setTextColor(if (dark) Color.rgb(99, 99, 102) else Color.WHITE)
            background = round(if (dark) Color.rgb(246, 244, 238) else Color.rgb(72, 72, 74))
            gravity = Gravity.CENTER; includeFontPadding = false
            textSize = 13f; minWidth = dp(20); setPadding(dp(6), 0, dp(6), 0); visibility = View.GONE
        }
        row.addView(badge, LinearLayout.LayoutParams(-2, dp(20)))
        back.layoutTransition = LayoutTransition()
        back.addView(row, FrameLayout.LayoutParams(-2, -1))
        frame.addView(back, at(-2, Gravity.START or Gravity.TOP, 6, 16))

        val video = glass().apply { setOnClickListener {
            if (focus != null) closeThread() else if (picked != null) { picked = null; show() } else videoMenu(it, to)
        } }
        video.addView(Icon(this, if (picked != null || focus != null) "x" else "video", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        if (picked != null) back.visibility = View.GONE
        frame.addView(video, at(dp(44), Gravity.END or Gravity.TOP, 6, 16))

        val contact = { profile(to) }
        val pill = glass().apply { setOnClickListener { contact() } }
        val name = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
        name.addView(bold(chatTitle(to), 17f).apply {
            isSingleLine = true; maxWidth = dp(200); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        })
        name.addView(Icon(this, "chevron", onWall()), LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(-7) })
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        }
        column.addView(name, LinearLayout.LayoutParams(-2, -2))
        val place = label("", 12f, onWall(dim)).apply {
            isSingleLine = true; maxWidth = dp(220); ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false; setPadding(dp(14), 0, dp(14), dp(2)); visibility = View.GONE
        }
        column.addView(place, LinearLayout.LayoutParams(-2, -2))
        pill.addView(column, FrameLayout.LayoutParams(-2, -1))
        placeHeader = if (members(to).size > 1) null else to to { messages: List<Msg> ->
            Contacto.lastSpot(messages)?.let { spot ->
                Contacto.city(this, spot) { city ->
                    place.text = city; place.visibility = View.VISIBLE
                    pill.layoutParams?.let { it.height = dp(48); pill.layoutParams = it }
                }
            }
        }
        frame.addView(pill, FrameLayout.LayoutParams(-2, dp(33), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(61) })
        frame.addView(avatar(to, 60).apply {
            elevation = dp(8).toFloat(); setOnClickListener { contact() }
            setOnLongClickListener { contactMenu(it, to); true }
        },
            FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(6) })

    }

    private var sheet: View? = null
    private var dismiss: (() -> Unit)? = null
    private var lifted: View? = null
    private var popup: PopupWindow? = null
    private var composing = false
    private var linked: String? = null
    private var replying: Pair<String, String>? = null

    // Fila de un dato del contacto: tocar lo abre, mantener lo copia
    private fun fieldCard(card: LinearLayout, field: Contacto.Field) {
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(dp(18), dp(10), dp(12), dp(10))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label(field.label, 14f, dim))
        text.addView(label(field.value, 17f, if (field.kind == Contacto.Kind.BIRTHDAY) fg else blue))
        card.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val link = when (field.kind) {
            Contacto.Kind.PHONE -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", field.value, null))
            Contacto.Kind.EMAIL -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", field.value, null))
            Contacto.Kind.ADDRESS -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(field.value)))
            Contacto.Kind.BIRTHDAY -> null
        }
        if (link != null) card.setOnClickListener { open(link) }
        card.setOnLongClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(field.label, field.value))
            Toast.makeText(this, "Copiado".tr, Toast.LENGTH_SHORT).show()
            true
        }
        if (field.kind == Contacto.Kind.ADDRESS) {
            val map = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE
                background = round(Color.GRAY).apply { cornerRadius = dp(12).toFloat() }; clipToOutline = true
            }
            card.addView(map, LinearLayout.LayoutParams(dp(84), dp(84)).apply { leftMargin = dp(10) })
            Contacto.locate(this, field.value) { lat, lon ->
                if (!isDestroyed) Lugar.snapshot(this, lat, lon, true) { image ->
                    if (image != null) { map.setImageBitmap(image); map.visibility = View.VISIBLE }
                }
            }
        }
    }

    // Pone la ciudad bajo el nombre en la cabecera del chat
    private var placeHeader: Pair<String, (List<Msg>) -> Unit>? = null

    // Correo guardado en el contacto de ese número, si lo hay
    private fun mailOf(number: String): String? = try {
        val lookup = Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val id = contentResolver.query(lookup, arrayOf("contact_id"), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        id?.let { found ->
            contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf("data1"), "contact_id = ?", arrayOf(found), null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }
    } catch (e: Exception) { null }

    // Menú al mantener pulsada la foto del contacto
    private fun contactMenu(anchor: View, to: String) {
        anchor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        lateinit var window: PopupWindow
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(8)); isClickable = true
            background = LiquidGlass(resources.displayMetrics.density, dark, 30)
        }
        val actions = LinearLayout(this)
        fun action(icon: String, size: Float, name: String, enabled: Boolean, run: () -> Unit) {
            actions.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(10))
                alpha = if (enabled) 1f else 0.3f
                addView(Icon(this@MainActivity, icon, fg, size), LinearLayout.LayoutParams(dp(30), dp(30)))
                addView(label(name, 13f, fg).apply { gravity = Gravity.CENTER })
                if (enabled) setOnClickListener { window.dismiss(); run() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", to, null))
        val mail = mailOf(to)
        action("phone", 22.3f, "Llamar".tr, true) { open(dial) }
        action("video", 20.8f, "Video", true) { open(Intent(dial).putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", 3)) }
        action("mail", 21.6f, "Correo".tr, mail != null) { open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$mail"))) }
        card.addView(actions, LinearLayout.LayoutParams(-1, -2))
        card.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
        card.addView(label(to, 15f, dim).apply { setPadding(dp(4), dp(12), 0, dp(4)) })
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(10), 0, dp(10))
            addView(Icon(this@MainActivity, "copy", fg, 19.5f), LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(label("Copiar".tr, 18f, fg).apply { setPadding(dp(16), 0, 0, 0) })
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("número", to))
                window.dismiss()
            }
        })
        val shade = FrameLayout(this).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)); setOnClickListener { window.dismiss() } }
        val spot = IntArray(2); anchor.getLocationInWindow(spot)
        shade.addView(card, FrameLayout.LayoutParams(dp(270), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = spot[1] + anchor.height + dp(40)
        })
        window = PopupWindow(shade, -1, -1, true)
        window.isClippingEnabled = false
        window.animationStyle = R.style.Suave
        window.setOnDismissListener { if (popup === window) popup = null }
        popup = window
        window.showAtLocation(anchor.rootView, Gravity.NO_GRAVITY, 0, 0)
        slideUp(card)
    }

    private fun pickImage(code: Int) =
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), code)

    private fun importPacks() = startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/zip", "application/octet-stream"))
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 61)

    private fun packsPicked(data: Intent) {
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        Thread {
            val (saved, skipped) = Packs.import(this, uris)
            runOnUiThread {
                Toast.makeText(this, tx("$saved stickers importados, $skipped omitidos", "$saved stickers imported, $skipped skipped"),
                    Toast.LENGTH_LONG).show()
                // Se vuelve a armar la barra con las pestañas nuevas
                val panel = stickerPanel
                if (panel != null && panel.mio) { panel.mio = false; panel.mio = true }
            }
        }.start()
    }

    private fun takePhoto() {
        if (checkSelfPermission("android.permission.CAMERA") != 0) {
            requestPermissions(arrayOf("android.permission.CAMERA"), 42); return
        }
        java.io.File(cacheDir, "camera.jpg").writeBytes(ByteArray(0))
        try {
            startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, pduUri("camera.jpg"))
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION), 51)
        } catch (e: Exception) { Toast.makeText(this, "No hay app de cámara".tr, Toast.LENGTH_SHORT).show() }
    }

    // Imagen que llega del teclado, del portapapeles o arrastrada: queda en la barra
    private fun takeImage(uri: Uri) {
        val to = chat ?: return
        try {
            if (contentResolver.getType(uri) == "image/gif") {
                contentResolver.openInputStream(uri)!!.use { attachClip(to, it.readBytes(), "image/gif") }
                return
            }
            var sticker = false
            val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width; val h = info.size.height
                // Pequeñas o webp son stickers: van sin fondo
                sticker = info.mimeType == "image/webp" || maxOf(w, h) <= 768
                val k = minOf(1f, (if (sticker) 320f else 2560f) / maxOf(w, h))
                decoder.setTargetSize(maxOf(1, (w * k).toInt()), maxOf(1, (h * k).toInt()))
            }
            if (!sticker) return attachImage(image, true)
            val square = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
            val k = 320f / maxOf(image.width, image.height)
            val w = image.width * k; val h = image.height * k
            android.graphics.Canvas(square).drawBitmap(image, null,
                RectF((320 - w) / 2, (320 - h) / 2, (320 + w) / 2, (320 + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            attachImage(square, false)
        } catch (e: Exception) { Toast.makeText(this, "No se pudo abrir la imagen".tr, Toast.LENGTH_SHORT).show() }
    }

    private fun dropTarget(view: View) {
        view.setOnDragListener { _, e ->
            val image = e.clipDescription?.hasMimeType("image/*") == true
            when {
                e.action == android.view.DragEvent.ACTION_DRAG_STARTED -> image
                e.action != android.view.DragEvent.ACTION_DROP -> false
                else -> {
                    val uri = e.clipData?.getItemAt(0)?.uri
                    if (uri != null) {
                        val permission = requestDragAndDropPermissions(e)
                        takeImage(uri)
                        permission?.release()
                    }
                    uri != null
                }
            }
        }
    }

    private fun received(code: Int, data: Intent?) {
        val uri = if (code == 51) pduUri("camera.jpg") else data?.data ?: return
        val to = chat
        if (code != 52 && to != null && contentResolver.getType(uri) == "image/gif") {
            contentResolver.openInputStream(uri)?.use { attachClip(to, it.readBytes(), "image/gif") }
            return
        }
        val image = try {
            decode(ImageDecoder.createSource(contentResolver, uri), if (code == 52) 1280 else 2560)
        } catch (e: Exception) { Toast.makeText(this, "No se pudo abrir la imagen".tr, Toast.LENGTH_SHORT).show(); return }
        if (code == 52) {
            cutSticker(image)
            return
        }
        attachImage(image, true)
    }

    // Separa la figura del fondo en el propio teléfono (ML Kit)
    private fun cutSticker(image: Bitmap) {
        val photo = image.copy(Bitmap.Config.ARGB_8888, false)
        fun keep(cut: Bitmap) {
            val scale = minOf(1f, 320f / maxOf(cut.width, cut.height))
            val small = Bitmap.createScaledBitmap(cut, maxOf(1, (cut.width * scale).toInt()),
                maxOf(1, (cut.height * scale).toInt()), true)
            val folder = java.io.File(filesDir, "stickers").apply { mkdirs() }
            java.io.File(folder, "${System.currentTimeMillis()}.png").writeBytes(png(small))
            stickerPanel?.select(1)
        }
        fun fail() = Toast.makeText(this, "No se pudo recortar. La primera vez se descarga el recortador: ".tr +
            tx("conéctate a internet y prueba en un momento", "connect to the internet and try again shortly"), Toast.LENGTH_LONG).show()
        Toast.makeText(this, "Recortando…".tr, Toast.LENGTH_SHORT).show()
        val options = SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        SubjectSegmentation.getClient(options).process(InputImage.fromBitmap(photo, 0))
            .addOnSuccessListener { result ->
                val cut = result.foregroundBitmap
                if (cut == null) fail() else {
                    // Quita los márgenes transparentes
                    val pixels = IntArray(cut.width * cut.height)
                    cut.getPixels(pixels, 0, cut.width, 0, 0, cut.width, cut.height)
                    val box = android.graphics.Rect(cut.width, cut.height, -1, -1)
                    for (i in pixels.indices) if (pixels[i] ushr 24 > 20) {
                        val x = i % cut.width
                        val y = i / cut.width
                        box.left = minOf(box.left, x); box.right = maxOf(box.right, x)
                        box.top = minOf(box.top, y); box.bottom = maxOf(box.bottom, y)
                    }
                    if (box.right < 0) Toast.makeText(this, "No encontré una figura en la foto".tr, Toast.LENGTH_SHORT).show()
                    else keep(Bitmap.createBitmap(cut, box.left, box.top, box.right - box.left + 1, box.bottom - box.top + 1))
                }
            }
            .addOnFailureListener { fail() }
    }

    private fun photoBubble(m: Msg, words: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val mine = m.type != Sms.MESSAGE_TYPE_INBOX
        gravity = if (!mine) Gravity.START else Gravity.END
        val uri = m.image!!
        if (uri.endsWith("#audio")) {
            val holder = this
            val tail = (words.background as? Bubble)?.tail == true
            val audio = VoiceBubble(this@MainActivity, uri, mine, tail, if (mine) blue else soft, if (mine) Color.WHITE else fg)
            audio.background = skin(mine, tail)
            if (picked == null) {
                audio.setOnClickListener { VoicePlayer.toggle(this@MainActivity, uri); audio.invalidate() }
                audio.setOnLongClickListener { holder.performLongClick() }
            }
            addView(audio, LinearLayout.LayoutParams(minOf(dp(280), resources.displayMetrics.widthPixels * 3 / 4), dp(56)))
            if (plainBody(m.body) != AUDIO_TEXT) addView(words, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
            return@apply
        }
        val video = uri.endsWith("#video")
        val caption = plainBody(m.body) != PHOTO_TEXT && plainBody(m.body) != VIDEO_TEXT
        // La cola va en el último mensaje del grupo, salvo que debajo haya texto
        val tail = !caption && (words.background as? Bubble)?.tail == true
        val wide = resources.displayMetrics.widthPixels * 2 / 3
        val image = PhotoView(this@MainActivity, mine, tail, video, soft)
        val row = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(image, LinearLayout.LayoutParams(wide, dp(220)))
        if (!mine && picked == null && Build.VERSION.SDK_INT >= 29)
            row.addView(button("save", if (!wallOn()) blue else if (dark) Color.WHITE else Color.BLACK,
                glassTint(dark)) { saveMedia(uri) }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(8) })
        addView(row, LinearLayout.LayoutParams(-2, -2))
        if (picked == null) {
            image.setOnClickListener { view(uri) }
            image.setOnLongClickListener { actions(m); true }
        }
        showPicture(image, uri) { bitmap ->
            val atEnd = scroll?.let { s -> s.getChildAt(0).height - s.height - s.scrollY < dp(80) } ?: false
            // Los stickers (320 px) se muestran pequeños
            image.sticker = bitmap.width == 320 && !video
            val w = if (image.sticker) dp(140) else wide
            val h = (w.toFloat() * bitmap.height / bitmap.width).toInt().coerceIn(dp(100), dp(380))
            image.layoutParams = image.layoutParams.apply { width = w; height = h }
            if (atEnd && jump == 0L) scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
            // Un GIF no es un sticker, salvo que tenga medidas de pack
            val kept = !video && Packs.isSize(bitmap.width, bitmap.height)
            if (kept) {
                image.sticker = true
                image.layoutParams = image.layoutParams.apply { width = dp(140); height = dp(140) }
            }
            animateGif(image, uri) { gif ->
                if (kept) return@animateGif
                image.sticker = false
                val tall = (wide.toFloat() * gif.intrinsicHeight / maxOf(1, gif.intrinsicWidth)).toInt().coerceIn(dp(100), dp(380))
                image.layoutParams = image.layoutParams.apply { width = wide; height = tall }
            }
        }
        if (caption) addView(words, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
    }

    // Foto a pantalla completa; los videos se abren en el reproductor
    private fun view(uri: String) {
        val source = Uri.parse(uri.substringBefore('#'))
        try {
            if (uri.endsWith("#video")) {
                java.io.File(cacheDir, "video.3gp").outputStream().use { out -> contentResolver.openInputStream(source)!!.use { it.copyTo(out) } }
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(pduUri("video.3gp"), "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } else {
                val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                dialog.setContentView(ImageView(this).apply {
                    setImageBitmap(decode(ImageDecoder.createSource(contentResolver, source), 2560))
                    setOnClickListener { dialog.dismiss() }
                    animateGif(this, uri)
                })
                dialog.window?.setWindowAnimations(R.style.Suave)
                dialog.show()
                BarraTexto.watch(dialog.window?.decorView)
            }
        } catch (e: Exception) { Toast.makeText(this, "No se pudo abrir".tr, Toast.LENGTH_SHORT).show() }
    }

    private fun saveMedia(uri: String) {
        val video = uri.endsWith("#video")
        val source = Uri.parse(uri.substringBefore('#'))
        Thread {
            val ok = try {
                val type = contentResolver.getType(source)?.takeIf { it.startsWith("image/") || it.startsWith("video/") }
                    ?: if (video) "video/3gpp" else "image/jpeg"
                val values = ContentValues().apply {
                    put("_display_name", "mensaje_${System.currentTimeMillis()}"); put("mime_type", type)
                    put("relative_path", if (video) "Movies/Mensajes" else "Pictures/Mensajes")
                }
                val table = if (video) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val target = contentResolver.insert(table, values)!!
                contentResolver.openOutputStream(target)!!.use { out -> contentResolver.openInputStream(source)!!.use { it.copyTo(out) } }
                true
            } catch (e: Exception) { false }
            runOnUiThread { Toast.makeText(this, if (ok) "Guardado".tr else "No se pudo guardar".tr, Toast.LENGTH_SHORT).show() }
        }.start()
    }

    private fun remember(value: String) {
        val saved = prefs(this).getString("recent", null)?.split(" ") ?: emojiGroups()[0].second
        val recent = (listOf(value) + saved.filter { it.isNotEmpty() && it != value }).take(30)
        prefs(this).edit().putString("recent", recent.joinToString(" ")).apply()
    }

    private fun confirmDelete(title: String, hide: View? = null, delete: () -> Unit) {
        closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        var navBottom = 0
        if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.let {
            navBottom = it.bottom
        }
        // Tocar fuera de la tarjeta cancela
        val shade = FrameLayout(this).apply { setOnClickListener { closeProfile() } }
        val card = deleteCard(this, dark, title) { closeProfile(); delete() }
        shade.addView(card, FrameLayout.LayoutParams(dp(250), -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(10); bottomMargin = navBottom + dp(10)
        })
        hide?.let { v ->
            v.alpha = 0f
            shade.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(a: View) {}
                override fun onViewDetachedFromWindow(a: View) { v.alpha = 1f }
            })
        }
        root.addView(shade)
        sheet = shade
        shade.alpha = 0f; shade.animate().alpha(1f).setDuration(200).start()
        dismiss = { closeProfile() }
        card.pivotX = 0f; card.pivotY = dp(82).toFloat()
        card.alpha = 0f; card.scaleX = 0.6f; card.scaleY = 0.6f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
    }

    private fun retryCard(anchor: View, m: Msg) {
        closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        val shade = FrameLayout(this).apply { setOnClickListener { closeProfile() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true; elevation = dp(12).toFloat()
            setPadding(dp(14), dp(16), dp(14), dp(8))
            background = round(if (dark) Color.rgb(36, 36, 38) else Color.rgb(247, 247, 249))
        }
        card.addView(label("Este mensaje no se envió.".tr, 17f).apply { setPadding(dp(8), 0, dp(8), dp(6)) })
        fun choice(text: String, color: Int, run: () -> Unit) = card.addView(label(text, 17f, color).apply {
            gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            background = round(if (dark) Color.rgb(61, 61, 63) else Color.rgb(230, 230, 234))
            setOnClickListener { closeProfile(); run() }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        choice("Intentar de nuevo".tr, fg) { retry(m) }
        choice("Eliminar".tr, Color.rgb(255, 69, 58)) { softDelete(this, "${m.thread}", m.date); show() }
        val spot = IntArray(2); val base = IntArray(2)
        anchor.getLocationInWindow(spot); root.getLocationInWindow(base)
        val top = (spot[1] - base[1] - dp(180)).coerceAtLeast(dp(80))
        shade.addView(card, FrameLayout.LayoutParams(dp(260), -2, Gravity.TOP or Gravity.END).apply {
            topMargin = top; rightMargin = dp(12)
        })
        root.addView(shade)
        sheet = shade
        shade.alpha = 0f; shade.animate().alpha(1f).setDuration(200).start()
        dismiss = { closeProfile() }
        card.pivotX = dp(260).toFloat(); card.pivotY = dp(160).toFloat()
        card.alpha = 0f; card.scaleX = 0.6f; card.scaleY = 0.6f
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
    }

    // Primero crea el envío nuevo y después borra el fallido
    private fun retry(m: Msg) {
        try {
            val image = m.image
            if (image == null) send(this, m.address, m.raw) else {
                val source = Uri.parse(image.substringBefore('#'))
                val type = contentResolver.query(source, arrayOf("ct"), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
                val data = contentResolver.openInputStream(source)!!.use { it.readBytes() }
                sendMms(this, m.address, data, type, if (m.body == PHOTO_TEXT || m.body == VIDEO_TEXT || m.body == AUDIO_TEXT) "" else m.body,
                    prefs(this).getBoolean("mio_${m.date}", false))
            }
            deleteAt(this, "${m.thread}", m.date)
            fill()
        } catch (e: Exception) { Toast.makeText(this, "No se pudo reintentar".tr, Toast.LENGTH_SHORT).show() }
    }

    private fun showBehind() {
        val holder = sheet?.takeIf { it.tag is ScrollView } ?: return show()
        val root = findViewById<FrameLayout>(android.R.id.content)
        sheet = null
        root.removeView(holder)
        show()
        // También se desenfoca la pantalla anterior que aún se está desvaneciendo
        if (Build.VERSION.SDK_INT >= 31) for (i in 0 until root.childCount)
            root.getChildAt(i).setRenderEffect(RenderEffect.createBlurEffect(BLUR_PANEL * resources.displayMetrics.density, BLUR_PANEL * resources.displayMetrics.density, Shader.TileMode.CLAMP))
        root.addView(holder)
        sheet = holder
        dismiss = null
    }

    private fun closeProfile() {
        val root = findViewById<FrameLayout>(android.R.id.content)
        lifted?.alpha = 1f; lifted = null; dismiss = null
        root.findViewWithTag<View>("menu")?.let { root.removeView(it) }
        popup?.let { popup = null; it.dismiss() }
        composing = false
        val gone = sheet
        sheet = null
        val back = root.getChildAt(0)
        if (frozen && gone != null) root.post { thaw() }
        if (gone == null) { if (Build.VERSION.SDK_INT >= 31) back?.setRenderEffect(null); return }
        if (gone.tag is ScrollView && Build.VERSION.SDK_INT >= 31) ValueAnimator.ofFloat(BLUR_PANEL * resources.displayMetrics.density, 0f).apply {
            duration = 200
            addUpdateListener {
                val radius = it.animatedValue as Float
                if (sheet == null) back?.setRenderEffect(if (radius < 1f) null
                    else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            }
            start()
        }
        gone.animate().setStartDelay(0).alpha(0f).translationY(dp(40).toFloat()).setDuration(200)
            .withEndAction {
                root.removeView(gone)
                if (sheet == null && Build.VERSION.SDK_INT >= 31) back?.setRenderEffect(null)
            }.start()
    }

    // Al cerrar el menú vuelve el teclado y todo queda donde estaba
    private fun thaw() {
        if (!frozen || sheet != null) return
        val input = field ?: run { frozen = false; return }
        input.requestFocus()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(input, 0)
        input.postDelayed({
            if (sheet == null && frozen) { frozen = false; pageView?.requestApplyInsets() }
        }, 600)
    }

    // Personas de la conversación (más de una = grupo)
    private fun members(to: String): List<String> {
        val parts = to.split(',', ';').map { it.trim() }.filter { p -> p.any { it.isDigit() } || '@' in p }
        return if (parts.size > 1) parts.distinctBy { key(it) } else listOf(to)
    }

    // Fotos junto a las burbujas solo si hay más de tres personas contándome a mí
    private fun showFaces() = chat?.let { members(it).size + 1 > 3 } == true

    private fun chatTitle(to: String): String {
        val people = members(to)
        if (people.size == 1) return who(to).name
        return prefs(this).getString("group_" + to, null) ?: people.joinToString(", ") { who(it).name }
    }

    private fun profile(to: String, tab: Int = 0, at: Int = -1, palette: Boolean = false) {
        // Si el perfil ya está abierto se reutiliza la misma pantalla
        val reuse = if (at < 0) null else (sheet as? FrameLayout)?.takeIf { it.tag is ScrollView && it.isAttachedToWindow }
        if (reuse == null) { closeProfile(); mediaFilter = 0 }
        val root = findViewById<FrameLayout>(android.R.id.content)
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        if (reuse == null && Build.VERSION.SDK_INT >= 31)
            root.getChildAt(0)?.setRenderEffect(RenderEffect.createBlurEffect(BLUR_PANEL * resources.displayMetrics.density, BLUR_PANEL * resources.displayMetrics.density, Shader.TileMode.CLAMP))
        val people = members(to)
        val group = people.size > 1
        var contactId: Long? = null
        var email: String? = null
        if (!group) try {
            contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(to)),
                arrayOf(PhoneLookup.CONTACT_ID), null, null, null)?.use { if (it.moveToFirst()) contactId = it.getLong(0) }
            contactId?.let { id ->
                val e = android.provider.ContactsContract.CommonDataKinds.Email.CONTENT_URI
                contentResolver.query(e, arrayOf("data1"), "contact_id=?", arrayOf("$id"), null)
                    ?.use { if (it.moveToFirst()) email = it.getString(0) }
            }
        } catch (_: Exception) {}

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(30)) }
        val card = if (dark) Color.argb(215, 38, 38, 41) else Color.argb(225, 239, 239, 240)
        fun card() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(card); setPadding(dp(18), 0, dp(18), 0)
            box.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }
        fun item(parent: LinearLayout, text: String, color: Int, action: () -> Unit) = label(text, 17f, color).apply {
            gravity = Gravity.CENTER_VERTICAL; setOnClickListener { action() }
            parent.addView(this, LinearLayout.LayoutParams(-1, dp(52)))
        }
        fun divider(parent: LinearLayout) =
            parent.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, 1))

        // Encabezado: volver, foto, Editar, nombre y acciones
        val top = FrameLayout(this)
        top.addView(avatar(to, 90), FrameLayout.LayoutParams(dp(90), dp(90), Gravity.CENTER_HORIZONTAL))
        top.addView(button("back", fg, card) { closeProfile() }, FrameLayout.LayoutParams(dp(44), dp(44)))
        top.addView(label("Editar".tr, 16f).apply {
            gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0)
            background = LiquidGlass(resources.displayMetrics.density, dark, 22, card, blur = BLUR_PANEL)
            setOnClickListener {
                if (group) {
                    val name = EditText(this@MainActivity).apply {
                        setText(chatTitle(to)); setTextColor(fg); textSize = 16f; isSingleLine = true
                    }
                    iosAlert(this@MainActivity, dark, "Nombre del grupo".tr, name, listOf(
                        Choice("Guardar".tr, blue) {
                            val value = name.text.toString().trim()
                            prefs(this@MainActivity).edit().apply {
                                if (value.isEmpty()) remove("group_" + to) else putString("group_" + to, value)
                            }.apply()
                            show(); profile(to, tab)
                        }, Choice("Cancelar".tr)))
                } else open(contactId?.let {
                    Intent(Intent.ACTION_EDIT, Uri.parse("content://com.android.contacts/contacts/$it"))
                } ?: Intent(Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI).putExtra("phone", to))
            }
        }, FrameLayout.LayoutParams(-2, dp(44), Gravity.END))
        box.addView(top)
        box.addView(bold(chatTitle(to), 28f).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(14)) })

        // En un grupo se pregunta a quién llamar o escribir
        fun choosePerson(run: (String) -> Unit) {
            if (!group) run(to) else iosAlert(this, dark, tx("¿A quién?", "To whom?"), View(this),
                people.map { number -> Choice(who(number).name, blue) { run(number) } } + Choice("Cancelar".tr))
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun action(kind: String, enabled: Boolean, run: () -> Unit) = actions.addView(
            button(kind, if (enabled) fg else dim, card) { if (enabled) run() },
            LinearLayout.LayoutParams(dp(54), dp(54)).apply { leftMargin = dp(10); rightMargin = dp(10) })
        action("phone_fill", true) { choosePerson { open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", it, null))) } }
        action("video_fill", true) {
            choosePerson { open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", it, null))
                .putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", 3)) }
        }
        action("envelope_fill", group || email != null) {
            if (group) Toast.makeText(this, "No hay correo de grupo".tr, Toast.LENGTH_SHORT).show()
            else open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email, null)))
        }
        box.addView(actions)

        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf("Datos".tr, "Fondos".tr, "Fotos".tr, "Enlaces".tr).forEachIndexed { i, text ->
            tabs.addView(bold(text, 15f).apply {
                gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
                if (i == tab) background = LiquidGlass(resources.displayMetrics.density, dark, 17,
                    if (dark) Color.argb(170, 90, 90, 96) else Color.argb(220, 255, 255, 255), blur = BLUR_PANEL)
                else setTextColor(dim)
                setOnClickListener { if (i != tab) profile(to, i, (box.parent as View).scrollY) }
            }, LinearLayout.LayoutParams(-2, dp(34)).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        box.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18); bottomMargin = dp(4) })

        val thread = android.provider.Telephony.Threads.getOrCreateThreadId(this, to).toString()
        val all = load("thread_id=?", arrayOf(thread))
        val width = resources.displayMetrics.widthPixels - dp(32)
        fun shared(limit: Int, photos: Boolean) {
            val media = if (!photos) emptyList() else
                all.filter { it.image != null && !it.image.endsWith("#audio") && Lugar.find(it.body) == null && passes(it.image) }.take(limit)
            val links = if (photos) emptyList() else
                all.mapNotNull { m -> Links.first(m.body)?.let { it to m } }.distinctBy { it.first }.take(limit)
            if (media.isNotEmpty()) {
                val grid = GridLayout(this).apply { columnCount = 3 }
                val size = width / 3 - dp(4)
                media.forEach { m ->
                    val image = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = round(soft).apply { cornerRadius = dp(14).toFloat() }; clipToOutline = true
                        setOnClickListener { view(m.image!!) }
                    }
                    showPicture(image, m.image!!) {}
                    grid.addView(image, GridLayout.LayoutParams().apply {
                        this.width = size; height = size; setMargins(dp(2), dp(2), dp(2), dp(2))
                    })
                }
                box.addView(grid)
            }
            if (links.isNotEmpty()) {
                val grid = GridLayout(this).apply { columnCount = 2 }
                val size = width / 2 - dp(8)
                links.forEach { (url, m) ->
                    grid.addView(linkTile(url, m, size), GridLayout.LayoutParams().apply {
                        this.width = size; setMargins(dp(4), dp(4), dp(4), dp(4))
                    })
                }
                box.addView(grid)
            }
            if (media.isEmpty() && links.isEmpty()) box.addView(label(if (!photos) "Aún no hay enlaces".tr else listOf("Aún no hay fotos".tr, "No hay fotos".tr, "No hay videos".tr, "No hay capturas de pantalla".tr)[mediaFilter], 15f, dim).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(4))
            })
        }

        if (tab >= 2) shared(60, tab == 2)
        else if (tab == 1) {
            val k = key(to)
            val current = Fondos.current(this, k)
            fun scrolled() = (box.parent as View).scrollY
            fun choose(value: Int) {
                val y = scrolled()
                Fondos.set(this, k, value)
                showBehind()
                profile(to, 1, y, palette && (value in 1..Fondos.colors.size || value >= Fondos.CUSTOM))
            }
            // Círculo con su nombre; el elegido lleva aro azul y palomita
            fun circle(name: String, fill: Drawable, icon: String?, chosen: Boolean, run: () -> Unit): View {
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setOnClickListener { run() }
                }
                val face = FrameLayout(this)
                val disc = View(this).apply {
                    background = fill; clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height)
                    }
                }
                face.addView(disc, FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER))
                if (icon != null) face.addView(Icon(this, icon, fg), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
                if (chosen) {
                    face.addView(View(this).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(3), blue) }
                    }, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
                    face.addView(Icon(this, "check", Color.WHITE).apply { background = round(blue) },
                        FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM or Gravity.END))
                }
                cell.addView(face, LinearLayout.LayoutParams(dp(72), dp(72)))
                cell.addView(label(name, 13f).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
                return cell
            }
            fun row(vararg cells: View) = box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER
                cells.forEach { addView(it, LinearLayout.LayoutParams(dp(88), -2)) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            fun plain() = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(card) }
            val photo = if (current == Fondos.PHOTO) Fondos.drawable(this, k, dark) else null
            val tinted = current in 1..Fondos.colors.size || current >= Fondos.CUSTOM
            fun pick() {
                prefs(this).edit().putString("wallFor", to).apply()
                pickImage(60)
            }
            row(circle("Ninguno".tr, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg); setStroke(dp(1), line) }, null,
                    !Fondos.has(this, k)) { choose(Fondos.NONE) },
                circle("Foto".tr, photo ?: plain(), if (photo == null) "plus" else null, photo != null) { pick() },
                circle("Color", if (tinted) Fondos.art(current, dark) else GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(255, 159, 10), Color.rgb(255, 55, 95),
                        Color.rgb(191, 90, 242))), null, tinted) { profile(to, 1, scrolled(), !palette) })
            if (palette) {
                val swatches = LinearLayout(this).apply { gravity = Gravity.CENTER }
                Fondos.colors.forEachIndexed { i, color ->
                    swatches.addView(View(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL; setColor(color or (0xFF shl 24))
                            if (current == i + 1) setStroke(dp(3), fg)
                        }
                        setOnClickListener { choose(i + 1) }
                    }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(4); rightMargin = dp(4) })
                }
                // Arcoíris: cualquier color
                swatches.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; gradientType = GradientDrawable.SWEEP_GRADIENT
                        colors = intArrayOf(Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.RED)
                        if (current >= Fondos.CUSTOM) setStroke(dp(3), fg)
                    }
                    setOnClickListener {
                        pickColor(this@MainActivity, dark, if (current >= Fondos.CUSTOM) current else 0xFF375F) { picked ->
                            choose(Fondos.CUSTOM or picked)
                        }
                    }
                }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(4); rightMargin = dp(4) })
                box.addView(swatches, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            }
            val scenes = listOf(tx("Cielo", "Sky") to Fondos.SKY, tx("Agua", "Water") to Fondos.WATER, tx("Aurora", "Aurora") to Fondos.AURORA)
            row(*scenes.map { (name, value) ->
                circle(name, Fondos.art(value, dark), null, current == value) { choose(value) }
            }.toTypedArray())

            box.addView(bold("Sugerencias".tr, 20f).apply { setPadding(dp(4), dp(24), 0, dp(6)) })
            val grid = GridLayout(this).apply { columnCount = 2 }
            val size = width / 2 - dp(10)
            (scenes.map { it.second } + listOf(2, 4)).forEach { value ->
                grid.addView(View(this).apply {
                    background = Fondos.art(value, dark); clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(22).toFloat())
                    }
                    setOnClickListener { choose(value) }
                }, GridLayout.LayoutParams().apply {
                    this.width = size; height = size * 3 / 2; setMargins(dp(5), dp(5), dp(5), dp(5))
                })
            }
            box.addView(grid)
        } else {
            if (group) {
                // Integrantes en tres columnas y el botón Agregar
                val grid = GridLayout(this).apply { columnCount = 3; setPadding(0, dp(8), 0, 0) }
                fun cell(face: View, name: String, run: () -> Unit) {
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(0, dp(8), 0, dp(8)); setOnClickListener { run() }
                    }
                    cell.addView(face, LinearLayout.LayoutParams(dp(78), dp(78)))
                    cell.addView(label(name, 13f).apply {
                        isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                        setPadding(dp(4), dp(6), dp(4), 0)
                    }, LinearLayout.LayoutParams(-1, -2))
                    grid.addView(cell, ViewGroup.LayoutParams(width / 3, -2))
                }
                people.forEach { number ->
                    cell(avatar(number, 78), who(number).name) { closeProfile(); openChat(number) }
                }
                cell(button("plus", fg, card) {
                    Toast.makeText(this, "Todavía no se pueden agregar personas al grupo".tr, Toast.LENGTH_SHORT).show()
                }, "Agregar".tr) {}
                box.addView(grid)
            } else {
                val saved = contactId?.let { Contacto.fields(this, it) }.orEmpty()
                // El número del chat siempre está, aunque no haya contacto
                val fields = if (saved.any { it.kind == Contacto.Kind.PHONE && key(it.value) == key(to) }) saved
                    else listOf(Contacto.Field(Contacto.Kind.PHONE, tx("teléfono", "phone"), to)) + saved
                fields.forEach { field -> fieldCard(card(), field) }
                Contacto.lastSpot(all)?.let { spot ->
                    card().apply {
                        setPadding(dp(18), dp(10), dp(18), dp(14))
                        addView(label(tx("última ubicación compartida", "last shared location"), 14f, dim))
                        addView(label(stamp(spot.date).toString(), 14f, dim))
                        // La tarjeta ocupa todo el ancho, alineada con el texto
                        val map = Lugar.card(this@MainActivity, spot.lat, spot.lon, "", false, dark) as ViewGroup
                        for (i in 0 until map.childCount) map.getChildAt(i).layoutParams.width = -1
                        addView(map, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                    }
                }
                if (contactId == null) {
                    val contacts = card()
                    item(contacts, "Crear contacto nuevo".tr, blue) {
                        open(Intent(Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI).putExtra("phone", to))
                    }
                    divider(contacts)
                    item(contacts, "Agregar a contacto existente".tr, blue) {
                        open(Intent(Intent.ACTION_INSERT_OR_EDIT).setType("vnd.android.cursor.item/contact").putExtra("phone", to))
                    }
                }
            }

            val location = card()
            item(location, "Enviar mi ubicación".tr, blue) { closeProfile(); shareLocation() }
            divider(location)
            item(location, "Solicitar ubicación".tr, blue) { closeProfile(); send(this, to, Lugar.ASK); fill() }

            val switches = card()
            fun switch(text: String, name: String, start: Boolean) {
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(label(text, 17f), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Toggle(this, prefs(this).getBoolean(name, start), dark) { on ->
                    prefs(this).edit().putBoolean(name, on).apply()
                    refreshChat()
                }, LinearLayout.LayoutParams(dp(56), dp(26)))
                switches.addView(row, LinearLayout.LayoutParams(-1, dp(52)))
            }
            switch("Ocultar notificaciones".tr, "mute_" + key(to), false)
            divider(switches)
            if (!group) {
                switch("Confirmaciones de lectura".tr, "receipts_" + key(to), true)
                divider(switches)
            }
            switch("Mostrar en Se compartió contigo".tr, "shared_" + key(to), true)

            val red = Color.rgb(255, 59, 48)
            if (group) item(card(), "Abandonar la conversación".tr, red) {
                confirmDelete("Abandonar la conversación".tr) {
                    prefs(this).edit().putBoolean("mute_" + key(to), true)
                        .putLong("del_" + key(to), all.firstOrNull()?.date ?: System.currentTimeMillis()).apply()
                    closeProfile(); chat = null; show()
                }
            } else {
                val numbers = android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI
                var blocked = try { android.provider.BlockedNumberContract.isBlocked(this, to) } catch (e: Exception) { false }
                lateinit var block: TextView
                block = item(card(), if (blocked) "Desbloquear contacto".tr else "Bloquear contacto".tr, red) {
                    val change = {
                        try {
                            if (blocked) android.provider.BlockedNumberContract.unblock(this, to)
                            else contentResolver.insert(numbers, ContentValues().apply { put("original_number", to) })
                            blocked = !blocked
                            block.text = if (blocked) "Desbloquear contacto".tr else "Bloquear contacto".tr
                        } catch (e: Exception) { Toast.makeText(this, "No se pudo cambiar el bloqueo".tr, Toast.LENGTH_SHORT).show() }
                    }
                    if (blocked) change() else iosAlert(this, dark, tx("¿Bloquear a ${who(to).name}?", "Block ${who(to).name}?"),
                        label("No recibirás sus mensajes ni llamadas.".tr, 14f, dim).apply { setPadding(dp(8), 0, dp(8), dp(4)) },
                        listOf(Choice("Bloquear".tr, Color.rgb(255, 69, 58)) { change() }, Choice("Cancelar".tr)))
                }
            }
            item(card(), "Activar la verificación de clave de contacto".tr, blue) {
                Toast.makeText(this, "No está disponible con SMS".tr, Toast.LENGTH_SHORT).show()
            }
            box.addView(label("Los mensajes SMS y MMS no tienen encriptación de extremo a extremo.".tr, 12f, dim).apply {
                setPadding(dp(18), dp(10), dp(18), 0)
            })
        }

        if (reuse != null) {
            val scroller = reuse.tag as ScrollView
            scroller.removeAllViews()
            scroller.addView(box)
            mediaButton(reuse, to, tab)
            return
        }
        val view = ScrollView(this).apply {
            addView(box); isClickable = true; isVerticalScrollBarEnabled = false; clipToPadding = false
            setBackgroundColor(if (dark) Color.argb(160, 0, 0, 0) else Color.argb(185, 255, 255, 255))
        }
        val page = FrameLayout(this).apply { addView(view) }
        // Barra de estado difuminada: lo que pasa por debajo se funde con el fondo desenfocado
        val soft = blurredChat()
        var topEdge = 0
        val above = object : View(this) {
            private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            private val mask = Paint().apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            }
            override fun onDraw(c: Canvas) {
                val w = this.width.toFloat(); val h = this.height.toFloat()
                val whole = this.parent as? View ?: return
                if (h <= 0f) return
                val layer = c.saveLayer(0f, 0f, w, h, null)
                c.drawColor(if (dark) Color.BLACK else Color.WHITE)
                // La misma porción del fondo que queda detrás de este borde
                if (soft != null) c.drawBitmap(soft, null,
                    android.graphics.RectF(0f, -this.top.toFloat(), w, (whole.height - this.top).toFloat()), paint)
                // Macizo bajo la barra del sistema y luego se desvanece
                val solid = (topEdge / h).coerceIn(0f, 0.9f)
                mask.shader = android.graphics.LinearGradient(0f, 0f, 0f, h,
                    intArrayOf(Color.argb(250, 0, 0, 0), Color.argb(225, 0, 0, 0), Color.TRANSPARENT),
                    floatArrayOf(0f, solid, 1f), android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, mask)
                c.restoreToCount(layer)
            }
        }
        val holder = FrameLayout(this).apply {
            addView(page)
            addView(above, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        }
        fun fit(t: Int, b: Int) {
            view.setPadding(0, t, 0, b)
            topEdge = t
            above.layoutParams = above.layoutParams.apply { height = t + dp(24) }
            above.invalidate()
        }
        root.rootWindowInsets?.let {
            if (Build.VERSION.SDK_INT >= 30) {
                val r = it.getInsets(WindowInsets.Type.systemBars())
                fit(r.top, r.bottom)
            }
        }
        root.addView(holder)
        insets(holder) { t, b -> fit(t, b) }
        holder.tag = view
        mediaButton(holder, to, tab)
        if (at < 0) slideUp(holder) else view.post { view.scrollTo(0, at) }
        sheet = holder
    }

    private fun isScreenshot(uri: String) = screenshots.getOrPut(uri) {
        if (uri.contains('#')) return@getOrPut false
        val source = Uri.parse(uri)
        val name = try {
            contentResolver.query(source, null, null, null, null)?.use {
                if (!it.moveToFirst()) null
                else listOf("cl", "name", "fn", "_display_name").joinToString(" ") { column ->
                    val i = it.getColumnIndex(column)
                    if (i < 0) "" else it.getString(i) ?: ""
                }
            }
        } catch (e: Exception) { null } ?: ""
        val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try { contentResolver.openInputStream(source)?.use { android.graphics.BitmapFactory.decodeStream(it, null, size) } }
        catch (_: Exception) {}
        // Por el nombre, o por tener la forma alargada de una pantalla de teléfono
        name.contains("screenshot", true) || name.contains("captura", true) ||
            (size.outWidth > 0 && size.outHeight >= size.outWidth * 1.9f)
    }

    private fun passes(uri: String) = when (mediaFilter) {
        1 -> !uri.endsWith("#video") && !isScreenshot(uri)
        2 -> uri.endsWith("#video")
        3 -> isScreenshot(uri)
        else -> true
    }

    // Botón flotante de filtro, solo en la pestaña Fotos
    private fun mediaButton(holder: FrameLayout, to: String, tab: Int) {
        holder.findViewWithTag<View>("filtro")?.let { holder.removeView(it) }
        if (tab != 2) return
        val bar = if (Build.VERSION.SDK_INT >= 30)
            holder.rootView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom
                ?: window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0
        else window.decorView.rootWindowInsets?.systemWindowInsetBottom ?: 0
        val page = holder.getChildAt(0)
        val wall = (holder.getChildAt(1) as? Glass)?.backdrop
        val filter = Glass(this, page, dark, 0).apply {
            backdrop = wall; springy(this); this.tag = "filtro"; contentDescription = "Filtrar".tr
        }
        filter.addView(Icon(this, "filter", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        filter.setOnClickListener { mediaMenu(filter, to, page) }
        holder.addView(filter, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = dp(20); bottomMargin = bar + dp(14)
        })
    }

    private fun mediaMenu(anchor: View, to: String, behind: View) {
        val items = listOf(Triple(3, "screenshot", "Capturas de pantalla".tr), Triple(2, "video", "Videos"),
            Triple(1, "photo", "Fotos".tr), Triple(0, "photos", "Todo".tr)).map { (value, icon, name) ->
            Item(icon, name, null, mediaFilter == value) {
                mediaFilter = value
                profile(to, 2, ((sheet as? FrameLayout)?.tag as? ScrollView)?.scrollY ?: 0)
            }
        }
        menu(anchor, items, findViewById<FrameLayout>(android.R.id.content), behind, 290)
    }

    override fun onDestroy() { intro?.close(); popup?.dismiss(); super.onDestroy() }

    override fun onRestart() {
        super.onRestart()
        if (composing) return
        val wasOpen = sheet != null
        people.clear(); show()
        val to = chat
        if (wasOpen && to != null) profile(to)
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { Toast.makeText(this, "No hay app para esto".tr, Toast.LENGTH_SHORT).show() }
    }

    private fun strongColor(picture: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(picture, 40, 40, true)
        val pixels = IntArray(1600)
        small.copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, 40, 0, 0, 40, 40)
        val hsv = FloatArray(3)
        // Agrupa colores parecidos; los vivos pesan más que grises, blancos y negros
        val best = pixels.groupBy { (Color.red(it) shr 5 shl 6) or (Color.green(it) shr 5 shl 3) or (Color.blue(it) shr 5) }
            .values.maxByOrNull { group ->
                Color.colorToHSV(group[0], hsv)
                group.size * (0.08f + hsv[1] * hsv[2])
            }!!
        val r = best.sumOf { Color.red(it) } / best.size
        val g = best.sumOf { Color.green(it) } / best.size
        val bl = best.sumOf { Color.blue(it) } / best.size
        // Se oscurece solo lo necesario para que el texto blanco se lea
        val light = 0.299f * r + 0.587f * g + 0.114f * bl
        val k = if (light > 135f) 135f / light else 1f
        return Color.rgb((r * k).toInt(), (g * k).toInt(), (bl * k).toInt())
    }

    private fun linkCard(url: String, mine: Boolean, tail: Boolean, auto: Boolean,
                         max: Int = (resources.displayMetrics.widthPixels * 0.76f).toInt()): FrameLayout {
        Links.music(url)?.let { return musicCard(url, it, mine, tail, auto, minOf(max, dp(250))) }
        val width = minOf(max, dp(310))
        val plain = if (dark) Color.rgb(44, 44, 47) else Color.rgb(233, 233, 235)
        val density = resources.displayMetrics.density
        val card = FrameLayout(this).apply { background = if (!mine && wallOn()) skin(false, tail) else Bubble(plain, mine, tail, density) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(Color.TRANSPARENT).apply { cornerRadius = dp(19).toFloat() }
            clipToOutline = true
        }
        val media = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(Color.argb(60, 128, 128, 128)) }
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        media.addView(image, FrameLayout.LayoutParams(-1, -1))
        val host = Links.host(url)
        if (listOf("youtu.be", "youtube.com", "m.youtube.com", "music.youtube.com", "vimeo.com", "tiktok.com", "vm.tiktok.com").contains(host)) {
            val play = object : View(this) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(c: Canvas) {
                    val u = getWidth() / 44f
                    c.scale(u, u)
                    p.color = Color.argb(215, 235, 235, 235); c.drawCircle(22f, 22f, 22f, p)
                    p.color = Color.BLACK
                    c.drawPath(Path().apply { moveTo(17f, 14f); lineTo(32f, 22f); lineTo(17f, 30f); close() }, p)
                }
            }
            media.addView(play, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        }
        content.addView(media, LinearLayout.LayoutParams(-1, (width * 0.56f).toInt()))
        val info = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(8), dp(10)) }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = bold(host, 16f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val site = label(host, 14f, dim)
        val about = label("", 14f).apply {
            maxLines = if (host == "x.com" || host == "twitter.com") 5 else 2
            ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE
        }
        words.addView(title); words.addView(about); words.addView(site)
        info.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        info.addView(Icon(this, "chev", dim), LinearLayout.LayoutParams(dp(28), dp(28)))
        content.addView(info)
        card.addView(content, FrameLayout.LayoutParams(width, -2).apply {
            if (mine) rightMargin = dp(6) else leftMargin = dp(6)
        })

        fun render(preview: Links.Preview) {
            title.text = preview.title
            about.text = preview.about
            about.visibility = if (preview.about.isEmpty()) View.GONE else View.VISIBLE
            val picture = preview.image
            if (picture == null) { media.visibility = View.GONE; return }
            image.setImageBitmap(picture); media.visibility = View.VISIBLE
            // El color de la tarjeta es el más fuerte de la imagen
            val tint = strongColor(picture)
            card.background = Bubble(tint, mine, tail, density)
            about.setTextColor(Color.WHITE); title.setTextColor(Color.WHITE); site.setTextColor(Color.argb(190, 255, 255, 255))
        }
        fun start() {
            if (Links.cached(url) == null) media.visibility = View.VISIBLE
            Links.load(url) { render(it) }
        }
        var loaded = auto || Links.cached(url) != null
        if (loaded) start() else site.text = tx("$host · Toca para ver la vista previa", "$host · Tap to preview")
        card.setOnClickListener {
            if (!loaded) { loaded = true; site.text = host; start() }
            else open(Intent(Intent.ACTION_VIEW, Uri.parse(Links.full(url))))
        }
        return card
    }

    // Tarjeta de canción como en iMessage: portada, nombre, artista, servicio y botón
    private fun musicCard(url: String, service: String, mine: Boolean, tail: Boolean, auto: Boolean, width: Int): FrameLayout {
        val density = resources.displayMetrics.density
        val plain = if (dark) Color.rgb(44, 44, 47) else Color.rgb(233, 233, 235)
        val card = FrameLayout(this).apply { background = Bubble(plain, mine, tail, density) }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(12), dp(10), dp(12)) }
        val cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = round(Color.argb(60, 128, 128, 128)).apply { cornerRadius = dp(8).toFloat() }
            clipToOutline = true
        }
        row.addView(cover, LinearLayout.LayoutParams(dp(64), dp(64)))
        // Un margen a los lados evita que las letras se corten en el borde
        fun line(view: TextView) = view.apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(2), 0, dp(2), 0)
        }
        val title = line(label(service, 15f)).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        val artist = line(label("", 13f)).apply { visibility = View.GONE }
        val site = line(label(service, 12f, dim))
        // Logo: el ícono de la app instalada en el teléfono
        val app = when (service) {
            "Spotify" -> "com.spotify.music"
            "YouTube Music" -> "com.google.android.apps.youtube.music"
            else -> "com.apple.android.music"
        }
        try {
            val logo = packageManager.getApplicationIcon(app).apply { setBounds(0, 0, dp(14), dp(14)) }
            site.setCompoundDrawables(logo, null, null, null); site.compoundDrawablePadding = dp(4)
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {}
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(title); words.addView(artist); words.addView(site)
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8); rightMargin = dp(8) })
        val accent = when (service) { "Spotify" -> Color.rgb(29, 185, 84); else -> Color.rgb(250, 35, 59) }
        row.addView(object : View(this) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val u = getWidth() / 44f
                c.scale(u, u)
                p.color = accent; c.drawCircle(22f, 22f, 22f, p)
                p.color = Color.WHITE
                Glifos.draw(context, c, "play", 22f, 22f, 20f, Color.WHITE)
            }
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        card.addView(row, FrameLayout.LayoutParams(width, -2).apply {
            if (mine) rightMargin = dp(6) else leftMargin = dp(6)
        })
        fun start() = Links.load(url) { preview ->
            title.text = preview.title
            artist.text = preview.about
            artist.visibility = if (preview.about.isEmpty()) View.GONE else View.VISIBLE
            preview.image?.let {
                cover.setImageBitmap(it)
                card.background = Bubble(strongColor(it), mine, tail, density)
                title.setTextColor(Color.WHITE); artist.setTextColor(Color.WHITE); site.setTextColor(Color.argb(180, 255, 255, 255))
            }
        }
        var loaded = auto || Links.cached(url) != null
        if (loaded) start() else site.text = "Toca para ver la canción".tr
        card.setOnClickListener {
            if (!loaded) { loaded = true; site.text = service; start() }
            else open(Intent(Intent.ACTION_VIEW, Uri.parse(Links.full(url))))
        }
        return card
    }

    // El enlace se quita del texto y queda adjunto como vista previa, antes de enviar
    private fun composerPreview(holder: LinearLayout, input: EditText, initial: String?, slot: FrameLayout? = null,
                                changed: (String?) -> Unit): () -> Unit {
        var attached: String? = null
        var pasted = false
        val box = slot ?: FrameLayout(this).apply {
            visibility = View.GONE; setPadding(0, dp(8), 0, 0)
            holder.addView(this, 0, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        fun clear() {
            attached = null; box.removeAllViews(); box.visibility = View.GONE; changed(null)
        }
        fun attach(url: String) {
            attached = url; box.removeAllViews(); box.visibility = View.VISIBLE
            if (slot != null) box.addView(draftCard(url), FrameLayout.LayoutParams(-1, -1))
            else box.addView(linkCard(url, true, false, true, resources.displayMetrics.widthPixels - dp(100)))
            box.addView(button("x", fg, Color.TRANSPARENT) {
                clear()
            }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply { topMargin = dp(6); rightMargin = dp(if (slot != null) 6 else 12) })
            changed(url)
        }
        val extract = Runnable {
            val text = input.text.toString()
            val url = Links.first(text)
            if (attached == null && url != null) {
                val start = text.indexOf(url)
                val end = start + url.length
                // Se adjunta al pegar el enlace o al escribir un espacio después
                if (pasted || (end < text.length && text[end].isWhitespace())) {
                    val rest = listOf(text.substring(0, start).trim(), text.substring(end).trim())
                        .filter { it.isNotEmpty() }.joinToString(" ")
                    attach(url)
                    input.setText(rest); input.setSelection(rest.length)
                }
            }
            pasted = false
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { if (c - b >= 8) pasted = true }
            override fun afterTextChanged(s: Editable?) { input.removeCallbacks(extract); input.postDelayed(extract, 120) }
        })
        if (initial != null) attach(initial) else { pasted = true; input.post(extract) }
        return { clear() }
    }

    // Vista previa compacta del enlace para el carrusel
    private fun draftCard(url: String): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(if (dark) Color.rgb(58, 58, 61) else Color.rgb(233, 233, 235)).apply { cornerRadius = dp(20).toFloat() }
            clipToOutline = true
        }
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val host = Links.host(url)
        val title = bold(host, 14f).apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(12), dp(7), dp(12), 0)
        }
        card.addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
        card.addView(title)
        card.addView(label(host, 12f, dim).apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), dp(8))
        })
        card.setOnClickListener { open(Intent(Intent.ACTION_VIEW, Uri.parse(Links.full(url)))) }
        Links.load(url) { title.text = it.title; it.image?.let { picture -> image.setImageBitmap(picture) } }
        return card
    }

    private fun joined(text: String, link: String?) =
        listOfNotNull(text.trim().ifEmpty { null }, link).joinToString("\n")

    private fun allContacts(q: String): List<Pair<String, String>> {
        if (q.isNotBlank()) return contacts(q)
        return try {
            val out = ArrayList<Pair<String, String>>()
            contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf("display_name", "data1"), null, null, "display_name ASC")?.use {
                while (it.moveToNext() && out.size < 300) out.add((it.getString(0) ?: "") to (it.getString(1) ?: ""))
            }
            out.distinctBy { key(it.second) }
        } catch (e: Exception) { emptyList() }
    }

    private fun compose() {
        closeProfile()
        composing = true
        val root = findViewById<FrameLayout>(android.R.id.content)
        val keyboard = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        var chosen: String? = null
        val shade = FrameLayout(this).apply { setBackgroundColor(Color.argb(110, 0, 0, 0)); isClickable = true }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            background = LiquidGlass(resources.displayMetrics.density, dark, 36, top = true)
        }
        val field2 = if (dark) Color.rgb(38, 38, 41) else Color.rgb(242, 242, 244)
        var closing = false
        fun close() {
            if (closing) return
            closing = true
            keyboard.hideSoftInputFromWindow(root.windowToken, 0)
            panel.animate().translationY(root.height.toFloat()).setDuration(250)
                .withEndAction { if (sheet === shade) closeProfile() }.start()
        }

        val head = FrameLayout(this)
        head.addView(bold("Nuevo iMessage".tr, 17f).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
        head.addView(button("x", fg, field2) { close() },
            FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(16) })
        panel.addView(head, LinearLayout.LayoutParams(-1, dp(76)))

        val toRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), 0, dp(10), 0)
            background = round(field2)
        }
        toRow.addView(label("Para:".tr, 16f, dim))
        val chip = label("", 16f, blue).apply {
            visibility = View.GONE; isSingleLine = true; background = round(soft); setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        toRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        val who2 = EditText(this).apply {
            iosEdit(this)
            textSize = 16f; setTextColor(fg); isSingleLine = true; background = null
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        toRow.addView(who2, LinearLayout.LayoutParams(0, -2, 1f))
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val input = EditText(this).apply {
            iosEdit(this)
            hint = "iMessage"; textSize = 17f; setTextColor(fg); setHintTextColor(dim)
            background = null; minHeight = dp(44); maxHeight = dp(160); setPadding(dp(18), dp(9), dp(56), dp(9))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        fun choose(name: String, number: String) {
            chosen = number
            chip.text = name; chip.visibility = View.VISIBLE
            who2.setText(""); who2.visibility = View.INVISIBLE; results.removeAllViews()
            input.hint = service(number); input.requestFocus()
        }
        chip.setOnClickListener {
            chosen = null; chip.visibility = View.GONE; who2.visibility = View.VISIBLE
            input.hint = "iMessage"; who2.requestFocus()
        }
        fun suggest(q: String) {
            results.removeAllViews()
            allContacts(q).forEach { (name, number) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(10), dp(24), dp(10))
                    setOnClickListener { choose(name.ifBlank { number }, number) }
                }
                row.addView(bold(name, 16f)); row.addView(label(number, 14f, dim))
                results.addView(row)
            }
        }
        toRow.addView(button("plus", fg, soft) {
            chosen = null; chip.visibility = View.GONE; who2.visibility = View.VISIBLE; who2.requestFocus()
            suggest("")
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        who2.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (chosen != null) return
                val q = s.toString()
                if (q.isBlank()) results.removeAllViews() else suggest(q)
            }
        })
        panel.addView(toRow, LinearLayout.LayoutParams(-1, dp(52)).apply { leftMargin = dp(16); rightMargin = dp(16) })
        panel.addView(ScrollView(this).apply { addView(results) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply { gravity = Gravity.BOTTOM; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        bar.addView(button("plus", fg, field2) {}.apply { setOnClickListener { attachments(panel, this) } },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
        val wave = Icon(this, "wave", dim).apply { setOnClickListener {
            try {
                startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM), 3)
            } catch (e: Exception) { Toast.makeText(this@MainActivity, "No hay dictado disponible".tr, Toast.LENGTH_SHORT).show() }
        } }
        var link: String? = null
        val up = button("up", Color.WHITE, blue) {
            val number = chosen ?: who2.text.toString().trim().takeIf { t -> t.any { it.isDigit() } && t.none { it.isLetter() } }
            val text = joined(input.text.toString(), link)
            if (number == null) Toast.makeText(this, "Elige un destinatario".tr, Toast.LENGTH_SHORT).show()
            else if (text.isNotBlank()) {
                send(this, number, text)
                keyboard.hideSoftInputFromWindow(root.windowToken, 0)
                openChat(number)
            }
        }.apply { visibility = View.GONE }
        fun buttons() {
            val empty = input.text.isBlank() && link == null
            wave.visibility = if (empty) View.VISIBLE else View.GONE
            up.visibility = if (empty) View.GONE else View.VISIBLE
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = buttons()
        })
        field = input
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(field2).apply { cornerRadius = dp(22).toFloat() } }
        composerPreview(stack, input, null) { link = it; buttons() }
        val line = FrameLayout(this)
        line.addView(input, FrameLayout.LayoutParams(-1, -2))
        line.addView(wave, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.BOTTOM))
        line.addView(up, FrameLayout.LayoutParams(dp(42), dp(32), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(6); bottomMargin = dp(6)
        })
        stack.addView(line)
        bar.addView(stack, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(bar)

        shade.addView(panel, FrameLayout.LayoutParams(-1, -1))
        root.addView(shade)
        sheet = shade
        dismiss = { close() }
        insets(shade) { t, b ->
            (panel.layoutParams as FrameLayout.LayoutParams).topMargin = t + dp(10)
            panel.setPadding(0, 0, 0, b); panel.requestLayout()
        }
        panel.translationY = resources.displayMetrics.heightPixels.toFloat()
        panel.animate().translationY(0f).setDuration(300)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f))
            .withEndAction { who2.requestFocus(); keyboard.showSoftInput(who2, 0) }.start()
    }

    private fun load(where: String?, args: Array<String>?) = loadMessages(this, where, args)

    private fun markRead(thread: String, address: String) {
        val k = key(address)
        val pending = load(null, null).filter { !it.read && ("${it.thread}" == thread || key(it.address) == k) }
        if (pending.isNotEmpty()) try { contentResolver.update(Uri.parse("content://mms"), ContentValues().apply { put("read", 1) }, "thread_id=? AND read=0", arrayOf(thread)) } catch (_: Exception) {}
        val edit = prefs(this).edit()
        pending.groupBy { key(it.address) }.forEach { (number, msgs) -> edit.putLong("seen_$number", msgs.maxOf { it.date }) }
        edit.remove("unread_$k").apply()
        val value = ContentValues().apply { put(Sms.READ, 1); put(Sms.SEEN, 1) }
        (pending.map { "${it.thread}" } + thread).distinct().forEach {
            try { contentResolver.update(Sms.CONTENT_URI, value, "thread_id=? AND read=0", arrayOf(it)) } catch (_: Exception) {}
        }
        val nm = getSystemService(NotificationManager::class.java)
        (pending.map { it.address } + address).distinct().forEach { nm.cancel(it.hashCode()) }
    }

    private fun markUnread(m: Msg, date: Long) {
        val k = key(m.address)
        prefs(this).edit().putLong("seen_$k", date - 1).putLong("unread_$k", date).apply()
        try {
            contentResolver.update(Sms.CONTENT_URI, ContentValues().apply { put(Sms.READ, 0) },
                "thread_id=? AND date=?", arrayOf("${m.thread}", "$date"))
        } catch (_: Exception) {}
    }

    private fun loadOlder() {
        val view = scroll ?: return
        if (!hasOlder || loadingOlder || chat == null) return
        loadingOlder = true
        val target = chat
        view.postDelayed({
            loadingOlder = false
            if (view !== scroll || chat != target) return@postDelayed
            // Mantiene a la vista el mismo mensaje
            val fromEnd = view.getChildAt(0).height - view.scrollY
            limit += 60; fill()
            view.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    view.viewTreeObserver.removeOnPreDrawListener(this)
                    view.scrollTo(0, view.getChildAt(0).height - fromEnd)
                    return true
                }
            })
        }, 400)
    }

    private fun fill() {
        val box = list ?: return
        if (restore == null && chat != null && box.childCount > 0) restore = gapNow()
        box.removeAllViews()
        if (!messagesReady()) {
            val pins = if (chat == null && folder == 0) minOf(9, marked(this, "pins").size) else 0
            box.addView(Skeleton(this, dark, chat != null, 9, pins), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(if (chat != null) 12 else if (pins > 0) 0 else 50)
            })
            return
        }
        val to = chat
        val root = focus
        if (to != null && root != null) fillThread(box, root) else if (to != null) fillChat(box, to) else if (searching) fillSearch(box) else fillHome(box)
        val now = "$to|$searching|$query|$section|$folder"
        if (fillCount > 0 && (now != fillKey || box.childCount < fillCount)) {
            box.animate().cancel()
            box.alpha = 0.25f; box.translationY = dp(10).toFloat()
            box.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(soft3).start()
        }
        fillKey = now; fillCount = box.childCount
    }

    private fun addDays(n: Int) = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, n) }.timeInMillis
    private fun dayName(d: Long) = if (DateUtils.isToday(d)) "Hoy".tr
        else format(d, "EEE d MMM").replace(".", "").replaceFirstChar { it.uppercase() }
    private fun pretty(d: Long): String {
        val date = format(d, tx("EEE d 'de' MMM", "EEE, MMM d")).replace(".", "")
        val time = format(d, "h:mm a").replace(Regex("([ap])\\.[\\s\\u00a0\\u202f]*m\\."), "$1m")
        return "$date, $time"
    }

    // Los mensajes anteriores suben suavemente y el nuevo sale desde la barra de texto
    private fun rise(box: LinearLayout, first: Int, end: Int, before: Int) {
        box.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                box.viewTreeObserver.removeOnPreDrawListener(this)
                val view = scroll ?: return true
                view.scrollTo(0, maxOf(0, box.height + view.paddingTop + view.paddingBottom - view.height))
                if (riseShift < 0) riseShift = maxOf(0, view.scrollY - before)
                val views = (0 until box.childCount).map { box.getChildAt(it) }
                val curve = android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
                val elapsed = SystemClock.uptimeMillis() - riseStart
                fun step(t: Float) {
                    val rest = 1f - curve.getInterpolation(t)
                    views.forEachIndexed { i, child ->
                        if (i in first until end) {
                            val right = (child.layoutParams as LinearLayout.LayoutParams).gravity and Gravity.END == Gravity.END
                            child.pivotX = if (right) child.width.toFloat() else 0f
                            child.pivotY = child.height.toFloat()
                            child.translationY = maxOf(riseShift, dp(44)) * rest
                            child.alpha = minOf(1f, t * 2.5f)
                            child.scaleX = 1f - 0.12f * rest; child.scaleY = child.scaleX
                        } else child.translationY = riseShift * rest
                    }
                    redraw()
                }
                step(minOf(1f, elapsed / 380f))
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 380; interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { step(it.animatedValue as Float) }
                    start()
                    currentPlayTime = minOf(380L, elapsed)
                }
                return true
            }
        })
    }

    // Texto sin la dirección cuando ya se muestra la vista previa (solo al principio o al final)
    // Responder abre el hilo del mensaje
    private fun startReply(m: Msg) = showThread(threadOf(m), true)

    // Mensaje original seguido de todas sus respuestas
    private fun threadOf(m: Msg): List<Msg> {
        val all = load("thread_id=?", arrayOf(m.thread.toString())).asReversed()
        val parents = parentsOf(all)
        fun rootOf(x: Msg): Msg {
            var r = x
            while (true) r = parents[r.date]?.takeIf { it.date < r.date } ?: return r
        }
        val root = rootOf(all.firstOrNull { it.date == m.date } ?: m)
        return listOf(root) + all.filter { it.date != root.date && rootOf(it).date == root.date }
    }

    // Foto de la otra persona a la izquierda, alineada abajo
    private fun withFace(view: View, address: String) = LinearLayout(this).apply {
        gravity = Gravity.BOTTOM
        addView(avatar(address, 28), LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(8) })
        addView(view, LinearLayout.LayoutParams(-2, -2))
    }

    private var focus: Msg? = null // mensaje original del hilo abierto
    private var focusChat: String? = null
    private var focusShot: Bitmap? = null

    // El hilo usa la misma cabecera y barra del chat: solo cambian los mensajes y el fondo
    private fun showThread(messages: List<Msg>, keyboard: Boolean = true) {
        val to = chat ?: return
        val first = messages.firstOrNull() ?: return
        closeProfile()
        if (focus == null) { focusShot = blurredChat(); backGap = gapNow() }
        restore = 0
        focus = first; focusChat = to
        replying = to to quoteOf(first.body)
        show()
        if (keyboard) field?.let { f -> f.postDelayed({
            f.requestFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(f, 0)
        }, 300) }
    }

    private fun threadCaption(text: String): String {
        val root = focus ?: return text
        val out = "↪ “${quoteOf(root.body)}”\n${text.ifEmpty { "📷" }}"
        prefs(this).edit().putLong("up_${root.thread}_${out.hashCode()}", root.date).apply()
        return out
    }

    // Mensaje al que responde cada respuesta: el elegido aquí o, si no, el último con ese texto
    private fun parentsOf(all: List<Msg>): HashMap<Long, Msg> {
        val saved = prefs(this)
        val dates = all.associateBy { it.date }
        val latest = HashMap<String, Msg>()
        val parents = HashMap<Long, Msg>()
        all.forEach { x ->
            answerParts(x.body)?.let { (quote, _) ->
                val chosen = dates[saved.getLong("up_${x.thread}_${x.body.hashCode()}", 0L)]?.takeIf { it.date < x.date }
                (chosen ?: latest[quote])?.let { parents[x.date] = it }
            }
            latest[quoteOf(x.body)] = x
        }
        return parents
    }

    private fun closeThread() {
        focus = null; focusShot = null; replying = null
        restore = backGap
        show()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    // Promedia cada punto con sus vecinos, primero por filas y luego por columnas
    private fun boxBlur(b: Bitmap, r: Int) {
        val w = b.width; val h = b.height
        val a = IntArray(w * h); val c = IntArray(w * h)
        b.getPixels(a, 0, w, 0, 0, w, h)
        fun pass(from: IntArray, to: IntArray, lines: Int, length: Int, step: Int, next: Int) {
            for (l in 0 until lines) {
                var red = 0; var green = 0; var blue = 0
                fun add(i: Int, sign: Int) {
                    val p = from[l * next + i.coerceIn(0, length - 1) * step]
                    red += sign * Color.red(p); green += sign * Color.green(p); blue += sign * Color.blue(p)
                }
                for (i in -r..r) add(i, 1)
                val n = 2 * r + 1
                for (i in 0 until length) {
                    to[l * next + i * step] = Color.rgb(red / n, green / n, blue / n)
                    add(i + r + 1, 1); add(i - r, -1)
                }
            }
        }
        pass(a, c, h, w, 1, w)
        pass(c, a, w, h, w, 1)
        b.setPixels(a, 0, w, 0, 0, w, h)
    }

    // Foto reducida y desenfocada del chat
    private fun blurredChat(): Bitmap? = try {
        val view = scroll!!
        val w = view.width; val h = view.height
        val small = Bitmap.createBitmap(w / 8, h / 8, Bitmap.Config.ARGB_8888)
        Canvas(small).apply {
            drawColor(bg)
            Fondos.drawable(this@MainActivity, key(chat!!), dark)?.apply { setBounds(0, 0, width, height) }?.draw(this)
            scale(1f / 8, 1f / 8)
            translate(0f, -view.scrollY.toFloat())
            try { list!!.draw(this) } catch (e: Exception) {}
        }
        repeat(3) { boxBlur(small, 5) }
        val soft = Bitmap.createScaledBitmap(small, w / 3, h / 3, true)
        Canvas(soft).drawColor(if (dark) Color.argb(140, 0, 0, 0) else Color.argb(160, 255, 255, 255))
        soft
    } catch (e: Exception) { null }

    private fun fillThread(box: LinearLayout, root: Msg) {
        hasOlder = false
        box.gravity = Gravity.BOTTOM
        var last = 0L
        threadOf(root).forEach { m ->
            val mine = m.type != Sms.MESSAGE_TYPE_INBOX
            val side = if (mine) Gravity.END else Gravity.START
            if (m.date - last > DateUtils.HOUR_IN_MILLIS) box.addView(label("", 13f).apply {
                text = stamp(m.date); gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6))
            })
            last = m.date
            val said = plainBody(m.body)
            val auto = mine || who(m.address).name != m.address
            val url = Links.first(said)
            val text = caption(said, url, auto)
            val card = url?.let { linkCard(it, mine, true, auto) }
            val onlyLink = card != null && (text.isEmpty() || said.trim() == url)
            val big = m.image == null && jumbo(text)
            val bubble = label(text, if (big) 48f else 17f, if (mine) Color.WHITE else fg).apply {
                if (!big) background = skin(mine, true)
                if (big) setPadding(dp(4), 0, dp(4), 0)
                else setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4
            }
            if (card != null && !onlyLink) bubble.background = skin(mine, false)
            Efectos.show(bubble, m, text)
            card?.setOnLongClickListener { actions(m); true }
            val special = rich(m, chat ?: m.address, said, text)
            val shown: View = special ?: if (onlyLink) card!! else if (m.image != null) photoBubble(m, bubble) else bubble
            shown.setOnLongClickListener { actions(m); true }
            val placed = withReaction(shown, m, mine)
            box.addView(if (mine || !showFaces()) placed else withFace(placed, m.address), LinearLayout.LayoutParams(-2, -2).apply {
                gravity = side; leftMargin = dp(if (mine || !showFaces()) 10 else 4); rightMargin = dp(10); topMargin = dp(8)
            })
            if (card != null && !onlyLink) box.addView(card, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = side; leftMargin = dp(10); rightMargin = dp(10); topMargin = dp(2)
            })
            if (mine && (m.type == Sms.MESSAGE_TYPE_FAILED || m.type == Sms.MESSAGE_TYPE_OUTBOX))
                box.addView(label(if (m.type == Sms.MESSAGE_TYPE_FAILED) "No enviado".tr else "Enviando…".tr, 11f,
                    if (m.type == Sms.MESSAGE_TYPE_FAILED) Color.RED else dim).apply {
                    gravity = Gravity.END; setPadding(0, 0, dp(18), 0)
                })
        }
        hold(restore ?: 0); restore = null
    }

    private val stickerSizes = HashMap<String, Boolean>()

    // Solo las fotos y videos normales entran en el carrusel
    private fun stackable(m: Msg): Boolean {
        val uri = m.image ?: return false
        if (uri.endsWith("#audio") || answerParts(m.body) != null || Lugar.find(m.body) != null) return false
        if (m.type != Sms.MESSAGE_TYPE_INBOX && m.type != Sms.MESSAGE_TYPE_SENT) return false
        return uri.endsWith("#video") || !stickerSizes.getOrPut(uri) {
            try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(Uri.parse(uri))!!.use { BitmapFactory.decodeStream(it, null, o) }
                o.outWidth == 320 || o.outMimeType == "image/gif" || Packs.isSize(o.outWidth, o.outHeight) // los GIF van sueltos
            } catch (e: Exception) { false }
        }
    }

    private fun photoStack(group: List<Msg>): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val mine = group[0].type != Sms.MESSAGE_TYPE_INBOX
        val side = if (mine) Gravity.END else Gravity.START
        val uris = group.map { it.image!! }
        val videos = uris.count { it.endsWith("#video") }
        val name = when (videos) { 0 -> "fotos"; uris.size -> "videos"; else -> "elementos" }
        val title = LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { photoGrid(uris) }
        }
        title.addView(Icon(this@MainActivity, "grid", blue), LinearLayout.LayoutParams(sp(24), sp(24)))
        title.addView(bold("${uris.size} $name", 14f).apply { setTextColor(blue); setPadding(dp(5), 0, 0, 0) })
        addView(title, LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
        addView(PhotoStack(this@MainActivity, uris, mine, soft, { view(uris[it]) }, { actions(group[it]) }),
            LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
        group.filter { it.body != PHOTO_TEXT && it.body != VIDEO_TEXT && it.body.isNotBlank() }.forEach { m ->
            addView(label(m.body, 17f, if (mine) Color.WHITE else fg).apply {
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4
                background = skin(mine, true)
                setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                setOnLongClickListener { actions(m); true }
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = side; topMargin = dp(3) })
        }
    }

    // Todas las fotos del grupo en cuadrícula
    private fun photoGrid(uris: List<String>) {
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(6), dp(12), dp(6), dp(12))
        }
        column.addView(bold(tx("‹  Atrás", "‹  Back"), 17f).apply {
            setTextColor(blue); setPadding(dp(10), dp(8), dp(10), dp(14)); setOnClickListener { dialog.dismiss() }
        })
        val cell = (resources.displayMetrics.widthPixels - dp(24)) / 2
        uris.chunked(2).forEach { pair ->
            val row = LinearLayout(this)
            pair.forEach { uri ->
                val image = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(soft)
                    setOnClickListener { view(uri) }
                    if (Build.VERSION.SDK_INT >= 29) setOnLongClickListener { saveMedia(uri); true }
                }
                showPicture(image, uri) {}
                row.addView(image, LinearLayout.LayoutParams(cell, cell * 4 / 3).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            column.addView(row)
        }
        dialog.setContentView(ScrollView(this).apply { setBackgroundColor(bg); fitsSystemWindows = true; addView(column) })
        dialog.window?.setWindowAnimations(R.style.Suave)
        dialog.show()
        BarraTexto.watch(dialog.window?.decorView)
    }

    private fun caption(body: String, url: String?, hide: Boolean): String {
        if (url == null || !hide) return body
        val t = body.trim()
        return when {
            t.startsWith(url) -> t.removePrefix(url).trim()
            t.endsWith(url) -> t.removeSuffix(url).trim()
            else -> body
        }
    }

    private fun mutedNote(to: String) = LinearLayout(this).apply {
        val tone = if (dark) Color.argb(215, 255, 255, 255) else dim
        gravity = Gravity.CENTER; setPadding(dp(16), dp(16), dp(16), dp(10))
        val text = SpannableStringBuilder(tx("\u263E  ${who(to).name} tiene las notificaciones silenciadas", "\u263E  ${who(to).name} has notifications silenced"))
        text.setSpan(CapSpan(context, "moon", 1.25f), 0, 1, 0)
        addView(label("", 13f, tone).apply { this.text = text; this.gravity = Gravity.CENTER })
    }

    private fun fillLater(box: LinearLayout, to: String) {
        // El aviso de seguridad del Check In queda programado, pero no se muestra como mensaje
        val items = Later.all(this).filter { key(it.to) == key(to) && !it.text.startsWith("⚠️ Check In:") }
            .sortedBy { it.at }
        items.forEachIndexed { i, item ->
            fun menu() {
                iosAlert(this, dark, "Enviar más tarde".tr, null, listOf(
                    Choice("Editar hora o texto".tr) { scheduler?.invoke(item) },
                    Choice("Enviar ahora".tr) { Later.remove(this, item.id); send(this, item.to, item.text); fill() },
                    Choice("Eliminar".tr, Color.rgb(255, 69, 58)) { confirmDelete("Eliminar mensaje".tr) { Later.remove(this, item.id); fill() } },
                    Choice("Cancelar".tr)))
            }
            if (i == 0 || items[i - 1].at / 60000 != item.at / 60000) {
                box.addView(label("Enviar más tarde".tr, 12f, dim).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
                })
                val text = SpannableStringBuilder(tx("${pretty(item.at)}  Editar", "${pretty(item.at)}  Edit"))
                val start = text.length - 6
                text.setSpan(ForegroundColorSpan(blue), start, text.length, 0)
                text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, 0)
                box.addView(label("", 12f, dim).apply {
                    this.text = text; gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(8))
                    setOnClickListener { menu() }
                })
            }
            val tail = i == items.lastIndex || items[i + 1].at / 60000 != item.at / 60000
            val emoji = jumbo(Efectos.clean(item.text))
            val bubble = label(Efectos.clean(item.text), if (emoji) 48f else 17f, blue).apply {
                if (!emoji) background = Bubble(blue, true, tail, resources.displayMetrics.density, true)
                setPadding(dp(14), dp(8), dp(20), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4
                setOnClickListener { menu() }
            }
            Efectos.restyle(bubble, item.text)
            box.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END; rightMargin = dp(10); topMargin = dp(2); bottomMargin = dp(if (tail) 6 else 0)
            })
        }
    }

    // Mensajes sin leer en las demás conversaciones (sin no deseados ni eliminados)
    private fun updateBadge(thread: String) {
        val others = load("type=1 AND thread_id!=?", arrayOf(thread)).count { !it.read && folderOf(it) == 0 }
        badge?.apply {
            text = if (others > 999) "999+" else others.toString()
            visibility = if (others > 0) View.VISIBLE else View.GONE
            contentDescription = tx("$others sin leer", "$others unread")
            // Más cifras: el contador se acerca a la flecha y la cápsula crece
            val digits = text.length
            (layoutParams as LinearLayout.LayoutParams).apply {
                leftMargin = dp(if (digits == 1) -9 else if (digits == 2) -11 else -13)
                rightMargin = dp(if (digits == 1) 16 else if (digits == 2) 13 else 10)
            }
            requestLayout()
        }
    }

    private fun folderName() = listOf("Mensajes".tr, "No deseados", "Eliminados", tx("Desconocidos", "Unknown"))[folder]

    private fun folderOf(m: Msg): Int {
        val k = key(m.address)
        return when {
            m.date <= prefs(this).getLong("del_$k", 0L) -> 2
            k in marked(this, "junk") -> 1
            prefs(this).getBoolean("unknown", false) && unknownSender(m) -> 3
            else -> 0
        }
    }

    private fun fillHome(box: LinearLayout) {
        val pins = marked(this, "pins")
        if (folder != 0 || pins.isEmpty())
            box.addView(bold(folderName(), 34f).apply {
                setPadding(dp(16), 0, dp(16), dp(6)); includeFontPadding = false; visibility = View.INVISIBLE
            })
        if (folder == 2) {
            fillBin(this, box, dark, binChosen, { who(it).name }, { avatar(it, 48) }) { fill() }
            return
        }
        val all = load(null, null)
        val unread = all.filter { !it.read }.map { it.thread }.toSet()
        // Sin leer que están ocultos en "No deseados".tr
        val hidden = all.count { !it.read && (folderOf(it) == 1 || folderOf(it) == 3) }
        filterBadge?.apply {
            text = if (hidden > 999) "999+" else hidden.toString()
            visibility = if (hidden > 0) View.VISIBLE else View.GONE
        }
        val talks = all.distinctBy { it.thread }.filter { (if (folder == 3) unknownSender(it) && folderOf(it).let { f -> f == 0 || f == 3 } else folderOf(it) == folder) && (!onlyUnread || it.thread in unread) }
        val pinOrder = savedOrder("pinOrder")
        val pinned = if (folder == 0) talks.filter { key(it.address) in pins }
            .sortedBy { val i = pinOrder.indexOf(key(it.address)); if (i < 0) pinOrder.size else i } else emptyList()
        // Orden manual de la lista: un mensaje nuevo (o un chat sin posición) vuelve a subir arriba
        val talkOrder = savedOrder("talkOrder")
        val orderedAt = prefs(this).getLong("talkOrderAt", 0L)
        val rest = talks.filter { it !in pinned }.let { list ->
            if (folder != 0) list
            else list.sortedBy { if (it.date > orderedAt) -1 else talkOrder.indexOf(key(it.address)) }
        }
        val cells = ArrayList<View>()
        val rows = ArrayList<View>()

        val width = resources.displayMetrics.widthPixels / 3
        val grid = GridLayout(this).apply { columnCount = 3; clipChildren = false; clipToPadding = false }
        pinned.forEach { m ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(10))
            }
            val face = FrameLayout(this)
            face.addView(avatar(m.address, 92), FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER))
            if (editing) face.addView(Icon(this, "minus", Color.WHITE).apply {
                background = round(Color.rgb(120, 120, 128))
            }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.START).apply { leftMargin = dp(2); topMargin = dp(2) })
            val fresh = all.firstOrNull { it.thread == m.thread && !it.read && it.type == Sms.MESSAGE_TYPE_INBOX }
            if (fresh != null && !editing) {
                val reaction = tapback(fresh.body)
                val preview = reaction ?: shortText(fresh.body)
                val emoji = reaction != null || (preview.length <= 8 && preview.none { it.isLetterOrDigit() })
                face.addView(label(preview, if (emoji) 20f else 12f).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                    maxWidth = minOf(width - dp(10), dp(110)); elevation = dp(6).toFloat()
                    background = round(if (dark) Color.rgb(58, 58, 61) else Color.WHITE).apply { cornerRadius = dp(17).toFloat() }
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or (if (emoji) Gravity.END else Gravity.CENTER_HORIZONTAL)))
            }
            cell.addView(face, LinearLayout.LayoutParams(minOf(width, dp(116)), dp(100)))
            val name = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(6), dp(2), dp(6), 0) }
            if (m.thread in unread) name.addView(unreadDot(), LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(5) })
            name.addView(label(who(m.address).name, 13f, if (m.thread in unread) fg else dim).apply {
                if (m.thread in unread) typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = width - dp(30)
            })
            cell.addView(name, LinearLayout.LayoutParams(-1, -2))
            cell.setOnClickListener { if (editing) { toggle(this, "pins", key(m.address)); show() } else openChat(m.address) }
            if (!editing) cell.setOnLongClickListener { talkMenu(it, m); true }
            cells.add(cell)
            grid.addView(cell, ViewGroup.LayoutParams(width, -2))
        }
        if (pinned.isNotEmpty()) box.addView(grid)
        if (editing) {
            box.clipChildren = false
            dragSort(cells, true) { order -> saveOrder("pinOrder", order.map { key(pinned[it].address) }) }
        }

        rest.forEach { m ->
            val row = LinearLayout(this)
            row.setOnClickListener { if (editing) { pin(m); show() } else openChat(m.address) }
            if (!editing) row.setOnLongClickListener { talkMenu(it, m); true }
            val dot = View(this)
            if (m.thread in unread) dot.background = unreadDot().background
            row.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                leftMargin = dp(3); rightMargin = dp(3); gravity = Gravity.CENTER_VERTICAL
            })
            row.addView(avatar(m.address, 48), LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_VERTICAL })
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(9), dp(16), 0) }
            val head = LinearLayout(this)
            head.addView(bold(who(m.address).name, 17f).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, -2, 1f))
            if (!editing) {
                head.addView(label(if (DateUtils.isToday(m.date)) format(m.date, "h:mm a") else day(m.date), 15f, dim))
                head.addView(Icon(this, "chev", dim), LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    gravity = Gravity.CENTER_VERTICAL; rightMargin = -dp(7)
                })
            }
            col.addView(head)
            // Sin leer: el texto va claro y en negrita
            val new = m.thread in unread
            val text = label(shortText(m.body), 15f, if (new) fg else dim).apply {
                setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END
                if (new) typeface = Typeface.DEFAULT_BOLD
            }
            val under = LinearLayout(this).apply { clipChildren = false }
            under.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            // Centrada bajo la flecha ">"
            if (!editing && prefs(this).getBoolean("mute_" + key(m.address), false)) {
                col.clipChildren = false; col.clipToPadding = false
                under.addView(Icon(this, "bellfill", dim), LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    rightMargin = -dp(10)
                })
            }
            col.addView(under)
            col.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(9) })
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
            if (editing) {
                col.setPadding(0, dp(9), dp(14), 0)
                row.addView(button("pushpin", Color.WHITE, Color.rgb(255, 204, 0)) { pin(m); show() },
                    LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER_VERTICAL; rightMargin = dp(16) })
            }
            rows.add(row)
            box.addView(if (editing || folder == 2) row else swipe(row, m, m.thread in unread))
        }
        if (editing && !onlyUnread) dragSort(rows, false) { order ->
            prefs(this).edit().putLong("talkOrderAt", System.currentTimeMillis()).apply()
            saveOrder("talkOrder", order.map { key(rest[it].address) })
        }
        if (talks.isEmpty()) box.addView(label("No hay conversaciones".tr, 16f, dim).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(60), 0, 0)
        })
    }

    private fun savedOrder(name: String) = prefs(this).getString(name, "")!!.split("\n").filter { it.isNotEmpty() }

    private fun saveOrder(name: String, keys: List<String>) {
        prefs(this).edit().putString(name, (keys + savedOrder(name).filter { it !in keys }).joinToString("\n")).apply()
    }

    // Mantener presionado y arrastrar para cambiar de posición (cuadrícula de fijados o lista)
    private fun dragSort(views: List<View>, grid: Boolean, done: (List<Int>) -> Unit) {
        val scroller = scroll ?: return
        val ease = android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
        views.forEachIndexed { from, view ->
            var dragging = false
            var fingerX = 0f
            var fingerY = 0f
            var startX = 0f
            var startY = 0f
            var startScroll = 0
            var to = from
            var order = views.indices.toList()

            // Posición que ocupa cada vista con un orden dado
            fun spots(list: List<Int>): Map<Int, Pair<Float, Float>> {
                if (grid) return list.mapIndexed { slot, i -> i to (views[slot].left.toFloat() to views[slot].top.toFloat()) }.toMap()
                var y = views[0].top.toFloat()
                return list.associateWith { i -> (views[i].left.toFloat() to y).also { y += views[i].height } }
            }

            fun follow() {
                val dx = if (grid) fingerX - startX else 0f
                val dy = fingerY - startY + scroller.scrollY - startScroll
                view.translationX = dx; view.translationY = dy
                val x = view.left + dx + view.width / 2f
                val y = view.top + dy + view.height / 2f
                val next = if (grid) views.indices.minByOrNull {
                    Math.hypot((views[it].left + views[it].width / 2f - x).toDouble(), (views[it].top + views[it].height / 2f - y).toDouble())
                }!! else views.indices.count { it != from && views[it].top + views[it].height / 2f < y }
                if (next == to) return
                to = next
                order = views.indices.filter { it != from }.toMutableList().apply { add(to, from) }
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                val place = spots(order)
                views.forEachIndexed { i, other ->
                    if (i != from) other.animate().translationX(place[i]!!.first - other.left)
                        .translationY(place[i]!!.second - other.top).setDuration(220).setInterpolator(ease).start()
                }
            }
            // Desplaza la pantalla cuando el dedo llega al borde
            val edge = object : Runnable {
                override fun run() {
                    if (!dragging || !view.isAttachedToWindow) return
                    val spot = IntArray(2)
                    scroller.getLocationOnScreen(spot)
                    val step = if (fingerY < spot[1] + dp(130)) -dp(6)
                        else if (fingerY > spot[1] + scroller.height - dp(110)) dp(6) else 0
                    if (step != 0 && scroller.canScrollVertically(step)) { scroller.scrollBy(0, step); follow() }
                    view.postOnAnimation(this)
                }
            }
            view.setOnLongClickListener {
                dragging = true; to = from; order = views.indices.toList()
                startX = fingerX; startY = fingerY; startScroll = scroller.scrollY
                view.parent.requestDisallowInterceptTouchEvent(true)
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                if (!grid) view.background = round(soft).apply { cornerRadius = dp(18).toFloat() }
                view.translationZ = dp(8).toFloat()
                view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(160).setInterpolator(ease).start()
                view.postOnAnimation(edge)
                true
            }
            view.setOnTouchListener { _, e ->
                fingerX = e.rawX; fingerY = e.rawY
                if (!dragging) false else {
                    if (e.actionMasked == MotionEvent.ACTION_MOVE) follow()
                    else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                        dragging = false
                        view.isPressed = false
                        val end = spots(order)[from]!!
                        view.animate().translationX(end.first - view.left).translationY(end.second - view.top)
                            .scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(ease)
                            .withEndAction { done(order); fill() }.start()
                    }
                    true
                }
            }
        }
    }

    private fun unreadDot() = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(blue) }
    }

    // Reacciones que llegan como texto (Loved “…”, Le gustó “…”)
    private fun tapback(body: String): String? {
        val quote = "\\s*[“\"«]"
        listOf("Loved" to "❤️", "Liked" to "👍", "Disliked" to "👎", "Laughed at" to "😂", "Emphasized" to "‼️",
            "Questioned" to "❓", "Le encantó" to "❤️", "Le gustó" to "👍", "No le gustó" to "👎", "Se rio de" to "😂",
            "Se rió de" to "😂", "Destacó" to "‼️", "Cuestionó" to "❓").forEach { (word, emoji) ->
            if (Regex("^$word$quote").containsMatchIn(body)) return emoji
        }
        return Regex("^(?:Reacted|Reaccionó con) (\\S+) (?:to|a)$quote").find(body)?.groupValues?.get(1)
    }

    private fun swipe(row: View, m: Msg, unread: Boolean): View {
        val view = SwipeRow(this, row, if (dark) Color.rgb(44, 44, 46) else Color.rgb(229, 229, 234))
        val k = key(m.address)
        fun add(side: LinearLayout, icon: String, color: Int, w: Int, h: Int, text: String, run: () -> Unit) {
            val button = FrameLayout(this).apply {
                background = round(color); contentDescription = text
                setOnClickListener { view.settle(0f) { run(); fill() } }
                tag = SwipeRow.Action(dp(w), side === view.leading) { run(); fill() }
            }
            button.addView(Icon(this, icon, Color.WHITE), FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            side.addView(button, LinearLayout.LayoutParams(dp(w), dp(h)).apply { leftMargin = dp(5); rightMargin = dp(5) })
        }
        view.leading.setPadding(dp(5), 0, dp(3), 0)
        view.trailing.setPadding(dp(3), 0, dp(5), 0)

        val incoming = load("thread_id=? AND type=1", arrayOf("${m.thread}")).firstOrNull()
        if (unread || incoming != null)
            add(view.leading, if (unread) "bubblefill" else "message_badge_filled_fill", blue, 52, 52,
                if (unread) "Marcar como leído".tr else "Marcar como no leído".tr) {
                if (unread) markRead("${m.thread}", m.address) else markUnread(incoming!!, incoming.date)
            }
        val muted = prefs(this).getBoolean("mute_$k", false)
        add(view.trailing, if (muted) "bellon" else "bellfill", Color.rgb(97, 85, 245), 54, 45,
            if (muted) "Mostrar alertas".tr else "Ocultar alertas".tr) { prefs(this).edit().putBoolean("mute_$k", !muted).apply() }
        add(view.trailing, "trashfill", Color.rgb(255, 56, 60), 54, 45, "Eliminar chat".tr) {
            confirmDelete("Eliminar chat".tr) { prefs(this).edit().putLong("del_$k", m.date).apply(); fill() }
        }
        return view
    }

    private fun pin(m: Msg) {
        val k = key(m.address)
        if (k !in marked(this, "pins") && marked(this, "pins").size >= 9)
            Toast.makeText(this, "Máximo 9 fijados".tr, Toast.LENGTH_SHORT).show()
        else toggle(this, "pins", k)
    }

    private class Item(val icon: String?, val text: String, val color: Int?, val checked: Boolean = false,
        val section: Boolean = false, val run: (() -> Unit)? = null)

    private fun menu(anchor: View, items: List<Item?>, host: FrameLayout? = null, behind: View? = null,
        width: Int = 250, inset: Int = 0) {
        val screen = host ?: stage ?: return
        val source = behind ?: list ?: return
        val fromBottom = host != null // sale de un botón abajo a la izquierda
        val shade = FrameLayout(this).apply { tag = "menu" }
        val card = Glass(this, source, dark, 0, 32).apply { strength = BLUR_PANEL }
        var fromX = 0.3f
        var fromY = 0.2f
        var leaving = false
        val hide: () -> Unit = {
            if (!leaving) {
                leaving = true
                anchor.animate().alpha(1f).setStartDelay(100).setDuration(140).start()
                card.animate().scaleX(fromX).scaleY(fromY).alpha(0f).setDuration(220)
                    .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f))
                    .setUpdateListener { card.invalidate() }
                    .withEndAction { screen.removeView(shade) }.start()
            }
        }
        shade.setOnClickListener { hide() }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(inset), dp(8), dp(inset), dp(8)) }
        items.forEach { item ->
            if (item == null) {
                col.addView(View(this).apply { setBackgroundColor(Color.argb(80, 140, 140, 145)) },
                    LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(20), dp(6), dp(20), dp(6)) })
                return@forEach
            }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0)
                item.run?.let { run -> setOnClickListener { hide(); run() } }
            }
            val section = item.section || item.run == null
            fun check() = Icon(this, "check", fg).apply { visibility = if (item.checked) View.VISIBLE else View.INVISIBLE }
            fun checkSize() = LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = -dp(4); rightMargin = -dp(4) }
            if (!section) row.addView(check(), checkSize())
            if (item.icon != null) row.addView(Icon(this, item.icon, item.color ?: fg),
                LinearLayout.LayoutParams(dp(34), dp(34)).apply { if (section) leftMargin = -dp(1) })
            row.addView(label(item.text, if (item.run == null) 14f else 17f, item.color ?: fg).apply {
                setPadding(dp(if (section && item.icon == null) 4 else 8), 0, 0, 0); isSingleLine = '\n' !in item.text
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (section && item.checked) row.addView(check(), checkSize())
            col.addView(row, LinearLayout.LayoutParams(-1, dp(if ('\n' in item.text) 58 else 46)))
        }
        card.addView(col, FrameLayout.LayoutParams(-1, -2))
        val at = IntArray(2); val base = IntArray(2)
        anchor.getLocationInWindow(at); screen.getLocationInWindow(base)
        val height = dp(items.filterNotNull().size * 46 + (items.size - items.filterNotNull().size) * 13 + 16 +
            items.count { it != null && '\n' in it.text } * 12)
        val y = if (fromBottom) maxOf(dp(40), at[1] - base[1] + anchor.height - height)
            else (at[1] - base[1]).coerceIn(dp(40), maxOf(dp(40), screen.height - height - dp(80)))
        shade.addView(card, FrameLayout.LayoutParams(dp(width), -2,
            Gravity.TOP or (if (fromBottom) Gravity.LEFT else Gravity.END)).apply {
            topMargin = y
            if (fromBottom) leftMargin = at[0] - base[0] else rightMargin = dp(16)
        })
        shade.elevation = dp(24).toFloat()
        shade.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { filterBadge?.alpha = 0f }
            override fun onViewDetachedFromWindow(v: View) { filterBadge?.alpha = 1f }
        })
        screen.addView(shade, FrameLayout.LayoutParams(-1, -1))
        fromX = (anchor.width / dp(width).toFloat()).coerceIn(0.15f, 1f)
        fromY = (anchor.height / height.toFloat()).coerceIn(0.1f, 1f)
        card.pivotX = if (fromBottom) 0f else dp(width).toFloat()
        card.pivotY = (at[1] - base[1] + anchor.height / 2 - y).coerceIn(0, height).toFloat()
        card.scaleX = fromX; card.scaleY = fromY; card.alpha = 0f; col.alpha = 0f
        anchor.animate().alpha(0f).setDuration(80).start()
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
            .setUpdateListener { card.invalidate() }.start()
        col.animate().alpha(1f).setStartDelay(90).setDuration(200).start()
    }

    private fun unknownSender(m: Msg) = who(m.address).name == m.address

    private fun filterMenu(anchor: View) {
        fun choose(n: Int, icon: String, text: String) =
            Item(icon, text, null, folder == n) { folder = n; editing = false; show() }
        val strangers = load(null, null).filter { !it.read && unknownSender(it) && folderOf(it).let { f -> f == 0 || f == 3 } }
            .distinctBy { it.thread }.size
        menu(anchor, listOf(choose(0, "bubbles", "Mensajes".tr),
            choose(3, "unknown", if (strangers > 0) tx("Desconocidos ($strangers)", "Unknown ($strangers)") else tx("Desconocidos", "Unknown")),
            choose(1, "junk", "No deseados".tr), choose(2, "trash", "Eliminados".tr), null,
            Item(null, "Filtrar por".tr, dim),
            Item("unread", "No leídos".tr, null, onlyUnread, true) { onlyUnread = !onlyUnread; show() }, null,
            Item(null, "Administrar filtros".tr, null, section = true) { manageFilters() }, null,
            Item(null, "Registrar mi número".tr, null, section = true) { Registro.open(this, dark) }))
    }

    private fun manageFilters() {
        var on = prefs(this).getBoolean("unknown", false)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(4), dp(8)) }
        row.addView(label("Filtrar remitentes desconocidos".tr, 16f), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Toggle(this, on, dark) { on = it }, LinearLayout.LayoutParams(dp(56), dp(32)))
        iosAlert(this, dark, "Administrar filtros".tr, row, listOf(
            Choice("Listo".tr, blue) { prefs(this).edit().putBoolean("unknown", on).apply(); show() }, Choice("Cancelar".tr)))
    }

    private fun tween(from: Float, to: Float, ms: Long, done: () -> Unit = {}, step: (Float) -> Unit) =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled) done() }
            })
            start()
        }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun talkMenu(anchor: View, m: Msg) {
        closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        val k = key(m.address)
        val red = Color.rgb(255, 69, 78)
        val where = folderOf(m)
        val msgs = load("thread_id=?", arrayOf("${m.thread}")).take(25).asReversed()

        // Medidas: de dónde sale la tarjeta y a dónde llega
        var statusTop = 0
        var navBottom = 0
        if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.let {
            statusTop = it.top; navBottom = it.bottom
        }
        val at = IntArray(2); val base = IntArray(2)
        anchor.getLocationInWindow(at); root.getLocationInWindow(base)
        val x0 = (at[0] - base[0]).toFloat(); val y0 = (at[1] - base[1]).toFloat()
        val from = RectF(x0, y0, x0 + anchor.width, y0 + anchor.height)
        val snapshot = Bitmap.createBitmap(maxOf(1, anchor.width), maxOf(1, anchor.height), Bitmap.Config.ARGB_8888)
        anchor.draw(Canvas(snapshot))

        val shade = FrameLayout(this)
        var closing = false
        var progress = 0f
        var anim: ValueAnimator? = null
        lateinit var close: (() -> Unit) -> Unit
        lateinit var enter: () -> Unit

        val chatBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(14), dp(12), dp(16)) }
        fun caption(t: CharSequence) = label("", 12f, dim).apply {
            text = t; gravity = Gravity.CENTER; includeFontPadding = false; setPadding(dp(8), dp(1), dp(8), dp(1))
        }
        chatBox.addView(caption(service(m.address)))
        val secure = LinearLayout(this).apply { gravity = Gravity.CENTER }
        secure.addView(Icon(this, "lock", dim, 29f), LinearLayout.LayoutParams(sp(16), sp(16)))
        secure.addView(label("Encrypted".tr, 12f, dim).apply { includeFontPadding = false; setPadding(dp(2), 0, 0, 0) })
        chatBox.addView(secure)
        msgs.firstOrNull()?.let {
            val d = day(it.date).replaceFirstChar { c -> c.uppercase() }
            val t = SpannableStringBuilder("$d ${format(it.date, "h:mm a")}").apply {
                setSpan(StyleSpan(Typeface.BOLD), 0, d.length, 0)
            }
            chatBox.addView(caption(t).apply { setPadding(dp(8), dp(18), dp(8), dp(8)) })
        }
        val incomingColor = if (dark) Color.rgb(58, 58, 61) else soft
        var grouped = 0
        msgs.forEachIndexed { i, x ->
            if (grouped > 0) { grouped--; return@forEachIndexed }
            val mine = x.type != Sms.MESSAGE_TYPE_INBOX
            val group = mutableListOf(x)
            if (stackable(x)) while (true) {
                val other = msgs.getOrNull(i + group.size) ?: break
                if (other.date - group.last().date > 2 * DateUtils.MINUTE_IN_MILLIS || other.type != x.type || !stackable(other)) break
                group.add(other)
            }
            grouped = group.size - 1
            val stacked = group.size > 1
            val next = msgs.getOrNull(i + group.size)
            val tail = next == null || (next.type != Sms.MESSAGE_TYPE_INBOX) != mine
            val said = plainBody(x.body)
            val link = Links.first(said)
            val text = caption(said, link, mine || who(m.address).name != m.address)
            val onlyLink = link != null && (text.isEmpty() || said.trim() == link)
            val special = if (stacked) null else rich(x, m.address, said, text)
            if (special != null) chatBox.addView(withReaction(still(special) { enter() }, x, mine), LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(2); bottomMargin = dp(if (tail) 5 else 0)
            })
            if (stacked) {
                val side = if (mine) Gravity.END else Gravity.START
                chatBox.addView(bold("${group.size} fotos", 13f).apply { setTextColor(blue); setPadding(dp(8), dp(4), dp(8), dp(2)) },
                    LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
                chatBox.addView(PhotoStack(this, group.map { it.image!! }, mine, soft, { enter() }, {}, 0.42f),
                    LinearLayout.LayoutParams(-2, -2).apply { gravity = side })
                group.filter { it.body != PHOTO_TEXT && it.body != VIDEO_TEXT }.forEach { one ->
                    chatBox.addView(label(one.body, 16f, if (mine) Color.WHITE else fg).apply {
                        background = Bubble(if (mine) blue else incomingColor, mine, true, resources.displayMetrics.density)
                        setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                        maxWidth = resources.displayMetrics.widthPixels * 2 / 3
                    }, LinearLayout.LayoutParams(-2, -2).apply { gravity = side; topMargin = dp(2) })
                }
            } else if (special == null && x.image != null && !x.image.endsWith("#audio")) {
                val video = x.image.endsWith("#video")
                val image = PhotoView(this, mine, tail, video, soft).apply { setOnClickListener { enter() } }
                chatBox.addView(image, LinearLayout.LayoutParams(dp(200), dp(160)).apply {
                    gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(2); bottomMargin = dp(if (tail) 5 else 0)
                })
                showPicture(image, x.image) { bitmap ->
                    image.sticker = bitmap.width == 320 && !video
                    val w = if (image.sticker) dp(120) else dp(200)
                    val h = (w.toFloat() * bitmap.height / bitmap.width).toInt().coerceIn(dp(90), dp(260))
                    image.layoutParams = image.layoutParams.apply { width = w; height = h }
                    if (!video && Packs.isSize(bitmap.width, bitmap.height)) {
                        image.sticker = true
                        image.layoutParams = image.layoutParams.apply { width = dp(120); height = dp(120) }
                    }
                    animateGif(image, x.image) { if (!Packs.isSize(bitmap.width, bitmap.height)) image.sticker = false }
                }
            }
            val audio = !stacked && x.image?.endsWith("#audio") == true
            if (audio) chatBox.addView(photoBubble(x, label(said, 16f, if (mine) Color.WHITE else fg).apply {
                background = Bubble(if (mine) blue else incomingColor, mine, tail, resources.displayMetrics.density)
                setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
            }), LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(2); bottomMargin = dp(if (tail) 5 else 0)
            })
            val words = special == null && !audio && (x.image == null || (x.body != PHOTO_TEXT && x.body != VIDEO_TEXT))
            val big = x.image == null && jumbo(text)
            if (!stacked && !onlyLink && words) chatBox.addView(withReaction(label(text, if (big) 46f else 16f, if (mine) Color.WHITE else fg).apply {
                if (!big) background = Bubble(if (mine) blue else incomingColor, mine, tail, resources.displayMetrics.density)
                if (big) setPadding(dp(4), 0, dp(4), 0)
                else setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 2 / 3; setOnClickListener { enter() }
            }.also { Efectos.show(it, x, text) }, x, mine), LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(2); bottomMargin = dp(if (tail) 5 else 0)
            })
            if (special == null && !stacked && link != null) {
                val auto = mine || who(m.address).name != m.address
                val card = linkCard(link, mine, tail, auto)
                if (auto) card.setOnClickListener { enter() }
                chatBox.addView(if (onlyLink) withReaction(card, x, mine) else card, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = if (mine) Gravity.END else Gravity.START; topMargin = dp(2); bottomMargin = dp(if (tail) 5 else 0)
                })
            }
            if (mine && next == null) chatBox.addView(label(when (x.type) {
                Sms.MESSAGE_TYPE_FAILED -> "No enviado".tr
                Sms.MESSAGE_TYPE_OUTBOX -> "Enviando…".tr
                else -> "Enviado".tr
            }, 12f, dim).apply {
                gravity = Gravity.END; typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, dp(18), 0)
            })
        }
        if (prefs(this).getBoolean("mute_$k", false)) chatBox.addView(mutedNote(m.address))
        if ((where == 0 || where == 3) && who(m.address).name == m.address) {
            chatBox.addView(caption("Si no esperabas este mensaje de un remitente desconocido, puede ser spam.".tr).apply {
                setPadding(dp(8), dp(22), dp(8), dp(10))
            })
            chatBox.addView(label("Marcar como spam".tr, 14f, blue).apply {
                typeface = Typeface.DEFAULT_BOLD
                background = round(incomingColor); setPadding(dp(18), dp(7), dp(18), dp(7))
                setOnClickListener { close { toggle(this@MainActivity, "junk", k); show() } }
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        chatBox.setOnClickListener { enter() }
        val preview = ScrollView(this).apply {
            addView(chatBox); isFillViewport = true; isVerticalScrollBarEnabled = false
        }

        val menuCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(12), dp(20), dp(12))
            background = LiquidGlass(resources.displayMetrics.density, dark, 34, blur = BLUR_PANEL)
            isClickable = true
        }
        fun item(icon: String, text: String, color: Int, run: () -> Unit) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setOnClickListener { close(run) }
            }
            row.addView(Icon(this, icon, color), LinearLayout.LayoutParams(dp(36), dp(36)))
            row.addView(label(text, 17f, color).apply { setPadding(dp(14), 0, 0, 0) })
            menuCard.addView(row, LinearLayout.LayoutParams(-1, dp(44)))
        }
        if (where == 2) {
            item("bubbles", "Recuperar".tr, fg) { prefs(this).edit().remove("del_$k").apply(); show() }
            item("trash", "Borrar para siempre".tr, red) {
                confirmDelete("Borrar para siempre".tr) {
                    contentResolver.delete(Uri.parse("content://mms-sms/conversations/${m.thread}"), null, null)
                    prefs(this).edit().remove("del_$k").apply(); show()
                }
            }
        } else {
            val unread = load("thread_id=?", arrayOf("${m.thread}")).any { !it.read }
            val incoming = msgs.lastOrNull { it.type == Sms.MESSAGE_TYPE_INBOX }
            val muted = prefs(this).getBoolean("mute_$k", false)
            item(if (k in marked(this, "pins")) "pinoff" else "pin", if (k in marked(this, "pins")) "Dejar de fijar".tr else "Fijar".tr, fg) { pin(m); show() }
            if (unread || incoming != null) item(if (unread) "message" else "unread", if (unread) "Marcar como leído".tr else "Marcar como no leído".tr, fg) {
                if (unread) markRead("${m.thread}", m.address) else markUnread(incoming!!, incoming.date)
                show()
            }
            item(if (muted) "bell" else "belloff", if (muted) "Mostrar alertas".tr else "Ocultar alertas".tr, fg) {
                prefs(this).edit().putBoolean("mute_$k", !muted).apply(); fill()
            }
            if (k in marked(this, "junk")) item("junk", "Quitar de No deseados".tr, fg) { toggle(this, "junk", k); show() }
            item("trash", "Eliminar".tr, red) {
                confirmDelete("Eliminar chat".tr) { prefs(this).edit().putLong("del_$k", m.date).apply(); show() }
            }
        }

        val menuHeight = menuCard.childCount * dp(44) + dp(24)
        val side = dp(16).toFloat()
        val cardTop = (statusTop + dp(16)).toFloat()
        val cardBottom = maxOf(cardTop + dp(160), (root.height - navBottom - dp(28) - menuHeight - dp(16)).toFloat())
        val to = RectF(side, cardTop, root.width - side, cardBottom)

        val card = Card(this)
        card.wall = Fondos.drawable(this, k, dark)
        card.addView(preview, FrameLayout.LayoutParams(to.width().toInt(), to.height().toInt()))
        val ghost = ImageView(this).apply { setImageBitmap(snapshot); scaleType = ImageView.ScaleType.MATRIX }
        card.addView(ghost, FrameLayout.LayoutParams(snapshot.width, snapshot.height))
        shade.addView(card, FrameLayout.LayoutParams(-1, -1))
        shade.addView(menuCard, FrameLayout.LayoutParams(dp(250), -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(16); topMargin = (cardBottom + dp(16)).toInt()
        })
        preview.pivotX = 0f; preview.pivotY = 0f; menuCard.pivotX = 0f; menuCard.pivotY = 0f

        val previewColor = if (dark) Color.rgb(28, 28, 30) else Color.WHITE
        fun blur(amount: Float) {
            if (Build.VERSION.SDK_INT >= 31) root.getChildAt(0)?.setRenderEffect(
                if (amount < 0.02f) null else RenderEffect.createBlurEffect(BLUR * resources.displayMetrics.density * amount, BLUR * resources.displayMetrics.density * amount, Shader.TileMode.CLAMP))
        }
        // p: 0 = en la lista, 1 = vista previa. e: 0 = vista previa, 1 = chat completo
        fun frame(p: Float, e: Float) {
            val l = mix(mix(from.left, to.left, p), 0f, e)
            val t = mix(mix(from.top, to.top, p), 0f, e)
            val r = mix(mix(from.right, to.right, p), root.width.toFloat(), e)
            val b = mix(mix(from.bottom, to.bottom, p), root.height.toFloat(), e)
            card.rect.set(l, t, r, b)
            card.radius = dp(38) * p * (1 - e)
            card.wallAlpha = p
            val lift = ArgbEvaluator().evaluate(p.coerceIn(0f, 1f), bg, previewColor) as Int
            card.color = ArgbEvaluator().evaluate(e, lift, bg) as Int
            val scale = (r - l) / to.width()
            preview.scaleX = scale; preview.scaleY = scale
            preview.translationX = l; preview.translationY = t + e * (statusTop + dp(96))
            preview.alpha = ((p - 0.15f) / 0.6f).coerceIn(0f, 1f)
            ghost.translationX = l; ghost.translationY = t
            ghost.alpha = (1f - p * 2.2f).coerceIn(0f, 1f)
            menuCard.alpha = (p * (1 - e * 2)).coerceIn(0f, 1f)
            menuCard.scaleX = 0.4f + 0.6f * p; menuCard.scaleY = 0.4f + 0.6f * p
            menuCard.translationY = b - to.bottom
            shade.setBackgroundColor(Color.argb(((if (dark) 190 else 70) * p).toInt().coerceIn(0, 255), 0, 0, 0))
            card.invalidate()
        }

        close = { after ->
            if (!closing) {
                closing = true
                anim?.cancel()
                anim = tween(progress, 0f, 300, {
                    if (sheet === shade) closeProfile()
                    after()
                }) { progress = it; frame(it, 0f); blur(it) }
            }
        }
        enter = {
            if (!closing) {
                closing = true
                anim?.cancel()
                val start = progress
                anim = tween(0f, 1f, 340, {
                    lifted?.alpha = 1f; lifted = null
                    sheet = null; dismiss = null
                    openChat(m.address)
                    (shade.parent as? ViewGroup)?.removeView(shade)
                    root.addView(shade)
                    shade.animate().alpha(0f).setDuration(180).withEndAction { root.removeView(shade) }.start()
                }) { frame(mix(start, 1f, it), it) }
            }
        }
        shade.setOnClickListener { close {} }

        frame(0f, 0f)
        root.addView(shade)
        sheet = shade
        dismiss = { close {} }
        lifted = anchor; anchor.alpha = 0f
        preview.post { preview.scrollTo(0, chatBox.height) }
        anim = tween(0f, 1f, 360) { progress = it; frame(it, 0f); blur(it) }
    }

    private fun attachments(behind: View? = null, anchor: View) {
        if (behind == null) closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        val source = behind ?: list ?: return
        var statusTop = 0
        var navBottom = 0
        if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.let {
            statusTop = it.top; navBottom = it.bottom
        }

        val shade = FrameLayout(this)
        // Ventana propia que se dibuja por encima del teclado sin cerrarlo
        val window = PopupWindow(shade, root.width, root.height, true).apply {
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            isClippingEnabled = false
        }
        val panel = Glass(this, behind ?: root, dark, 0, 40).apply {
            strength = BLUR_PANEL
            clipToOutline = true; isClickable = true
            // El mismo fondo que ven la barra y los botones; sin él el menú salía negro
            if (behind == null) backdrop = glasses.firstNotNullOfOrNull { it.backdrop }
        }
        val spot = IntArray(2); val base = IntArray(2)
        anchor.getLocationInWindow(spot); root.getLocationInWindow(base)
        val anchorTop = spot[1] - base[1]
        val anchorLeft = spot[0] - base[0]
        val height = minOf(keyboardHeight() - navBottom + dp(90), anchorTop - statusTop - dp(16))
        fun turn(angle: Float) = anchor.animate().rotation(angle).setDuration(260)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f)).start()
        var closing = false
        fun close(after: () -> Unit = {}) {
            if (closing) return
            closing = true
            turn(0f)
            panel.animate().alpha(0f).scaleX(0.15f).scaleY(0.15f).setDuration(220)
                .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.8f, 0.4f))
                .setUpdateListener { panel.invalidate() }.withEndAction {
                if (popup === window) { popup = null; window.dismiss() }
                after()
            }.start()
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
        fun option(icon: String, text: String, note: String, run: (() -> Unit)? = null) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), 0, dp(12), 0)
                setOnClickListener { close {
                    if (run != null) run() else Toast.makeText(this@MainActivity, note, Toast.LENGTH_SHORT).show()
                } }
            }
            row.addView(AppIcon(this, icon), LinearLayout.LayoutParams(dp(38), dp(38)))
            row.addView(label(text, 20f).apply { setPadding(dp(16), 0, 0, 0); isSingleLine = true })
            row.tag = icon
            col.addView(row, LinearLayout.LayoutParams(-1, dp(58)))
        }
        val mms = "Abre un chat para usarlo".tr
        val soon = "Aún no está disponible".tr
        option("camera", "Cámara".tr, mms, if (behind == null && chat != null) ({ takePhoto() }) else null)
        option("photos", "Fotos".tr, mms, if (behind == null && chat != null) ({ showGallery() }) else null)
        option("audio", "Audio", mms, if (behind == null && chat != null) ({ openVoice?.invoke() }) else null)
        option("store", "Store".tr, soon) { openStore() }
        option("images", tx("#imágenes", "#images"), mms, openGifs?.takeIf { behind == null })
        option("checkin", "Check In", mms, openCheck?.takeIf { behind == null })
        option("touch", "Digital Touch", mms, openTouch?.takeIf { behind == null })
        option("drawing", "Dibujo".tr, soon, openDrawing?.takeIf { behind == null })
        option("location", "Ubicación".tr, soon) { shareLocation() }
        option("poll", "Encuestas".tr, mms, openPoll?.takeIf { behind == null })
        option("memoji", "Memoji", soon, openPanel?.takeIf { behind == null }?.let { o -> { o(3) } })
        option("sticker", "Stickers", soon, openPanel?.takeIf { behind == null }?.let { o -> { o(1) } })
        val open = scheduler?.takeIf { behind == null }
        option("later", "Enviar más tarde".tr, soon, open?.let { o -> { o(null) } })
        val scroller = ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false }
        sortable(col, scroller, dp(58))
        panel.addView(scroller, FrameLayout.LayoutParams(-1, -1))

        shade.addView(panel, FrameLayout.LayoutParams(minOf(dp(285), root.width - dp(32)), height,
            Gravity.BOTTOM or Gravity.START).apply { leftMargin = anchorLeft; bottomMargin = root.height - anchorTop + dp(8) })
        shade.setOnClickListener { close() }
        window.animationStyle = R.style.SoloSalida
        window.setOnDismissListener { if (popup === window) popup = null; turn(0f) }
        popup = window
        window.showAtLocation(root, Gravity.NO_GRAVITY, 0, 0)
        turn(45f)
        panel.pivotX = anchor.width / 2f; panel.pivotY = height + dp(8) + anchor.height / 2f
        panel.alpha = 0f; panel.scaleX = 0.15f; panel.scaleY = 0.15f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(280)
            .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f))
            .setUpdateListener { panel.invalidate() }.start()
    }

    // Mantener presionado un elemento del menú + para cambiarlo de lugar
    private fun sortable(col: LinearLayout, scroller: ScrollView, h: Int) {
        val saved = prefs(this).getString("plusOrder", "")!!.split(",")
        val rows = (0 until col.childCount).map { col.getChildAt(it) }
            .sortedBy { val i = saved.indexOf(it.tag); if (i < 0) saved.size else i }
        col.removeAllViews()
        rows.forEach { col.addView(it) }
        val ease = android.view.animation.PathInterpolator(0.2f, 0.9f, 0.25f, 1f)

        rows.forEach { row ->
            var dragging = false
            var from = 0
            var to = 0
            var finger = 0f
            var start = 0f
            var startScroll = 0

            fun follow() {
                val last = col.childCount - 1
                val dy = (finger - start + scroller.scrollY - startScroll).coerceIn(-from * h.toFloat(), (last - from) * h.toFloat())
                row.translationY = dy
                val next = Math.round((from * h + dy) / h)
                if (next == to) return
                to = next
                row.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                for (i in 0..last) {
                    val v = col.getChildAt(i)
                    if (v === row) continue
                    val shift = if (i > from && i <= to) -h else if (i >= to && i < from) h else 0
                    v.animate().translationY(shift.toFloat()).setDuration(220).setInterpolator(ease).start()
                }
            }
            // Desplaza la lista cuando el dedo llega al borde
            val edge = object : Runnable {
                override fun run() {
                    if (!dragging) return
                    val spot = IntArray(2)
                    scroller.getLocationOnScreen(spot)
                    val step = if (finger < spot[1] + h * 0.7f) -dp(6) else if (finger > spot[1] + scroller.height - h * 0.7f) dp(6) else 0
                    if (step != 0 && scroller.canScrollVertically(step)) { scroller.scrollBy(0, step); follow() }
                    scroller.postOnAnimation(this)
                }
            }

            row.setOnLongClickListener {
                dragging = true
                from = col.indexOfChild(row); to = from
                start = finger; startScroll = scroller.scrollY
                scroller.requestDisallowInterceptTouchEvent(true)
                row.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                row.animate().scaleX(1.04f).scaleY(1.04f).setDuration(160).start()
                scroller.postOnAnimation(edge)
                true
            }
            row.setOnTouchListener { _, e ->
                finger = e.rawY
                if (!dragging) false else {
                    if (e.actionMasked == MotionEvent.ACTION_MOVE) follow()
                    else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                        dragging = false
                        row.isPressed = false
                        row.animate().translationY((to - from) * h.toFloat()).scaleX(1f).scaleY(1f)
                            .setDuration(220).setInterpolator(ease).withEndAction {
                                val order = (0 until col.childCount).map { col.getChildAt(it) }.toMutableList()
                                order.remove(row); order.add(to, row)
                                col.removeAllViews()
                                order.forEach { it.animate().cancel(); it.translationY = 0f; col.addView(it) }
                                prefs(this).edit().putString("plusOrder", order.joinToString(",") { it.tag as String }).apply()
                            }.start()
                    }
                    true
                }
            }
        }
    }

    private var closeEdit: (() -> Unit)? = null
    private var editBox: EditText? = null
    private var dockView: View? = null

    // Como en iPhone: el mensaje se edita donde está, con el chat desenfocado detrás
    private fun editSent(m: Msg) {
        val host = findViewById<ViewGroup>(android.R.id.content)
        val page = host.getChildAt(0)
        val keyboard = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        val d = resources.displayMetrics.density
        // El menú dejaba el chat quieto y devolvía el foco a la barra: aquí debe seguir al teclado
        frozen = false
        page?.requestApplyInsets()
        fun find() = bubbles.entries.toList().firstOrNull { (v, x) -> x.date == m.date && x.raw == m.raw && v.isShown }?.key
        var bubble = find()
        var follow: android.view.ViewTreeObserver.OnPreDrawListener? = null
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(if (dark) Color.argb(90, 0, 0, 0) else Color.argb(110, 255, 255, 255))
            isClickable = true
        }
        val box = EditText(this).apply {
            setText(Efectos.clean(m.raw)); setTextColor(fg); textSize = 17f; maxLines = 8
            background = LiquidGlass(d, dark, 22); setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        Efectos.restore(box, m.raw)
        box.setSelection(box.length())
        fun close() {
            closeEdit = null
            editBox = null
            keyboard.hideSoftInputFromWindow(box.windowToken, 0)
            if (Build.VERSION.SDK_INT >= 31) page?.setRenderEffect(null)
            follow?.let { overlay.viewTreeObserver.removeOnPreDrawListener(it) }
            bubble?.alpha = 1f
            host.removeView(overlay)
        }
        fun button(kind: String, tint: Int, fill: Int?, run: () -> Unit) = Icon(this, kind, tint, 18f).apply {
            background = if (fill == null) LiquidGlass(d, dark, 30) else LiquidGlass(d, dark, 30, fill)
            springy(this); setOnClickListener { run() }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(button("xmark", fg, null) { close() }, LinearLayout.LayoutParams(dp(38), dp(38)))
        row.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8); rightMargin = dp(8) })
        row.addView(button("checkmark", Color.WHITE, Color.argb(235, Color.red(blue), Color.green(blue), Color.blue(blue))) {
            val text = box.text.toString().trim()
            val coded = text + Efectos.pack(box.text)
            close()
            if (text.isNotEmpty() && coded != m.raw) changeSent(m, coded)
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        overlay.addView(row, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { leftMargin = dp(10); rightMargin = dp(10) })
        if (Build.VERSION.SDK_INT >= 31) page?.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
            14 * d, 14 * d, android.graphics.Shader.TileMode.CLAMP))
        bubble?.alpha = 0f
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        // Se queda a la altura de la burbuja y sube solo si el teclado la tapa
        var lowest = 0
        var highest = 0
        // El cuadro va pegado a su burbuja: si el chat se mueve con el teclado, lo sigue
        var shift = 0
        follow = android.view.ViewTreeObserver.OnPreDrawListener {
            if (bubble?.isAttachedToWindow != true) bubble = find()
            bubble?.alpha = 0f
            if (row.height > 0) {
                val at = IntArray(2); val spot = IntArray(2)
                overlay.getLocationInWindow(at)
                // El cuadro nunca baja hasta la barra de mensaje, que se ve detrás
                var floor = overlay.height - lowest - row.height - dp(10)
                dockView?.let {
                    val bar = IntArray(2)
                    it.getLocationInWindow(bar)
                    floor = minOf(floor, bar[1] - at[1] - row.height - dp(4))
                }
                val wanted = bubble?.let { it.getLocationInWindow(spot); spot[1] - at[1] } ?: floor
                // Si el teclado la tapa, se desplaza el chat entero y no solo el cuadro
                val hidden = wanted - floor
                if (lowest > dp(180) && hidden > 0 && hidden != shift) { shift = hidden; scroll?.scrollBy(0, hidden) }
                row.translationY = maxOf(highest + dp(8), minOf(wanted, floor)).toFloat()
            }
            true
        }
        overlay.viewTreeObserver.addOnPreDrawListener(follow!!)
        editBox = box
        closeEdit = { close() }
        insets(overlay) { top, bottom -> highest = top; lowest = bottom; overlay.invalidate() }
        overlay.requestApplyInsets()
        box.requestFocus()
        box.postDelayed({ keyboard.showSoftInput(box, 0) }, 200)
    }

    // Sin texto nuevo se deshace el envío. Por SMS solo cambia en este teléfono
    private fun changeSent(m: Msg, text: String?) {
        val where = "date=? AND body=? AND type!=1"
        val args = arrayOf("${m.date}", m.raw)
        val uri = android.provider.Telephony.Sms.CONTENT_URI
        val done = try {
            if (text == null) contentResolver.delete(uri, where, args)
            else contentResolver.update(uri, android.content.ContentValues().apply { put("body", text) }, where, args)
        } catch (e: Exception) { 0 }
        if (done == 0) {
            Toast.makeText(this, "No se pudo cambiar el mensaje".tr, Toast.LENGTH_SHORT).show()
            return
        }
        if (prefs(this).getBoolean("net_${m.date}", false)) Red.mark(this, m, if (text == null) "unsend" else "edit", text)
        else Toast.makeText(this, "Por SMS solo cambia en tu teléfono".tr, Toast.LENGTH_LONG).show()
        refreshMessages(this) { fill() }
    }


    private fun textInside(v: View): TextView? {
        if (v is TextView && v.text.isNotBlank()) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) textInside(v.getChildAt(i))?.let { return it }
        return null
    }

    // Marca el texto del globo con sus dos tiradores y la barra oscura encima
    private fun selectInBubble(m: Msg, body: String) {
        val text = bubbles.entries.toList()
            .firstOrNull { it.value.date == m.date && it.key.isAttachedToWindow }?.let { textInside(it.key) }
        if (text == null) {
            val copy = label(body, 17f).apply { setTextIsSelectable(true); setPadding(dp(24), dp(12), dp(24), 0) }
            iosAlert(this, dark, "Seleccionar texto".tr, ScrollView(this).apply { addView(copy) }, listOf(Choice("Listo".tr, blue)))
            return
        }
        text.setOnLongClickListener(null)
        text.setOnClickListener(null)
        text.setTextIsSelectable(true)
        text.highlightColor = Color.argb(110, 90, 170, 255)
        BarraTexto.attach(text)
        if (m.type != 1) text.highlightColor = Color.argb(90, 255, 255, 255)
        // Al terminar, el globo recupera sus toques normales
        BarraTexto.whenDone(text) { window.decorView.post { fill() } }
        text.post {
            text.requestFocus()
            text.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_SELECTION,
                android.os.Bundle().apply {
                    putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length())
                })
        }
    }

    private var openEffects: ((EditText) -> Unit)? = null
    private var effectsPanel: View? = null

    // Barra de edición estilo iOS en lugar de la de Android
    private fun iosEdit(field: EditText) = BarraTexto.attach(field)

    private fun openStore() {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=stickers"))) }
        catch (e: Exception) { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=stickers&c=apps"))) }
    }

    // Pone un enlace del mapa en la barra; se envía al tocar la flecha
    private fun shareLocation() {
        val fine = "android.permission.ACCESS_FINE_LOCATION"
        val coarse = "android.permission.ACCESS_COARSE_LOCATION"
        if (checkSelfPermission(fine) != 0 && checkSelfPermission(coarse) != 0) {
            requestPermissions(arrayOf(fine, coarse), 41); return
        }
        openPlace?.invoke()
    }

    private fun locate(done: (android.location.Location) -> Unit) {
        fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
        fun put(spot: android.location.Location?) {
            if (spot == null) toast("No se pudo obtener la ubicación. Activa el GPS.".tr) else done(spot)
        }
        try {
            val manager = getSystemService(android.location.LocationManager::class.java)
            val providers = manager.getProviders(true)
            val provider = listOf("fused", "network", "gps").firstOrNull { it in providers }
            if (provider == null) { put(null); return }
            if (Build.VERSION.SDK_INT >= 30) manager.getCurrentLocation(provider, null, mainExecutor) { put(it) }
            else put(manager.getLastKnownLocation(provider))
        } catch (e: SecurityException) { toast("Activa el permiso de ubicación precisa".tr) }
    }

    private fun closeSearch() {
        searching = false; query = ""; section = ""
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(window.decorView.windowToken, 0)
        show()
    }

    private fun contacts(q: String): List<Pair<String, String>> = try {
        val out = ArrayList<Pair<String, String>>()
        val phone = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
        if (q.isNotBlank()) contentResolver.query(Uri.withAppendedPath(phone, Uri.encode(q)),
            arrayOf("display_name", "data1"), null, null, null)?.use {
            while (it.moveToNext() && out.size < 20) out.add((it.getString(0) ?: "") to (it.getString(1) ?: ""))
        }
        out
    } catch (e: Exception) { emptyList() }

    private fun highlight(t: String): CharSequence {
        val out = SpannableStringBuilder(t)
        val i = if (query.isBlank()) -1 else t.indexOf(query, 0, true)
        if (i >= 0) {
            out.setSpan(ForegroundColorSpan(fg), i, i + query.length, 0)
            out.setSpan(StyleSpan(Typeface.BOLD), i, i + query.length, 0)
        }
        return out
    }

    private fun openChat(address: String, date: Long = 0L) {
        jump = date; chat = address; draft = ""; linked = null; show()
    }

    private fun fillSearch(box: LinearLayout) {
        val all = load(null, null)
        val q = query.trim()
        fun title(t: String, more: Boolean) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(8)) }
            row.addView(bold(t, 20f), LinearLayout.LayoutParams(0, -2, 1f))
            if (more || section == t) row.addView(label(if (section == t) "Ver menos".tr else "Ver todo".tr, 16f, blue).apply {
                setOnClickListener { section = if (section == t) "" else t; fill(); scroll?.scrollTo(0, 0) }
            })
            box.addView(row)
        }

        val talks = all.distinctBy { it.thread }.filter { it.address.contains(q, true) || who(it.address).name.contains(q, true) }
        val known = talks.map { key(it.address) }.toSet()
        val people = (talks.map { who(it.address).name to it.address } +
            contacts(q).filter { key(it.second) !in known }).distinctBy { key(it.second) }

        if (people.isNotEmpty() && (section == "" || section == "Conversaciones".tr)) {
            title("Conversaciones".tr, people.size > 4)
            val cells = if (section == "") people.take(8) else people
            val row = GridLayout(this).apply { columnCount = 4; setPadding(dp(8), 0, dp(8), 0) }
            val width = (resources.displayMetrics.widthPixels - dp(16)) / 4
            cells.take(if (section == "") 4 else cells.size).forEach { (name, number) ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(4), dp(4), dp(8)); setOnClickListener { openChat(number) }
                    setOnLongClickListener { v -> all.firstOrNull { key(it.address) == key(number) }?.let { talkMenu(v, it) }; true }
                }
                cell.addView(avatar(number, 64), LinearLayout.LayoutParams(dp(64), dp(64)))
                cell.addView(label("", 13f, dim).apply {
                    text = highlight(name); isSingleLine = true; gravity = Gravity.CENTER
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                row.addView(cell, ViewGroup.LayoutParams(width, -2))
            }
            box.addView(row)
            if (q.isNotEmpty() && section == "") people.take(3).forEach { (name, number) ->
                box.addView(label("", 16f, dim).apply {
                    text = highlight(tx("👤   Mensajes con: $name", "👤   Messages with: $name")); setPadding(dp(16), dp(14), dp(16), dp(14))
                    setOnClickListener { openChat(number) }
                    setOnLongClickListener { v -> all.firstOrNull { key(it.address) == key(number) }?.let { talkMenu(v, it) }; true }
                })
                box.addView(View(this).apply { setBackgroundColor(line) },
                    LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(16); rightMargin = dp(16) })
            }
        }

        val found = if (q.isEmpty()) emptyList() else all.filter { it.body.contains(q, true) }
        if (found.isNotEmpty() && (section == "" || section == "Mensajes".tr)) {
            title("Mensajes".tr, found.size > 3)
            found.take(if (section == "") 3 else 100).forEach { m ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(10))
                    setOnClickListener { openChat(m.address, m.date) }
                    setOnLongClickListener { v -> all.firstOrNull { it.thread == m.thread }?.let { talkMenu(v, it) }; true }
                }
                val head = LinearLayout(this)
                head.addView(bold(who(m.address).name, 14f), LinearLayout.LayoutParams(0, -2, 1f))
                head.addView(label(day(m.date), 13f, dim))
                item.addView(head)
                val from = maxOf(0, m.body.indexOf(q, 0, true) - 40)
                item.addView(label("", 16f, dim).apply {
                    val short = shortText(m.body)
                    text = highlight(if (short != plainBody(m.body)) short else m.body.substring(from)); maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    background = round(soft).apply { cornerRadius = dp(18).toFloat() }
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                }.also {
                    val plain = plainBody(m.body)
                    if (shortText(m.body) == plain) Efectos.show(it, m, caption(plain, Links.first(plain), true),
                        it.text, m.body.length - plain.length - from)
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
                box.addView(item)
            }
        }

        val media = all.filter { it.image != null && !it.image.endsWith("#audio") && (q.isEmpty() || it.body.contains(q, true) || who(it.address).name.contains(q, true)) }
        if (media.isNotEmpty() && (section == "" || section == "Fotos".tr)) {
            title("Fotos".tr, media.size > 4)
            val grid = GridLayout(this).apply { columnCount = 2; setPadding(dp(11), 0, dp(11), 0) }
            val size = (resources.displayMetrics.widthPixels - dp(22)) / 2 - dp(10)
            media.take(if (section == "") 4 else 60).forEach { m ->
                val tile = FrameLayout(this).apply { setOnClickListener { openChat(m.address, m.date) } }
                val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(soft) }
                tile.addView(image, FrameLayout.LayoutParams(-1, -1))
                tile.addView(avatar(m.address, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(6); rightMargin = dp(6)
                })
                showPicture(image, m.image!!) {}
                grid.addView(tile, GridLayout.LayoutParams().apply {
                    width = size; height = size; setMargins(dp(5), dp(5), dp(5), dp(5))
                })
            }
            box.addView(grid)
        }

        val links = all.mapNotNull { m -> Links.first(m.body)?.let { it to m } }
            .filter { (url, m) -> url.contains(q, true) || m.body.contains(q, true) || who(m.address).name.contains(q, true) ||
                Links.cached(url)?.title?.contains(q, true) == true }
            .distinctBy { it.first }
        if (links.isNotEmpty() && (section == "" || section == "Enlaces".tr)) {
            title("Enlaces".tr, links.size > 4)
            val grid = GridLayout(this).apply { columnCount = 2; setPadding(dp(11), 0, dp(11), 0) }
            val tileWidth = (resources.displayMetrics.widthPixels - dp(22)) / 2 - dp(10)
            links.take(if (section == "") 4 else 100).forEach { (url, m) ->
                grid.addView(linkTile(url, m, tileWidth), GridLayout.LayoutParams().apply {
                    width = tileWidth; setMargins(dp(5), dp(5), dp(5), dp(5))
                })
            }
            box.addView(grid)
        }

        if (q.isNotEmpty() && people.isEmpty() && found.isEmpty() && links.isEmpty() && media.isEmpty())
            box.addView(label("Sin resultados".tr, 17f, dim).apply { gravity = Gravity.CENTER; setPadding(0, dp(60), 0, 0) })
    }

    private fun react(m: Msg, value: String?) {
        val e = prefs(this).edit()
        if (value == null) e.remove("react_${m.date}") else e.putString("react_${m.date}", value)
        e.apply()
        Red.mark(this, m, "react", value)
    }

    private fun refreshChat() {
        fill()
    }

    private fun emojiGroups(): List<Pair<String, List<String>>> {
        fun list(t: String) = t.split(" ").filter { it.isNotEmpty() }
        val recent = prefs(this).getString("recent", null)
            ?: "😂 ❤️ 😍 😒 👌 ☺️ 😊 😘 😭 😩 💕 😔 😏 😁 😳 👍 ✌️ 😉 😌 💁 🙈 😎 🎶 👀 😑 😴 😄 😜 😋 👏"
        return listOf(
            "🕘" to list(recent).filter { !it.startsWith("/") },
            "😀" to list("😀 😃 😄 😁 😆 🥹 😅 😂 🤣 🥲 ☺️ 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🥸 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🫣 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 😷 🤒 🤕 🤑 🤠 😈 👿 👻 💀 👽 🤖 💩 👍 👎 👊 ✊ 🤛 🤜 👏 🙌 👐 🤲 🤝 🙏 ✌️ 🤞 🤟 🤘 👌 🤌 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 🖖 👋 🤙 💪 👀 👁️ 👅 👄 💋 👶 🧒 👦 👧 🧑 👨 👩 🧓 👴 👵"),
            "🐻" to list("🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🐛 🦋 🐌 🐞 🐜 🐢 🐍 🦎 🐙 🦑 🦐 🦀 🐡 🐠 🐟 🐬 🐳 🐋 🦈 🐊 🐅 🐆 🦓 🦍 🐘 🦒 🐄 🐎 🐖 🐑 🐐 🦌 🐕 🐈 🌵 🎄 🌲 🌳 🌴 🌱 🌿 🍀 🍁 🍂 🌷 🌹 🌺 🌸 🌼 🌻 🌞 🌝 🌙 ⭐ ✨ ⚡ 🔥 🌈 ☀️ ☁️ ❄️ 💧 🌊"),
            "🍔" to list("🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🍆 🥑 🥦 🥒 🌶️ 🌽 🥕 🧄 🧅 🥔 🥐 🍞 🥖 🧀 🥚 🍳 🥞 🧇 🥓 🥩 🍗 🍖 🌭 🍔 🍟 🍕 🥪 🌮 🌯 🥗 🍝 🍜 🍲 🍛 🍣 🍱 🥟 🍤 🍙 🍚 🍦 🍨 🍩 🍪 🎂 🍰 🧁 🍫 🍬 🍭 🍮 🍯 🥛 ☕ 🍵 🧃 🥤 🍺 🍻 🥂 🍷 🥃 🍸 🍹"),
            "⚽" to list("⚽ 🏀 🏈 ⚾ 🥎 🎾 🏐 🏉 🥏 🎱 🏓 🏸 🏒 🏑 🥍 🏏 🥅 ⛳ 🏹 🎣 🤿 🥊 🥋 🎽 🛹 🛼 🛷 ⛸️ 🥌 🎿 🏆 🥇 🥈 🥉 🏅 🎖️ 🎫 🎟️ 🎪 🎭 🎨 🎬 🎤 🎧 🎼 🎹 🥁 🎷 🎺 🎸 🪕 🎻 🎲 ♟️ 🎯 🎳 🎮 🎰 🧩 🎉 🎊 🎈 🎁"),
            "🚗" to list("🚗 🚕 🚙 🚌 🚎 🏎️ 🚓 🚑 🚒 🚐 🛻 🚚 🚛 🚜 🛵 🏍️ 🛺 🚲 🛴 🚨 🚃 🚄 🚅 🚂 🚆 🚇 ✈️ 🛫 🛬 🚀 🛸 🚁 🛶 ⛵ 🚤 🛳️ 🚢 ⚓ ⛽ 🚧 🚦 🗺️ 🗿 🗽 🗼 🏰 🏯 🏟️ 🎡 🎢 🎠 ⛲ 🏖️ 🏝️ 🏜️ 🌋 ⛰️ 🏔️ 🗻 🏕️ ⛺ 🏠 🏡 🏢 🏥 🏦 🏨 🏪 🏫 ⛪ 🌆 🌃 🌉"),
            "💡" to list("⌚ 📱 💻 ⌨️ 🖥️ 🖨️ 🖱️ 💽 💾 💿 📷 📸 📹 🎥 📞 ☎️ 📺 📻 🎙️ ⏰ ⌛ 📡 🔋 🔌 💡 🔦 🕯️ 🧯 💸 💵 💰 💳 💎 ⚖️ 🔧 🔨 ⚒️ 🛠️ ⛏️ 🔩 ⚙️ 🧱 🔫 💣 🔪 🛡️ 🚬 🔮 💈 🔭 🔬 💊 💉 🌡️ 🚽 🚿 🛁 🔑 🗝️ 🚪 🛋️ 🛏️ 🧸 🖼️ 🛍️ 🛒 ✉️ 📩 📦 📜 📄 📊 📅 📌 📎 ✂️ 🖊️ ✏️ 📝 🔍 🔒 🔓"),
            "#" to list("❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💯 💢 💥 💫 💦 💨 💬 💭 💤 ✅ ❌ ⭕ 🚫 ⛔ ❗ ❓ ‼️ ⁉️ ⚠️ 🔱 ♻️ ✳️ ❇️ 🌀 ➕ ➖ ➗ ✖️ ♾️ 💲 ©️ ®️ ™️ 🔴 🟠 🟡 🟢 🔵 🟣 ⚫ ⚪ 🟥 🟧 🟨 🟩 🟦 🟪 ⬛ ⬜ 🔔 🔕 🎵 🎶"),
            "🏳️" to list("🏳️ 🏴 🏁 🚩 🏳️‍🌈 🇨🇴 🇲🇽 🇺🇸 🇪🇸 🇦🇷 🇨🇱 🇵🇪 🇪🇨 🇻🇪 🇧🇴 🇵🇾 🇺🇾 🇧🇷 🇵🇦 🇨🇷 🇳🇮 🇭🇳 🇸🇻 🇬🇹 🇨🇺 🇩🇴 🇵🇷 🇨🇦 🇬🇧 🇫🇷 🇩🇪 🇮🇹 🇵🇹 🇳🇱 🇧🇪 🇨🇭 🇸🇪 🇳🇴 🇯🇵 🇰🇷 🇨🇳 🇮🇳 🇦🇺")
        )
    }

    private fun emojiPanel(navBottom: Int, close: () -> Unit, pick: (String) -> Unit): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            setPadding(dp(8), 0, dp(8), navBottom + dp(6))
            background = LiquidGlass(resources.displayMetrics.density, dark, 30, top = true)
        }
        val groups = emojiGroups()
        val names = listOf(tx("FRECUENTES", "FREQUENTLY USED"), tx("CARAS Y PERSONAS", "SMILEYS & PEOPLE"), tx("ANIMALES Y NATURALEZA", "ANIMALS & NATURE"), tx("COMIDA Y BEBIDA", "FOOD & DRINK"), tx("ACTIVIDAD", "ACTIVITY"),
            tx("VIAJES Y LUGARES", "TRAVEL & PLACES"), tx("OBJETOS", "OBJECTS"), tx("SÍMBOLOS", "SYMBOLS"), tx("BANDERAS", "FLAGS"))
        var current = groups[0].second
        val title = label(names[0], 13f, dim).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(dp(10), 0, 0, dp(6)) }
        val adapter = object : BaseAdapter() {
            override fun getCount() = current.size
            override fun getItem(i: Int) = current[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View =
                (old as? TextView ?: label("", 30f, Color.BLACK).apply {
                    gravity = Gravity.CENTER; includeFontPadding = false
                    layoutParams = AbsListView.LayoutParams(-1, dp(48))
                }).apply { text = current[i] }
        }
        val grid = GridView(this).apply {
            numColumns = 7; this.adapter = adapter; isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, i, _ -> pick(current[i]) }
        }
        var drag: Drag? = null
        var touchX = 0f
        var touchY = 0f
        grid.setOnTouchListener { _, e ->
            touchX = e.rawX; touchY = e.rawY
            val d = drag ?: return@setOnTouchListener false
            if (e.actionMasked == MotionEvent.ACTION_MOVE) d.move(touchX, touchY)
            else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                drag = null; grid.isPressed = false
                d.end(touchX, touchY, e.actionMasked == MotionEvent.ACTION_CANCEL)
            }
            true
        }
        grid.setOnItemLongClickListener { _, _, i, _ ->
            grid.parent.requestDisallowInterceptTouchEvent(true)
            drag = Drag(current[i], null, -1).also { it.move(touchX, touchY) }
            true
        }
        val tabs = LinearLayout(this)
        fun select(n: Int) {
            current = groups[n].second; title.text = names[n]; adapter.notifyDataSetChanged(); grid.setSelection(0)
            for (i in 0 until tabs.childCount) tabs.getChildAt(i).background =
                if (i == n) round(Color.argb(80, 130, 130, 140)) else null
        }
        groups.forEachIndexed { i, g ->
            tabs.addView(label(g.first, 18f, dim).apply { gravity = Gravity.CENTER; setOnClickListener { select(i) } },
                LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        val handle = FrameLayout(this)
        handle.addView(View(this).apply { background = round(Color.argb(110, 142, 142, 147)) },
            FrameLayout.LayoutParams(dp(38), dp(5), Gravity.CENTER))
        stretchable(panel, handle, resources.displayMetrics.heightPixels * 8 / 10, close)
        panel.addView(handle, LinearLayout.LayoutParams(-1, dp(26)))
        panel.addView(title)
        panel.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(tabs)
        select(0)
        return panel
    }

    private fun linkTile(url: String, m: Msg, size: Int): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(soft).apply { cornerRadius = dp(16).toFloat() }
            clipToOutline = true
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.argb(50, 128, 128, 128))
        }
        val heading = bold(Links.host(url), 14f).apply {
            setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(10), dp(8), dp(10), 0)
        }
        tile.addView(image, LinearLayout.LayoutParams(-1, size * 3 / 4))
        tile.addView(heading)
        tile.addView(label("${who(m.address).name} · ${day(m.date)}", 12f, dim).apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(10), dp(2), dp(10), dp(10))
        })
        fun start() = Links.load(url) { heading.text = it.title; it.image?.let { picture -> image.setImageBitmap(picture) } }
        // Los enlaces de desconocidos solo se cargan al tocarlos
        var loaded = m.type != Sms.MESSAGE_TYPE_INBOX || who(m.address).name != m.address || Links.cached(url) != null
        if (loaded) start()
        tile.setOnClickListener {
            if (!loaded) { loaded = true; start() }
            else open(Intent(Intent.ACTION_VIEW, Uri.parse(Links.full(url))))
        }
        return tile
    }

    // Encuesta, ubicación o solicitud: se ven igual en el chat, el hilo, el menú y la vista previa
    private fun rich(m: Msg, to: String, body: String, words: String): View? {
        val mine = m.type != Sms.MESSAGE_TYPE_INBOX
        CheckIn.message(this, body, mine, dark)?.let { return it }
        val poll = Encuesta.parse(body)
        if (poll != null) return Encuesta.card(this, m.date, poll, mine, dark, who(to).name,
            pollFace(m),
            { kind, value -> Red.mark(this, m, kind, value) }, { fill() }, { actions(m) },
            { current -> openChoice?.invoke(m, current) })
        val place = Lugar.find(body)
        if (place != null) return Lugar.card(this, place.first, place.second, Lugar.note(words), Lugar.isPin(body), dark)
        if (body.trim() == Lugar.ASK) return Lugar.request(this, mine, who(to).name, dark) { shareLocation() }
        return null
    }

    private fun pollFace(m: Msg): (Boolean) -> View = { theirs ->
        if (theirs) avatar(m.address, 32) else label("Tú".tr, 12f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(blue) }
        }
    }

    // Copia solo para mirar: los toques no llegan a la tarjeta
    private fun still(view: View, tap: () -> Unit): View = object : FrameLayout(this) {
        override fun onInterceptTouchEvent(e: android.view.MotionEvent) = true
    }.apply {
        addView(view, FrameLayout.LayoutParams(-2, -2))
        setOnClickListener { tap() }
    }

    private fun actions(m: Msg) {
        closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        if (Build.VERSION.SDK_INT >= 30 && root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) frozen = true
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        if (Build.VERSION.SDK_INT >= 31)
            root.getChildAt(0)?.setRenderEffect(RenderEffect.createBlurEffect(BLUR * resources.displayMetrics.density, BLUR * resources.displayMetrics.density, Shader.TileMode.CLAMP))
        var statusTop = 0
        var navBottom = 0
        if (Build.VERSION.SDK_INT >= 30) root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.let {
            statusTop = it.top; navBottom = it.bottom
        }
        val mine = m.type != Sms.MESSAGE_TYPE_INBOX
        val side = if (mine) Gravity.END else Gravity.START
        val panelColor = glassTint(dark)
        val shade = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(if (dark) 120 else 60, 0, 0, 0)); setOnClickListener { closeProfile() }
            // Los stickers pueden sobresalir de la burbuja
            clipChildren = false; clipToPadding = false
        }
        fun current() = prefs(this).getString("react_${m.date}", null)

        val emojis = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), 0); gravity = Gravity.CENTER_VERTICAL }
        listOf("🩷", "👍", "👎", "HA\nHA", "‼️", "❓", "😂", "❤️").forEach { e ->
            val isText = e.startsWith("HA")
            val value = if (isText) "HAHA" else e
            emojis.addView(label(e, if (isText) 12f else 26f, if (isText) blue else fg).apply {
                gravity = Gravity.CENTER; includeFontPadding = false
                if (isText) typeface = Typeface.DEFAULT_BOLD
                if (current() == value) { background = round(blue); setTextColor(Color.WHITE) }
                setOnClickListener {
                    react(m, if (current() == value) null else value)
                    val menu = sheet
                    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    animate().scaleX(1.6f).scaleY(1.6f).setDuration(160)
                        .setInterpolator(android.view.animation.OvershootInterpolator(3f))
                        .withEndAction { if (sheet === menu) { closeProfile(); refreshChat() } }.start()
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val strip = HorizontalScrollView(this).apply {
            addView(emojis); isHorizontalScrollBarEnabled = false; clipToOutline = true
            // Solo recorta los emojis; el cristal lo pinta TapbackGlass
            background = round(Color.TRANSPARENT).apply { cornerRadius = dp(30).toFloat() }
        }

        // El mensaje completo: si es muy largo se encoge todo para que se vea entero
        val body = plainBody(m.body)
        val link = Links.first(body)
        val text = caption(body, link, mine || who(m.address).name != m.address)
        val onlyLink = link != null && (text.isEmpty() || body.trim() == link)
        val big = m.image == null && jumbo(text)
        val words = label(text, if (big) 48f else 17f, if (mine) Color.WHITE else fg).apply {
            maxWidth = resources.displayMetrics.widthPixels * 3 / 4
            if (!big) background = skin(mine, true)
            if (big) setPadding(dp(4), 0, dp(4), 0)
            else setPadding(dp(if (mine) 14 else 20), dp(9), dp(if (mine) 20 else 14), dp(9))
            isClickable = true
        }
        Efectos.show(words, m, text)
        val thumb = m.image?.takeUnless { it.endsWith("#audio") }?.let {
            picture(applicationContext, it)
        }
        val special = rich(m, m.address, body, text)
        val content: View = if (special != null) still(special) {} else if (m.image?.endsWith("#audio") == true) photoBubble(m, words) else if (thumb != null) LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = side
            val fit = minOf(dp(220).toFloat() / thumb.width, dp(240).toFloat() / thumb.height)
            addView(ImageView(this@MainActivity).apply {
                setImageBitmap(thumb); scaleType = ImageView.ScaleType.FIT_CENTER
                background = round(Color.TRANSPARENT).apply { cornerRadius = dp(18).toFloat() }
                clipToOutline = true
            }, LinearLayout.LayoutParams((thumb.width * fit).toInt(), (thumb.height * fit).toInt()))
            if (m.body != PHOTO_TEXT && m.body != VIDEO_TEXT) addView(words, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        } else if (link == null) words else {
            val card = linkCard(link, mine, true, mine || who(m.address).name != m.address)
            if (onlyLink) card else LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = side
                words.background = skin(mine, false)
                addView(words, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(3) })
                addView(card, LinearLayout.LayoutParams(-2, -2))
            }
        }
        val bubble = withSticker(content, m, mine)
        bubble.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val bw = bubble.measuredWidth
        val bh = bubble.measuredHeight

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8))
            background = LiquidGlass(resources.displayMetrics.density, dark, 28, blur = BLUR_PANEL)
        }
        fun item(icon: String, text: String, run: () -> Unit) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setOnClickListener { closeProfile(); run() }
            }
            row.addView(Icon(this, icon, fg), LinearLayout.LayoutParams(dp(36), dp(36)))
            row.addView(label(text, 17f).apply { setPadding(dp(12), 0, 0, 0) })
            card.addView(row, LinearLayout.LayoutParams(-1, dp(46)))
        }
        // Las encuestas llevan su propio menú: detalles, responder, sticker y más
        val poll = Encuesta.parse(body)
        if (poll != null) item("info_circle", "Detalles de la encuesta".tr) {
            Encuesta.details(this, m.date, poll, dark, who(m.address).name, pollFace(m))
        }
        item("reply", "Responder".tr) { startReply(m) }
        item("sticker", "Añadir sticker".tr) { openPanel?.let { it(1); stickerTarget = m } }
        // Editar y deshacer: solo texto mío enviado hace menos de 15 minutos
        if (poll == null && m.type != 1 && m.image == null &&
            System.currentTimeMillis() - m.date < 15 * DateUtils.MINUTE_IN_MILLIS) {
            card.addView(View(this).apply { setBackgroundColor(Color.argb(60, 142, 142, 147)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
            item("pencil", "Editar".tr) { editSent(m) }
            item("arrow_uturn_left", "Deshacer envío".tr) { changeSent(m, null) }
        }
        card.addView(View(this).apply { setBackgroundColor(Color.argb(60, 142, 142, 147)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        if (poll == null) item("copy", "Copiar".tr) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("mensaje", body))
        }
        if (poll == null) item("translate", "Traducir".tr) { open(Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, body)) }
        if (poll == null) item("select", "Seleccionar texto".tr) {
            window.decorView.postDelayed({ selectInBubble(m, body) }, 380)
        }
        item("more", "Más…".tr) {
            // El menú se desvanece sobre la pantalla de selección en vez de cortarse
            val top = findViewById<FrameLayout>(android.R.id.content)
            val leaving = shade
            picked = hashSetOf(m.date); show()
            (leaving.parent as? ViewGroup)?.removeView(leaving)
            top.addView(leaving)
            leaving.animate().setStartDelay(0).alpha(0f).setDuration(220).withEndAction { top.removeView(leaving) }.start()
        }

        val thought = Thought(this, mine, dark).apply { emoji = current() }
        val cross = Icon(this, "x", fg).apply { background = glassShape(resources.displayMetrics.density, dark, 30); visibility = View.GONE }

        val screenW = root.width
        val screenH = root.height
        val stripH = dp(56)
        val thoughtH = dp(62)
        val menuH = (card.childCount - 1) * dp(46) + dp(25)
        val panelH = dp(340) + navBottom
        val top = statusTop + dp(8)
        val bottom = screenH - navBottom - dp(12)

        val bubbleX = if (mine) screenW - dp(14) - bw else dp(14)
        bubble.pivotX = if (mine) bw.toFloat() else 0f; bubble.pivotY = 0f
        shade.addView(bubble, FrameLayout.LayoutParams(bw, bh).apply { leftMargin = bubbleX })

        val scale = minOf(1f, maxOf(dp(60), bottom - top - stripH - thoughtH - menuH - dp(10)).toFloat() / bh)
        val shown = bh * scale
        val groupTop = top + maxOf(0f, (bottom - top - (stripH + thoughtH + shown + dp(10) + menuH)) / 2)
        val bubbleY = groupTop + stripH + thoughtH
        bubble.scaleX = scale; bubble.scaleY = scale; bubble.translationY = bubbleY

        val bubbleEdge = if (mine) screenW - dp(14) - bw * scale else dp(14) + bw * scale
        val thoughtW = dp(64)
        val thoughtX = (if (mine) bubbleEdge - thoughtW * 0.8f else bubbleEdge - thoughtW * 0.2f)
            .coerceIn(dp(10).toFloat(), (screenW - thoughtW - dp(10)).toFloat())
        val thoughtY = groupTop + stripH - dp(12)
        shade.addView(TapbackGlass(this, strip, thought, dark), FrameLayout.LayoutParams(-1, -1))
        shade.addView(thought, FrameLayout.LayoutParams(thoughtW, dp(72)))
        thought.translationX = thoughtX; thought.translationY = thoughtY
        thought.pivotX = thoughtW / 2f; thought.pivotY = 0f

        shade.addView(strip, FrameLayout.LayoutParams(-2, stripH, side or Gravity.TOP).apply {
            leftMargin = dp(12); rightMargin = dp(12)
        })
        strip.translationY = groupTop
        shade.addView(card, FrameLayout.LayoutParams(dp(250), -2, side or Gravity.TOP).apply {
            leftMargin = dp(14); rightMargin = dp(14)
        })
        card.translationY = bubbleY + shown + dp(10)
        shade.addView(cross, FrameLayout.LayoutParams(dp(30), dp(30)))

        var picking = false
        var panel: View? = null
        fun back() {
            picking = false
            val old = panel; panel = null
            old?.animate()?.translationY(old.height.toFloat())?.setDuration(220)?.withEndAction { shade.removeView(old) }?.start()
            cross.visibility = View.GONE
            strip.visibility = View.VISIBLE; card.visibility = View.VISIBLE
            strip.animate().alpha(1f).setDuration(180).start()
            card.animate().alpha(1f).setDuration(180).start()
            bubble.animate().scaleX(scale).scaleY(scale).translationY(bubbleY).setDuration(220).start()
            thought.animate().scaleX(1f).scaleY(1f).translationX(thoughtX).translationY(thoughtY).setDuration(220)
                .withEndAction { if (!picking) thought.joined = true }.start()
        }
        fun openEmojis() {
            if (picking) return
            picking = true
            thought.joined = false
            val view = emojiPanel(navBottom, { back() }) { value ->
                react(m, value)
                thought.emoji = value
                remember(value)
                // El emoji queda en la burbuja y en el mensaje
                thought.postDelayed({ if (sheet === shade) { closeProfile(); refreshChat() } }, 500)
            }
            panel = view
            shade.addView(view, FrameLayout.LayoutParams(-1, panelH, Gravity.BOTTOM))
            view.translationY = panelH.toFloat()
            view.animate().translationY(0f).setDuration(250).start()
            strip.animate().alpha(0f).setDuration(150).withEndAction { strip.visibility = View.GONE }.start()
            card.animate().alpha(0f).setDuration(150).withEndAction { card.visibility = View.GONE }.start()
            val bigTop = top + dp(130)
            val small = minOf(1f, maxOf(dp(60), screenH - panelH - dp(16) - bigTop).toFloat() / bh)
            bubble.animate().scaleX(small).scaleY(small).translationY(bigTop.toFloat()).setDuration(250).start()
            val edge = if (mine) screenW - dp(14) - bw * small else dp(14) + bw * small
            val x = (edge - thoughtW / 2f).coerceIn(dp(30).toFloat(), (screenW - thoughtW - dp(44)).toFloat())
            thought.animate().scaleX(1.55f).scaleY(1.55f).translationX(x).translationY(top.toFloat() + dp(12)).setDuration(250).start()
            cross.translationX = x + thoughtW * 1.1f; cross.translationY = top.toFloat() + dp(8)
            cross.visibility = View.VISIBLE; cross.bringToFront()
        }
        thought.setOnClickListener { openEmojis() }
        cross.setOnClickListener { back() }
        fun leave() {
            strip.animate().scaleX(0.5f).scaleY(0.5f).setDuration(150).start()
            card.animate().scaleX(0.5f).scaleY(0.5f).setDuration(150).start()
            shade.animate().alpha(0f).setDuration(150).withEndAction { if (sheet === shade) closeProfile() }.start()
        }
        shade.setOnClickListener { if (picking) back() else leave() }

        root.addView(shade)
        sheet = shade
        dismiss = { if (picking) back() else leave() }
        shade.alpha = 0f
        shade.animate().alpha(1f).setDuration(160).start()
        shade.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)

        // El mensaje sube (o baja) desde donde estaba el dedo, con rebote
        val spring = android.view.animation.OvershootInterpolator(1.4f)
        bubble.translationY = (swipeY - shown / 2).coerceIn(top.toFloat(), maxOf(top.toFloat(), bottom - shown))
        bubble.animate().translationY(bubbleY).setDuration(320).setInterpolator(spring).start()
        // La barra de Tapback y el menú crecen desde el lado del mensaje
        strip.alpha = 0f; card.alpha = 0f
        strip.post {
            strip.pivotX = if (mine) strip.width.toFloat() else 0f; strip.pivotY = strip.height.toFloat()
            card.pivotX = if (mine) card.width.toFloat() else 0f; card.pivotY = 0f
            listOf<View>(strip, card).forEach {
                it.scaleX = 0.4f; it.scaleY = 0.4f
                it.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(280).setInterpolator(spring).start()
            }
        }
        // Las reacciones aparecen una tras otra
        for (i in 0 until emojis.childCount) {
            val one = emojis.getChildAt(if (mine) emojis.childCount - 1 - i else i)
            one.scaleX = 0f; one.scaleY = 0f
            one.animate().scaleX(1f).scaleY(1f).setStartDelay(60L + i * 30L).setDuration(260)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.5f))
                .withEndAction { one.animate().setStartDelay(0) }.start()
        }
        thought.scaleX = 0f; thought.scaleY = 0f
        thought.animate().scaleX(1f).scaleY(1f).setStartDelay(160).setDuration(260).setInterpolator(spring)
            .withEndAction { thought.animate().setStartDelay(0) }.start()
    }

    // Globo de reacción sobre la esquina superior: derecha en los recibidos, izquierda en los míos
    // Sticker sin fondo; los ajenos en grupo llevan además su foto
    // Emoji tal cual; "m:color:emoji" es memoji y "img:..." una imagen que viaja completa
    private fun sticker(value: String, circle: Int?): String {
        if (!value.startsWith("/")) return if (circle == null) value else "m:$circle:$value"
        val image = android.graphics.BitmapFactory.decodeFile(value) ?: return "❓"
        val scale = minOf(1f, 240f / maxOf(image.width, image.height))
        val small = Bitmap.createScaledBitmap(image, maxOf(1, (image.width * scale).toInt()),
            maxOf(1, (image.height * scale).toInt()), true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.PNG, 100, out)
        return "img:" + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    private fun stickerFace(value: String, size: Float): View {
        if (value.startsWith("img:")) return ImageView(this).apply {
            setImageBitmap(stickerImages.getOrPut(value) {
                try {
                    val data = android.util.Base64.decode(value.substring(4), android.util.Base64.NO_WRAP)
                    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
                } catch (e: Exception) { null }
            })
        }
        val memoji = value.startsWith("m:")
        val face = if (memoji) value.substringAfter(':').substringAfter(':') else value
        return label(face, size).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, if (memoji) size * 0.85f else size)
            gravity = Gravity.CENTER; includeFontPadding = false
            if (memoji) background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(value.split(':')[1].toIntOrNull() ?: Color.GRAY)
            }
        }
    }

    private fun putSticker(m: Msg, value: String, circle: Int?) {
        saveStickers(m, placed(prefs(this).getString("sticker_${m.date}", null)) +
            Placed(sticker(value, circle), null, null))
        fill()
    }

    private fun stickerMark(value: String, m: Msg, theirs: Boolean, turn: Float, scale: Float) = FrameLayout(this).apply {
        clipChildren = false; clipToPadding = false // al girarlo, las esquinas sobresalen
        addView(stickerFace(value, 26f * scale).apply { rotation = turn },
            FrameLayout.LayoutParams((dp(40) * scale).toInt(), (dp(40) * scale).toInt(), Gravity.CENTER))
        if (theirs && showFaces()) addView(avatar(m.address, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END))
        setOnClickListener { reactionCard(m) }
    }

    private fun animateDots(v: View, appear: Boolean) {
        v.pivotX = 0f; v.pivotY = dp(40).toFloat()
        fun step(t: Float) {
            val part = t.coerceIn(0f, 1f)
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply {
                height = (dp(40) * part).toInt()
                topMargin = (dp(2) * part).toInt(); bottomMargin = (dp(6) * part).toInt()
            }
            v.alpha = part; v.scaleX = 0.3f + 0.7f * t; v.scaleY = 0.3f + 0.7f * t
        }
        step(if (appear) 0f else 1f)
        ValueAnimator.ofFloat(if (appear) 0f else 1f, if (appear) 1f else 0f).apply {
            duration = if (appear) 360L else 260L
            interpolator = if (appear) android.view.animation.OvershootInterpolator(1.2f)
                else android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { step(it.animatedValue as Float) }
            if (!appear) addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    (v.parent as? ViewGroup)?.removeView(v)
                }
            })
            start()
        }
    }

    // Cada sticker se guarda como "valor" (esquina) o "valor<tab>x<tab>y" (libre), uno por línea
    private class Placed(val value: String, val x: Float?, val y: Float?, val scale: Float = 1f) {
        fun text() = if (x == null || y == null) value else "$value\t$x\t$y\t$scale"
    }

    private fun placed(stored: String?) = stored.orEmpty().split('\n').filter { it.isNotEmpty() }.map {
        val p = it.split('\t')
        Placed(p[0], p.getOrNull(1)?.toFloatOrNull(), p.getOrNull(2)?.toFloatOrNull(),
            p.getOrNull(3)?.toFloatOrNull() ?: 1f)
    }

    private val bubbles = java.util.WeakHashMap<View, Msg>()
    private val rowTimes = java.util.WeakHashMap<View, Long>() // filas del chat y su hora

    private fun saveStickers(m: Msg, list: List<Placed>) {
        val key = "sticker_${m.date}"
        val value = list.joinToString("\n") { it.text() }.ifEmpty { null }
        prefs(this).edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        Red.mark(this, m, "sticker", value)
    }

    private var activeDrag: Drag? = null
    private var pinchSpan = 0f
    private var pinchScale = 1f
    private var swallow = false

    // El sticker sigue al dedo; al soltarlo queda donde caiga sobre cualquier burbuja
    private inner class Drag(val value: String, val from: Msg?, val index: Int, var scale: Float = 1f) : StickerDrag {
        private val root = findViewById<FrameLayout>(android.R.id.content)
        private val side = dp(64)
        private var ghost: View? = null

        fun resize(to: Float) {
            scale = to.coerceIn(0.7f, 3.5f)
            ghost?.let { it.animate().cancel(); it.scaleX = 1.3f * scale; it.scaleY = it.scaleX }
        }

        override fun move(x: Float, y: Float) {
            activeDrag = this
            val view = ghost ?: stickerFace(value, 40f).apply {
                elevation = dp(30).toFloat()
                outlineProvider = null; scaleX = 0.5f; scaleY = 0.5f
                root.addView(this, FrameLayout.LayoutParams(side, side))
                animate().scaleX(1.3f * scale).scaleY(1.3f * scale).setDuration(150).start()
                ghost = this
            }
            val at = IntArray(2); root.getLocationOnScreen(at)
            view.translationX = x - at[0] - side / 2f
            view.translationY = y - at[1] - side / 2f
        }

        override fun end(x: Float, y: Float, cancelled: Boolean) {
            val rawX = x
            val rawY = y
            val view = ghost ?: return
            ghost = null
            activeDrag = null
            val at = IntArray(2)
            val target = if (cancelled) null else bubbles.entries.toList().firstOrNull { (v, _) ->
                if (!v.isAttachedToWindow || !v.isShown) false else {
                    v.getLocationOnScreen(at)
                    rawX >= at[0] - dp(24) && rawX <= at[0] + v.width + dp(24) &&
                        rawY >= at[1] - dp(24) && rawY <= at[1] + v.height + dp(24)
                }
            }?.let { (v, m) ->
                v.getLocationOnScreen(at)
                m to Placed(value, ((rawX - at[0]) / v.width).coerceIn(0f, 1f), ((rawY - at[1]) / v.height).coerceIn(0f, 1f), scale)
            }
            view.animate().alpha(0f).scaleX(1f).scaleY(1f).setDuration(150)
                .withEndAction { root.removeView(view) }.start()
            if (cancelled) return
            // Si ya estaba puesto y se suelta fuera de las burbujas, se quita
            val origin = from
            if (origin != null) {
                val old = placed(prefs(this@MainActivity).getString("sticker_${origin.date}", null)).toMutableList()
                if (index in old.indices) old.removeAt(index)
                if (target != null && target.first.date == origin.date) old.add(target.second)
                saveStickers(origin, old)
            }
            if (target != null && target.first.date != origin?.date) saveStickers(target.first,
                placed(prefs(this@MainActivity).getString("sticker_${target.first.date}", null)) + target.second)
            fill()
        }
    }

    private fun dragMark(mark: View, value: String, m: Msg, index: Int, scale: Float) {
        var drag: Drag? = null
        var x = 0f
        var y = 0f
        mark.setOnTouchListener { _, e ->
            x = e.rawX; y = e.rawY
            val d = drag ?: return@setOnTouchListener false
            if (e.actionMasked == MotionEvent.ACTION_MOVE) d.move(x, y)
            else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                drag = null; mark.alpha = 1f
                d.end(x, y, e.actionMasked == MotionEvent.ACTION_CANCEL)
            }
            true
        }
        mark.setOnLongClickListener {
            mark.parent?.requestDisallowInterceptTouchEvent(true)
            mark.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            drag = Drag(value, m, index, scale).also { it.move(x, y) }
            mark.alpha = 0f
            true
        }
    }

    private fun withSticker(view: View, m: Msg, mine: Boolean): View {
        val own = placed(prefs(this).getString("sticker_${m.date}", null))
        val other = placed(prefs(this).getString("sticker_in_${m.date}", null))
        if (own.isEmpty() && other.isEmpty()) { bubbles[view] = m; return view }
        // Sin posición: recibidos en la esquina inferior derecha, míos en la izquierda
        val side = if (mine) Gravity.END else Gravity.START
        val corner = if (mine) Gravity.START else Gravity.END
        val free = ArrayList<Pair<View, Placed>>()
        val wrap = object : FrameLayout(this) {
            private var extra = 0
            // En cualquier lista o vista previa, los contenedores no deben cortar el sticker
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                var up = parent
                var level = 0
                while (up is ViewGroup && up !is android.widget.ScrollView && level++ < 4) {
                    up.clipChildren = false; up.clipToPadding = false; up = up.parent
                }
            }
            // La fila crece para que un sticker que sobresale por abajo no se recorte
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, h)
                extra = free.maxOfOrNull { (mark, at) ->
                    (at.y!! * view.measuredHeight + mark.measuredHeight / 2f + dp(6) - view.measuredHeight).toInt()
                }?.coerceAtLeast(0) ?: 0
                setMeasuredDimension(measuredWidth, measuredHeight + extra)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                // Los de esquina se quedan junto a la burbuja
                for (i in 0 until childCount) {
                    val child = getChildAt(i)
                    val gravity = (child.layoutParams as FrameLayout.LayoutParams).gravity
                    if (gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) child.offsetTopAndBottom(-extra)
                }
                free.forEach { (mark, at) ->
                    mark.offsetLeftAndRight(view.left + (at.x!! * view.width).toInt() - mark.width / 2 - mark.left)
                    mark.offsetTopAndBottom(view.top + (at.y!! * view.height).toInt() - mark.height / 2 - mark.top)
                }
            }
        }
        wrap.clipChildren = false; wrap.clipToPadding = false
        val cornered = (own + other).any { it.x == null || it.y == null }
        wrap.addView(view, FrameLayout.LayoutParams(-2, -2, side).apply {
            bottomMargin = if (cornered) dp(20) else 0
            if (mine) leftMargin = dp(14) else rightMargin = dp(14)
        })
        bubbles[view] = m
        var shift = 0
        listOf(own to false, other to true).forEach { (items, theirs) ->
            items.forEachIndexed { i, item ->
                val mark = stickerMark(item.value, m, theirs, if (mine) -12f else 12f, item.scale)
                val box = (dp(46) * item.scale).toInt()
                if (!theirs) dragMark(mark, item.value, m, i, item.scale)
                if (item.x == null || item.y == null) {
                    wrap.addView(mark, FrameLayout.LayoutParams(box, box, Gravity.BOTTOM or corner).apply {
                        if (mine) leftMargin = shift else rightMargin = shift
                    })
                    shift += dp(36)
                } else {
                    free.add(mark to item)
                    wrap.addView(mark, FrameLayout.LayoutParams(box, box))
                }
            }
        }
        return wrap
    }

    // Azul = mía. Gris con foto = de la otra persona
    private fun withReaction(source: View, m: Msg, mine: Boolean): View {
        val view = withSticker(source, m, mine)
        val own = prefs(this).getString("react_${m.date}", null)
        val other = prefs(this).getString("react_in_${m.date}", null)
        if (own == null && other == null) return view
        val wrap = FrameLayout(this)
        wrap.clipChildren = false; wrap.clipToPadding = false
        wrap.addView(view, FrameLayout.LayoutParams(-2, -2, if (mine) Gravity.END else Gravity.START).apply {
            topMargin = dp(18); if (mine) leftMargin = dp(14) else rightMargin = dp(14)
        })
        val corner = Gravity.TOP or (if (mine) Gravity.START else Gravity.END)
        val both = own != null && other != null
        listOf(other to true, own to false).forEach { (value, theirs) ->
            if (value == null) return@forEach
            val mark = FrameLayout(this)
            mark.addView(Tapback(this, value, if (theirs) soft else blue, !mine, if (theirs) fg else Color.WHITE,
                if (both) bg else Color.TRANSPARENT),
                FrameLayout.LayoutParams(dp(40), dp(44)))
            if (theirs && showFaces()) mark.addView(avatar(m.address, 18),
                FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or (if (mine) Gravity.START else Gravity.END)))
            mark.setOnClickListener { reactionCard(m) }
            // En la esquina izquierda la mía va a la derecha; en la derecha, la de la otra persona a la izquierda
            val shift = if (both && theirs != mine) dp(24) else 0
            wrap.addView(mark, FrameLayout.LayoutParams(dp(40), dp(46), corner).apply {
                if (mine) leftMargin = shift else rightMargin = shift
            })
        }
        return wrap
    }

    // Tarjeta superior de iMessage: cada reacción con la foto de quien la puso
    private fun reactionCard(m: Msg) {
        closeProfile()
        val root = findViewById<FrameLayout>(android.R.id.content)
        val shade = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(90, 0, 0, 0)); setOnClickListener { closeProfile() }
        }
        val card = LinearLayout(this).apply {
            gravity = Gravity.CENTER; isClickable = true; elevation = dp(8).toFloat()
            background = round(if (dark) Color.rgb(44, 44, 46) else Color.WHITE).apply { cornerRadius = dp(32).toFloat() }
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        val panel = if (dark) Color.rgb(44, 44, 46) else Color.WHITE
        val groups = LinkedHashMap<Pair<Boolean, String>, MutableList<Boolean>>()
        listOf("react_" to false, "react_in_" to true, "sticker_" to false, "sticker_in_" to true).forEach { (kind, theirs) ->
            val stored = prefs(this).getString("$kind${m.date}", null) ?: return@forEach
            val tapback = kind.startsWith("react")
            val values = if (tapback) listOf(stored) else placed(stored).map { it.value }.distinct()
            values.forEach { groups.getOrPut(tapback to it) { mutableListOf() }.add(theirs) }
        }
        groups.forEach { (reaction, people) ->
            val (tapback, value) = reaction
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val mine = false in people
            val mark: View = if (tapback) Tapback(this, value, if (mine) blue else soft, false,
                if (mine) Color.WHITE else fg) else stickerFace(value, 30f)
            column.addView(mark, LinearLayout.LayoutParams(dp(44), dp(48)))
            val faces = LinearLayout(this).apply { gravity = Gravity.CENTER }
            // La otra persona primero y la mía encima, como en las encuestas
            people.sortedDescending().forEachIndexed { i, theirs ->
                val face: View = if (theirs) avatar(m.address, 44) else label("Tú".tr, 15f, Color.WHITE).apply {
                    gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(blue) }
                }
                val ring = FrameLayout(this).apply { background = round(panel); setPadding(dp(2), dp(2), dp(2), dp(2)) }
                ring.addView(face, FrameLayout.LayoutParams(-1, -1))
                faces.addView(ring, LinearLayout.LayoutParams(dp(48), dp(48)).apply { if (i > 0) leftMargin = -dp(14) })
            }
            column.addView(faces, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
            val names = people.sortedDescending().joinToString(" y ") { if (it) who(m.address).name else "Tú".tr }
            val width = if (people.size > 1) 116 else 72
            column.addView(label(names, 11f, dim).apply {
                gravity = Gravity.CENTER; maxLines = if (people.size > 1) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(dp(width - 4), -2))
            card.addView(column, LinearLayout.LayoutParams(dp(width), -2))
        }
        shade.addView(card, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(70) })
        root.addView(shade)
        sheet = shade
        dismiss = { closeProfile() }
        card.scaleX = 0.6f; card.scaleY = 0.6f
        card.animate().scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
    }

    // ¿El chat abierto tiene un fondo distinto al predeterminado?
    private fun wallOn() = chat?.let { Fondos.has(this, key(it)) } == true

    // Textos e iconos que van directo sobre el fondo: blancos u oscuros según lo claro que sea
    private var wallTone: Pair<String, Boolean>? = null

    private fun lightWall(): Boolean {
        val id = chat?.let { key(it) } ?: return false
        val state = "$id/${Fondos.current(this, id)}/$dark/${Fondos.photoFile(this, id).lastModified()}"
        wallTone?.let { if (it.first == state) return it.second }
        val art = Fondos.drawable(this, id, dark) ?: return false
        val small = android.graphics.Bitmap.createBitmap(18, 36, android.graphics.Bitmap.Config.ARGB_8888)
        art.setBounds(0, 0, 18, 36); art.draw(Canvas(small))
        var sum = 0.0
        for (x in 0 until 18) for (y in 0 until 36) sum += Color.luminance(small.getPixel(x, y))
        return (sum / (18 * 36) > 0.55).also { wallTone = state to it }
    }

    // Sin fondo se queda el color de siempre
    private fun onWall(normal: Int = dim) = if (!wallOn()) normal
        else if (lightWall()) Color.argb(185, 0, 0, 0) else Color.argb(240, 255, 255, 255)

    // Sombra suave para que el blanco no se pierda en las zonas claras
    private fun <T : TextView> T.readable(): T = apply {
        if (wallOn() && !lightWall()) setShadowLayer(3 * resources.displayMetrics.density, 0f,
            resources.displayMetrics.density, Color.argb(90, 0, 0, 0))
    }

    private fun skin(mine: Boolean, tail: Boolean): Bubble {
        val density = resources.displayMetrics.density
        return if (mine) Bubble(blue, true, tail, density)
        else if (wallOn()) Bubble(if (dark) Color.argb(95, 30, 30, 40) else Color.argb(150, 255, 255, 255),
            false, tail, density, rim = true)
        else Bubble(soft, false, tail, density)
    }

    // De uno a tres emojis (sin texto) se muestran grandes y sin burbuja
    private fun jumbo(t: CharSequence): Boolean {
        val text = t.toString().filterNot { it.isWhitespace() }
        if (text.isEmpty()) return false
        val it = android.icu.text.BreakIterator.getCharacterInstance()
        it.setText(text)
        var start = it.first()
        var end = it.next()
        var count = 0
        while (end != android.icu.text.BreakIterator.DONE) {
            val one = text.substring(start, end)
            val c = one.codePointAt(0)
            val emoji = c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF ||
                c == 0x203C || c == 0x2049 || '\u20E3' in one || '\uFE0F' in one
            if (!emoji || ++count > 3) return false
            start = end; end = it.next()
        }
        return true
    }

    // Desplaza el chat con suavidad hasta un mensaje y lo resalta con un pequeño latido
    private fun glideTo(target: View) {
        val pane = scroll ?: return
        var y = 0
        var view: View? = target
        while (view != null && view !== list) { y += view.top; view = view.parent as? View }
        val end = (y - dp(160)).coerceIn(0, maxOf(0, pane.getChildAt(0).height - pane.height))
        android.animation.ObjectAnimator.ofInt(pane, "scrollY", pane.scrollY, end).apply {
            duration = 450; interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    target.animate().scaleX(1.07f).scaleY(1.07f).setDuration(140)
                        .withEndAction { target.animate().scaleX(1f).scaleY(1f).setDuration(180).start() }.start()
                }
            })
            start()
        }
    }

    // Estado del último mensaje propio, si salió por internet
    private fun receipt(date: Long): String {
        val saved = prefs(this)
        val read = saved.getLong("read_$date", 0L)
        return when {
            read > 0L -> "Leído ".tr + android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(read))
            saved.getBoolean("delivered_$date", false) -> "Entregado".tr
            else -> "Enviado".tr
        }
    }

    private fun fillChat(box: LinearLayout, to: String) {
        val thread = android.provider.Telephony.Threads.getOrCreateThreadId(this, to).toString()
        val loaded = load("thread_id=?", arrayOf(thread)).asReversed()
        placeHeader?.takeIf { it.first == to }?.second?.invoke(loaded)
        // Puntitos antes de mostrar un mensaje recibido (decorativos: el SMS no avisa cuando escriben)
        val now = SystemClock.uptimeMillis()
        val latest = loaded.lastOrNull()
        if (dotsAfter == 0L && seenThread == thread && latest != null && latest.date > seenLast &&
            latest.type == Sms.MESSAGE_TYPE_INBOX && picked == null && jump == 0L) {
            dotsAfter = seenLast; dotsUntil = now + 1600
            box.postDelayed({ fill() }, 1600)
        }
        val typing = dotsAfter != 0L && now < dotsUntil
        if (!typing) dotsAfter = 0L
        val visible = if (typing) loaded.filterNot { it.type == Sms.MESSAGE_TYPE_INBOX && it.date > dotsAfter } else loaded
        if (limitChat != to) { limitChat = to; limit = 60 }
        // Si se viene de la búsqueda, incluye hasta el mensaje buscado
        if (jump != 0L) limit = maxOf(limit, visible.count { it.date >= jump } + 5)
        val msgs = visible.takeLast(limit)
        val hour = DateUtils.HOUR_IN_MILLIS
        box.addView(label(service(to), 12f, onWall()).readable().apply {
            gravity = Gravity.CENTER; includeFontPadding = false; setPadding(0, dp(8), 0, 0)
        })
        val secure = LinearLayout(this).apply { gravity = Gravity.CENTER }
        secure.addView(Icon(this, "lock", onWall(), 29f), LinearLayout.LayoutParams(sp(16), sp(16)))
        secure.addView(label("Encrypted".tr, 12f, onWall()).readable().apply { includeFontPadding = false; setPadding(dp(2), 0, 0, 0) })
        box.addView(secure)
        hasOlder = visible.size > msgs.size
        if (hasOlder) box.addView(Skeleton(this, dark, true, 3))
        // ¿Llegó o se envió un mensaje nuevo en este chat?
        val before = scroll?.scrollY ?: 0
        val newest = msgs.lastOrNull()?.date ?: 0L
        val fresh = seenThread == thread && newest > seenLast && picked == null && jump == 0L
        if (fresh) { riseAfter = seenLast; riseStart = SystemClock.uptimeMillis(); riseShift = -1 }
        seenThread = thread; seenLast = newest
        val rising = SystemClock.uptimeMillis() - riseStart < 380
        var first = -1
        // A qué mensaje responde cada respuesta y cuántas tiene cada original
        val parents = parentsOf(loaded)
        val replies = parents.entries.groupBy({ it.value.date }, { it.key })
        val places = HashMap<Long, View>() // dónde quedó dibujado cada mensaje
        fun goTo(date: Long) {
            val view = places[date]
            if (view != null) glideTo(view)
            else { jump = date; fill() } // es anterior a lo cargado
        }
        fun talkOf(original: Msg) = listOf(original) + loaded.filter { parents[it.date]?.date == original.date }
        fun counter(original: Msg, count: Int) = label(if (count == 1) "1 respuesta" else "$count respuestas", 12f, onWall(blue)).readable().apply {
            typeface = Typeface.DEFAULT_BOLD; setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { showThread(talkOf(original)) }
        }
        var grouped = 0
        msgs.forEachIndexed { i, m ->
            // Las siguientes del grupo ya se dibujaron con la primera
            if (grouped > 0) { grouped--; return@forEachIndexed }
            val group = mutableListOf(m)
            if (picked == null && stackable(m)) while (true) {
                val x = msgs.getOrNull(i + group.size) ?: break
                if (x.date - group.last().date > 2 * DateUtils.MINUTE_IN_MILLIS || x.type != m.type || !stackable(x)) break
                group.add(x)
            }
            grouped = group.size - 1
            val stacked = group.size > 1
            if (rising && first < 0 && m.date > riseAfter) first = box.childCount
            val mine = m.type != Sms.MESSAGE_TYPE_INBOX
            val prev = msgs.getOrNull(i - 1)
            val next = msgs.getOrNull(i + group.size)
            val end = group.last()
            if (prev == null || m.date - prev.date > hour)
                box.addView(label("", 13f, onWall(fg)).readable().apply {
                    text = stamp(m.date)
                    gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6))
                })
            val tail = next == null || next.date - end.date > hour || (next.type != Sms.MESSAGE_TYPE_INBOX) != mine
            // A remitentes desconocidos se les deja la dirección a la vista
            val answer = answerParts(m.body)
            val body = answer?.second ?: m.body
            val text = caption(body, Links.first(body), mine || who(to).name != to)
            val big = m.image == null && jumbo(text)
            val bubble = label(text, if (big) 48f else 17f, if (mine) Color.WHITE else fg).apply {
                if (!big) background = skin(mine, tail)
                if (big) setPadding(dp(4), 0, dp(4), 0)
                else setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4
            }
            val wrap = StaticLayout.Builder.obtain(text, 0, text.length, bubble.paint, bubble.maxWidth - dp(34)).build()
            if (wrap.lineCount > 8 && m.date !in expanded && m.date != jump) {
                val short = SpannableStringBuilder(text.substring(0, wrap.getLineEnd(7)).trimEnd() + "…\n")
                val start = short.length
                short.append("Leer más".tr)
                short.setSpan(UnderlineSpan(), start, short.length, 0)
                short.setSpan(StyleSpan(Typeface.BOLD), start, short.length, 0)
                bubble.text = short
                bubble.setOnClickListener {
                    expanded.add(m.date); bubble.text = text
                    Efectos.show(bubble, m, text)
                }
            } else Efectos.show(bubble, m, text)
            val marks = picked
            Detectar.locked = marks != null
            val url = if (stacked) null else Links.first(body)
            val card = url?.let { linkCard(it, mine, tail, mine || who(to).name != to) }
            val onlyLink = card != null && (text.isEmpty() || body.trim() == url)
            val special = if (stacked) null else rich(m, to, body, text)
            val shown: View = if (special != null) special
                else if (stacked) photoStack(group) else if (onlyLink) card!! else if (m.image != null) photoBubble(m, bubble) else bubble
            if (card != null && !onlyLink) bubble.background = skin(mine, false)
            if (card != null) {
                if (marks == null) card.setOnLongClickListener { actions(m); true }
            }
            if (group.any { it.date == jump }) scroll?.postDelayed({
                glideTo(shown); jump = 0L
            }, 300)
            group.forEach { places[it.date] = shown }
            val side = if (mine) Gravity.END else Gravity.START
            val reacted = group.firstOrNull { x -> listOf("react_", "react_in_", "sticker_", "sticker_in_").any { prefs(this).contains("$it${x.date}") } } ?: m
            val placed = withReaction(shown, reacted, mine)
            val spacing = if (tail) 6 else 0
            // Respuesta: cita del original, línea del hilo y luego el mensaje
            val original = parents[m.date]
            val threaded = answer != null && marks == null
            val target: LinearLayout = if (!threaded) box else ThreadBox(this, Color.argb(110, 142, 142, 147)).also {
                box.addView(it, LinearLayout.LayoutParams(-1, -2))
            }
            // Las respuestas seguidas al mismo mensaje comparten una sola cita
            if (threaded && (original == null || (original.date != prev?.date && prev?.let { parents[it.date]?.date } != original.date))) {
                val theirs = original?.let { it.type == Sms.MESSAGE_TYPE_INBOX } ?: !mine
                val quoted = original?.let { Links.first(plainBody(it.body)) }
                val ghost: View = if (quoted != null) linkCard(quoted, !theirs, false,
                    !theirs || who(to).name != to, dp(240)).apply {
                    alpha = 0.6f; setOnClickListener { showThread(talkOf(original!!)) }
                } else label(shortText(answer!!.first), 13f, onWall(if (theirs) dim else blue)).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = resources.displayMetrics.widthPixels * 2 / 3
                    setPadding(dp(13), dp(6), dp(13), dp(6))
                    background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setStroke(dp(1), onWall(if (theirs) dim else blue)) }
                    if (wallOn() && theirs) background = skin(false, false)
                    if (original != null) setOnClickListener { showThread(talkOf(original)) }
                }
                val quote: View = if (!theirs || !showFaces()) ghost else withFace(ghost, original?.address ?: m.address).apply { getChildAt(0).alpha = 0.6f }
                target.addView(quote, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = if (theirs) Gravity.START else Gravity.END
                    leftMargin = dp(if (theirs && showFaces()) 4 else 40); rightMargin = dp(16); topMargin = dp(8)
                })
                if (original != null) target.addView(counter(original, replies[original.date]?.size ?: 1),
                    LinearLayout.LayoutParams(-2, -2).apply {
                        gravity = if (theirs) Gravity.START else Gravity.END; leftMargin = dp(40); rightMargin = dp(16)
                    })
                (target as ThreadBox).from = quote
            }
            val indent = dp(if (threaded && !mine) 40 else 10)
            if (marks == null) {
                if (!stacked) shown.setOnLongClickListener { actions(m); true }
                val content = if (m.type != Sms.MESSAGE_TYPE_FAILED) placed else LinearLayout(this).apply {
                    gravity = Gravity.BOTTOM
                    addView(placed, LinearLayout.LayoutParams(-2, -2))
                    addView(label("!", 16f, Color.RED).apply {
                        gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(2), Color.RED) }
                        setOnClickListener { retryCard(this, m) }
                    }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(8); bottomMargin = dp(6) })
                }
                val face = threaded && !mine && showFaces()
                val item = SwipeReply(this, blue, dark) { startReply(m) }
                item.addView(if (!face) content else withFace(content, m.address))
                rowTimes[item] = m.date
                target.addView(item, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = side; leftMargin = if (face) dp(4) else indent; rightMargin = dp(10); topMargin = dp(2); bottomMargin = dp(spacing)
                })
                (target as? ThreadBox)?.to = item
            } else {
                val row = FrameLayout(this)
                // Los stickers sobresalen de la burbuja: que ningún contenedor los recorte
                row.clipChildren = false; row.clipToPadding = false
                (box as? ViewGroup)?.clipChildren = false
                val check = Icon(this, "check", Color.WHITE)
                fun paint() {
                    check.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        if (m.date in marks) setColor(blue) else setStroke(dp(2), onWall())
                    }
                    check.color = if (m.date in marks) Color.WHITE else Color.TRANSPARENT
                    check.invalidate()
                }
                paint()
                row.addView(check, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = dp(12) })
                row.addView(placed, FrameLayout.LayoutParams(-2, -2, side).apply {
                    leftMargin = dp(if (mine) 10 else 46); rightMargin = dp(10)
                })
                val pick = View.OnClickListener { if (!marks.remove(m.date)) marks.add(m.date); paint() }
                row.setOnClickListener(pick); shown.setOnClickListener(pick)
                box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(spacing) })
            }
            if (card != null && !onlyLink) target.addView(card, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = side; leftMargin = indent; rightMargin = dp(10); bottomMargin = dp(spacing)
            })
            val parent = group.firstOrNull { replies[it.date] != null } ?: m
            val answers = replies[parent.date]?.size ?: 0
            if (answers > 0 && marks == null) box.addView(counter(parent, answers), LinearLayout.LayoutParams(-2, -2).apply {
                gravity = side; leftMargin = dp(10); rightMargin = dp(16)
            })
            val status = when {
                m.type == Sms.MESSAGE_TYPE_FAILED -> "No enviado".tr
                m.type == Sms.MESSAGE_TYPE_OUTBOX -> "Enviando…".tr
                mine && next == null -> receipt(m.date)
                else -> null
            }
            if (status != null) box.addView(label(status, 11f, if (status == "No enviado".tr) Color.RED else onWall()).readable().apply {
                gravity = Gravity.END; setPadding(0, 0, dp(18), 0)
                if (status == "No enviado".tr) typeface = Typeface.DEFAULT_BOLD
            })
        }
        val remote = Red.isTyping(to)
        val dots = typing || remote
        val had = dotsFor == to
        val last = visible.lastOrNull()?.date ?: 0L
        // Se va suave solo si dejó de escribir; si llegó el mensaje, lo reemplaza
        if (dots || (had && last == dotsLast)) {
            val bubble = TypingDots(this, if (dark) Color.rgb(38, 38, 41) else soft, dim)
            if (wallOn()) bubble.background = skin(false, true)
            box.addView(bubble, LinearLayout.LayoutParams(dp(66), dp(40)).apply {
                gravity = Gravity.START; leftMargin = dp(10); topMargin = dp(2); bottomMargin = dp(6)
            })
            if (dots && !had) animateDots(bubble, true) else if (!dots) animateDots(bubble, false)
        }
        dotsFor = if (dots) to else null
        dotsLast = last
        val end = box.childCount
        if (prefs(this).getBoolean("mute_" + key(to), false)) box.addView(mutedNote(to))
        fillLater(box, to)
        markRead(thread, to)
        Red.read(this, to)
        updateBadge(thread)
        if (rising && first >= 0) { holder = null; rise(box, first, end, before) }
        else if (jump == 0L) hold(restore ?: 0)
        restore = null
    }
}

data class Later(val id: Long, val to: String, val text: String, val at: Long) {
    companion object {
        fun all(c: Context): List<Later> = try {
            val a = org.json.JSONArray(prefs(c).getString("later", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { Later(it.getLong("id"), it.getString("to"), it.getString("text"), it.getLong("at")) }
        } catch (e: Exception) { emptyList() }

        private fun save(c: Context, items: List<Later>) {
            val a = org.json.JSONArray()
            items.forEach { a.put(org.json.JSONObject().put("id", it.id).put("to", it.to).put("text", it.text).put("at", it.at)) }
            prefs(c).edit().putString("later", a.toString()).commit()
        }

        private fun pending(c: Context, id: Long) = PendingIntent.getBroadcast(c, 0,
            Intent(c, LaterReceiver::class.java).setData(Uri.parse("later:$id")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun schedule(c: Context, item: Later) {
            val alarms = c.getSystemService(AlarmManager::class.java)
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, pending(c, item.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, pending(c, item.id))
        }

        fun scheduleAll(c: Context) = all(c).forEach { schedule(c, it) }

        fun add(c: Context, to: String, text: String, at: Long): Long {
            val item = Later(System.currentTimeMillis(), to, text, at)
            save(c, all(c) + item); schedule(c, item)
            return item.id
        }

        fun remove(c: Context, id: Long) {
            c.getSystemService(AlarmManager::class.java).cancel(pending(c, id))
            save(c, all(c).filter { it.id != id })
        }
    }
}

// Envía el mensaje programado; tras reiniciar o actualizar vuelve a poner las alarmas
class LaterReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.data?.schemeSpecificPart?.toLongOrNull()
        if (id == null) { Later.scheduleAll(c); return }
        val item = Later.all(c).firstOrNull { it.id == id } ?: return
        Later.remove(c, id)
        send(c, item.to, item.text)
    }
}

// Rueda giratoria para elegir fecha y hora
class Wheel(context: Context, private val items: List<String>, private val loop: Boolean,
    private val on: Int, private val off: Int, private val align: Paint.Align) : View(context) {
    var changed: () -> Unit = {}
    private val d = resources.displayMetrics.density
    private val step = 34 * d
    private var pos = 0f
    private var last = 0f
    private var downY = 0f
    private var tracker: VelocityTracker? = null
    private var anim: android.animation.ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 21 * d; textAlign = align }

    val index get() = Math.floorMod(Math.round(pos), items.size)
    fun select(i: Int) { anim?.cancel(); pos = i.toFloat(); invalidate() }

    override fun onDraw(c: Canvas) {
        val cy = height / 2f
        val radius = height / 2f - 4 * d
        val x = when (align) { Paint.Align.RIGHT -> width - 8 * d; else -> width / 2f }
        val middle = Math.round(pos)
        for (i in middle - 7..middle + 7) {
            if (!loop && (i < 0 || i >= items.size)) continue
            val k = i - pos
            val angle = k * step / radius
            if (Math.abs(angle) > 1.45f) continue
            val y = cy + radius * Math.sin(angle.toDouble()).toFloat()
            val flat = Math.cos(angle.toDouble()).toFloat()
            paint.color = if (Math.abs(k) < 0.5f) on else off
            paint.alpha = (Color.alpha(paint.color) * flat).toInt() // respeta la transparencia del tono
            c.save(); c.scale(1f, flat, x, y)
            c.drawText(items[Math.floorMod(i, items.size)], x, y - (paint.ascent() + paint.descent()) / 2, paint)
            c.restore()
        }
    }

    private fun limit(p: Float) = if (loop) p else p.coerceIn(0f, items.size - 1f)

    private fun spin(target: Float) {
        anim?.cancel()
        anim = android.animation.ValueAnimator.ofFloat(pos, target).apply {
            duration = (250 + Math.abs(target - pos) * 25).toLong().coerceAtMost(900)
            interpolator = android.view.animation.DecelerateInterpolator(2f)
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) changed() }
            })
            start()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                anim?.cancel(); last = e.y; downY = e.y
                tracker = VelocityTracker.obtain().apply { addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                pos = limit(pos - (e.y - last) / step); last = e.y; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.computeCurrentVelocity(1000)
                val speed = tracker?.yVelocity ?: 0f
                tracker?.recycle(); tracker = null
                val tap = Math.abs(e.y - downY) < 6 * d
                val move = if (tap) (e.y - height / 2f) / step else -speed * 0.18f / step
                spin(limit(Math.round(pos + move).toFloat()))
            }
        }
        return true
    }
}

// Reacción: círculo con dos puntitos apuntando a la burbuja
class Tapback(context: Context, private val value: String, private val color: Int, private val right: Boolean,
    private val ink: Int = Color.WHITE, private val ring: Int = Color.TRANSPARENT) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    override fun onDraw(c: Canvas) {
        val u = width / 40f
        c.scale(u, u)
        if (right) c.scale(-1f, 1f, 20f, 0f)
        paint.color = ring
        c.drawCircle(20f, 18f, 18f, paint)
        paint.color = color
        c.drawCircle(20f, 18f, if (ring == Color.TRANSPARENT) 17f else 16f, paint)
        c.drawCircle(10f, 32f, 5f, paint)
        c.drawCircle(5f, 40f, 2.5f, paint)
        if (right) c.scale(-1f, 1f, 20f, 0f)
        val x = 20f
        paint.color = ink
        if (value == "HAHA") {
            paint.textSize = 10f
            c.drawText("HA", x, 17f, paint); c.drawText("HA", x, 27f, paint)
        } else {
            paint.textSize = 18f
            c.drawText(value, x, 18f - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }
}

// Globo "escribiendo" con tres puntos que se encienden por turnos
class TypingDots(context: Context, color: Int, private val dot: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { background = Bubble(color, false, true, d) }
    override fun onDraw(c: Canvas) {
        val phase = (SystemClock.uptimeMillis() % 1200) / 1200f
        val center = width / 2f + 3 * d
        for (i in 0..2) {
            val wave = Math.max(0.0, Math.sin(2 * Math.PI * (phase - i * 0.18))).toFloat()
            paint.color = dot; paint.alpha = (110 + 145 * wave).toInt()
            c.drawCircle(center + (i - 1) * 13 * d, height / 2f, (4f + 0.6f * wave) * d, paint)
        }
        postInvalidateOnAnimation()
    }
}

// Símbolo dentro de una línea de texto, proporcional a las mayúsculas
class CapSpan(private val context: Context, private val name: String, private val scale: Float) : android.text.style.ReplacementSpan() {
    private fun cap(paint: Paint) = android.graphics.Rect().also { paint.getTextBounds("H", 0, 1, it) }.height().toFloat()

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return Math.ceil((cap(paint) * scale).toDouble()).toInt()
    }

    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        // Centrado con las mayúsculas; el chevron mide de alto lo mismo que ellas
        val side = cap(paint) * scale
        val longest = if (name == "moon") 20.0434f else 17.2969f
        Glifos.draw(context, c, name, x + side / 2f, y - cap(paint) / 2f, side * 20.5381f / longest, paint.color)
    }
}
