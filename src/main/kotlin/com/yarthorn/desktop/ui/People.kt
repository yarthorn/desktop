package com.yarthorn.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import com.yarthorn.messenger.data.Blocked
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.SignUp
import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.theme.Tg

/** Строка «Запросы» над списком чатов: незнакомые, которые написали или зовут в группу. */
@Composable
fun RequestsRow(count: Int, compact: Boolean, onClick: () -> Unit) {
    val c = Tg.colors
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start,
    ) {
        Box(Modifier.width(46.dp), contentAlignment = Alignment.Center) { Icon(Ico.USER, 20.dp, c.accent) }
        if (compact) return@Row
        Text(t("Запросы"), color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 14.dp))
        Badge(count, false)
    }
}

/** Спросить и заблокировать. */
fun Ui.askBlock(chat: Chat) {
    confirm = Ui.Confirm(
        t("Заблокировать «%s»?", chat.contact.name),
        if (chat.isGroup) t("Приглашения в эту группу больше не придут.") else t("Этот человек не сможет писать и звонить вам и не увидит, что вы в сети. Действует на всех ваших устройствах."),
        t("Заблокировать"),
    ) { Xmpp.setBlocked(chat.id, true) }
}

/** Вместо поля ввода, пока запрос не принят. */
@Composable
fun RequestBar(ui: Ui, chat: Chat) {
    val c = Tg.colors
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().background(c.field, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Text(if (chat.isGroup) t("Приглашение в группу от незнакомого") else t("Этого человека нет в ваших контактах"), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            if (chat.isGroup) t("Пока вы не вступите, участники вас не увидят.") else t("Прочитали вы или нет, не видно, пока вы не примете запрос."),
            color = c.sub, fontSize = 13.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PrimaryButton(if (chat.isGroup) t("Вступить") else t("Принять")) { Xmpp.acceptRequest(chat.id) }
            LinkText(t("Удалить")) { ui.open(null); Xmpp.declineRequest(chat.id) }
            LinkText(t("Заблокировать"), color = c.danger) { ui.askBlock(chat) }
        }
    }
}

/** Вместо поля ввода, если человек заблокирован. */
@Composable
fun BlockedBar(jid: String) {
    val c = Tg.colors
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().background(c.field, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(t("Вы заблокировали этого человека"), color = c.sub, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        LinkText(t("Разблокировать")) { Xmpp.setBlocked(jid, false) }
    }
}

/** В контакты, из контактов, заблокировать: в карточке контакта и в информации о чате. */
@Composable
fun PersonActions(ui: Ui, chat: Chat) {
    if (chat.isGroup || chat.request || chat.id == Xmpp.myJid) return
    val c = Tg.colors
    val blocked = chat.id in Blocked
    if (chat.isContact) MenuRow(Ico.USER, t("Удалить контакт"), color = c.danger, height = 46.dp, onClick = { ui.dropContact = chat })
    else MenuRow(Ico.PLUS, t("Добавить в контакты"), height = 46.dp, onClick = { Xmpp.addContact(chat.id) })
    MenuRow(Ico.BAN, if (blocked) t("Разблокировать") else t("Заблокировать"), color = if (blocked) c.textPrimary else c.danger, height = 46.dp, onClick = { if (blocked) Xmpp.setBlocked(chat.id, false) else ui.askBlock(chat) })
}

/** Удалить контакт: вместе с перепиской или без неё. */
@Composable
fun DeleteContactDialog(chat: Chat, onClose: () -> Unit) = Dialog(onClose) {
    DialogTitle(t("Удалить контакт?"), onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t("%s исчезнет из контактов на всех ваших устройствах и больше не увидит, когда вы в сети.", chat.contact.name), color = Tg.colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp)
        Spacer(Modifier.height(4.dp))
        PrimaryButton(t("Удалить вместе с перепиской"), Modifier.fillMaxWidth(), RED_BUTTON) { onClose(); Xmpp.deleteChat(chat.id) }
        PrimaryButton(t("Оставить переписку"), Modifier.fillMaxWidth(), TONAL) { onClose(); Xmpp.removeContact(chat.id) }
    }
}

