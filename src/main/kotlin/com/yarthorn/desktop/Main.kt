package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.messenger.ui.theme.YarthornTheme
import com.yarthorn.desktop.ui.*
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.JOptionPane

const val VERSION = "1.2.1"

fun main(args: Array<String>) {
    loadSystemCpp()
    if (!AppDirs.lockSingleInstance()) {
        JOptionPane.showMessageDialog(null, t("Yarthorn уже запущен. Поищите значок в трее возле часов."), "Yarthorn", JOptionPane.INFORMATION_MESSAGE)
        return
    }
    if (System.getProperty("yarthorn.console") == null) AppDirs.logToFile()
    Xmpp.init()
    application {
        val ui = remember { Ui() }
        val icon = painterResource("icon.png")
        // при автозапуске - сразу в трей, без окна
        var visible by remember { mutableStateOf("--hidden" !in args || !isTraySupported) }
        val window = remember {
            WindowState(size = DpSize((AppSettings.get("winW")?.toIntOrNull() ?: 1100).dp, (AppSettings.get("winH")?.toIntOrNull() ?: 740).dp))
        }
        val quit = {
            CallManager.hangup()
            Xmpp.shutdown()
            exitApplication()
        }
        val unread = Xmpp.chats.filter { !it.muted && !it.request }.sumOf { it.unread }
        val show = { visible = true; window.isMinimized = false; ui.toFront() }
        LaunchedEffect(unread) { Notifier.badge(unread) }
        LaunchedEffect(Unit) {
            Notifier.openChat = { if (!Lock.on && it.isNotEmpty()) ui.open(it); show() }
            Xmpp.onNotify = Notifier::show
        }
        LaunchedEffect(Unit) {
            Lock.onChange = { ui.hideMenus(); Xmpp.updateActive() }
            Lock.watch()
            while (true) { delay(3_000); Lock.tick() }
        }
        LaunchedEffect(visible, window.isMinimized, CallManager.call != null) {
            Xmpp.updateClientState((visible && !window.isMinimized) || CallManager.call != null)
        }
        NotifyWindow()
        CallWindow(icon)
        if (isTraySupported) {
            val tray = rememberTrayState()
            Tray(
                remember(unread) { Notifier.trayIcon(unread) }, tray, tooltip = if (unread > 0) t("Yarthorn, непрочитанных: %s", unread) else "Yarthorn",
                onAction = show,
                menu = {
                    Item(t("Открыть Yarthorn"), onClick = show)
                    if (Lock.enabled && !Lock.on && Xmpp.hasAccount) Item(t("Заблокировать программу"), onClick = Lock::lock)
                    Item(t("Выйти"), onClick = quit)
                },
            )
            LaunchedEffect(Unit) { Notifier.system = { title, text -> tray.sendNotification(Notification(title, text)) } }
        }
        Window(
            onCloseRequest = { if (AppSettings.closeToTray && isTraySupported) visible = false else quit() },
            state = window, visible = visible, icon = icon, title = if (unread > 0) "($unread) Yarthorn" else "Yarthorn", onPreviewKeyEvent = ui::onKey,
        ) {
            DisposableEffect(Unit) {
                this@Window.window.minimumSize = Dimension(380, 480)
                Notifier.window = this@Window.window
                ui.toFront = { this@Window.window.toFront(); this@Window.window.requestFocus() }
                val l = object : WindowFocusListener {
                    override fun windowGainedFocus(e: WindowEvent?) { Xmpp.updateFocused(true); if (Lock.on) Notifier.clear(null) else Xmpp.openChat?.let(Notifier::clear) }
                    override fun windowLostFocus(e: WindowEvent?) { Xmpp.updateFocused(false) }
                }
                this@Window.window.addWindowFocusListener(l)
                onDispose { this@Window.window.removeWindowFocusListener(l) }
            }
            LaunchedEffect(window.size) {
                delay(500)
                AppSettings.put("winW", window.size.width.value.toInt().toString())
                AppSettings.put("winH", window.size.height.value.toInt().toString())
            }
            YarthornTheme(dark = AppSettings.dark ?: isSystemInDarkTheme()) {
                if (!Xmpp.hasAccount) LoginScreen() else if (Lock.on) LockScreen() else MainWindow(ui)
            }
        }
    }
}

