package com.yarthorn.desktop.ui

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.formatDay
import com.yarthorn.messenger.data.formatDuration
import com.yarthorn.desktop.Images
import com.yarthorn.desktop.Player
import com.yarthorn.desktop.Ui
import com.yarthorn.desktop.Xmpp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Картинки и видео чата по порядку - для листания. */
fun gallery(messages: List<Message>) = messages.filter { m -> m.file?.let { (it.isImage && !it.isSticker) || (it.isVideo && !it.isCircle) } == true }

/** Просмотр во всё окно: колесо - масштаб, стрелки - соседние, Esc - закрыть. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Viewer(ui: Ui, chat: Chat, id: Long) {
    val all = gallery(Xmpp.messages(chat.id))
    val i = all.indexOfFirst { it.id == id }
    val m = all.getOrNull(i)
    if (m == null) { ui.viewer = null; return }
    val video = m.file?.isVideo == true

    Box(Modifier.fillMaxSize().background(Color(0xF70B0C0D)).clickable(remember { MutableInteractionSource() }, null) { ui.viewer = null }) {
        if (video) VideoView(chat, m) else {
            var zoom by remember(id) { mutableFloatStateOf(1f) }
            var shift by remember(id) { mutableStateOf(Offset.Zero) }
            var missing by remember(id) { mutableStateOf(false) }
            val b by produceState<ImageBitmap?>(null, id) {
                value = null
                val f = Xmpp.localFile(chat.id, m)
                // для просмотра - почти оригинал; гигантские панорамы всё же уменьшаем
                value = f?.let { withContext(Dispatchers.IO) { Images.load(it, 4096) } }
                missing = value == null
            }
            fun scale(k: Float) { zoom = (zoom * k).coerceIn(1f, 12f); if (zoom == 1f) shift = Offset.Zero }
            Box(
                Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 62.dp)
                    .onPointerEvent(PointerEventType.Scroll) { scale(if (it.changes.first().scrollDelta.y < 0) 1.2f else 1 / 1.2f) }
                    .pointerInput(id) { detectDragGestures { _, d -> if (zoom > 1f) shift += d } },
                contentAlignment = Alignment.Center,
            ) {
                val img = b
                if (img != null) Image(
                    img, m.preview, contentScale = ContentScale.Inside,
                    modifier = Modifier.pointerInput(id) { detectTapGestures(onDoubleTap = { if (zoom > 1f) { zoom = 1f; shift = Offset.Zero } else zoom = 2.5f }) {} }
                        .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y },
                ) else if (missing) Text(t("Не удалось открыть картинку"), color = Color.White, fontSize = 14.sp)
                else CircularProgressIndicator(color = Color.White)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (m.outgoing) t("Вы") else m.sender ?: titleOf(chat), color = Color.White, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text(t("%s, %s  ·  %s из %s", formatDay(m.timestamp), m.time, i + 1, all.size), color = Color(0xFFA0A5AB), fontSize = 13.sp)
            }
            IconBtn(Ico.FORWARD, t("Переслать"), tint = Color.White) { ui.forward = chat.id to listOf(m); ui.viewer = null }
            IconBtn(Ico.SAVE, t("Сохранить"), tint = Color.White) { Xmpp.download(chat.id, m) }
            IconBtn(Ico.CLOSE, t("Закрыть"), tint = Color.White) { ui.viewer = null }
        }
        if (i > 0) Side(Ico.LEFT, t("Предыдущее"), Modifier.align(Alignment.CenterStart)) { ui.viewer = all[i - 1].id }
        if (i < all.lastIndex) Side(Ico.RIGHT, t("Следующее"), Modifier.align(Alignment.CenterEnd)) { ui.viewer = all[i + 1].id }
    }
}

@Composable
private fun Side(ico: Ico, label: String, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.fillMaxHeight(0.6f).width(56.dp), contentAlignment = Alignment.Center) { IconBtn(ico, label, tint = Color.White, size = 44.dp, onClick = onClick) }

@Composable
private fun VideoView(chat: Chat, m: Message) {
    LaunchedEffect(m.id) { Xmpp.localFile(chat.id, m)?.let { if (Player.id != m.id) Player.toggle(m.id, it) } }
    DisposableEffect(m.id) { onDispose { if (Player.id == m.id) Player.stop() } }
    val on = Player.id == m.id
    Column(Modifier.fillMaxSize().padding(top = 62.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 56.dp), contentAlignment = Alignment.Center) {
            val f = Player.frame.takeIf { on }
            if (f != null) Image(f, t("Видео"), Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { localOf(m)?.let { Player.toggle(m.id, it) } }, contentScale = ContentScale.Fit)
            else if (!on && localOf(m) != null) IconBtn(Ico.PLAY, t("Ещё раз"), tint = Color.White, size = 64.dp) { Player.toggle(m.id, localOf(m)!!) }
            else CircularProgressIndicator(color = Color.White)
        }
        Row(Modifier.fillMaxWidth(0.8f).clickable(remember { MutableInteractionSource() }, null) {}, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(Color(0x40FFFFFF), CircleShape)) {
                IconBtn(if (on && Player.playing) Ico.PAUSE else Ico.PLAY, t("Воспроизвести или пауза"), tint = Color.White, size = 38.dp) { localOf(m)?.let { Player.toggle(m.id, it) } }
            }
            var drag by remember { mutableStateOf<Float?>(null) }
            Slider(
                drag ?: if (on && Player.duration > 0) (Player.position.toFloat() / Player.duration).coerceIn(0f, 1f) else 0f, { drag = it },
                onValueChangeFinished = { drag?.let { Player.seek((it * Player.duration).toLong()) }; drag = null },
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp), colors = SliderDefaults.colors(Color.White, Color.White, inactiveTrackColor = Color(0x40FFFFFF)),
            )
            Text(formatDuration(if (on) Player.position else 0) + " / " + formatDuration(if (on) Player.duration else m.file?.duration ?: 0), color = Color.White, fontSize = 12.sp)
        }
    }
}
