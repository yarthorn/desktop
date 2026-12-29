package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.yarthorn.messenger.ui.theme.AppFont
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.SearchHit
import com.yarthorn.messenger.data.Updates
import androidx.compose.ui.platform.LocalUriHandler
import com.yarthorn.messenger.data.formatChatTime
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.ConnState
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatList(
    ui: Ui, compact: Boolean, onPick: (String) -> Unit, onContext: (Chat, Offset) -> Unit, modifier: Modifier = Modifier,
) {
    val query = ui.query
    val c = Tg.colors
    Column(modifier) {
        if (compact) Spacer(Modifier.height(10.dp)) else Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ui.archive || ui.requests) IconBtn(Ico.BACK, t("Назад к чатам")) { ui.archive = false; ui.requests = false }
            SearchField(query, { ui.query = it }, if (ui.requests) t("Запросы") else if (ui.archive) t("Архив") else t("Поиск"), Modifier.weight(1f).focusRequester(ui.searchFocus))
            var at by remember { mutableStateOf(Offset.Zero) }
            Box(Modifier.onGloballyPositioned { at = it.positionInRoot() + Offset(0f, it.size.height + 4f) }) { IconBtn(Ico.EDIT, t("Новый чат или группа")) { ui.popup = Ui.Popup.OnNew(at) } }
        }
        // состояние связи - отдельной полоской: пропажу сети видно, но список не прыгает по экрану
        if (Xmpp.state != ConnState.ONLINE && !compact) {
            Text(
                if (Xmpp.state == ConnState.OFFLINE) t("Нет связи, переподключаюсь…") else t("Подключение…"),
                color = c.accent, fontSize = 13.sp, modifier = Modifier.padding(start = 24.dp, bottom = 6.dp),
            )
        }
        if (Xmpp.importing && !compact) Text(t("Переношу историю…"), color = c.accent, fontSize = 13.sp, modifier = Modifier.padding(start = 24.dp, bottom = 6.dp))
        // «Вышла версия 1.1.0»: нажатие открывает страницу выпуска, крестик убирает до следующей версии
        val fresh = Updates.banner
        if (fresh != null && !compact) {
            val uri = LocalUriHandler.current
            Row(
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.pill)
                    .clickable { runCatching { uri.openUri(Updates.url) } }.padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ico.SAVE, 18.dp, c.accent)
                Text(t("Вышла версия %s. Скачать", fresh), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 10.dp))
                IconBtn(Ico.CLOSE, t("Скрыть"), tint = c.accent, size = 38.dp) { Updates.hide() }
            }
        }
        val q = query.trim()
        val archived = Xmpp.chats.filter { it.archived && !it.request }
        if (archived.isEmpty()) ui.archive = false
        val requests = Xmpp.chats.count { it.request }
        if (requests == 0) ui.requests = false
        // поиск по тексту сообщений - после паузы в наборе
        val hits by produceState(emptyList<SearchHit>(), q) { delay(250); value = Xmpp.searchMessages(q) }
        val shown = if (q.isNotEmpty()) Xmpp.chats.filter { !it.request && (it.contact.name.contains(q, true) || it.id.contains(q, true)) }
        else if (ui.requests) Xmpp.chats.filter { it.request } else Xmpp.chats.filter { it.archived == ui.archive && !it.request }
        Box(Modifier.weight(1f)) {
            val list = rememberLazyListState()
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
                if (q.isEmpty() && !ui.archive && !ui.requests && requests > 0) item(key = "requests") { RequestsRow(requests, compact) { ui.requests = true } }
                if (q.isEmpty() && !ui.archive && !ui.requests && archived.isNotEmpty()) item(key = "archive") { ArchiveRow(archived, compact) { ui.archive = true } }
                items(shown, key = { it.id }) { chat -> ChatRow(chat, compact, { onPick(chat.id) }, { onContext(chat, it) }) }
                if (q.contains('@') && shown.none { it.id == q }) {
                    item { MenuRow(Ico.PLUS, t("Написать: %s", q), height = 48.dp, onClick = { onPick("new:$q") }) }
                }
                if (q.isNotEmpty() && hits.isNotEmpty() && !compact) {
                    item { Text(t("Сообщения"), color = c.sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)) }
                    items(hits, key = { "m${it.message.id}" }) { h -> HitRow(h, q) { ui.openAt(h.chatId, h.message.id) } }
                }
            }
            if (shown.isEmpty() && hits.isEmpty() && archived.isEmpty() && requests == 0 && !compact || q.isNotEmpty() && shown.isEmpty() && hits.isEmpty() && !compact) {
                Text(
                    if (q.isEmpty()) t("Чатов пока нет.\nНажмите на карандаш вверху") else t("Ничего не найдено"),
                    color = c.sub, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(6.dp), style = scrollStyle())
        }
    }
}

@Composable
private fun ArchiveRow(list: List<Chat>, compact: Boolean, onClick: () -> Unit) {
    val c = Tg.colors
    val n = list.sumOf { it.unread }
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
    ) {
        Box(Modifier.width(46.dp), contentAlignment = Alignment.Center) { Icon(Ico.ARCHIVE, 20.dp) }
        if (compact) return@Row
        Text(t("Архив"), color = c.sub, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 14.dp))
        if (n > 0) Badge(n, true) else Text("${list.size}", color = c.sub, fontSize = 12.5.sp)
    }
}

