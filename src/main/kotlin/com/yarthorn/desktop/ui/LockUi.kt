package com.yarthorn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.desktop.Hello
import com.yarthorn.desktop.Lock
import com.yarthorn.desktop.Notifier
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun askHello(onResult: (Hello.Result) -> Unit) {
    val hwnd = (Notifier.window as? androidx.compose.ui.awt.ComposeWindow)?.windowHandle ?: 0L
    Hello.ask(hwnd, t("Открыть Yarthorn"), onResult)
}

/** Вместо всего окна, пока не введут код. */
@Composable
fun LockScreen() {
    val c = Tg.colors
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var code by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var forgot by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val left = Lock.blockedUntil - now
    LaunchedEffect(Lock.blockedUntil) { while (true) { now = System.currentTimeMillis(); if (now >= Lock.blockedUntil) break; delay(500) } }
    LaunchedEffect(left > 0) { if (left <= 0) runCatching { focus.requestFocus() } }

    fun go() {
        if (checking || code.isEmpty() || System.currentTimeMillis() < Lock.blockedUntil) return
        val entered = code
        checking = true
        error = null
        scope.launch {
            val ok = withContext(Dispatchers.Default) { Lock.matches(entered) }
            checking = false
            code = ""
            if (ok) Lock.unlock() else { Lock.failed(); error = t("Неверный код-пароль") }
        }
    }
    fun hello() = askHello { r ->
        when (r) {
            Hello.Result.OK -> if (Lock.hello) Lock.unlock()
            Hello.Result.UNAVAILABLE -> error = t("Windows Hello сейчас недоступен. Введите код-пароль.")
            Hello.Result.CANCELED -> {}
        }
    }
    // при запуске и при возвращении к окну предлагаем сами; сразу после Ctrl+L - нет
    LaunchedEffect(Xmpp.focused) {
        if (!Xmpp.focused && !Hello.busy) Lock.offered = false
        if (Xmpp.focused && Lock.hello && !Lock.offered) { Lock.offered = true; delay(300); hello() }
    }

    Box(Modifier.fillMaxSize().background(c.base), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp).widthIn(max = 350.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).padding(start = 28.dp, end = 28.dp, top = 32.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Ico.LOCK, 42.dp, c.accent)
            Text(t("Yarthorn заблокирован"), color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (!forgot) {
                Field(code, { code = it; error = null }, t("Введите код-пароль"), Modifier.fillMaxWidth().focusRequester(focus).onEnter { go() }, password = true, enabled = left <= 0)
                val note = if (left > 0) t("Слишком много попыток") + ". " + t("Попробуйте через %s с", left / 1000 + 1) else error
                if (note != null) Text(note, color = c.danger, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
                PrimaryButton(t("Разблокировать"), Modifier.fillMaxWidth()) { go() }
                if (Lock.hello) LinkText(t("Войти через Windows Hello")) { error = null; hello() }
                LinkText(t("Забыли код-пароль?")) { forgot = true }
            } else {
                Text(t("Восстановить код нельзя. Можно выйти из аккаунта и войти заново: переписка сотрётся с этого компьютера, а зашифрованную часть здесь больше не прочитать."), color = c.textPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                PrimaryButton(t("Выйти из аккаунта"), Modifier.fillMaxWidth(), RED_BUTTON) { Xmpp.logout() }
                LinkText(t("Отмена")) { forgot = false }
            }
        }
    }
}

/** Раздел настроек «Код-пароль». */
@Composable
fun LockSection(onCode: (CodeAsk) -> Unit) {
    var note by remember { mutableStateOf<String?>(null) }
    val pad = Modifier.padding(horizontal = 6.dp)
    if (!Lock.enabled) {
        Card { MenuRow(Ico.LOCK, t("Включить код-пароль…"), height = 50.dp, onClick = { onCode(CodeAsk.SET) }) }
        Hint(t("Спросит код при запуске, по Ctrl+L и когда вас нет за компьютером."), pad)
        return
    }
    Card {
        MenuRow(Ico.LOCK, t("Код-пароль"), height = 50.dp, onClick = { onCode(CodeAsk.OFF) }) { Toggle(true) }
        if (Hello.offered) MenuRow(Ico.FACE, "Windows Hello", height = 50.dp, sub = t("Лицо, отпечаток или PIN Windows вместо кода. Код останется запасным."), onClick = {
            note = null
            if (Lock.hello) Lock.updateHello(false)
            else askHello { r ->
                if (r == Hello.Result.OK && Lock.enabled) Lock.updateHello(true)
                if (r == Hello.Result.UNAVAILABLE) note = t("Windows Hello не настроен. Включите его в Windows: Параметры, Учётные записи, Варианты входа.")
            }
        }) { Toggle(Lock.hello) }
        note?.let { Hint(it, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp), Tg.colors.danger) }
        MenuRow(Ico.CLOCK, t("Автоблокировка"), height = 50.dp, onClick = { Lock.updateMinutes(Lock.DELAYS[(Lock.DELAYS.indexOf(Lock.minutes) + 1) % Lock.DELAYS.size]) }) {
            Value(if (Lock.minutes == 0) t("Выключена") else t("через %s мин", Lock.minutes))
        }
        if (Hello.offered) MenuRow(Ico.WINLOCK, t("Вместе с блокировкой Windows (Win+L)"), height = 50.dp, onClick = { Lock.updateWithSystem(!Lock.withSystem) }) { Toggle(Lock.withSystem) }
        MenuRow(Ico.EDIT, t("Сменить код-пароль"), height = 50.dp, onClick = { onCode(CodeAsk.CHANGE) })
    }
    Card { MenuRow(Ico.LOCK, t("Заблокировать сейчас"), height = 50.dp, onClick = { Lock.lock() }) { Value("Ctrl+L") } }
    Hint(t("Код прячет чаты от того, кто сел за ваш компьютер. Файлы на диске он не шифрует: для этого есть BitLocker или «Шифрование устройства» в Windows."), pad)
}

