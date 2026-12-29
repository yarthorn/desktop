package com.yarthorn.messenger.data

import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smackx.mam.MamManager
import java.util.Date

/**
 * Чтение истории с сервера (XEP-0313) до самого конца. Общий файл телефона и десктопа.
 *
 * Листаем по id последней записи, а не по времени последнего сообщения: в архиве лежат и отметки «прочитано»,
 * и целая страница из них раньше останавливала догрузку навсегда.
 */
object Archive {
    class Entry(val id: String?, val msg: Message, val ts: Long)

    private const val PAGE = 100

    /** Отдаёт страницы от старых к новым. Обрыв связи - исключение: значит, прочитано не всё. */
    suspend fun read(mam: MamManager, since: Long, onPage: suspend (List<Entry>) -> Unit) {
        val args = MamManager.MamQueryArgs.builder().limitResultsSince(Date(since)).setResultPageSizeTo(PAGE).build()
        val query = mam.queryArchive(args)
        while (true) {
            val page = query.mamResultExtensions
            onPage(page.mapNotNull { r ->
                val msg = r.forwarded.forwardedStanza as? Message ?: return@mapNotNull null
                Entry(r.id, msg, r.forwarded.delayInformation?.stamp?.time ?: System.currentTimeMillis())
            })
            if (page.isEmpty() || query.isComplete) return
            query.pageNext(PAGE)
        }
    }
}
