package com.mio.mensajes

import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.BlockedNumberContract
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.widget.Toast
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import java.util.Locale

// Mio Network: texto por internet entre números registrados. Lo demás sigue por SMS
object Red {
    @Volatile var visible = false
    var changed: (() -> Unit)? = null
    private var typingFrom = ""
    private var typingUntil = 0L
    private var typingNew = false
    private var lastTyping = 0L
    private var typingTo = ""

    fun isTyping(number: String) = typingFrom == key(number) && SystemClock.uptimeMillis() < typingUntil
    // La burbuja solo salta al aparecer, no en cada redibujado
    fun typingAppears() = typingNew.also { typingNew = false }
    private var me: String? = null
    private var inbox: ListenerRegistration? = null
    private var started = false

    private fun db() = FirebaseFirestore.getInstance()

    fun start(context: Context) {
        val c = context.applicationContext
        val auth = Registro.auth(c) ?: return
        if (started) return
        started = true
        auth.addAuthStateListener {
            val phone = it.currentUser?.phoneNumber
            if (phone == me) return@addAuthStateListener
            inbox?.remove(); inbox = null
            me = phone
            if (phone != null) {
                db().collection("users").document(phone).set(mapOf("uid" to it.currentUser!!.uid))
                listen(c)
            }
        }
    }

