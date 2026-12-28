package com.mio.mensajes

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText

// Campo de texto que acepta stickers y GIF del teclado, e imágenes pegadas
class Entrada(context: Context, private val image: (Uri) -> Unit) : EditText(context) {
    override fun onCreateInputConnection(out: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(out) ?: return null
        out.contentMimeTypes = arrayOf("image/*", "image/png", "image/gif", "image/webp", "image/jpeg")
        return object : InputConnectionWrapper(base, false) {
            override fun commitContent(info: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
                val grant = flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0
                if (grant) try { info.requestPermission() } catch (e: Exception) { return false }
                image(info.contentUri)
                if (grant) info.releasePermission()
                return true
            }
        }
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            val item = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)
            val uri = item?.uri
            if (uri != null && context.contentResolver.getType(uri)?.startsWith("image/") == true) {
                image(uri)
                return true
            }
        }
        return super.onTextContextMenuItem(id)
    }
}
