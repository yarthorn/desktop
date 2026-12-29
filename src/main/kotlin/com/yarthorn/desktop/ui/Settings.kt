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
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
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
import com.yarthorn.messenger.data.Updates
import androidx.compose.ui.platform.LocalUriHandler
import com.yarthorn.messenger.ui.i18n.I18n
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.ui.theme.ACCENTS
import com.yarthorn.messenger.ui.theme.buildColors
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

/** Разделы настроек. */
enum class Section(val ico: Ico, val title: String) {
    PROFILE(Ico.USER, "Мой профиль"), NOTIFY(Ico.BELL, "Уведомления"), LOOK(Ico.BRUSH, "Оформление"), LANGUAGE(Ico.GLOBE, "Язык"),
    LOCK(Ico.LOCK, "Код-пароль и защита"), BACKUP(Ico.SAVE, "Резервная копия"), IMPORT(Ico.SWAP, "Перенос истории"),
    WINDOW(Ico.TRAY, "Запуск и окно"), ABOUT(Ico.INFO, "О приложении"),
}

@Composable
fun SettingsTab(ui: Ui, single: Boolean, listWidth: Dp) {
    val c = Tg.colors
    val section = ui.section ?: if (single) null else Section.PROFILE
    TwoPanes(single, listWidth, section != null, { ui.section = null }, {
        Text(t("Настройки"), color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, top = 18.dp, bottom = 10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            Section.entries.forEach { s ->
                val on = s == section
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) c.selected else Color.Transparent).clickable { ui.section = s }.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(s.ico, 21.dp, if (on) c.accent else c.sub)
                    Text(t(s.title), color = c.textPrimary, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.padding(start = 14.dp))
                }
            }
            Line()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                    ui.confirm = Ui.Confirm(t("Выйти из аккаунта?"), t("Переписка сотрётся с этого компьютера. На сервере и на телефоне она останется, но зашифрованную часть здесь больше не прочитать."), t("Выйти")) { ui.show(Tab.CHATS); Xmpp.logout() }
                }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ico.EXIT, 21.dp, c.danger)
                Text(t("Выйти из аккаунта"), color = c.danger, fontSize = 15.sp, modifier = Modifier.padding(start = 14.dp))
            }
        }
    }) {
        if (section != null) androidx.compose.runtime.key(section) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = if (single) 0.dp else 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(t(section.title), color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                    when (section) {
                        Section.PROFILE -> Profile()
                        Section.NOTIFY -> Notifications(ui)
                        Section.LOOK -> Look()
                        Section.LANGUAGE -> Card { I18n.LANGUAGES.forEach { (code, name) -> MenuRow(null, t(name), height = 50.dp, onClick = { AppSettings.updateLanguage(code) }) { if (AppSettings.language == code) Icon(Ico.CHECK, 20.dp, c.accent) } } }
                        Section.LOCK -> { LockSection { ui.code = it }; BlockedSection() }
                        Section.BACKUP -> {
                            Card { MenuRow(Ico.SAVE, t("Сохранить копию…"), height = 50.dp, onClick = { ui.backup = true }) }
                            Hint(t("Переписка, чаты, стикеры и пароль от аккаунта в одном файле .xgb. Он зашифрован паролем, который вы зададите. Файл откроет Yarthorn на телефоне и на компьютере."), Modifier.padding(horizontal = 6.dp))
                        }
                        Section.IMPORT -> { PhoneSection(); GajimSection() }
                        Section.WINDOW -> Card {
                            if (Autostart.available) MenuRow(null, t("Запускать вместе с Windows"), height = 50.dp, onClick = { Autostart.set(!Autostart.on) }) { Toggle(Autostart.on) }
                            MenuRow(null, t("Крестик сворачивает в трей"), height = 50.dp, onClick = { AppSettings.updateCloseToTray(!AppSettings.closeToTray) }) { Toggle(AppSettings.closeToTray) }
                            MenuRow(null, t("Загружать картинки и голосовые сразу"), height = 50.dp, onClick = { AppSettings.updateAutoLoad(!AppSettings.autoLoad) }) { Toggle(AppSettings.autoLoad) }
                        }
                        Section.ABOUT -> About()
                    }
                }
            }
        }
    }
}

