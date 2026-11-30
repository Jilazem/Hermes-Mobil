package com.hermes.mobile.ui.bots

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.*
import kotlinx.serialization.json.*

/** Server journal is authoritative; a visible toggle never pretends delivery. */
@Composable
internal fun StudioRoutines(api: BotApiClient?, bots: List<JsonObject>, busy: Boolean, act: (suspend () -> Unit) -> Unit) {
    var jobs by remember(api) { mutableStateOf(emptyList<JsonObject>()) }
    var verified by remember(api) { mutableStateOf(false) }
    var runs by remember(api) { mutableStateOf(emptyList<JsonObject>()) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var instruction by rememberSaveable { mutableStateOf("") }
    var botId by rememberSaveable { mutableStateOf("") }
    var daily by rememberSaveable { mutableStateOf(false) }
    var onReply by rememberSaveable { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf<JsonObject?>(null) }
    suspend fun refresh() { val response=requireNotNull(api).request("GET","/api/studio/jobs");require(response["jobs"] is JsonArray){"Sunucu görev listesini doğrulamadı."};jobs=response.rows("jobs");runs=response.rows("runs");verified=true }
    LaunchedEffect(api) { if(api!=null) act { refresh() } }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {
            Text("Rutinler",style=MaterialTheme.typography.headlineSmall)
            Text("Hermes sunucusu çalıştırır. Sonuç, telefon bağlantısı ve bildirim teslimi ayrı izlenir.",style=MaterialTheme.typography.bodySmall)
            Row {
                Button(enabled=api!=null && !busy && bots.isNotEmpty(),onClick={creating=!creating}) {Text("+ Rutin oluştur")}
                TextButton(enabled=api!=null && !busy,onClick={act{refresh()}}){Text("Yenile")}
            }
            if(api==null) Text("Kayıt ve çalıştırma için mevcut Hermes bağlantısı gerekli.")
        }
        if(creating) item {
            OutlinedCard { Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={Text("Rutin adı")},singleLine=true)
                OutlinedTextField(instruction,{instruction=it},Modifier.fillMaxWidth(),label={Text("Bot ne yapsın?")},minLines=2)
                Text("Sorumlu bot")
                bots.forEach { bot -> Row { RadioButton(botId==bot.text("id"),{botId=bot.text("id")});TextButton(onClick={botId=bot.text("id")}){Text(bot.text("name"))} } }
                Row { Checkbox(daily,{daily=it;if(it)onReply=false});Text(if(daily) "Her 24 saatte bir" else "Bir kez · etkinleştirince") }
                Row { Checkbox(onReply,{onReply=it;if(it)daily=false});Text("Bu botun yanıtı gelince takip et") }
                Text("Önce duraklatılmış olarak kaydedilir. Etkinleştirmek ayrıca senin seçimindir.",style=MaterialTheme.typography.bodySmall)
                Button(enabled=!busy && name.isNotBlank() && instruction.isNotBlank() && botId.isNotBlank(),onClick={act {
                    requireNotNull(api).request("POST","/api/studio/jobs",buildJsonObject {
                        put("name",name);put("instruction",instruction);put("bot_id",botId);put("enabled",false)
                        put("next_run_at",System.currentTimeMillis()/1000);put("interval_seconds",if(daily) 86400 else 0)
                        if(onReply)put("event","bot.reply:$botId")
                        put("notification","in_app")
                    });creating=false;name="";instruction="";refresh()
                }}){Text("Duraklatılmış kaydet")}
            } }
        }
        if(jobs.isEmpty()) item { Text(if(verified) "Henüz rutin yok. Bir bot seçip küçük bir görevle başla." else "Henüz doğrulanmış görev listesi yok. Hermes sunucusunda Studio 8.0 desteği gerekli.") }
        items(jobs,key={it.text("id")}) { job ->
            OutlinedCard(Modifier.fillMaxWidth()) {Column(Modifier.padding(14.dp)) {
                Text(job.text("name"),style=MaterialTheme.typography.titleSmall)
                Text(job.text("state"));Text(job.text("instruction"),style=MaterialTheme.typography.bodySmall)
                val timestamp=job.text("next_run_at").toLongOrNull()
                if(timestamp!=null) Text("Sonraki: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp*1000)),style=MaterialTheme.typography.labelSmall)
                Row {
                    if(job.text("state") !in listOf("completed","cancelled")) TextButton(enabled=!busy,onClick={act {
                        requireNotNull(api).request("POST","/api/studio/jobs/${botApiSegment(job.text("id"))}/${if(job.text("state")=="active") "pause" else "resume"}");refresh()
                    }}) {Text(if(job.text("state")=="active") "Duraklat" else "Etkinleştir")}
                    if(job.text("state")!="cancelled") TextButton(onClick={confirmCancel=job},enabled=!busy){Text("İptal et")}
                }
            } }
        }
        item { Text("Çalışma ve teslim günlüğü",style=MaterialTheme.typography.titleMedium) }
        items(runs,key={it.text("id")}) { run ->
            OutlinedCard(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
                Text(run.text("state"));Text(run.text("result"),style=MaterialTheme.typography.bodySmall)
                Text("Bildirim: "+run.text("delivery_state").ifBlank{"istenmedi"},style=MaterialTheme.typography.labelSmall)
                if(run.text("delivery_state")=="pending") TextButton(enabled=!busy,onClick={act {
                    requireNotNull(api).request("POST","/api/studio/notifications/${botApiSegment(run.text("id"))}/ack");refresh()
                }}){Text("Okundu")}
            } }
        }
    }
    confirmCancel?.let { job -> AlertDialog(onDismissRequest={confirmCancel=null},title={Text("Rutin iptal edilsin mi?")},text={Text(job.text("name"))},confirmButton={TextButton(onClick={confirmCancel=null;act{requireNotNull(api).request("POST","/api/studio/jobs/${botApiSegment(job.text("id"))}/cancel");refresh()}}){Text("İptal et")}},dismissButton={TextButton(onClick={confirmCancel=null}){Text("Vazgeç")}}) }
}
