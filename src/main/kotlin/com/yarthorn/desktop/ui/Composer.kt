package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.yarthorn.messenger.ui.theme.AppFont
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.KeyWatch
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.data.formatDuration
import com.yarthorn.messenger.data.formatSize
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.AppDirs
import com.yarthorn.desktop.Images
import com.yarthorn.desktop.Recorder
import com.yarthorn.desktop.Stickers
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import javax.imageio.ImageIO

/** Окно выбора файлов системы. */
fun chooseFiles(title: String, many: Boolean = false): List<File> {
    val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD)
    d.isMultipleMode = many
    d.isVisible = true
    return d.files.toList()
}

/** Файлы или картинка из буфера обмена; пусто - там обычный текст. */
private fun pasted(): List<File> = runCatching {
    val data = Toolkit.getDefaultToolkit().systemClipboard.getContents(null) ?: return emptyList()
    if (data.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return (data.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
    if (data.isDataFlavorSupported(DataFlavor.stringFlavor) || !data.isDataFlavorSupported(DataFlavor.imageFlavor)) return emptyList()
    val img = data.getTransferData(DataFlavor.imageFlavor) as java.awt.Image
    val copy = BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB)
    copy.createGraphics().apply { drawImage(img, 0, 0, null); dispose() }
    val f = File(AppDirs.file("tmp").apply { mkdirs() }, "photo_" + SimpleDateFormat("yyyyMMdd_HHmmss").format(Date()) + ".png")
    ImageIO.write(copy, "png", f)
    listOf(f)
}.getOrDefault(emptyList())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Composer(ui: Ui, chat: Chat, lastOwn: () -> Message?) {
    val c = Tg.colors
    val mode = ui.mode
    var text by remember { mutableStateOf(TextFieldValue(chat.draft, TextRange(chat.draft.length))) }
    var panel by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val current by rememberUpdatedState(text)
    val editing by rememberUpdatedState(mode.edit != null)

    LaunchedEffect(mode) {
        mode.edit?.let { text = TextFieldValue(it.text, TextRange(it.text.length)) }
        if (!ui.chatSearch) runCatching { focus.requestFocus() }
    }
    DisposableEffect(Unit) {
        ui.focusInput = { runCatching { focus.requestFocus() } }
        onDispose {
            // черновик: при уходе из чата; правку чужого места черновиком не считаем
            if (!editing) Xmpp.saveDraft(chat.id, current.text)
            Xmpp.notifyPaused(chat.id)
            if (Recorder.active) Recorder.cancel()
            ui.focusInput = {}
        }
    }
    LaunchedEffect(text.text) {
        if (text.text.isBlank() || mode.edit != null) { Xmpp.notifyPaused(chat.id); return@LaunchedEffect }
        if (text.text != chat.draft) Xmpp.notifyTyping(chat.id)
        delay(5_000)
        Xmpp.notifyPaused(chat.id)
    }

    fun insert(s: String, from: Int = text.selection.min, to: Int = text.selection.max) {
        text = TextFieldValue(text.text.replaceRange(from, to, s), TextRange(from + s.length))
    }
    /** Оформление выделенного: Ctrl+B и другие. Повторное нажатие снимает. */
    fun wrap(mark: String) {
        val (a, b) = text.selection.min to text.selection.max
        if (a == b) return
        val s = text.text.substring(a, b)
        val on = s.length > 2 * mark.length && s.startsWith(mark) && s.endsWith(mark)
        val out = if (on) s.removeSurrounding(mark) else mark + s + mark
        text = TextFieldValue(text.text.replaceRange(a, b, out), TextRange(a, a + out.length))
    }
    fun submit(silent: Boolean = false) {
        val t = text.text.trim()
        if (t.isEmpty()) return
        val now = ui.mode
        if (now.edit != null) Xmpp.editMessage(chat.id, now.edit, t) else Xmpp.send(chat.id, t, now.reply, silent)
        text = TextFieldValue("")
        Xmpp.saveDraft(chat.id, "")
        panel = false
        ui.mode = ComposeMode()
    }

    // «@ник»: подсказываем участников, пока набирают имя
    val typed = if (chat.isGroup) Regex("(?:^|\\s)@([\\p{L}\\p{N}_.-]*)$").find(text.text.take(text.selection.min)) else null
    val hints = typed?.let { m -> Xmpp.groupMembers[chat.id].orEmpty().map { it.nick }.filter { it != Xmpp.myNick(chat.id) && it.startsWith(m.groupValues[1], true) }.take(6) }.orEmpty()
    fun mention(nick: String) = insert("@$nick ", text.selection.min - typed!!.groupValues[1].length - 1, text.selection.min)

    fun onKey(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
        return when {
            enter && e.isShiftPressed -> { insert("\n"); true }
            (enter || e.key == Key.Tab) && hints.isNotEmpty() -> { mention(hints.first()); true }
            enter && e.isCtrlPressed -> { submit(silent = true); true }
            enter -> { submit(); true }
            e.isCtrlPressed && e.isShiftPressed && e.key == Key.X -> { wrap("~"); true }
            e.isCtrlPressed && e.isShiftPressed && e.key == Key.M -> { wrap("`"); true }
            e.isCtrlPressed && e.isShiftPressed && e.key == Key.P -> { wrap("||"); true }
            e.isCtrlPressed && e.key == Key.B -> { wrap("*"); true }
            e.isCtrlPressed && e.key == Key.I -> { wrap("_"); true }
            e.isCtrlPressed && e.key == Key.V -> pasted().let { f -> if (f.isNotEmpty()) ui.attach = f; f.isNotEmpty() }
            e.key == Key.DirectionUp && text.text.isEmpty() && !e.isAltPressed -> { lastOwn()?.let { ui.mode = ComposeMode(edit = it) }; true }
            e.key == Key.Escape && (mode.edit != null || mode.reply != null || panel) -> {
                if (mode.edit != null) text = TextFieldValue("")
                panel = false
                ui.mode = ComposeMode()
                true
            }
            else -> false
        }
    }

    val self = chat.id == Xmpp.myJid
    val sealed = (chat.omemo || self) && Omemo.supported[chat.id] == true
    val plainOk = AppSettings.plainOk(chat.id)
    // ключей нет, а писать открыто человек не разрешал: сообщения ждут
    val noKeys = chat.omemo && !plainOk && !self && (Xmpp.waitingKeys[chat.id] == true || !chat.isGroup && Omemo.supported[chat.id] == false)
    val open = !self && !noKeys && (!chat.omemo || !sealed && (plainOk || chat.isGroup && Omemo.supported[chat.id] == false))
    val members = if (chat.isGroup) Xmpp.groupMembers[chat.id].orEmpty() else emptyList()
    val newKeys = (if (chat.isGroup) members.mapNotNull { it.jid }.filter { it != Xmpp.myJid } else listOf(chat.id)).filter { KeyWatch.fresh(it).isNotEmpty() }

    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
        if (newKeys.isNotEmpty()) Notice(
            Ico.KEY, c.accent, t("Новый ключ шифрования: %s", newKeys.joinToString(", ") { j -> Xmpp.chat(j)?.contact?.name ?: members.firstOrNull { it.jid == j }?.nick ?: j }),
            t("Новое устройство, или приложение переустановлено. Если сомневаетесь, сверьте ключ при встрече или по звонку."),
        ) {
            LinkText(t("Понятно")) { newKeys.forEach(KeyWatch::accept) }
            if (!chat.isGroup && !ui.info) LinkText(t("Посмотреть ключ")) { ui.toggleInfo() }
        }
        if (noKeys) Notice(
            Ico.LOCK, c.danger, t("Нет ключей шифрования, сообщения ждут"),
            t("Собеседник ещё не подтвердил контакт, или его приложение не умеет шифровать."),
        ) {
            LinkText(t("Писать без шифрования")) {
                ui.confirm = Ui.Confirm(
                    t("Писать без шифрования?"), t("Сообщения в этом чате сможет прочитать сервер. Когда ключи появятся, шифрование включится само."), t("Писать открыто"),
                ) { Xmpp.allowPlain(chat.id) }
            }
        }
        val ref = mode.edit ?: mode.reply
        if (ref != null) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).background(c.field, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (mode.edit != null) Ico.EDIT else Ico.REPLY, 19.dp, c.accent)
            Column(Modifier.weight(1f).padding(start = 14.dp).clickable { ui.jumpTo(ref.id) }) {
                Text(if (mode.edit != null) t("Изменение") else if (ref.outgoing) t("Ответ себе") else t("Ответ: ") + (ref.sender ?: chat.contact.name), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(stripStyling(ref.preview.replace('\n', ' ')), color = c.sub, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(Ico.CLOSE, t("Отменить")) { if (mode.edit != null) text = TextFieldValue(""); ui.mode = ComposeMode() }
        }
        if (hints.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            hints.forEach { n -> LinkText("@$n") { mention(n) } }
        }
        if (panel) Box(Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(20.dp)).background(c.field)) { EmojiPanel({ insert(it); focus.requestFocus() }) { Xmpp.sendSticker(chat.id, it) } }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (Recorder.active) {
                Row(Modifier.weight(1f).height(48.dp).background(c.field, RoundedCornerShape(24.dp)).padding(start = 18.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) { Box(Modifier.size((9 + Recorder.level / 12).dp).background(c.danger, CircleShape)) }
                    Text(formatDuration(Recorder.elapsed), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp))
                    Text(t("Идёт запись"), color = c.sub, fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp).weight(1f))
                    IconBtn(Ico.TRASH, t("Отменить запись"), tint = c.danger) { Recorder.cancel() }
                }
                RoundBtn(Ico.SEND, t("Отправить голосовое"), fill = c.button, tint = Color.White) { Recorder.finish() }
            } else {
                Row(Modifier.weight(1f).background(c.field, RoundedCornerShape(24.dp)).padding(horizontal = 3.dp), verticalAlignment = Alignment.Bottom) {
                    IconBtn(Ico.SMILE, t("Эмодзи и стикеры"), Modifier.padding(vertical = 3.dp), tint = if (panel) c.accent else c.sub) { panel = !panel; focus.requestFocus() }
                    Box(Modifier.weight(1f).heightIn(min = 48.dp, max = 180.dp).padding(start = 4.dp, top = 13.dp, bottom = 13.dp), contentAlignment = Alignment.CenterStart) {
                        if (text.text.isEmpty()) Text(
                            if (sealed) t("Зашифрованное сообщение") else if (open) t("Сообщение без шифрования") else t("Сообщение"), color = c.sub, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        BasicTextField(
                            text, { text = it }, textStyle = TextStyle(color = c.textPrimary, fontSize = 15.sp, lineHeight = 21.sp, fontFamily = AppFont), cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus).marksTyping()
                                // именно лямбда: ссылку ::onKey Compose считает прежней и оставил бы обработчик, не знающий о выбранном ответе
                                .onPreviewKeyEvent { onKey(it) },
                        )
                    }
                    IconBtn(Ico.CLIP, t("Прикрепить файл"), Modifier.padding(vertical = 3.dp)) { chooseFiles(t("Отправить файлы"), many = true).takeIf { it.isNotEmpty() }?.let { ui.attach = it } }
                }
                if (text.text.isBlank() && mode.edit == null) RoundBtn(Ico.MIC, t("Записать голосовое")) { Recorder.start { f, ms -> Xmpp.sendVoice(chat.id, f, ms) } }
                // правый клик по «Отправить» - без звука
                else Box(Modifier.onSecondaryClick { if (mode.edit == null) ui.popup = Ui.Popup.OnSend(it) { submit(silent = true) } }) {
                    RoundBtn(if (mode.edit != null) Ico.CHECK else Ico.SEND, t("Отправить"), fill = c.button, tint = Color.White) { submit() }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun EmojiPanel(onEmoji: (String) -> Unit, onSticker: (File) -> Unit) {
    val c = Tg.colors
    var stickers by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalField provides c.surface) {
            Segments(listOf(false to t("Эмодзи"), true to t("Стикеры")), stickers, Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp).width(230.dp)) { stickers = it }
        }
        if (!stickers) EmojiGrid(200.dp, popular = false, onEmoji)
        else FlowRow(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Stickers.list.forEach { f ->
                    val b by produceState<ImageBitmap?>(Images.cached(f, 160), f.path) { if (value == null) value = withContext(Dispatchers.IO) { Images.load(f, 160) } }
                    Box(Modifier.padding(3.dp).size(76.dp).clip(RoundedCornerShape(8.dp)).onSecondaryClick { Stickers.remove(f); Xmpp.showToast(t("Стикер удалён")) }.clickable { onSticker(f) }, contentAlignment = Alignment.Center) {
                        b?.let { Image(it, t("Стикер"), Modifier.size(70.dp)) }
                    }
                }
                Box(
                    Modifier.padding(3.dp).size(76.dp).clip(RoundedCornerShape(8.dp)).background(c.surface).clickable {
                        val n = chooseFiles(t("Картинки для стикеров"), many = true).count { Stickers.add(it) }
                        if (n > 0) Xmpp.showToast(t("Стикеров добавлено: %s", n))
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(Ico.PLUS, 26.dp, c.sub) }
                if (Stickers.list.isEmpty()) Text(
                    t("Стикеров пока нет. Добавьте картинку здесь или в чате: правый клик по картинке, «В стикеры»."),
                    color = c.sub, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(start = 10.dp, top = 20.dp),
                )
        }
    }
}