/** Что открыто в окне. */
class Ui {
    var info by mutableStateOf(AppSettings.get("info") == "true")
    /** Вкладка слева. Чат открыт и на других вкладках, просто его не видно. */
    var tab by mutableStateOf(Tab.CHATS)
        private set
    /** Раздел настроек; контакт; запись о звонке. */
    var section by mutableStateOf<Section?>(null)
    var person by mutableStateOf<String?>(null)
    var callPick by mutableStateOf<Long?>(null)

    fun show(t: Tab) {
        // повторное нажатие на «Чаты» возвращает из архива
        if (t == Tab.CHATS && tab == t) archive = false
        tab = t
        Xmpp.chatShown = t == Tab.CHATS
    }
    var newChat by mutableStateOf(false)
    var query by mutableStateOf("")
    var mode by mutableStateOf(ComposeMode())
    var popup by mutableStateOf<Popup?>(null)
    val searchFocus = FocusRequester()

    var archive by mutableStateOf(false)
    /** В списке показаны запросы от незнакомых. */
    var requests by mutableStateOf(false)
    /** Кого собираемся убрать из контактов. */
    var dropContact by mutableStateOf<Chat?>(null)
    var newGroup by mutableStateOf(false)
    /** Поиск внутри открытого чата. */
    var chatSearch by mutableStateOf(false)
    var chatQuery by mutableStateOf("")
    /** Картинка или видео во всё окно: id сообщения. */
    var viewer by mutableStateOf<Long?>(null)
    /** Файлы, которые собираемся отправить. */
    var attach by mutableStateOf<List<java.io.File>?>(null)
    /** Пересылаем: откуда и что. */
    var forward by mutableStateOf<Pair<String, List<Message>>?>(null)
    var invite by mutableStateOf<String?>(null)
    var rename by mutableStateOf<Chat?>(null)
    /** Выбор звука: чат или пусто - общий. */
    var sound by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    /** Экспорт чата; копия всего аккаунта. */
    var export by mutableStateOf<Chat?>(null)
    var backup by mutableStateOf(false)
    /** Задать, сменить или выключить код-пароль. */
    var code by mutableStateOf<CodeAsk?>(null)
    val selected = mutableStateListOf<Long>()
    /** К какому сообщению прокрутить; список сбросит, когда дойдёт. */
    var jump by mutableStateOf<Long?>(null)
    /** Откуда переходили по ответам: кнопка «вниз» сначала возвращает туда. */
    val returnTo = mutableStateListOf<Long>()
    var focusInput: () -> Unit = {}

    class Confirm(val title: String, val text: String, val yes: String, val action: () -> Unit)

    fun jumpTo(id: Long, from: Long? = null) {
        if (from != null) returnTo.add(from)
        jump = id
    }

    fun openAt(chatId: String, id: Long) {
        open(chatId)
        jump = id
    }

    fun toggleSelect(id: Long) { if (!selected.remove(id)) selected.add(id) }

    fun askDelete(chat: Chat) {
        confirm = if (chat.isGroup) Confirm(t("Покинуть «%s»?", chat.contact.name), t("Переписка группы сотрётся с этого компьютера. Вернуться можно по приглашению."), t("Покинуть")) { Xmpp.deleteChat(chat.id) }
        else Confirm(t("Удалить чат «%s»?", titleOf(chat)), t("Переписка сотрётся с этого компьютера") + (if (chat.id == Xmpp.myJid) "." else t(", а контакт удалится из списка, в том числе на телефоне.")) + t(" У собеседника и на телефоне сообщения останутся."), t("Удалить")) { Xmpp.deleteChat(chat.id) }
    }
    var toFront: () -> Unit = {}

