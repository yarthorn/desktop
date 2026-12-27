package com.yarthorn.messenger.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import java.text.BreakIterator

// Оформление текста сообщений. Общий файл телефона и десктопа - без Android-зависимостей.

// ============================================================ ссылки в тексте

internal val LINK_RE = Regex("""(https?://[^\s<>"']+)|(xmpp:[^\s<>"']+)|(\b[\w.+-]+@[\w-]+\.[\w.-]+\b)""")

// ============================================================ крупные эмодзи

private fun isEmojiCodePoint(cp: Int): Boolean =
    cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2300..0x23FF || cp in 0x2B00..0x2BFF ||
        cp in 0x1F1E6..0x1F1FF || cp == 0x200D || cp == 0xFE0F || cp == 0x20E3 || cp in 0xE0020..0xE007F ||
        cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299 || cp == 0x00A9 || cp == 0x00AE ||
        cp == 0x2122 || cp in 0x2190..0x21FF || cp in 0x2934..0x2935 || cp == 0x24C2

/** Сообщение - только 1–3 эмодзи (без текста). */
internal fun isBigEmoji(text: String): Boolean {
    val s = text.trim()
    if (s.isEmpty() || s.length > 40) return false
    var i = 0
    val keycap = s.contains('⃣')
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val ok = isEmojiCodePoint(cp) || (keycap && (cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code)) ||
            Character.isWhitespace(cp)
        if (!ok) return false
        i += Character.charCount(cp)
    }
    val bi = BreakIterator.getCharacterInstance()
    bi.setText(s.filterNot { ch -> ch.isWhitespace() })
    var count = 0
    while (bi.next() != BreakIterator.DONE) count++
    return count in 1..3
}

// ============================================================ оформление текста (XEP-0393 + спойлеры)

private val STYLE_MARKERS = listOf("```", "||", "**", "__", "~~", "`", "*", "_", "~")

private fun isBoundary(ch: Char?): Boolean = ch == null || !(ch.isLetterOrDigit())

/**
 * Текст с оформлением, ссылками и упоминаниями:
 * *жирный*, _курсив_, ~зачёркнутый~, `код`, ```блок кода```, ||спойлер|| (нажатие - показать), @ник.
 * Сами значки оформления скрываем.
 */
internal fun richText(
    text: String,
    textColor: Color,
    linkColor: Color,
    nicks: List<String> = emptyList(),
    revealed: Set<Int> = emptySet(),
    /** Нажали на код - скопировать его; null - код обычным текстом. */
    onCode: ((String) -> Unit)? = null,
    onReveal: (Int) -> Unit = {},
): AnnotatedString = try {
    richTextUnsafe(text, textColor, linkColor, nicks, revealed, onCode, onReveal)
} catch (e: Exception) {
    android.util.Log.e("RichText", "styling failed", e)
    AnnotatedString(text)
}