/** Перед отправкой: что именно уйдёт и сжимать ли картинки. */
@Composable
fun AttachDialog(ui: Ui, chat: Chat, files: List<File>) = Dialog({ ui.attach = null }) {
    val c = Tg.colors
    var compress by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    val pictures = files.filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp") }
    fun send() { ui.attach = null; Xmpp.sendFiles(chat.id, files, compress); ui.focusInput() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.focusRequester(focus).onEnter { send() }.focusTarget().padding(20.dp)) {
        Text(if (files.size == 1) t("Отправить файл") else t("Отправить файлы: %s", files.size), color = c.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Text(t("Кому: %s", titleOf(chat)), color = c.sub, fontSize = 14.sp)
        Column(Modifier.padding(vertical = 14.dp).heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            files.forEach { f ->
                val b by produceState<ImageBitmap?>(null, f.path) { if (f in pictures) value = withContext(Dispatchers.IO) { Images.load(f, 700) } }
                val img = b
                if (img != null && files.size == 1) {
                    val k = minOf(350f / img.width, 300f / img.height, 1f)
                    Image(img, f.name, Modifier.size((img.width * k).dp, (img.height * k).dp).clip(RoundedCornerShape(14.dp)))
                } else Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (img != null) Image(img, f.name, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    else Box(Modifier.size(40.dp).background(c.button, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Icon(Ico.FILE, 20.dp, Color.White) }
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(f.name, color = c.textPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (f.isDirectory) t("папка, отправить нельзя") else formatSize(f.length()), color = c.sub, fontSize = 12.sp)
                    }
                }
            }
        }
        if (pictures.isNotEmpty()) MenuRow(Ico.PHOTO, t("Сжать картинки"), height = 48.dp, onClick = { compress = !compress }) { Toggle(compress) }
        PrimaryButton(t("Отправить"), Modifier.fillMaxWidth().padding(top = 8.dp), onClick = { send() })
    }
}

/** Плашка над полем ввода: что-то с шифрованием. */
@Composable
private fun Notice(ico: Ico, tint: Color, title: String, text: String, actions: @Composable () -> Unit) {
    val c = Tg.colors
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).background(c.field, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(ico, 17.dp, tint)
            Text(title, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 9.dp))
        }
        Text(text, color = c.sub, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 3.dp))
        Row(Modifier.offset(x = (-12).dp)) { actions() }
    }
}
