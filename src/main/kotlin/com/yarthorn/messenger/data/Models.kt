package com.yarthorn.messenger.data

import com.yarthorn.messenger.ui.i18n.t
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Участник группы. */
data class GroupMember(
    val nick: String,
    /** Настоящий JID (если группа его не скрывает). */
    val jid: String?,
    val online: Boolean,
    /** owner / admin / member / none */
    val affiliation: String,
)

/** Цвет имени автора в группе, по нику. */
fun senderColorIndex(name: String): Int = (name.hashCode() and 0x7fffffff) % 7

data class Contact(
    val jid: String,
    val name: String,
    val online: Boolean = false,
    val lastSeen: String = t("не в сети"),
    /** Путь к файлу аватарки (null - показываем буквы). */
    val avatar: String? = null,
)

data class Chat(
    val id: String,
    val contact: Contact,
    val lastMessage: String,
    val unread: Int = 0,
    val muted: Boolean = false,
    val pinned: Boolean = false,
    val lastOutgoing: Boolean = false,
    val lastRead: Boolean = false,
    /** Время последнего сообщения (мс) - для сортировки и подписи времени. */
    val sortKey: Long = 0,
    /** Шифровать OMEMO, если собеседник поддерживает. */
    val omemo: Boolean = true,
    /** В архиве (не показывается в основном списке). */
    val archived: Boolean = false,
    /** Недописанное сообщение. */
    val draft: String = "",
    /** Групповой чат. */
    val isGroup: Boolean = false,
    /** Написал незнакомый или позвали в группу: ждёт решения, в общем списке не показываем. */
    val request: Boolean = false,
    /** Есть в списке контактов на сервере. */
    val isContact: Boolean = true,
) {
    val time: String get() = formatChatTime(sortKey)
}

/**
 * 🕓 отправляется → ✓ (ушло на сервер / доставлено) → ✓✓ прочитано.
 * DELIVERED - отчёт о доставке (XEP-0184), READ - отметка «просмотрено» (XEP-0333).
 */
enum class MessageStatus { SENDING, SENT, DELIVERED, READ }

data class Message(
    val id: Long,
    val text: String,
    val timestamp: Long,
    val outgoing: Boolean,
    val status: MessageStatus = MessageStatus.READ,
    /** id XMPP-станзы: по нему ловим отчёты о доставке и убираем дубли. */
    val stanzaId: String? = null,
    /** Ответ на сообщение: его текст и чьё оно (true - наше). */
    val replyText: String? = null,
    val replyOutgoing: Boolean? = null,
    /** Сообщение было изменено (XEP-0308). */
    val edited: Boolean = false,
    /** Закреплено в чате (только у нас - плашка сверху). */
    val pinned: Boolean = false,
    /** Картинка или файл. */
    val file: Attachment? = null,
    /** Зашифровано OMEMO (показываем 🔒). */
    val encrypted: Boolean = false,
    /** Запись о звонке: «📞 Исходящий звонок · 1:23». */
    val isCall: Boolean = false,
    /** Реакции: эмодзи → кто поставил ("me" / "peer"). */
    val reactions: Map<String, Set<String>> = emptyMap(),
    /** Автор в группе (ник); null - личный чат. */
    val sender: String? = null,
    /** id станзы, на которую отвечаем: нажатие на цитату переходит к ней. null - ответ старый или без ссылки. */
    val replyId: String? = null,
    /** Кто в группе не прочитает: ников, чьих ключей не нашлось, по одному в строке. null - прочитают все. */
    val missed: String? = null,
    /** Когда собеседник прочитал наше сообщение; null - ещё нет или время неизвестно. */
    val readAt: Long? = null,
    /** Отправлено без звука. */
    val silent: Boolean = false,
) {
    /** Строка для меню своего сообщения: когда прочитано или что с ним сейчас. */
    val statusNote: String?
        get() = if (!outgoing || isCall) null else when (status) {
            MessageStatus.SENDING -> t("Ещё не отправлено")
            MessageStatus.SENT -> t("Отправлено")
            MessageStatus.DELIVERED -> t("Доставлено, отметки о прочтении нет")
            MessageStatus.READ -> readAt?.let(::formatReadAt) ?: t("Прочитано собеседником")
        }

    /** «Не прочитают: Катя, Олег и ещё 3». */
    val missedNote: String?
        get() = missed?.split('\n')?.let { all ->
            val names = all.take(3).joinToString(", ")
            if (all.size > 3) t("Не прочитают: %s и ещё %s", names, all.size - 3) else t("Не прочитают: %s", names)
        }

    val time: String get() = formatMessageTime(timestamp)

    /** Короткий текст для списка чатов, цитат и закреплённых. */
    val preview: String
        get() = when {
            file == null -> if (isCall) com.yarthorn.messenger.ui.i18n.tDyn(text) else text
            file.isImage -> t("📷 Фото")
            file.isCircle -> t("📹 Видеосообщение")
            file.isAudio -> t("🎤 Голосовое сообщение")
            file.isVideo -> t("🎬 Видео")
            else -> "📎 " + file.name
        }
}

