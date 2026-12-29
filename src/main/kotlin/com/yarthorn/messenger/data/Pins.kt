package com.yarthorn.messenger.data

import com.yarthorn.messenger.ui.i18n.t

/**
 * Закрепление для всех: ответ на сообщение с текстом «!pin», снять - таким же ответом «!unpin».
 * Отдельного стандарта для этого нет, а такой ответ поймёт человек с любым клиентом. Команда шифруется, как обычное сообщение.
 * Общий файл телефона и десктопа.
 */
const val PIN = "!pin"
const val UNPIN = "!unpin"

/** Сообщение без звука у получателя. Своя пометка: стандарта нет, другие клиенты её не замечают. */
const val SILENT_NS = "https://yarthorn.github.io/ns/silent"

fun isPinCommand(text: String): Boolean = text.trim().lowercase().let { it == PIN || it == UNPIN }

/** Команда от того, кому закреплять нельзя, остаётся обычным текстом: невидимый знак в конце отличает её от настоящей. */
fun notAllowedPin(text: String): String = text + "\u200B"

/** Служебная строка «закреплено», а не сообщение. */
val Message.isPinNote: Boolean get() = replyId != null && file == null && !isCall && (text == PIN || text == UNPIN)

/** «Вы закрепили «Едем в субботу»», «Марина: откреплено «…»». [who] - кто, если не мы. */
fun pinNoteText(m: Message, who: String): String {
    val what = m.replyText.orEmpty().lineSequence().firstOrNull().orEmpty().let { if (it.length > 40) it.take(40).trimEnd() + "…" else it }
    return if (m.text == PIN) { if (m.outgoing) t("Вы закрепили «%s»", what) else t("%s: закреплено «%s»", who, what) }
    else if (m.outgoing) t("Вы открепили «%s»", what) else t("%s: откреплено «%s»", who, what)
}

/** Кому можно закреплять в группе. */
fun canPin(affiliation: String?): Boolean = affiliation == "owner" || affiliation == "admin"
