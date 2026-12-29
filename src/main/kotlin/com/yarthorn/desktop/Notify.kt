package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import com.sun.jna.Native
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.messenger.ui.theme.YarthornTheme
import com.yarthorn.desktop.ui.Avatar
import com.yarthorn.desktop.ui.Field
import com.yarthorn.desktop.ui.Ico
import com.yarthorn.desktop.ui.IconBtn
import com.yarthorn.desktop.ui.Typing
import com.yarthorn.desktop.ui.onEnter
import kotlinx.coroutines.delay
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.Window
import java.awt.image.BufferedImage

/** Уведомления: свои окошки в углу экрана, звук, счётчик на значках. */
object Notifier {
    class Card(val chatId: String, val title: String, val text: String, val count: Int)

    /** Новые снизу, по одной на чат, не больше трёх. */
    val cards = mutableStateListOf<Card>()
    var system: ((title: String, text: String) -> Unit)? = null
    var openChat: (String) -> Unit = {}
    var window: Window? = null

    private var lastSound = 0L

    /** Под блокировкой не говорим, кто и что написал: одна общая карточка без ответа. */
    fun show(title: String, text: String, chatId: String, silent: Boolean = false) {
        if (busyScreen()) return
        val now = System.currentTimeMillis()
        // пачка сообщений подряд - один звук
        if (!silent && AppSettings.sounds && now - lastSound > 1_500) { lastSound = now; Sounds.message(AppSettings.chatSound(chatId) ?: AppSettings.sound) }
        window?.let { w -> runCatching { if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.USER_ATTENTION_WINDOW)) Taskbar.getTaskbar().requestWindowUserAttention(w) } }
        if (Lock.on) { card("Yarthorn", t("Новое сообщение"), ""); return }
        card(title, stripStyling(text), chatId)
    }

    private fun card(title: String, plain: String, chatId: String) {
        if (!AppSettings.ownPopups) { system?.invoke(title, plain.take(200)); return }
        val old = cards.firstOrNull { it.chatId == chatId }
        cards.remove(old)
        cards.add(Card(chatId, title, plain, (old?.count ?: 0) + 1))
        while (cards.size > 3) cards.removeAt(0)
    }

    fun clear(chatId: String?) { if (chatId == null) cards.clear() else cards.removeAll { it.chatId == chatId } }

    @Suppress("FunctionName")
    private interface Shell : StdCallLibrary { fun SHQueryUserNotificationState(state: IntByReference): Int }
    private val shell by lazy { runCatching { Native.load("shell32", Shell::class.java) }.getOrNull() }

    /** Игра или презентация во весь экран, «Не беспокоить» в Windows - не мешаем. */
    private fun busyScreen(): Boolean {
        if (!isWindows) return false
        val s = IntByReference()
        return runCatching { shell?.SHQueryUserNotificationState(s) == 0 && s.value in setOf(2, 3, 4, 6) }.getOrDefault(false)
    }

    /** Число на значке программы на панели задач. */
    fun badge(n: Int) {
        val w = window ?: return
        runCatching {
            val bar = Taskbar.getTaskbar()
            if (bar.isSupported(Taskbar.Feature.ICON_BADGE_IMAGE_WINDOW)) bar.setWindowIconBadge(w, if (n == 0) null else BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).also { drawCount(it, n, 0, 0, 32) })
            else if (bar.isSupported(Taskbar.Feature.ICON_BADGE_NUMBER)) bar.setIconBadge(if (n == 0) null else "$n")
        }
    }

    private val base by lazy { javax.imageio.ImageIO.read(Notifier::class.java.getResource("/icon_small.png")) }

    /** Значок в трее: с числом непрочитанных поверх. */
    fun trayIcon(n: Int): Painter {
        val img = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.drawImage(base.getScaledInstance(64, 64, java.awt.Image.SCALE_SMOOTH), 0, 0, null)
        g.dispose()
        if (n > 0) drawCount(img, n, 20, 20, 44)
        return BitmapPainter(img.toComposeImageBitmap())
    }

    private fun drawCount(img: BufferedImage, n: Int, x: Int, y: Int, size: Int) {
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = java.awt.Color(0xE0, 0x3E, 0x3E)
        g.fillOval(x, y, size, size)
        val s = if (n > 99) "99" else "$n"
        g.color = java.awt.Color.WHITE
        g.font = Font(Font.SANS_SERIF, Font.BOLD, (size * if (s.length > 1) 0.58 else 0.72).toInt())
        val fm = g.fontMetrics
        g.drawString(s, x + (size - fm.stringWidth(s)) / 2, y + (size - fm.height) / 2 + fm.ascent)
        g.dispose()
    }
}

