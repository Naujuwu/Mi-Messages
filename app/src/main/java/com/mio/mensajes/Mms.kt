package com.mio.mensajes

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.database.Cursor
import android.graphics.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.LruCache
import android.widget.ImageView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private const val AUTHORITY = "com.mio.mensajes.pdu"
const val PHOTO_TEXT = "📷 Foto"
const val VIDEO_TEXT = "🎥 Video"
const val AUDIO_TEXT = "🎤 Audio"

fun pduUri(name: String): Uri = Uri.parse("content://$AUTHORITY/$name")

// Entrega al sistema los archivos temporales (PDU y foto de la cámara)
class PduProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(context!!.cacheDir, File(uri.lastPathSegment!!).name),
            ParcelFileDescriptor.parseMode(mode))
    override fun getType(uri: Uri): String? = null
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

// ---------- Imágenes ----------

private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

fun decode(source: ImageDecoder.Source, max: Int): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(1f, max.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
    }

fun picture(c: Context, uri: String): Bitmap? = cache.get(uri) ?: try {
    (if (uri.endsWith("#video")) frame(c, Uri.parse(uri.substringBefore('#')))
    else decode(ImageDecoder.createSource(c.contentResolver, Uri.parse(uri)), 720))?.also { cache.put(uri, it) }
} catch (e: Exception) { null }

// Primer cuadro de un video
private fun frame(c: Context, uri: Uri): Bitmap? {
    val reader = android.media.MediaMetadataRetriever()
    return try { reader.setDataSource(c, uri); reader.getScaledFrameAtTime(-1, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720) } finally { reader.release() }
}

// Tamaño máximo de MMS que informa la operadora (300 KB si no lo dice)
fun carrierLimit(): Int {
    val value = try {
        @Suppress("DEPRECATION")
        SmsManager.getDefault().carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE)
    } catch (e: Exception) { 0 }
    return if (value > 0) minOf(value, 3 * 1024 * 1024) else 300 * 1024
}

// La SIM elegida para SMS (o para datos, si el teléfono "pregunta siempre")
@Suppress("DEPRECATION")
fun smsManager(data: Boolean = false): SmsManager {
    val sms = SubscriptionManager.getDefaultSmsSubscriptionId()
    val web = SubscriptionManager.getDefaultDataSubscriptionId()
    val id = listOf(if (data) web else sms, if (data) sms else web).firstOrNull { it >= 0 }
    return if (id != null) SmsManager.getSmsManagerForSubscriptionId(id) else SmsManager.getDefault()
}

// Usa la mayor calidad que quepa en el límite
fun jpeg(source: Bitmap, caption: String = ""): ByteArray {
    // Deja espacio para las cabeceras y el comentario
    val max = carrierLimit() * 9 / 10 - caption.toByteArray().size
    var image = source
    while (true) {
        for (quality in intArrayOf(95, 90, 82, 75)) {
            val out = ByteArrayOutputStream()
            image.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= max || image.width < 320) return out.toByteArray()
        }
        image = Bitmap.createScaledBitmap(image, image.width * 85 / 100, maxOf(1, image.height * 85 / 100), true)
    }
}

fun png(image: Bitmap): ByteArray =
    ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

// Convierte un sticker o memoji en imagen
fun emojiImage(value: String, circle: Int?): Bitmap {
    val image = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    if (circle != null) { paint.color = circle; canvas.drawCircle(160f, 160f, 158f, paint) }
    paint.color = Color.BLACK; paint.textAlign = Paint.Align.CENTER
    paint.textSize = if (circle != null) 200f else 250f
    canvas.drawText(value, 160f, 160f - (paint.ascent() + paint.descent()) / 2, paint)
    return image
}

// ---------- Guardar en la base de datos del teléfono ----------

private class Part(val type: String, val data: ByteArray)

