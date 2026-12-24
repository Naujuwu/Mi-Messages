package com.mio.mensajes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color

object Glifos {
    private val files = mapOf(
        "bell" to R.drawable.bell,
        "bell_fill" to R.drawable.bell_fill,
        "bell_slash" to R.drawable.bell_slash,
        "bell_slash_fill" to R.drawable.bell_slash_fill,
        "bold" to R.drawable.bold,
        "checkmark" to R.drawable.checkmark,
        "checkmark_circle" to R.drawable.checkmark_circle,
        "checkmark_circle_fill" to R.drawable.checkmark_circle_fill,
        "chevron_backward" to R.drawable.chevron_backward,
        "chevron_compact_forward" to R.drawable.chevron_compact_forward,
        "chevron_compact_right" to R.drawable.chevron_compact_right,
        "chevron_forward" to R.drawable.chevron_forward,
        "clock" to R.drawable.clock,
        "clock_fill" to R.drawable.clock_fill,
        "document_on_clipboard" to R.drawable.document_on_clipboard,
        "document_on_clipboard_fill" to R.drawable.document_on_clipboard_fill,
        "ellipsis_circle" to R.drawable.ellipsis_circle,
        "ellipsis_circle_fill" to R.drawable.ellipsis_circle_fill,
        "envelope" to R.drawable.envelope,
        "envelope_fill" to R.drawable.envelope_fill,
        "exclamationmark_circle" to R.drawable.exclamationmark_circle,
        "exclamationmark_circle_fill" to R.drawable.exclamationmark_circle_fill,
        "face_smiling" to R.drawable.face_smiling,
        "face_smiling_inverse" to R.drawable.face_smiling_inverse,
        "info_circle_fill" to R.drawable.info_circle_fill,
        "italic" to R.drawable.italic,
        "line_3_horizontal_decrease" to R.drawable.line_3_horizontal_decrease,
        "lock_fill" to R.drawable.lock_fill,
        "magnifyingglass" to R.drawable.magnifyingglass,
        "message" to R.drawable.message,
        "message_badge" to R.drawable.message_badge,
        "message_badge_filled_fill" to R.drawable.message_badge_filled_fill,
        "message_fill" to R.drawable.message_fill,
        "microphone" to R.drawable.microphone,
        "microphone_fill" to R.drawable.microphone_fill,
        "moon_fill" to R.drawable.moon_fill,
        "pause_circle_fill" to R.drawable.pause_circle_fill,
        "pause_fill" to R.drawable.pause_fill,
        "person_crop_circle" to R.drawable.person_crop_circle,
        "person_crop_circle_fill" to R.drawable.person_crop_circle_fill,
        "phone" to R.drawable.phone,
        "phone_fill" to R.drawable.phone_fill,
        "pin" to R.drawable.pin,
        "pin_circle" to R.drawable.pin_circle,
        "pin_circle_fill" to R.drawable.pin_circle_fill,
        "pin_fill" to R.drawable.pin_fill,
        "pin_slash" to R.drawable.pin_slash,
        "pin_slash_fill" to R.drawable.pin_slash_fill,
        "pip_enter" to R.drawable.pip_enter,
        "pip_exit" to R.drawable.pip_exit,
        "play_circle_fill" to R.drawable.play_circle_fill,
        "play_fill" to R.drawable.play_fill,
        "plus" to R.drawable.plus,
        "plus_circle_fill" to R.drawable.plus_circle_fill,
        "reply_fill" to R.drawable.reply_fill,
        "reply_unfill" to R.drawable.reply_unfill,
        "select_out" to R.drawable.select_out,
        "square_and_arrow_down" to R.drawable.square_and_arrow_down,
        "square_and_arrow_down_fill" to R.drawable.square_and_arrow_down_fill,
        "square_and_arrow_up" to R.drawable.square_and_arrow_up,
        "square_and_arrow_up_fill" to R.drawable.square_and_arrow_up_fill,
        "square_and_pencil" to R.drawable.square_and_pencil,
        "square_grid_2x2_fill" to R.drawable.square_grid_2x2_fill,
        "strikethrough" to R.drawable.strikethrough,
        "ten_wise" to R.drawable.ten_wise,
        "ten_wise_back" to R.drawable.ten_wise_back,
        "translate" to R.drawable.translate,
        "trash" to R.drawable.trash,
        "trash_fill" to R.drawable.trash_fill,
        "underline" to R.drawable.underline,
        "video" to R.drawable.video,
        "video_fill" to R.drawable.video_fill,
        "waveform" to R.drawable.waveform,
        "xmark" to R.drawable.xmark,
        "xmark_bin" to R.drawable.xmark_bin,
        "xmark_bin_fill" to R.drawable.xmark_bin_fill,
        "xmark_circle" to R.drawable.xmark_circle,
        "play" to R.drawable.play_fill,
        "pause" to R.drawable.pause_fill,
        "search" to R.drawable.magnifyingglass,
        "bellon" to R.drawable.bell,
        "bellfill" to R.drawable.bell_fill,
        "belloff" to R.drawable.bell_slash,
        "copy" to R.drawable.document_on_clipboard,
        "bubblefill" to R.drawable.message_fill,
        "pushpin" to R.drawable.pin,
        "pinoff" to R.drawable.pin_slash,
        "trashfill" to R.drawable.trash_fill,
        "filter" to R.drawable.line_3_horizontal_decrease,
        "mail" to R.drawable.envelope,
        "compose" to R.drawable.square_and_pencil,
        "save" to R.drawable.square_and_arrow_down,
        "mic" to R.drawable.microphone,
        "micfill" to R.drawable.microphone_fill,
        "person" to R.drawable.person_crop_circle,
        "contact" to R.drawable.person_crop_circle,
        "send" to R.drawable.square_and_arrow_up,
        "share" to R.drawable.square_and_arrow_up,
        "download" to R.drawable.square_and_arrow_down,
        "lock" to R.drawable.lock_fill,
        "moon" to R.drawable.moon_fill,
        "close" to R.drawable.xmark,
        "check" to R.drawable.checkmark,
        "reply" to R.drawable.reply_fill
    )

    // Dibuja el glifo centrado en (cx, cy); size es su lado más largo.
    // Devuelve false cuando el nombre no está registrado.
    fun draw(context: Context, c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int): Boolean {
        val id = files[name] ?: return false
        val d = context.getDrawable(id)?.mutate() ?: return false
        val w = d.intrinsicWidth.toFloat()
        val h = d.intrinsicHeight.toFloat()
        if (w <= 0f || h <= 0f) return false
        val k = size / maxOf(w, h)
        d.setBounds(0, 0, w.toInt(), h.toInt())
        d.setTint(color or -0x1000000)
        d.alpha = Color.alpha(color)
        val save = c.save()
        c.translate(cx - w * k / 2f, cy - h * k / 2f)
        c.scale(k, k)
        d.draw(c)
        c.restoreToCount(save)
        return true
    }
}