    sealed class Popup(val at: Offset) {
        class OnMessage(val m: Message, at: Offset, val selected: String = "") : Popup(at)
        class OnChat(val chat: Chat, at: Offset) : Popup(at)
        class OnNew(at: Offset) : Popup(at)
        class OnSend(at: Offset, val silent: () -> Unit) : Popup(at)
    }

    fun open(id: String?) {
        mode = ComposeMode()
        query = ""
        chatSearch = false
        chatQuery = ""
        viewer = null
        jump = null
        selected.clear()
        returnTo.clear()
        show(Tab.CHATS)
        Notifier.clear(id)
        Xmpp.open(id)
    }

    /** Закрылись или открылись: меню и окошки не оставляем. */
    fun hideMenus() {
        popup = null; code = null; viewer = null; backup = false; export = null
    }

    fun toggleInfo() {
        info = !info
        AppSettings.put("info", info.toString())
    }

    fun onKey(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown || !Xmpp.hasAccount || Lock.on) return false
        if (e.isCtrlPressed && e.key == Key.L) { if (Lock.enabled) Lock.lock() else code = CodeAsk.SET; return true }
        val dialog = newChat || newGroup || attach != null || forward != null || invite != null || rename != null || sound != null || confirm != null || dropContact != null || export != null || backup || code != null
        // стрелки в просмотре; буквы - в поле ввода, даже если курсор не там (например, после выделения текста)
        val v = viewer
        if (v != null && tab == Tab.CHATS && Xmpp.openChat != null && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) {
            val all = gallery(Xmpp.messages(Xmpp.openChat!!))
            all.getOrNull(all.indexOfFirst { it.id == v } + if (e.key == Key.DirectionLeft) -1 else 1)?.let { viewer = it.id }
            return true
        }
        val typed = e.utf16CodePoint.let { it >= 32 && it != 127 && it < 0xE000 }
        if (v == null && !dialog && tab == Tab.CHATS && popup == null && !Typing.on && ((typed && !e.isCtrlPressed) || (e.isCtrlPressed && e.key == Key.V))) focusInput()
        return when {
            e.isCtrlPressed && e.key == Key.C && selected.isNotEmpty() && Xmpp.openChat != null -> {
                val list = Xmpp.messages(Xmpp.openChat!!).filter { it.id in selected && it.file == null }
                selected.clear()
                copyToClipboard(list.joinToString("\n") { it.text }, t("Скопировано"))
                true
            }
            e.key == Key.Escape && popup != null -> { popup = null; true }
            e.key == Key.Escape && dialog -> {
                newChat = false; newGroup = false
                attach = null; forward = null; invite = null; rename = null; sound = null; confirm = null; dropContact = null; export = null; backup = false; code = null
                true
            }
            e.key == Key.Escape && tab != Tab.CHATS -> { show(Tab.CHATS); true }
            e.key == Key.Escape && v != null -> { viewer = null; true }
            e.key == Key.Escape && selected.isNotEmpty() -> { selected.clear(); true }
            e.key == Key.Escape && chatSearch -> { chatSearch = false; focusInput(); true }
            e.key == Key.Escape && (archive || requests) && query.isEmpty() && Xmpp.openChat == null -> { archive = false; requests = false; true }
            e.key == Key.Escape && query.isNotEmpty() -> { query = ""; true }
            // ответ и правку отменяет само поле ввода, а «пустой» Esc закрывает чат
            e.key == Key.Escape && mode.reply == null && mode.edit == null && Xmpp.openChat != null -> { open(null); true }
            // в открытом чате ищем по нему, с Shift или без чата - по всем
            e.isCtrlPressed && e.key == Key.F && !e.isShiftPressed && Xmpp.openChat != null && tab == Tab.CHATS -> { chatSearch = true; true }
            e.isCtrlPressed && e.key == Key.F -> { show(Tab.CHATS); runCatching { searchFocus.requestFocus() }; true }
            e.isCtrlPressed && e.key == Key.N -> { newChat = true; true }
            e.isCtrlPressed && e.key == Key.Tab -> { step(if (e.isShiftPressed) -1 else 1); true }
            else -> false
        }
    }

    private fun step(d: Int) {
        val list = Xmpp.chats.filter { !it.archived && !it.request }
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == Xmpp.openChat }
        open(list[Math.floorMod(if (i < 0) 0 else i + d, list.size)].id)
    }
}

