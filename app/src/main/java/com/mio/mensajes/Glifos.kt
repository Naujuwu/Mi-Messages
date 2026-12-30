package com.mio.mensajes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color

object Glifos {
    // ancho y alto son el viewport del XML. Todos comparten la misma escala,
    // así cada símbolo conserva su proporción respecto a los demás.
    // ajuste corrige los XML que vienen exportados a una escala mayor.
    private class Glifo(val res: Int, val ancho: Float, val alto: Float, val ajuste: Float = 1f)

    // Diámetro de los símbolos circulares: es lo que mide "size".
    private const val REFERENCIA = 20.5381f

    private val glifos = mapOf(
        "scissors" to Glifo(R.drawable.scissors, 27.4572f, 21.4769f),
        "arrow_uturn_backward_circle" to Glifo(R.drawable.arrow_uturn_backward_circle, 20.5381f, 20.1848f),
        "arrow_uturn_forward_circle" to Glifo(R.drawable.arrow_uturn_forward_circle, 20.5381f, 20.1848f),
        "document_on_document" to Glifo(R.drawable.document_on_document, 20.6748f, 24.8633f),
        "pencil" to Glifo(R.drawable.pencil, 16.6027f, 16.207f),
        "person_2_circle" to Glifo(R.drawable.person_2_circle, 20.5381f, 20.1848f),
        "person_circle" to Glifo(R.drawable.person_circle, 20.5381f, 20.1848f),
        "arrow_uturn_forward" to Glifo(R.drawable.arrow_uturn_forward, 19.0609f, 18.5945f),
        "arrow_uturn_left" to Glifo(R.drawable.arrow_uturn_left, 19.0609f, 18.5945f),
        "character_magnify" to Glifo(R.drawable.character_magnify, 24.1646f, 19.1957f),
        "character_textbox" to Glifo(R.drawable.character_textbox, 24.373f, 18.2476f),
        "info_circle" to Glifo(R.drawable.info_circle, 20.5381f, 20.1848f),
        "line_3_horizontal" to Glifo(R.drawable.line_3_horizontal, 20.3721f, 10.6023f),
        "photo" to Glifo(R.drawable.photo, 23.4906f, 18.2316f),
        "photos" to Glifo(R.drawable.photo_on_rectangle, 25.0344f, 20.273f),
        "screenshot" to Glifo(R.drawable.camera_viewfinder, 19.7092f, 19.3629f),
        "minus" to Glifo(R.drawable.minus, 16.6908f, 2.2035f),
        "signature" to Glifo(R.drawable.signature, 30.1183f, 25.5406f),
        "square_on_circle" to Glifo(R.drawable.square_on_circle, 23.7439f, 22.8457f),
        "memoji" to Glifo(R.drawable.memoji, 18.1844f, 22.6000f),
        "car_fill" to Glifo(R.drawable.car_fill, 23.9045f, 18.7238f),
        "tram_fill" to Glifo(R.drawable.tram_fill, 17.5886f, 25.1847f),
        "figure_walk" to Glifo(R.drawable.figure_walk, 14.4176f, 23.1551f),
        "mappin" to Glifo(R.drawable.mappin, 8.0820f, 21.9613f),
        "bell" to Glifo(R.drawable.bell, 19.3094f, 20.4808f),
        "bell_fill" to Glifo(R.drawable.bell_fill, 19.1828f, 20.7957f),
        "bell_slash" to Glifo(R.drawable.bell_slash, 22.0247f, 21.9636f),
        "bell_slash_fill" to Glifo(R.drawable.bell_slash_fill, 21.9346f, 21.7031f),
        "bold" to Glifo(R.drawable.bold, 12.2328f, 14.1293f),
        "checkmark" to Glifo(R.drawable.checkmark, 17.6199f, 17.4086f),
        "checkmark_circle" to Glifo(R.drawable.checkmark_circle, 20.5381f, 20.1848f),
        "checkmark_circle_fill" to Glifo(R.drawable.checkmark_circle_fill, 20.5381f, 20.1848f),
        "chevron_backward" to Glifo(R.drawable.chevron_backward, 12.8601f, 17.2969f),
        "chevron_compact_forward" to Glifo(R.drawable.chevron_compact_forward, 5.68943f, 17.7203f),
        "chevron_compact_right" to Glifo(R.drawable.chevron_compact_right, 5.68943f, 17.7203f),
        "chevron_forward" to Glifo(R.drawable.chevron_forward, 12.1535f, 17.2969f),
        "clock" to Glifo(R.drawable.clock, 20.5381f, 20.1848f),
        "clock_fill" to Glifo(R.drawable.clock_fill, 20.5381f, 20.1848f),
        "document_on_clipboard" to Glifo(R.drawable.document_on_clipboard, 20.6748f, 24.8633f),
        "document_on_clipboard_fill" to Glifo(R.drawable.document_on_clipboard_fill, 23.5156f, 27.6613f, 0.89f),
        "ellipsis_circle" to Glifo(R.drawable.ellipsis_circle, 20.5381f, 20.1848f),
        "ellipsis_circle_fill" to Glifo(R.drawable.ellipsis_circle_fill, 20.5381f, 20.1848f),
        "envelope" to Glifo(R.drawable.envelope, 24.2703f, 17.1445f),
        "envelope_fill" to Glifo(R.drawable.envelope_fill, 24.2703f, 17.1445f),
        "exclamationmark_circle" to Glifo(R.drawable.exclamationmark_circle, 20.5381f, 20.1848f),
        "exclamationmark_circle_fill" to Glifo(R.drawable.exclamationmark_circle_fill, 20.5381f, 20.1848f),
        "face_smiling" to Glifo(R.drawable.face_smiling, 20.5381f, 20.1848f),
        "face_smiling_inverse" to Glifo(R.drawable.face_smiling_inverse, 20.5381f, 20.1848f),
        "info_circle_fill" to Glifo(R.drawable.info_circle_fill, 20.5381f, 20.1848f),
        "italic" to Glifo(R.drawable.italic, 10.7932f, 14.1293f),
        "line_3_horizontal_decrease" to Glifo(R.drawable.line_3_horizontal_decrease, 20.3721f, 11.9562f),
        "lock_fill" to Glifo(R.drawable.lock_fill, 14.0271f, 19.973f),
        "magnifyingglass" to Glifo(R.drawable.magnifyingglass, 19.642f, 19.4609f),
        "message" to Glifo(R.drawable.message, 28.6523f, 25.9863f, 0.84f),
        "message_badge" to Glifo(R.drawable.message_badge, 31.0645f, 29.0918f, 0.84f),
        "message_badge_filled_fill" to Glifo(R.drawable.message_badge_filled_fill, 31.0645f, 29.0918f, 0.84f),
        "message_fill" to Glifo(R.drawable.message_fill, 28.6523f, 25.8887f, 0.84f),
        "microphone" to Glifo(R.drawable.microphone, 15.1955f, 22.7484f),
        "microphone_fill" to Glifo(R.drawable.microphone_fill, 15.1955f, 22.6094f),
        "moon_fill" to Glifo(R.drawable.moon_fill, 20.0434f, 19.8238f),
        "pause_circle_fill" to Glifo(R.drawable.pause_circle_fill, 20.5381f, 20.1848f),
        "pause_fill" to Glifo(R.drawable.pause_fill, 12.8273f, 16.6859f),
        "person_crop_circle" to Glifo(R.drawable.person_crop_circle, 20.5381f, 20.1848f),
        "person_crop_circle_fill" to Glifo(R.drawable.person_crop_circle_fill, 20.5381f, 20.1848f),
        "phone" to Glifo(R.drawable.phone, 19.7728f, 19.3749f),
        "phone_fill" to Glifo(R.drawable.phone_fill, 18.8914f, 18.5418f),
        "pin" to Glifo(R.drawable.pin, 15.784f, 23.689f),
        "pin_circle" to Glifo(R.drawable.pin_circle, 20.5381f, 20.1848f),
        "pin_circle_fill" to Glifo(R.drawable.pin_circle_fill, 20.5381f, 20.1848f),
        "pin_fill" to Glifo(R.drawable.pin_fill, 15.784f, 23.689f),
        "pin_slash" to Glifo(R.drawable.pin_slash, 22.8885f, 23.689f),
        "pin_slash_fill" to Glifo(R.drawable.pin_slash_fill, 22.8885f, 23.689f),
        "pip_enter" to Glifo(R.drawable.pip_enter, 26.093f, 20.9601f),
        "pip_exit" to Glifo(R.drawable.pip_exit, 26.093f, 20.9601f),
        "play_circle_fill" to Glifo(R.drawable.play_circle_fill, 20.5381f, 20.1848f),
        "play_fill" to Glifo(R.drawable.play_fill, 16.841f, 16.9785f),
        "plus" to Glifo(R.drawable.plus, 16.7066f, 16.3516f),
        "plus_circle_fill" to Glifo(R.drawable.plus_circle_fill, 20.5381f, 20.1848f),
        "reply_fill" to Glifo(R.drawable.reply_fill, 22.4277f, 18.1695f),
        "reply_unfill" to Glifo(R.drawable.reply_unfill, 22.4277f, 18.1695f),
        "select_out" to Glifo(R.drawable.select_out, 16.6092f, 26.3461f),
        "square_and_arrow_down" to Glifo(R.drawable.square_and_arrow_down, 18.0099f, 25.2609f),
        "square_and_arrow_down_fill" to Glifo(R.drawable.square_and_arrow_down_fill, 18.0099f, 21.575f),
        "square_and_arrow_up" to Glifo(R.drawable.square_and_arrow_up, 18.0099f, 27.1672f),
        "square_and_arrow_up_fill" to Glifo(R.drawable.square_and_arrow_up_fill, 18.0099f, 24.0887f),
        "square_and_pencil" to Glifo(R.drawable.square_and_pencil, 23.9722f, 23.6053f),
        "square_grid_2x2_fill" to Glifo(R.drawable.square_grid_2x2_fill, 18.5894f, 18.2476f),
        "strikethrough" to Glifo(R.drawable.strikethrough, 16.9853f, 14.6441f),
        "ten_wise" to Glifo(R.drawable.ten_wise, 20.5381f, 23.885f),
        "ten_wise_back" to Glifo(R.drawable.ten_wise_back, 20.5381f, 23.885f),
        "translate" to Glifo(R.drawable.translate, 38.9551f, 28.1348f, 0.72f),
        "trash" to Glifo(R.drawable.trash, 19.6139f, 23.8449f),
        "trash_fill" to Glifo(R.drawable.trash_fill, 19.6139f, 23.8449f),
        "underline" to Glifo(R.drawable.underline, 12.0933f, 20.8422f),
        "video" to Glifo(R.drawable.video, 32.5f, 20.6348f, 0.83f),
        "video_fill" to Glifo(R.drawable.video_fill, 32.3242f, 20.4199f, 0.83f),
        "waveform" to Glifo(R.drawable.waveform, 18.8955f, 20.8152f),
        "xmark" to Glifo(R.drawable.xmark, 16.0884f, 15.7404f),
        "xmark_bin" to Glifo(R.drawable.xmark_bin, 24.2513f, 18.2476f),
        "xmark_bin_fill" to Glifo(R.drawable.xmark_bin_fill, 24.0877f, 18.2476f),
        "xmark_circle" to Glifo(R.drawable.xmark_circle, 20.5381f, 20.1848f)
    )

