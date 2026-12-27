package com.yarthorn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yarthorn.messenger.ui.components.EMOJI_CATEGORIES
import com.yarthorn.messenger.ui.components.POPULAR_REACTIONS
import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.theme.Tg
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle

/** Цветной шрифт эмодзи системы: без него часть значков берётся из обычного шрифта и выходит чёрно-белой. */
val EmojiFont: FontFamily? = listOf("Segoe UI Emoji", "Apple Color Emoji", "Noto Color Emoji").firstNotNullOfOrNull { name ->
    runCatching { FontMgr.default.matchFamilyStyle(name, FontStyle.NORMAL)?.takeIf { it.familyName == name }?.let { FontFamily(Typeface(it)) } }.getOrNull()
}

/** Все эмодзи по разделам, набор общий с телефоном. [popular] - первым разделом частые реакции. */
@Composable
fun EmojiGrid(height: Dp, popular: Boolean, onPick: (String) -> Unit) {
    val c = Tg.colors
    val sections = remember(popular) { if (popular) listOf("Частые" to POPULAR_REACTIONS) + EMOJI_CATEGORIES else EMOJI_CATEGORIES }
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            sections.forEachIndexed { i, (name, list) ->
                Box(
                    Modifier.weight(1f, fill = false).size(36.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(if (tab == i) c.pill else Color.Transparent)
                        .clickable { tab = i }.semantics { contentDescription = t(name) },
                    contentAlignment = Alignment.Center,
                ) { Text(list.first(), fontSize = 16.sp, fontFamily = EmojiFont) }
            }
        }
        Text(t(sections[tab].first), color = c.sub, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, bottom = 2.dp))
        key(tab) {
            LazyVerticalGrid(GridCells.Adaptive(38.dp), Modifier.fillMaxWidth().height(height).padding(horizontal = 10.dp)) {
                items(sections[tab].second) { e ->
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).clickable { onPick(e) }, contentAlignment = Alignment.Center) { Text(e, fontSize = 22.sp, fontFamily = EmojiFont) }
                }
            }
        }
    }
}
