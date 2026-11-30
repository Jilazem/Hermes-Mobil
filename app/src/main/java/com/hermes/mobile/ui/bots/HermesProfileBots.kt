package com.hermes.mobile.ui.bots

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.*
import kotlinx.coroutines.CancellationException

/** Canonical identities and durable session ids; no duplicate mobile bot is created. */
@Composable
internal fun HermesProfileBots(
    server: ServerProfile?, profiles: List<HermesProfile>,
    onRefresh: () -> Unit,
    onOpen: (String, HermesSession?) -> Unit,
) {
    var selected by remember(server?.id) { mutableStateOf<String?>(null) }
    var window by remember(server?.id) { mutableStateOf(ProfileSessionWindow()) }
    var offset by remember(server?.id) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var resumeRequested by remember(server?.id) { mutableStateOf<String?>(null) }
    var resuming by remember { mutableStateOf(false) }
    LaunchedEffect(server?.id,server?.token,resumeRequested) {
        val name=resumeRequested ?: return@LaunchedEffect
        resuming=true;error=null
        try {
            val connection=requireNotNull(server){"Önce Hermes bağlantısını seçin."}
            val page=kotlinx.coroutines.withTimeout(35_000){HermesClient(connection).profileSessionPage(name,0)}
            onOpen(name,page.sessions.firstOrNull())
        } catch(_:kotlinx.coroutines.TimeoutCancellationException){error="Sohbet zamanında açılamadı. Aynı botu yeniden deneyin."}
        catch(cancelled:CancellationException){throw cancelled}
        catch(failure:Exception){error="Sohbet açılamadı: ${failure.message}"}
        finally{resuming=false;resumeRequested=null}
    }
    LaunchedEffect(server?.id, server?.token, selected, offset, revision) {
        error = null
        val name = selected ?: return@LaunchedEffect
        val connection = server ?: return@LaunchedEffect
        loading = true
        try {
            DiagLog.i("profile-bots", "Sohbet sayfası isteniyor: offset=$offset")
            val page = kotlinx.coroutines.withTimeout(35_000) { HermesClient(connection).profileSessionPage(name, offset) }
            window = appendProfileSessionPage(window, page, offset)
            DiagLog.i("profile-bots", "Sohbet sayfası alındı: ${page.sessions.size} satır")
        }
        catch (_: kotlinx.coroutines.TimeoutCancellationException) { error = "Sohbet listesi zamanında alınamadı. Yeniden deneyin." }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "Sohbetler alınamadı: ${e.message}" }
        finally { loading = false }
    }
    val selectedName = selected
    if (selectedName != null) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Column {
                TextButton(onClick = { selected = null; window = ProfileSessionWindow(); offset = 0 }) { Text("‹ Botlarıma dön") }
                Text(profiles.firstOrNull { it.name == selectedName }?.displayName?.ifBlank { selectedName } ?: selectedName,
                    style = MaterialTheme.typography.titleMedium)
                Row {
                    TextButton(enabled=window.rows.isNotEmpty() && !loading,onClick={onOpen(selectedName,window.rows.first())}){Text("Son sohbeti aç")}
                    TextButton(onClick = { onOpen(selectedName, null) }) { Text("Yeni sohbet") }
                    TextButton(enabled = !loading, onClick = { window = ProfileSessionWindow(); offset = 0; revision++ }) { Text("Yenile") }
                }
                if (loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Sohbetler yükleniyor…", style = MaterialTheme.typography.bodySmall) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(if (window.total != null) "${window.rows.size} / ${window.total} sohbet" else "${window.rows.size} sohbet", style = MaterialTheme.typography.labelSmall)
            } }
            items(window.rows, key = { it.id }) { session ->
                OutlinedCard(onClick = { onOpen(selectedName, session) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(session.serverTitle ?: session.displayName ?: "Sohbet", maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${session.messageCount} mesaj", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (window.nextOffset != null || error != null) item {
                TextButton(enabled = !loading, onClick = { offset = window.nextOffset ?: offset; revision++ }) {
                    Text(if (error != null) "Yeniden dene" else "Diğer sohbetleri yükle")
                }
            }
        }
        return
    }
    LazyVerticalGrid(columns=GridCells.Adaptive(150.dp),modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        item(span={GridItemSpan(maxLineSpan)}) {
            Column {
                Text("Bir arkadaş seç",style=MaterialTheme.typography.titleMedium)
                Text("Konuş: son sohbet · Geçmiş: tüm sohbetler",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick={onRefresh();revision++}){Text("Yenile")}
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            }
        }
        if(profiles.isEmpty())item(span={GridItemSpan(maxLineSpan)}){Text("Botlar henüz alınmadı. Mevcut Hermes bağlantını kontrol edip yenile.")}
        gridItems(profiles,key={it.name}) { bot ->
            val name = bot.displayName.ifBlank { bot.name }
            Card(onClick = { window = ProfileSessionWindow(); offset = 0; selected = bot.name }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        StudioCompanionFace(bot.name,Modifier.size(40.dp),state=if(resuming && resumeRequested==bot.name) CompanionState.Thinking else CompanionState.Idle)
                        Text(name,modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                    Text(bot.description.ifBlank{"Hermes arkadaşın"},maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        FilledTonalButton(enabled=!resuming,onClick={resumeRequested=bot.name},contentPadding=PaddingValues(horizontal=6.dp),modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text(if(resuming && resumeRequested==bot.name) "Açılıyor…" else "Konuş",maxLines=1,style=MaterialTheme.typography.labelMedium)}
                        TextButton(onClick={window=ProfileSessionWindow();offset=0;selected=bot.name},contentPadding=PaddingValues(horizontal=6.dp),modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("Geçmiş",style=MaterialTheme.typography.labelMedium)}
                    }
                }
            }
        }
    }
}
