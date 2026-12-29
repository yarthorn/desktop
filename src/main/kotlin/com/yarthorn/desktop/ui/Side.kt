package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.ui.i18n.I18n
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.AppDirs
import com.yarthorn.desktop.Autostart
import com.yarthorn.desktop.ConnState
import com.yarthorn.desktop.GajimImport
import com.yarthorn.desktop.Sounds
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.VERSION
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Правая колонка. */
@Composable
fun InfoPanel(ui: Ui, chat: Chat, modifier: Modifier = Modifier) {
    val c = Tg.colors
    val saved = chat.id == Xmpp.myJid
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Информация"), color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconBtn(Ico.CLOSE, t("Закрыть"), onClick = { ui.toggleInfo() })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val members = Xmpp.groupMembers[chat.id].orEmpty()
            val me = members.firstOrNull { it.jid == Xmpp.myJid }?.affiliation
            val manage = chat.isGroup && (me == "owner" || me == "admin")
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.clip(RoundedCornerShape(20.dp)).clickable(enabled = manage) { chooseFiles(t("Фото группы")).firstOrNull()?.let { Xmpp.setGroupAvatar(chat.id, it) } }.padding(horizontal = 12.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) { Face(chat, 88.dp) }
                if (!saved && (!chat.isGroup || me == "owner")) LinkText(t("Переименовать")) { ui.rename = chat }
            }
            SelectionContainer { MenuInfo(if (chat.isGroup) Ico.PEOPLE else Ico.USER, chat.id, if (chat.isGroup) t("Адрес группы") else t("Адрес XMPP")) }
            if (!saved) {
                MenuRow(Ico.BELL, t("Уведомления"), height = 46.dp, onClick = { Xmpp.setChatMuted(chat.id, !chat.muted) }) { Toggle(!chat.muted) }
                if (!chat.muted) MenuRow(Ico.SOUND, t("Звук"), height = 46.dp, onClick = { ui.sound = chat.id }) { Value(AppSettings.chatSound(chat.id)?.let(Sounds::title) ?: t("как у всех")) }
                MenuRow(Ico.LOCK, t("Шифрование"), height = 46.dp, onClick = { Xmpp.setChatOmemo(chat.id, !chat.omemo) }) { Toggle(chat.omemo) }
                if (chat.omemo && Omemo.supported[chat.id] == false) Hint(
                    if (chat.isGroup) t("Эта группа не подходит для шифрования: нужна закрытая, где участники видят адреса друг друга.")
                    else if (com.yarthorn.messenger.data.AppSettings.plainOk(chat.id)) t("У собеседника нет ключей, сообщения идут открытым текстом") else t("У собеседника нет ключей, сообщения ждут"),
                    Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp),
                )
            }
            if (!saved && !chat.isGroup && chat.omemo) {
                var keys by remember(chat.id) { mutableStateOf(com.yarthorn.messenger.data.KeyWatch.fresh(chat.id).isNotEmpty()) }
                MenuRow(Ico.KEY, t("Ключи шифрования"), height = 46.dp, onClick = { keys = !keys }) { Icon(if (keys) Ico.DOWN else Ico.RIGHT, 16.dp) }
                if (keys) KeysBlock(chat)
            }
            Line()
            if (chat.isGroup) {
                MenuRow(Ico.PLUS, t("Добавить участников"), color = c.accent, height = 46.dp, onClick = { ui.invite = chat.id })
                Column(Modifier.padding(horizontal = 6.dp)) {
                    members.forEach { m ->
                        val removable = manage && m.jid != null && m.jid != Xmpp.myJid && m.affiliation != "owner"
                        val key = m.jid ?: m.nick
                        PersonRow(m.nick, key, if (key == Xmpp.myJid) Xmpp.myAvatar else Xmpp.chat(key)?.contact?.avatar, if (m.online) t("в сети") else t("не в сети"), m.online, size = 36.dp, onClick = {
                            m.jid?.takeIf { it != Xmpp.myJid }?.let { j -> Xmpp.openChatWith(j).onSuccess { ui.open(it) } }
                        }) {
                            Text(when (m.affiliation) { "owner" -> t("владелец"); "admin" -> t("админ"); else -> "" }, color = c.sub, fontSize = 13.sp)
                            if (removable) IconBtn(Ico.CLOSE, t("Исключить %s", m.nick), size = 30.dp) {
                                ui.confirm = Ui.Confirm(t("Исключить %s?", m.nick), t("Человек больше не увидит новые сообщения группы."), t("Исключить")) { Xmpp.removeFromGroup(chat.id, m) }
                            }
                        }
                    }
                }
                Line()
            }
            MenuRow(Ico.SAVE, t("Экспорт истории…"), height = 46.dp, onClick = { ui.export = chat })
            if (!saved) MenuRow(Ico.ARCHIVE, if (chat.archived) t("Вернуть из архива") else t("В архив"), height = 46.dp, onClick = { Xmpp.setChatArchived(chat.id, !chat.archived) })
            PersonActions(ui, chat)
            MenuRow(if (chat.isGroup) Ico.EXIT else Ico.TRASH, if (chat.isGroup) t("Покинуть группу") else t("Удалить чат"), color = c.danger, height = 46.dp, onClick = { ui.askDelete(chat) })
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
fun Line() = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(1.dp).background(Tg.colors.divider))

