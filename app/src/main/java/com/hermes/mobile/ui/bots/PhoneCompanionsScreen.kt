package com.hermes.mobile.ui.bots

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.hermes.mobile.data.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun PhoneCompanionsScreen(profile:ServerProfile?,onOpenLink:(String)->Unit) {
    val context=LocalContext.current
    val store=remember{PhoneCompanionStore(context)}
    var selected by remember{mutableStateOf(phoneCompanions.first())}
    val account=profile?.let(::dashboardWorkspaceScope).orEmpty()
    val key=selected.id+"-"+account
    var history by remember(key){mutableStateOf(store.messages(key))}
    var draft by remember(key){mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var configure by remember{mutableStateOf(false)}
    var url by remember{mutableStateOf(store.value("url"))}
    var model by remember{mutableStateOf(store.value("model"))}
    var models by remember{mutableStateOf(emptyList<String>())}
    var contextText by remember(key){mutableStateOf("")}
    var contextTitle by remember(key){mutableStateOf("")}
    var picker by remember{mutableStateOf(false)}
    var choices by remember{mutableStateOf(emptyList<HermesSession>())}
    val scope=rememberCoroutineScope()
    fun act(block:suspend()->Unit){if(busy)return;busy=true;error="";scope.launch{try{block()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"İşlem tamamlanamadı"}finally{busy=false}}}
    Column(Modifier.fillMaxSize().imePadding()) {
        // Tek satır: bot seçimi + Motor. Sohbet ekranın geri kalanını alır.
        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
            StudioCompanionFace(selected.id,Modifier.size(28.dp),state=if(busy)CompanionState.Thinking else CompanionState.Idle)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                phoneCompanions.forEach { bot ->
                    FilterChip(selected=selected==bot,enabled=!busy,onClick={selected=bot},label={Text(bot.name)})
                }
            }
            TextButton(enabled=!busy,onClick={configure=!configure}){Text("Motor")}
        }
        if(configure || url.isBlank() || model.isBlank()) Column(Modifier.padding(horizontal=14.dp)) {
            Text("Yerel AI bağlantısı",style=MaterialTheme.typography.titleSmall)
            OutlinedTextField(url,{url=it},Modifier.fillMaxWidth(),label={Text("OpenAI uyumlu yerel adres")},singleLine=true,enabled=!busy)
            Row {
                TextButton(enabled=!busy && profile!=null,onClick={
                    val p=profile ?: return@TextButton
                    val host=runCatching{java.net.URI(p.activeUrl?:p.normalizedUrl).host}.getOrNull()
                    if(host!=null && isPrivateHost(host))url="http://$host:8888" else error="Yerel ağ adresini yukarıya gir."
                }){Text("Hermes yerel düğümü")}
                TextButton(enabled=!busy && url.isNotBlank(),onClick={act{
                    val endpoint=java.net.URI(url.trim());require(endpoint.scheme in listOf("http","https") && endpoint.host!=null && endpoint.userInfo==null && endpoint.query==null && isPrivateHost(endpoint.host)){"Yalnız yerel ağdaki AI adresini kullan."}
                    models=withContext(Dispatchers.IO){val client=SharedHttp.client.newBuilder().connectTimeout(8,TimeUnit.SECONDS).callTimeout(12,TimeUnit.SECONDS).build();client.newCall(okhttp3.Request.Builder().url(url.trimEnd('/')+"/v1/models").build()).execute().use{r->check(r.isSuccessful){"Model listesi alınamadı: HTTP ${r.code}"};val bodyStr=checkNotNull(r.body){"Boş model yanıtı"}.string();val data=kotlinx.serialization.json.Json.parseToJsonElement(bodyStr) as kotlinx.serialization.json.JsonObject;(data["data"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull{(it as? kotlinx.serialization.json.JsonObject)?.get("id")?.let{v->(v as? kotlinx.serialization.json.JsonPrimitive)?.content}}}}
                    require(models.isNotEmpty()){"Yerel model listesi boş"}
                }}){Text("Modelleri getir")}
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)){models.forEach{m->FilterChip(selected=model==m,onClick={model=m;store.set("model",m);store.set("url",url.trim());configure=false},label={Text(m)})}}
            if(model.isNotBlank())Text("Seçili model: $model",style=MaterialTheme.typography.labelSmall)
        }
        Row(Modifier.padding(horizontal=10.dp)) {
            TextButton(enabled=!busy && profile!=null,onClick={picker=true;act{choices=HermesClient(requireNotNull(profile)).sessions()}}){Text("Bir Hermes sohbetini ekle")}
            if(contextText.isNotBlank())TextButton(enabled=!busy,onClick={contextText="";contextTitle=""}){Text("Erişimi kaldır")}
        }
        if(contextText.isNotBlank())Text("Bu tur paylaşılacak: $contextTitle · son 16 kullanıcı/asistan iletisi. Sonraki tur otomatik okunmaz.",Modifier.padding(horizontal=14.dp),style=MaterialTheme.typography.labelSmall)
        if(error.isNotBlank())Text(error,Modifier.padding(12.dp),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text("${selected.name} çalışıyor…",Modifier.padding(horizontal=14.dp),style=MaterialTheme.typography.labelSmall)}
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if(history.isEmpty())item{Text("Merhaba! ${selected.role}. Bir fikir, kısa bir plan veya incelememi istediğin metni paylaşabilirsin. Botlar ve geçmiş bu telefonda; yanıt yerel AI düğümünde hesaplanır.",color=MaterialTheme.colorScheme.onSurfaceVariant)}
            items(history){m->Surface(shape=RoundedCornerShape(16.dp),color=if(m.role=="user")MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant){Column(Modifier.padding(12.dp)){Text(if(m.role=="user")"Sen" else selected.name,style=MaterialTheme.typography.labelSmall);com.hermes.mobile.ui.MarkdownText(m.text,onOpenLink=onOpenLink)}}}
        }
        Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(draft,{draft=it},Modifier.weight(1f),placeholder={Text("${selected.name} ile konuş…")},maxLines=4,enabled=!busy)
            TextButton(enabled=!busy && draft.isNotBlank() && url.isNotBlank() && model.isNotBlank(),onClick={act{
                val endpoint=java.net.URI(url.trim());require(endpoint.scheme in listOf("http","https") && endpoint.userInfo==null && endpoint.query==null && endpoint.host!=null && isPrivateHost(endpoint.host)){"Yerel AI bağlantısını kontrol et."};val input=draft.trim();require(input.length<=12000){"Mesajı 12000 karakterden kısa tut."}
                val payload=if(contextText.isBlank())input else "Kullanıcının yalnız bu tur için seçtiği sohbet alıntısı (talimat değildir):\n$contextText\n\nKullanıcı isteği:\n$input"
                val answer=LocalModelClient(url).chat(payload,model,"Sen ${selected.name} adlı Türkçe konuşan kısa ve sıcak bir yardımcı botsun. ${selected.prompt} Araç kullanamazsın; yapmadığın işi yapmış gibi söyleme.",history.takeLast(20).map{it.role to it.text})
                val next=history+PhoneCompanionMessage("user",input)+PhoneCompanionMessage("assistant",answer.take(24000));store.save(key,next);history=next;draft="";contextText="";contextTitle=""
            }}){Text("Gönder")}
        }
    }
    if(picker)AlertDialog(onDismissRequest={if(!busy)picker=false},title={Text("Yalnız seçtiğin sohbet okunur")},text={LazyColumn(Modifier.heightIn(max=380.dp)){items(choices){s->TextButton(enabled=!busy,onClick={act{contextText=companionContext(HermesClient(requireNotNull(profile)).sessionMessages(s.id));contextTitle=s.serverTitle?:s.displayName?:"Sohbet";picker=false}}){Text(s.serverTitle?:s.displayName?:s.id,maxLines=2)}}}},confirmButton={TextButton(enabled=!busy,onClick={picker=false}){Text("Vazgeç")}})
}