/** Заблокированные, в настройках защиты. */
@Composable
fun BlockedSection() {
    Text(t("Заблокированные"), color = Tg.colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
    if (Blocked.list.isEmpty()) Hint(t("Здесь пусто. Заблокировать можно в профиле человека."), Modifier.padding(horizontal = 6.dp))
    else Card {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Blocked.list.toList().forEach { jid ->
                val contact = Xmpp.chat(jid)?.contact
                PersonRow(contact?.name ?: jid.substringBefore('@'), jid, contact?.avatar, jid, size = 38.dp, onClick = {}) { LinkText(t("Разблокировать")) { Xmpp.setBlocked(jid, false) } }
            }
        }
    }
}

/** Новый аккаунт на выбранном сервере. [onCreated] - адрес и пароль: дальше обычный вход. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignUpForm(onBack: () -> Unit, onCreated: (String, String) -> Unit) {
    val c = Tg.colors
    val uri = LocalUriHandler.current
    var server by remember { mutableStateOf(SignUp.servers.first()) }
    var picked by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val answers = remember(SignUp.picture) { mutableStateMapOf<String, String>() }
    var created by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(created) { created?.let { onCreated(it, password) } }
    fun pick(s: String) { server = s; picked = true; SignUp.reset() }
    // свежий список пришёл, а человек сервер ещё не выбирал
    LaunchedEffect(Unit) { SignUp.loadServers() }
    LaunchedEffect(SignUp.servers) { if (!picked && !SignUp.busy && server !in SignUp.servers) server = SignUp.servers.first() }
    val wide = Modifier.fillMaxWidth()
    val busy = SignUp.busy
    fun go() { if (!busy && SignUp.site == null && name.isNotBlank() && password.isNotEmpty()) SignUp.create(server, name, password, answers.toMap()) { created = it } }

    Text(t("Новый аккаунт"), color = c.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    Text(t("Сервер хранит аккаунт, писать можно людям на любом другом. Все эти бесплатные."), color = c.sub, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
    FlowRow(wide, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        SignUp.servers.forEach { s ->
            val on = s == server.trim().lowercase()
            Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (on) c.pill else c.field).clickable(enabled = !busy) { pick(s) }.padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                Text(s, color = if (on) c.accent else c.sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    Field(server, { pick(it.trim()) }, t("Сервер"), wide.onEnter { go() }, enabled = !busy, ico = Ico.GLOBE)
    Field(name, { name = it.trim(); SignUp.error = null }, t("Имя латинскими буквами"), wide.onEnter { go() }, enabled = !busy, ico = Ico.USER)
    if (name.isNotEmpty()) Text(t("Ваш адрес: %s", name.lowercase() + "@" + server.lowercase()), color = c.sub, fontSize = 13.5.sp)
    Field(password, { password = it; SignUp.error = null }, t("Пароль"), wide.onEnter { go() }, enabled = !busy, ico = Ico.LOCK)
    Row {
        LinkText(t("Придумать пароль")) { if (!busy) password = SignUp.newPassword() }
        if (password.isNotEmpty()) LinkText(t("Скопировать")) { copyToClipboard(password, t("Скопировано")) }
    }
    Text(t("Сохраните пароль. Если его забыть, вернуть аккаунт нельзя."), color = c.danger, fontSize = 13.5.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
    SignUp.picture?.let { bytes ->
        val bmp = remember(bytes) { runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
        if (bmp != null) Image(bmp, t("Код с картинки"), wide.height(100.dp).clip(RoundedCornerShape(14.dp)).background(Color.White), contentScale = ContentScale.Fit)
    }
    SignUp.asks.orEmpty().forEach { a -> Field(answers[a.key].orEmpty(), { answers[a.key] = it }, a.label, wide.onEnter { go() }, enabled = !busy) }
    SignUp.error?.let { Text(it, color = c.danger, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center) }
    val site = SignUp.site
    if (site != null) {
        Text(t("Этот сервер регистрирует только на своём сайте. Создайте аккаунт там и вернитесь, чтобы войти."), color = c.textPrimary, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
        PrimaryButton(t("Открыть сайт"), wide) { runCatching { uri.openUri(site) } }
    } else if (busy) PrimaryButton(t("Подключаюсь… Отменить"), wide, TONAL) { SignUp.reset() }
    else PrimaryButton(t("Создать аккаунт"), wide, if (name.isNotEmpty() && password.isNotEmpty()) c.button else TONAL) { go() }
    LinkText(t("У меня уже есть аккаунт")) { SignUp.reset(); onBack() }
}
