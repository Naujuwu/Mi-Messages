package com.mio.mensajes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream

// Packs de stickers: una carpeta por pack. Se envían solo por Mio Network
object Packs {
    private const val MAX_BYTES = 500_000 // límite de un sticker animado
    private const val MAX_READ = 4_000_000
    private const val MAX_COUNT = 120

    private fun root(c: Context) = File(c.filesDir, "packs")

    fun all(c: Context): List<File> =
        root(c).listFiles()?.filter { it.isDirectory && stickers(it).isNotEmpty() }?.sortedBy { it.name } ?: emptyList()

    fun stickers(pack: File): List<String> = pack.listFiles()?.map { it.path }?.sorted() ?: emptyList()

    fun isPack(c: Context, path: String) = path.startsWith(root(c).path + "/")

    fun type(path: String) = when (path.substringAfterLast('.')) {
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    // Tamaños de sticker animado: se muestran sin burbuja
    fun isSize(w: Int, h: Int) = w == h && (w == 300 || w == 408 || w == 512 || w == 618)

    fun drawable(path: String): Drawable? = try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(path))).also { (it as? AnimatedImageDrawable)?.start() }
    } catch (e: Exception) { null }

    // Cada ZIP es un pack; las imágenes sueltas van juntas en otro. Devuelve (guardados, omitidos)
    fun import(c: Context, uris: List<Uri>): Pair<Int, Int> {
        var saved = 0
        var skipped = 0
        val stamp = System.currentTimeMillis()
        var packs = 0
        fun newPack() = File(root(c), "$stamp-${packs++}").apply { mkdirs() }
        var loose: File? = null
        var looseCount = 0

        fun add(folder: File, index: Int, data: ByteArray?): Boolean {
            val ok = data != null && save(folder, index, data)
            if (ok) saved++ else skipped++
            return ok
        }

        uris.forEach { uri ->
            try {
                val head = ByteArray(2)
                c.contentResolver.openInputStream(uri)!!.use { it.read(head) }
                if (String(head) == "PK") {
                    val folder = newPack()
                    var count = 0
                    ZipInputStream(c.contentResolver.openInputStream(uri)!!).use { zip ->
                        while (count < MAX_COUNT) {
                            val entry = zip.nextEntry ?: break
                            val name = entry.name.substringAfterLast('/').lowercase()
                            // El icono de la bandeja y los archivos ocultos no son stickers
                            if (entry.isDirectory || name.startsWith(".") || name.startsWith("tray") ||
                                name.substringAfterLast('.') !in listOf("png", "gif", "webp", "jpg", "jpeg")) continue
                            if (add(folder, count, read(zip))) count++
                        }
                    }
                    if (count == 0) folder.delete()
                } else if (looseCount < MAX_COUNT) {
                    val folder = loose ?: newPack().also { loose = it }
                    if (add(folder, looseCount, c.contentResolver.openInputStream(uri)!!.use { read(it) })) looseCount++
                } else skipped++
            } catch (e: Exception) { skipped++ }
        }
        if (looseCount == 0) loose?.delete()
        return saved to skipped
    }

    private fun read(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val block = ByteArray(16_384)
        while (true) {
            val n = input.read(block)
            if (n < 0) return out.toByteArray()
            out.write(block, 0, n)
            if (out.size() > MAX_READ) return null
        }
    }

    private fun animated(data: ByteArray): String? {
        val head = String(data, 0, minOf(data.size, 64), Charsets.ISO_8859_1)
        return when {
            head.startsWith("GIF") -> "gif"
            head.startsWith("RIFF") && head.contains("WEBP") && head.contains("ANIM") -> "webp"
            else -> null
        }
    }

    private fun save(folder: File, index: Int, data: ByteArray): Boolean = try {
        val name = "%03d".format(index)
        val moving = animated(data)
        if (moving != null) {
            // Los animados se guardan tal cual para no perder el movimiento
            if (data.size > MAX_BYTES) false
            else { File(folder, "$name.$moving").writeBytes(data); true }
        } else {
            // Los fijos van a 320 px, como los demás stickers de la app
            val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = minOf(1f, 320f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(maxOf(1, (info.size.width * k).toInt()), maxOf(1, (info.size.height * k).toInt()))
            }
            val square = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
            val k = 320f / maxOf(image.width, image.height)
            val w = image.width * k
            val h = image.height * k
            Canvas(square).drawBitmap(image, null, RectF((320 - w) / 2, (320 - h) / 2, (320 + w) / 2, (320 + h) / 2),
                Paint(Paint.FILTER_BITMAP_FLAG))
            File(folder, "$name.png").outputStream().use { square.compress(Bitmap.CompressFormat.PNG, 100, it) }
            true
        }
    } catch (e: Exception) { false }
}
