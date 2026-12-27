package com.hermes.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.bots.BotOrb
import com.hermes.mobile.ui.bots.OrbState
import com.hermes.mobile.ui.theme.HermesColors

data class BottomBarItem(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val badge: Int = 0,
    /** Doluysa simge yerine canlı bot küresi çizilir (palet, kanat, durum). */
    val orb: Triple<String, String, OrbState>? = null,
    val onClick: () -> Unit,
)

/**
 * Alt çubuk. Material çubuğu altı sekmede dar telefonda sıkışıyordu; bu sürümde her hücre
 * eşit pay alır, seçim göstergesi hücreye sığar ve Botlar canlı küreyle durur.
 */
@Composable
fun HermesBottomBar(items: List<BottomBarItem>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(HermesColors.Surface).navigationBarsPadding().padding(horizontal = 6.dp).heightIn(min = 66.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val tint by animateColorAsState(if (item.selected) HermesColors.Midground else HermesColors.TextFaint, label = "sekme")
            val back by animateColorAsState(if (item.selected && item.orb == null) HermesColors.Midground.copy(alpha = 0.18f) else Color.Transparent, label = "sekme-zemin")
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.medium).selectable(selected = item.selected, role = Role.Tab, onClick = item.onClick).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                BadgedBox(badge = { if (item.badge > 0) Badge { Text(if (item.badge > 99) "99+" else item.badge.toString()) } }) {
                    Box(Modifier.width(44.dp).height(32.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
                        val orb = item.orb
                        if (orb == null) Icon(item.icon, null, tint = tint, modifier = Modifier.size(23.dp))
                    }
                    item.orb?.let { (p, w, s) ->
                        // Küre hücreden biraz taşar: çubuğun ortasında yaşayan tek öğe.
                        Box(Modifier.width(48.dp).height(32.dp), contentAlignment = Alignment.Center) {
                            BotOrb(p, w, Modifier.requiredSize(if (item.selected) 46.dp else 42.dp), s, calm = true)
                        }
                    }
                }
                Text(item.label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}


