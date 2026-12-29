package com.yarthorn.messenger.data

import androidx.compose.runtime.mutableStateMapOf

/**
 * Следит за ключами собеседников: помнит те, что уже видели, и замечает новые. Новый ключ - это другое устройство,
 * переустановка или чужой человек, вставший посередине, поэтому о нём говорим. Общий файл телефона и десктопа.
 *
 * Знакомство: до первой отправки человеку запоминаем его ключи молча, после неё каждый незнакомый - новый.
 */
object KeyWatch {
    private class Known(val met: Boolean, val keys: Set<String>, val fresh: List<String>)

    private var load: (String) -> String? = { null }
    private var save: (String, String) -> Unit = { _, _ -> }
    private val cache = HashMap<String, Known>()

    /** Только чтобы экраны перерисовывались: jid → сколько новых. */
    private val tick = mutableStateMapOf<String, Int>()

    fun init(load: (String) -> String?, save: (String, String) -> Unit) {
        this.load = load
        this.save = save
    }

    private fun of(jid: String): Known = cache.getOrPut(jid) {
        val p = load("keys_$jid")?.split('|') ?: return@getOrPut Known(false, emptySet(), emptyList())
        fun list(i: Int) = p.getOrNull(i)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        Known(p[0] == "1", list(1).toSet(), list(2))
    }

    private fun put(jid: String, k: Known) {
        cache[jid] = k
        save("keys_$jid", (if (k.met) "1" else "0") + "|" + k.keys.joinToString(",") + "|" + k.fresh.joinToString(","))
        tick[jid] = k.fresh.size
    }

    /** Встретили ключ: шифруем для него или расшифровали им подписанное. */
    @Synchronized
    fun seen(jid: String, fingerprint: String) {
        val fp = plain(fingerprint)
        val k = of(jid)
        if (fp.isEmpty() || fp in k.keys) return
        put(jid, Known(k.met, k.keys + fp, if (k.met) k.fresh + fp else k.fresh))
    }

    /** Отправили зашифрованное: все устройства человека на этот момент известны, знакомство закончено. */
    @Synchronized
    fun met(jids: Collection<String>) = jids.forEach { jid ->
        val k = of(jid)
        if (!k.met && k.keys.isNotEmpty()) put(jid, Known(true, k.keys, k.fresh))
    }

    /** Новые ключи, о которых человек ещё не сказал «Понятно». */
    fun fresh(jid: String): List<String> {
        @Suppress("UNUSED_VARIABLE") val t = tick[jid] // подписка на изменения
        return synchronized(this) { of(jid).fresh }
    }

    fun isFresh(jid: String, fingerprint: String): Boolean = plain(fingerprint) in fresh(jid)

    @Synchronized
    fun accept(jid: String) {
        val k = of(jid)
        if (k.fresh.isNotEmpty()) put(jid, Known(k.met, k.keys, emptyList()))
    }

    /** Вышли из аккаунта: сохранённое стирает само приложение. */
    @Synchronized
    fun reset() {
        cache.clear()
        tick.clear()
    }

    private fun plain(fp: String) = fp.lowercase().filter { it.isLetterOrDigit() }
}
