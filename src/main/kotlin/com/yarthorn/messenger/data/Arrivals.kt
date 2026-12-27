package com.yarthorn.messenger.data

import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smack.packet.Stanza
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.delay.packet.DelayInformation

/**
 * Время прихода сообщений - в том порядке, в каком их прислал сервер.
 * Smack раздаёт входящие в параллельные потоки (а OMEMO ещё и расшифровывает их одновременно), поэтому
 * сообщения, написанные подряд, иначе вставали бы в чат вперемешку. Общий файл телефона и десктопа.
 *
 * [note] вызываем из фильтра слушателя: фильтры Smack проверяет в потоке чтения, строго по очереди.
 */
class Arrivals {
    private val times = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > 1000
    }
    private var lastLive = 0L
    private var lastDelayed = 0L

    fun note(stanza: Stanza) {
        val outer = stanza as? Message ?: return
        val m = runCatching { CarbonExtension.from(outer)?.forwarded?.forwardedStanza as? Message }.getOrNull() ?: outer
        val id = m.stanzaId ?: return
        val sent = (DelayInformation.from(m) ?: DelayInformation.from(outer))?.stamp?.time
        synchronized(times) {
            times[id] = if (sent != null) {
                // время отложенных - с точностью до секунды: внутри секунды порядок держим сами
                (if (sent <= lastDelayed && lastDelayed - sent < 1000) lastDelayed + 1 else sent).also { lastDelayed = it }
            } else {
                maxOf(System.currentTimeMillis(), lastLive + 1).also { lastLive = it }
            }
        }
    }

    fun of(m: Message): Long =
        m.stanzaId?.let { synchronized(times) { times[it] } } ?: DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
}