private fun store(c: Context, address: String, parts: List<Part>, box: Int,
    date: Long = System.currentTimeMillis() / 1000): Uri? {
    val r = c.contentResolver
    val thread = Telephony.Threads.getOrCreateThreadId(c, address)
    var image: String? = null
    var words = ""
    val uri = r.insert(Uri.parse("content://mms"), ContentValues().apply {
        put("thread_id", thread); put("date", date); put("msg_box", box)
        put("read", if (box == 1) 0 else 1); put("m_type", if (box == 1) 132 else 128)
        put("ct_t", "application/vnd.wap.multipart.mixed")
    }) ?: return null
    val id = uri.lastPathSegment
    r.insert(Uri.parse("content://mms/$id/addr"), ContentValues().apply {
        put("address", address); put("type", if (box == 1) 137 else 151); put("charset", 106)
    })
    parts.forEachIndexed { i, part ->
        val text = part.type == "text/plain"
        val saved = r.insert(Uri.parse("content://mms/$id/part"), ContentValues().apply {
            put("ct", part.type); put("cid", "<p$i>"); put("cl", "p$i")
            if (text) { put("chset", 106); put("text", String(part.data)) }
        })
        if (!text && saved != null) r.openOutputStream(saved)?.use { it.write(part.data) }
        if (text) words = String(part.data)
        else if (saved != null) image = "content://mms/part/${saved.lastPathSegment}" +
            if (part.type.startsWith("video/")) "#video" else if (part.type.startsWith("audio/")) "#audio" else ""
    }
    if (box != 1) addNow(Msg(thread, address, words.ifEmpty { placeholder(image) }, date * 1000, box, true, image))
    // Avisa a la lista que ya están todas las partes
    r.notifyChange(Uri.parse("content://mms-sms/"), null)
    return uri
}

// ---------- Codificación PDU ----------

private class Writer : ByteArrayOutputStream() {
    fun bytes(vararg b: Int) = b.forEach { write(it) }
    fun text(s: String) { write(s.toByteArray()); write(0) }
    fun uint(v: Int) {
        if (v >= 128) uintHigh(v shr 7)
        write(v and 127)
    }
    private fun uintHigh(v: Int) {
        if (v >= 128) uintHigh(v shr 7)
        write((v and 127) or 128)
    }
}

private fun sendRequest(to: String, parts: List<Part>): ByteArray = Writer().apply {
    bytes(0x8C, 0x80, 0x98); text("T${System.currentTimeMillis()}")
    bytes(0x8D, 0x92, 0x89, 0x01, 0x81, 0x97)
    text(to.filter { it.isDigit() || it == '+' } + "/TYPE=PLMN")
    bytes(0x84, 0xA3)
    uint(parts.size)
    parts.forEachIndexed { i, part ->
        val head = Writer().apply {
            when (part.type) {
                "text/plain" -> bytes(0x03, 0x83, 0x81, 0xEA)
                "image/jpeg" -> bytes(0x9E)
                "image/png" -> bytes(0xA0)
                else -> text(part.type)
            }
            bytes(0x8E); text("p$i")
        }.toByteArray()
        uint(head.size); uint(part.data.size); write(head); write(part.data)
    }
}.toByteArray()

private class Reader(val data: ByteArray) {
    var at = 0
    fun more() = at < data.size
    fun byte() = data[at++].toInt() and 255
    fun uint(): Int {
        var v = 0
        do { val b = byte(); v = (v shl 7) or (b and 127) } while (b and 128 != 0)
        return v
    }
    fun take(n: Int) = data.copyOfRange(at, at + n).also { at += n }
    // Lee cualquier valor de cabecera según las reglas WSP
    fun value(): ByteArray {
        val first = data[at].toInt() and 255
        return when {
            first < 31 -> { at++; take(first) }
            first == 31 -> { at++; take(uint()) }
            first < 128 -> {
                val start = at
                while (data[at++].toInt() != 0) {}
                data.copyOfRange(start, at - 1)
            }
            else -> take(1)
        }
    }
}

private fun typeName(v: ByteArray): String {
    if (v.isEmpty()) return ""
    return when (v[0].toInt() and 255) {
        0x83 -> "text/plain"
        0x9D -> "image/gif"
        0x9E -> "image/jpeg"
        0xA0 -> "image/png"
        else -> String(v).substringBefore('\u0000')
    }
}

private fun parts(r: Reader): List<Part> {
    val out = ArrayList<Part>()
    repeat(r.uint()) {
        val headers = r.uint()
        val length = r.uint()
        val head = Reader(r.take(headers))
        val type = typeName(head.value())
        val data = r.take(length)
        if (type == "text/plain" || type.startsWith("image/") || type.startsWith("video/") || type.startsWith("audio/")) out.add(Part(type, data))
    }
    return out
}

// ---------- Envío ----------

