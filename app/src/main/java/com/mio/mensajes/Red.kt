package com.mio.mensajes

import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.widget.Toast
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import java.util.Locale

// Mio Network: texto por internet entre números registrados. Lo demás sigue por SMS
object Red {
    @Volatile var visible = false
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
            return say(c, "Internet: Mensajes no es la app de SMS predeterminada")
        if (inbox != null) return
        inbox = db().collection("inbox").document(phone).collection("messages").orderBy("time")
            .addSnapshotListener { snapshot, error ->
                if (error != null) { inbox = null; say(c, "Internet, error al recibir: ${error.code}"); return@addSnapshotListener }
                say(c, "Internet activo en $phone, pendientes: ${snapshot?.size() ?: 0}")
                snapshot?.documentChanges?.forEach { change ->
                    if (change.type != DocumentChange.Type.ADDED) return@forEach
                    val doc = change.document
                    val from = doc.getString("from") ?: return@forEach
                    val text = doc.getString("text") ?: return@forEach
                    val blocked = try { BlockedNumberContract.isBlocked(c.applicationContext, from) } catch (e: Exception) { false }
                    if (!blocked) {
                        val saved = try {
                            c.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
                                put(Telephony.Sms.ADDRESS, from); put(Telephony.Sms.BODY, text)
                                put(Telephony.Sms.DATE, System.currentTimeMillis())
                            })
                        } catch (e: Exception) { null }
                        if (saved == null) { say(c, "Internet: no se pudo guardar el mensaje"); return@forEach }
                        notify(c, from, text)
                    }
                    // Ya está en el teléfono: se borra del servidor
                    doc.reference.delete()
                }
            }
    }

    // Aviso temporal para saber dónde falla la recepción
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

    // Intenta por internet; si no se puede, llama a sms()
    fun deliver(c: Context, to: String, text: String, uri: Uri, sms: () -> Unit) {
        val from = me
        val number = if (from != null && visible && text.length < 5000) international(c, to) else null
        if (from == null || number == null) return sms()
        val main = Handler(Looper.getMainLooper())
        var decided = false
        fun useSms() { if (!decided) { decided = true; sms() } }
        val late = Runnable { useSms() }
        main.postDelayed(late, 5000)
        db().collection("users").document(number).get(Source.SERVER).addOnCompleteListener { found ->
            if (decided) return@addOnCompleteListener
            main.removeCallbacks(late)
            if (!found.isSuccessful || found.result?.exists() != true) return@addOnCompleteListener useSms()
            decided = true
            db().collection("inbox").document(number).collection("messages")
                .add(mapOf("from" to from, "text" to text, "time" to System.currentTimeMillis()))
                .addOnSuccessListener {
                    setType(c, uri, Telephony.Sms.MESSAGE_TYPE_SENT)
                    Toast.makeText(c, "Enviado por internet", Toast.LENGTH_SHORT).show()
                }
                .addOnFailureListener { sms() }
        }
    }
}
