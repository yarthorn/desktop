package com.yarthorn.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.ui.theme.Tg
import com.yarthorn.messenger.ui.theme.TgColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Значки из макета: контуры в сетке 20×20. */
enum class Ico(internal val d: String, internal val fill: Boolean = false, internal val grid: Float = 20f) {
    MENU("M3 5.5H17M3 10H17M3 14.5H17"),
    BAN("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M5.1 5.1L14.9 14.9"),
    SEARCH("M14.2 9A5.2 5.2 0 1 1 3.8 9A5.2 5.2 0 1 1 14.2 9M13 13L17 17"),
    PANEL("M5 4H15A2 2 0 0 1 17 6V14A2 2 0 0 1 15 16H5A2 2 0 0 1 3 14V6A2 2 0 0 1 5 4M12.5 4V16"),
    CLOSE("M5 5L15 15M15 5L5 15"),
    BACK("M12 4L6 10L12 16"),
    SMILE("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M7 12C8.5 14 11.5 14 13 12M7.5 8V8.01M12.5 8V8.01"),
    SEND("M3.5 3.5L17 10L3.5 16.5L5.5 10ZM5.5 10H11"),
    CHECK("M4 10.5L8 14.5L16 5.5"),
    REPLY("M8 5L4 9L8 13M4 9H11C14 9 16 11 16 14"),
    EDIT("M4 16L4.8 12.5L13 4.300L15.7 7L7.5 15.200Z"),
    COPY("M7 7H16V16H7ZM13 7V4H4V13H7"),
    TRASH("M4.500 6H15.500M8 6V4H12V6M6 6L6.700 16H13.300L14 6"),
    FILE("M5 3H11.500L15 6.500V17H5ZM11.500 3V6.500H15"),
    DOWN("M4 7L10 13L16 7"),
    PLUS("M10 4V16M4 10H16"),
    LOCK("M5 9H15V16H5ZM7 9V6.500A3 3 0 0 1 13 6.500V9"),
    MUTE("M4 8H7L11 5V15L7 12H4ZM13.500 8L17 12M17 8L13.500 12"),
    PIN("M7 3H13L12 9L14 11H6L8 9ZM10 11V17"),
    BOOKMARK("M6 3.500H14V16.500L10 13L6 16.500Z"),
    PEOPLE("M10.500 7A3 3 0 1 1 4.500 7A3 3 0 1 1 10.500 7M2 16C2 11.500 13 11.500 13 16M13 4.500A3 3 0 0 1 13 9.500M15 12C17 12.500 18 14 18 16"),
    GEAR("M12.500 10A2.500 2.500 0 1 1 7.500 10A2.500 2.500 0 1 1 12.500 10M10 3V5M10 15V17M3 10H5M15 10H17M5 5L6.500 6.500M13.500 13.500L15 15M15 5L13.500 6.500M6.500 13.500L5 15"),
    EXIT("M12 4H5V16H12M9 10H17M14 7L17 10L14 13"),
    CLIP("M14.500 9L9 14.500A3.200 3.200 0 0 1 4.500 10L11 3.500A2.200 2.200 0 0 1 14.200 6.600L8 12.800A1 1 0 0 1 6.500 11.300L11.500 6.300"),
    MIC("M10 3A2.500 2.500 0 0 1 12.500 5.500V9.500A2.500 2.500 0 0 1 7.500 9.500V5.500A2.500 2.500 0 0 1 10 3M4.500 9.500A5.500 5.500 0 0 0 15.500 9.500M10 15V17.500"),
    PLAY("M6.500 4L16 10L6.500 16Z", fill = true),
    PAUSE("M6 4.500H8.700V15.500H6ZM11.300 4.500H14V15.500H11.300Z", fill = true),
    PHONE("M5.500 3.500L8 4L9 7.500L7.300 9A9 9 0 0 0 11 12.700L12.500 11L16 12L16.500 14.500A2 2 0 0 1 14.500 16.500A11.500 11.500 0 0 1 3.500 5.500A2 2 0 0 1 5.500 3.500"),
    HANGUP("M2.500 12.500C2.500 7 17.500 7 17.500 12.500L16.800 14L13 13L12.700 10.700A9 9 0 0 0 7.300 10.700L7 13L3.200 14Z", fill = true),
    VIDEO("M3.500 5.500H12V14.500H3.500ZM12 9L16.500 6.500V13.500L12 11"),
    ARCHIVE("M3 4.500H17V7.500H3ZM4.200 7.500V15.500H15.800V7.500M8 10.500H12"),
    FORWARD("M12 5L16 9L12 13M16 9H9C6 9 4 11 4 14"),
    LEFT("M12.500 4L6.500 10L12.500 16"),
    RIGHT("M7.500 4L13.500 10L7.500 16"),
    SCREEN("M3 4.500H17V13.500H3ZM7.500 16.500H12.500M10 11V7M8 8.800L10 6.800L12 8.800"),
    STICKER("M4 4H16V11L11 16H4ZM16 11H11V16M7.500 8V8.010M12.500 8V8.010M7.500 11C8.300 12 9 12.300 10 12.300"),
    PHOTO("M3 5H17V15H3ZM3 13L7.500 9L11 12.300L13 10.500L17 13.500M13.500 7.700V7.710"),
    FULL("M3.500 7.500V3.500H7.500M12.500 3.500H16.500V7.500M16.500 12.500V16.500H12.500M7.500 16.500H3.500V12.500"),
    SAVE("M10 3.500V12M6.500 8.700L10 12.200L13.500 8.700M4 15.500H16"),
    SELECT("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M6.800 10.200L9 12.400L13.300 7.800"),
    // эти нарисованы в сетке 24×24
    CHATS("M5.5 5H18.5A2 2 0 0 1 20.5 7V15A2 2 0 0 1 18.5 17H11L6.5 20.5V17H5.5A2 2 0 0 1 3.500 15V7A2 2 0 0 1 5.500 5Z", grid = 24f),
    USER("M8 8.5A4 4 0 1 0 16 8.5A4 4 0 1 0 8 8.5M4.5 20C5.500 16 8.500 14.500 12 14.500S18.500 16 19.500 20", grid = 24f),
    BELL("M6 16.500V11A6 6 0 0 1 18 11V16.500L19.500 18H4.500ZM10 20.500H14", grid = 24f),
    BRUSH("M19.500 4.500C15.500 5.500 11.500 9.500 10 12.500L12 14.500C15 13 19 9 19.500 4.500ZM9 14C7 14 6 15.500 6 17S5 19 4 19C6 20.500 11 20.500 11 16.500", grid = 24f),
    GLOBE("M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M3.500 12H20.500M12 3.500C17 8.500 17 15.500 12 20.500C7 15.500 7 8.500 12 3.500", grid = 24f),
    INFO("M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M12 11V16M12 8V8.100", grid = 24f),
    KEY("M4 15.5A4 4 0 1 0 12 15.5A4 4 0 1 0 4 15.5M11 12.500L19.500 4M16 7.500L19 10.500", grid = 24f),
    CLOCK("M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12M12 7V12.300L15.500 14.300", grid = 24f),
    SWAP("M5 9H18L14.500 5.500M19 15H6L9.500 18.500", grid = 24f),
    SOUND("M4.500 9.500V14.500H8L12.500 18.500V5.500L8 9.500ZM16 9A4 4 0 0 1 16 15M18.500 6.500A8 8 0 0 1 18.500 17.500", grid = 24f),
    FACE("M4.500 8.500V4.500H8.500M15.500 4.500H19.500V8.500M19.500 15.500V19.500H15.500M8.500 19.500H4.500V15.500M9 10V11M15 10V11M12 9.500V13H11M9 15.500C10.700 16.800 13.300 16.800 15 15.500", grid = 24f),
    TRAY("M4.500 5.500H19.500V18.500H4.500ZM4.500 9H19.500M9.500 13.500L12 16L14.500 13.500", grid = 24f),
    WINLOCK("M3.500 5H20.500V16.500H3.500ZM9 20H15M10 10.500H14V13.500H10ZM10.700 10.500V9.500A1.300 1.300 0 0 1 13.300 9.500V10.500", grid = 24f),
}

