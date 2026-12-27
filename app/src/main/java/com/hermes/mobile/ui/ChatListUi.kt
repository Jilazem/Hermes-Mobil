package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.ui.theme.HermesColors

/**
 * Satır durumunun uygulama genelindeki tek sağlayıcısı.
 *
 * MainActivity okuma kaydı, onay kutusu ve bildirimlerden çözücüyü kurar;
 * ana duvar satırı ve çekmece satırı aynı çözücüyü okur. Snapshot durumu olduğu
 * için çözücü değişince okuyan satırlar yeniden çizilir.
 */
object ChatRowStates {
    var resolver: (DrawerRow) -> ChatRowState by mutableStateOf({ _: DrawerRow -> ChatRowState.IDLE })
}

/** Sohbetler listesinin üstündeki tek sıra süzgeç çipi. */
@Composable
internal fun ChatFilterChipRow(
    selected: ChatListFilter,
    counts: Map<ChatListFilter, Int>,
    onSelect: (ChatListFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val en = S.lang == Lang.EN
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatListFilter.entries.forEach { f ->
            val isSel = f == selected
            val count = counts[f] ?: 0
            val urgent = f == ChatListFilter.NeedsYou && count > 0
            val bg = when {
                isSel -> HermesColors.Midground
                urgent -> HermesColors.Busy.copy(alpha = 0.16f)
                else -> HermesColors.SurfaceCard
            }
            val fg = when {
                isSel -> HermesColors.OnAccent
                urgent -> HermesColors.Busy
                else -> HermesColors.TextSecondary
            }
            Surface(
                onClick = { onSelect(f) },
                shape = RoundedCornerShape(16.dp),
                color = bg,
                // Çerçeve Surface'ın kendi kenarlığı olmalı: modifier ile verilince 48dp
                // dokunma alanının dışına çiziliyor ve çip çift çerçeveli görünüyordu.
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (isSel) HermesColors.Midground else HermesColors.Border,
                ),
            ) {
                Text(
                    text = chatFilterLabel(f, count, en),
                    color = fg,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSel || urgent) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Okunmamış sayı rozeti (WhatsApp/Telegram kalıbı). */
@Composable
internal fun UnreadCountBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(HermesColors.Midground)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = unreadBadgeText(count),
            color = HermesColors.OnAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