private fun transmit(c: Context, name: String, pdu: ByteArray, message: Uri?) {
    File(c.cacheDir, name).writeBytes(pdu)
    val done = PendingIntent.getBroadcast(c, name.hashCode(),
        Intent(c, MmsStatus::class.java).setAction("sent").setData(message ?: pduUri(name)).putExtra("file", name),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    smsManager(true).sendMultimediaMessage(c, pduUri(name), null, null, done)
}

fun sendMms(c: Context, to: String, image: ByteArray, type: String, caption: String = "", onlyMio: Boolean = false) {
    try {
        val parts = ArrayList<Part>()
        parts.add(Part(type, image))
        if (caption.isNotBlank()) parts.add(Part("text/plain", caption.toByteArray()))
        val date = System.currentTimeMillis() / 1000
        val message = store(c, to, parts, 4, date)
        if (onlyMio) prefs(c).edit().putBoolean("mio_${date * 1000}", true).apply()
        fun byMms() {
            // Los stickers de packs nunca salen por MMS: quedan como no entregados
            if (onlyMio) {
                message?.let { setBox(c, it, 5) }
                Toast.makeText(c, tx("Sticker no entregado: solo se envía por Mio Network", "Sticker not delivered: Mio Network only"),
                    Toast.LENGTH_LONG).show()
                return
            }
            try { transmit(c, "send${System.currentTimeMillis()}", sendRequest(to, parts), message) }
            catch (e: Exception) { message?.let { setBox(c, it, 5) } }
        }
        Red.media(c, to, image, type, caption, date * 1000, { message?.let { setBox(c, it, 2) } }) { byMms() }
    } catch (e: Exception) {
        Toast.makeText(c, "No se pudo enviar el MMS".tr, Toast.LENGTH_SHORT).show()
    }
}

// Guarda una foto, audio o video que llegó por internet
fun keepIncoming(c: Context, from: String, type: String, data: ByteArray, caption: String, date: Long): Boolean {
    val parts = ArrayList<Part>()
    parts.add(Part(type, data))
    if (caption.isNotBlank()) parts.add(Part("text/plain", caption.toByteArray()))
    return store(c, from, parts, 1, date / 1000) != null
}

private fun setBox(c: Context, uri: Uri, box: Int) {
    c.contentResolver.update(uri, ContentValues().apply { put("msg_box", box) }, null, null)
    c.contentResolver.notifyChange(Uri.parse("content://mms-sms/"), null)
}

private fun mmsError(code: Int, http: Int): String {
    val why = when (code) {
        2 -> tx("el APN de MMS está mal configurado", "the MMS APN is misconfigured")
        3 -> tx("no se pudo conectar con el servidor MMS", "couldn't connect to the MMS server")
        4 -> tx("la operadora lo rechazó (HTTP $http)", "the carrier rejected it (HTTP $http)")
        8 -> tx("no hay red de datos móviles", "no mobile data network")
        9, 10 -> tx("no hay una SIM válida seleccionada", "no valid SIM selected")
        11 -> tx("los datos móviles están apagados", "mobile data is off")
        else -> tx("error del sistema", "system error")
    }
    return tx("MMS no enviado: $why (código $code)", "MMS not sent: $why (code $code)")
}

// ---------- Recepción ----------

fun downloadMms(c: Context, notification: ByteArray) {
    var location = ""
    var transaction = ""
    try {
        val r = Reader(notification)
        while (r.more()) {
            val field = r.byte()
            val value = r.value()
            if (field == 0x83) location = String(value)
            if (field == 0x98) transaction = String(value)
        }
    } catch (_: Exception) {}
    if (location.isEmpty()) return
    val name = "get${location.hashCode()}"
    File(c.cacheDir, name).writeBytes(ByteArray(0))
    val done = PendingIntent.getBroadcast(c, name.hashCode(),
        Intent(c, MmsStatus::class.java).setAction("got").setData(pduUri(name))
            .putExtra("file", name).putExtra("transaction", transaction),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    smsManager(true).downloadMultimediaMessage(c, location, pduUri(name), null, done)
}

class MmsStatus : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val file = File(c.cacheDir, i.getStringExtra("file") ?: return)
        val ok = resultCode == Activity.RESULT_OK
        if (i.action == "sent") {
            val message = i.data
            if (message?.authority == "mms") {
                setBox(c, message, if (ok) 2 else 5)
                if (!ok) Toast.makeText(c, mmsError(resultCode, i.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)),
                    Toast.LENGTH_LONG).show()
            }
            file.delete()
            return
        }
        if (!ok) { notify(c, "MMS", "No se pudo descargar. Revisa los datos móviles.".tr); return }
        try {
            val r = Reader(file.readBytes())
            var from = ""
            var body: List<Part> = emptyList()
            while (r.more()) {
                val field = r.byte()
                val value = r.value()
                if (field == 0x89) from = String(value).substringBefore("/").filter { it.isDigit() || it == '+' }
                // Content-Type es la última cabecera; después viene el contenido
                if (field == 0x84) { body = parts(r); break }
            }
            if (from.isNotEmpty() && body.isNotEmpty()) {
                store(c, from, body, 1)
                val text = body.firstOrNull { it.type == "text/plain" }?.let { String(it.data) }
                notify(c, from, text ?: if (body.any { it.type.startsWith("audio/") }) AUDIO_TEXT else PHOTO_TEXT)
                // Confirma a la operadora para que no lo vuelva a mandar
                val transaction = i.getStringExtra("transaction") ?: ""
                if (transaction.isNotEmpty()) transmit(c, "ack${System.currentTimeMillis()}", Writer().apply {
                    bytes(0x8C, 0x83, 0x98); text(transaction); bytes(0x8D, 0x92, 0x95, 0x81)
                }.toByteArray(), null)
            }
        } catch (e: Exception) { notify(c, "MMS", "No se pudo leer el mensaje.".tr) }
        file.delete()
    }
}