@Composable
fun Icon(ico: Ico, size: Dp = 20.dp, tint: Color = Tg.colors.sub, modifier: Modifier = Modifier, slash: Boolean = false) {
    val path = remember(ico) { PathParser().parsePathString(ico.d).toPath() }
    Canvas(modifier.size(size)) {
        scale(this.size.minDimension / ico.grid, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            if (ico.fill) drawPath(path, tint)
            else drawPath(path, tint, style = Stroke(ico.grid * 0.078f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (slash) drawLine(tint, androidx.compose.ui.geometry.Offset(3f, 3f), androidx.compose.ui.geometry.Offset(ico.grid - 3f, ico.grid - 3f), ico.grid * 0.078f, StrokeCap.Round)
        }
    }
}

/** Цвет под курсором: лёгкая вуаль поверх любой панели. */
val TgColors.hover: Color get() = if (isDark) Color(0x0FFFFFFF) else Color(0x0D000000)

/** Чем заливать поля ввода: на карточках и в окошках они темнее фона, иначе бы слились. */
val LocalField = staticCompositionLocalOf { Color.Unspecified }
val fieldColor: Color @Composable get() = LocalField.current.takeOrElse { Tg.colors.field }

@Composable
fun IconBtn(ico: Ico, label: String, modifier: Modifier = Modifier, tint: Color = Tg.colors.sub, size: Dp = 42.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (hovered) Tg.colors.hover else Color.Transparent)
            .hoverable(src).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(ico, if (size < 34.dp) 17.dp else 21.dp, tint) }
}