/** Исходное сообщение для ответа [m]: по ссылке, а у старых ответов - по тексту цитаты среди более ранних. */
fun findReplied(list: List<Message>, m: Message): Message? {
    m.replyId?.let { id -> list.firstOrNull { it.stanzaId == id }?.let { return it } }
    fun lines(s: String) = s.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val full = lines(m.replyText ?: return null)
    if (full.isEmpty()) return null
    // Gajim и другие добавляют первой строкой «Имя написал:» - пробуем и без неё
    for (quote in listOf(full, full.drop(1).takeIf { full[0].endsWith(":") }.orEmpty())) {
        val q = quote.joinToString("\n").removeSuffix("…").trimEnd()
        if (q.isEmpty()) continue
        // цитата бывает короче исходного: в ней только первые строки или обрезанный текст
        fun same(x: Message): Boolean {
            if (x.id == m.id || x.timestamp > m.timestamp) return false
            val t = lines(x.preview).joinToString("\n")
            return t == q || t.startsWith(q + "\n") || (q.length > 12 && t.startsWith(q))
        }
        (list.lastOrNull { same(it) && it.outgoing == (m.replyOutgoing ?: it.outgoing) } ?: list.lastOrNull(::same))?.let { return it }
    }
    return null
}

/** Вложение (XEP-0363 HTTP Upload + XEP-0066 ссылка). */
data class Attachment(
    /** Ссылка на сервере; null - ещё загружается. */
    val url: String?,
    val name: String,
    /** Размер в байтах; 0 - неизвестен (у входящих). */
    val size: Long,
    val mime: String,
    /** Локальная копия (у отправленных нами). */
    val localPath: String? = null,
    /** Длительность голосового/кружочка, мс; 0 - неизвестна. */
    val duration: Long = 0,
) {
    val isImage: Boolean get() = mime.startsWith("image/")
    val isVideo: Boolean get() = mime.startsWith("video/")
    val isAudio: Boolean get() = mime.startsWith("audio/")
    /** Кружочек: наше видео с именем circle_… (в XMPP нет отдельного типа «видеосообщение»). */
    val isCircle: Boolean get() = isVideo && name.startsWith("circle_")
    /** Стикер: картинка, отправленная из «Моих стикеров». */
    val isSticker: Boolean get() = isImage && name.startsWith("sticker_")

    /** Зашифрованный файл (aesgcm://) - показать можно только после скачивания и расшифровки. */
    val isEncryptedUrl: Boolean get() = url?.startsWith("aesgcm") == true

    /** Что отдавать плееру: локальный файл или ссылку. */
    val playSource: String?
        get() = localPath?.takeIf { java.io.File(it).exists() }?.let { "file://$it" }
            ?: url?.takeIf { !isEncryptedUrl }
}

