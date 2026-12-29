package com.yarthorn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.data.formatDay
import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.i18n.tDyn
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.CallManager
import com.yarthorn.desktop.Lock
import com.yarthorn.desktop.Sounds
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Главные вкладки: на компьютере столбиком слева, в узком окне внизу, как на телефоне. */
enum class Tab(val ico: Ico, val title: String) {
    CHATS(Ico.CHATS, "Чаты"), CONTACTS(Ico.PEOPLE, "Контакты"), CALLS(Ico.PHONE, "Звонки"), SETTINGS(Ico.GEAR, "Настройки"),
}

/** Скруглённая панель на фоне окна. */
@Composable
fun Panel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Tg.colors.surface), content = content)

@Composable
private fun TabButton(ui: Ui, tab: Tab, modifier: Modifier = Modifier) {
    val c = Tg.colors
    val on = ui.tab == tab
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val unread = if (tab == Tab.CHATS && !on) Xmpp.chats.filter { !it.muted && !it.request }.sumOf { it.unread } else 0
    Column(modifier.hoverable(src).clickable(src, null) { ui.show(tab) }.padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Box(Modifier.size(50.dp, 32.dp).background(if (on) c.pill else if (hovered) c.hover else Color.Transparent, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Icon(tab.ico, 21.dp, if (on) c.accent else c.sub)
            }
            if (unread > 0) Badge(unread, false, Modifier.align(Alignment.TopEnd).offset(4.dp, (-5).dp))
        }
        Text(t(tab.title), color = if (on) c.textPrimary else c.sub, fontSize = 11.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
fun Rail(ui: Ui) {
    Column(Modifier.width(76.dp).fillMaxHeight().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.clip(CircleShape).clickable { ui.section = Section.PROFILE; ui.show(Tab.SETTINGS) }) { Avatar(Xmpp.myName.ifEmpty { Xmpp.myJid }, 40.dp, Xmpp.myJid, Xmpp.myAvatar) }
        Spacer(Modifier.height(4.dp))
        Tab.entries.forEach { TabButton(ui, it, Modifier.fillMaxWidth()) }
        Spacer(Modifier.weight(1f))
        IconBtn(Ico.LOCK, t("Заблокировать программу") + ", Ctrl+L") { if (Lock.enabled) Lock.lock() else ui.code = CodeAsk.SET }
    }
}

@Composable
fun BottomTabs(ui: Ui) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Tab.entries.forEach { TabButton(ui, it, Modifier.weight(1f)) } }

/** Список слева и подробности справа; в узком окне что-то одно. */
@Composable
fun TwoPanes(single: Boolean, listWidth: Dp, open: Boolean, onBack: () -> Unit, list: @Composable ColumnScope.() -> Unit, detail: @Composable ColumnScope.() -> Unit) {
    if (single) Panel(Modifier.fillMaxSize()) {
        if (open) { Row(Modifier.padding(6.dp)) { IconBtn(Ico.BACK, t("Назад"), onClick = onBack) }; detail() } else list()
    } else Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel(Modifier.width(listWidth).fillMaxHeight(), list)
        Panel(Modifier.weight(1f).fillMaxHeight(), detail)
    }
}

@Composable
fun ColumnScope.Empty(text: String) = Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
    Text(text, color = Tg.colors.sub, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
}