/** Найденное сообщение: показываем кусок текста вокруг совпадения. */
@Composable
private fun HitRow(h: SearchHit, q: String, onClick: () -> Unit) {
    val c = Tg.colors
    val text = stripStyling(h.message.text).replace('\n', ' ')
    val at = text.indexOf(q, ignoreCase = true)
    val from = if (at > 24) text.lastIndexOf(' ', at - 12).coerceAtLeast(0) else 0
    val part = (if (from > 0) "…" else "") + text.substring(from).trimStart()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(if (h.chatId == Xmpp.myJid) t(Xmpp.SAVED_NAME) else h.chatName, color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(formatChatTime(h.message.timestamp), color = c.sub, fontSize = 12.sp)
        }
        val i = part.indexOf(q, ignoreCase = true)
        Text(
            buildAnnotatedString {
                if (h.message.outgoing) append(t("Вы: "))
                if (i < 0) append(part) else {
                    append(part.substring(0, i))
                    withStyle(SpanStyle(color = c.accent)) { append(part.substring(i, i + q.length)) }
                    append(part.substring(i + q.length))
                }
            },
            color = c.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChatRow(chat: Chat, compact: Boolean, onClick: () -> Unit, onContext: (Offset) -> Unit) {
    val c = Tg.colors
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val on = Xmpp.openChat == chat.id
    val saved = chat.id == Xmpp.myJid
    val fresh = chat.unread > 0
    Row(
        Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on) c.selected else if (hovered) c.hover else Color.Transparent)
            .hoverable(src).onSecondaryClick(onContext).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
    ) {
        Box {
            Avatar(chat.contact.name, 46.dp, chat.id, chat.contact.avatar, saved)
            if (compact && fresh) Badge(chat.unread, chat.muted, Modifier.align(Alignment.BottomEnd).offset(4.dp, 3.dp))
            else if (chat.contact.online && !chat.isGroup) {
                Box(Modifier.align(Alignment.BottomEnd).size(13.dp).background(if (on) c.selected else c.surface, CircleShape).padding(2.dp).background(c.accent, CircleShape))
            }
        }
        if (compact) return@Row
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (saved) t(Xmpp.SAVED_NAME) else if (chat.request) chat.id else chat.contact.name, color = c.textPrimary, fontSize = 15.sp,
                        fontWeight = if (fresh) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.muted) Icon(Ico.MUTE, 14.dp, c.sub, Modifier.padding(start = 4.dp))
                }
                if (chat.lastOutgoing && !saved) Checks(chat.lastRead, c.accent)
                Text(chat.time, color = if (fresh && !chat.muted) c.accent else c.sub, fontSize = 12.5.sp, modifier = Modifier.padding(start = 5.dp))
            }
            Row(Modifier.heightIn(min = 21.dp), verticalAlignment = Alignment.CenterVertically) {
                val typing = Xmpp.typing[chat.id] == true
                val draft = chat.draft.isNotBlank() && !on
                Text(
                    when {
                        typing -> t("печатает…")
                        draft -> t("Черновик: ") + chat.draft.replace('\n', ' ')
                        else -> remember(chat.lastMessage, AppSettings.language) { chat.lastMessage.let { if (it == Xmpp.UNDECRYPTED || it == Xmpp.BEFORE_DEVICE) t(it) else stripStyling(it) } }.ifEmpty { if (chat.request) t("Хочет добавить вас в контакты") else chat.id }
                    },
                    color = if (typing) c.accent else if (draft) c.danger else if (fresh) c.textPrimary else c.sub,
                    fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (fresh) Badge(chat.unread, chat.muted, Modifier.padding(start = 8.dp))
                else if (chat.pinned) Icon(Ico.PIN, 14.dp, c.sub, Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
fun Badge(n: Int, muted: Boolean, modifier: Modifier = Modifier) {
    val c = Tg.colors
    Box(
        modifier.defaultMinSize(21.dp, 21.dp).background(if (muted) c.divider else c.button, RoundedCornerShape(11.dp)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (n > 999) "999+" else "$n", color = if (muted) c.textPrimary else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

/** ✓ или ✓✓. */
@Composable
fun Checks(double: Boolean, color: Color) {
    Box(Modifier.width(if (double) 18.dp else 14.dp)) {
        Icon(Ico.CHECK, 14.dp, color)
        if (double) Icon(Ico.CHECK, 14.dp, color, Modifier.offset(x = 4.dp))
    }
}

/** Курсор сейчас в каком-то поле: тогда набранные буквы никуда перенаправлять не нужно. */
object Typing { var on = false }

fun Modifier.marksTyping() = onFocusChanged { Typing.on = it.isFocused }

@Composable
fun Field(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, password: Boolean = false, enabled: Boolean = true, ico: Ico? = null) =
    Input(value, onValue, hint, modifier, password, enabled, ico, 46.dp, 14.dp)

/** Поиск: ниже и с круглыми краями. */
@Composable
fun SearchField(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier) =
    Input(value, onValue, hint, modifier, password = false, enabled = true, ico = Ico.SEARCH, height = 40.dp, radius = 20.dp)

@Composable
private fun Input(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier, password: Boolean, enabled: Boolean, ico: Ico?, height: Dp, radius: Dp) {
    val c = Tg.colors
    DisposableEffect(Unit) { onDispose { Typing.on = false } }
    BasicTextField(
        value, onValue, modifier.marksTyping().height(height).background(fieldColor, RoundedCornerShape(radius)),
        enabled = enabled, singleLine = true, textStyle = TextStyle(color = c.textPrimary, fontSize = 15.sp, fontFamily = AppFont), cursorBrush = SolidColor(c.accent),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { inner ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (ico != null) Icon(ico, 18.dp, c.sub)
                if (ico != null) Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, color = c.sub, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        },
    )
}
