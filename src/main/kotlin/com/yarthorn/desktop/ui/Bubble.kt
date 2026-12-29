package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.MessageStatus
import com.yarthorn.messenger.data.findReplied
import com.yarthorn.messenger.data.formatDuration
import com.yarthorn.messenger.data.formatSize
import com.yarthorn.messenger.data.senderColorIndex
import com.yarthorn.messenger.ui.chat.codeBlock
import com.yarthorn.messenger.ui.chat.isBigEmoji
import com.yarthorn.messenger.ui.chat.messageText
import com.yarthorn.messenger.ui.chat.richText
import com.yarthorn.messenger.ui.chat.splitCode
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.CallManager
import com.yarthorn.desktop.Images
import com.yarthorn.desktop.Media
import com.yarthorn.desktop.Player
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** До такого размера вложения скачиваются сами. */
private const val AUTO_LIMIT = 15L * 1024 * 1024

private val senderColors = listOf(
    0xFFE0605A, 0xFFD98A2B, 0xFF9A7BE0, 0xFF45A848, 0xFF2BA3A0, 0xFF3D8FD6, 0xFFD05C9C,
).map { Color(it) }

/** Время, галочки и пометки. [plate] - на тёмной подложке, поверх картинки. */
@Composable
private fun Meta(m: Message, color: Color, plate: Boolean, modifier: Modifier) = Row(
    modifier.then(if (plate) Modifier.background(Color(0x9E000000), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 1.dp) else Modifier),
    verticalAlignment = Alignment.CenterVertically,
) {
    val tint = if (plate) Color.White else color
    if (m.silent) Icon(Ico.BELL, 12.dp, tint, Modifier.padding(end = 3.dp), slash = true)
    if (m.pinned) Icon(Ico.PIN, 12.dp, tint, Modifier.padding(end = 3.dp))
    if (m.edited) Text(t("изменено") + " ", color = tint, fontSize = 12.sp)
    if (m.encrypted) Icon(Ico.LOCK, 12.dp, tint, Modifier.padding(end = 3.dp))
    Text(m.time, color = tint, fontSize = 12.sp)
    if (m.outgoing && !m.isCall) {
        Spacer(Modifier.width(3.dp))
        if (m.status == MessageStatus.SENDING) Icon(Ico.CLOCK, 12.dp, tint) else Checks(m.status == MessageStatus.READ, tint)
    }
}

