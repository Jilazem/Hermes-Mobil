package com.hermes.mobile.ui

import android.media.MediaPlayer
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hermes.mobile.data.safeExternalUrl

/** Playback is explicit, scoped to the visible message and stopped when leaving the app. */
@Composable
internal fun ConversationAudio(url: String, label: String) {
    val safe = safeExternalUrl(url) ?: return
    var player by remember(safe) { mutableStateOf<MediaPlayer?>(null) }
    var loading by remember(safe) { mutableStateOf(false) }
    var error by remember(safe) { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun stop() { player?.let { runCatching { it.release() } }; player = null; loading = false }
    DisposableEffect(safe, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stop() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stop() }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(label.ifBlank { "Ses dosyası" }, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    if (player != null) stop() else {
                        error = null; loading = true
                        val candidate = MediaPlayer()
                        player = candidate
                        candidate.setOnPreparedListener {
                            if (player === it) { loading = false; it.start() }
                        }
                        candidate.setOnCompletionListener { if (player === it) stop() }
                        candidate.setOnErrorListener { current, _, _ ->
                            if (player === current) { stop(); error = "Ses açılamadı. Bağlantıyı denetleyin." }; true
                        }
                        runCatching { candidate.setDataSource(safe); candidate.prepareAsync() }
                            .onFailure { stop(); error = "Ses açılamadı. Bağlantıyı denetleyin." }
                    }
                }) { Text(if (loading) "Yükleniyor · Durdur" else if (player != null) "Durdur" else "Dinle") }
                Spacer(Modifier.weight(1f))
                ConversationDownloadButton(safe, label)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/**
 * Public http(s) file to the phone's Downloads folder through the system DownloadManager.
 * No cookies, tokens or headers are attached; server files with credentials use the
 * authenticated "Kaydet" path in [ServerConversationMedia] instead.
 */
@Composable
internal fun ConversationDownloadButton(url: String, label: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val safe = safeExternalUrl(url) ?: return
    var state by remember(safe) { mutableStateOf("") }
    TextButton(onClick = {
        state = runCatching { enqueueConversationDownload(context, safe, label); "İndiriliyor…" }
            .getOrElse { "İndirilemedi" }
    }) { Text(state.ifBlank { "İndir" }) }
}

internal fun conversationDownloadName(url: String, label: String): String {
    val guessed = android.webkit.URLUtil.guessFileName(url, null, null)
    val base = guessed.ifBlank { label }.ifBlank { "hermes-dosya" }
    return base.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").take(120)
}

private fun enqueueConversationDownload(context: android.content.Context, url: String, label: String) {
    val name = conversationDownloadName(url, label)
    val request = android.app.DownloadManager.Request(android.net.Uri.parse(url))
        .setTitle(name)
        .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
    // Android 10+ writes to public Downloads without a storage permission.
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
        request.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, "Hermes/$name")
    else
        request.setDestinationInExternalFilesDir(context, android.os.Environment.DIRECTORY_DOWNLOADS, name)
    context.getSystemService(android.app.DownloadManager::class.java).enqueue(request)
}

/**
 * Generated HTML renders inline and open by default as a static document: no scripts,
 * network, local files or native bridge. "Etkileşimli çalıştır" turns on JavaScript for
 * this one preview only; network, file access, new windows and navigation stay blocked,
 * so a question/quiz page works but cannot reach anything outside itself.
 */
@Composable
internal fun HtmlDocumentPreview(html: String, onOpenLink: (String) -> Unit) {
    var interactive by remember(html) { mutableStateOf(false) }
    var fullScreen by remember(html) { mutableStateOf(false) }
    val hasScript = remember(html) { htmlNeedsScript(html) }
    Column(Modifier.fillMaxWidth()) {
        androidx.compose.runtime.key(interactive) {
            SandboxedHtml(html, interactive, onOpenLink, Modifier.fillMaxWidth().height(320.dp))
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (hasScript) TextButton(onClick = { interactive = !interactive }) {
                Text(if (interactive) "Statik görünüm" else "Etkileşimli çalıştır")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { fullScreen = true }) { Text("Tam ekran") }
        }
    }
    if (fullScreen) Dialog(
        onDismissRequest = { fullScreen = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { fullScreen = false }) { Text("Kapat") }
                }
                SandboxedHtml(html, interactive, onOpenLink, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/** True when the page carries script or inline handlers, i.e. it only works interactively. */
internal fun htmlNeedsScript(html: String): Boolean =
    Regex("""<script\b|\son[a-z]+\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(html)

/** Fits generated pages to the phone: no horizontal overflow, readable text. */
internal fun mobileHtmlDocument(html: String): String {
    val style = "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<style>html,body{max-width:100%;overflow-x:hidden;word-wrap:break-word}" +
        "img,video,canvas,svg,table,pre,iframe{max-width:100%!important;height:auto}" +
        "pre{white-space:pre-wrap}button,input,select,label{min-height:44px;font-size:16px}</style>"
    // `<head>` but never `<header>`; with no head, go after any doctype so the page stays in standards mode.
    val anchor = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
        ?: Regex("^\\s*<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)
    return if (anchor != null) html.substring(0, anchor.range.last + 1) + style + html.substring(anchor.range.last + 1)
    else style + html
}

@Composable
private fun SandboxedHtml(html: String, interactive: Boolean, onOpenLink: (String) -> Unit, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context -> WebView(context).apply {
            settings.javaScriptEnabled = interactive
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            settings.domStorageEnabled = false
            settings.setGeolocationEnabled(false)
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request?.isForMainFrame == true && request.hasGesture())
                        safeExternalUrl(request.url.toString())?.let(onOpenLink)
                    return true
                }
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    // Belt and braces next to blockNetworkLoads: nothing but the inline document loads.
                    val scheme = request?.url?.scheme?.lowercase()
                    return if (scheme == "data" || scheme == "about") null
                    else android.webkit.WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                }
            }
            loadDataWithBaseURL(null, mobileHtmlDocument(html), "text/html", "UTF-8", null)
        } },
        onRelease = { it.stopLoading(); it.destroy() },
    )
}