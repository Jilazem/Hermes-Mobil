package com.hermes.mobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.*
import com.hermes.mobile.ui.theme.HermesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** User-selected official exports only. No message send, private DB read or hidden upload. */
@OptIn(ExperimentalLayoutApi::class)
class WhatsAppArchiveActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { HermesTheme {
            val store=remember { WhatsAppArchiveStore(File(noBackupFilesDir,"whatsapp-archives")) }
            val scope=rememberCoroutineScope()
            var archives by remember { mutableStateOf(store.list()) }
            var pending by remember { mutableStateOf(emptyList<Uri>()) }
            var title by remember { mutableStateOf("WhatsApp sohbeti") }
            var manual by remember { mutableStateOf(false) }
            var copiedText by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var status by remember { mutableStateOf("") }
            var selected by remember { mutableStateOf<WhatsAppArchiveInfo?>(null) }
            var preview by remember { mutableStateOf(emptyList<WhatsAppLine>()) }
            var deleting by remember { mutableStateOf<WhatsAppArchiveInfo?>(null) }
            var exportId by remember { mutableStateOf("") }
            fun action(block:suspend()->Unit) {if(!busy)scope.launch {busy=true;try{block()}catch(error:Exception){if(error is kotlinx.coroutines.CancellationException)throw error;status=error.message?:"İşlem tamamlanamadı."}finally{busy=false}}}
            fun accept(uris:List<Uri>) {
                require(uris.size<=200){"En fazla 200 paylaşım dosyası."}
                require(uris.all{it.scheme=="content" && !it.authority.orEmpty().startsWith(packageName)}){"Yalnız dosya seçicinin veya başka bir uygulamanın paylaştığı dosyalar alınabilir."}
                pending=uris;status="${uris.size} dosya seçildi. Kaydetmeden önce arşiv adını kontrol et."
            }
            val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {uris->runCatching{accept(uris)}.onFailure{status=it.message.orEmpty()} }
            val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {uri->if(uri!=null)action{withContext(Dispatchers.IO){val out=checkNotNull(contentResolver.openOutputStream(uri)){"Hedef ZIP dosyası yazılamadı."};store.export(exportId,out)};status="Arşiv ZIP olarak kaydedildi. Bu dosya WhatsApp’a geri yükleme yedeği değildir."} }
            LaunchedEffect(Unit) {
                @Suppress("DEPRECATION")
                val shared=when(intent.action) {Intent.ACTION_SEND->listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM));Intent.ACTION_SEND_MULTIPLE->intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty();else->emptyList()}
                if(shared.isNotEmpty())runCatching{accept(shared)}.onFailure{status=it.message.orEmpty()}
            }
            Surface(Modifier.fillMaxSize().systemBarsPadding()) {LazyColumn(contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item {TextButton(onClick={finish()}){Text("Geri")};Text("WhatsApp sohbet arşivi",style=MaterialTheme.typography.headlineSmall)}
                item {Text("1. WhatsApp’ta istediğin sohbeti aç.\n2. ⋮ → Diğer → Sohbeti dışa aktar.\n3. Medyalı veya medyasız seç.\n4. Paylaşımda Hermes Arşiv’i seç veya dosyaları buradan içe aktar.")}
                item {OutlinedCard {Column(Modifier.padding(12.dp)) {
                    Text("Arşivlenmiş veya kilitli sohbet",style=MaterialTheme.typography.titleSmall)
                    Text("Arşivlenmiş: WhatsApp → Arşivlenmiş → istediğin sohbeti aç.\nKilitli: WhatsApp’ın Kilitli sohbetler bölümünü kendi parolan veya biyometrinle aç; sonra istediğin sohbeti seç. Gizli klasördeyse gizli kodunu yalnız WhatsApp’ın kendi ekranında gir.\nSohbet açılınca aktarım menüsünü kontrol et. Hermes sohbet kilidini açmaz; aktarım hâlâ sunulmuyorsa kısmi seçili metin seçeneği kullanılabilir.",style=MaterialTheme.typography.bodySmall)
                }}}
                item {Text("Yalnız seçtiğin dışa aktarım alınır. Kaydetmek yereldir; Hermes analizi ayrıca senin seçiminle hazırlanır. WhatsApp’ın verdiğinden daha eski/eksik geçmişin alınabildiği iddia edilmez.",style=MaterialTheme.typography.bodySmall)}
                item {Row {TextButton(enabled=!busy,onClick={
                    val launch=packageManager.getLaunchIntentForPackage("com.whatsapp") ?: packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
                    if(launch!=null)startActivity(launch)else status="WhatsApp bulunamadı. Dışa aktarılmış dosyayı seçebilirsin."
                }){Text("WhatsApp’ı aç")};Button(enabled=!busy,onClick={picker.launch(arrayOf("text/plain","application/zip","application/octet-stream","image/*","audio/*","video/*"))}){Text("Dosya seç")}}}
                if(status.isNotBlank()) item {Text(status,color=MaterialTheme.colorScheme.primary)}
                item { TextButton(onClick={manual=!manual}){Text("Dışa aktarma kapalı · seçili metni arşivle")}
                    if(manual) {
                        Text("WhatsApp’ın izin verdiği şekilde kopyaladığın mesajları yapıştır. Kilitli sohbet veya dışa aktarma kısıtı aşılmaz; bu kayıt tam geçmiş sayılmaz.",style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(title,{title=it.take(120)},Modifier.fillMaxWidth(),label={Text("Arşiv adı")})
                        OutlinedTextField(copiedText,{copiedText=it.take(100000)},Modifier.fillMaxWidth(),label={Text("Seçili mesajları yapıştır")},minLines=3,maxLines=8)
                        Button(enabled=!busy && copiedText.isNotBlank(),onClick={action{withContext(Dispatchers.IO){store.importSelectedText(title,copiedText)};archives=store.list();copiedText="";manual=false;status="Kısmi seçili metin yerel kaydedildi; tüm sohbet olarak işaretlenmedi."}}){Text("Kısmi arşiv olarak kaydet")}
                    }
                }
                if(busy) item {LinearProgressIndicator(Modifier.fillMaxWidth())}
                if(pending.isNotEmpty()) item {
                    OutlinedTextField(title,{title=it.take(120)},Modifier.fillMaxWidth(),label={Text("Arşiv adı")})
                    Button(enabled=!busy,onClick={action {
                        val input=pending.toList();val label=title
                        val info=withContext(Dispatchers.IO){
                            val files=input.map {uri->
                                val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{cursor->if(cursor.moveToFirst())cursor.getString(0)else null}?:"export.txt"
                                name to {requireNotNull(contentResolver.openInputStream(uri))}
                            };store.importFiles(files,label)
                        }
                        archives=store.list();pending=emptyList();status="${info.messages} ileti ve ${info.attachments} ek yerel olarak kaydedildi."
                    }}){Text("Seçili sohbeti yerel kaydet")}
                }
                items(archives,key={it.id}) {info->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp)) {
                    Text(info.title,style=MaterialTheme.typography.titleMedium);Text("${info.messages} ileti · ${info.attachments} ek",style=MaterialTheme.typography.bodySmall)
                    Text(if(info.completeness=="partial") "Kısmi kayıt · seçili metin" else "WhatsApp dışa aktarımı · geçmişin tamlığı doğrulanmadı",style=MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled=!busy,onClick={action{preview=withContext(Dispatchers.IO){store.messages(info.id)};selected=info}}){Text("Oku / ara")}
                        TextButton(enabled=!busy,onClick={action{
                            val text=withContext(Dispatchers.IO){store.source(info.id)}
                            startActivity(Intent(this@WhatsAppArchiveActivity,ShareProxyActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,WhatsAppExport.analysisDraft(info.title,text)))
                        }}){Text("Hermes ile incele")}
                        TextButton(onClick={exportId=info.id;export.launch("Hermes-WhatsApp-${info.id.take(8)}.zip")}){Text("ZIP yedekle")}
                        TextButton(onClick={deleting=info}){Text("Sil")}
                    }
                }}}
            }}
            selected?.let {info->var query by remember(info.id){mutableStateOf("")};AlertDialog(onDismissRequest={selected=null},title={Text(info.title)},text={Column {
                OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Arşivde ara")},singleLine=true)
                LazyColumn(Modifier.heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    items(preview.filter{query.isBlank() || it.text.contains(query,true)||it.sender.contains(query,true)}.take(300)) {line->androidx.compose.foundation.text.selection.SelectionContainer {Text("${line.timestamp} · ${line.sender}\n${line.text}",style=MaterialTheme.typography.bodySmall)} }
                    item {Text("Görünüm en fazla 300 eşleşme gösterir. Özgün kaynak ZIP yedeğinde korunur.",style=MaterialTheme.typography.labelSmall)}
                }
            }},confirmButton={TextButton(onClick={selected=null}){Text("Kapat")}}) }
            deleting?.let {info->AlertDialog(onDismissRequest={deleting=null},title={Text("Yerel arşiv silinsin mi?")},text={Text(info.title+"\nWhatsApp’taki sohbet değişmez.")},confirmButton={TextButton(onClick={deleting=null;action{withContext(Dispatchers.IO){store.remove(info.id)};archives=store.list()}}){Text("Sil")}},dismissButton={TextButton(onClick={deleting=null}){Text("Vazgeç")}})}
        } }
    }
}