@Composable
private fun Profile() {
    val c = Tg.colors
    var name by remember { mutableStateOf(Xmpp.myName) }
    fun pick() { chooseFiles(t("Фото профиля")).firstOrNull()?.let(Xmpp::setMyAvatar) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.clip(CircleShape).clickable { pick() }) { Avatar(Xmpp.myName.ifEmpty { Xmpp.myJid }, 104.dp, Xmpp.myJid, Xmpp.myAvatar) }
        LinkText(t("Выбрать фото")) { pick() }
    }
    Card {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(name, { name = it }, t("Ваше имя"), Modifier.weight(1f).onEnter { Xmpp.updateMyName(name) }, ico = Ico.USER)
            if (name.isNotBlank() && name.trim() != Xmpp.myName) IconBtn(Ico.CHECK, t("Сохранить имя"), tint = c.accent) { Xmpp.updateMyName(name) }
        }
        SelectionContainer { MenuInfo(Ico.GLOBE, Xmpp.myJid, t("Адрес XMPP")) }
    }
    Hint(t("Имя и фото видят ваши контакты в любом XMPP-приложении."), Modifier.padding(horizontal = 6.dp))
}

@Composable
private fun Notifications(ui: Ui) {
    Card {
        MenuRow(Ico.BELL, t("Показывать уведомления"), height = 50.dp, onClick = { AppSettings.updateNotifications(!AppSettings.notifications) }) { Toggle(AppSettings.notifications) }
        MenuRow(Ico.CHATS, t("Имя и текст в уведомлении"), height = 50.dp, onClick = { AppSettings.updateNotificationText(!AppSettings.notificationText) }) { Toggle(AppSettings.notificationText) }
        MenuRow(Ico.TRAY, t("Свои окошки в углу экрана"), height = 50.dp, sub = if (AppSettings.ownPopups) t("С аватаркой и быстрым ответом. Если выключить, будут обычные уведомления Windows.") else t("Сейчас обычные уведомления Windows."), onClick = { AppSettings.updateOwnPopups(!AppSettings.ownPopups) }) { Toggle(AppSettings.ownPopups) }
    }
    Card {
        MenuRow(Ico.SOUND, t("Звук сообщений"), height = 50.dp, onClick = { AppSettings.updateSounds(!AppSettings.sounds) }) { Toggle(AppSettings.sounds) }
        if (AppSettings.sounds) MenuRow(null, t("Какой звук"), height = 50.dp, onClick = { ui.sound = "" }) { Value(Sounds.title(AppSettings.sound)) }
    }
    Hint(t("Свой звук для отдельного человека или группы ставится в информации о чате."), Modifier.padding(horizontal = 6.dp))
}

/** Картинка темы: два сообщения на её фоне. */
@Composable
private fun ThemeCard(title: String, on: Boolean, back: Brush, a: Color, b: Color, modifier: Modifier, onClick: () -> Unit) {
    val c = Tg.colors
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.fillMaxWidth().height(92.dp).background(back, RoundedCornerShape(16.dp)).border(2.dp, if (on) c.accent else c.divider, RoundedCornerShape(16.dp)).padding(horizontal = 11.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.fillMaxWidth(0.6f).height(16.dp).background(a, RoundedCornerShape(8.dp)))
            Box(Modifier.fillMaxWidth(0.66f).height(16.dp).align(Alignment.End).background(b, RoundedCornerShape(8.dp)))
        }
        Text(title, color = if (on) c.accent else c.sub, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 7.dp))
    }
}

@Composable
private fun Look() {
    val c = Tg.colors
    val dark = buildColors(true, AppSettings.accent)
    val light = buildColors(false, AppSettings.accent)
    Column(Modifier.fillMaxWidth().border(1.dp, c.divider, RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun sample(text: String, out: Boolean, m: Modifier) = Text(text, color = if (out) c.bubbleOutText else c.textPrimary, fontSize = 15.sp, modifier = m.background(if (out) c.bubbleOut else c.bubbleIn, RoundedCornerShape(18.dp)).padding(horizontal = 13.dp, vertical = 8.dp))
        sample(t("Привет! Как тебе новая тема?"), false, Modifier)
        sample(t("Очень нравится 😍"), true, Modifier.align(Alignment.End))
    }
    Card {
        Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemeCard(t("Как в системе"), AppSettings.dark == null, Brush.horizontalGradient(0f to dark.surface, 0.5f to dark.surface, 0.5f to light.surface, 1f to light.surface), c.quiet, c.button, Modifier.weight(1f)) { AppSettings.updateDark(null) }
            ThemeCard(t("Тёмная"), AppSettings.dark == true, Brush.verticalGradient(listOf(dark.surface, dark.surface)), dark.bubbleIn, dark.bubbleOut, Modifier.weight(1f)) { AppSettings.updateDark(true) }
            ThemeCard(t("Светлая"), AppSettings.dark == false, Brush.verticalGradient(listOf(light.surface, light.surface)), light.bubbleIn, light.bubbleOut, Modifier.weight(1f)) { AppSettings.updateDark(false) }
        }
    }
    Card {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Цвет"), color = c.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
            val current = AppSettings.accent.takeIf { it in ACCENTS } ?: 0L
            ACCENTS.forEach { a ->
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(buildColors(c.isDark, a).button).then(if (current == a) Modifier.border(3.dp, c.textPrimary, CircleShape) else Modifier).clickable { AppSettings.updateAccent(a) },
                )
            }
        }
    }
}

