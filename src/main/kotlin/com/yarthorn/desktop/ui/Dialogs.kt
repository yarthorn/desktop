package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.Sounds
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.launch

@Composable
fun ConfirmDialog(q: Ui.Confirm, onClose: () -> Unit) = Dialog(onClose) {
    DialogTitle(q.title, onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(q.text, color = Tg.colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(q.yes, Modifier.weight(1f), RED_BUTTON) { onClose(); q.action() }
            PrimaryButton(t("Отмена"), Modifier.weight(1f), TONAL, onClose)
        }
    }
}

@Composable
private fun ChatPick(chat: Chat, chosen: Boolean?, onClick: () -> Unit) {
    val c = Tg.colors
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(chat.contact.name, 42.dp, chat.id, chat.contact.avatar, chat.id == Xmpp.myJid)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(titleOf(chat), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(chat.id, color = c.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (chosen != null) Tick(chosen)
    }
}

@Composable
fun ForwardDialog(ui: Ui, from: String, list: List<com.yarthorn.messenger.data.Message>) = Dialog({ ui.forward = null }) {
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val saved = remember { Xmpp.chat(Xmpp.myJid) }
    val shown = (listOfNotNull(saved) + Xmpp.chats.filter { it.id != Xmpp.myJid && !it.request }).filter { titleOf(it).contains(q.trim(), true) || it.id.contains(q.trim(), true) }
    fun go(to: Chat) {
        ui.forward = null
        ui.selected.clear()
        Xmpp.forward(to.id, from, list)
        ui.open(to.id)
    }
    DialogTitle(if (list.size == 1) t("Переслать") else t("Переслать сообщений: %s", list.size)) { ui.forward = null }
    Field(q, { q = it }, t("Кому"), Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).focusRequester(focus).onEnter { shown.firstOrNull()?.let(::go) })
    LazyColumn(Modifier.heightIn(max = 380.dp).padding(bottom = 12.dp)) { items(shown, key = { it.id }) { ch -> ChatPick(ch, null) { go(ch) } } }
}

/** Люди для группы: из контактов или по адресу. */
@Composable
private fun PeoplePicker(chosen: MutableList<String>, except: Set<String>) {
    var q by remember { mutableStateOf("") }
    val t = q.trim()
    val people = Xmpp.chats.filter { !it.isGroup && !it.request && it.id != Xmpp.myJid && it.id !in except && (it.contact.name.contains(t, true) || it.id.contains(t, true)) }.sortedBy { it.contact.name.lowercase() }
    fun toggle(id: String) { if (!chosen.remove(id)) chosen.add(id) }
    Field(q, { q = it }, t("Кого добавить: имя или адрес"), Modifier.fillMaxWidth().padding(horizontal = 20.dp))
    LazyColumn(Modifier.heightIn(max = 260.dp)) {
        items(people, key = { it.id }) { ch -> ChatPick(ch, ch.id in chosen) { toggle(ch.id) } }
        val outside = chosen.filter { id -> Xmpp.chat(id) == null }
        items(outside, key = { "o$it" }) { id -> MenuRow(Ico.CHECK, id, onClick = { toggle(id) }) }
        if (t.contains('@') && people.isEmpty() && t !in chosen) item { MenuRow(Ico.PLUS, t("Добавить %s", t), onClick = { toggle(t.lowercase()); q = "" }) }
    }
}

@Composable
fun NewGroupDialog(ui: Ui) = Dialog({ ui.newGroup = false }) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() {
        if (busy || name.isBlank()) return
        busy = true
        error = null
        scope.launch {
            Xmpp.createGroup(name.trim(), chosen.toList()).onSuccess { ui.newGroup = false; ui.open(it) }.onFailure { error = it.message }
            busy = false
        }
    }
    DialogTitle(t("Новая группа")) { ui.newGroup = false }
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(name, { name = it }, t("Название"), Modifier.fillMaxWidth().padding(horizontal = 20.dp).focusRequester(focus).onEnter { go() })
        PeoplePicker(chosen, emptySet())
        error?.let { Text(it, color = Tg.colors.danger, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp)) }
        PrimaryButton(if (busy) t("Создаю…") else t("Создать") + if (chosen.isEmpty()) "" else t(", участников: %s", chosen.size), Modifier.fillMaxWidth().padding(horizontal = 20.dp), if (name.isBlank()) TONAL else Tg.colors.button) { go() }
    }
}