/** Круглая кнопка с заливкой: микрофон, отправить, действия со звонком. */
@Composable
fun RoundBtn(ico: Ico, label: String, size: Dp = 48.dp, fill: Color = Tg.colors.pill, tint: Color = Tg.colors.accent, slash: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.size(size).clip(CircleShape).background(fill).clickable(onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(ico, size * 0.44f, tint, slash = slash)
    }

/** Строка меню или настроек. */
@Composable
fun MenuRow(ico: Ico?, title: String, color: Color = Tg.colors.textPrimary, height: Dp = 40.dp, sub: String? = null, onClick: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = height).background(if (hovered) Tg.colors.hover else Color.Transparent)
            .hoverable(src).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = if (sub == null) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ico != null) {
            Icon(ico, 21.dp, if (color == Tg.colors.textPrimary) Tg.colors.sub else color)
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = color, fontSize = 15.sp)
            if (sub != null) Text(sub, color = Tg.colors.sub, fontSize = 13.sp, lineHeight = 17.sp)
        }
        trailing()
    }
}

/** Карточка: несколько строк одним блоком. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    CompositionLocalProvider(LocalField provides Tg.colors.surface) {
        Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Tg.colors.field).padding(vertical = 4.dp), content = content)
    }

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = Tg.colors.sub) = Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp, modifier = modifier)

/** То, что важно не пропустить. */
@Composable
fun Warning(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Tg.colors.warnText, fontSize = 13.5.sp, lineHeight = 18.sp, modifier = modifier.fillMaxWidth().background(Tg.colors.warnBg, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp))

@Composable
fun Value(text: String) = Text(text, color = Tg.colors.sub, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))

/** Переключатель из нескольких слов: язык, эмодзи или стикеры. */
@Composable
fun <T> Segments(items: List<Pair<T, String>>, current: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val c = Tg.colors
    Row(modifier.clip(RoundedCornerShape(21.dp)).background(fieldColor).padding(4.dp)) {
        items.forEach { (v, name) ->
            val on = v == current
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(17.dp)).background(if (on) c.pill else Color.Transparent).clickable { onPick(v) }, contentAlignment = Alignment.Center) {
                Text(name, color = if (on) c.accent else c.sub, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
fun LinkText(text: String, color: Color = Tg.colors.accent, onClick: () -> Unit) =
    Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp))

@Composable
fun Logo(size: Dp) = androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource("icon.png"), null, Modifier.size(size))

/** Надпись yarthorn из логотипа. */
@Composable
fun Wordmark(height: Dp, modifier: Modifier = Modifier) = androidx.compose.foundation.Image(
    androidx.compose.ui.res.painterResource("wordmark.xml"), "Yarthorn", modifier.height(height),
    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Tg.colors.textPrimary),
)

@Composable
fun Toggle(on: Boolean) {
    val c = Tg.colors
    Box(
        Modifier.size(42.dp, 25.dp).background(if (on) c.button else c.quiet, RoundedCornerShape(13.dp)).padding(3.5.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(18.dp).background(Color.White, CircleShape)) }
}

// ------------------------------------------------------------------ аватарки

private val images = ConcurrentHashMap<String, ImageBitmap>()

private fun initials(name: String) =
    name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { String(Character.toChars(it.codePointAt(0))).uppercase() }

@Composable
fun Avatar(name: String, size: Dp, key: String, image: String?, saved: Boolean = false) {
    val bmp by produceState(image?.let { images[it] }, image) {
        value = image?.let { path ->
            images[path] ?: withContext(Dispatchers.IO) {
                runCatching { org.jetbrains.skia.Image.makeFromEncoded(File(path).readBytes()).toComposeImageBitmap() }.getOrNull()
            }?.also { images[path] = it }
        }
    }
    val b = bmp
    if (b != null) {
        Image(b, name, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
        return
    }
    val c = Tg.colors
    Box(Modifier.size(size).background(c.avatar, CircleShape), contentAlignment = Alignment.Center) {
        if (saved) Icon(Ico.BOOKMARK, size * 0.44f, c.accent)
        else Text(initials(name), color = c.accent, fontWeight = FontWeight.Medium, fontSize = (size.value * 0.36f).sp)
    }
}
