package com.mio.mensajes

import android.content.Context
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.Data
import android.provider.Telephony
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

// Datos guardados en el contacto y última ubicación que compartió
object Contacto {
    enum class Kind { PHONE, EMAIL, ADDRESS, BIRTHDAY }
    class Field(val kind: Kind, val label: String, val value: String)
    class Spot(val lat: Double, val lon: Double, val date: Long)

    private val cities = HashMap<String, String>()
    private val main = Handler(Looper.getMainLooper())

    fun fields(c: Context, id: Long): List<Field> {
        val found = ArrayList<Field>()
        try {
            c.contentResolver.query(Data.CONTENT_URI, arrayOf(Data.MIMETYPE, "data1", "data2", "data3"),
                "${Data.CONTACT_ID}=?", arrayOf("$id"), null)?.use {
                while (it.moveToNext()) {
                    val value = it.getString(1)?.takeIf { v -> v.isNotBlank() } ?: continue
                    val type = it.getInt(2)
                    val custom = it.getString(3)
                    fun label(text: CharSequence) = text.toString().lowercase()
                    when (it.getString(0)) {
                        Phone.CONTENT_ITEM_TYPE -> found.add(Field(Kind.PHONE,
                            label(Phone.getTypeLabel(c.resources, type, custom)), value))
                        Email.CONTENT_ITEM_TYPE -> found.add(Field(Kind.EMAIL,
                            label(Email.getTypeLabel(c.resources, type, custom)), value))
                        StructuredPostal.CONTENT_ITEM_TYPE -> found.add(Field(Kind.ADDRESS,
                            label(StructuredPostal.getTypeLabel(c.resources, type, custom)), value))
                        Event.CONTENT_ITEM_TYPE -> if (type == Event.TYPE_BIRTHDAY)
                            found.add(Field(Kind.BIRTHDAY, "cumpleaños", birthday(value)))
                    }
                }
            }
        } catch (e: Exception) {}
        // Varias cuentas pueden repetir el mismo dato
        return found.distinctBy { it.kind to if (it.kind == Kind.PHONE) key(it.value) else it.value.lowercase() }
            .sortedBy { it.kind.ordinal }
    }

    // "1990-03-03" o "--03-03" (sin año)
    private fun birthday(raw: String): String = try {
        val noYear = raw.startsWith("--")
        // 2000 es bisiesto: el 29 de febrero sin año se conserva
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(if (noYear) "2000-" + raw.drop(2) else raw)!!
        SimpleDateFormat(if (noYear) "d 'de' MMMM" else "d 'de' MMMM 'de' yyyy", Locale("es")).format(date)
    } catch (e: Exception) { raw }

    // Lo último que envió con "mi ubicación" (un marcador no dice dónde está)
    fun lastSpot(messages: List<Msg>): Spot? = messages
        .filter { it.type == Telephony.Sms.MESSAGE_TYPE_INBOX && !Lugar.isPin(it.body) && Lugar.find(it.body) != null }
        .maxByOrNull { it.date }
        ?.let { m -> Lugar.find(m.body)!!.let { Spot(it.first, it.second, m.date) } }

    // "Ciudad, Estado"; responde en el hilo principal
    fun city(c: Context, spot: Spot, done: (String) -> Unit) {
        val id = "${spot.lat},${spot.lon}"
        cities[id]?.let { done(it); return }
        val app = c.applicationContext
        thread {
            val name = try {
                @Suppress("DEPRECATION")
                Geocoder(app).getFromLocation(spot.lat, spot.lon, 1)?.firstOrNull()?.let {
                    listOfNotNull(it.locality ?: it.subAdminArea, it.adminArea).distinct().joinToString(", ")
                }
            } catch (e: Exception) { null }
            if (!name.isNullOrEmpty()) main.post { cities[id] = name; done(name) }
        }
    }

    // Coordenadas de una dirección escrita, para su mapa pequeño
    fun locate(c: Context, address: String, done: (Double, Double) -> Unit) {
        val app = c.applicationContext
        thread {
            val found = try {
                @Suppress("DEPRECATION")
                Geocoder(app).getFromLocationName(address, 1)?.firstOrNull()
            } catch (e: Exception) { null }
            if (found != null) main.post { done(found.latitude, found.longitude) }
        }
    }
}