@Composable
fun Keys(title: String, keys: List<String>, empty: String) {
    val c = Tg.colors
    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = c.sub, fontSize = 13.sp)
        if (keys.isEmpty()) Text(empty, color = c.textPrimary, fontSize = 14.sp)
        keys.forEach { SelectionContainer { Text(it, color = c.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp) } }
    }
}

/** Затемнение и окошко по центру. Клик мимо закрывает. */
@Composable
fun Dialog(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x8C000000)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalField provides if (Tg.colors.isDark) Tg.colors.surface else Tg.colors.field) {
            Column(
                Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth().shadow(18.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(Tg.colors.up)
                    .clickable(remember { MutableInteractionSource() }, null) {},
                content = content,
            )
        }
    }
}

@Composable
fun DialogTitle(text: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Tg.colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconBtn(Ico.CLOSE, t("Закрыть"), onClick = onClose)
    }
}

/** Тихая кнопка: «Отмена» и то, что пока нажимать рано. */
val TONAL = Color.Unspecified
val RED_BUTTON = Color(0xFFC9453F)

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, color: Color = Tg.colors.button, onClick: () -> Unit) {
    val quiet = color == TONAL
    Box(modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(if (quiet) Tg.colors.pill else color).clickable(onClick = onClick).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (quiet) Tg.colors.accent else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Итог переноса из Gajim. */
@Composable
fun NoteDialog(title: String, text: String, onClose: () -> Unit) = Dialog(onClose) {
    DialogTitle(title, onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(text, color = Tg.colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp)
        PrimaryButton(t("Понятно"), Modifier.fillMaxWidth(), onClick = onClose)
    }
}

@Composable
fun NewChatDialog(onClose: () -> Unit, onOpen: (String) -> Unit) = Dialog(onClose) {
    var jid by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    var group by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun go() {
        if (busy) return
        if (!group) { Xmpp.openChatWith(jid).onSuccess { onOpen(it) }.onFailure { error = it.message }; return }
        busy = true
        scope.launch { Xmpp.joinByAddress(jid).onSuccess { onOpen(it) }.onFailure { error = it.message }; busy = false }
    }
    DialogTitle(t("Новый чат"), onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Field(jid, { jid = it; error = null }, if (group) "chat@conference.jabber.de" else "friend@jabber.de", Modifier.fillMaxWidth().focusRequester(focus).onEnter { go() })
        error?.let { Text(it, color = Tg.colors.danger, fontSize = 14.sp) }
        Column(Modifier.clip(RoundedCornerShape(14.dp)).background(fieldColor)) { MenuRow(Ico.PEOPLE, t("Это группа"), height = 50.dp, onClick = { group = !group; error = null }) { Toggle(group) } }
        PrimaryButton(if (busy) t("Вхожу…") else if (group) t("Войти в группу") else t("Написать"), Modifier.fillMaxWidth(), onClick = { go() })
    }
}

fun Modifier.onEnter(f: () -> Unit) = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) { f(); true } else false
}

