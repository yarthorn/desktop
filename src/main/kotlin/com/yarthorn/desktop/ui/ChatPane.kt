package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.isPinNote
import com.yarthorn.messenger.data.pinNoteText
import com.yarthorn.messenger.data.findReplied
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.data.formatDay
import com.yarthorn.messenger.data.formatLastSeen
import com.yarthorn.messenger.data.sameDay
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.ConnState
import com.yarthorn.desktop.CallManager
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.net.URI

/** Что делаем в поле ввода: обычное сообщение, ответ или правка. */
class ComposeMode(val reply: Message? = null, val edit: Message? = null)

@Composable
fun scrollStyle(): ScrollbarStyle = LocalScrollbarStyle.current.copy(
    thickness = 6.dp,
    unhoverColor = Tg.colors.sub.copy(alpha = 0.35f),
    hoverColor = Tg.colors.sub.copy(alpha = 0.7f),
)

/** Правый клик; точка - в координатах окна. Ловим раньше содержимого: у выделяемого текста своё меню. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.onSecondaryClick(f: (Offset) -> Unit): Modifier = composed {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val action = androidx.compose.runtime.rememberUpdatedState(f)
    onGloballyPositioned { at[0] = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                    e.changes.forEach { it.consume() }
                    action.value((at[0]?.positionInRoot() ?: Offset.Zero) + e.changes.first().position)
                }
            }
        }
    }
}

/** Писать сюда нельзя: запрос ещё не принят или человек заблокирован. */
fun closed(chat: Chat) = chat.request || !chat.isGroup && chat.id in com.yarthorn.messenger.data.Blocked

fun titleOf(chat: Chat) = if (chat.id == Xmpp.myJid) t(Xmpp.SAVED_NAME) else chat.contact.name

