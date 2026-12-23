package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.ConnectedProvider
import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.ProviderAuth
import com.hermes.mobile.data.ProviderGuide
import com.hermes.mobile.data.ProviderHubLogic
import com.hermes.mobile.ui.theme.HermesColors

/**
 * Resmî uygulamadaki Sağlayıcılar ekranının karşılığı:
 * bağlı hesaplar (yeşil nokta, aktif rozeti) ve henüz bağlı olmayan
 * sağlayıcılar (hesap / API anahtarı bilgisi) tek listede aranabilir.
 *
 * Ekran salt okunurdur: hesap ekleme sunucu yapılandırmasında yapılır.
 */
@Composable
internal fun ProvidersScreen(
    providers: List<ModelProvider>,
    modifier: Modifier = Modifier,
    onLoad: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val hub = remember(providers, query) { ProviderHubLogic.build(providers, query) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            placeholder = {
                Text(
                    S.t2("Sağlayıcı ara", "Search providers"),
                    color = HermesColors.TextMuted,
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = HermesColors.TextMuted,
                )
            },
        )

        if (providers.isEmpty()) {
            HermesCard(Modifier.fillMaxWidth()) {
                Text(
                    S.t2("Sağlayıcı listesi henüz gelmedi", "Provider list has not arrived yet"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    S.t2(
                        "Sunucudaki bağlı hesapları görmek için model listesini yükle.",
                        "Load the model list to see the accounts connected on the server.",
                    ),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.heightIn(min = 4.dp))
                OutlinedButton(onClick = onLoad, enabled = true) {
                    Text(S.t2("Modelleri yükle", "Load models"), color = HermesColors.TextPrimary)
                }
            }
        }

        if (hub.connected.isNotEmpty()) {
            SectionLabel(S.t2("Bağlı sağlayıcılar (${hub.connected.size})", "Connected providers (${hub.connected.size})"))
            hub.connected.forEach { item -> ConnectedProviderCard(item) }
        } else if (providers.isNotEmpty() && hub.query.isBlank()) {
            Text(
                S.t2(
                    "Sunucu bu an için bağlı sağlayıcı bildirmedi.",
                    "The server did not report any connected providers right now.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (hub.other.isNotEmpty()) {
            SectionLabel(S.t2("Diğer sağlayıcılar (${hub.other.size})", "Other providers (${hub.other.size})"))
            hub.other.forEach { guide -> OtherProviderCard(guide) }
        }

        if (providers.isNotEmpty() && hub.connected.isEmpty() && hub.other.isEmpty() && hub.query.isNotBlank()) {
            Text(
                S.t2("Aramanla eşleşen sağlayıcı yok.", "No provider matches your search."),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text(
            S.t2(
                "Hesaplar sunucu tarafında yönetilir; bu ekran salt okunurdur.",
                "Accounts are managed on the server; this screen is read-only.",
            ),
            color = HermesColors.TextFaint,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun ConnectedProviderCard(item: ConnectedProvider) {
    HermesCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusDot(HermesColors.Online, 10)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        item.name,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    AuthBadge(item.auth)
                    if (item.isCurrent) {
                        Text(
                            S.t2("aktif", "active"),
                            color = HermesColors.Focus,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                val detail = buildString {
                    append(S.t2("${item.modelCount} model", "${item.modelCount} models"))
                    if (item.unavailableCount > 0) {
                        append(" · ")
                        append(S.t2("${item.unavailableCount} kullanılamaz", "${item.unavailableCount} unavailable"))
                    }
                }
                Text(
                    detail,
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun OtherProviderCard(guide: ProviderGuide) {
    HermesCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = HermesColors.TextFaint,
                modifier = Modifier.padding(top = 2.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        guide.name,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    AuthBadge(guide.auth)
                }
                Text(
                    S.t2(guide.hintTr, guide.hintEn),
                    color = HermesColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun AuthBadge(auth: ProviderAuth) {
    val tint: Color = when (auth) {
        ProviderAuth.ACCOUNT -> HermesColors.Online
        ProviderAuth.API_KEY -> HermesColors.Busy
        ProviderAuth.SERVER -> HermesColors.Focus
    }
    Text(
        S.t2(auth.labelTr, auth.labelEn),
        color = tint,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(tint.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
