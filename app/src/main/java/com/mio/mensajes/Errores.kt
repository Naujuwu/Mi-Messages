package com.mio.mensajes

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import java.io.File

// Anota por dónde va un envío; si la app se cierra, se sabe cuál fue el último paso
object Paso {
    private var file: File? = null

    fun open(c: Context) { file = File(c.filesDir, "pasos.txt") }

    fun start(name: String) {
        try { file?.writeText("$name\n") } catch (_: Exception) {}
    }

    fun mark(step: String) {
        try { file?.takeIf { it.exists() }?.appendText("$step\n") } catch (_: Exception) {}
    }

    // El envío terminó y la app siguió abierta
    fun done() {
        try { file?.delete() } catch (_: Exception) {}
    }

    fun take(): String {
        val f = file ?: return ""
        if (!f.exists()) return ""
        val text = f.readText()
        f.delete()
        return text
    }
}

// Guarda cada cierre inesperado en la carpeta Descargas, aunque la app no llegue a abrir
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Paso.open(this)
        try { lastExit() } catch (_: Throwable) {}
        try { Red.start(this) } catch (_: Exception) {}
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                save("error", "Android ${Build.VERSION.SDK_INT}\n${error.stackTraceToString()}")
            } catch (_: Throwable) {}
            system?.uncaughtException(thread, error)
        }
    }

    private fun save(kind: String, text: String) {
        val values = ContentValues().apply {
            put("_display_name", "Mensajes-$kind-${System.currentTimeMillis()}.txt")
            put("mime_type", "text/plain")
        }
        contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { file ->
            contentResolver.openOutputStream(file)?.use { it.write(text.toByteArray()) }
        }
    }

    // Los fallos del sistema de dibujo o del mapa no pasan por el registro normal:
    // se le pregunta a Android por qué terminó la app la última vez
    private fun lastExit() {
        val steps = Paso.take()
        var report = ""
        if (Build.VERSION.SDK_INT >= 30) {
            val info = getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(packageName, 0, 10)
                .firstOrNull { it.processName == packageName }
            val store = getSharedPreferences("cierres", Context.MODE_PRIVATE)
            if (info != null && info.timestamp > store.getLong("last", 0L)) {
                store.edit().putLong("last", info.timestamp).apply()
                val bad = info.reason == ApplicationExitInfo.REASON_CRASH ||
                    info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == ApplicationExitInfo.REASON_ANR ||
                    info.reason == ApplicationExitInfo.REASON_SIGNALED
                if (bad || steps.isNotEmpty()) {
                    report = "Motivo: ${info.reason}\nEstado: ${info.status}\n" +
                        "Descripción: ${info.description}\n"
                    // El detalle viene en binario: se rescata solo el texto legible
                    val trace = try {
                        info.traceInputStream?.use { String(it.readBytes(), Charsets.ISO_8859_1) }
                    } catch (e: Exception) { null }
                    if (trace != null) report += "\n--- Detalle ---\n" +
                        Regex("[\\x20-\\x7E\\n\\t]{4,}").findAll(trace)
                            .joinToString("\n") { it.value }.take(300_000)
                }
            }
        }
        if (steps.isEmpty() && report.isEmpty()) return
        save("cierre", "Android ${Build.VERSION.SDK_INT} · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "--- Pasos ---\n$steps\n$report")
        Toast.makeText(this, "Se guardó un reporte en Descargas".tr, Toast.LENGTH_LONG).show()
    }
}
