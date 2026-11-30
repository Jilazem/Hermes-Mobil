package com.hermes.mobile.data

import java.net.URI

internal fun webOrigin(url:String):String? = runCatching {
    val u=URI(url);val scheme=u.scheme?.lowercase() ?: return null;val host=u.host?.lowercase() ?: return null
    if(scheme !in setOf("http","https") || u.userInfo!=null || (scheme=="http" && !isPrivateHost(host)))return null
    "$scheme://$host:${if(u.port>=0)u.port else if(scheme=="https")443 else 80}"
}.getOrNull()

internal fun webCandidates(profile:ServerProfile):List<String> = listOf(
    profile.webappUrl,
    profile.normalizedRemote.takeIf{it.isNotBlank()}?.trimEnd('/')?.plus("/#/"),
    profile.copy(webappUrlConfig="").webappUrl.takeIf{runCatching{URI(it).host?.let(::isPrivateHost)==true}.getOrDefault(false)},
).filterNotNull().filter{webOrigin(it)!=null}.distinct()

internal fun webAllows(url:String,entries:List<String>):Boolean = webOrigin(url)?.let{origin->entries.any{webOrigin(it)==origin}} ?: false

/**
 * Dashboard'un "Nous Research" girişi (OAuth) bu sabit HTTPS sayfasına 302 ile yönlenir ve
 * /auth/callback ile sunucuya döner. WebView bu sayfayı engellediğinde giriş hiç tamamlanmıyor,
 * oturum çerezi yazılmıyordu (telefon, 30.11.2026). Yalnız ana sayfa GEZİNMESİ için izinlidir;
 * dosya seçici, medya izni, indirme ve görünüm betiği hâlâ yalnız [webAllows] adreslerinde çalışır.
 */
internal val WEB_SIGN_IN_ORIGINS=setOf("https://portal.nousresearch.com:443")

internal fun webAllowsNavigation(url:String,entries:List<String>):Boolean =
    webAllows(url,entries) || webOrigin(url)?.let{it in WEB_SIGN_IN_ORIGINS} == true

/** Google refuses sign-in inside embedded WebViews (disallowed_useragent); never spoof around it. */
internal val WEB_SIGN_IN_REFUSES_WEBVIEW=setOf("accounts.google.com")

internal enum class WebNav { WORKSPACE, SIGN_IN_START, SIGN_IN_STEP, SIGN_IN_REFUSED, EXTERNAL }

/**
 * Main-frame navigation decision. The Nous portal hands off to its identity providers
 * (api.workos.com → Microsoft, auth.openai.com, Privy/GitHub, e-mail) and back again, so once a
 * sign-in has reached the portal any HTTPS page may load until the flow returns to a Hermes
 * origin or [signInActive] lapses. Only navigation widens: file chooser, media permissions,
 * downloads and injected script stay gated by [webAllows].
 */
internal fun webNavigation(url:String,entries:List<String>,signInActive:Boolean):WebNav {
    if(webAllows(url,entries))return WebNav.WORKSPACE
    val origin=webOrigin(url) ?: return WebNav.EXTERNAL
    if(origin in WEB_SIGN_IN_ORIGINS)return WebNav.SIGN_IN_START
    if(!signInActive || !origin.startsWith("https://"))return WebNav.EXTERNAL
    val host=runCatching{URI(url).host?.lowercase()}.getOrNull() ?: return WebNav.EXTERNAL
    return if(host in WEB_SIGN_IN_REFUSES_WEBVIEW)WebNav.SIGN_IN_REFUSED else WebNav.SIGN_IN_STEP
}

/** A sign-in that wanders off for this long without coming back is over. */
internal const val WEB_SIGN_IN_WINDOW_MS=10*60*1000L

/** Do not send Back into a failed alternate origin or an old sign-in page. */
internal fun webCanReturnTo(previous:String?,current:String?,entries:List<String>):Boolean = runCatching {
    if(previous==null || current==null || !webAllows(previous,entries) || !webAllows(current,entries))return false
    val path=URI(previous).path.orEmpty()
    webOrigin(previous)==webOrigin(current) && path!="/login" && !path.startsWith("/auth/")
}.getOrDefault(false)

internal fun webEntrySettingIsValid(value:String):Boolean = value.isBlank() || runCatching{
    val url=value.trim();val uri=URI(url)
    webOrigin(url)!=null && uri.rawQuery==null && uri.fragment in listOf(null,"/")
}.getOrDefault(false)

/** A failed image is not a failed workspace. Only its main document and bootstrap API matter. */
internal fun webHttpFailure(status:Int,url:String,isMainFrame:Boolean,entries:List<String>):String? {
    if(status<400 || !webAllows(url,entries))return null
    val path=runCatching{URI(url).path}.getOrNull()
    if(!isMainFrame && path !in setOf("/api/webapp/socket-ticket","/api/webapp/launch"))return null
    return when(status){
        401->"Web oturumunun süresi doldu. Yenileyerek tekrar giriş yapabilirsin."
        403->"Sunucu bu adresten web bağlantısını reddetti (403). Bağlantı ayarını kontrol edebilir veya yeniden deneyebilirsin."
        else->"Hermes Web açılamadı (HTTP $status). Bağlantıyı değiştir veya yeniden dene."
    }
}

/** Only the observed session route can cross the two configured origins, never login parameters. */
internal fun webSessionFragment(url:String):String? = runCatching {
    if(webOrigin(url)==null)return null
    val u=URI(url)
    if(u.path !in listOf("","/") || u.query!=null)return null
    u.fragment?.takeIf{it=="/" || it.matches(Regex("/local-[a-f0-9]{16,128}"))}
}.getOrNull()

internal fun webConnectionTarget(current:String?,entry:String):String = runCatching {
    val fragment=current?.let(::webSessionFragment) ?: return entry
    val target=URI(entry)
    if(webOrigin(entry)==null || target.path !in listOf("","/") || target.query!=null)return entry
    URI(target.scheme,target.authority,target.path.ifEmpty{"/"},null,fragment).toString()
}.getOrDefault(entry)

/** Native-to-web handoff carries only a recognized canonical conversation id, never text. */
internal fun webSessionTarget(entry:String,sessionId:String?):String? = runCatching {
    if(sessionId==null || !sessionId.matches(Regex("local-[a-f0-9]{16,128}")) || webOrigin(entry)==null)return null
    val u=URI(entry)
    if(u.path !in listOf("","/") || u.query!=null)return null
    URI(u.scheme,u.authority,u.path.ifEmpty{"/"},null,"/$sessionId").toString()
}.getOrNull()
