package com.hermes.mobile.ui.bots

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** Phone and native Hermes tasks do not require the optional Studio bot server. */
internal fun workspaceNeedsBotApi(tab:Int)=tab !in setOf(2,3,6)

@Composable
internal fun HermesTasksScreen(profile:ServerProfile?,onOpenStudio:()->Unit) {
    var jobs by remember(profile?.id){mutableStateOf(emptyList<CronJob>())}
    var loading by remember{mutableStateOf(false)}
    var verified by remember(profile?.id){mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var revision by remember{mutableIntStateOf(0)}
    LaunchedEffect(profile?.id,profile?.token,revision){
        error=null
        if(profile==null)return@LaunchedEffect
        loading=true
        try {jobs=withTimeout(30_000){HermesClient(profile).cronJobsFull()};verified=true}
        catch(_:TimeoutCancellationException){error="Görev listesi zamanında alınamadı. Yeniden deneyin."}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){error="Hermes görevleri alınamadı. Bağlantıyı kontrol edip yenileyin."}
        finally{loading=false}
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item {Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Zamanlanmış görevler",style=MaterialTheme.typography.titleMedium)
            Text("Hermes’in mevcut görevleri. Bu listeyi açmak görev başlatmaz.",style=MaterialTheme.typography.bodySmall)
            Row{TextButton(enabled=profile!=null && !loading,onClick={revision++}){Text("Yenile")}
                TextButton(enabled=profile!=null,onClick=onOpenStudio){Text("Studio rutinleri")}}
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(profile==null)Text("Önce Hermes bağlantısını seçin.")
            else if(verified && jobs.isEmpty())Text("Henüz zamanlanmış görev yok.")
            else if(verified)Text("${jobs.size} görev",style=MaterialTheme.typography.labelSmall)
        }}
        items(jobs,key={it.id}) {job->
            var expanded by remember(job.id){mutableStateOf(false)}
            OutlinedCard(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(job.name.ifBlank{"Hermes görevi"},style=MaterialTheme.typography.titleSmall)
                    Text(if(job.enabled)"Etkin" else "Duraklatılmış",style=MaterialTheme.typography.labelMedium)
                    job.scheduleDisplay.takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                    job.nextRunAt?.let{Text("Sonraki: $it",style=MaterialTheme.typography.bodySmall)}
                    job.lastStatus?.let{Text("Son durum: $it",style=MaterialTheme.typography.bodySmall)}
                    if(expanded && job.prompt.isNotBlank())Text(job.prompt,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
