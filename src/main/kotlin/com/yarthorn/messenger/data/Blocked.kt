package com.yarthorn.messenger.data

import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smackx.blocking.BlockingCommandManager
import org.jxmpp.jid.impl.JidCreate

/**
 * Чёрный список (XEP-0191). Хранится на сервере и общий для всех устройств: сервер сам не пропускает ни сообщений,
 * ни звонков, ни статуса. Копия у нас нужна, чтобы работало без связи и на серверах без этой возможности.
 * Общий файл телефона и десктопа.
 */
object Blocked {
    private const val TAG = "Blocked"
    val list = mutableStateListOf<String>()

    /** Список с сервера за это подключение уже получен (или сервер его не хранит). */
    @Volatile var synced = false
        private set

    /** Изменили без связи: отправим при входе. true - заблокировать, false - снять. */
    private val later = LinkedHashMap<String, Boolean>()
    private var load: (String) -> String? = { null }
    private var save: (String, String) -> Unit = { _, _ -> }

    fun init(load: (String) -> String?, save: (String, String) -> Unit) {
        this.load = load
        this.save = save
        read()
    }

    @Synchronized
    private fun read() {
        list.clear()
        list.addAll(load("blocked").orEmpty().split('\n').filter { it.isNotEmpty() })
        later.clear()
        load("blockedLater").orEmpty().split('\n').filter { it.length > 1 }.forEach { later[it.drop(1)] = it[0] == '+' }
    }

    @Synchronized
    private fun write() {
        save("blocked", list.joinToString("\n"))
        save("blockedLater", later.entries.joinToString("\n") { (if (it.value) "+" else "-") + it.key })
    }

    /** Заблокирован человек или весь его сервер. */
    operator fun contains(jid: String): Boolean = jid in list || jid.substringAfter('@') in list

    @Synchronized
    private fun put(jid: String, on: Boolean) {
        if (on) { if (jid !in list) list.add(jid) } else list.remove(jid)
    }

    /** До входа: список могут менять и другие наши устройства. [onBlocked] - кого только что добавили. */
    fun listen(conn: XMPPTCPConnection, onBlocked: (String) -> Unit) {
        synced = false
        val m = BlockingCommandManager.getInstanceFor(conn)
        m.addJidsBlockedListener { jids -> jids.forEach { j -> put(j.toString(), true); onBlocked(j.toString()) }; write() }
        m.addJidsUnblockedListener { jids -> jids.forEach { put(it.toString(), false) }; write() }
        m.addAllJidsUnblockedListener { synchronized(this) { list.clear() }; write() }
    }

    /** После входа. Сетевой запрос - только из фонового потока. */
    fun sync(conn: XMPPTCPConnection) {
        try {
            val m = BlockingCommandManager.getInstanceFor(conn)
            if (!m.isSupportedByServer) return
            val waiting = synchronized(this) { later.toMap() }
            waiting.forEach { (jid, on) -> tell(m, jid, on) }
            val server = m.blockList.map { it.toString() }
            synchronized(this) {
                waiting.keys.forEach { later.remove(it) }
                list.clear()
                list.addAll(server)
            }
            write()
        } catch (e: Exception) {
            Log.w(TAG, "block list sync failed", e)
        } finally {
            synced = true
        }
    }

    private fun tell(m: BlockingCommandManager, jid: String, on: Boolean) {
        val j = listOf(JidCreate.from(jid))
        if (on) m.blockContacts(j) else m.unblockContacts(j)
    }

    /** Сразу у нас, затем на сервере; нет связи - при следующем входе. Только из фонового потока. */
    fun set(conn: XMPPTCPConnection?, jid: String, on: Boolean) {
        put(jid, on)
        val sent = conn?.isAuthenticated == true && runCatching {
            val m = BlockingCommandManager.getInstanceFor(conn)
            if (m.isSupportedByServer) tell(m, jid, on)
        }.onFailure { Log.w(TAG, "block command failed", it) }.isSuccess
        synchronized(this) { if (sent) later.remove(jid) else later[jid] = on }
        write()
    }

    @Synchronized
    fun reset() {
        list.clear()
        later.clear()
    }
}