// ---------- Lectura ----------

// SMS y MMS se leen en segundo plano y quedan en memoria: la pantalla nunca espera
private val addresses = HashMap<Long, String>() // solo lo usa el hilo de lectura
private val reader = Executors.newSingleThreadExecutor()
private val waiting = AtomicBoolean(false)
private class Snapshot(val all: List<Msg>) { val threads = all.groupBy { it.thread } }
@Volatile private var snapshot: Snapshot? = null

fun messagesReady() = snapshot != null

fun refreshMessages(c: Context, changed: () -> Unit) {
    if (!waiting.compareAndSet(false, true)) return
    val app = c.applicationContext
    reader.execute {
        waiting.set(false)
        // Aquí "read" es el valor guardado; lo visto se aplica al consultar
        val mms = try { readMms(app) } catch (e: Exception) { emptyList() }
        val fresh = try { (readSms(app) + mms).sortedByDescending { it.date } }
            catch (e: Exception) { if (snapshot != null) return@execute else emptyList<Msg>() }
        if (fresh != snapshot?.all) {
            snapshot = Snapshot(fresh)
            Handler(Looper.getMainLooper()).post(changed)
            keep(app, fresh)
        }
    }
}

private fun placeholder(image: String?) = if (image == null) "MMS" else if (image.endsWith("#video")) VIDEO_TEXT
    else if (image.endsWith("#audio")) AUDIO_TEXT else PHOTO_TEXT

fun addNow(m: Msg) {
    val data = snapshot ?: return
    snapshot = Snapshot(listOf(m) + data.all)
}

// Copia en disco para abrir al instante, sin pantalla de carga
private fun copyFile(c: Context) = File(c.filesDir, "mensajes.bin")

fun restoreMessages(c: Context) {
    if (snapshot != null || c.checkSelfPermission("android.permission.READ_SMS") != 0) return
    try {
        DataInputStream(copyFile(c).inputStream().buffered(1 shl 16)).use { input ->
            fun text() = String(ByteArray(input.readInt()).also { input.readFully(it) })
            val all = List(input.readInt()) {
                Msg(input.readLong(), text(), text(), input.readLong(), input.readInt(), input.readBoolean(),
                    text().ifEmpty { null })
            }
            snapshot = Snapshot(all)
        }
    } catch (e: Exception) {}
}

private fun keep(c: Context, all: List<Msg>) {
    try {
        val temp = File(c.filesDir, "mensajes.tmp")
        DataOutputStream(temp.outputStream().buffered(1 shl 16)).use { out ->
            fun text(s: String) { val b = s.toByteArray(); out.writeInt(b.size); out.write(b) }
            out.writeInt(all.size)
            all.forEach {
                out.writeLong(it.thread); text(it.address); text(it.raw); out.writeLong(it.date)
                out.writeInt(it.type); out.writeBoolean(it.read); text(it.image ?: "")
            }
        }
        temp.renameTo(copyFile(c))
    } catch (e: Exception) {}
}