@Composable
fun InviteDialog(ui: Ui, room: String) = Dialog({ ui.invite = null }) {
    val chosen = remember { mutableStateListOf<String>() }
    val already = Xmpp.groupMembers[room].orEmpty().mapNotNull { it.jid }.toSet()
    DialogTitle(t("Добавить участников")) { ui.invite = null }
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PeoplePicker(chosen, already)
        PrimaryButton(t("Пригласить"), Modifier.fillMaxWidth().padding(horizontal = 20.dp), if (chosen.isEmpty()) TONAL else Tg.colors.button) {
            if (chosen.isNotEmpty()) { Xmpp.inviteToGroup(room, chosen.toList()); ui.invite = null }
        }
    }
}

/** Звук сообщений: [chatId] - для одного чата, пусто - для всех остальных. Нажатие сразу проигрывает. */
@Composable
fun SoundDialog(chatId: String, onClose: () -> Unit) = Dialog(onClose) {
    val own = if (chatId.isEmpty()) AppSettings.sound else AppSettings.chatSound(chatId)
    fun pick(v: String?) {
        if (chatId.isEmpty()) AppSettings.updateSound(v!!) else AppSettings.updateChatSound(chatId, v)
        Sounds.message(v ?: AppSettings.sound)
    }
    DialogTitle(if (chatId.isEmpty()) t("Звук сообщений") else t("Звук: ") + (Xmpp.chat(chatId)?.contact?.name ?: chatId), onClose)
    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        val options = buildList {
            if (chatId.isNotEmpty()) add(null to t("Как у всех (%s)", Sounds.title(AppSettings.sound)))
            Sounds.NAMES.keys.forEach { add(it to Sounds.title(it)) }
            if (own?.startsWith("file:") == true) add(own to Sounds.title(own))
            add("none" to t("Без звука"))
        }
        options.forEach { (v, name) -> MenuRow(null, name, height = 48.dp, onClick = { pick(v) }) { if (own == v) Icon(Ico.CHECK, 18.dp, Tg.colors.accent) } }
        MenuRow(Ico.FILE, t("Свой файл (mp3, wav, ogg…)"), height = 48.dp, onClick = {
            chooseFiles(t("Звук сообщений")).firstOrNull()?.let { f -> Sounds.import(f)?.let(::pick) ?: Xmpp.showToast(t("Этот файл не удалось проиграть")) }
        })
    }
}

@Composable
fun RenameDialog(chat: Chat, onClose: () -> Unit) = Dialog(onClose) {
    var name by remember { mutableStateOf(chat.contact.name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() { if (name.isNotBlank()) { if (chat.isGroup) Xmpp.renameGroup(chat.id, name) else Xmpp.renameContact(chat.id, name); onClose() } }
    DialogTitle(if (chat.isGroup) t("Название группы") else t("Имя контакта"), onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Field(name, { name = it }, t("Имя"), Modifier.fillMaxWidth().focusRequester(focus).onEnter { go() })
        PrimaryButton(t("Сохранить"), Modifier.fillMaxWidth(), onClick = { go() })
    }
}

/** Кружок выбора: пустой или с галочкой. */
@Composable
private fun Tick(on: Boolean) {
    val c = Tg.colors
    Box(Modifier.size(24.dp).then(if (on) Modifier.background(c.button, CircleShape) else Modifier.border(2.dp, c.quiet, CircleShape)), contentAlignment = Alignment.Center) { if (on) Icon(Ico.CHECK, 16.dp, Color.White) }
}

@Composable
private fun Note(text: String) = Hint(text, Modifier.padding(horizontal = 20.dp, vertical = 5.dp))

@Composable
private fun Switch(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.padding(horizontal = 2.dp)) { MenuRow(null, text, height = 48.dp, onClick = { onChange(!on) }) { Toggle(on) } }

/** Куда сохранить; null - передумали. Расширение дописываем сами. */
private fun saveAs(title: String, name: String, ext: String): java.io.File? {
    val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.SAVE)
    d.file = "$name.$ext"
    d.isVisible = true
    val f = java.io.File(d.directory ?: return null, d.file ?: return null)
    if (f.name.endsWith(".$ext", ignoreCase = true)) return f
    // о замене система спросила про имя без расширения, поэтому чужой файл не трогаем
    return generateSequence(1) { it + 1 }.map { java.io.File(f.path + (if (it == 1) "" else " ($it)") + ".$ext") }.first { !it.exists() }
}

private fun today() = java.time.LocalDate.now().toString()

/** Низ окошка: кнопка, ход сохранения или итог. */
@Composable
private fun SaveFooter(result: String?, button: String, onClose: () -> Unit, onSave: () -> Unit) {
    val busy = Xmpp.exporting
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            busy != null -> {
                Text(busy, color = Tg.colors.accent, fontSize = 14.sp)
                PrimaryButton(t("Отмена"), Modifier.fillMaxWidth(), TONAL) { Xmpp.cancelExport() }
            }
            result != null -> {
                Text(result, color = Tg.colors.textPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                PrimaryButton(t("Понятно"), Modifier.fillMaxWidth(), onClick = onClose)
            }
            else -> PrimaryButton(button, Modifier.fillMaxWidth(), onClick = onSave)
        }
    }
}

