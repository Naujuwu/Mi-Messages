package com.mio.mensajes

import java.util.Locale

// Traducción de la interfaz según el idioma elegido en la información de la app
private object Idioma {
    val en = mapOf(
        "Cancelar" to "Cancel",
        "Listo" to "Done",
        "Mensajes" to "Messages",
        "Fotos" to "Photos",
        "Eliminar" to "Delete",
        "Editar" to "Edit",
        "Ubicación" to "Location",
        "Guardar" to "Save",
        "Enviar más tarde" to "Send Later",
        "Copiar" to "Copy",
        "Continuar" to "Continue",
        "Buscar" to "Search",
        "Seleccionar todo" to "Select All",
        "Todo" to "All",
        "Recuperar" to "Recover",
        "Llamar" to "Call",
        "Hoy" to "Today",
        "Ayer" to "Yesterday",
        "Responder" to "Reply",
        "Rehacer" to "Redo",
        "Deshacer" to "Undo",
        "Pegar" to "Paste",
        "Cortar" to "Cut",
        "Más…" to "More…",
        "Fijar" to "Pin",
        "Dejar de fijar" to "Unpin",
        "Enviar" to "Send",
        "Entregado" to "Delivered",
        "Efectos de texto" to "Text Effects",
        "Compartir…" to "Share…",
        "Compartir" to "Share",
        "Añadir contacto" to "Add Contact",
        "Cámara" to "Camera",
        "Ahora no" to "Not Now",
        "Eliminar mensaje" to "Delete Message",
        "Bloquear" to "Block",
        "Datos" to "Info",
        "Fondos" to "Backgrounds",
        "Enlaces" to "Links",
        "Recientes" to "Recents",
        "Marcador" to "Marker",
        "Correo" to "Mail",
        "Abrir enlace" to "Open Link",
        "Ver en mapa" to "View on Map",
        "Crear evento" to "Create Event")
    val es = mapOf(
        "Edit" to "Editar",
        "Hide Alerts" to "Ocultar alertas",
        "Delete" to "Eliminar",
        "Polls" to "Encuestas",
        "Cancel" to "Cancelar",
        "Done" to "Listo",
        "Send Later" to "Enviar más tarde",
        "Reply" to "Responder",
        "Copy" to "Copiar",
        "Search" to "Buscar")
}

val String.tr: String
    get() = when (Locale.getDefault().language) {
        "en" -> Idioma.en[this] ?: this
        "es" -> Idioma.es[this] ?: this
        else -> this
    }
