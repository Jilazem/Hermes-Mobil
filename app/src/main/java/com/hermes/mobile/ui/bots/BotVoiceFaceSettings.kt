package com.hermes.mobile.ui.bots

import android.speech.tts.TextToSpeech
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hermes.mobile.assistant.TtsCatalog
import com.hermes.mobile.assistant.TtsVoiceInfo

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun BotVoiceFaceSettings(voice:String,color:String,style:String,onVoice:(String)->Unit,onColor:(String)->Unit,onStyle:(String)->Unit) {
    val context=LocalContext.current
    var voices by remember{mutableStateOf(emptyList<TtsVoiceInfo>())}
    var status by remember{mutableStateOf("Telefon sesleri yükleniyor…")}
    DisposableEffect(context) {
        val disposed = java.util.concurrent.atomic.AtomicBoolean(false)
        var engine:TextToSpeech?=null
        val handler=Handler(Looper.getMainLooper())
        engine=TextToSpeech(context.applicationContext) { result->handler.post {
            if (disposed.get()) return@post
            voices=engine?.let{TtsCatalog.voices(it)}.orEmpty()
            status=if(result==TextToSpeech.SUCCESS) if(voices.isEmpty()) "Bu motorda yüklü Türkçe ses bulunamadı." else "Türkçe telefon sesleri" else "Telefon ses motoru açılamadı."
        } }
        onDispose{
            disposed.set(true)
            handler.removeCallbacksAndMessages(null)
            runCatching { engine?.shutdown() }
            engine = null
        }
    }
    Text("Ses ve yüz",style=MaterialTheme.typography.titleMedium)
    StudioCompanionFace("preview",Modifier.size(80.dp),reduceMotion=true,color=color,style=style)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("theme" to "Tema","lavender" to "Lavanta","mint" to "Nane","pink" to "Pembe","blue" to "Mavi","peach" to "Şeftali").forEach{(id,label)->FilterChip(color==id,{onColor(id)},label={Text(label)})}
    }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("auto" to "Otomatik","bunny" to "Tavşan","bear" to "Ayıcık","cat" to "Kedi","sprout" to "Filiz").forEach{(id,label)->FilterChip(style==id,{onStyle(id)},label={Text(label)})}
    }
    Text(status,style=MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(voice.isBlank(),{onVoice("")},label={Text("Hermes’in sesi")})
        voices.take(12).forEach{v->FilterChip(voice==v.name,{onVoice(v.name)},label={Text(v.label)})}
    }
}