/** Строка с человеком. */
@Composable
fun PersonRow(name: String, key: String, image: String?, sub: String, live: Boolean = false, on: Boolean = false, color: Color = Tg.colors.textPrimary, size: Dp = 46.dp, saved: Boolean = false, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val c = Tg.colors
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (on) c.selected else if (hovered) c.hover else Color.Transparent).hoverable(src).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, size, key, image, saved)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(name, color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = if (live) c.accent else c.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

// ------------------------------------------------------------------ контакты

private fun people() = Xmpp.chats.filter { !it.isGroup && it.id != Xmpp.myJid && it.isContact && !it.request }

@Composable
fun ContactsTab(ui: Ui, single: Boolean, listWidth: Dp) {
    var q by remember { mutableStateOf("") }
    val chosen = ui.person?.let { Xmpp.chat(it) }
    TwoPanes(single, listWidth, chosen != null, { ui.person = null }, {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(q, { q = it }, t("Поиск"), Modifier.weight(1f))
            IconBtn(Ico.PLUS, t("Добавить контакт")) { ui.newChat = true }
        }
        val list = people().filter { it.contact.name.contains(q.trim(), true) || it.id.contains(q.trim(), true) }
            .sortedWith(compareByDescending<Chat> { it.contact.online }.thenBy { it.contact.name.lowercase() })
        if (list.isEmpty()) Empty(if (q.isBlank()) t("Контактов пока нет") else t("Ничего не найдено"))
        else LazyColumn(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            items(list, key = { it.id }) { PersonRow(it.contact.name, it.id, it.contact.avatar, statusLine(it), it.contact.online && !closed(it), chosen?.id == it.id, onClick = { ui.person = it.id }) }
        }
    }) { if (chosen == null) Empty(t("Выберите контакт")) else ContactCard(ui, chosen) }
}

@Composable
private fun ContactCard(ui: Ui, chat: Chat) {
    val c = Tg.colors
    var keys by remember(chat.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Face(chat, 104.dp)
        Column(Modifier.widthIn(max = 440.dp).padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(Ico.CHATS, t("Написать"), Modifier.weight(1f)) { ui.open(chat.id) }
                Action(Ico.PHONE, t("Позвонить"), Modifier.weight(1f)) { CallManager.start(chat.id, false) }
                Action(Ico.VIDEO, t("Видео"), Modifier.weight(1f)) { CallManager.start(chat.id, true) }
            }
            Card {
                SelectionContainer { MenuInfo(Ico.USER, chat.id, t("Адрес XMPP")) }
                MenuRow(Ico.EDIT, t("Переименовать"), height = 50.dp, onClick = { ui.rename = chat })
                MenuRow(Ico.SOUND, t("Звук"), height = 50.dp, onClick = { ui.sound = chat.id }) { Value(AppSettings.chatSound(chat.id)?.let(Sounds::title) ?: t("как у всех")) }
                MenuRow(Ico.KEY, t("Ключи шифрования"), height = 50.dp, onClick = { keys = !keys }) { Icon(if (keys) Ico.DOWN else Ico.RIGHT, 16.dp, c.sub) }
                if (keys) KeysBlock(chat)
                PersonActions(ui, chat)
            }
        }
    }
}

/** Строка, которую не нажимают: текст можно выделить. */
@Composable
fun MenuInfo(ico: Ico, title: String, sub: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(ico, 21.dp)
    Column(Modifier.padding(start = 16.dp)) {
        Text(title, color = Tg.colors.textPrimary, fontSize = 15.sp)
        Text(sub, color = Tg.colors.sub, fontSize = 13.sp)
    }
}

@Composable
fun Face(chat: Chat, size: Dp, status: String = statusLine(chat), live: Boolean = chat.contact.online && !closed(chat)) {
    val c = Tg.colors
    Avatar(chat.contact.name, size, chat.id, chat.contact.avatar, chat.id == Xmpp.myJid)
    Text(titleOf(chat), color = c.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 12.dp, end = 12.dp))
    Text(status, color = if (live) c.accent else c.sub, fontSize = 14.sp, textAlign = TextAlign.Center)
}

