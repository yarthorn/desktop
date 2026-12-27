package com.yarthorn.messenger.ui.i18n

import com.yarthorn.messenger.data.AppSettings
import java.util.Locale

/**
 * Перевод интерфейса. Ключ - русский текст (как он написан в коде), значение - перевод.
 * Если перевода нет - показываем русский. Язык меняется сразу, без перезапуска.
 */
object I18n {
    val LANGUAGES = listOf(
        "system" to "Как в системе",
        "en" to "English",
        "uk" to "Українська",
        "ru" to "Русский",
    )

    /** Текущий язык: ru / en / uk. Пока человек не выбрал сам, берём язык системы, а если его у нас нет, английский. */
    val current: String
        get() = when (val l = AppSettings.language) {
            "", "system" -> when (Locale.getDefault(Locale.Category.DISPLAY).language) {
                "uk" -> "uk"
                "ru", "be", "kk" -> "ru"
                else -> "en"
            }
            else -> l
        }

    fun label(code: String): String = LANGUAGES.firstOrNull { it.first == code }?.second ?: "Русский"
}

/** Перевести строку интерфейса. */
fun t(ru: String): String = when (I18n.current) {
    "en" -> EN[ru] ?: ru
    "uk" -> UK[ru] ?: ru
    else -> ru
}

/** Перевод с подстановкой: t("Участников: %s", n). */
fun t(ru: String, vararg args: Any?): String = t(ru).let { s ->
    var out = s
    args.forEach { a -> out = out.replaceFirst("%s", a.toString()) }
    out
}

/**
 * Перевести строку, собранную в коде с числами или хвостом (ошибки, прогресс, записи о звонках):
 * «Восстановлено сообщений: 120» → ключ «Восстановлено сообщений: %s»; «Не удалось …: причина» → переводим начало.
 */
fun tDyn(s: String): String {
    if (I18n.current == "ru") return s
    val dict = if (I18n.current == "uk") UK else EN
    dict[s]?.let { return it }
    if (s.contains('\n')) return s.split('\n').joinToString("\n") { tDyn(it) }
    val nums = Regex("""\d+(?::\d+)*""").findAll(s).map { it.value }.toList()
    if (nums.isNotEmpty()) {
        val key = s.replace(Regex("""\d+(?::\d+)*"""), "%s")
        if (dict.containsKey(key)) return t(key, *nums.toTypedArray())
    }
    val sep = s.indexOf(": ")
    if (sep > 0) {
        val head = s.substring(0, sep)
        if (dict.containsKey(head)) return dict[head] + s.substring(sep)
    }
    val dot = s.indexOf(" · ")
    if (dot > 0) return tDyn(s.substring(0, dot)) + " · " + tDyn(s.substring(dot + 3))
    // «📞 Входящий звонок» - значок оставляем, переводим текст
    val sp = s.indexOf(' ')
    if (sp in 1..8 && s.substring(0, sp).none { it.isLetterOrDigit() }) return s.substring(0, sp + 1) + tDyn(s.substring(sp + 1))
    return s
}
