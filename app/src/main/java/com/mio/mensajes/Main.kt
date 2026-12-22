package com.mio.mensajes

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
import android.animation.LayoutTransition
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.*
import android.widget.*

fun send(c: Context, to: String, text: String) {
    val v = ContentValues().apply {
        put(Sms.ADDRESS, to); put(Sms.BODY, text); put(Sms.TYPE, Sms.MESSAGE_TYPE_OUTBOX)
        put(Sms.DATE, System.currentTimeMillis()); put(Sms.READ, 1)
    }
    val uri = c.contentResolver.insert(Sms.CONTENT_URI, v) ?: return
    try {
        @Suppress("DEPRECATION") val sm = SmsManager.getDefault()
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

fun notify(c: Context, from: String, body: String) {
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("sms", "Mensajes", NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(c, from.hashCode(),
        Intent(c, MainActivity::class.java).setData(Uri.fromParts("smsto", from, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    nm.notify(from.hashCode(), Notification.Builder(c, "sms").setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle(from).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
        .setContentIntent(open).setAutoCancel(true).build())
}

class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) =
        notify(c, "MMS recibido", "Esta versión aún no puede descargarlo.")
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

data class Msg(val thread: Long, val address: String, val body: String, val date: Long, val type: Int, val read: Boolean)
data class Who(val name: String, val photo: String?)

class Bubble(private val color: Int, private val mine: Boolean, private val tail: Boolean, private val d: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@Bubble.color }
    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat(); val t = 6 * d
        val r = minOf(19 * d, h / 2)
        c.save()
        if (!mine) c.scale(-1f, 1f, w / 2, h / 2)
        c.drawRoundRect(0f, 0f, w - t, h, r, r, paint)
        if (tail) c.drawPath(Path().apply {
            moveTo(w - t, h - 16 * d)
            quadTo(w - t, h - 4 * d, w, h)
            quadTo(w - 10 * d, h + d, w - 18 * d, h - 5 * d)
            close()
        }, paint)
        c.restore()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class Icon(context: Context, private val kind: String, private val color: Int) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun onDraw(c: Canvas) {
        val u = width / 44f
        c.scale(u, u)
        p.color = color; p.strokeWidth = 2.4f
        when (kind) {
            "back" -> c.drawPath(Path().apply { moveTo(25f, 13f); lineTo(16f, 22f); lineTo(25f, 31f) }, p)
            "up" -> c.drawPath(Path().apply { moveTo(22f, 32f); lineTo(22f, 13f); moveTo(14f, 20f); lineTo(22f, 12f); lineTo(30f, 20f) }, p)
            "filter" -> { c.drawLine(12f, 15f, 32f, 15f, p); c.drawLine(15f, 22f, 29f, 22f, p); c.drawLine(19f, 29f, 25f, 29f, p) }
            "plus" -> { c.drawLine(13f, 22f, 31f, 22f, p); c.drawLine(22f, 13f, 22f, 31f, p) }
            "wave" -> floatArrayOf(3f, 8f, 14f, 6f, 3f).forEachIndexed { i, h ->
                c.drawLine(14f + i * 4, 22f - h / 2, 14f + i * 4, 22f + h / 2, p)
            }
            "video" -> {
                c.drawRoundRect(10f, 15f, 27f, 29f, 4f, 4f, p)
                c.drawPath(Path().apply { moveTo(27f, 20f); lineTo(34f, 16f); lineTo(34f, 28f); lineTo(27f, 24f) }, p)
            }
            "compose" -> {
                c.drawPath(Path().apply {
                    moveTo(21f, 12f); lineTo(14f, 12f); quadTo(11f, 12f, 11f, 15f); lineTo(11f, 30f)
                    quadTo(11f, 33f, 14f, 33f); lineTo(29f, 33f); quadTo(32f, 33f, 32f, 30f); lineTo(32f, 23f)
                }, p)
                c.drawLine(20f, 24f, 32f, 12f, p)
            }
        }
    }
}

class Glass(context: Context, private val source: View, private val dark: Boolean, private val fade: Int) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("glass") else null
    init {
        setWillNotDraw(false); elevation = if (fade == 0) 6 * d else 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, minOf(v.height / 2f, 24 * d)); o.alpha = 0.5f
            }
        }
    }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val rad = if (fade == 0) minOf(h / 2, 24 * d) else 0f
        val shape = Path().apply { addRoundRect(0f, 0f, w, h, rad, rad, Path.Direction.CW) }
        val layer = if (fade == 0) c.save() else c.saveLayer(0f, 0f, w, h, null)
        c.clipPath(shape)
        val blur = Build.VERSION.SDK_INT >= 31 && node != null && c.isHardwareAccelerated
        if (Build.VERSION.SDK_INT >= 31 && node != null && c.isHardwareAccelerated) {
            val a = IntArray(2); val b = IntArray(2)
            source.getLocationInWindow(a); getLocationInWindow(b)
            node.setPosition(0, 0, width, height)
            val r = node.beginRecording()
            r.drawColor(if (dark) Color.BLACK else Color.WHITE)
            r.translate((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat())
            source.draw(r)
            node.endRecording()
            node.setRenderEffect(RenderEffect.createBlurEffect(8 * d, 8 * d, Shader.TileMode.CLAMP))
            c.drawRenderNode(node)
        }
        paint.style = Paint.Style.FILL
        paint.color = if (dark) Color.argb(if (blur) 160 else 240, 40, 40, 43)
            else Color.argb(if (blur) 175 else 240, 250, 250, 250)
        if (fade != 0) paint.color = Color.argb(if (blur) 90 else 200, if (dark) 0 else 255, if (dark) 0 else 255, if (dark) 0 else 255)
        c.drawPaint(paint)
        if (fade != 0) {
            val mask = Paint().apply {
                shader = LinearGradient(0f, if (fade > 0) h * 0.4f else h * 0.6f, 0f, if (fade > 0) h else 0f,
                    Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            c.drawRect(0f, 0f, w, h, mask)
        }
        c.restoreToCount(layer)
        if (fade != 0) return
        paint.style = Paint.Style.STROKE; paint.strokeWidth = d
        paint.color = Color.argb(if (dark) 55 else 200, 255, 255, 255)
        c.drawRoundRect(d / 2, d / 2, w - d / 2, h - d / 2, rad, rad, paint)
    }
}

class MainActivity : Activity() {
    private var chat: String? = null
    private var draft = ""
    private var query = ""
    private var onlyUnread = false
    private var list: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var badge: TextView? = null
    private var field: EditText? = null
    private val glasses = ArrayList<Glass>()
    private val people = HashMap<String, Who>()
    private val es = Locale("es", "CO")
    private val blue = Color.rgb(10, 132, 255)
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) Color.BLACK else Color.WHITE
    private val fg get() = if (dark) Color.WHITE else Color.BLACK
    private val soft get() = if (dark) Color.rgb(38, 38, 41) else Color.rgb(233, 233, 235)
    private val line get() = if (dark) Color.rgb(44, 44, 46) else Color.rgb(220, 220, 222)
    private val dim = Color.rgb(142, 142, 147)
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) = fill()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false); window.isNavigationBarContrastEnforced = false
        } else { window.statusBarColor = bg; window.navigationBarColor = bg }
        @Suppress("DEPRECATION")
        if (!dark) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        chat = b?.getString("chat")
        if (b == null) read(intent)
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleHeld(RoleManager.ROLE_SMS))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), 1)
        else ask()
        show()
    }
    override fun onActivityResult(r: Int, c: Int, d: Intent?) {
        if (r != 3) { ask(); return }
        val said = d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        field?.let { it.append(if (it.text.isEmpty()) said else " $said") }
    }
    private fun ask() = requestPermissions(arrayOf("android.permission.READ_SMS", "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS", "android.permission.READ_CONTACTS", "android.permission.POST_NOTIFICATIONS"), 2)
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) { people.clear(); watch(); fill() }
    private fun watch() {
        contentResolver.unregisterContentObserver(observer)
        try { contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer) } catch (_: Exception) {}
    }
    override fun onResume() { super.onResume(); watch(); fill() }
    override fun onPause() { super.onPause(); contentResolver.unregisterContentObserver(observer) }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putString("chat", chat) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); read(i); show() }
    private fun read(i: Intent) {
        i.data?.schemeSpecificPart?.substringBefore('?')?.takeIf { it.isNotBlank() }?.let { chat = it }
        draft = i.getStringExtra("sms_body") ?: i.getStringExtra(Intent.EXTRA_TEXT) ?: ""
    }
    @Deprecated("") override fun onBackPressed() {
        if (chat != null) { chat = null; show() } else super.onBackPressed()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(30).toFloat() }
    private fun label(t: String, size: Float, color: Int = fg) = TextView(this).apply { text = t; textSize = size; setTextColor(color) }
    private fun bold(t: String, size: Float) = label(t, size).apply { typeface = Typeface.DEFAULT_BOLD }
    private fun button(kind: String, color: Int, back: Int, action: () -> Unit) =
        Icon(this, kind, color).apply { background = round(back); setOnClickListener { action() } }

    private fun who(a: String) = people.getOrPut(a) {
        try {
            contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(a)),
                arrayOf(PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)
                ?.use { if (it.moveToFirst()) Who(it.getString(0) ?: a, it.getString(1)) else null } ?: Who(a, null)
        } catch (e: Exception) { Who(a, null) }
    }

    private fun avatar(a: String, size: Int): View {
        val w = who(a)
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(142, 146, 160)) }
        if (w.photo != null) return ImageView(this).apply {
            setImageURI(Uri.parse(w.photo)); scaleType = ImageView.ScaleType.CENTER_CROP
            background = circle; clipToOutline = true
        }
        val initials = w.name.split(" ").filter { it.firstOrNull()?.isLetter() == true }.take(2)
            .joinToString("") { it.take(1).uppercase() }
        return label(initials.ifEmpty { "👤" }, size / 2.6f, Color.WHITE).apply {
            gravity = Gravity.CENTER; background = circle; typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun format(d: Long, p: String) = SimpleDateFormat(p, es).format(Date(d))
    private fun day(d: Long): String {
        val now = System.currentTimeMillis()
        return when {
            DateUtils.isToday(d) -> "hoy"
            DateUtils.isToday(d + DateUtils.DAY_IN_MILLIS) -> "ayer"
            now - d < 6 * DateUtils.DAY_IN_MILLIS -> format(d, "EEEE")
            else -> format(d, "d/MM/yy")
        }
    }

    private fun show() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8)) }
        scroll = ScrollView(this).apply { addView(list) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(10)) }
        fun field(h: String, value: String) = EditText(this).apply {
            hint = h; setText(value); textSize = 17f; setTextColor(fg); setHintTextColor(dim)
            background = round(soft); setPadding(dp(18), dp(10), dp(18), dp(10)); minHeight = dp(46)
        }
        val to = chat
        if (to == null) {
            val top = FrameLayout(this).apply { setPadding(dp(16), dp(10), dp(16), 0) }
            top.addView(button("filter", if (onlyUnread) Color.WHITE else fg, if (onlyUnread) blue else soft) {
                onlyUnread = !onlyUnread; show()
            }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END))
            root.addView(top)
            root.addView(bold("Mensajes", 34f).apply { setPadding(dp(18), 0, 0, dp(6)) })
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            val search = field("🔍  Buscar", query).apply { isSingleLine = true }
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s.toString(); fill() }
            })
            bar.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(button("compose", fg, soft) { compose() },
                LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(10) })
        } else {
            chatScreen(to)
            return
        }
        root.addView(bar)
        setContentView(root)
        insets(root) { top, bottom -> root.setPadding(0, top, 0, bottom) }
        fill()
    }

    private fun insets(v: View, apply: (Int, Int) -> Unit) {
        v.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val r = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                apply(r.top, r.bottom)
            }
            i
        }
        v.requestApplyInsets()
    }

    private fun redraw() = glasses.forEach { it.invalidate() }

    private fun chatScreen(to: String) {
        glasses.clear()
        val content = list!!
        content.setBackgroundColor(bg)
        val screen = FrameLayout(this).apply { setBackgroundColor(bg) }
        screen.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll!!.clipToPadding = false
        fun glass(fade: Int = 0) = Glass(this, content, dark, fade).also { glasses.add(it) }
        val topFade = glass(1)
        val bottomFade = glass(-1)
        screen.addView(topFade, FrameLayout.LayoutParams(-1, dp(90), Gravity.TOP))
        screen.addView(bottomFade, FrameLayout.LayoutParams(-1, dp(80), Gravity.BOTTOM))
        val head = FrameLayout(this).apply { clipToPadding = false; clipChildren = false }
        header(head, to) { glass() }
        screen.addView(head, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bar = LinearLayout(this).apply { gravity = Gravity.BOTTOM; clipToPadding = false }
        val plus = glass().apply { setOnClickListener {
            Toast.makeText(this@MainActivity, "Fotos y vídeos llegan con MMS (etapa 5)", Toast.LENGTH_SHORT).show()
        } }
        plus.addView(Icon(this, "plus", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        bar.addView(plus, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
        val pill = glass()
        val input = EditText(this).apply {
            hint = "Mensaje de texto"; setText(draft); textSize = 17f; setTextColor(fg); setHintTextColor(dim)
            background = null; maxLines = 5; minHeight = dp(44); setPadding(dp(18), dp(9), dp(48), dp(9))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val wave = Icon(this, "wave", dim).apply { setOnClickListener {
            try {
                startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM), 3)
            } catch (e: Exception) { Toast.makeText(this@MainActivity, "No hay dictado disponible", Toast.LENGTH_SHORT).show() }
        } }
        val up = button("up", Color.WHITE, blue) {
            val t = input.text.toString()
            if (t.isNotBlank()) { send(this, to, t); input.setText(""); draft = ""; fill() }
        }
        fun toggle() {
            val empty = input.text.isBlank()
            wave.visibility = if (empty) View.VISIBLE else View.GONE
            up.visibility = if (empty) View.GONE else View.VISIBLE
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { draft = s.toString(); toggle() }
        })
        toggle()
        field = input
        pill.addView(input, FrameLayout.LayoutParams(-1, -2))
        pill.addView(wave, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.BOTTOM))
        pill.addView(up, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(4); bottomMargin = dp(4)
        })
        bar.addView(pill, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        var top = 0
        fun pad() { content.setPadding(0, top + dp(108), 0, bar.height + dp(4)) }
        bar.addOnLayoutChangeListener { _, _, t, _, b, _, oldT, _, oldB ->
            if (b - t != oldB - oldT) bar.post {
                pad()
                bottomFade.layoutParams = bottomFade.layoutParams.apply { height = bar.height + dp(16) }
                scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN); input.requestFocus() }
            }
        }
        scroll!!.setOnScrollChangeListener { _, _, _, _, _ -> redraw() }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scroll?.post { redraw() } }
        setContentView(screen)
        insets(screen) { t, b ->
            top = t; head.setPadding(0, t, 0, 0); bar.setPadding(dp(28), dp(8), dp(28), b + dp(10))
            topFade.layoutParams = topFade.layoutParams.apply { height = t + dp(70) }
            pad()
        }
        fill()
    }

    private fun header(frame: FrameLayout, to: String, glass: () -> Glass) {
        fun at(w: Int, gravity: Int, top: Int, side: Int = 0) = FrameLayout.LayoutParams(w, dp(44), gravity).apply {
            topMargin = dp(top); leftMargin = dp(side); rightMargin = dp(side)
        }
        val back = glass().apply { setOnClickListener { onBackPressed() } }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; layoutTransition = LayoutTransition() }
        row.addView(Icon(this, "back", fg), LinearLayout.LayoutParams(dp(44), dp(44)))
        badge = bold("", 15f).apply {
            setTextColor(Color.WHITE); gravity = Gravity.CENTER; background = round(blue)
            minWidth = dp(26); setPadding(dp(7), 0, dp(7), 0); visibility = View.GONE
        }
        row.addView(badge, LinearLayout.LayoutParams(-2, dp(26)).apply { rightMargin = dp(10) })
        back.layoutTransition = LayoutTransition()
        back.addView(row, FrameLayout.LayoutParams(-2, -1))
        frame.addView(back, at(-2, Gravity.START or Gravity.TOP, 6, 16))

        val video = glass().apply { setOnClickListener {
            open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", to, null))
                .putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", 3))
        } }
        video.addView(Icon(this, "video", fg), FrameLayout.LayoutParams(dp(44), dp(44)))
        frame.addView(video, at(dp(44), Gravity.END or Gravity.TOP, 6, 16))

        val contact = { open(Intent("com.android.contacts.action.SHOW_OR_CREATE_CONTACT", Uri.fromParts("tel", to, null))) }
        val title = SpannableString("${who(to).name}  ›").apply {
            setSpan(ForegroundColorSpan(dim), length - 1, length, 0)
        }
        val pill = glass().apply { setOnClickListener { contact() } }
        pill.addView(bold("", 17f).apply {
            text = title; isSingleLine = true; maxWidth = dp(200); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
        }, FrameLayout.LayoutParams(-2, -1))
        frame.addView(pill, FrameLayout.LayoutParams(-2, dp(33), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(61) })
        frame.addView(avatar(to, 60).apply { elevation = dp(8).toFloat(); setOnClickListener { contact() } },
            FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(6) })

    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { Toast.makeText(this, "No hay app para esto", Toast.LENGTH_SHORT).show() }
    }

    private fun compose() {
        val e = EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_PHONE; hint = "Número" }
        AlertDialog.Builder(this).setTitle("Nuevo mensaje").setView(e).setNegativeButton("Cancelar", null)
            .setPositiveButton("Aceptar") { _, _ -> if (e.text.isNotBlank()) { chat = e.text.toString(); draft = ""; show() } }.show()
    }

    private fun load(where: String?, args: Array<String>?): List<Msg> = try {
        val out = ArrayList<Msg>()
        contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.THREAD_ID, Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.TYPE, Sms.READ),
            where, args, "date DESC")?.use {
            while (it.moveToNext() && out.size < 2000)
                out.add(Msg(it.getLong(0), it.getString(1) ?: "", it.getString(2) ?: "", it.getLong(3), it.getInt(4), it.getInt(5) == 1))
        }
        out
    } catch (e: SecurityException) { emptyList() }

    private fun fill() {
        val box = list ?: return
        box.removeAllViews()
        val to = chat
        if (to == null) fillHome(box) else fillChat(box, to)
    }

    private fun fillHome(box: LinearLayout) {
        val all = load(null, null)
        val unread = all.filter { !it.read }.map { it.thread }.toSet()
        val found = if (query.isBlank()) all else all.filter {
            it.body.contains(query, true) || who(it.address).name.contains(query, true)
        }
        found.distinctBy { it.thread }.filter { !onlyUnread || it.thread in unread }.forEach { m ->
            val row = LinearLayout(this).apply { setOnClickListener { chat = m.address; draft = ""; show() } }
            val dot = View(this)
            if (m.thread in unread) dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(blue) }
            row.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                leftMargin = dp(6); rightMargin = dp(6); gravity = Gravity.CENTER_VERTICAL
            })
            row.addView(avatar(m.address, 48), LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_VERTICAL })
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(9), dp(14), 0) }
            val head = LinearLayout(this)
            head.addView(bold(who(m.address).name, 17f).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, -2, 1f))
            val time = if (DateUtils.isToday(m.date)) format(m.date, "h:mm a") else day(m.date)
            head.addView(label("$time  ›", 15f, dim))
            col.addView(head)
            col.addView(label(m.body, 15f, dim).apply { setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END })
            col.addView(View(this).apply { setBackgroundColor(line) },
                LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(9) })
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
            box.addView(row)
        }
    }

    private fun fillChat(box: LinearLayout, to: String) {
        val thread = android.provider.Telephony.Threads.getOrCreateThreadId(this, to).toString()
        val msgs = load("thread_id=?", arrayOf(thread)).asReversed()
        val hour = DateUtils.HOUR_IN_MILLIS
        msgs.forEachIndexed { i, m ->
            val mine = m.type != Sms.MESSAGE_TYPE_INBOX
            val prev = msgs.getOrNull(i - 1)
            val next = msgs.getOrNull(i + 1)
            if (prev == null || m.date - prev.date > hour)
                box.addView(label("${day(m.date)} ${format(m.date, "h:mm a")}", 12f, dim).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6))
                })
            val tail = next == null || next.date - m.date > hour || (next.type != Sms.MESSAGE_TYPE_INBOX) != mine
            val bubble = label(m.body, 17f, if (mine) Color.WHITE else fg).apply {
                background = Bubble(if (mine) blue else soft, mine, tail, resources.displayMetrics.density)
                setPadding(dp(if (mine) 14 else 20), dp(8), dp(if (mine) 20 else 14), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4; setTextIsSelectable(true)
            }
            box.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                leftMargin = dp(10); rightMargin = dp(10); topMargin = dp(2); bottomMargin = dp(if (tail) 6 else 0)
            })
            val status = when {
                m.type == Sms.MESSAGE_TYPE_FAILED -> "No enviado"
                m.type == Sms.MESSAGE_TYPE_OUTBOX -> "Enviando…"
                mine && next == null -> "Enviado"
                else -> null
            }
            if (status != null) box.addView(label(status, 11f, if (status == "No enviado") Color.RED else dim).apply {
                gravity = Gravity.END; setPadding(0, 0, dp(18), 0)
            })
        }
        val others = load("read=0 AND type=1 AND thread_id!=?", arrayOf(thread)).size
        badge?.apply { text = others.toString(); visibility = if (others > 0) View.VISIBLE else View.GONE }
        try {
            contentResolver.update(Sms.CONTENT_URI, ContentValues().apply { put(Sms.READ, 1) },
                "thread_id=? AND read=0", arrayOf(thread))
        } catch (_: Exception) {}
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }
}