    private val alias = mapOf(
        "play" to "play_fill",
        "pause" to "pause_fill",
        "search" to "magnifyingglass",
        "bellon" to "bell_fill",
        "bellfill" to "bell_slash_fill",
        "belloff" to "bell_slash",
        "copy" to "document_on_document",
        "bubblefill" to "message_fill",
        "pushpin" to "pin_fill",
        "pinoff" to "pin_slash",
        "trashfill" to "trash_fill",
        "filter" to "line_3_horizontal_decrease",
        "mail" to "envelope",
        "compose" to "square_and_pencil",
        "save" to "square_and_arrow_down",
        "mic" to "microphone",
        "micfill" to "microphone_fill",
        "person" to "person_circle",
        "contact" to "person_circle",
        "send" to "square_and_arrow_up",
        "share" to "square_and_arrow_up",
        "download" to "square_and_arrow_down",
        "lock" to "lock_fill",
        "moon" to "moon_fill",
        "close" to "xmark",
        "check" to "checkmark",
        "reply" to "reply_unfill",
        "x" to "xmark",
        "back" to "chevron_backward",
        "chev" to "chevron_forward",
        "chevron" to "chevron_compact_right",
        "grid" to "square_grid_2x2_fill",
        "more" to "ellipsis_circle",
        "select" to "select_out",
        "wave" to "waveform",
        "junk" to "xmark_bin",
        "unknown" to "person_crop_circle",
        "unread" to "message_badge",
        "bubbles" to "message"
    )

    // Dibuja el glifo centrado en (cx, cy). size es el diámetro que tendría un
    // símbolo circular; los demás se escalan en proporción a él.
    // Devuelve false cuando el nombre no está registrado.
    fun draw(context: Context, c: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int): Boolean {
        val g = glifos[alias[name] ?: name] ?: return false
        val d = context.getDrawable(g.res)?.mutate() ?: return false
        // Límites grandes para no perder la proporción al redondear a enteros.
        val w = Math.round(g.ancho * 100f)
        val h = Math.round(g.alto * 100f)
        val k = size * g.ajuste / (REFERENCIA * 100f)
        d.setBounds(0, 0, w, h)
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