fun statusLine(chat: Chat): String = when {
    chat.id == Xmpp.myJid -> t("заметки и файлы для себя")
    chat.request -> t("запрос")
    chat.id in com.yarthorn.messenger.data.Blocked -> t("Заблокирован")
    Xmpp.typing[chat.id] == true -> t("печатает…")
    chat.isGroup -> Xmpp.groupMembers[chat.id]?.let { m -> t("участников: %s, в сети: %s", m.size, m.count { it.online }) } ?: t("группа")
    chat.contact.online -> t("в сети")
    else -> Xmpp.lastSeen[chat.id]?.let { formatLastSeen(it) } ?: t("не в сети")
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun ChatPane(ui: Ui, chat: Chat, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = Tg.colors
    var dragging by remember { mutableStateOf(false) }
    val drop = remember(chat.id) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dragging = true }
            override fun onExited(event: DragAndDropEvent) { dragging = false }
            override fun onEnded(event: DragAndDropEvent) { dragging = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dragging = false
                val files = (event.dragData() as? DragData.FilesList)?.readFiles()?.mapNotNull { runCatching { File(URI(it)) }.getOrNull() }.orEmpty()
                if (files.isNotEmpty()) ui.attach = files
                return files.isNotEmpty()
            }
        }
    }
    Box(modifier.dragAndDropTarget({ !closed(chat) && it.dragData() is DragData.FilesList }, drop)) {
        Column(Modifier.fillMaxSize()) {
            val messages = Xmpp.messages(chat.id)
            if (ui.selected.isNotEmpty()) SelectionBar(ui, chat, messages) else Header(ui, chat, onBack)
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
            if (ui.chatSearch) SearchBar(ui, messages)
            PinnedBar(ui, chat, messages)
            if (chat.isGroup) LaunchedEffect(chat.id, Xmpp.state) { if (Xmpp.state == ConnState.ONLINE) Xmpp.prepareKeys(chat.id) }
            key(chat.id) { MessageList(ui, chat, messages, Modifier.weight(1f)) }
            if (chat.request) RequestBar(ui, chat)
            else if (!chat.isGroup && chat.id in com.yarthorn.messenger.data.Blocked) BlockedBar(chat.id)
            else key(chat.id) { Composer(ui, chat) { messages.lastOrNull { it.outgoing && it.file == null && !it.isCall && !it.isPinNote } } }
        }
        if (dragging) Box(Modifier.fillMaxSize().background(c.surface.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Ico.CLIP, 44.dp, c.accent)
                Text(t("Отпустите, чтобы отправить"), color = c.textPrimary, fontSize = 16.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}

@Composable
private fun Header(ui: Ui, chat: Chat, onBack: (() -> Unit)?) {
    val c = Tg.colors
    val saved = chat.id == Xmpp.myJid
    Row(
        Modifier.height(62.dp).fillMaxWidth().clickable(remember { MutableInteractionSource() }, null, onClick = { ui.toggleInfo() })
            .padding(start = if (onBack == null) 18.dp else 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconBtn(Ico.BACK, t("К списку чатов"), onClick = onBack)
        Avatar(chat.contact.name, 42.dp, chat.id, chat.contact.avatar, saved)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(titleOf(chat), color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if ((chat.omemo || saved) && Omemo.supported[chat.id] == true) Icon(Ico.LOCK, 13.dp, c.sub, Modifier.padding(start = 5.dp))
            }
            Text(statusLine(chat), color = if (chat.contact.online && !closed(chat) || Xmpp.typing[chat.id] == true) c.accent else c.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!chat.isGroup && !saved && !chat.request) {
            IconBtn(Ico.PHONE, t("Позвонить")) { CallManager.start(chat.id, false) }
            IconBtn(Ico.VIDEO, t("Видеозвонок")) { CallManager.start(chat.id, true) }
        }
        IconBtn(Ico.SEARCH, t("Поиск в чате"), tint = if (ui.chatSearch) c.accent else c.sub) { ui.chatSearch = !ui.chatSearch }
        IconBtn(Ico.INFO, t("Информация о чате"), tint = if (ui.info) c.accent else c.sub, onClick = { ui.toggleInfo() })
    }
}

@Composable
private fun SelectionBar(ui: Ui, chat: Chat, messages: List<Message>) {
    val c = Tg.colors
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val list = messages.filter { it.id in ui.selected }
    Row(Modifier.height(62.dp).fillMaxWidth().padding(start = 10.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.CLOSE, t("Снять выделение")) { ui.selected.clear() }
        Text(t("Выбрано: %s", list.size), color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 8.dp))
        IconBtn(Ico.COPY, t("Копировать")) {
            clip.setText(AnnotatedString(list.filter { it.file == null }.joinToString("\n") { it.text }))
            ui.selected.clear()
            Xmpp.showToast(t("Скопировано"))
        }
        IconBtn(Ico.FORWARD, t("Переслать")) { ui.forward = chat.id to list }
        IconBtn(Ico.TRASH, t("Удалить")) {
            ui.confirm = Ui.Confirm(t("Удалить сообщения: %s?", list.size), t("Они исчезнут только на этом компьютере."), t("Удалить")) {
                list.forEach { Xmpp.deleteMessage(chat.id, it, false) }
                ui.selected.clear()
            }
        }
    }
}

/** Поиск внутри чата: сразу к самому новому совпадению, стрелками - по остальным. */
@Composable
private fun SearchBar(ui: Ui, messages: List<Message>) {
    val c = Tg.colors
    val focus = remember { FocusRequester() }
    var at by remember { mutableIntStateOf(0) }
    val q = ui.chatQuery.trim()
    val hits = remember(q, messages.size) {
        if (q.length < 2) emptyList() else messages.asReversed().filter { (if (it.file != null) it.file.name else it.text).contains(q, ignoreCase = true) }.map { it.id }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(q) { at = 0 }
    LaunchedEffect(at, hits) { hits.getOrNull(at)?.let { ui.jumpTo(it) } }
    fun step(d: Int) { if (hits.isNotEmpty()) at = Math.floorMod(at + d, hits.size) }
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SearchField(ui.chatQuery, { ui.chatQuery = it }, t("Поиск в этом чате"), Modifier.weight(1f).focusRequester(focus).onEnter { step(1) })
        Text(if (q.length < 2) "" else if (hits.isEmpty()) t("нет") else t("%s из %s", at + 1, hits.size), color = c.sub, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp))
        IconBtn(Ico.LEFT, t("Раньше"), size = 36.dp) { step(1) }
        IconBtn(Ico.RIGHT, t("Позже"), size = 36.dp) { step(-1) }
        IconBtn(Ico.CLOSE, t("Закрыть поиск"), size = 36.dp) { ui.chatSearch = false }
    }
}

/** Плашка закреплённых: нажатие - перейти к сообщению, следующее нажатие - к предыдущему закреплённому. */
@Composable
private fun PinnedBar(ui: Ui, chat: Chat, messages: List<Message>) {
    val c = Tg.colors
    val pinned = messages.filter { it.pinned }.asReversed()
    if (pinned.isEmpty()) return
    var i by remember(chat.id) { mutableIntStateOf(0) }
    val m = pinned[i % pinned.size]
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp).clip(RoundedCornerShape(16.dp)).background(c.field)
            .clickable { ui.jumpTo(m.id); i = (i + 1) % pinned.size }.padding(start = 16.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (pinned.size > 1) t("Закреплённое %s из %s", i % pinned.size + 1, pinned.size) else t("Закреплённое сообщение"), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(stripStyling(m.preview.replace('\n', ' ')), color = c.textPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconBtn(Ico.CLOSE, t("Открепить")) { Xmpp.pinMessage(chat.id, m, false) }
    }
}

/** «Марина: закреплено «…»»: нажатие - к сообщению. */
@Composable
private fun PinNote(m: Message, who: String, onClick: () -> Unit) = Box(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 24.dp), contentAlignment = Alignment.Center) {
    Text(
        pinNoteText(m, who), color = Tg.colors.sub, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun MessageList(ui: Ui, chat: Chat, messages: List<Message>, modifier: Modifier) {
    val c = Tg.colors
    val list = remember { LazyListState() }
    val scope = rememberCoroutineScope()
    val atBottom by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 80 } }
    var highlight by remember { mutableStateOf<Long?>(null) }
    val nicks = if (chat.isGroup) remember(Xmpp.groupMembers[chat.id]) { Xmpp.groupMembers[chat.id].orEmpty().map { it.nick } } else emptyList()

    Box(modifier.fillMaxWidth()) {
        val rows = messages.asReversed()
        LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 10.dp)) {
            itemsIndexed(rows, key = { _, m -> m.id }) { i, m ->
                val older = rows.getOrNull(i + 1)
                val newer = rows.getOrNull(i - 1)
                val newDay = older == null || !sameDay(older.timestamp, m.timestamp)
                val joined = !newDay && older != null && !older.isPinNote && older.outgoing == m.outgoing && older.sender == m.sender
                val tail = newer == null || newer.isPinNote || newer.outgoing != m.outgoing || newer.sender != m.sender || !sameDay(newer.timestamp, m.timestamp)
                Column {
                    if (newDay) Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(formatDay(m.timestamp), color = c.sub, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    if (m.isPinNote) PinNote(m, m.sender ?: titleOf(chat)) { findReplied(messages, m)?.let { ui.jumpTo(it.id) } ?: Xmpp.showToast(t("Исходное сообщение не найдено")) }
                    else Bubble(ui, chat, m, joined, tail, highlight == m.id, nicks)
                }
            }
        }
        if (messages.isEmpty()) Text(
            t("Здесь пока нет сообщений"), color = c.sub, fontSize = 15.sp, modifier = Modifier.align(Alignment.Center),
        )
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp), reverseLayout = true, style = scrollStyle())

        // на кнопке «вниз» - сколько пришло, пока читали старое
        var seen by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) { snapshotFlow { (atBottom to messages.lastOrNull()?.timestamp) }.collect { (at, ts) -> if (at || seen == 0L) seen = ts ?: 0 } }
        val fresh = if (atBottom) 0 else messages.count { !it.outgoing && it.timestamp > seen }
        if (!atBottom) Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(c.field).clickable {
                    // после перехода по ответу сначала возвращаемся туда, откуда пришли
                    val back = ui.returnTo.removeLastOrNull()
                    if (back != null) ui.jump = back else scope.launch { list.scrollToItem(0) }
                },
                contentAlignment = Alignment.Center,
            ) { Icon(if (ui.returnTo.isNotEmpty()) Ico.REPLY else Ico.DOWN) }
            if (fresh > 0) Box(Modifier.align(Alignment.TopCenter).offset(y = (-8).dp).defaultMinSize(20.dp, 20.dp).background(c.button, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                Text("$fresh", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    // новое сообщение: своё показываем всегда, чужое - если и так были внизу. Порядок важен: переход ниже главнее
    val last = messages.lastOrNull()
    LaunchedEffect(last?.id) { if (ui.jump == null && last != null && (last.outgoing || list.firstVisibleItemIndex <= 2)) list.scrollToItem(0) }
    LaunchedEffect(ui.jump, messages.size) {
        val id = ui.jump ?: return@LaunchedEffect
        val i = messages.asReversed().indexOfFirst { it.id == id }
        if (i < 0) return@LaunchedEffect // история ещё загружается
        // отступ - чтобы сообщение встало ближе к середине, а не к самому краю
        list.scrollToItem(i, -(list.layoutInfo.viewportSize.height / 3))
        highlight = id
        ui.jump = null
    }
    LaunchedEffect(highlight) { if (highlight != null) { delay(1_600); highlight = null } }
}