@Composable
fun Action(ico: Ico, title: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Tg.colors
    Column(modifier.height(64.dp).clip(RoundedCornerShape(20.dp)).background(c.field).clickable(onClick = onClick), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(ico, 21.dp, c.accent)
        Text(title, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Отпечатки собеседника и этого компьютера. */
@Composable
fun KeysBlock(chat: Chat) {
    var peer by remember(chat.id) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(chat.id, Omemo.supported[chat.id]) { peer = withContext(Dispatchers.IO) { Omemo.fingerprints(chat.id) } }
    Hint(t("Сверьте их с собеседником: если совпадают, переписку никто не подменяет."), Modifier.padding(horizontal = 18.dp))
    val (new, old) = peer.orEmpty().partition { com.yarthorn.messenger.data.KeyWatch.isFresh(chat.id, it) }
    if (new.isNotEmpty()) Keys(t("Новый ключ собеседника"), new, "")
    if (old.isNotEmpty() || new.isEmpty()) Keys(t("Собеседник"), old, if (peer == null) t("Загружаю…") else t("Ключей нет"))
    Keys(t("Этот компьютер"), listOfNotNull(Omemo.ownFingerprint()), t("Ещё не готов"))
    Spacer(Modifier.height(10.dp))
}

// ------------------------------------------------------------------ звонки

/** «📞 Исходящий звонок · 1:23» → «Исходящий, 1:23, 19:40»: видео или нет, видно по значку справа. */
private fun describe(r: Xmpp.CallRecord): String {
    val raw = r.message.text.removePrefix("📹").removePrefix("📞").trim()
    val kind = listOf("Входящий", "Исходящий", "Пропущенный", "Отклонённый").firstOrNull { raw.startsWith(it) }
    val detail = raw.substringAfter(" · ", "")
    return listOf(if (kind != null) t(kind) else tDyn(raw.substringBefore(" · ")), tDyn(detail), r.message.time).filter { it.isNotEmpty() }.joinToString(", ")
}

@Composable
fun CallsTab(ui: Ui, single: Boolean, listWidth: Dp) {
    val c = Tg.colors
    val log by produceState<List<Xmpp.CallRecord>?>(null, Xmpp.callsChanged) { value = Xmpp.callLog() }
    val chosen = log?.firstOrNull { it.message.id == ui.callPick }
    fun again(r: Xmpp.CallRecord) = CallManager.start(r.chatId, r.message.text.startsWith("📹"))
    TwoPanes(single, listWidth, chosen != null, { ui.callPick = null }, {
        val list = log
        if (list != null && list.isEmpty()) Empty(t("Звонков пока не было"))
        else LazyColumn(Modifier.weight(1f).padding(start = 6.dp, end = 6.dp, top = 6.dp)) {
            list.orEmpty().groupBy { formatDay(it.message.timestamp) }.forEach { (day, calls) ->
                item(key = day) { Text(day, color = c.sub, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp)) }
                items(calls, key = { it.message.id }) { r ->
                    val chat = Xmpp.chat(r.chatId)
                    val name = chat?.contact?.name ?: r.chatId.substringBefore('@')
                    PersonRow(name, r.chatId, chat?.contact?.avatar, describe(r), on = chosen === r, color = if (r.message.text.contains("Пропущенный")) c.danger else c.textPrimary, onClick = { ui.callPick = r.message.id }) {
                        IconBtn(if (r.message.text.startsWith("📹")) Ico.VIDEO else Ico.PHONE, t("Перезвонить"), tint = c.accent) { again(r) }
                    }
                }
            }
        }
    }) {
        if (chosen == null) Empty(t("Выберите звонок, чтобы перезвонить или написать"))
        else Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val chat = Xmpp.chat(chosen.chatId)
            if (chat != null) Face(chat, 110.dp, formatDay(chosen.message.timestamp) + ", " + describe(chosen).replaceFirstChar { it.lowercase() }, live = false)
            else Text(chosen.chatId, color = c.textPrimary, fontSize = 18.sp)
            Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Labeled(Ico.PHONE, t("Позвонить")) { CallManager.start(chosen.chatId, false) }
                Labeled(Ico.VIDEO, t("Видео")) { CallManager.start(chosen.chatId, true) }
                Labeled(Ico.CHATS, t("Написать")) { Xmpp.openChatWith(chosen.chatId).onSuccess { ui.open(it) } }
            }
        }
    }
}

@Composable
fun Labeled(ico: Ico, title: String, size: Dp = 60.dp, fill: Color = Tg.colors.pill, tint: Color = Tg.colors.accent, text: Color = Tg.colors.textPrimary, slash: Boolean = false, onClick: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        RoundBtn(ico, title, size, fill, tint, slash, onClick)
        Text(title, color = text, fontSize = 13.sp)
    }