@Composable
fun MainWindow(ui: Ui) {
    val c = Tg.colors
    var listWidth by remember { mutableStateOf((AppSettings.get("listW")?.toIntOrNull() ?: 330).dp) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(c.base)) {
        val w = maxWidth
        val h = maxHeight
        val single = w < 560.dp
        val compact = !single && w < 780.dp
        val chat = Xmpp.openChat?.let { Xmpp.chat(it) }
        val pick = { id: String ->
            if (id.startsWith("new:")) Xmpp.openChatWith(id.removePrefix("new:")).onSuccess { ui.open(it) }.onFailure { Xmpp.showToast(it.message.orEmpty()) }
            else ui.open(id)
            Unit
        }
        val listW = listWidth.coerceAtMost(w * 0.4f)
        val wideInfo = w >= 1000.dp
        @Composable fun chats(modifier: Modifier) = ChatList(ui, compact, pick, { ch, at -> ui.popup = Ui.Popup.OnChat(ch, at) }, modifier)
        @Composable fun content() {
            when (ui.tab) {
                Tab.CONTACTS -> ContactsTab(ui, single, listW)
                Tab.CALLS -> CallsTab(ui, single, listW)
                Tab.SETTINGS -> SettingsTab(ui, single, listW.coerceAtMost(330.dp))
                Tab.CHATS -> if (single) Panel(Modifier.fillMaxSize()) {
                    if (chat == null) chats(Modifier.fillMaxSize()) else ChatPane(ui, chat, { ui.open(null) }, Modifier.fillMaxSize())
                } else Row(Modifier.fillMaxSize()) {
                    Panel(Modifier.width(if (compact) 74.dp else listW).fillMaxHeight()) { chats(Modifier.fillMaxSize()) }
                    // промежуток между панелями: за него можно тянуть
                    Box(
                        Modifier.width(8.dp).fillMaxHeight()
                            .pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.E_RESIZE_CURSOR)))
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures(onDragEnd = { AppSettings.put("listW", listWidth.value.toInt().toString()) }) { _, dx ->
                                    listWidth = (listWidth + with(density) { dx.toDp() }).coerceIn(240.dp, 480.dp)
                                }
                            },
                    )
                    Panel(Modifier.weight(1f).fillMaxHeight()) {
                        if (chat != null) ChatPane(ui, chat, null, Modifier.fillMaxSize()) else Empty(t("Выберите, кому хотели бы написать"))
                    }
                    if (chat != null && ui.info && wideInfo) Panel(Modifier.padding(start = 8.dp).width(300.dp).fillMaxHeight()) { InfoPanel(ui, chat, Modifier.fillMaxSize()) }
                }
            }
        }
        if (single) Column(Modifier.fillMaxSize()) {
            // внутри чата вкладки не нужны: место отдаём переписке
            val inside = ui.tab == Tab.CHATS && chat != null
            Box(Modifier.weight(1f).padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = if (inside) 6.dp else 0.dp)) { content() }
            if (!inside) BottomTabs(ui)
        } else Row(Modifier.fillMaxSize()) {
            Rail(ui)
            Box(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 10.dp)) { content() }
        }
        // окно узкое - информация поверх чата
        if (ui.tab == Tab.CHATS && chat != null && ui.info && !wideInfo) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().background(Color(0x73000000)).plainClick { ui.toggleInfo() })
            Column(Modifier.width(minOf(w, 320.dp)).fillMaxHeight().background(c.surface)) { InfoPanel(ui, chat, Modifier.fillMaxSize()) }
        }
        ui.popup?.let { PopupMenu(ui, it, w, h) }
        if (chat != null) ui.viewer?.let { Viewer(ui, chat, it) }
        if (chat != null) ui.attach?.let { AttachDialog(ui, chat, it) }
        ui.forward?.let { (from, list) -> ForwardDialog(ui, from, list) }
        if (ui.newGroup) NewGroupDialog(ui)
        ui.invite?.let { InviteDialog(ui, it) }
        ui.rename?.let { RenameDialog(it) { ui.rename = null } }
        if (ui.newChat) NewChatDialog({ ui.newChat = false }) { ui.newChat = false; ui.open(it) }

        ui.export?.let { ExportDialog(it) { ui.export = null } }
        if (ui.backup) BackupDialog { ui.backup = false }
        ui.code?.let { CodeDialog(it) { ui.code = null } }
        ui.dropContact?.let { DeleteContactDialog(it) { ui.dropContact = null } }
        ui.confirm?.let { ConfirmDialog(it) { ui.confirm = null } }
        ui.sound?.let { SoundDialog(it) { ui.sound = null } }
        Xmpp.transferResult?.let { text -> NoteDialog(t("Перенос данных"), text) { Xmpp.transferResult = null } }
        Xmpp.toast?.let { t ->
            LaunchedEffect(t) { delay(4_000); if (Xmpp.toast == t) Xmpp.toast = null }
            Text(t, color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp, start = 16.dp, end = 16.dp).background(Color(0xF0323539), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun Modifier.plainClick(f: () -> Unit) = clickable(remember { MutableInteractionSource() }, null, onClick = f)

private val REACTIONS = com.yarthorn.messenger.ui.components.POPULAR_REACTIONS.take(6)

@Composable
private fun PopupMenu(ui: Ui, p: Ui.Popup, w: Dp, h: Dp) {
    val c = Tg.colors
    val clip = LocalClipboardManager.current
    val red = c.danger
    val m = (p as? Ui.Popup.OnMessage)?.m
    val rows = when (p) {
        is Ui.Popup.OnChat -> 5
        is Ui.Popup.OnNew -> 3
        is Ui.Popup.OnSend -> 1
        is Ui.Popup.OnMessage -> 10
    }
    var allReactions by remember(p) { mutableStateOf(false) }
    // меню целиком внутри окна
    val height = if (allReactions) 356.dp else (rows * 40 + 12 + if (m != null) 53 else 0).dp
    val width = if (allReactions) 390.dp else 276.dp
    val (x, y) = with(LocalDensity.current) { p.at.x.toDp() to p.at.y.toDp() }
    Box(Modifier.fillMaxSize().plainClick { ui.popup = null }) {
        Column(
            Modifier.offset(x.coerceAtMost(w - width - 8.dp).coerceAtLeast(4.dp), y.coerceAtMost(h - height - 8.dp).coerceAtLeast(4.dp))
                .width(width).shadow(14.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(c.up).plainClick {},
        ) {
            fun close(f: () -> Unit) = { ui.popup = null; f() }
            when (p) {
                is Ui.Popup.OnChat -> Column(Modifier.padding(vertical = 6.dp)) {
                    val ch = Xmpp.chat(p.chat.id) ?: p.chat
                    if (ch.request) {
                        MenuRow(Ico.CHECK, if (ch.isGroup) t("Вступить") else t("Принять"), onClick = close { Xmpp.acceptRequest(ch.id) })
                        MenuRow(Ico.TRASH, t("Удалить"), onClick = close { Xmpp.declineRequest(ch.id) })
                        MenuRow(Ico.BAN, t("Заблокировать"), color = red, onClick = close { ui.askBlock(ch) })
                        return@Column
                    }
                    MenuRow(Ico.PIN, if (ch.pinned) t("Открепить") else t("Закрепить"), onClick = close { Xmpp.setChatPinned(ch.id, !ch.pinned) })
                    MenuRow(Ico.MUTE, if (ch.muted) t("Включить звук") else t("Без звука"), onClick = close { Xmpp.setChatMuted(ch.id, !ch.muted) })
                    MenuRow(Ico.ARCHIVE, if (ch.archived) t("Вернуть из архива") else t("В архив"), onClick = close { Xmpp.setChatArchived(ch.id, !ch.archived) })
                    MenuRow(Ico.SAVE, t("Экспорт истории…"), onClick = close { ui.export = ch })
                    MenuRow(Ico.TRASH, if (ch.isGroup) t("Покинуть группу") else t("Удалить чат"), color = red, onClick = close { ui.askDelete(ch) })
                }
                is Ui.Popup.OnSend -> Column(Modifier.padding(vertical = 6.dp)) {
                    MenuRow(Ico.MUTE, t("Без звука"), onClick = close { p.silent() }) { Text("Ctrl+Enter", color = c.sub, fontSize = 13.sp) }
                }
                is Ui.Popup.OnNew -> Column(Modifier.padding(vertical = 6.dp)) {
                    MenuRow(Ico.CHATS, t("Новый чат"), onClick = close { ui.newChat = true })
                    MenuRow(Ico.PEOPLE, t("Новая группа"), onClick = close { ui.newGroup = true })
                    MenuRow(Ico.BOOKMARK, t("Избранное"), onClick = close { ui.open(Xmpp.openSaved()) })
                }
                is Ui.Popup.OnMessage -> {
                    val chatId = Xmpp.openChat ?: return@Column
                    val msg = p.m
                    if (allReactions) {
                        EmojiGrid(280.dp, popular = true) { ui.popup = null; Xmpp.toggleReaction(chatId, msg, it) }
                        return@Column
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        REACTIONS.forEach { e ->
                            Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = close { Xmpp.toggleReaction(chatId, msg, e) }), contentAlignment = Alignment.Center) { Text(e, fontSize = 21.sp, fontFamily = EmojiFont) }
                        }
                        IconBtn(Ico.DOWN, t("Все реакции"), size = 38.dp) { allReactions = true }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
                    Column(Modifier.padding(vertical = 6.dp)) {
                        // в открытом меню строка меняется сама, когда прочитают
                        val now = Xmpp.messages(chatId).firstOrNull { it.id == msg.id } ?: msg
                        if (chatId != Xmpp.myJid && Xmpp.chat(chatId)?.isGroup != true) now.statusNote?.let {
                            Text(it, color = c.sub, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp))
                        }
                        MenuRow(Ico.REPLY, t("Ответить"), onClick = close { ui.mode = ComposeMode(reply = msg) })
                        if (msg.outgoing && msg.file == null && !msg.isCall) MenuRow(Ico.EDIT, t("Изменить"), onClick = close { ui.mode = ComposeMode(edit = msg) }) { Text("↑", color = c.sub, fontSize = 13.sp) }
                        if (p.selected.isNotEmpty()) MenuRow(Ico.COPY, t("Копировать выделенное"), onClick = close { copyToClipboard(p.selected, t("Скопировано")) })
                        if (msg.file == null) MenuRow(Ico.COPY, t("Копировать текст"), onClick = close { clip.setText(AnnotatedString(msg.text)) })
                        else MenuRow(Ico.SAVE, t("Сохранить в «Загрузки»"), onClick = close { Xmpp.download(chatId, msg) })
                        if (msg.file?.isImage == true) MenuRow(Ico.STICKER, t("В стикеры"), onClick = close { Xmpp.addSticker(chatId, msg) })
                        if (!msg.isCall) MenuRow(Ico.FORWARD, t("Переслать"), onClick = close { ui.forward = chatId to listOf(msg) })
                        MenuRow(Ico.PIN, if (msg.pinned) t("Открепить") else t("Закрепить"), onClick = close { Xmpp.pinMessage(chatId, msg, !msg.pinned) })
                        MenuRow(Ico.SELECT, t("Выбрать"), onClick = close { ui.toggleSelect(msg.id) })
                        MenuRow(Ico.TRASH, t("Удалить у меня"), color = red, onClick = close { Xmpp.deleteMessage(chatId, msg, false) })
                        if (msg.outgoing) MenuRow(Ico.TRASH, t("Удалить у всех"), color = red, onClick = close { Xmpp.deleteMessage(chatId, msg, true) })
                    }
                }
            }
        }
    }
}