@Composable
fun LoginScreen() {
    val c = Tg.colors
    var jid by remember { mutableStateOf(Xmpp.myJid) }
    var pass by remember { mutableStateOf("") }
    val busy = Xmpp.state == ConnState.CONNECTING
    var gajim by remember { mutableStateOf<GajimImport.Source?>(null) }
    var history by remember { mutableStateOf(true) }
    var keys by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var signingUp by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        val g = withContext(Dispatchers.IO) { GajimImport.find()?.also { it.accounts } }
        gajim = g
        if (jid.isBlank()) g?.accounts?.singleOrNull()?.let { jid = it }
    }
    // перенос предлагаем, только если в Gajim есть этот самый аккаунт
    val account = jid.trim().lowercase()
    val source = gajim?.takeIf { account in it.accounts }
    val hasKeys = remember(source, account) { source?.keys(account) != null }
    fun go() {
        if (busy || jid.isBlank() || pass.isEmpty()) return
        note = null
        val takeKeys = source != null && hasKeys && keys
        if (takeKeys && GajimImport.isRunning()) { note = t("Сначала закройте Gajim (и в трее тоже), чтобы забрать у него ключи."); return }
        Xmpp.login(jid, pass, source?.takeIf { history || takeKeys }?.let { Xmpp.GajimTransfer(it, history, takeKeys) })
    }
    var copy by remember { mutableStateOf<java.io.File?>(null) }
    var copyPass by remember { mutableStateOf("") }
    var copyKeys by remember { mutableStateOf(false) }
    val copyFocus = remember { FocusRequester() }
    // копия прочитана, но пароль аккаунта не подошёл - дальше обычный вход, переписка из копии ждёт его
    val fromCopy = copy != null && !Xmpp.copyReady
    fun chooseCopy() {
        val f = chooseFiles(t("Резервная копия Yarthorn (.xgb)")).firstOrNull() ?: return
        val owner = com.yarthorn.desktop.PhoneBackup.owner(f)
        note = if (owner == null) t("Это не резервная копия Yarthorn. Нужен файл .xgb.") else null
        if (owner != null) { copy = f; jid = owner; copyPass = "" }
    }
    fun restore() { copy?.takeIf { !busy && copyPass.isNotEmpty() }?.let { note = null; Xmpp.restoreCopy(it, copyPass, copyKeys) } }
    fun chooseGajim() {
        val d = java.awt.FileDialog(null as java.awt.Frame?, t("Файл logs.db из папки Gajim"), java.awt.FileDialog.LOAD)
        d.file = "logs.db"
        d.isVisible = true
        val g = GajimImport.Source(java.io.File(d.directory ?: return))
        if (g.accounts.isEmpty()) { note = t("В этой папке нет данных Gajim."); return }
        gajim = g
        if (account !in g.accounts) jid = g.accounts.first()
    }
    Box(Modifier.fillMaxSize().background(c.base), contentAlignment = Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 400.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).padding(start = 28.dp, end = 28.dp, top = 30.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (signingUp) {
                SignUpForm({ signingUp = false }) { address, p -> signingUp = false; jid = address; pass = p; Xmpp.login(address, p, null) }
                return@Column
            }
            val center = androidx.compose.ui.text.style.TextAlign.Center
            Logo(76.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Wordmark(34.dp)
                Text(t("Войдите в свой XMPP-аккаунт, тот же, что на телефоне"), color = c.sub, fontSize = 14.5.sp, lineHeight = 20.sp, textAlign = center)
            }
            Segments(I18n.LANGUAGES.filter { it.first != "system" }, I18n.current, Modifier.fillMaxWidth()) { AppSettings.updateLanguage(it); if (!fromCopy) focus.requestFocus() }
            copy?.takeIf { fromCopy }?.let { f ->
                Text(t("Копия: %s", f.name) + "\n" + jid, color = c.accent, fontSize = 14.sp, lineHeight = 19.sp, textAlign = center)
                Field(copyPass, { copyPass = it }, t("Пароль копии"), Modifier.fillMaxWidth().focusRequester(copyFocus).onEnter { restore() }, password = true, enabled = !busy, ico = Ico.LOCK)
                LaunchedEffect(f) { copyFocus.requestFocus() }
                Card {
                    MenuRow(Ico.KEY, t("Перенести ключи OMEMO"), height = 48.dp, onClick = { if (!busy) copyKeys = !copyKeys }) { Toggle(copyKeys) }
                    if (!copyKeys) Hint(t("Компьютер станет новым устройством, старое можно оставить."), Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp))
                }
                if (copyKeys) Warning(t("Компьютер займёт место устройства, где сделана копия. Пользоваться там этим аккаунтом больше нельзя: шифрование сломается."))
            }
            if (!fromCopy) Field(jid, { jid = it }, t("Адрес: user@jabber.de"), Modifier.fillMaxWidth().focusRequester(focus).onEnter { go() }, enabled = !busy, ico = Ico.USER)
            if (!fromCopy) Field(pass, { pass = it }, t("Пароль"), Modifier.fillMaxWidth().onEnter { go() }, password = true, enabled = !busy, ico = Ico.LOCK)
            if (source != null && !fromCopy) Card {
                Text(t("Есть данные этого аккаунта в Gajim"), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 4.dp))
                if (source.logs != null) MenuRow(Ico.CHATS, t("Перенести историю"), height = 46.dp, onClick = { history = !history }) { Toggle(history) }
                if (hasKeys) {
                    MenuRow(Ico.KEY, t("Перенести ключи OMEMO"), height = 46.dp, onClick = { keys = !keys }) { Toggle(keys) }
                    Hint(
                        if (keys) t("Компьютер займёт место Gajim. После входа Gajim с этим аккаунтом запускать нельзя.")
                        else t("Компьютер станет новым устройством, Gajim можно оставить."),
                        Modifier.padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 10.dp),
                    )
                }
            }
            (note ?: Xmpp.lastError)?.let { Text(it, color = c.danger, fontSize = 14.sp, lineHeight = 19.sp) }
            if (busy) PrimaryButton(t("Подключаюсь… Отменить"), Modifier.fillMaxWidth(), TONAL) { Xmpp.cancelLogin() }
            else if (fromCopy) {
                PrimaryButton(t("Восстановить и войти"), Modifier.fillMaxWidth(), onClick = { restore() })
                LinkText(t("Войти без копии")) { copy = null; note = null; Xmpp.lastError = null }
            } else PrimaryButton(t("Войти"), Modifier.fillMaxWidth(), onClick = { go() })
            if (!fromCopy) {
                val others = gajim?.accounts.orEmpty()
                if (source == null && others.isNotEmpty() && !busy) Card {
                    Text(t("Аккаунты в Gajim (выберите, чтобы перенести)"), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 4.dp))
                    others.take(4).forEach { a -> MenuRow(Ico.USER, a, height = 46.dp, onClick = { jid = a }) }
                }
                if (source == null) Hint(t("Компьютер станет отдельным устройством OMEMO. Зашифрованные сообщения, отправленные до входа, здесь прочитать нельзя."))
                // хранилище паролей не открылось, а переписка прежнего аккаунта на месте: новый поверх неё не заводим
                if (!busy && com.yarthorn.desktop.Account.jid == null) LinkText(t("Создать аккаунт")) { note = null; Xmpp.lastError = null; signingUp = true }
                if (!busy) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinkText(t("Из копии .xgb…")) { chooseCopy() }
                    if (source == null && others.isEmpty()) LinkText(t("Из Gajim…")) { chooseGajim() }
                }
            }
        }
    }
}