@Composable
fun ExportDialog(chat: Chat, onClose: () -> Unit) = Dialog(onClose) {
    var files by remember { mutableStateOf(true) }
    var result by remember { mutableStateOf<String?>(null) }
    val title = titleOf(chat)
    DialogTitle(t("Экспорт чата «%s»", title), onClose)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        Note(t("Получится страница .html, её открывает любой браузер."))
        Switch(t("Вместе с фото и файлами"), files) { files = it }
        if (files) Note(t("Файлы лягут рядом, в папку с тем же именем. Чего нет на компьютере, программа попробует скачать."))
        Warning(t("Внимание: этот файл не зашифрован. Его прочитает любой, у кого он окажется."), Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
    }
    SaveFooter(result, t("Сохранить…"), onClose) {
        saveAs(t("Экспорт истории"), "Yarthorn " + Xmpp.safeName(title) + " " + today(), "html")?.let { f -> Xmpp.exportChat(chat.id, f, files) { result = it } }
    }
}

@Composable
fun BackupDialog(onClose: () -> Unit) = Dialog(onClose) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var files by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    fun save() {
        error = when {
            pass.length < 6 -> t("Пароль: хотя бы 6 символов")
            pass != again -> t("Пароли не совпадают")
            else -> null
        }
        if (error != null) return
        val f = saveAs(t("Резервная копия"), "Yarthorn " + today(), "xgb") ?: return
        Xmpp.exportCopy(f, pass, files, keys) { result = it + if (keys) "\n\n" + t("В копии есть ключи. Восстановите её на новом устройстве, а здесь после этого выйдите из аккаунта.") else "" }
    }
    DialogTitle(t("Резервная копия"), onClose)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
        Note(t("Переписка, чаты, стикеры и пароль от аккаунта в одном файле .xgb. Он зашифрован паролем, который вы зададите. Файл откроет Yarthorn на телефоне и на компьютере."))
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(pass, { pass = it; error = null }, t("Пароль для копии"), Modifier.fillMaxWidth(), password = true)
            Field(again, { again = it; error = null }, t("Повторите пароль"), Modifier.fillMaxWidth(), password = true)
        }
        Switch(t("Вместе с фото и файлами"), files) { files = it }
        Switch(t("Вместе с ключами OMEMO"), keys) { keys = it }
        if (keys) Warning(t("Внимание: ключи нужны только для переезда. Если пользоваться ими на двух устройствах сразу, шифрование сломается и сообщения перестанут читаться. Делайте копию прямо перед переездом, а здесь потом выйдите из аккаунта."), Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        else Note(t("Без ключей другое устройство получит свои. Этим компьютером можно пользоваться дальше."))
        Note(t("Пароль копии не восстановить. Без него файл не открыть."))
        error?.let { Hint(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), Tg.colors.danger) }
    }
    SaveFooter(result, t("Сохранить…"), onClose) { save() }
}
