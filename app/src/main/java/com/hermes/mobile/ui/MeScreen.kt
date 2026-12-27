package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesColors

/** Ben ekranının bir satırı; [key] gezinmenin hedefini söyler. */
data class MeItem(val key: String, val title: String, val subtitle: String, val badge: Int = 0)

/**
 * 4. aşama: eski Kontrol çip şeridindeki her hedef ve Asistanlar burada düz bir
 * liste olur. Hiçbir ekran kaybolmasın diye liste testle sabitlenir.
 */
object MeMenu {
    const val BOTS = "bots"
    const val SETTINGS = "settings"
    const val SERVERS = "servers"
    const val PHONE = "phone"
    const val PANEL = "panel"
    const val TASKS = "tasks"
    const val NOTIFICATIONS = "notifications"
    const val FOLLOWING = "following"
    const val MODULES = "modules"
    const val WEB = "web"
    const val SEARCH = "search"

    fun items(unreadNotifications: Int, serverName: String): List<MeItem> = listOf(
        MeItem(SEARCH, "Ara", "Sohbet, proje, esas no ve yapılacaklarda"),
        MeItem(BOTS, "Botlar", "Telefon botların ve Hermes ajanları"),
        MeItem(NOTIFICATIONS, "Bildirimler", "Gelen bildirimler ve geçmişi", badge = unreadNotifications.coerceAtLeast(0)),
        MeItem(FOLLOWING, "Takip", "Takibe aldığın sohbetler"),
        MeItem(TASKS, "Görevler", "Bot çalışma alanındaki görevler"),
        MeItem(PHONE, "Telefon ve makrolar", "Telefon araçları, makrolar ve otomasyonlar"),
        MeItem(PANEL, "Pano ve terminal", "Sunucu durumu, kayıtlar ve terminal"),
        MeItem(MODULES, "Modüller", "Formlar ve modüller"),
        MeItem(SERVERS, "Sunucular ve bağlantı", serverName.ifBlank { "Sunucu adresleri ve profiller" }),
        MeItem(WEB, "Web sohbet", "Hermes web arayüzü (ayrı pencere)"),
        MeItem(SETTINGS, "Ayarlar", "Görünüm, ses, onaylar, yedekleme ve tanı"),
    )

    fun titleOf(key: String): String = items(0, "").firstOrNull { it.key == key }?.title.orEmpty()
}

private fun iconOf(key: String): ImageVector = when (key) {
    MeMenu.BOTS -> Icons.Default.SmartToy
    MeMenu.NOTIFICATIONS -> Icons.Default.NotificationsNone
    MeMenu.FOLLOWING -> Icons.Default.StarOutline
    MeMenu.TASKS -> Icons.Default.TaskAlt
    MeMenu.PHONE -> Icons.Default.PhoneAndroid
    MeMenu.PANEL -> Icons.Default.GridView
    MeMenu.MODULES -> Icons.Default.Extension
    MeMenu.SERVERS -> Icons.Default.Dns
    MeMenu.WEB -> Icons.Default.Language
    MeMenu.SEARCH -> Icons.Default.Search
    else -> Icons.Default.Settings
}

@Composable
fun MeScreen(
    serverName: String,
    unreadNotifications: Int,
    onOpen: (String) -> Unit,
    /** 5. aşama: sabah özeti bildirimi (varsayılan kapalı). */
    morningBriefOn: Boolean = false,
    onToggleMorningBrief: ((Boolean) -> Unit)? = null,
) {
    val items = MeMenu.items(unreadNotifications, serverName)
    LazyColumn(
        Modifier.fillMaxSize().background(HermesColors.Background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Ben",
                color = HermesColors.TextPrimary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (onToggleMorningBrief != null) {
            item(key = "morning") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(HermesColors.SurfaceCard, RoundedCornerShape(14.dp))
                        .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp))
                        .clickable { onToggleMorningBrief(!morningBriefOn) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.WbSunny, contentDescription = null, tint = HermesColors.Midground)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sabah özeti", color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (morningBriefOn) "Açık · her sabah 08:30 sonrası tek bildirim"
                            else "Kapalı · açınca her sabah tek bildirim gelir",
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = morningBriefOn,
                        onCheckedChange = { onToggleMorningBrief(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = HermesColors.Midground),
                    )
                }
            }
        }
        items(items, key = { it.key }) { item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.SurfaceCard, RoundedCornerShape(14.dp))
                    .border(1.dp, HermesColors.Border, RoundedCornerShape(14.dp))
                    .clickable { onOpen(item.key) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(iconOf(item.key), contentDescription = null, tint = HermesColors.Midground)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = HermesColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                    Text(
                        item.subtitle,
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.badge > 0) {
                    Box(
                        Modifier.background(HermesColors.Midground, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            if (item.badge > 99) "99+" else item.badge.toString(),
                            color = HermesColors.OnAccent,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = HermesColors.TextFaint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** Ben altındaki bir ekranın üst satırı: geri oku Ben listesine döner. */
@Composable
fun MeSubHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(HermesColors.Surface)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Ben", tint = HermesColors.TextSecondary)
        }
        Text("Ben", color = HermesColors.TextMuted, style = MaterialTheme.typography.labelLarge)
        Text(" › ", color = HermesColors.TextFaint, style = MaterialTheme.typography.labelLarge)
        Text(
            title,
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
