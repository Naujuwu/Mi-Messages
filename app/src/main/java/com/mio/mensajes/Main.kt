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
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import android.telephony.SmsManager
import android.text.format.DateUtils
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

data class Msg(val thread: Long, val address: String, val body: String, val date: Long, val type: Int)

class MainActivity : Activity() {
    private var chat: String? = null
    private var draft = ""
    private var list: LinearLayout? = null
    private var scroll: ScrollView? = null
    private val names = HashMap<String, String>()
    private val blue = Color.rgb(0, 122, 255)
    private val dark get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val bg get() = if (dark) Color.BLACK else Color.WHITE
    private val fg get() = if (dark) Color.WHITE else Color.BLACK
    private val gray get() = if (dark) Color.rgb(38, 38, 41) else Color.rgb(233, 233, 235)
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(self: Boolean) = fill()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        chat = b?.getString("chat")
        if (b == null) read(intent)
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleHeld(RoleManager.ROLE_SMS))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), 1)
        else ask()
        show()
    }
    override fun onActivityResult(r: Int, c: Int, d: Intent?) = ask()
    private fun ask() = requestPermissions(arrayOf("android.permission.READ_SMS", "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS", "android.permission.READ_CONTACTS", "android.permission.POST_NOTIFICATIONS"), 2)
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) { names.clear(); watch(); fill() }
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
    private fun round(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(20).toFloat() }
    private fun label(t: String, size: Float, color: Int = fg) = TextView(this).apply { text = t; textSize = size; setTextColor(color) }
    private fun name(a: String) = names.getOrPut(a) {
        try {
            contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(a)),
                arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else a } ?: a
        } catch (e: Exception) { a }
    }

    private fun show() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val to = chat
        if (to != null) top.addView(label("‹  ", 34f, blue).apply { setOnClickListener { onBackPressed() } })
        top.addView(label(if (to == null) "Mensajes" else name(to), if (to == null) 32f else 20f).apply {
            typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
        if (to == null) top.addView(label("✎", 30f, blue).apply { setOnClickListener { compose() } })
        root.addView(top)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), dp(8)) }
        scroll = ScrollView(this).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (to != null) {
            val input = EditText(this).apply {
                hint = "Mensaje de texto"; setText(draft); maxLines = 5; setTextColor(fg)
                setHintTextColor(Color.GRAY); background = round(gray); setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
            bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(label("  ⬆  ", 26f, blue).apply { setOnClickListener {
                val t = input.text.toString()
                if (t.isNotBlank()) { send(this@MainActivity, to, t); input.setText(""); draft = ""; fill() }
            } })
            root.addView(bar)
        }
        setContentView(root)
        fill()
    }

    private fun compose() {
        val e = EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_PHONE; hint = "Número" }
        AlertDialog.Builder(this).setTitle("Nuevo mensaje").setView(e).setNegativeButton("Cancelar", null)
            .setPositiveButton("Aceptar") { _, _ -> if (e.text.isNotBlank()) { chat = e.text.toString(); show() } }.show()
    }

    private fun load(where: String?, args: Array<String>?): List<Msg> = try {
        val out = ArrayList<Msg>()
        contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.THREAD_ID, Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.TYPE),
            where, args, "date DESC")?.use {
            while (it.moveToNext() && out.size < 2000)
                out.add(Msg(it.getLong(0), it.getString(1) ?: "", it.getString(2) ?: "", it.getLong(3), it.getInt(4)))
        }
        out
    } catch (e: SecurityException) { emptyList() }

    private fun fill() {
        val box = list ?: return
        box.removeAllViews()
        val to = chat
        if (to == null) {
            load(null, null).distinctBy { it.thread }.forEach { m ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(12)) }
                row.addView(label(name(m.address), 17f).apply { typeface = Typeface.DEFAULT_BOLD })
                row.addView(label(m.body, 15f, Color.GRAY).apply { maxLines = 2 })
                row.addView(label(DateUtils.getRelativeTimeSpanString(m.date).toString(), 12f, Color.GRAY))
                row.setOnClickListener { chat = m.address; draft = ""; show() }
                box.addView(row)
            }
            return
        }
        val thread = android.provider.Telephony.Threads.getOrCreateThreadId(this, to).toString()
        load("thread_id=?", arrayOf(thread)).asReversed().forEach { m ->
            val mine = m.type != Sms.MESSAGE_TYPE_INBOX
            val bubble = label(m.body, 17f, if (mine) Color.WHITE else fg).apply {
                background = round(if (mine) blue else gray); setPadding(dp(14), dp(8), dp(14), dp(8))
                maxWidth = resources.displayMetrics.widthPixels * 3 / 4; setTextIsSelectable(true)
            }
            val side = if (mine) Gravity.END else Gravity.START
            box.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { gravity = side; topMargin = dp(4) })
            if (m.type == Sms.MESSAGE_TYPE_FAILED)
                box.addView(label("No enviado", 12f, Color.RED).apply { gravity = Gravity.END })
        }
        try {
            contentResolver.update(Sms.CONTENT_URI, ContentValues().apply { put(Sms.READ, 1) },
                "thread_id=? AND read=0", arrayOf(thread))
        } catch (_: Exception) {}
        scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
    }
}