private fun richTextUnsafe(
    text: String,
    textColor: Color,
    linkColor: Color,
    nicks: List<String>,
    revealed: Set<Int>,
    onCode: ((String) -> Unit)?,
    onReveal: (Int) -> Unit,
): AnnotatedString {
    val linkStyle = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    val sortedNicks = nicks.filter { it.isNotBlank() }.sortedByDescending { it.length }
    var spoilerId = 0
    var codeId = 0
    return buildAnnotatedString {
        fun code(shown: String, copy: String, style: SpanStyle) {
            if (onCode == null) withStyle(style) { append(shown) }
            else withLink(LinkAnnotation.Clickable("code${codeId++}", TextLinkStyles(style)) { onCode(copy) }) { append(shown) }
        }

        /** Обычный кусок: ссылки и @упоминания. */
        fun plain(s: String) {
            var i = 0
            while (i < s.length) {
                // @ник участника группы
                if (s[i] == '@' && sortedNicks.isNotEmpty() && isBoundary(s.getOrNull(i - 1))) {
                    val nick = sortedNicks.firstOrNull { n ->
                        s.regionMatches(i + 1, n, 0, n.length, ignoreCase = true) && isBoundary(s.getOrNull(i + 1 + n.length))
                    }
                    if (nick != null) {
                        withStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium)) { append(s.substring(i, i + 1 + nick.length)) }
                        i += 1 + nick.length
                        continue
                    }
                }
                val m = LINK_RE.find(s, i)
                if (m == null || m.range.first > i) {
                    // до следующей ссылки или «@»
                    val nextLink = m?.range?.first ?: s.length
                    val nextAt = if (sortedNicks.isEmpty()) s.length else s.indexOf('@', i + 1).let { if (it < 0) s.length else it }
                    val end = minOf(nextLink, nextAt).coerceAtLeast(i + 1)
                    append(s.substring(i, end))
                    i = end
                    continue
                }
                var v = m.value
                while (v.isNotEmpty() && v.last() in ".,!?;:)»\"'") v = v.dropLast(1)
                if (v.isEmpty()) {
                    append(s[i]); i++; continue
                }
                val target = when {
                    m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty() -> v
                    else -> "mailto:$v"
                }
                withLink(LinkAnnotation.Url(target, linkStyle)) { append(v) }
                i += v.length
            }
        }

        fun parse(s: String) {
            var i = 0
            val buf = StringBuilder()
            fun flush() {
                if (buf.isNotEmpty()) { plain(buf.toString()); buf.setLength(0) }
            }
            while (i < s.length) {
                var matched = false
                for (mk in STYLE_MARKERS) {
                    if (!s.startsWith(mk, i)) continue
                    // открывающий значок: перед ним начало/пробел/знак, после - не пробел
                    if (!isBoundary(s.getOrNull(i - 1)) && mk != "```") continue
                    val after = s.getOrNull(i + mk.length) ?: continue
                    if (after.isWhitespace() && mk != "```") continue
                    // закрывающий: перед ним не пробел, после - конец/пробел/знак; в пределах строки (кроме ```)
                    var j = i + mk.length + 1
                    var close = -1
                    while (j <= s.length - mk.length) {
                        if (mk != "```" && s[j - 1] == '\n') break
                        if (s.startsWith(mk, j) && (mk == "```" || !s[j - 1].isWhitespace()) &&
                            (mk == "```" || isBoundary(s.getOrNull(j + mk.length)))
                        ) {
                            close = j
                            break
                        }
                        j++
                    }
                    if (close < 0) continue
                    val inner = s.substring(i + mk.length, close)
                    flush()
                    when (mk) {
                        "```" -> code(inner.trim('\n'), codeBlock(inner).second, SpanStyle(fontFamily = FontFamily.Monospace, background = textColor.copy(alpha = 0.08f)))
                        "`" -> code(inner, inner, SpanStyle(fontFamily = FontFamily.Monospace, color = linkColor, background = textColor.copy(alpha = 0.06f)))
                        "*", "**" -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { parse(inner) }
                        "_", "__" -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { parse(inner) }
                        "~", "~~" -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { parse(inner) }
                        "||" -> {
                            val id = spoilerId++
                            if (id in revealed) {
                                withStyle(SpanStyle(background = textColor.copy(alpha = 0.08f))) { parse(inner) }
                            } else {
                                // скрытый текст: сплошная плашка, нажатие - показать
                                withLink(
                                    LinkAnnotation.Clickable("spoiler$id", TextLinkStyles(SpanStyle(color = Color.Transparent, background = textColor.copy(alpha = 0.35f)))) {
                                        onReveal(id)
                                    },
                                ) { append(inner) }
                            }
                        }
                    }
                    i = close + mk.length
                    matched = true
                    break
                }
                if (!matched) {
                    buf.append(s[i]); i++
                }
            }
            flush()
        }
        parse(text)
    }
}

private val CODE_LANG = Regex("[A-Za-z0-9+#._-]{1,16}")

/** Внутренность ```…``` → язык из первой строки (или пусто) и сам код. */
fun codeBlock(inner: String): Pair<String, String> {
    val nl = inner.indexOf('\n')
    val first = if (nl > 0) inner.substring(0, nl).trim() else ""
    return if (CODE_LANG.matches(first) && inner.substring(nl).isNotBlank()) first to inner.substring(nl).trim('\n') else "" to inner.trim('\n')
}

/** Сообщение по частям: false - обычный текст, true - внутренность блока ```кода```. */
fun splitCode(text: String): List<Pair<Boolean, String>> {
    val out = ArrayList<Pair<Boolean, String>>()
    var i = 0
    while (true) {
        val a = text.indexOf("```", i)
        val b = if (a < 0) -1 else text.indexOf("```", a + 3)
        if (b < 0 || text.substring(a + 3, b).isBlank()) break
        text.substring(i, a).trim('\n').takeIf { it.isNotBlank() }?.let { out += false to it }
        out += true to text.substring(a + 3, b)
        i = b + 3
    }
    text.substring(i).let { if (i == 0) it else it.trim('\n') }.takeIf { it.isNotBlank() || out.isEmpty() }?.let { out += false to it }
    return out
}

private const val ME = "/me "

/** «/me ушёл» (XEP-0245): сообщение о действии, показываем «* Имя ушёл». */
fun isMeCommand(text: String): Boolean = text.startsWith(ME) && text.length > ME.length

/** То же одной строкой - для списка чатов и уведомлений. */
fun meText(text: String, who: String): String = "* $who ${text.removePrefix(ME)}"

/** Сообщение в пузыре; [who] - кто написал, для «/me». Имя не оформляем: в нике могут быть * и _. */
internal fun messageText(
    text: String,
    who: String,
    textColor: Color,
    linkColor: Color,
    nicks: List<String> = emptyList(),
    revealed: Set<Int> = emptySet(),
    onCode: ((String) -> Unit)? = null,
    onReveal: (Int) -> Unit = {},
): AnnotatedString {
    if (!isMeCommand(text)) return richText(text, textColor, linkColor, nicks, revealed, onCode, onReveal)
    val rest = richText(text.removePrefix(ME), textColor, linkColor, nicks, revealed, onCode, onReveal)
    return buildAnnotatedString {
        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            append("* ")
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(who) }
            append(" ")
            append(rest)
        }
    }
}

/** Текст без значков оформления - для списка чатов и уведомлений. */
fun stripStyling(text: String): String = richText(text, Color.Black, Color.Black).text