private const val CARD_W = 360
private const val CARD_H = 88

@Composable
fun NotifyWindow() {
    if (Notifier.cards.isEmpty()) return
    var replying by remember { mutableStateOf<String?>(null) }
    if (replying != null && Notifier.cards.none { it.chatId == replying }) replying = null
    val h = Notifier.cards.size * CARD_H + if (replying != null) 58 else 0
    DialogWindow(
        create = {
            // UTILITY - чтобы окошко не появлялось на панели задач и в Alt+Tab; фокус у рабочей программы не забираем
            ComposeDialog().apply {
                type = Window.Type.UTILITY
                isUndecorated = true
                isResizable = false
                isAlwaysOnTop = true
                focusableWindowState = false
                title = "Yarthorn"
            }
        },
        dispose = ComposeDialog::dispose,
        update = { d ->
            val gc = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
            val pad = Toolkit.getDefaultToolkit().getScreenInsets(gc) // место панели задач
            val b = gc.bounds
            d.setBounds(b.x + b.width - pad.right - CARD_W - 12, b.y + b.height - pad.bottom - h - 12, CARD_W, h)
            if (d.focusableWindowState != (replying != null)) {
                // Windows меняет это свойство только у скрытого окна: у показанного поле ответа не получило бы курсор
                d.isVisible = false
                d.focusableWindowState = replying != null
                d.isVisible = true
                if (replying != null) { d.toFront(); d.requestFocus() }
            }
            if (!d.isVisible) d.isVisible = true
        },
    ) {
        YarthornTheme(dark = AppSettings.dark ?: isSystemInDarkTheme()) {
            Column(Modifier.fillMaxSize().background(Tg.colors.surface).border(1.dp, Tg.colors.divider)) {
                Notifier.cards.forEach { card -> androidx.compose.runtime.key(card.chatId) { CardView(card, replying == card.chatId) { replying = if (it) card.chatId else null } } }
            }
        }
    }
}

@Composable
private fun CardView(card: Notifier.Card, replying: Boolean, onReply: (Boolean) -> Unit) {
    val c = Tg.colors
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    // под курсором и при ответе не исчезает
    LaunchedEffect(card, hovered, replying) { if (!hovered && !replying) { delay(6_000); Notifier.cards.remove(card) } }
    // карточка не должна забирать фокус клавиатуры: пробел в ответе «нажал» бы на неё
    Column(Modifier.hoverable(src).focusProperties { canFocus = replying }.clickable(enabled = !replying) { Notifier.clear(card.chatId); Notifier.openChat(card.chatId) }) {
        Row(Modifier.fillMaxWidth().height(CARD_H.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val chat = Xmpp.chat(card.chatId)
            if (AppSettings.notificationText && card.chatId.isNotEmpty()) Avatar(chat?.contact?.name ?: card.title, 48.dp, card.chatId, chat?.contact?.avatar)
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.title + if (card.count > 1) "  (${card.count})" else "", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(card.text, color = c.sub, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column {
                IconBtn(Ico.CLOSE, t("Закрыть"), size = 30.dp) { Notifier.clear(card.chatId) }
                if (!replying && card.chatId.isNotEmpty()) IconBtn(Ico.REPLY, t("Ответить"), size = 30.dp) { onReply(true) }
            }
        }
        if (replying) Box(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 14.dp)) {
            var text by remember { mutableStateOf("") }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                // окно получает фокус не сразу - просим, пока курсор не встанет в поле
                repeat(20) { delay(80); if (!Typing.on) runCatching { focus.requestFocus() } }
            }
            Field(text, { text = it }, t("Ответить…"), Modifier.fillMaxWidth().focusRequester(focus).onEnter {
                if (text.isNotBlank()) { Xmpp.send(card.chatId, text.trim()); Xmpp.markReadNow(card.chatId); onReply(false); Notifier.clear(card.chatId) }
            })
        }
    }
}

/** Запуск вместе с Windows - только у установленной программы: у запущенной из студии нет своего .exe. */
object Autostart {
    private const val KEY = """Software\Microsoft\Windows\CurrentVersion\Run"""
    private const val NAME = "Yarthorn"
    private val exe: String? = System.getProperty("jpackage.app-path")
    val available: Boolean get() = isWindows && exe != null
    var on by mutableStateOf(available && runCatching { Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME) }.getOrDefault(false))
        private set

    fun set(v: Boolean) {
        runCatching {
            if (v) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, "\"$exe\" --hidden")
            else Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
            on = v
        }.onFailure { Xmpp.showToast(t("Не удалось изменить автозапуск")) }
    }
}
