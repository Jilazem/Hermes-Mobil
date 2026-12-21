package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.data.DemoMask
import com.hermes.mobile.data.ModelProvider
import com.hermes.mobile.data.RECOMMENDED_MODELS
import com.hermes.mobile.data.isCurrentModelChoice
import com.hermes.mobile.data.thinkLabel
import com.hermes.mobile.data.thinkLevelsFor
import com.hermes.mobile.data.thinkSupported
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.MonoTextStyle

private data class ModelRow(
    val provider: String,
    val providerDisplay: String,
    val model: String,
    val label: String,
    val note: String,
    val seconds: Double?,
    val local: Boolean,
    val usable: Boolean,
    val broken: Boolean,
    val hidden: Boolean,
    val uses: Int,
) {
    val key: String get() = "$provider/$model"
}

private const val FILTER_ALL = "__all__"
private const val FILTER_QUICK = "__quick__"

/**
 * Antigravity (AGY) tarzı Model ve Düşünme Seçicisi (v9.2.0):
 * - Üstte aktif model kartı (temiz AGY adı, sağlayıcı rozeti, canlı durum)
 * - Hemen altında bütünleşik 5 kademeli AGY Düşünme (Reasoning) şeridi
 * - Sağlayıcı süzgeç çipleri (Tümü · Hızlı · Google Ultra · Yerel GX10 · Anthropic · …)
 * - Temiz kart satırları, kullanılabilir modeller önde, kilitli/gizliler isteğe bağlı açılır
 * - Kompakt "Bu sohbet / Varsayılan" kapsam anahtarı ve anlaşılır hata/yenileme kartı
 */
@OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)
@Composable
fun ModelPickerSheet(
    providers: List<ModelProvider>,
    currentModel: String?,
    loading: Boolean,
    brokenModels: Set<String>,
    hiddenModels: Set<String>,
    pinnedModels: List<String>,
    modelUsage: Map<String, Int>,
    recentModels: List<String> = emptyList(),
    currentThink: String? = null,
    onThinkChosen: (String) -> Unit = {},
    showBroken: Boolean,
    onToggleShowBroken: () -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleHidden: (String) -> Unit,
    onSelect: (provider: String, model: String, persist: Boolean, think: String?) -> Unit,
    onDismiss: () -> Unit,
    currentProvider: String? = null,
    error: String? = null,
    selecting: Boolean = false,
    onRefresh: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val en = S.lang == Lang.EN
    var query by remember { mutableStateOf("") }
    var persist by remember { mutableStateOf(false) }
    var pendingGlobal by remember { mutableStateOf<ModelRow?>(null) }
    var selectedProviderFilter by remember { mutableStateOf(FILTER_ALL) }

    fun thinkFor(model: String): String? = currentThink?.takeIf { thinkSupported(model, it) }

    fun choose(row: ModelRow) {
        if (selecting) return
        if (persist) pendingGlobal = row
        else onSelect(row.provider, row.model, false, thinkFor(row.model))
    }

    pendingGlobal?.let { row ->
        AlertDialog(
            onDismissRequest = { pendingGlobal = null },
            title = { Text(S.t2("Sunucu varsayılanını değiştir?", "Change server default?")) },
            text = {
                Text(
                    S.t2(
                        "${row.label} (${row.providerDisplay})\n\nBu seçim sunucunun config.yaml dosyasına yazılır ve diğer Hermes istemcilerini de etkiler.",
                        "${row.label} (${row.providerDisplay})\n\nThis writes the server's config.yaml and affects other Hermes clients too.",
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingGlobal = null
                    onSelect(row.provider, row.model, true, thinkFor(row.model))
                }) { Text(S.t2("Varsayılan yap", "Set default")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingGlobal = null }) { Text(S.t2("Vazgeç", "Cancel")) }
            },
        )
    }

    val q = query.trim().lowercase()

    val allRows = remember(providers, brokenModels, hiddenModels, modelUsage) {
        val recByKey = RECOMMENDED_MODELS.associateBy { "${it.provider}/${it.model}" }
        providers.flatMap { p ->
            val pDisplay = AgyModelDisplay.formatProviderName(p.slug, p.name)
            p.models
                .filterNot { m -> listOf("embedding", "reranker", "-asr-", "-ocr").any { m.contains(it, ignoreCase = true) } }
                .map { m ->
                    val key = "${p.slug}/$m"
                    val rec = recByKey[key]
                    ModelRow(
                        provider = p.slug,
                        providerDisplay = pDisplay,
                        model = m,
                        label = rec?.label ?: AgyModelDisplay.formatModelName(m).ifBlank { m },
                        note = rec?.note ?: p.priceLabel(m),
                        seconds = rec?.seconds,
                        local = rec?.local == true || AgyModelDisplay.isLocalProvider(p.slug, m),
                        usable = p.isUsable(m),
                        broken = key in brokenModels,
                        hidden = key in hiddenModels,
                        uses = modelUsage[key] ?: 0,
                    )
                }
        }
    }

    fun matches(r: ModelRow): Boolean {
        if (q.isEmpty()) return true
        return r.model.lowercase().contains(q) ||
            r.label.lowercase().contains(q) ||
            r.provider.lowercase().contains(q) ||
            r.providerDisplay.lowercase().contains(q)
    }

    val providerChips = remember(providers, allRows) {
        providers.mapNotNull { p ->
            val usableCount = allRows.count { it.provider == p.slug && it.usable && !it.hidden && !it.broken }
            if (usableCount == 0) null
            else Triple(p.slug, AgyModelDisplay.formatProviderName(p.slug, p.name), usableCount)
        }
    }

    // Hızlı Erişim: sabitlenen + son kullanılan + en sık kullanılan + önerilenler (tekilleştirilmiş)
    val quickRows = remember(allRows, pinnedModels, recentModels, q) {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<ModelRow>()
        fun addRow(r: ModelRow?) {
            if (r != null && !r.hidden && !r.broken && r.usable && matches(r) && seen.add(r.key)) {
                out += r
            }
        }
        pinnedModels.forEach { key -> addRow(allRows.firstOrNull { it.key == key }) }
        recentModels.forEach { key -> addRow(allRows.firstOrNull { it.key == key }) }
        allRows.filter { it.uses > 0 }.sortedByDescending { it.uses }.take(4).forEach(::addRow)
        RECOMMENDED_MODELS.forEach { rec ->
            addRow(allRows.firstOrNull { it.key == "${rec.provider}/${rec.model}" })
        }
        out
    }

    val listState = rememberLazyListState()
    LaunchedEffect(selectedProviderFilter, query) {
        listState.scrollToItem(0)
    }

    val activeDisplayName = currentModel?.takeIf { it.isNotBlank() }
        ?.let { DemoMask.model(AgyModelDisplay.formatModelName(it)) }
        ?: S.t2("Model seçilmedi", "No model selected")
    val activeProviderDisplay = AgyModelDisplay.formatProviderName(
        currentProvider,
        providers.firstOrNull { it.slug == currentProvider }?.name,
    )
    val usableTotalCount = remember(allRows) { allRows.count { it.usable && !it.broken && !it.hidden } }
    val hiddenOrUnavailableCount = remember(allRows) { allRows.count { !it.usable || it.broken || it.hidden } }
    val quickLabel = S.t2("Hızlı Erişim", "Quick Access")
    val allModelsLabel = S.t2("Sağlayıcılar", "Providers")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HermesColors.Background,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .heightIn(max = 680.dp),
        ) {
            // ── 1. AGY Üst Başlık ────────────────────────────────────
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "✦",
                    color = HermesColors.Midground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = S.t2("Model", "Model"),
                    color = HermesColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (usableTotalCount > 0) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(HermesColors.SurfaceDim)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "$usableTotalCount",
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))

                // Kompakt Kapsam Anahtarı (Bu sohbet / Varsayılan)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(HermesColors.SurfaceDim)
                        .border(1.dp, HermesColors.Border.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .padding(2.dp),
                ) {
                    ScopeSegment(
                        label = S.t2("Sohbet", "Chat"),
                        selected = !persist,
                        enabled = !selecting,
                        onClick = { persist = false },
                    )
                    ScopeSegment(
                        label = S.t2("Varsayılan", "Default"),
                        selected = persist,
                        enabled = !selecting,
                        onClick = { persist = true },
                    )
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !loading && !selecting,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(HermesColors.SurfaceCard)
                        .border(1.dp, HermesColors.Border, CircleShape),
                ) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 1.8.dp,
                            color = HermesColors.Midground,
                        )
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = S.t2("Yenile", "Refresh"),
                            tint = HermesColors.TextSecondary,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // ── 2. AGY Aktif Model Kartı ─────────────────────────────
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = HermesColors.SurfaceCard,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (selecting) HermesColors.Midground else HermesColors.Midground.copy(alpha = 0.4f),
                        RoundedCornerShape(14.dp),
                    ),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (currentModel.isNullOrBlank()) HermesColors.Busy else HermesColors.Online),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = activeDisplayName,
                            color = HermesColors.TextPrimary,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subLine = buildString {
                            if (activeProviderDisplay.isNotBlank()) append(activeProviderDisplay)
                            if (!currentModel.isNullOrBlank() && !activeDisplayName.equals(currentModel, ignoreCase = true)) {
                                if (isNotEmpty()) append(" · ")
                                append(DemoMask.model(currentModel))
                            }
                        }
                        if (subLine.isNotBlank()) {
                            Text(
                                text = subLine,
                                color = HermesColors.TextFaint,
                                style = MonoTextStyle,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (selecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = HermesColors.Midground,
                        )
                    } else if (!currentModel.isNullOrBlank()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(HermesColors.Online.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = S.t2("Aktif", "Active"),
                                color = HermesColors.Online,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // ── 3. AGY Bütünleşik Düşünme Seviyesi Şeridi ────────────
            val thinkLevels = remember(currentModel) { thinkLevelsFor(currentModel) }
            if (thinkLevels.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        Icons.Default.Psychology,
                        contentDescription = null,
                        tint = HermesColors.Midground,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = S.t2("Düşünme Seviyesi", "Thinking Effort"),
                        color = HermesColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HermesColors.SurfaceDim)
                        .border(1.dp, HermesColors.Border.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    thinkLevels.forEach { level ->
                        val selected = level == currentThink
                        val shortLabel = AgyModelDisplay.compactEffortBadge(level, en) ?: thinkLabel(level)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) HermesColors.SurfaceCard else Color.Transparent)
                                .then(
                                    if (selected) Modifier.border(
                                        1.dp,
                                        HermesColors.Midground.copy(alpha = 0.65f),
                                        RoundedCornerShape(9.dp),
                                    ) else Modifier
                                )
                                .clickable(enabled = !selecting) { onThinkChosen(level) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = shortLabel,
                                color = if (selected) HermesColors.Midground else HermesColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // ── 4. Arama Kutusu ──────────────────────────────────────
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                placeholder = {
                    Text(
                        S.t2("Model veya sağlayıcı ara…", "Search models or providers…"),
                        color = HermesColors.TextFaint,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, null, tint = HermesColors.TextMuted, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, null, tint = HermesColors.TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                } else null,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = HermesColors.Midground,
                    unfocusedBorderColor = HermesColors.Border,
                    focusedContainerColor = HermesColors.SurfaceDim,
                    unfocusedContainerColor = HermesColors.SurfaceDim,
                ),
                singleLine = true,
            )

            // ── 5. Sağlayıcı Süzgeç Çipleri ──────────────────────────
            if (providerChips.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ProviderFilterChip(
                        label = S.t2("Tümü", "All"),
                        selected = selectedProviderFilter == FILTER_ALL,
                        onClick = { selectedProviderFilter = FILTER_ALL },
                    )
                    if (quickRows.isNotEmpty()) {
                        ProviderFilterChip(
                            label = S.t2("Hızlı", "Quick"),
                            selected = selectedProviderFilter == FILTER_QUICK,
                            onClick = { selectedProviderFilter = FILTER_QUICK },
                        )
                    }
                    providerChips.forEach { (slug, displayName, count) ->
                        ProviderFilterChip(
                            label = "$displayName ($count)",
                            selected = selectedProviderFilter == slug,
                            onClick = {
                                selectedProviderFilter = if (selectedProviderFilter == slug) FILTER_ALL else slug
                            },
                        )
                    }
                }
            }

            // ── 6. Hata / Yüklenme Şeridi ────────────────────────────
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(HermesColors.Danger.copy(alpha = 0.12f))
                        .border(1.dp, HermesColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = HermesColors.Danger,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = error,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onRefresh,
                        enabled = !loading && !selecting,
                    ) {
                        Text(S.t2("Yenile", "Retry"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // ── 7. AGY Model Listesi ─────────────────────────────────
            val filteredProviders = remember(providers, selectedProviderFilter) {
                when (selectedProviderFilter) {
                    FILTER_ALL -> providers
                    FILTER_QUICK -> emptyList()
                    else -> providers.filter { it.slug == selectedProviderFilter }
                }
            }

            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (loading && allRows.isEmpty()) {
                    item(key = "loading") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = HermesColors.Midground,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                S.t2("Modeller sunucudan alınıyor…", "Loading models from server…"),
                                color = HermesColors.TextMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                // Hızlı Erişim Bölümü (Tümü veya Hızlı seçiliyken)
                if (quickRows.isNotEmpty() && (selectedProviderFilter == FILTER_ALL || selectedProviderFilter == FILTER_QUICK)) {
                    item(key = "hdr-quick") {
                        Text(
                            text = quickLabel.uppercase(),
                            color = HermesColors.TextFaint,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp, start = 2.dp),
                        )
                    }
                    items(quickRows, key = { "quick-${it.key}" }) { row ->
                        AgyModelCard(
                            row = row,
                            selected = isCurrentModelChoice(row.provider, row.model, currentProvider, currentModel),
                            pinned = row.key in pinnedModels,
                            selecting = selecting,
                            showProviderPill = true,
                            onSelect = { choose(row) },
                            onTogglePin = { onTogglePin(row.key) },
                            onToggleHidden = { onToggleHidden(row.key) },
                        )
                    }
                }

                // Sağlayıcı Grupları
                if (filteredProviders.isNotEmpty()) {
                    if (selectedProviderFilter == FILTER_ALL) {
                        item(key = "hdr-providers-root") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 2.dp, start = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = allModelsLabel.uppercase(),
                                    color = HermesColors.TextFaint,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.6.sp,
                                )
                                Spacer(Modifier.weight(1f))
                                if (hiddenOrUnavailableCount > 0) {
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onToggleShowBroken() }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            if (showBroken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = null,
                                            tint = HermesColors.TextMuted,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (showBroken) S.t2("Kilitlileri gizle", "Hide locked")
                                            else S.t2("$hiddenOrUnavailableCount gizli", "$hiddenOrUnavailableCount hidden"),
                                            color = HermesColors.TextMuted,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    filteredProviders.forEach { provider ->
                        val rows = allRows
                            .filter { it.provider == provider.slug && matches(it) }
                            .filter { showBroken || (it.usable && !it.broken && !it.hidden) }
                            .sortedByDescending { it.usable }
                        if (rows.isEmpty()) return@forEach

                        val pLabel = AgyModelDisplay.formatProviderName(provider.slug, provider.name)
                        item(key = "hdr-${provider.slug}") {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 2.dp, start = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = pLabel,
                                    color = HermesColors.TextSecondary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (provider.isCurrent) {
                                    Box(
                                        Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(HermesColors.Online),
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = "${rows.size}",
                                    color = HermesColors.TextFaint,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }

                        items(rows, key = { "all-${it.key}" }) { row ->
                            AgyModelCard(
                                row = row,
                                selected = isCurrentModelChoice(row.provider, row.model, currentProvider, currentModel),
                                pinned = row.key in pinnedModels,
                                selecting = selecting,
                                showProviderPill = false,
                                onSelect = { choose(row) },
                                onTogglePin = { onTogglePin(row.key) },
                                onToggleHidden = { onToggleHidden(row.key) },
                            )
                        }
                    }
                }

                if (!loading && allRows.none(::matches) && error == null) {
                    item(key = "empty") {
                        Text(
                            text = S.t2(
                                "Eşleşen model bulunamadı. Aramayı temizleyin veya yenileyin.",
                                "No matching models found. Clear search or refresh.",
                            ),
                            color = HermesColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
                        )
                    }
                }

                item(key = "footer-pad") { Spacer(Modifier.height(22.dp)) }
            }
        }
    }
}

@Composable
private fun ScopeSegment(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) HermesColors.SurfaceCard else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = if (selected) HermesColors.TextPrimary else HermesColors.TextFaint,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ProviderFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) HermesColors.Midground.copy(alpha = 0.18f) else HermesColors.SurfaceDim)
            .border(
                1.dp,
                if (selected) HermesColors.Midground.copy(alpha = 0.7f) else HermesColors.Border,
                RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) HermesColors.Midground else HermesColors.TextSecondary,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AgyModelCard(
    row: ModelRow,
    selected: Boolean,
    pinned: Boolean,
    selecting: Boolean,
    showProviderPill: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleHidden: () -> Unit,
) {
    val bg = when {
        selected -> HermesColors.Midground.copy(alpha = 0.12f)
        !row.usable -> HermesColors.SurfaceDim.copy(alpha = 0.55f)
        else -> HermesColors.SurfaceCard
    }
    val borderColor = when {
        selected -> HermesColors.Midground.copy(alpha = 0.8f)
        else -> HermesColors.Border.copy(alpha = 0.65f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .combinedClickable(
                enabled = row.usable && !selecting,
                onClick = onSelect,
                onLongClick = onToggleHidden,
            )
            .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = DemoMask.model(row.label),
                    color = when {
                        !row.usable -> HermesColors.TextFaint
                        selected -> HermesColors.Midground
                        else -> HermesColors.TextPrimary
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.local) {
                    AgyMiniTag(text = "YEREL", color = HermesColors.Online)
                }
                if (row.note == "ücretsiz" || row.note == "free") {
                    AgyMiniTag(text = S.t2("Ücretsiz", "Free"), color = HermesColors.Online)
                }
            }

            val metaParts = buildList {
                if (showProviderPill && row.providerDisplay.isNotBlank()) add(row.providerDisplay)
                val maskedRaw = DemoMask.model(row.model)
                if (!maskedRaw.equals(DemoMask.model(row.label), ignoreCase = true)) {
                    add(maskedRaw.substringAfterLast('/'))
                }
                if (row.uses > 0) add("${row.uses}×")
                row.seconds?.let { sn -> add(String.format(java.util.Locale.US, "%.1f sn", sn)) }
                when {
                    row.hidden -> add(S.t2("gizli · uzun bas, aç", "hidden · long-press to show"))
                    row.broken -> add(S.t2("yanıt vermedi", "failed"))
                    !row.usable -> add(S.t2("kredi / yetki gerekli", "unavailable"))
                    row.note.isNotBlank() && row.note != "ücretsiz" && row.note != "free" -> add(row.note)
                }
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    color = if (row.hidden || row.broken || !row.usable) HermesColors.Danger.copy(alpha = 0.85f)
                    else HermesColors.TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!row.usable) {
            Icon(
                Icons.Default.Lock,
                contentDescription = S.t2("Kullanılamaz", "Unavailable"),
                tint = HermesColors.TextFaint,
                modifier = Modifier.size(15.dp),
            )
        } else if (selected) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(HermesColors.Midground.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = HermesColors.Midground,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        Icon(
            if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            contentDescription = if (pinned) S.t2("Sabiti kaldır", "Unpin") else S.t2("Sabitle", "Pin"),
            tint = if (pinned) HermesColors.Midground else HermesColors.TextFaint.copy(alpha = 0.7f),
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable(onClick = onTogglePin)
                .padding(6.dp),
        )
    }
}

@Composable
private fun AgyMiniTag(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
