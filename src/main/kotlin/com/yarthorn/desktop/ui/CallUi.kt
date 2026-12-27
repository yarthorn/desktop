package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.i18n.tDyn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.messenger.ui.theme.YarthornTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.yarthorn.messenger.data.formatDuration
import com.yarthorn.desktop.CallManager
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.delay

/** Отдельное окно звонка: появляется и при входящем, даже если программа свёрнута в трей. */
@Composable
fun ApplicationScope.CallWindow(icon: Painter) {
    val call = CallManager.call ?: return
    key(call.sid) {
        val state = rememberWindowState(size = if (call.video) DpSize(860.dp, 640.dp) else DpSize(370.dp, 520.dp), position = WindowPosition(Alignment.Center))
        val full = state.placement == WindowPlacement.Fullscreen
        fun toggleFull() { state.placement = if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen }
        // разговор кончился - не оставляем пустой экран
        LaunchedEffect(call.status) { if (call.status == CallManager.Status.ENDED) state.placement = WindowPlacement.Floating }
        Window(
            onCloseRequest = CallManager::hangup, state = state, icon = icon, title = if (call.video) t("Видеозвонок") else t("Звонок"),
            alwaysOnTop = call.status == CallManager.Status.RINGING_IN,
            onPreviewKeyEvent = { e ->
                if (state.placement == WindowPlacement.Fullscreen && e.type == KeyEventType.KeyDown && e.key == Key.Escape) { toggleFull(); true } else false
            },
        ) { YarthornTheme(dark = AppSettings.dark ?: isSystemInDarkTheme()) { CallScreen(call, full, ::toggleFull) } }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CallScreen(call: CallManager.Call, full: Boolean, onFull: () -> Unit) {
    val chat = Xmpp.chat(call.peer)
    val name = chat?.contact?.name ?: call.peer.substringBefore('@')
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(call.startedAt) { while (call.startedAt > 0) { elapsed = CallManager.elapsed(call); delay(500) } }
    val status = when (call.status) {
        CallManager.Status.PROPOSING -> t("Вызываю…")
        CallManager.Status.RINGING_OUT -> t("Звоню…")
        CallManager.Status.RINGING_IN -> if (call.video) t("Входящий видеозвонок") else t("Входящий звонок")
        CallManager.Status.CONNECTING -> t("Соединяюсь…")
        CallManager.Status.ACTIVE -> formatDuration(elapsed)
        CallManager.Status.ENDED -> tDyn(call.endText.orEmpty())
    }
    val remote = CallManager.remoteFrame
    val c = Tg.colors
    Box(Modifier.fillMaxSize().background(c.base)) {
        if (remote == null) {
            Column(Modifier.align(Alignment.Center).padding(bottom = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(name, 116.dp, call.peer, chat?.contact?.avatar)
                Spacer(Modifier.height(16.dp))
                Text(name, color = c.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 300.dp))
                Text(status, color = c.sub, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
            }
            CallManager.localFrame?.let { Image(it, t("Ваше видео"), Modifier.align(Alignment.TopEnd).padding(16.dp).size(168.dp, 104.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black), contentScale = ContentScale.Fit) }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 26.dp), horizontalArrangement = Arrangement.spacedBy(if (call.status == CallManager.Status.RINGING_IN) 52.dp else 20.dp, Alignment.CenterHorizontally)) { Buttons(call, 60.dp, labels = true) }
        } else {
            // во весь экран полоса с кнопками появляется, только когда двигают мышью
            var moved by remember { mutableLongStateOf(0L) }
            var bar by remember { mutableStateOf(true) }
            LaunchedEffect(full, moved) { bar = true; if (full) { delay(2_500); bar = false } }
            val video = Modifier.background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { onFull() }) }
            Box(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Move) { moved++ }) {
                if (full) {
                    Image(remote, t("Видео собеседника"), video.fillMaxSize(), contentScale = ContentScale.Fit)
                    if (bar) Bar(call, name, status, true, onFull, Modifier.align(Alignment.BottomCenter).padding(12.dp).clip(RoundedCornerShape(24.dp)).background(c.base.copy(alpha = 0.86f)))
                } else Column {
                    // видео и кнопки не пересекаются: чужой экран виден целиком
                    Image(remote, t("Видео собеседника"), Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp).clip(RoundedCornerShape(14.dp)).then(video), contentScale = ContentScale.Fit)
                    Bar(call, name, status, false, onFull, Modifier)
                }
            }
        }
    }
}

/** Полоса под видео: имя и время, кнопки, своё изображение. */
@Composable
private fun Bar(call: CallManager.Call, name: String, status: String, full: Boolean, onFull: () -> Unit, modifier: Modifier) {
    Row(modifier.fillMaxWidth().height(76.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Tg.colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = Tg.colors.sub, fontSize = 14.sp, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Buttons(call, 48.dp)
            if (call.status == CallManager.Status.ACTIVE) RoundBtn(Ico.FULL, if (full) t("Выйти из полного экрана") else t("Во весь экран"), 48.dp, onClick = onFull)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            CallManager.localFrame?.let { Image(it, t("Ваше видео"), Modifier.size(98.dp, 60.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentScale = ContentScale.Fit) }
        }
    }
}

/** [labels] - с подписями: в окне без видео место есть. */
@Composable
private fun Buttons(call: CallManager.Call, size: Dp, labels: Boolean = false) {
    val c = Tg.colors
    @Composable fun one(ico: Ico, hint: String, name: String, fill: Color = c.pill, tint: Color = c.accent, slash: Boolean = false, f: () -> Unit) =
        if (labels) Labeled(ico, name, size, fill, tint, slash = slash, onClick = f) else RoundBtn(ico, hint, size, fill, tint, slash, f)
    when (call.status) {
        CallManager.Status.RINGING_IN -> {
            one(Ico.HANGUP, t("Отклонить"), t("Отклонить"), RED_BUTTON, Color.White, f = CallManager::hangup)
            one(if (call.video) Ico.VIDEO else Ico.PHONE, t("Ответить"), t("Принять"), GREEN, Color.White, f = CallManager::accept)
        }
        CallManager.Status.ENDED -> Unit
        else -> {
            // белая кнопка - выключено или включено не как обычно, сразу бросается в глаза
            one(Ico.MIC, if (call.muted) t("Включить микрофон") else t("Выключить микрофон"), t("Микрофон"), if (call.muted) c.textPrimary else c.pill, if (call.muted) c.base else c.accent, call.muted, CallManager::toggleMute)
            if (call.video && call.status == CallManager.Status.ACTIVE) {
                if (call.hasCamera) one(Ico.VIDEO, if (call.cameraOn) t("Выключить камеру") else t("Включить камеру"), t("Камера"), if (call.cameraOn) c.pill else c.textPrimary, if (call.cameraOn) c.accent else c.base, !call.cameraOn, CallManager::toggleCamera)
                one(Ico.SCREEN, if (call.screenSharing) t("Перестать показывать экран") else t("Показать экран"), t("Экран"), if (call.screenSharing) c.button else c.pill, if (call.screenSharing) Color.White else c.accent, f = CallManager::toggleScreen)
            }
            one(Ico.HANGUP, t("Завершить"), t("Завершить"), RED_BUTTON, Color.White, f = CallManager::hangup)
        }
    }
}

private val GREEN = Color(0xFF2F8A55)
