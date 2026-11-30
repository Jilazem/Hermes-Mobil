package com.hermes.mobile.ui.bots

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.*
import kotlinx.serialization.json.*

/** Bundled catalog works without a server. Creating an identity always uses the shared registry. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioLibrary(busy: Boolean, onCreate: (JsonObject) -> Unit, onConnect: () -> Unit, connected: Boolean, teams: Boolean = false) {
    val context=LocalContext.current
    val catalog=remember { Json.parseToJsonElement(context.assets.open("bots/studio-catalog.json").bufferedReader().use { it.readText() }).jsonObject }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<JsonObject?>(null) }
    val templates=catalog.rows("templates")
    val rows=if(teams) catalog.rows("teams") else templates
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer),shape=RoundedCornerShape(26.dp)) {
                Row(Modifier.fillMaxWidth().padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if(teams) "Birlikte daha güçlü" else "Minik botlar. Büyük işler.",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        Text(if(teams) "10 ekip fikri · Sen seçince kurulur" else "49 uzman · Model seçmeden başla",Modifier.padding(top=8.dp),style=MaterialTheme.typography.bodyMedium)
                    }
                    CompanionFace(if(teams) "team-candy" else "studio-candy",Modifier.size(82.dp))
                }
            }
        }
        item { OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(if(teams) "Ekip ara" else "Bir iş veya bot ara")},leadingIcon={Icon(Icons.Default.Search,null)}) }
        if(!teams) item {
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                item { FilterChip(category.isEmpty(),{category=""},label={Text("Tümü")}) }
                items(templates.map{it.text("category")}.distinct()) { name -> FilterChip(category==name,{category=name},label={Text(name)}) }
            }
        }
        val filtered=rows.filter { (teams || category.isEmpty() || it.text("category")==category) && (query.isBlank() || it.toString().contains(query,true)) }
        if(filtered.isEmpty()) item { Text("Eşleşme yok. Başka bir iş adı dene.") }
        items(filtered,key={it.text(if(teams) "id" else "key")}) { row ->
            val contract=row["contract"] as? JsonObject
            Card(onClick={preview=row},modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                    CompanionFace(row.text(if(teams) "id" else "key"),Modifier.size(56.dp))
                    Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                        Text(if(teams) contract?.text("name").orEmpty().ifBlank{row.text("id")} else row.text("name"),style=MaterialTheme.typography.titleSmall)
                        Text(if(teams) contract?.text("description").orEmpty().ifBlank{"Rolleri ve iş akışını incele"} else row.text("summary"),maxLines=3,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Hermes varsayılanı",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(top=6.dp))
                    }
                    Icon(Icons.Default.ChevronRight,"İncele")
                }
            }
        }
        item { Text("Çevrimdışı katalog · ${catalog.rows("skills").size} beceri · ${catalog.rows("routines").size} rutin örneği\nBeceriler ve dış bağlantılar kendiliğinden etkinleştirilmez.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    preview?.let { row ->
        val contract=row["contract"] as? JsonObject
        val teamTitle=contract?.text("name").orEmpty().ifBlank{row.text("id")}
        val teamDesc=contract?.text("description").orEmpty().ifBlank{"Rolleri ve iş akışını incele"}
        val teamBots=(contract?.get("bots") as? JsonArray)?.joinToString(", "){it.jsonPrimitive.content}.orEmpty()
        AlertDialog(onDismissRequest={preview=null},title={Text(if(teams) teamTitle else row.text("name"))},
            text={ LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item { Text(if(teams) teamDesc else row.text("summary")) }
                if(teams && teamBots.isNotBlank()) item { Text("Ekip botları",fontWeight=FontWeight.SemiBold);Text(teamBots) }
                if(!teams) {
                    item { Text("İlk görev",fontWeight=FontWeight.SemiBold);Text(contract?.text("first_task").orEmpty()) }
                    item { Text("Model: Hermes varsayılanı\nAraçlar: kapalı; yetki ayrıca verilir.") }
                    item { Text("Onay ve sınırlar",fontWeight=FontWeight.SemiBold);Text((row["approval_never"] as? JsonArray)?.joinToString("\n"){it.jsonPrimitive.content}.orEmpty()) }
                }
                item { Text("Kaynak: cobusgreyling/grok-bot-templates · MIT\n${catalog.text("commit").take(12)}",style=MaterialTheme.typography.labelSmall) }
            }},
            confirmButton={Button(enabled=!busy,onClick={if(connected){onCreate(row);preview=null}else onConnect()}){Text(if(connected) if(teams) "Ekibi oluştur" else "Bot oluştur" else "Hermes’e bağlan")}},
            dismissButton={TextButton(onClick={preview=null}){Text("Kapat")}})
    }
}
