package com.mio.mensajes

import android.content.Context
import android.graphics.*

// Iconos vectoriales (res/drawable) que se tiñen del color pedido
object Glifos {
    private val files = mapOf(
        "search" to R.drawable.search, "bellon" to R.drawable.bell_fill,
        "bellfill" to R.drawable.bell_slash_fill, "belloff" to R.drawable.bell_slash_fill,
        "bubblefill" to R.drawable.message_fill, "video" to R.drawable.video_fill,
        "pin" to R.drawable.pin_fill, "pushpin" to R.drawable.pin_fill,
        "mail" to R.drawable.envelope, "compose" to R.drawable.pencil,
        "save" to R.drawable.download,
        "bell" to R.drawable.bell, "bell_fill" to R.drawable.bell_fill, "bell_slash" to R.drawable.bell_slash,
        "bell_slash_fill" to R.drawable.bell_slash_fill, "bold" to R.drawable.bold, "checkmark" to R.drawable.checkmark,
        "checkmark_circle" to R.drawable.checkmark_circle, "checkmark_circle_fill" to R.drawable.checkmark_circle_fill, "chevron_backward" to R.drawable.chevron_backward,
        "chevron_compact_forward" to R.drawable.chevron_compact_forward, "chevron_down" to R.drawable.chevron_down, "chevron_forward" to R.drawable.chevron_forward,
        "chevron_up" to R.drawable.chevron_up, "circle" to R.drawable.circle, "circle_fill" to R.drawable.circle_fill,
        "doc_text" to R.drawable.doc_text, "ellipsis" to R.drawable.ellipsis, "face_smiling" to R.drawable.face_smiling,
        "face_smiling_fill" to R.drawable.face_smiling_fill, "hand_thumbsup" to R.drawable.hand_thumbsup, "hand_thumbsup_fill" to R.drawable.hand_thumbsup_fill,
        "heart" to R.drawable.heart, "heart_fill" to R.drawable.heart_fill, "info_circle" to R.drawable.info_circle,
        "info_circle_fill" to R.drawable.info_circle_fill, "link" to R.drawable.link, "location" to R.drawable.location,
        "lock" to R.drawable.lock, "mic" to R.drawable.mic, "mic_fill" to R.drawable.mic_fill,
        "paperclip" to R.drawable.paperclip, "pencil" to R.drawable.pencil, "photo" to R.drawable.photo,
        "photo_fill" to R.drawable.photo_fill, "plus" to R.drawable.plus, "plus_circle" to R.drawable.plus_circle,
        "plus_circle_fill" to R.drawable.plus_circle_fill, "reply" to R.drawable.reply, "send" to R.drawable.send,
        "settings" to R.drawable.settings, "share" to R.drawable.share, "speaker_wave_2" to R.drawable.speaker_wave_2,
        "sticker" to R.drawable.sticker, "text_bubble" to R.drawable.text_bubble, "text_bubble_fill" to R.drawable.text_bubble_fill,
        "video_fill" to R.drawable.video_fill, "xmark" to R.drawable.xmark, "xmark_circle" to R.drawable.xmark_circle,
        "xmark_circle_fill" to R.drawable.xmark_circle_fill, "arrow_clockwise" to R.drawable.arrow_clockwise, "arrow_down" to R.drawable.arrow_down,
        "arrow_up" to R.drawable.arrow_up, "calendar" to R.drawable.calendar, "camera" to R.drawable.camera,
        "camera_fill" to R.drawable.camera_fill, "checkmark_seal" to R.drawable.checkmark_seal, "clock" to R.drawable.clock,
        "clock_fill" to R.drawable.clock_fill, "contact" to R.drawable.contact, "download" to R.drawable.download,
        "envelope" to R.drawable.envelope, "exclamationmark_circle" to R.drawable.exclamationmark_circle, "flag" to R.drawable.flag,
        "flag_fill" to R.drawable.flag_fill, "gear" to R.drawable.gear, "gift" to R.drawable.gift,
        "image" to R.drawable.image, "keyboard" to R.drawable.keyboard, "message" to R.drawable.message,
        "message_fill" to R.drawable.message_fill, "moon" to R.drawable.moon, "pin_fill" to R.drawable.pin_fill,
        "waveform" to R.drawable.waveform, "wifi" to R.drawable.wifi)

    // Dibuja el icono centrado en (cx, cy); "size" es su lado más largo. Devuelve false si no existe
    fun draw(context: Context, c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int): Boolean {
        val id = files[name] ?: return false
        val d = context.getDrawable(id)!!.mutate()
        val w = d.intrinsicWidth.toFloat()
        val h = d.intrinsicHeight.toFloat()
        val k = size / maxOf(w, h)
        d.setBounds(0, 0, w.toInt(), h.toInt())
        d.setTint(color or -0x1000000)
        d.alpha = Color.alpha(color)
        val save = c.save()
        c.translate(cx - w * k / 2, cy - h * k / 2)
        c.scale(k, k)
        d.draw(c)
        c.restoreToCount(save)
        return true
    }
}