/** Реакции ↔ строка для базы: «👍=me,peer|❤️=peer». */
fun encodeReactions(r: Map<String, Set<String>>): String? =
    r.filterValues { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
        ?.entries?.joinToString("|") { (e, who) -> e + "=" + who.joinToString(",") }

fun decodeReactions(s: String?): Map<String, Set<String>> =
    s?.split("|")?.mapNotNull { part ->
        val emoji = part.substringBefore("=")
        if (emoji.isEmpty()) null else emoji to part.substringAfter("=", "").split(",").filter { it.isNotEmpty() }.toSet()
    }?.toMap() ?: emptyMap()

/** «0:07», «1:23». */
fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/** «1,4 МБ», «820 КБ». */
fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> t("%s Б", bytes)
    bytes < 1024 * 1024 -> t("%s КБ", bytes / 1024)
    else -> String.format(Locale.forLanguageTag("ru"), t("%.1f МБ"), bytes / 1024.0 / 1024.0)
}

/** Результат поиска по сообщениям. */
data class SearchHit(val chatId: String, val chatName: String, val message: Message)

// ------------------------------------------------------------- форматирование

/** Язык дат - как язык интерфейса. */
private val ru: Locale get() = Locale.forLanguageTag(com.yarthorn.messenger.ui.i18n.I18n.current)
private val hhmm = DateTimeFormatter.ofPattern("HH:mm")
private val shortDate = DateTimeFormatter.ofPattern("dd.MM.yy")
private val dayMonth get() = DateTimeFormatter.ofPattern("d MMMM", ru)
private val dayMonthYear get() = DateTimeFormatter.ofPattern("d MMMM yyyy", ru)
private val weekDay get() = DateTimeFormatter.ofPattern("EE", ru)

private fun date(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate()

fun formatMessageTime(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(hhmm)

/** Для списка чатов: сегодня - время, на этой неделе - день недели, иначе дата. */
fun formatChatTime(ts: Long): String {
    if (ts <= 0) return ""
    val d = date(ts)
    val days = ChronoUnit.DAYS.between(d, LocalDate.now())
    return when {
        days == 0L -> formatMessageTime(ts)
        days in 1..6 -> d.format(weekDay).replaceFirstChar { it.titlecase(ru) }
        else -> d.format(shortDate)
    }
}

/** Подпись-разделитель в чате: «Сегодня», «Вчера», «5 ноября». */
fun formatDay(ts: Long): String {
    val d = date(ts)
    val today = LocalDate.now()
    return when {
        d == today -> t("Сегодня")
        d == today.minusDays(1) -> t("Вчера")
        d.year == today.year -> d.format(dayMonth)
        else -> d.format(dayMonthYear)
    }
}

/** «Прочитано сегодня в 21:07», «Прочитано вчера в 9:15», «Прочитано 5 ноября в 12:00». */
fun formatReadAt(ts: Long): String {
    val d = date(ts)
    val today = LocalDate.now()
    val time = formatMessageTime(ts)
    return when {
        d == today -> t("Прочитано сегодня в %s", time)
        d == today.minusDays(1) -> t("Прочитано вчера в %s", time)
        else -> t("Прочитано %s в %s", d.format(if (d.year == today.year) dayMonth else dayMonthYear), time)
    }
}

fun sameDay(a: Long, b: Long): Boolean = date(a) == date(b)

/** «был(а) только что», «был(а) в 22:23», «был(а) вчера в 21:10», «был(а) 5 ноября». */
fun formatLastSeen(ts: Long): String {
    val ago = System.currentTimeMillis() - ts
    val d = date(ts)
    val today = LocalDate.now()
    return when {
        ago < 60_000 -> t("был(а) только что")
        ago < 60 * 60_000 -> t("был(а) %s мин. назад", ago / 60_000)
        d == today -> t("был(а) в %s", formatMessageTime(ts))
        d == today.minusDays(1) -> t("был(а) вчера в %s", formatMessageTime(ts))
        d.year == today.year -> t("был(а) %s", d.format(dayMonth))
        else -> t("был(а) %s", d.format(dayMonthYear))
    }
}