@Composable
private fun About() {
    val c = Tg.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(76.dp)
        Wordmark(30.dp, Modifier.padding(top = 12.dp))
        Text(t("Версия %s", VERSION), color = c.sub, fontSize = 15.sp)
    }
    Card {
        val uri = LocalUriHandler.current
        val fresh = Updates.found
        if (fresh != null) MenuRow(Ico.SAVE, t("Скачать версию %s", fresh), color = c.accent, height = 50.dp, sub = t("Откроется страница выпуска. Установите поверх, переписка останется."), onClick = { runCatching { uri.openUri(Updates.url) } })
        else MenuRow(Ico.SWAP, if (Updates.checking) t("Проверяю…") else t("Проверить обновления"), height = 50.dp, sub = Updates.note, onClick = { Updates.check() })
        MenuRow(Ico.CLOCK, t("Проверять раз в день"), height = 50.dp, onClick = { Updates.updateAuto(!Updates.auto) }) { Toggle(Updates.auto) }
    }
    Hint(t("Проверка идёт через GitHub, он видит ваш IP. Больше ничего не отправляется."), Modifier.padding(horizontal = 6.dp))
    Card {
        SelectionContainer { MenuInfo(Ico.USER, Xmpp.myJid, t("Аккаунт")) }
        SelectionContainer { MenuInfo(Ico.FILE, AppDirs.home.toString(), t("Где лежат данные")) }
        Omemo.ownFingerprint()?.let { Keys(t("Ключ этого компьютера"), listOf(it), "") }
        Spacer(Modifier.height(10.dp))
    }
}

/** Добавить переписку из копии .xgb, с телефона или с другого компьютера. */
@Composable
private fun PhoneSection() {
    val c = Tg.colors
    var file by remember { mutableStateOf<java.io.File?>(null) }
    var pass by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    fun go() {
        val f = file ?: return
        if (pass.isEmpty()) return
        file = null
        result = null
        Xmpp.importPhone(f, pass) { result = it }
        pass = ""
    }
    Card {
        Text(t("Копия Yarthorn"), color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 4.dp))
        Hint(
            t("Из копии .xgb, сделанной на телефоне или компьютере. Добавится переписка с файлами и стикеры, ключи шифрования здесь останутся свои."),
            Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
        )
        val f = file
        if (f == null) { if (!Xmpp.importing) MenuRow(Ico.FILE, t("Выбрать копию…"), height = 50.dp, onClick = { file = chooseFiles(t("Резервная копия Yarthorn (.xgb)")).firstOrNull(); result = null }) }
        else Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(pass, { pass = it }, t("Пароль копии"), Modifier.weight(1f).onEnter { go() }, password = true)
            PrimaryButton(t("Перенести"), onClick = { go() })
        }
        result?.let { Text(it, color = c.textPrimary, fontSize = 14.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 12.dp)) }
    }
}

@Composable
private fun GajimSection() {
    val c = Tg.colors
    var result by remember { mutableStateOf<String?>(null) }
    val found = remember { GajimImport.find()?.logs }
    fun run(f: java.io.File) { result = null; Xmpp.importGajim(f) { result = it } }
    fun choose() {
        val d = java.awt.FileDialog(null as java.awt.Frame?, t("История Gajim: файл logs.db"), java.awt.FileDialog.LOAD)
        d.file = "logs.db"
        d.isVisible = true
        val name = d.file ?: return
        run(java.io.File(d.directory, name))
    }
    Card {
        Text("Gajim", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, top = 10.dp, bottom = 4.dp))
        Hint(
            if (found != null) t("История Gajim найдена на этом компьютере. Сам Gajim и его файлы не изменятся.")
            else t("Gajim на этом компьютере не найден. Можно указать его файл logs.db вручную."),
            Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
        )
        if (Xmpp.importing) Text(t("Переношу историю…"), color = c.accent, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
        else {
            if (found != null) MenuRow(Ico.DOWN, t("Перенести из Gajim"), height = 50.dp, onClick = { run(found) })
            MenuRow(Ico.FILE, t("Выбрать файл…"), height = 50.dp, onClick = { choose() })
        }
        result?.let { Text(it, color = c.textPrimary, fontSize = 14.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 12.dp)) }
    }
}

