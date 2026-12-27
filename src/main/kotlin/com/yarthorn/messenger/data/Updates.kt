package com.yarthorn.messenger.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yarthorn.messenger.ui.i18n.t
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Проверка обновлений по последнему выпуску на GitHub. Общий файл телефона и десктопа.
 * Сами ничего не скачиваем и не ставим: показываем, что вышла новая версия, и открываем её страницу.
 * GitHub при проверке видит только IP, поэтому её можно выключить.
 */
object Updates {
    private const val DAY = 24 * 60 * 60_000L

    private var current = ""
    private var page = ""
    private var read: (String) -> String? = { null }
    private var write: (String, String?) -> Unit = { _, _ -> }
    private var onMain: (() -> Unit) -> Unit = { it() }

    /** Проверять раз в день. */
    var auto by mutableStateOf(true)
        private set

    /** Новая версия, если вышла: «1.1.0». */
    var found by mutableStateOf<String?>(null)
        private set

    /** Полоску про эту версию закрыли крестиком. */
    private var hidden by mutableStateOf<String?>(null)
    val banner: String? get() = found?.takeIf { it != hidden }

    var checking by mutableStateOf(false)
        private set

    /** Итог проверки по кнопке. */
    var note by mutableStateOf<String?>(null)
        private set

    val url: String get() = "$page/latest"

    /** [repo] - «yarthorn/android»; [read] и [write] - настройки программы. */
    fun init(version: String, repo: String, read: (String) -> String?, write: (String, String?) -> Unit, onMain: (() -> Unit) -> Unit) {
        current = version
        page = System.getProperty("yarthorn.releases") ?: "https://github.com/$repo/releases"
        this.read = read
        this.write = write
        this.onMain = onMain
        auto = read("updates") != "off"
        hidden = read("updateHidden")
        found = read("updateFound")?.takeIf { newer(it, current) }
    }

    fun updateAuto(on: Boolean) {
        auto = on
        write("updates", if (on) null else "off")
    }

    fun hide() {
        hidden = found
        write("updateHidden", found)
    }

    /** Звать когда угодно: на самом деле проверит не чаще раза в день. */
    fun checkDaily() {
        if (!auto || current.isEmpty()) return
        val passed = System.currentTimeMillis() - (read("updateChecked")?.toLongOrNull() ?: 0L)
        if (passed in 0 until DAY) return
        check(byHand = false)
    }

    fun check(byHand: Boolean = true) {
        if (checking) return
        checking = true
        if (byHand) note = null
        thread(isDaemon = true, name = "updates") {
            val last = runCatching { latest() }
            onMain {
                checking = false
                last.onSuccess { v ->
                    write("updateChecked", System.currentTimeMillis().toString())
                    found = v.takeIf { newer(it, current) }
                    write("updateFound", found)
                    if (byHand && found == null) note = t("У вас последняя версия")
                }.onFailure { if (byHand) note = t("Не удалось проверить. Попробуйте позже.") }
            }
        }
    }

    /** /releases/latest отвечает переадресацией на /releases/tag/v1.1.0 - самой страницы не загружаем. */
    private fun latest(): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "HEAD"
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "Yarthorn")
            val to = c.getHeaderField("Location") ?: error("HTTP ${c.responseCode}")
            return Regex("""/releases/tag/v?(\d+(?:\.\d+){1,3})$""").find(to)?.groupValues?.get(1) ?: error("unexpected address")
        } finally {
            c.disconnect()
        }
    }

    /** 1.10.0 новее 1.9.2, 1.1 и 1.1.0 - одно и то же, а 1.1.0 новее пробной 1.1.0-beta.1. */
    internal fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val (x, y) = parts(a) to parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return '-' in b && '-' !in a
    }
}
