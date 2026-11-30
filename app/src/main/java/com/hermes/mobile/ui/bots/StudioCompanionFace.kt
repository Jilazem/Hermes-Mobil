package com.hermes.mobile.ui.bots

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.graphics.Path

internal enum class CompanionState { Idle, Listening, Thinking, Speaking, Working, ApprovalWait, Success, Error, Sleep }

/** Original little creatures, drawn with the current theme; no remote assets. */
@Composable
internal fun StudioCompanionFace(identity: String, modifier: Modifier = Modifier, state: CompanionState = CompanionState.Idle, audioLevel: Float = 0f, reduceMotion: Boolean = false, color: String = "theme", style: String = "auto") {
    val context=LocalContext.current
    var powerSave by remember { mutableStateOf((context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode) }
    DisposableEffect(context) {
        val receiver=object:android.content.BroadcastReceiver() { override fun onReceive(c:android.content.Context?,i:android.content.Intent?) {
            powerSave=(context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
        } }
        androidx.core.content.ContextCompat.registerReceiver(context,receiver,android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val still=reduceMotion || powerSave || android.provider.Settings.Global.getFloat(context.contentResolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f
    var elapsed by remember(identity) { mutableLongStateOf(0L) }
    var gaze by remember(identity) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(still,state,identity) {
        if(!still && state!=CompanionState.Sleep) {
            val start=android.os.SystemClock.uptimeMillis()
            while(isActive) { elapsed=android.os.SystemClock.uptimeMillis()-start;delay(if(state==CompanionState.Idle || state==CompanionState.ApprovalWait) 160 else 33) }
        }
    }
    val palette = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary)
    val fill = when(color) {"lavender"->androidx.compose.ui.graphics.Color(0xFFB9ABF4);"mint"->androidx.compose.ui.graphics.Color(0xFFACDFD1);"pink"->androidx.compose.ui.graphics.Color(0xFFF1B7CC);"blue"->androidx.compose.ui.graphics.Color(0xFFADCFF5);"peach"->androidx.compose.ui.graphics.Color(0xFFF2C6AA);else->palette[(identity.hashCode() and Int.MAX_VALUE) % palette.size]}
    val ink = if(color=="theme") MaterialTheme.colorScheme.onPrimary else androidx.compose.ui.graphics.Color(0xFF17192F)
    val kind=when(style){"bunny"->0;"bear"->1;"cat"->2;"sprout"->3;else->(identity.hashCode() and Int.MAX_VALUE)%4}
    Canvas(modifier.semantics { stateDescription=when(state) {
        CompanionState.Idle->"Hazır";CompanionState.Listening->"Dinliyor";CompanionState.Thinking->"Düşünüyor"
        CompanionState.Speaking->"Konuşuyor";CompanionState.Working->"Çalışıyor";CompanionState.ApprovalWait->"Onay bekliyor"
        CompanionState.Success->"Tamamlandı";CompanionState.Error->"Hata";CompanionState.Sleep->"Dinleniyor"
    } }.pointerInput(identity) { detectTapGestures { gaze=Offset((it.x/size.width-.5f)*.06f,(it.y/size.height-.5f)*.04f) } }) {
        val w = size.width; val h = size.height
        val blink=if(state==CompanionState.Sleep || (!still && elapsed%5200 in 4640..4800)) .12f else 1f
        if(!still && state in listOf(CompanionState.Thinking,CompanionState.Working,CompanionState.Success)) {
            val pulse=kotlin.math.sin(elapsed/370.0).toFloat()
            drawContext.transform.translate(0f,-h*.025f*(pulse+1f))
            drawContext.transform.scale(1f+.018f*pulse,1f-.018f*pulse,Offset(w/2,h/2))
        }
        if(kind==0) {
            drawOval(fill, Offset(w*.06f,h*.02f), Size(w*.25f,h*.5f))
            drawOval(fill, Offset(w*.69f,h*.02f), Size(w*.25f,h*.5f))
        } else if(kind==1) {
            for(x in listOf(.05f,.65f)) drawCircle(fill,w*.18f,Offset(w*(x+.15f),h*.27f))
        } else if(kind==2) {
            for(x in listOf(.12f,.62f)) drawPath(Path().apply { moveTo(w*x,h*.43f); lineTo(w*(x+.09f),h*.05f); lineTo(w*(x+.27f),h*.36f); close() },fill)
        } else {
            drawOval(fill,Offset(w*.3f,h*.08f),Size(w*.15f,h*.35f))
            drawOval(fill,Offset(w*.52f,h*.04f),Size(w*.15f,h*.35f))
        }
        drawOval(fill,Offset(w*.18f,h*.81f),Size(w*.24f,h*.16f))
        drawOval(fill,Offset(w*.58f,h*.81f),Size(w*.24f,h*.16f))
        drawRoundRect(fill, Offset(w*.12f,h*.2f), Size(w*.76f,h*.72f), CornerRadius(w*.32f))
        for (x in listOf(.36f,.64f)) {
            val eyeLift=if(state==CompanionState.Thinking) -.04f else 0f
            drawOval(ink,Offset(w*(x-.06f+gaze.x),h*(.53f+gaze.y+eyeLift)-w*.065f*blink),Size(w*.12f,w*.13f*blink))
            if(blink>.5f) drawCircle(androidx.compose.ui.graphics.Color.White, w*.018f, Offset(w*(x-.015f+gaze.x),h*(.51f+gaze.y+eyeLift)))
        }
        for(x in listOf(.24f,.76f)) drawOval(androidx.compose.ui.graphics.Color(0xFFFFB2BF).copy(alpha=.65f),Offset(w*(x-.055f),h*.62f),Size(w*.11f,h*.06f))
        if(state==CompanionState.Speaking) drawOval(ink,Offset(w*.43f,h*.65f),Size(w*.14f,h*(.04f+audioLevel.coerceIn(0f,1f)*.13f)))
        else drawArc(ink,if(state==CompanionState.Error) 180f else 0f, 180f, false, Offset(w*.40f,h*.61f), Size(w*.20f,h*.13f), style=androidx.compose.ui.graphics.drawscope.Stroke(w*.026f))
        if(state==CompanionState.Working || state==CompanionState.Listening || state==CompanionState.ApprovalWait || state==CompanionState.Success) {
            val dotColor=when(state) { CompanionState.Error->androidx.compose.ui.graphics.Color(0xFFE9A8B8);else->fill }
            drawCircle(dotColor,w*.045f,Offset(w*.9f,h*.16f))
        }
    }
}
