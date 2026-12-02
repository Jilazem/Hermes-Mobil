package com.hermes.mobile.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hermes.mobile.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

internal val LocalConversationServer = staticCompositionLocalOf<ServerProfile?> { null }

@Composable
internal fun ConversationMediaScope(server: ServerProfile?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalConversationServer provides server, content = content)
}

/** Credentials never go into a URL, external browser, media decoder or cross-origin redirect. */
@Composable
internal fun ServerConversationMedia(raw: String, kind: MediaKind, label: String, onOpenLink: (String) -> Unit) {
    val server = LocalConversationServer.current
    val context = LocalContext.current
    val url = server?.let { serverMediaUrl(raw, it) }
    // Open by default: every kind loads on sight. The first, automatic load is capped at
    // [AUTO_MEDIA_LIMIT] so a huge video on mobile data waits for an explicit tap.
    var requestLoad by remember(url, server?.token) { mutableIntStateOf(1) }
    var tooLarge by remember(url, server?.token) { mutableLongStateOf(0) }
    var file by remember(url, server?.token) { mutableStateOf<File?>(null) }
    var error by remember(url, server?.token) { mutableStateOf<String?>(null) }
    var loading by remember(url, server?.token) { mutableStateOf(false) }
    var transferred by remember(url) { mutableLongStateOf(0) }
    var totalBytes by remember(url) { mutableLongStateOf(-1) }
    val scope=rememberCoroutineScope()
    val save=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(ServerFileDownload.mimeFor(conversationFileName(raw)))
    ) { uri ->
        val source=file
        if(uri!=null && source!=null)scope.launch {
            runCatching{withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri).use{out->checkNotNull(out);source.inputStream().use{it.copyTo(out)}}}}
                .onFailure{error="Dosya kaydedilemedi. Yeniden deneyebilirsin."}
        }
    }
    LaunchedEffect(url, server?.token, requestLoad) {
        val activeUrl = url ?: return@LaunchedEffect
        val token = server?.token.orEmpty()
        loading = true; error = null
        try {
            val cap = if (requestLoad == 1) AUTO_MEDIA_LIMIT else Long.MAX_VALUE
            file = withContext(Dispatchers.IO) { cacheServerMedia(context.cacheDir, activeUrl, token, kind, cap) { count,total -> scope.launch { transferred=count;totalBytes=total } } }
            tooLarge = 0
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: MediaTooLargeForAutoLoad) { tooLarge = e.bytes }
        catch (_: Exception) { error = "Dosya açılamadı. Bağlantıyı ve sunucudaki dosya erişimini kontrol edin." }
        finally { loading = false }
    }
    DisposableEffect(url, server?.token) { onDispose { file?.delete() } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.primaryContainer) {
                    Text(when(kind){MediaKind.IMAGE->"▧";MediaKind.AUDIO->"♫";MediaKind.VIDEO->"▶";else->"▤"},Modifier.padding(10.dp),color=MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text(label.ifBlank { conversationFileName(raw) }, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    Text(when(kind){MediaKind.IMAGE->"Dokun ve büyüt";MediaKind.AUDIO->"Ses · oynat ve kaydet";MediaKind.VIDEO->"Video · oynat ve kaydet";else->"Belge · görüntüle ve kaydet"},style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if(loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if(totalBytes>0) "${transferred/1024} / ${totalBytes/1024} KB" else "${transferred/1024} KB alındı",style=MaterialTheme.typography.labelSmall)
            }
            if (url == null) Text("Dosyayı açmak için Hermes sunucusuna bağlanın.", style = MaterialTheme.typography.bodySmall)
            else if (file == null) TextButton(enabled = !loading, onClick = { requestLoad++ }) {
                Text(if (loading) "Yükleniyor…" else if (error != null) "Yeniden dene" else "${when(kind) { MediaKind.AUDIO -> "Sesi"; MediaKind.VIDEO -> "Videoyu"; MediaKind.HTML -> "HTML sayfasını"; MediaKind.NONE -> "Belgeyi"; else -> "Görseli" }} aç${if (tooLarge > 0) " · ${tooLarge / (1024 * 1024)} MB" else ""}")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            file?.let { local ->
                when (kind) {
                    MediaKind.IMAGE -> {
                        val bitmap = remember(local) { sampledServerBitmap(local) }
                        var fullScreen by remember { mutableStateOf(false) }
                        if (bitmap != null) {
                            Image(
                                bitmap.asImageBitmap(),
                                label,
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp)
                                    .clickable { fullScreen = true },
                            )
                            if (fullScreen) {
                                var scale by remember { mutableFloatStateOf(1f) }
                                var panX by remember { mutableFloatStateOf(0f) }
                                var panY by remember { mutableFloatStateOf(0f) }
                                Dialog(onDismissRequest = { fullScreen = false }) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.92f))
                                            .clickable { fullScreen = false },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Image(
                                            bitmap.asImageBitmap(),
                                            label,
                                            Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 680.dp)
                                                .pointerInput(Unit) {
                                                    detectTransformGestures { _, pan, zoom, _ ->
                                                        scale = (scale * zoom).coerceIn(1f, 4f)
                                                        if (scale > 1f) {
                                                            panX += pan.x
                                                            panY += pan.y
                                                        } else {
                                                            panX = 0f
                                                            panY = 0f
                                                        }
                                                    }
                                                }
                                                .graphicsLayer(
                                                    scaleX = scale,
                                                    scaleY = scale,
                                                    translationX = panX,
                                                    translationY = panY,
                                                ),
                                        )
                                    }
                                }
                            }
                        } else Text("Bu görsel biçimi telefonda açılamadı.")
                    }
                    MediaKind.AUDIO, MediaKind.VIDEO -> LocalConversationPlayback(local, kind == MediaKind.AUDIO)
                    MediaKind.HTML -> {
                        val html = remember(local) { local.readText(Charsets.UTF_8) }
                        HtmlDocumentPreview(html, onOpenLink)
                    }
                    else -> {
                        if(conversationFileName(raw).endsWith(".pdf",ignoreCase=true)) LocalPdfPreview(local)
                        TextButton(onClick={
                        runCatching{
                            val name=conversationFileName(raw)
                            val dir=File(context.cacheDir,"server-files").apply{mkdirs()}
                            val target=File.createTempFile("document-","."+name.substringAfterLast('.',"bin"),dir)
                            local.copyTo(target,overwrite=true)
                            val uri=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".fileprovider",target)
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri,ServerFileDownload.mimeFor(name)).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure{error="Bu belgeyi açan uygulama bulunamadı. Kaydet seçeneğini kullanabilirsin."}
                    }){Text("Uygulamayla aç")}
                    }
                }
                TextButton(onClick={save.launch(conversationFileName(raw))}){Text("Kaydet")}
            }
        }
    }
}