enum class CodeAsk { SET, CHANGE, OFF }

@Composable
fun CodeDialog(ask: CodeAsk, onClose: () -> Unit) = Dialog(onClose) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var old by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() {
        if (busy) return
        error = when {
            ask != CodeAsk.OFF && code.length < Lock.MIN_LENGTH -> t("Код: хотя бы 4 символа")
            ask != CodeAsk.OFF && code != again -> t("Коды не совпадают, попробуйте ещё раз")
            ask != CodeAsk.SET && System.currentTimeMillis() < Lock.blockedUntil -> t("Слишком много попыток")
            else -> null
        }
        if (error != null) return
        busy = true
        scope.launch {
            val allowed = ask == CodeAsk.SET || withContext(Dispatchers.Default) { Lock.matches(old) }
            if (!allowed) { Lock.failed(); old = ""; error = t("Неверный код-пароль"); busy = false; return@launch }
            if (ask == CodeAsk.OFF) Lock.clear() else Lock.apply(withContext(Dispatchers.Default) { Lock.prepare(code) })
            onClose()
        }
    }
    DialogTitle(when (ask) { CodeAsk.SET -> t("Код-пароль"); CodeAsk.CHANGE -> t("Сменить код-пароль"); CodeAsk.OFF -> t("Выключить код-пароль") }, onClose)
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ask != CodeAsk.SET) Field(old, { old = it; error = null }, t("Текущий код-пароль"), Modifier.fillMaxWidth().focusRequester(focus).onEnter { go() }, password = true)
        if (ask != CodeAsk.OFF) {
            Field(code, { code = it; error = null }, t("Новый код: цифры или буквы"), (if (ask == CodeAsk.SET) Modifier.focusRequester(focus) else Modifier).fillMaxWidth().onEnter { go() }, password = true)
            Field(again, { again = it; error = null }, t("Повторите код-пароль"), Modifier.fillMaxWidth().onEnter { go() }, password = true)
            Text(t("Запомните его: восстановить код нельзя."), color = Tg.colors.sub, fontSize = 13.sp)
        }
        error?.let { Text(it, color = Tg.colors.danger, fontSize = 14.sp) }
        PrimaryButton(if (ask == CodeAsk.OFF) t("Выключить") else t("Сохранить"), Modifier.fillMaxWidth()) { go() }
    }
}
