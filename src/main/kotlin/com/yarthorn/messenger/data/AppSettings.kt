package com.yarthorn.messenger.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yarthorn.desktop.AppDirs
import java.util.Properties

/**
 * Настройки десктопа. Пакет и имя [language] - как в Android-версии: его читает общий Strings.kt.
 */
object AppSettings {
    private val file = AppDirs.file("settings.properties")
    private val p = Properties().apply { if (file.exists()) file.reader(Charsets.UTF_8).use { load(it) } }

    /** null - как в системе. */
    var dark by mutableStateOf(p.getProperty("dark")?.toBooleanStrictOrNull())
        private set
    var accent by mutableStateOf(p.getProperty("accent")?.toLongOrNull() ?: 0L)
        private set
    /** ru / en / uk / system. */
    var language by mutableStateOf(p.getProperty("language") ?: "system")
        private set
    fun updateLanguage(v: String) { language = v; put("language", v) }

    var notifications by mutableStateOf(p.getProperty("notifications") != "false")
        private set
    /** Показывать в уведомлении имя и текст. */
    var notificationText by mutableStateOf(p.getProperty("notificationText") != "false")
        private set
    var closeToTray by mutableStateOf(p.getProperty("closeToTray") != "false")
        private set

    /** Свои окошки в углу; false - системные уведомления Windows. */
    var ownPopups by mutableStateOf(p.getProperty("ownPopups") != "false")
        private set
    var sounds by mutableStateOf(p.getProperty("sounds") != "false")
        private set
    /** Звук сообщений: имя из Sounds.NAMES, «none» или «file:имя». */
    var sound by mutableStateOf(p.getProperty("sound") ?: "bell")
        private set
    fun updateSound(v: String) { sound = v; put("sound", v) }

    private var chatSoundTick by mutableIntStateOf(0)
    /** Свой звук чата; null - как у всех. */
    fun chatSound(chatId: String): String? { chatSoundTick; return get("chatSound.$chatId") }
    fun updateChatSound(chatId: String, v: String?) { put("chatSound.$chatId", v); chatSoundTick++ }

    /** Скачивать картинки, стикеры и голосовые, как только они видны на экране. */
    var autoLoad by mutableStateOf(p.getProperty("autoLoad") != "false")
        private set

    fun updateOwnPopups(v: Boolean) { ownPopups = v; put("ownPopups", v.toString()) }
    fun updateSounds(v: Boolean) { sounds = v; put("sounds", v.toString()) }
    fun updateAutoLoad(v: Boolean) { autoLoad = v; put("autoLoad", v.toString()) }
    fun updateDark(v: Boolean?) { dark = v; put("dark", v?.toString()) }
    fun updateAccent(v: Long) { accent = v; put("accent", v.toString()) }
    fun updateNotifications(v: Boolean) { notifications = v; put("notifications", v.toString()) }
    fun updateNotificationText(v: Boolean) { notificationText = v; put("notificationText", v.toString()) }
    fun updateCloseToTray(v: Boolean) { closeToTray = v; put("closeToTray", v.toString()) }

    fun get(key: String): String? = synchronized(p) { p.getProperty(key) }

    fun put(key: String, value: String?) = synchronized(p) {
        if (value == null) p.remove(key) else p.setProperty(key, value)
        AppDirs.writeAtomic(file) { out -> out.writer(Charsets.UTF_8).also { p.store(it, null) }.flush() }
    }

    /** Чаты, где человек разрешил писать без шифрования, пока у собеседника нет ключей. */
    private var plainOkTick by androidx.compose.runtime.mutableIntStateOf(0)

    fun plainOk(chatId: String): Boolean {
        @Suppress("UNUSED_VARIABLE") val tick = plainOkTick // подписка на изменения
        return get("plainOk_$chatId") != null
    }

    fun setPlainOk(chatId: String, on: Boolean) {
        if (plainOk(chatId) == on) return
        put("plainOk_$chatId", if (on) "1" else null)
        plainOkTick++
    }

    /** Записи, привязанные к аккаунту: выходим - стираем. */
    fun forgetAccount() {
        synchronized(p) {
            p.keys.map { it.toString() }.filter { k -> listOf("plainOk_", "keys_", "gap_", "roomFix_").any { k.startsWith(it) } }.forEach { p.remove(it) }
            put("archiveFix", null)
        }
        plainOkTick++
    }
}
