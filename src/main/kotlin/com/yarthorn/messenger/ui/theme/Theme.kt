package com.yarthorn.messenger.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.data.AppSettings

/**
 * Палитра десктопа. Скруглённые панели [surface] лежат на более тёмном (или сером) [base], карточки и поля
 * внутри них - [field], всплывающее - [up]. Синее только важное: кнопки, непрочитанное, свои сообщения.
 */
@Immutable
data class TgColors(
    val isDark: Boolean,
    val base: Color,
    val surface: Color,
    val field: Color,
    val up: Color,
    val textPrimary: Color,
    val sub: Color,
    val divider: Color,
    /** Цветной текст и значки. */
    val accent: Color,
    /** Заливка кнопок и счётчиков: на ней читается белый. */
    val button: Color,
    /** Тихая заливка цвета: выбранная вкладка, аватарка без фото. */
    val pill: Color,
    /** Аватарка без фото: чуть ярче, чтобы не терялась на выбранной строке. */
    val avatar: Color,
    /** Выбранная строка списка. */
    val selected: Color,
    val bubbleIn: Color,
    val bubbleOut: Color,
    val bubbleOutText: Color,
    val timeOut: Color,
    /** Выключенный переключатель, непроигранная часть голосового. */
    val quiet: Color,
    val danger: Color,
    val warnBg: Color,
    val warnText: Color,
)

private val Dark = TgColors(
    isDark = true,
    base = Color(0xFF0F1011),
    surface = Color(0xFF1A1B1D),
    field = Color(0xFF25272A),
    up = Color(0xFF26282B),
    textPrimary = Color(0xFFF2F3F4),
    sub = Color(0xFFA0A5AB),
    divider = Color(0xFF292B2E),
    accent = Color(0xFF7AB8F5),
    button = Color(0xFF3779BC),
    pill = Color(0xFF26425C),
    avatar = Color(0xFF2E5478),
    selected = Color(0xFF233443),
    bubbleIn = Color(0xFF2A2C2F),
    bubbleOut = Color(0xFF214B73),
    bubbleOutText = Color(0xFFFFFFFF),
    timeOut = Color(0xFFB4CFE8),
    quiet = Color(0xFF666C73),
    danger = Color(0xFFFF8F88),
    warnBg = Color(0xFF3A2324),
    warnText = Color(0xFFFFC9C4),
)

private val Light = TgColors(
    isDark = false,
    base = Color(0xFFECEEF1),
    surface = Color(0xFFFFFFFF),
    field = Color(0xFFF0F2F4),
    up = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF15171A),
    sub = Color(0xFF5D646C),
    divider = Color(0xFFE6E8EB),
    accent = Color(0xFF1C69B3),
    button = Color(0xFF2472BD),
    pill = Color(0xFFCFE3F7),
    avatar = Color(0xFFBFDBF5),
    selected = Color(0xFFDFECF9),
    bubbleIn = Color(0xFFECEEF1),
    bubbleOut = Color(0xFFD3E7FB),
    bubbleOutText = Color(0xFF14191F),
    timeOut = Color(0xFF476581),
    quiet = Color(0xFFA3ABB4),
    danger = Color(0xFFB93430),
    warnBg = Color(0xFFFBE6E4),
    warnText = Color(0xFF8C2723),
)

/** Цвета на выбор; 0 - синий, как задумано. */
val ACCENTS: List<Long> = listOf(0L, 0xFF2A8260, 0xFF7A63C9, 0xFFB4601F, 0xFFB84A83, 0xFF697480)

fun buildColors(dark: Boolean, accent: Long): TgColors {
    val base = if (dark) Dark else Light
    // цвет, выбранный в прежнем виде, мог быть и другим - тогда синий
    if (accent == 0L || accent !in ACCENTS) return base
    val a = Color(accent)
    return if (dark) base.copy(
        accent = lerp(a, Color.White, 0.45f),
        button = a,
        pill = a.copy(alpha = 0.42f).compositeOver(base.surface),
        avatar = a.copy(alpha = 0.55f).compositeOver(base.surface),
        selected = a.copy(alpha = 0.24f).compositeOver(base.surface),
        bubbleOut = lerp(a, Color.Black, 0.42f),
        timeOut = lerp(a, Color.White, 0.68f),
    ) else base.copy(
        accent = lerp(a, Color.Black, 0.18f),
        button = a,
        pill = lerp(Color.White, a, 0.24f),
        avatar = lerp(Color.White, a, 0.32f),
        selected = lerp(Color.White, a, 0.15f),
        bubbleOut = lerp(Color.White, a, 0.2f),
        timeOut = lerp(a, Color.Black, 0.45f),
    )
}

/** Roboto лежит в программе: вид одинаковый на любом компьютере и такой же, как на телефоне. */
val AppFont = FontFamily(
    Font("font/roboto_400.ttf", FontWeight.Normal),
    Font("font/roboto_500.ttf", FontWeight.Medium),
    Font("font/roboto_600.ttf", FontWeight.SemiBold),
    Font("font/roboto_700.ttf", FontWeight.Bold),
)

private val AppTypography: Typography = Typography().let { t ->
    fun TextStyle.app() = copy(fontFamily = AppFont, letterSpacing = 0.sp, lineHeight = TextUnit.Unspecified)
    t.copy(bodyLarge = t.bodyLarge.app(), bodyMedium = t.bodyMedium.app(), bodySmall = t.bodySmall.app(), labelLarge = t.labelLarge.app(), titleMedium = t.titleMedium.app())
}

private val LocalTgColors = staticCompositionLocalOf { Dark }

/** Доступ к палитре: `Tg.colors.surface`. */
object Tg {
    val colors: TgColors
        @Composable
        @ReadOnlyComposable
        get() = LocalTgColors.current
}

@Composable
fun YarthornTheme(dark: Boolean, content: @Composable () -> Unit) {
    val tg = buildColors(dark, AppSettings.accent)
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = tg.accent, background = tg.base, surface = tg.surface, onBackground = tg.textPrimary, onSurface = tg.textPrimary,
    )
    CompositionLocalProvider(LocalTgColors provides tg) { MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content) }
}