@Composable
private fun LocalConversationPlayback(file: File, audio: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var view by remember(file) { mutableStateOf<VideoView?>(null) }
    var error by remember(file) { mutableStateOf(false) }
    DisposableEffect(file, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) view?.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); view?.stopPlayback() }
    }
    TextButton(onClick = { view?.let { if (it.isPlaying) it.pause() else it.start() } }) { Text("Oynat / Duraklat") }
    AndroidView(modifier = Modifier.fillMaxWidth().height(if (audio) 60.dp else 220.dp), factory = { context -> VideoView(context).apply {
        setMediaController(MediaController(context).also { it.setAnchorView(this) })
        setOnErrorListener { _, _, _ -> error = true; true }
        setVideoURI(Uri.fromFile(file))
        view = this
    } }, onRelease = { it.stopPlayback() })
    if (error) Text("Bu medya biçimi telefonda oynatılamadı.", color = MaterialTheme.colorScheme.error)
}

private fun sampledServerBitmap(file: File): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 100_000_000L) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Size above which media is not fetched without a tap (protects mobile data and memory). */
internal const val AUTO_MEDIA_LIMIT = 25L * 1024 * 1024

internal class MediaTooLargeForAutoLoad(val bytes: Long) : Exception("media larger than the automatic-load cap")