    // También se llama al abrir la app, por si aún no era la app de SMS predeterminada
    fun listen(c: Context) {
        val phone = me ?: return
        if (!c.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS))
            return say(c, "Internet: Mensajes no es la app de SMS predeterminada".tr)
        if (inbox != null) return
        inbox = db().collection("inbox").document(phone).collection("messages").orderBy("time")
            .addSnapshotListener { snapshot, error ->
                if (error != null) { inbox = null; say(c, "Internet, error al recibir: ${error.code}"); return@addSnapshotListener }
                snapshot?.documentChanges?.forEach { change ->
                    if (change.type != DocumentChange.Type.ADDED) return@forEach
                    // Si no se pudo guardar, se queda en el servidor para otro intento
                    val done = try { receive(c.applicationContext, change.document) }
                        catch (e: Exception) { say(c, "Internet: no se pudo guardar el mensaje".tr); false }
                    if (done) change.document.reference.delete()
                }
            }
    }

    private fun receive(c: Context, doc: DocumentSnapshot): Boolean {
        val from = doc.getString("from") ?: return false
        if (try { BlockedNumberContract.isBlocked(c, from) } catch (e: Exception) { false }) return true
        val time = doc.getLong("time") ?: System.currentTimeMillis()
        val kind = doc.getString("kind")
        if (kind == "typing") {
            // Los avisos atrasados se descartan
            val on = doc.getString("value") == "on" && Math.abs(System.currentTimeMillis() - time) < 60_000
            if (on) {
                if (!isTyping(from)) typingNew = true
                typingFrom = key(from); typingUntil = SystemClock.uptimeMillis() + 6000
                Handler(Looper.getMainLooper()).postDelayed({ changed?.invoke() }, 6100)
            } else if (typingFrom == key(from)) typingUntil = 0L
            changed?.invoke()
            return true
        }
        if (kind == "delivered" || kind == "read") {
            val ref = doc.getLong("ref") ?: return true
            prefs(c).edit().apply { if (kind == "read") putLong("read_$ref", time) else putBoolean("delivered_$ref", true) }.apply()
            changed?.invoke()
            return true
        }
        val self = me?.let { key(it) == key(from) } == true
        if (kind == "react" || kind == "sticker" || kind == "vote" || kind == "choice") {
            // En mi propio chat es el eco de lo que yo mismo marqué
            if (self) return true
            val date = find(c, from, doc.getString("quote").orEmpty(), doc.getBoolean("mine") == true, doc.getLong("ref") ?: return true)
            val value = doc.getString("value").orEmpty()
            // Lo que llega es de la otra persona: se guarda aparte para no pisar lo mío
            val name = "${kind}_in_$date"
            prefs(c).edit().apply { if (value.isEmpty()) remove(name) else putString(name, value) }.apply()
            changed?.invoke()
            return true
        }
        if (kind == "edit" || kind == "unsend") {
            if (self) return true
            val quote = doc.getString("quote").orEmpty()
            val date = find(c, from, quote, true, doc.getLong("ref") ?: return true)
            val where = "date=? AND body=? AND type=1"
            val args = arrayOf("$date", quote)
            if (kind == "unsend") c.contentResolver.delete(Telephony.Sms.CONTENT_URI, where, args)
            else c.contentResolver.update(Telephony.Sms.CONTENT_URI,
                ContentValues().apply { put(Telephony.Sms.BODY, doc.getString("value").orEmpty()) }, where, args)
            refreshMessages(c) { changed?.invoke() }
            return true
        }
        val data = doc.getBlob("data")
        if (data != null) {
            val type = doc.getString("type") ?: return true
            val caption = doc.getString("caption").orEmpty()
            // Las fotos se guardan por segundos: hace falta un segundo de diferencia
            if (!keepIncoming(c, from, type, data.toBytes(), caption, if (self) time + 1000 else time)) return false
            arrived(c, from, time)
            notify(c, from, caption.ifEmpty { if (type.startsWith("audio/")) AUDIO_TEXT else PHOTO_TEXT })
            return true
        }
        val text = doc.getString("text") ?: return false
        // Misma fecha que en el teléfono que envía, para que las reacciones encuentren el mensaje
        c.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.ADDRESS, from); put(Telephony.Sms.BODY, text); put(Telephony.Sms.DATE, if (self) time + 1 else time)
        }) ?: return false
        arrived(c, from, time)
        notify(c, from, text)
        return true
    }

    // Avisa que llegó y lo deja pendiente de marcar como leído
    private fun arrived(c: Context, from: String, time: Long) {
        if (typingFrom == key(from)) typingUntil = 0L
        prefs(c).edit().putLong("net_pending_${key(from)}", time).apply()
        signal(c, from, mapOf("kind" to "delivered", "ref" to time))
    }

    private fun signal(c: Context, to: String, data: Map<String, Any>) =
        route(c, to, data + ("time" to System.currentTimeMillis()), {}, {}, true)

    // Se llama con el chat abierto
    fun read(c: Context, number: String) {
        if (!visible || me == null) return
        val name = "net_pending_${key(number)}"
        val ref = prefs(c).getLong(name, 0L)
        if (ref == 0L) return
        prefs(c).edit().remove(name).apply()
        // Se pueden apagar por contacto en la pantalla de datos
        if (!prefs(c).getBoolean("receipts_${key(number)}", true)) return
        signal(c, number, mapOf("kind" to "read", "ref" to ref))
    }

    // Mientras se escribe, como mucho un aviso cada 4 segundos
    fun typing(c: Context, to: String, on: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (on) {
            if (typingTo == to && now - lastTyping < 4000) return
            typingTo = to; lastTyping = now
        } else {
            if (typingTo != to) return
            typingTo = ""
        }
        signal(c, to, mapOf("kind" to "typing", "value" to if (on) "on" else "off"))
    }

    // Fecha local del mensaje al que se reaccionó; los antiguos o por SMS se buscan por su texto
    private fun find(c: Context, from: String, quote: String, theirs: Boolean, ref: Long): Long {
        var best = ref
        var distance = Long.MAX_VALUE
        val type = if (theirs) "type=1" else "type!=1"
        c.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("address", "date"), "body=? AND $type",
            arrayOf(quote), null)?.use {
            while (it.moveToNext()) {
                if (key(it.getString(0) ?: "") != key(from)) continue
                val gap = Math.abs(it.getLong(1) - ref)
                if (gap < distance) { distance = gap; best = it.getLong(1) }
            }
        }
        return best
    }

    // Aviso cuando falla la recepción
    private fun say(c: Context, text: String) {
        if (visible) Toast.makeText(c.applicationContext, text, Toast.LENGTH_LONG).show()
    }

    // Borra el número del directorio antes de cerrar sesión, para que no le sigan escribiendo por internet
    fun leave(done: () -> Unit) {
        val phone = me ?: return done()
        inbox?.remove(); inbox = null
        db().collection("users").document(phone).delete().addOnCompleteListener { done() }
    }

    private fun international(c: Context, number: String): String? {
        if (number.any { it == ',' || it == ';' || it == '@' || it.isLetter() }) return null
        val phones = c.getSystemService(TelephonyManager::class.java)
        val country = phones.simCountryIso.ifEmpty { Locale.getDefault().country }.uppercase(Locale.ROOT)
        val full = PhoneNumberUtils.formatNumberToE164(number, country)
        if (full != null) return full
        val plain = number.filter { it.isDigit() || it == '+' }
        return plain.takeIf { Regex("\\+[1-9]\\d{7,14}").matches(it) }
    }

    // Si el destinatario usa Mio, deja el paquete en su buzón; si no, llama a other()
    private fun route(c: Context, to: String, payload: Map<String, Any>, sent: () -> Unit, other: () -> Unit,
        background: Boolean = false) {
        val from = me
        val number = if (from != null && (visible || background)) international(c, to) else null
        if (from == null || number == null) return other()
        val main = Handler(Looper.getMainLooper())
        var decided = false
        fun useOther() { if (!decided) { decided = true; other() } }
        val late = Runnable { useOther() }
        main.postDelayed(late, 5000)
        db().collection("users").document(number).get(Source.SERVER).addOnCompleteListener { found ->
            if (decided) return@addOnCompleteListener
            main.removeCallbacks(late)
            if (!found.isSuccessful || found.result?.exists() != true) return@addOnCompleteListener useOther()
            decided = true
            db().collection("inbox").document(number).collection("messages").add(payload + ("from" to from))
                .addOnSuccessListener { sent() }
                .addOnFailureListener { other() }
        }
    }

    // ¿El contacto usa Mio Network?
    fun has(c: Context, to: String, done: (Boolean) -> Unit) {
        val number = if (me != null) international(c, to) else null
        if (number == null) return done(false)
        db().collection("users").document(number).get().addOnCompleteListener {
            done(it.isSuccessful && it.result?.exists() == true)
        }
    }

    fun deliver(c: Context, to: String, text: String, date: Long, uri: Uri, sms: () -> Unit) {
        if (text.length >= 5000) return sms()
        route(c, to, mapOf("text" to text, "time" to date),
            { prefs(c).edit().putBoolean("net_$date", true).apply(); setType(c, uri, Telephony.Sms.MESSAGE_TYPE_SENT) }, sms)
    }

    // Fotos, videos, audios, stickers y memoji. Un documento admite algo menos de 1 MB
    fun media(c: Context, to: String, data: ByteArray, type: String, caption: String, date: Long,
        sent: () -> Unit, mms: () -> Unit) {
        if (data.size > 900_000 || caption.length >= 5000) return mms()
        route(c, to, mapOf("data" to Blob.fromBytes(data), "type" to type, "caption" to caption, "time" to date),
            { prefs(c).edit().putBoolean("net_$date", true).apply(); sent() }, mms)
    }

    // Tapback o sticker pegado a un mensaje. Por SMS no se envían
    fun mark(c: Context, m: Msg, kind: String, value: String?) {
        route(c, m.address, mapOf("kind" to kind, "value" to (value ?: ""), "ref" to m.date,
            "quote" to m.raw.take(2000), "mine" to (m.type != 1), "time" to System.currentTimeMillis()), {}, {})
    }
}
