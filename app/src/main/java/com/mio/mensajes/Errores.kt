package com.mio.mensajes

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore

// Guarda cada cierre inesperado en la carpeta Descargas, aunque la app no llegue a abrir
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        try { Red.start(this) } catch (_: Exception) {}
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val values = ContentValues().apply {
                    put("_display_name", "Mensajes-error-${System.currentTimeMillis()}.txt")
                    put("mime_type", "text/plain")
                }
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { file ->
                    contentResolver.openOutputStream(file)?.use {
                        it.write("Android ${Build.VERSION.SDK_INT}\n${error.stackTraceToString()}".toByteArray())
                    }
                }
            } catch (_: Throwable) {}
            system?.uncaughtException(thread, error)
        }
    }
}