internal fun cacheServerMedia(cache:File,url:String,token:String,kind:MediaKind):File = cacheServerMedia(cache,url,token,kind,Long.MAX_VALUE){_,_->}

internal fun cacheServerMedia(cache: File, url: String, token: String, kind: MediaKind, autoCap: Long = Long.MAX_VALUE, onProgress:(Long,Long)->Unit): File {
    val limit = if (kind == MediaKind.HTML) 2L * 1024 * 1024 else if(kind==MediaKind.VIDEO)256L*1024*1024 else 64L * 1024 * 1024
    val directory = File(cache, "conversation-media").apply { mkdirs() }
    directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() }
    check(directory.listFiles().orEmpty().sumOf { it.length() } <= 384L * 1024 * 1024 - limit)
    val target = File.createTempFile("media-", ".bin", directory)
    try {
        val http = com.hermes.mobile.data.SharedHttp.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
        val request = okhttp3.Request.Builder().url(url)
            .header("X-Hermes-Session-Token", token)
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .build()
        http.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            val body = checkNotNull(response.body)
            check(body.contentLength() <= limit)
            if (body.contentLength() > autoCap) throw MediaTooLargeForAutoLoad(body.contentLength())
            onProgress(0,body.contentLength())
            body.byteStream().use { input -> target.outputStream().use { output ->
                val bytes = ByteArray(8192); var total = 0L
                while (true) {
                    val read = input.read(bytes); if (read < 0) break
                    total += read; check(total <= limit)
                    if (total > autoCap) throw MediaTooLargeForAutoLoad(total)
                    output.write(bytes, 0, read)
                    if(total % (256*1024)<read)onProgress(total,body.contentLength())
                }
                onProgress(total,body.contentLength())
            } }
        }
        return target
    } catch (e: Exception) { target.delete(); throw e }
}

@Composable private fun LocalPdfPreview(file:File) {
    var page by remember(file){mutableIntStateOf(0)}
    var pages by remember(file){mutableIntStateOf(0)}
    var bitmap by remember(file){mutableStateOf<android.graphics.Bitmap?>(null)}
    var problem by remember(file){mutableStateOf(false)}
    LaunchedEffect(file,page) {
        problem=false
        val result=withContext(Dispatchers.IO){runCatching {
            android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use{descriptor->
                android.graphics.pdf.PdfRenderer(descriptor).use{renderer->
                    val count=renderer.pageCount
                    renderer.openPage(page.coerceIn(0,(count-1).coerceAtLeast(0))).use{p->
                        val width=1000;val height=(width.toFloat()*p.height/p.width.coerceAtLeast(1)).toInt().coerceIn(1,2500)
                        val image=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888)
                        image.eraseColor(android.graphics.Color.WHITE);p.render(image,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        count to image
                    }
                }
            }
        }}
        result.onSuccess{pages=it.first;bitmap=it.second}.onFailure{problem=true}
    }
    bitmap?.let{Image(it.asImageBitmap(),"PDF sayfası ${page+1}",Modifier.fillMaxWidth().heightIn(max=340.dp))}
    if(problem)Text("PDF önizlemesi açılamadı. Uygulamayla aç veya Kaydet seçebilirsin.",style=MaterialTheme.typography.bodySmall)
    if(pages>0)Row(verticalAlignment=Alignment.CenterVertically){TextButton(enabled=page>0,onClick={page--}){Text("Önceki")};Text("${page+1} / $pages",style=MaterialTheme.typography.labelSmall);TextButton(enabled=page+1<pages,onClick={page++}){Text("Sonraki")}}
}
