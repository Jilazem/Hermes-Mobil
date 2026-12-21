package com.hermes.mobile.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable internal data class PhoneCompanionMessage(val role:String,val text:String)
internal data class PhoneCompanion(val id:String,val name:String,val role:String,val prompt:String)
internal val phoneCompanions=listOf(
    PhoneCompanion("piko","Piko","Gününü sadeleştirir","İşleri kısa ve uygulanabilir adımlara böl."),
    PhoneCompanion("mirmir","Mırmır","Dikkatli ikinci göz","Metindeki hata ve belirsizlikleri açıkça göster. Kaynakta olmayanı uydurma."),
    PhoneCompanion("citir","Çıtır","Fikirleri canlandırır","Kullanıcının isteğine uygun üç özgün ve kısa fikir sun.")
)

/** No Bot API registration, gateway session, group sync or automatic transcript read. */
internal class PhoneCompanionStore(context:Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs: android.content.SharedPreferences = openSafeEncryptedPrefs(appContext, "phone-companions-v1")
    private val json=Json{ignoreUnknownKeys=true}
    fun messages(key:String):List<PhoneCompanionMessage> = runCatching {
        json.decodeFromString<List<PhoneCompanionMessage>>(prefs.getString("chat-$key","[]") ?: "[]")
    }.getOrDefault(emptyList())
    fun save(key:String,items:List<PhoneCompanionMessage>){
        val bounded = items.takeLast(120).map { it.copy(text = it.text.take(24000)) }
        require(bounded.all{it.role in setOf("user","assistant")})
        check(prefs.edit().putString("chat-$key",json.encodeToString(bounded)).commit())
    }
    fun value(key:String):String=prefs.getString(key,"").orEmpty()
    fun set(key:String,value:String){check(prefs.edit().putString(key,value).commit())}

    companion object {
        internal fun openSafeEncryptedPrefs(appContext: Context, name: String): android.content.SharedPreferences {
            return runCatching {
                TinkSharedPreferences.open(appContext, name)
            }.getOrElse { err ->
                DiagLog.w("prefs", "TinkSharedPreferences '$name' açılamadı (${err.javaClass.simpleName}); yerel yedek kullanılıyor")
                appContext.getSharedPreferences("${name}_fallback", Context.MODE_PRIVATE)
            }
        }
    }
}

internal fun companionContext(messages:List<SessionMessage>):String = messages
    .filter{it.role in setOf("user","assistant") && !it.content.isNullOrBlank()}.takeLast(16)
    .joinToString("\n"){it.role+": "+it.content.orEmpty().take(3000)}.takeLast(16000)