private fun readMms(c: Context): List<Msg> {
    val r = c.contentResolver
    // Todas las partes en una sola consulta
    val texts = HashMap<Long, String>()
    val images = HashMap<Long, String>()
    r.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "mid"),
        "ct='text/plain' OR ct LIKE 'image/%' OR ct LIKE 'video/%' OR ct LIKE 'audio/%'", null, null)?.use { p ->
        while (p.moveToNext()) {
            val id = p.getLong(3)
            if (p.getString(1) == "text/plain") texts[id] = p.getString(2) ?: ""
            else images[id] = "content://mms/part/${p.getLong(0)}" + if (p.getString(1).startsWith("video/")) "#video"
                else if (p.getString(1).startsWith("audio/")) "#audio" else ""
        }
    }
    val out = ArrayList<Msg>()
    r.query(Uri.parse("content://mms"), arrayOf("_id", "thread_id", "date", "msg_box", "read"),
        "m_type IN (128,132)", null, "date DESC LIMIT 500")?.use {
        while (it.moveToNext()) {
            val id = it.getLong(0)
            val box = it.getInt(3)
            val address = addresses[id] ?: r.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"),
                "type=${if (box == 1) 137 else 151}", null, null)?.use { a -> if (a.moveToFirst()) a.getString(0) else null }
                ?.also { a -> addresses[id] = a } ?: ""
            val image = images[id]
            val text = texts[id].orEmpty().ifEmpty { placeholder(image) }
            out.add(Msg(it.getLong(1), address, text, it.getLong(2) * 1000, box, box != 1 || it.getInt(4) == 1, image))
        }
    }
    return out
}

private fun readSms(c: Context): List<Msg> {
    val out = ArrayList<Msg>()
    c.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("thread_id", "address", "body", "date", "type", "read"),
        null, null, "date DESC")?.use {
        while (it.moveToNext() && out.size < 30000) out.add(Msg(it.getLong(0), it.getString(1) ?: "",
            it.getString(2) ?: "", it.getLong(3), it.getInt(4), it.getInt(5) == 1))
    }
    return out
}

// Filtra en memoria: no vuelve a consultar el teléfono
fun loadMessages(c: Context, where: String?, args: Array<String>?, hidden: Boolean = false): List<Msg> {
    val data = snapshot ?: return emptyList()
    val thread = args?.firstOrNull()?.toLongOrNull()
    var list = if (where?.contains("thread_id=?") == true) data.threads[thread].orEmpty() else data.all
    if (where?.contains("thread_id!=?") == true) list = list.filter { it.thread != thread }
    if (where?.contains("type=1") == true) list = list.filter { it.type == 1 }
    else if (where?.contains("thread_id=?") != true) list = list.take(2000)
    if (!hidden) {
        val removed = gone(c).map { it.substringBeforeLast('|') }.toHashSet()
        if (removed.isNotEmpty()) list = list.filterNot { "${it.thread}|${it.date}" in removed }
    }
    val saved = prefs(c)
    val forced = saved.all.filterKeys { it.startsWith("unread_") }.values.toHashSet()
    return list.map {
        val read = it.type != 1 || (it.date !in forced &&
            (it.read || it.date <= saved.getLong("seen_" + key(it.address), 0L)))
        if (read == it.read) it else it.copy(read = read)
    }
}

// ---------- Fotos en segundo plano ----------

private val painter = Executors.newFixedThreadPool(2)

fun showPicture(view: ImageView, uri: String, ready: (Bitmap) -> Unit) {
    fun paint(image: Bitmap) { view.setImageBitmap(image); ready(image) }
    cache.get(uri)?.let { paint(it); return }
    val app = view.context.applicationContext
    painter.execute {
        val image = picture(app, uri) ?: return@execute
        Handler(Looper.getMainLooper()).post { paint(image) }
    }
}

// Si es un GIF, cambia la imagen fija por la animada
fun animateGif(view: ImageView, uri: String, ready: (android.graphics.drawable.Drawable) -> Unit = {}) {
    if (uri.contains('#')) return
    val app = view.context.applicationContext
    painter.execute {
        val image = try {
            val source = Uri.parse(uri)
            val head = ByteArray(3)
            app.contentResolver.openInputStream(source)!!.use { it.read(head) }
            if (String(head) != "GIF" && String(head) != "RIF") null
            else ImageDecoder.decodeDrawable(ImageDecoder.createSource(app.contentResolver, source))
        } catch (e: Exception) { null } ?: return@execute
        Handler(Looper.getMainLooper()).post {
            view.setImageDrawable(image)
            (image as? android.graphics.drawable.AnimatedImageDrawable)?.start()
            ready(image)
        }
    }
}

// Borra el mensaje de ese momento, sea SMS o MMS
fun deleteAt(c: Context, thread: String, date: Long) {
    c.contentResolver.delete(Telephony.Sms.CONTENT_URI, "thread_id=? AND date=?", arrayOf(thread, "$date"))
    c.contentResolver.delete(Uri.parse("content://mms"), "thread_id=? AND date=?", arrayOf(thread, "${date / 1000}"))
}