/** Вложение на диске, если уже есть. */
fun localOf(m: Message): File? = m.file?.localPath?.let(::File)?.takeIf { it.exists() }

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun Bubble(ui: Ui, chat: Chat, m: Message, joined: Boolean, tail: Boolean, highlighted: Boolean, nicks: List<String>) {
    val c = Tg.colors
    val file = m.file
    val sticker = file?.isSticker == true
    val circle = file?.isCircle == true
    val big = file == null && !m.isCall && m.replyText == null && isBigEmoji(m.text)
    // стикеры, кружочки и крупные эмодзи - без пузыря
    val bare = sticker || circle || big
    val ink = if (bare) (if (big) c.textPrimary else Color.White) else if (m.outgoing) c.bubbleOutText else c.textPrimary
    // картинка и видео занимают весь пузырь, время лежит прямо на них
    val media = !sticker && !circle && (file?.isImage == true || file?.isVideo == true)
    val voice = file?.isAudio == true
    val meta = if (bare || media) Color.White else if (m.outgoing) c.timeOut else c.sub
    val link = if (m.outgoing) (if (c.isDark) c.timeOut else c.accent) else c.accent
    val selecting = ui.selected.isNotEmpty()
    val chosen = m.id in ui.selected
    val messages = Xmpp.messages(chat.id)

    Row(
        Modifier.fillMaxWidth().background(if (highlighted) c.accent.copy(alpha = 0.28f) else if (chosen) c.accent.copy(alpha = 0.2f) else Color.Transparent)
            .padding(top = if (joined) 3.dp else 10.dp, start = 16.dp, end = 22.dp)
            // не clickable: он забирает фокус клавиатуры, и выделенный мышью текст тут же сбрасывался
            .pointerInput(m.id, selecting) {
                detectTapGestures(
                    // двойной клик рядом с текстом - ответ Desktop
                    onDoubleTap = if (selecting) null else ({ ui.mode = ComposeMode(reply = m) }),
                    onTap = { if (selecting) ui.toggleSelect(m.id) },
                )
            },
        horizontalArrangement = if (m.outgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Icon(Ico.SELECT, 20.dp, if (chosen) c.accent else c.quiet, Modifier.padding(end = 10.dp))
            if (m.outgoing) Spacer(Modifier.weight(1f))
        }
        // в группе рядом с последним сообщением человека его фото, у остальных место под него
        if (chat.isGroup && !m.outgoing && m.sender != null) {
            val jid = Xmpp.nickOwners["${chat.id}/${m.sender}"]
                ?: Xmpp.groupMembers[chat.id]?.firstOrNull { it.jid != null && Xmpp.chat(it.jid)?.contact?.name == m.sender }?.jid ?: m.sender.orEmpty()
            Box(Modifier.align(Alignment.Bottom).width(42.dp)) { if (tail) Avatar(m.sender.orEmpty(), 34.dp, jid, Xmpp.chat(jid)?.contact?.avatar) }
        }
        // углы со стороны автора у сообщений подряд острее: серия читается одним блоком
        val near = 5.dp
        val far = 18.dp
        val shape = if (m.outgoing) RoundedCornerShape(far, if (joined) near else far, if (tail) far else near, far)
        else RoundedCornerShape(if (joined) near else far, far, far, if (tail) far else near)
        val inset = if (media) Modifier.padding(horizontal = 13.dp) else Modifier
        Column(
            Modifier.widthIn(max = 470.dp)
                .then(if (bare) Modifier else Modifier.clip(shape).background(if (m.outgoing) c.bubbleOut else c.bubbleIn))
                .onSecondaryClick { ui.popup = Ui.Popup.OnMessage(m, it, Selected.text()) }
                .then(if (bare || media) Modifier else Modifier.padding(horizontal = 13.dp, vertical = 8.dp)),
            horizontalAlignment = if (bare && m.outgoing) Alignment.End else Alignment.Start,
        ) {
            val sender = m.sender
            if (chat.isGroup && !m.outgoing && sender != null && !joined) {
                Text(
                    sender, color = lerp(senderColors[senderColorIndex(sender)], if (c.isDark) Color.White else Color.Black, 0.28f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = inset.then(if (media) Modifier.padding(top = 7.dp, bottom = 6.dp) else Modifier),
                )
            }
            m.replyText?.let { q ->
                Column(
                    inset.padding(top = if (media) 8.dp else 2.dp, bottom = if (media) 8.dp else 5.dp).then(if (bare) Modifier.background(c.field, RoundedCornerShape(12.dp)).padding(vertical = 5.dp) else Modifier)
                        .drawBehind { drawRoundRect(link, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(1.5.dp.toPx())) }
                        .clickable { findReplied(messages, m)?.let { ui.jumpTo(it.id, from = m.id) } ?: Xmpp.showToast(t("Исходное сообщение не найдено")) }
                        .padding(start = 11.dp, end = 6.dp),
                ) {
                    val who = findReplied(messages, m)?.takeIf { !it.outgoing }?.sender ?: chat.contact.name
                    Text(if (m.replyOutgoing == true) t("Вы") else who, color = if (bare) c.accent else link, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(richText(q, if (bare) c.textPrimary else ink, if (bare) c.textPrimary else ink), color = if (bare) c.textPrimary else ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            when {
                m.isCall -> CallNote(chat, m, ink, meta)
                circle -> Circle(chat, m)
                sticker -> Picture(chat, m, 170.dp) {}
                media -> Box {
                    if (file?.isImage == true) Picture(chat, m, 380.dp) { ui.viewer = m.id } else VideoTile(chat, m) { ui.viewer = m.id }
                    Meta(m, Color.White, true, Modifier.align(Alignment.BottomEnd).padding(9.dp))
                }
                file?.isAudio == true -> Voice(chat, m, ink, meta)
                file != null -> FileRow(chat, m, ink, meta)
                big -> Text(m.text, fontSize = 48.sp, lineHeight = 58.sp)
            }
            // текст и время: время встаёт в конец последней строки, а если не помещается - под ней
            FlowRow(if (file != null || m.isCall || big) Modifier.align(Alignment.End) else Modifier, horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.Bottom) {
                if (file == null && !m.isCall && !big) {
                    // служебные строки в базе по-русски, показываем на языке интерфейса
                    val service = m.text == Xmpp.UNDECRYPTED || m.text == Xmpp.BEFORE_DEVICE
                    Body(if (service) t(m.text) else m.text, if (service) meta else ink, link, nicks, if (m.outgoing) Xmpp.selfName else m.sender ?: chat.contact.name)
                }
                if (!media && !voice) Meta(m, meta, bare, Modifier.padding(start = 10.dp).align(Alignment.Bottom))
            }
            // в группе не у всех нашлись ключи шифрования
            m.missedNote?.let {
                Text(it, inset.padding(top = 4.dp, bottom = if (media) 6.dp else 0.dp), color = if (bare) c.sub else if (media) c.timeOut else meta, fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (m.reactions.isNotEmpty()) FlowRow(inset.padding(top = 7.dp, bottom = if (media) 9.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                m.reactions.forEach { (e, who) ->
                    val mine = "me" in who
                    Row(
                        Modifier.clip(RoundedCornerShape(11.dp)).background(if (mine) c.button else if (bare) Color(0x66000000) else ink.copy(alpha = 0.1f))
                            .clickable { Xmpp.toggleReaction(chat.id, m, e) }.padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(e, fontSize = 13.sp, fontFamily = EmojiFont)
                        Text(" ${who.size}", color = if (mine) Color.White else ink, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** Что сейчас выделено мышью - для пункта «Копировать выделенное». */
@OptIn(ExperimentalFoundationApi::class)
class Selected(private val parts: List<String>) : TextContextMenu {
    /** Compose склеивает абзацы и блоки кода без переноса - возвращаем переносы на стыки. */
    fun restore(copied: String): String {
        val at = parts.joinToString("").indexOf(copied)
        if (at < 0 || parts.size < 2) return copied
        val out = StringBuilder(copied)
        var edge = 0
        var added = 0
        for (p in parts.dropLast(1)) {
            edge += p.length
            if (edge > at && edge < at + copied.length) out.insert(edge - at + added++, '\n')
        }
        return out.toString()
    }

    companion object {
        private var manager: java.lang.ref.WeakReference<TextContextMenu.TextManager>? = null
        private var owner: Selected? = null
        fun text(): String = runCatching { manager?.get()?.selectedText?.text }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { owner?.restore(it) }.orEmpty()
    }

    // своего меню у текста нет: правый клик открывает меню сообщения
    @Composable
    override fun Area(textManager: TextContextMenu.TextManager, state: ContextMenuState, content: @Composable () -> Unit) {
        Box(
            Modifier.pointerInput(textManager) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
                        manager = java.lang.ref.WeakReference(textManager)
                        owner = this@Selected
                    }
                }
            },
        ) { content() }
    }
}

fun copyToClipboard(text: String, note: String) {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    Xmpp.showToast(note)
}

/** Текст сообщения: выделяется мышью; код копируется нажатием, блоки кода - в отдельных рамках. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Body(text: String, ink: Color, link: Color, nicks: List<String>, who: String) {
    val parts = remember(text) { splitCode(text) }
    val selected = remember(parts, who) { Selected(parts.map { (code, s) -> if (code) codeBlock(s).second else messageText(s, who, Color.Black, Color.Black).text }) }
    val clipboard = LocalClipboardManager.current
    val restoring = remember(selected, clipboard) {
        object : ClipboardManager by clipboard {
            override fun setText(annotatedString: AnnotatedString) = clipboard.setText(AnnotatedString(selected.restore(annotatedString.text)))
        }
    }
    CompositionLocalProvider(LocalTextContextMenu provides selected, LocalClipboardManager provides restoring) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                parts.forEachIndexed { i, (code, s) ->
                    if (code) CodeBlock(s, ink, link) else {
                        var revealed by remember(text, i) { mutableStateOf(emptySet<Int>()) }
                        val shown = remember(s, who, ink, link, revealed, nicks) {
                            messageText(s, who, ink, link, nicks, revealed, { copyToClipboard(it, t("Код скопирован")) }) { revealed = revealed + it }
                        }
                        Text(shown, color = ink, fontSize = 15.sp, lineHeight = 20.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(inner: String, ink: Color, link: Color) {
    val (lang, code) = remember(inner) { codeBlock(inner) }
    Column(Modifier.clip(RoundedCornerShape(7.dp)).background(ink.copy(alpha = 0.08f))) {
        DisableSelection {
            Row(Modifier.widthIn(min = 170.dp).padding(start = 10.dp, end = 4.dp, top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(lang.ifEmpty { t("код") }, color = ink.copy(alpha = 0.6f), fontSize = 11.sp, modifier = Modifier.weight(1f, fill = false))
                Row(
                    Modifier.padding(start = 14.dp).clip(RoundedCornerShape(6.dp)).clickable { copyToClipboard(code, t("Код скопирован")) }.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Ico.COPY, 13.dp, link)
                    Text(t("Копировать"), color = link, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
        Text(code, color = ink, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp))
    }
}

@Composable
private fun CallNote(chat: Chat, m: Message, ink: Color, meta: Color) {
    val video = m.text.startsWith("📹")
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { CallManager.start(chat.id, video) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(Tg.colors.button, CircleShape), contentAlignment = Alignment.Center) { Icon(if (video) Ico.VIDEO else Ico.PHONE, 18.dp, Color.White) }
        Column(Modifier.padding(start = 12.dp)) {
            val text = m.preview.removePrefix("📹").removePrefix("📞").trim()
            Text(text.substringBefore(" · "), color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(text.substringAfter(" · ", t("Перезвонить")), color = meta, fontSize = 13.sp)
        }
    }
}

/** Скачивается само, когда сообщение на экране (если не выключено в настройках). */
@Composable
private fun AutoLoad(chat: Chat, m: Message) {
    if (AppSettings.autoLoad && !chat.request && localOf(m) == null) LaunchedEffect(m.id, m.file?.url) { Xmpp.localFile(chat.id, m, AUTO_LIMIT) }
}

@Composable
private fun rememberBitmap(m: Message, side: Int, load: (File, Int) -> ImageBitmap?): ImageBitmap? {
    val f = localOf(m)
    val b by produceState(f?.let { Images.cached(it, side) }, f?.path) {
        if (value == null && f != null) value = withContext(Dispatchers.IO) { load(f, side) }
    }
    return b
}

/** Кружок поверх картинки: ход загрузки, скачать, проиграть. */
@Composable
private fun Badge(m: Message, idle: Ico?, modifier: Modifier = Modifier) {
    val p = Xmpp.progress[m.id]
    if (p == null && idle == null) return
    Box(modifier.size(48.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
        if (p != null) {
            if (p > 0f) CircularProgressIndicator({ p }, Modifier.size(38.dp), Color.White, 3.dp, Color(0x40FFFFFF))
            else CircularProgressIndicator(Modifier.size(38.dp), Color.White, 3.dp)
        } else Icon(idle!!, 24.dp, Color.White)
    }
}

@Composable
private fun Picture(chat: Chat, m: Message, max: Dp, onOpen: () -> Unit) {
    AutoLoad(chat, m)
    val scope = rememberCoroutineScope()
    val b = rememberBitmap(m, 900, Images::load)
    val f = localOf(m)
    val click = Modifier.clickable {
        when {
            f == null -> scope.launch { Xmpp.localFile(chat.id, m) }
            m.status == MessageStatus.SENDING && m.outgoing && Xmpp.progress[m.id] == null -> Xmpp.retry(chat.id, m)
            else -> onOpen()
        }
    }
    Box((if (m.file?.isSticker == true) Modifier.padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp)) else Modifier).then(click), contentAlignment = Alignment.Center) {
        if (b != null) {
            val k = minOf(max.value / b.width, max.value / b.height, 1f).coerceAtLeast(80f / maxOf(b.width, b.height))
            Image(b, m.preview, Modifier.size((b.width * k).dp, (b.height * k).dp), contentScale = ContentScale.Crop)
        } else {
            Column(Modifier.size(220.dp, 150.dp).background(Color(0x33000000)), Arrangement.Bottom) {
                if (f != null) Text(t("Не удалось показать: %s", m.file?.name), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
            }
        }
        Badge(m, if (f == null) Ico.SAVE else null)
    }
}

@Composable
private fun VideoTile(chat: Chat, m: Message, onOpen: () -> Unit) {
    AutoLoad(chat, m)
    val scope = rememberCoroutineScope()
    val b = rememberBitmap(m, 640, Media::poster)
    val w = 320f
    Box(
        Modifier.clickable { scope.launch { if (localOf(m) != null || Xmpp.localFile(chat.id, m) != null) onOpen() } },
        contentAlignment = Alignment.Center,
    ) {
        if (b != null) {
            val k = minOf(w / b.width, 320f / b.height)
            Image(b, t("Видео"), Modifier.size((b.width * k).dp, (b.height * k).dp))
        } else Box(Modifier.size(w.dp, 180.dp).background(Color(0xFF17181A)))
        Badge(m, if (localOf(m) == null) Ico.SAVE else Ico.PLAY)
        val f = m.file
        val note = listOfNotNull(f?.duration?.takeIf { it > 0 }?.let(::formatDuration), f?.size?.takeIf { it > 0 }?.let(::formatSize)).joinToString(" · ")
        if (note.isNotEmpty()) Text(note, color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(7.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 1.dp))
    }
}

/** Видеосообщение: играет прямо в чате. */
@Composable
private fun Circle(chat: Chat, m: Message) {
    AutoLoad(chat, m)
    val scope = rememberCoroutineScope()
    val on = Player.id == m.id
    val b = (if (on) Player.frame else null) ?: rememberBitmap(m, 480, Media::poster)
    Box(
        Modifier.padding(vertical = 3.dp).size(230.dp).clip(CircleShape).background(Color(0xFF17181A))
            .clickable { scope.launch { (localOf(m) ?: Xmpp.localFile(chat.id, m))?.let { Player.toggle(m.id, it) } } },
        contentAlignment = Alignment.Center,
    ) {
        if (b != null) Image(b, t("Видеосообщение"), Modifier.size(230.dp), contentScale = ContentScale.Crop)
        if (on && Player.duration > 0) CircularProgressIndicator({ Player.position.toFloat() / Player.duration }, Modifier.size(226.dp), Color.White, 3.dp, Color.Transparent)
        if (!on || !Player.playing) Badge(m, if (localOf(m) == null) Ico.SAVE else Ico.PLAY)
    }
}

@Composable
private fun Voice(chat: Chat, m: Message, ink: Color, meta: Color) {
    AutoLoad(chat, m)
    val scope = rememberCoroutineScope()
    val c = Tg.colors
    val f = localOf(m)
    val on = Player.id == m.id
    val wave by produceState(emptyList<Float>(), f?.path) { if (f != null) value = withContext(Dispatchers.IO) { Media.waveform(f) } }
    // дослушали - следующее голосовое подряд
    fun play(x: Message, file: File) {
        Player.toggle(x.id, file, voice = true) {
            val list = Xmpp.messages(chat.id)
            val next = list.getOrNull(list.indexOfFirst { it.id == x.id } + 1)
            if (next?.file?.isAudio == true && next.outgoing == x.outgoing) localOf(next)?.let { play(next, it) }
        }
    }
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(c.button)
                .clickable { scope.launch { (f ?: Xmpp.localFile(chat.id, m))?.let { play(m, it) } } },
            contentAlignment = Alignment.Center,
        ) {
            if (Xmpp.progress.containsKey(m.id)) CircularProgressIndicator(Modifier.size(34.dp), Color.White, 2.5.dp)
            else Icon(if (on && Player.playing) Ico.PAUSE else if (f == null) Ico.SAVE else Ico.PLAY, 20.dp, Color.White)
        }
        Column(Modifier.padding(start = 12.dp)) {
            val part = if (on && Player.duration > 0) Player.position.toFloat() / Player.duration else 0f
            Canvas(
                Modifier.size(210.dp, 26.dp).pointerInput(m.id) {
                    detectTapGestures { at -> if (Player.id == m.id) Player.seek((Player.duration * at.x / size.width).toLong()) }
                },
            ) {
                val bars = wave.ifEmpty { List(44) { 0.08f } }
                val step = size.width / bars.size
                bars.forEachIndexed { i, v ->
                    val h = (size.height * v).coerceAtLeast(2.dp.toPx())
                    drawRoundRect(
                        if (i.toFloat() / bars.size < part) (if (m.outgoing && c.isDark) Color.White else c.accent) else if (m.outgoing) ink.copy(alpha = 0.35f) else c.quiet,
                        Offset(i * step, (size.height - h) / 2), Size(step * 0.6f, h), CornerRadius(step * 0.3f),
                    )
                }
            }
            Row(Modifier.width(210.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val length = m.file?.duration ?: 0
                Text(if (on) formatDuration(Player.position) + " / " + formatDuration(Player.duration) else if (length > 0) formatDuration(length) else m.preview, color = meta, fontSize = 13.sp)
                if (on) Text(
                    (if (Player.speed == 1.5f) "1,5" else "${Player.speed.toInt()}") + "×", color = ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(ink.copy(alpha = 0.12f)).clickable { Player.nextSpeed() }.padding(horizontal = 6.dp, vertical = 1.dp),
                )
                Spacer(Modifier.weight(1f))
                Meta(m, meta, false, Modifier)
            }
        }
    }
}

@Composable
private fun FileRow(chat: Chat, m: Message, ink: Color, meta: Color) {
    val f = m.file ?: return
    val failed = m.outgoing && m.status == MessageStatus.SENDING && Xmpp.progress[m.id] == null
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (failed) Xmpp.retry(chat.id, m) else Xmpp.download(chat.id, m) }.padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(Tg.colors.button, CircleShape), contentAlignment = Alignment.Center) {
            val p = Xmpp.progress[m.id]
            if (p != null) CircularProgressIndicator({ p.coerceAtLeast(0.03f) }, Modifier.size(34.dp), Color.White, 2.5.dp, Color(0x40FFFFFF)) else Icon(Ico.FILE, 20.dp, Color.White)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(f.name, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val p = Xmpp.progress[m.id]
            Text(
                listOf(formatSize(f.size), if (p != null) "${(p * 100).toInt()}%" else if (failed) t("ждёт отправки, нажмите для повтора") else t("сохранить в «Загрузки»")).filter { it.isNotEmpty() }.joinToString(" · "),
                color = meta, fontSize = 13.sp,
            )
        }
    }
}
