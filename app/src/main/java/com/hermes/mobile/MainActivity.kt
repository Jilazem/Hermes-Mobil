package com.hermes.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Surface
import com.hermes.mobile.data.PROJECT_DOMAIN_ALL
import com.hermes.mobile.data.ProjectRepository
import com.hermes.mobile.data.db.ProjectEntity
import com.hermes.mobile.ui.AssignSessionProjectDialog
import com.hermes.mobile.ui.FeedScreen
import com.hermes.mobile.ui.ProjectDeleteConfirmDialog
import com.hermes.mobile.ui.ProjectEditorDialog
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.hermes.mobile.ui.NotificationsScreen
import com.hermes.mobile.ui.FollowingScreen
import com.hermes.mobile.ui.ModulesTab
import com.hermes.mobile.data.ActivityInbox
import com.hermes.mobile.data.ActivityNotice
import com.hermes.mobile.data.noticesForProfile
import com.hermes.mobile.data.followedUpdates
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.ui.CameraScreen
import com.hermes.mobile.ui.ChatScreen
import com.hermes.mobile.ui.CommandPalette
import com.hermes.mobile.ui.ConnectScreen
import com.hermes.mobile.ui.FileRef
import java.io.File
import com.hermes.mobile.ui.DrivingScreen
import com.hermes.mobile.ui.HomeScreen
import com.hermes.mobile.ui.JarvisScreen
import com.hermes.mobile.ui.LiveVoiceSheet
import com.hermes.mobile.ui.ModelPickerSheet
import com.hermes.mobile.ui.PanelScreen
import com.hermes.mobile.ui.ProfileSheet
import com.hermes.mobile.ui.TerminalScreen
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.collectAsState
import com.hermes.mobile.ui.SessionDetailScreen
import com.hermes.mobile.ui.HomeFeedScreen
import com.hermes.mobile.ui.SessionDrawerContent
import com.hermes.mobile.ui.drawerListItems
import com.hermes.mobile.ui.drawerRows
import com.hermes.mobile.ui.visibleDrawerRows
import com.hermes.mobile.ui.lastSessionToRestore
import com.hermes.mobile.ui.SettingsScreen
import com.hermes.mobile.ui.AppLockGate
import com.hermes.mobile.data.CrashGuard
import com.hermes.mobile.data.AssistantModeLogic
import com.hermes.mobile.data.AssistantRole
import com.hermes.mobile.data.LocalModelClient
import com.hermes.mobile.data.toVoicePrefs
import com.hermes.mobile.data.DiagLog
import com.hermes.mobile.data.ShareHandoff
import com.hermes.mobile.data.LiveSession
import com.hermes.mobile.ui.liveSessionTitle
import com.hermes.mobile.ui.readableTitle
import com.hermes.mobile.ui.ShareTargetScreen
import com.hermes.mobile.ui.theme.themeById
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.Lang
import com.hermes.mobile.ui.LocalLang
import com.hermes.mobile.ui.S
import com.hermes.mobile.ui.serviceLang

class MainActivity : ComponentActivity() {
    private var carLaunchRedirect = false

    /** CAR_LAUNCHER is a UI route, never a message inbox or a phone-command request. */
    @Suppress("DEPRECATION")
    private fun openCarEntry(incoming: Intent?, finishRouter: Boolean): Boolean {
        if (incoming?.hasCategory("android.intent.category.CAR_LAUNCHER") != true) return false
        com.hermes.mobile.car.MolaCarMode.enableBoth(this)
        // AA girişinde de istenir: süreç AA oturumu boyunca ayakta kalmalı.
        requestBatteryExemptionOnce()
        val displayId = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) display?.displayId else windowManager.defaultDisplay.displayId
        }.getOrNull()
        val target=Intent(this,com.hermes.mobile.car.ParkedMolaActivity::class.java)
            .putExtra("hermes_car_entry",true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (displayId!=null) startActivity(target,android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
        else startActivity(target)
        if (finishRouter) { carLaunchRedirect = true; finish() }
        return true
    }

    companion object {
        /** Jarvis panelinden "Sohbette aç": asistan oturumunun kimliği. */
        const val EXTRA_OPEN_SESSION = "hermes_open_session"
        const val EXTRA_OPEN_PROFILE = "hermes_open_profile"
    }

    private val viewModel: AppViewModel by viewModels()
    private val chatViewModel: ChatViewModel by viewModels()
    private val liveViewModel: LiveSessionsViewModel by viewModels()
    private val voiceViewModel: LiveVoiceViewModel by viewModels()
    private val panelViewModel: PanelViewModel by viewModels()

    /** Sistem çoklu foto/görsel seçici — Android 13+ izin istemez, diske akışlı kopyalar. */
    private val pickImage = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris -> if (uris.isNotEmpty()) stageAndAttachPickedUris(uris, forceImageHint = true) }

    /** Çoklu belge/dosya/video seçici — 100 MB'a kadar readBytes() OOM olmadan akışlı alır. */
    private val pickFile = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) stageAndAttachPickedUris(uris, forceImageHint = false) }

    private val requestMic = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) chatViewModel.startDictation() }

    private val requestCamera = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* izin verilince kullanıcı düğmeye yeniden basar */ }

    private val requestNotif = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* sürüş kipi bildirimi için; reddedilse de servis çalışır */ }

    /**
     * Tur-13: asistan modu için mikrofon izni — **sessiz** istek.
     *
     * [requestMic]'ten ayrı: onun geri çağrısı izin verilince dikte
     * oturumunu kendiliğinden başlatıyor. Asistan hareketinde istenen şey
     * yalnız iznin sorulması; kaydı kullanıcı bas-konuş ile başlatır
     * ("otomatik kayda başlama" şartı).
     */
    /** Jarvis kurulumu: önce mikrofon izni, sonra asistan rolü (iki diyalog üst üste binmesin). */
    private var roleAfterMic = false
    /** v9 HOTFIX: mikrofon izni istendikten sonra kullanıcı onaylarsa otomatik yürütülecek ses eylemi. */
    private var pendingMicAction: (() -> Unit)? = null

    private val requestMicQuiet = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val next = pendingMicAction
        pendingMicAction = null
        if (granted) {
            next?.invoke()
        } else if (next != null) {
            android.widget.Toast.makeText(
                this,
                com.hermes.mobile.ui.tr("Mikrofon izni verilmedi", "Microphone permission denied"),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        if (roleAfterMic) {
            roleAfterMic = false
            launchAssistantRoleRequest()
        }
    }

    /** İzin varsa eylemi hemen çalıştırır, yoksa izin isteyip onaylanınca otomatik yürütür. */
    private fun runWithMicPermission(action: () -> Unit) {
        if (hasMicPermission()) {
            action()
        } else {
            pendingMicAction = action
            requestMicQuiet.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * Tur-13: `ROLE_ASSISTANT` sistem diyaloğu.
     *
     * Sonuç ne olursa olsun rol satırı TAZELENİR — kullanıcı diyaloğu
     * reddettiyse satır hâlâ doğruyu ("Şu an: Google") göstermeli.
     *
     * **Android 12+ gerçeği:** asistan rolü sistem tarafından yönetiliyor;
     * `RequestRoleActivity` ekrana gelip ANINDA kapanıyor
     * (`E RequestRoleActivity: Role is not requestable: android.app.role.ASSISTANT`
     * — emülatörde ölçüldü). Rol bizim olmadıysa sessizce dönmek kullanıcıyı
     * kilitler; Ayarlar → Varsayılan uygulamalar açılır ve adımlar gösterilir.
     */
    private val requestAssistantRole = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshAssistantRole()
        if (!AssistantRole.selfHolds(this)) {
            DiagLog.i("asistan", "rol istegi tamamlanmadi - Ayarlar yonlendirmesi")
            openDefaultAppsSettings()
        }
    }

    /** Rol durumu — Compose tarafı bu akışı okur (Ayarlar → Telefon asistanı). */
    private val assistantRole = kotlinx.coroutines.flow.MutableStateFlow(
        AssistantModeLogic.RoleStatus(AssistantModeLogic.RoleState.None)
    )

    /** UYAP Plus (com.udfpro.mobil) → Hermes Mobil gelen görev akışı (yalnız tek kullanımlık nonce ile). */
    private val incomingUyapTask = kotlinx.coroutines.flow.MutableStateFlow<com.hermes.mobile.data.UyapIncomingTask?>(null)

    private fun handleUyapTaskIntent(intent: Intent?) {
        val i = intent ?: return
        if (i.action != com.hermes.mobile.data.UyapBridgeContract.ACTION_UYAP_TASK) return
        val nonce = i.getStringExtra(com.hermes.mobile.data.UyapBridgeContract.EXTRA_HANDOFF_NONCE)
        i.removeExtra(com.hermes.mobile.data.UyapBridgeContract.EXTRA_HANDOFF_NONCE)
        val task = com.hermes.mobile.data.UyapTaskHandoff.consume(nonce)
        if (task != null) {
            incomingUyapTask.value = task
        } else {
            DiagLog.w("UyapBridge", "reddedildi: geçersiz veya tekrarlı UYAP görev nonce'ı")
        }
    }

    private fun refreshAssistantRole() {
        assistantRole.value = AssistantRole.status(this)
    }

    /** "Hermes'i varsayılan asistan yap" — sistem diyaloğu, yoksa Ayarlar. */
    private fun makeDefaultAssistant() {
        // Jarvis paneli sistemden açılınca izin isteyemez (etkinlik yok):
        // mikrofon iznini ŞİMDİ al, yoksa panel "izin yok" der.
        if (!hasMicPermission()) {
            roleAfterMic = true
            requestMicQuiet.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        launchAssistantRoleRequest()
    }

    private fun launchAssistantRoleRequest() {
        val intent = AssistantRole.requestIntent(this)
        if (intent != null) {
            runCatching { requestAssistantRole.launch(intent) }
                .onFailure { openDefaultAppsSettings() }
            return
        }
        // Rol API'si yok/rol sunulmuyor: kullanıcıyı Ayarlar'a götür.
        openDefaultAppsSettings()
    }

    private fun openDefaultAppsSettings() {
        val opened = runCatching { startActivity(AssistantRole.settingsIntent()) }.isSuccess
        if (!opened) runCatching { startActivity(AssistantRole.fallbackSettingsIntent()) }
        android.widget.Toast.makeText(
            this,
            com.hermes.mobile.ui.tr(
                "Ayarlar → Varsayılan uygulamalar → Dijital asistan → Hermes Asistan",
                "Settings → Default apps → Digital assistant → Hermes Asistan",
            ),
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }

    /**
     * Asistan modu: mikrofon izni (sessiz) + mod açılışı.
     *
     * Kayıt BAŞLATILMAZ — kullanıcı bas-konuş yapar. Ekranı hangi sekmenin
     * açacağı çağıranın işi (sekme durumu HermesApp'in içinde).
     */
    private fun enterAssistantMode() {
        if (AssistantModeLogic.askMicOnEnter(hasMicPermission())) {
            requestMicQuiet.launch(Manifest.permission.RECORD_AUDIO)
        }
        chatViewModel.enterAssistantMode()
    }

    private fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        this, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    private fun ensureNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) requestNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun ensureCameraPermission(): Boolean {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) requestCamera.launch(Manifest.permission.CAMERA)
        return granted
    }

    private fun ensureMicPermission(): Boolean {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) requestMic.launch(Manifest.permission.RECORD_AUDIO)
        return granted
    }

    /**
     * Dosya / görsel seçiciden gelen 1..N adet URI'yı belleğe (`readBytes()`) almadan
     * `cacheDir/share_inbox` altına akışlı kopyalar, sihirli bayt ile gerçek uzantısını/türünü
     * çözer (`.udf`, `.pdf`, `.docx`, `.tif`, `.ogg`, görsel vb.) ve kompozitöre iliştirir.
     */
    private fun stageAndAttachPickedUris(uris: List<Uri>, forceImageHint: Boolean) {
        lifecycleScope.launch(Dispatchers.IO) {
            val inbox = com.hermes.mobile.data.ShareStaging.inboxDir(cacheDir)
            val stagedList = mutableListOf<com.hermes.mobile.data.StagedIncomingItem>()
            var lastError: String? = null
            for ((index, uri) in uris.take(ShareProxyActivity.MAX_SHARED_FILES).withIndex()) {
                if (!forceImageHint) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                runCatching {
                    val rawName = displayName(uri, if (forceImageHint) "gorsel_${index + 1}.jpg" else "belge_${index + 1}.bin")
                    val rawMime = contentResolver.getType(uri)
                    val staged = com.hermes.mobile.data.ShareStaging.stage(
                        input = contentResolver.openInputStream(uri),
                        dir = inbox,
                        token = "${java.util.UUID.randomUUID().toString().take(8)}_$index",
                        displayName = com.hermes.mobile.data.IncomingDocumentInspector.toAsciiServerFilename(rawName),
                        maxBytes = ShareProxyActivity.MAX_SINGLE_FILE_BYTES,
                    ) ?: error("$rawName okunamadı veya 100 MB sınırını aşıyor")
                    val inspected = com.hermes.mobile.data.IncomingDocumentInspector.inspect(
                        file = staged,
                        rawDisplayName = rawName,
                        declaredMime = rawMime,
                    )
                    stagedList += com.hermes.mobile.data.StagedIncomingItem(
                        stagedPath = inspected.file.absolutePath,
                        displayName = inspected.displayName,
                        mimeType = inspected.mimeType,
                        sizeBytes = inspected.sizeBytes,
                        isVisionImage = com.hermes.mobile.data.IncomingDocumentInspector.shouldAttachAsVisionImage(inspected),
                        contextHint = inspected.contextHint,
                    )
                }.onFailure { e ->
                    DiagLog.e("Attach", "seçilen dosya hazırlanamadı: $uri", e)
                    lastError = e.message ?: uri.toString()
                }
            }
            withContext(Dispatchers.Main) {
                if (stagedList.isNotEmpty()) {
                    chatViewModel.attachStagedItems(stagedList)
                }
                if (stagedList.isEmpty() && lastError != null) {
                    chatViewModel.reportAttachmentError(lastError!!)
                }
            }
        }
    }

    private fun isCellularOnlyNetwork(): Boolean = isCellularOnlyNetwork(this)

    private var networkCallbackRegistered = false
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            chatViewModel.onNetworkChanged(isCellularOnlyNetwork())
        }

        override fun onCapabilitiesChanged(
            network: android.net.Network,
            networkCapabilities: android.net.NetworkCapabilities,
        ) {
            val hasLocal = networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ||
                networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
            val cellularOnly = networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) && !hasLocal
            chatViewModel.onNetworkChanged(cellularOnly)
        }
    }

    private fun purgeStaleTempAudioCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val cutoff = System.currentTimeMillis() - 2 * 3_600_000L
                cacheDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("kayit-") && f.lastModified() < cutoff) {
                        f.delete()
                    }
                }
            }
        }
    }

    private fun displayName(uri: Uri, fallback: String): String =
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: fallback

    /**
     * Ajanın ürettiği dosyayı UYGULAMA İÇİNDE indirir ve açar (iş #1021 B2).
     *
     * Kimlik `Authorization: *** başlığında taşınır; token URL'ye
     * ve harici tarayıcıya/indiriciye hiç verilmez. Dosya uygulama
     * önbelleğine iner, FileProvider üzerinden okuma izniyle açılır.
     * ⚠️ Yol tam kodlanmalı (`/` dahil) — yarım kodlanmış yol 404 dönüyor.
     */
    private fun openServerFile(profile: com.hermes.mobile.data.ServerProfile?, ref: FileRef) {
        fun say(text: String) = runOnUiThread {
            android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
        }
        // A file named inside a web link (share/download link) opens through that link.
        ref.url?.let { link ->
            val safe = com.hermes.mobile.data.safeExternalUrl(link)
            if (safe == null) { say("Bu bağlantı açılamıyor: ${ref.name}"); return }
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(safe)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { say("Bağlantıyı açacak uygulama bulunamadı: ${ref.name}") }
            return
        }
        val p = profile ?: run { say("Dosyayı açmak için Hermes sunucusuna bağlanın."); return }
        val base = p.activeUrl ?: p.normalizedUrl
        if (base.isBlank() || p.token.isBlank()) { say("Dosyayı açmak için Hermes sunucusuna bağlanın."); return }
        say("${ref.name} indiriliyor…")
        lifecycleScope.launch(Dispatchers.IO) {
            val target = File(File(cacheDir, "server-files"), ref.name)
            val downloaded = runCatching {
                com.hermes.mobile.data.ServerFileDownload.downloadToFile(
                    com.hermes.mobile.data.SharedHttp.client, base, p.token, ref.path, target,
                )
            }
            if (downloaded.isFailure) {
                DiagLog.w("FileLinks", "sunucu dosyası indirilemedi: ${ref.name}: ${downloaded.exceptionOrNull()?.message}")
                say("Dosya sunucudan alınamadı: ${ref.name}")
                return@launch
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", target)
            val mime = com.hermes.mobile.data.ServerFileDownload.mimeFor(ref.name)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { startActivity(view) }.onFailure {
                // No viewer for this type (e.g. .udf): let the user pick an app or share/save it.
                val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching {
                    startActivity(Intent.createChooser(send, "${ref.name} · birlikte aç / paylaş").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { say("Bu dosya türünü açan uygulama yok: ${ref.name}") }
            }
        }
    }

    /**
     * Dış paylaşım girişi YALNIZ ShareProxyActivity + nonce el sıkışmasıdır
     * (denetmen YENİ-3 / öneri #3 kapanışı).
     *
     * Eski `when (i.action) ACTION_SEND` dalı TAMAMEN kaldırıldı: MainActivity
     * exported=true olduğundan explicit component intent (`am start -n
     * .../MainActivity -a SEND`) o dalı nonce'suz çalıştırabiliyordu — taslağa
     * metin enjeksiyonu + hedef seçimi olmadan EXTRA_STREAM'dan anında
     * readBytes yükleme (onaysız yükleme + OOM yüzeyi). Artık nonce'suz hiçbir
     * niyet işlem görmez; her dosya/metin paylaşımı vekil → staging → hedef
     * seçimi akışından geçer.
     */
    private fun handleShareIntent(intent: Intent?) {
        val i = intent ?: return
        // Kabul koşulu sözleşme gereği: is-share + vekilin rastgele nonce
        // token'ı (ShareHandoff.accepted). Vekil her seferinde token basar;
        // dış uygulama bilemez → enjeksiyon kapalı.
        if (ShareHandoff.accepted(
                isShare = i.getBooleanExtra(ShareHandoff.EXTRA_IS_SHARE, false),
                token = i.getStringExtra(ShareHandoff.EXTRA_SHARE_TOKEN),
            )
        ) {
            handleShareHandoff(i)
        } else if (i.action == Intent.ACTION_SEND ||
            i.action == "android.intent.action.SEND_MULTIPLE"
        ) {
            // Görünür gözlem (MS-2 sertleştirme): dışarıdan vektörü ATLAYARAK
            // explicit MainActivity intent'i atan her giriş REDDEDİLİR — logda
            // izi kalsın (sessiz düşürmek denetimi zorlaştırırdı).
            DiagLog.w("ShareHandoff", "reddedildi: nonce'suz ${i.action} doğrudan MainActivity — paylaşım yalnız ShareProxyActivity üzerinden")
        }
        // SEND_MULTIPLE bilinçli olarak YOK (denetmen önerisi #4):
        // MainActivity'nin MULTIPLE filtresi kaldırıldı, vektörde de
        // açılmadı — çoklu galeri paylaşımı menüde görünmez. Çoklu
        // destek istenirse vekile SEND_MULTIPLE + her URI için staging
        // eklenir; tek akış bilinçli tercih.
    }

    /**
     * ShareProxyActivity'den gelen paylaşım niyetini hedef seçim ekranıyla
     * karşılar. Kullanıcı oturum seçim sayfasında "Yeni konu" ya da son 10
     * oturumdan birini seçtikten sonra metin/dosya oraya düşer.
     *
     * [ShareHandoff.EXTRA_STAGED_FILE] vekilin cache'e aldığı kopyanın yoludur;
     * hedef seçilince [ChatViewModel.attachShareFile] ile GERÇEKTEN yüklenir
     * (HIGH-1 teli — yalnız etiket taşınmıyor).
     */
    private fun handleShareHandoff(intent: Intent) {
        val sharedText = intent.getStringExtra(ShareHandoff.EXTRA_SHARED_TEXT)
        val sharedFile = intent.getStringExtra(ShareHandoff.EXTRA_SHARED_FILE)
        val stagedPath = intent.getStringExtra(ShareHandoff.EXTRA_STAGED_FILE)
        val batchId = intent.getStringExtra(ShareHandoff.EXTRA_SHARE_BATCH_ID)
        intent.removeExtra(ShareHandoff.EXTRA_IS_SHARE)
        intent.removeExtra(ShareHandoff.EXTRA_SHARE_TOKEN)
        intent.removeExtra(ShareHandoff.EXTRA_SHARE_BATCH_ID)
        val batchItems = com.hermes.mobile.data.ShareBatchHandoff.consume(batchId)
        DiagLog.i(
            "ShareHandoff",
            "paylaşım: metin=${sharedText?.length ?: 0} dosya=${sharedFile != null} adet=${batchItems?.size ?: if (stagedPath != null) 1 else 0}",
        )
        chatViewModel.ingestIncomingShare(
            sharedText = sharedText,
            sharedFileNote = sharedFile,
            singleStagedPath = stagedPath,
            batchItems = batchItems,
        )
    }

    /**
     * Başlatma kısayolları ve asistan hareketi.
     *
     * `ACTION_ASSIST` / `ACTION_VOICE_COMMAND`: Hermes, Ayarlar → Varsayılan
     * uygulamalar → Dijital asistan listesine girer; ana ekrandan basılı
     * tutunca doğrudan canlı ses açılır. Kısayollar (`hermes_action` ekstrası)
     * uygulama simgesine uzun basınca çıkar.
     */
    private fun handleActionIntent(intent: Intent?) {
        val i = intent ?: return
        // V3 Jarvis: panelden "Sohbette aç" — asistan oturumuna bağlan.
        i.getStringExtra(EXTRA_OPEN_SESSION)?.takeIf { it.isNotBlank() }?.let { sid ->
            i.removeExtra(EXTRA_OPEN_SESSION)
            val pid = i.getStringExtra(EXTRA_OPEN_PROFILE)?.takeIf { it.isNotBlank() }
            if (pid != null) {
                if (viewModel.state.value.profiles.none { it.id == pid }) return
                if (viewModel.state.value.active?.id != pid) viewModel.selectProfile(pid)
            }
            chatViewModel.openSessionWhenReady(sid, "Hermes", pid)
            chatViewModel.pendingAction.value = "chat"
            return
        }
        val action = when {
            // Tur-13: asistan hareketi artık CANLI SES (Gemini Live) değil,
            // asistan modu. Gerekçe: kullanıcı telefonun asistan uygulamasının
            // yerine Hermes'i koymak istiyor ve o akış Google'a gitmemeli —
            // sesli yol whisper + kahya (voice_api). Canlı ses özelliği
            // duruyor, yalnız hareketin hedefi değişti.
            i.action == Intent.ACTION_ASSIST || i.action == "android.intent.action.VOICE_COMMAND" ->
                "assistant"
            else -> i.getStringExtra("hermes_action")
        } ?: return
        i.removeExtra("hermes_action")
        chatViewModel.pendingAction.value = action
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (openCarEntry(intent,false)) return
        handleUyapTaskIntent(intent)
        handleShareIntent(intent)
        handleActionIntent(intent)
    }

    /**
     * Android Auto oturumunda ekran kilitliyken süreç Doze'a düşmesin: bir kez pil
     * optimizasyonu muafiyeti istenir. Kullanıcı reddederse bir daha sorulmaz (tekrar
     * soran diyalog sürüş başlangıcını kesintiye uğratıyordu).
     */
    @android.annotation.SuppressLint("BatteryLife")
    private fun requestBatteryExemptionOnce() {
        val power = getSystemService(android.os.PowerManager::class.java) ?: return
        if (power.isIgnoringBatteryOptimizations(packageName)) return
        val prefs = getSharedPreferences("hermes_battery", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false)) return
        prefs.edit().putBoolean("asked", true).apply()
        runCatching {
            startActivity(
                Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(android.net.Uri.parse("package:$packageName"))
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (openCarEntry(intent,true)) return
        com.hermes.mobile.car.MolaCarMode.enableBoth(this)
        requestBatteryExemptionOnce()
        enableEdgeToEdge()
        com.hermes.mobile.data.AddressHealth.onNetworkInterfaceChanged(isCellularOnlyNetwork())
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java)?.let { cm ->
                cm.registerDefaultNetworkCallback(networkCallback)
                networkCallbackRegistered = true
            }
        }
        purgeStaleTempAudioCache()
        handleUyapTaskIntent(intent)
        handleShareIntent(intent)
        handleActionIntent(intent)
        chatViewModel.shizuku.attach()
        // Canlı ses aynı köprüyü kullansın; iki ayrı dinleyici kaydı gereksiz.
        voiceViewModel.shizuku = chatViewModel.shizuku
        setContent {
            val settings by viewModel.settingsStore.settings.collectAsStateWithLifecycle()
            val customThemes by viewModel.settingsStore.customThemes.collectAsStateWithLifecycle()

            // Dil: ayarda sabitlenmediyse cihaz diline uy.
            val lang = when (settings.uiLang) {
                "en" -> Lang.EN
                "tr" -> Lang.TR
                else -> if (resources.configuration.locales[0].language == "tr") Lang.TR else Lang.EN
            }
            // Compose dışı katman (PhoneTools sonuç metinleri) burayı okuyor.
            serviceLang = lang
            // Ayni sekilde Compose disi bir global: goruntu katmanindaki
            // maskeleme PanelScreen/HomeScreen icinden dogrudan okunuyor.
            com.hermes.mobile.data.DemoMask.enabled = settings.demoMask
            // Ajan kanalı ayara bağlı: açıksa servis ayakta, kapalıysa
            // bağlantı kapanıyor. Kullanıcı anahtarı kapattığında kanalın
            // gerçekten kapanması gerekiyor, yalnız araç listesinin boşalması
            // yetmez.
            LaunchedEffect(settings.agentMayUsePhone) {
                if (settings.agentMayUsePhone) {
                    com.hermes.mobile.data.PhoneBridgeService.start(this@MainActivity)
                } else {
                    com.hermes.mobile.data.PhoneBridgeService.stop(this@MainActivity)
                }
            }
            // "Tam kontrol" kalıcı bildirimi ayara bağlı: açıkken durur,
            // kapanınca kalkar. Ayarlar dışında her karede yeniden
            // göndermemek için yalnız anahtarlar değiştiğinde çalışıyor —
            // bu kanal gizli çalışmamalı.
            LaunchedEffect(settings.fullControl, settings.agentMayUsePhone) {
                com.hermes.mobile.data.HermesAccessibilityService.refreshNotice(this@MainActivity)
            }
            // V3 "Hey Jarvis": ayar açıksa dinleyici uygulama ÖNDEYKEN başlatılır
            // (Android 14+ mikrofon servisini arka plandan başlatmaya izin vermiyor).
            LaunchedEffect(settings.wakeWordEnabled, settings.wakeWordSensitivity) {
                if (settings.wakeWordEnabled && hasMicPermission()) {
                    com.hermes.mobile.assistant.WakeWordService.stop(this@MainActivity)
                    com.hermes.mobile.assistant.WakeWordService.start(this@MainActivity)
                } else {
                    com.hermes.mobile.assistant.WakeWordService.stop(this@MainActivity)
                }
            }

            HermesTheme(
                palette = themeById(settings.themeId, customThemes),
                fontScale = settings.fontScale,
            ) {
              androidx.compose.runtime.CompositionLocalProvider(LocalLang provides lang) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val detail by viewModel.detail.collectAsStateWithLifecycle()
                val chat by chatViewModel.state.collectAsStateWithLifecycle()

                val gateway by chatViewModel.gateway.collectAsStateWithLifecycle()
                val live by liveViewModel.state.collectAsStateWithLifecycle()

                // Aktif profil değiştiğinde sohbet soketi yeniden kurulur.
                LaunchedEffect(state.active?.id, state.active?.token) {
                    // Kayıtlı oturum bu profile aitse bağlantı kurulunca geri dön.
                    val saved = settings.lastSession.split("|", limit = 2)
                    // A share that came with this launch opened a new topic; do not jump back over it.
                    chatViewModel.restoreSessionId =
                        if (chatViewModel.openChatRequest.value == 0 &&
                            saved.size == 2 && saved[0] == state.active?.id && saved[1].isNotBlank())
                            saved[1] else null
                    chatViewModel.bind(state.active)
                    voiceViewModel.bind(state.active)
                    panelViewModel.bind(state.active)
                }

                // Canlı-oturum ekranı sohbetle aynı soketi paylaşır.
                // Ayarlar değişince canlı ses bir sonraki oturumda yeni
                // kişiliği/sesi kullanır.
                LaunchedEffect(settings, state.active?.id) {
                    voiceViewModel.settings = settings
                    // V5-4 CZIP AUTO tercihi — ayarlardan gelir, varsayılan AÇIK.
                    chatViewModel.czipAutoEnabled = settings.czipAuto
                    chatViewModel.preferredModel = settings.modelsByServer[state.active?.id]
                        ?: settings.lastModel.takeIf { settings.modelsByServer.isEmpty() }.orEmpty()
                    // Bot (profil) ataması kalıcı — son kullanılan çip
                    // açılışta geri yüklenir.
                    chatViewModel.selectedProfileValue = settings.selectedProfile
                        .ifBlank { null }
                    panelViewModel.sparkUrl = settings.sparkUrl
                    // Sesli mesaj tercihleri: otomatik gönder (varsayılan kapalı),
                    // motor (tur-21: varsayılan YEREL kadın ses), uç adresi ve son
                    // çalışan adres.
                    chatViewModel.voicePrefs = settings.toVoicePrefs()
                    // Tur-21: sesli asistan beyni (gemini|yerel) + yerel LLM
                    // adres/model — adres değişirse istemci yeniden kurulur.
                    chatViewModel.liveProvider =
                        com.hermes.mobile.data.LiveModelLogic.Provider.fromId(settings.liveProvider)
                    val localUrl = settings.localLlmUrl.trim()
                    chatViewModel.settings_localModelName = settings.localLlmModel.trim() // blank = what the node serves
                    chatViewModel.localModelClient =
                        chatViewModel.localModelClient
                            ?.takeIf { it.baseUrl == localUrl }
                            ?: com.hermes.mobile.data.LocalModelClient(localUrl)
                    // Tur-13: asistan akışında yanıt kendiliğinden okunsun mu
                    // (varsayılan AÇIK, ama yalnız asistan modunda etkili).
                    chatViewModel.assistantAutoRead = settings.assistantAutoRead
                    // V3: Google Artemis ("/telefon <görev>").
                    chatViewModel.artemisUrl = settings.artemisUrl.trim()
                    chatViewModel.artemisToken = settings.artemisToken.trim()
                    chatViewModel.artemisProfile = settings.artemisProfile
                    chatViewModel.artemisDevice = settings.artemisDevice
                }

                // Model denenip başarısız olursa kalıcı olarak "bozuk" işaretlenir;
                // seçici bir daha göstermez.
                LaunchedEffect(Unit) {
                    chatViewModel.onSessionChanged = { sid ->
                        viewModel.settingsStore.update { st ->
                            val pid = viewModel.state.value.active?.id
                            st.copy(
                                lastSession = if (sid.isBlank() || pid == null) "" else "$pid|$sid"
                            )
                        }
                    }
                    chatViewModel.onAutoTitleSession = { sid, autoTitle ->
                        if (sid.isNotBlank() && autoTitle.isNotBlank()) {
                            viewModel.renameSession(sid, autoTitle)
                        }
                    }
                    chatViewModel.onModelBroken = { key ->
                        viewModel.settingsStore.update {
                            it.copy(brokenModels = it.brokenModels + key)
                        }
                    }
                    chatViewModel.onModelChosen = { prov, model ->
                        viewModel.settingsStore.update { st ->
                            val id = viewModel.state.value.active?.id
                            st.copy(lastModel = "$prov|$model", modelsByServer =
                                if (id == null) st.modelsByServer else st.modelsByServer + (id to "$prov|$model"))
                        }
                    }
                    // Bot (profil) ataması kalıcı — çipten seçilen profil
                    // ayarlara yazılır; sonraki açılışta geri yüklenir.
                    chatViewModel.onProfileChipSelected = { name ->
                        viewModel.settingsStore.update {
                            it.copy(selectedProfile = name.orEmpty())
                        }
                    }
                    // Çalışan ses ucu adresi hatırlanır (tur-11): sonraki açılışta
                    // ilk aday o olur, ölü adres her seferinde denenmez.
                    chatViewModel.onVoiceBase = { base ->
                        viewModel.settingsStore.update { it.copy(voiceLastOk = base) }
                    }
                }

                LaunchedEffect(gateway) {
                    liveViewModel.bind(gateway, state.active?.id)
                    viewModel.bindGateway(gateway)
                    // Bot (profil) ataması: profilleri sohbet açılır açılmaz
                    // çek — yalnız ProfilSheet açıldığında çekilmesin.
                    viewModel.loadProfiles()
                }

                // Tur-13: asistan rolü — Activity akışından Compose değerine.
                // `onResume` ve sistem rol diyaloğu dönüşünde tazelenir.
                val assistantRoleState by assistantRole.collectAsStateWithLifecycle()
                val uyapTaskState by incomingUyapTask.collectAsStateWithLifecycle()

                AppLockGate(
                    enabled = settings.biometricLock,
                    onDisable = { viewModel.settingsStore.update { it.copy(biometricLock = false) } },
                ) {
                HermesApp(
                    onFinish = { finish() },
                    state = state,
                    detail = detail,
                    chat = chat,
                    live = live,
                    viewModel = viewModel,
                    chatViewModel = chatViewModel,
                    liveViewModel = liveViewModel,
                    voiceViewModel = voiceViewModel,
                    panelViewModel = panelViewModel,
                    onPickImage = { pickImage.launch("image/*") },
                    onPickFile = { pickFile.launch(arrayOf("*/*")) },
                    onNeedMic = ::ensureMicPermission,
                    onRunWithMic = ::runWithMicPermission,
                    onNeedCamera = ::ensureCameraPermission,
                    onNeedNotification = ::ensureNotificationPermission,
                    onOpenFile = { ref -> openServerFile(state.active, ref) },
                    settings = settings,
                    customThemes = customThemes,
                    // Tur-13: asistan rolü — rol akışı Activity'de, burada değer.
                    assistantRoleState = assistantRoleState,
                    incomingUyapTask = uyapTaskState,
                    onConsumeUyapTask = { incomingUyapTask.value = null },
                    onEnterAssistantMode = ::enterAssistantMode,
                    onMakeDefaultAssistant = ::makeDefaultAssistant,
                )
                }
              }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (carLaunchRedirect) return
        com.hermes.mobile.data.Notifier.appVisible = true
        // Shizuku her yeniden başlatmada elle açılıyor; öne gelince durumu
        // tazelemek gerekiyor, yoksa "çalışmıyor" yazılı kalıyor.
        chatViewModel.shizuku.refresh()
    }

    override fun onStop() {
        super.onStop()
        if (carLaunchRedirect) return
        com.hermes.mobile.data.Notifier.appVisible = false
    }

    override fun onDestroy() {
        if (networkCallbackRegistered) {
            runCatching {
                getSystemService(android.net.ConnectivityManager::class.java)
                    ?.unregisterNetworkCallback(networkCallback)
            }
            networkCallbackRegistered = false
        }
        if (!carLaunchRedirect) chatViewModel.shizuku.detach()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (carLaunchRedirect) return
        viewModel.refreshAll()
        // Gateway yeniden başladıysa ve soket vazgeçtiyse öne gelince tekrar bağlan.
        chatViewModel.reconnectIfFailed()
        // Arka plandayken kaçırılmış yanıt varsa tamamla.
        chatViewModel.syncPending()
        // Tur-13: rol satırı — kullanıcı rolü sistem Ayarlar'ından da
        // değiştirebilir; her dönüşte tazelenir (bayat "Şu an: Google" kalmasın).
        refreshAssistantRole()
    }
}

/**
 * Alt çubuk — dört sekme.
 *
 * Önce yedi taneydi (Sohbet · Canlı · Geçmiş · Durum · Pano · Terminal ·
 * Ayarlar) ve "derli toplu değil" geri bildirimini aldı. Birleştirmeler:
 * Canlı + Geçmiş → **Oturumlar** (ikisi de oturum listesi), Durum ve Terminal
 * → **Pano** içinde bölüm (ikisi de sunucu yönetimi). Böylece etiketler tek
 * satıra sığıyor ve dokunma alanları büyüyor.
 */
private enum class Tab(val icon: ImageVector) {
    Chat(Icons.AutoMirrored.Filled.Message),
    Feed(Icons.Default.DynamicFeed),
    Bots(Icons.Default.SmartToy),
    Control(Icons.Default.Tune),
    // İç yönlendirme ve derin bağlantı uyumluluğu için korunan ikincil hedefler:
    Web(Icons.Default.Language),
    Notifications(Icons.Default.NotificationsNone),
    Following(Icons.Default.StarOutline),
    Panel(Icons.Default.GridView),
    Settings(Icons.Default.Tune),
    Modules(Icons.Default.Extension),
    Tasks(Icons.Default.TaskAlt),
    Phone(Icons.Default.PhoneAndroid),
}

private val CONTROL_SUB_TABS = setOf(
    Tab.Control, Tab.Settings, Tab.Tasks, Tab.Phone, Tab.Panel, Tab.Notifications, Tab.Following, Tab.Modules,
)

/** Etiketler dile göre çözülüyor, o yüzden enum sabiti olamaz. */
@Composable
private fun Tab.label(): String = when (this) {
    Tab.Chat -> S.t2("Sohbet", "Chat")
    Tab.Feed -> S.t2("Akış", "Feed")
    Tab.Bots -> S.t2("Asistanlar", "Assistants")
    Tab.Control -> S.t2("Kontrol", "Control")
    Tab.Web -> "Web"
    Tab.Tasks -> S.t2("Görevler", "Tasks")
    Tab.Phone -> S.t2("Telefon", "Phone")
    Tab.Notifications -> S.t2("Bildirimler", "Notifications")
    Tab.Following -> S.t2("Takip", "Following")
    Tab.Panel -> S.tabPanel
    Tab.Modules -> S.t2("Modüller", "Modules")
    Tab.Settings -> S.tabSettings
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun HermesApp(
    onFinish: () -> Unit,
    state: AppState,
    detail: SessionDetailState?,
    chat: ChatState,
    live: LiveState,
    viewModel: AppViewModel,
    chatViewModel: ChatViewModel,
    liveViewModel: LiveSessionsViewModel,
    voiceViewModel: LiveVoiceViewModel,
    panelViewModel: PanelViewModel,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onNeedMic: () -> Boolean,
    onRunWithMic: (() -> Unit) -> Unit = { it() },
    onNeedCamera: () -> Boolean,
    onNeedNotification: () -> Unit,
    onOpenFile: (FileRef) -> Unit,
    settings: com.hermes.mobile.data.AppSettings,
    customThemes: List<com.hermes.mobile.ui.theme.HermesPalette>,
    /**
     * Tur-13: asistan rolü durumu (Activity `onResume`da tazeler).
     *
     * setContent lambda'sından değer olarak geçiyor: `assistantRole` akışı
     * Activity'de yaşıyor, HermesApp'in kapsamı ayrı.
     */
    assistantRoleState: com.hermes.mobile.data.AssistantModeLogic.RoleStatus =
        com.hermes.mobile.data.AssistantModeLogic.RoleStatus(
            com.hermes.mobile.data.AssistantModeLogic.RoleState.None
        ),
    incomingUyapTask: com.hermes.mobile.data.UyapIncomingTask? = null,
    onConsumeUyapTask: () -> Unit = {},
    /**
     * Tur-13: asistan modunu aç (mikrofon izni sessizce istenir, kayıt
     * başlamaz). Sekmeyi çağıran ayarlar — `tab` bu composable'ın içinde.
     */
    onEnterAssistantMode: () -> Unit = {},
    /** Tur-13: "Hermes'i varsayılan asistan yap" — sistem rol diyaloğu. */
    onMakeDefaultAssistant: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Chat) }
    var lastControlTab by rememberSaveable { mutableStateOf(Tab.Settings) }
    val chatSavedState = rememberSaveableStateHolder()
    // Sohbet açılış ekranıdır; oturumlar ☰ çekmecesinde yer alır.
    var showHome by rememberSaveable { mutableStateOf(true) }
    var phoneMacrosOpen by rememberSaveable { mutableStateOf(false) }
    var uyapFilesPickerOpen by rememberSaveable { mutableStateOf(false) }

    // v9 Paket 1F: 2+1 Proje Ağacı + Hermes Mac Çift Yönlü Senkron
    val projectCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val projectRepo = remember(projectCtx) { ProjectRepository(projectCtx) }
    val projectScope = rememberCoroutineScope()
    val projects by projectRepo.observeProjects().collectAsStateWithLifecycle(initialValue = emptyList())
    val roomSessionProjectMap by projectRepo.observeSessionMap().collectAsStateWithLifecycle(initialValue = emptyMap())
    val sessionProjectMap = remember(state.sessions, roomSessionProjectMap) {
        buildMap {
            state.sessions.forEach { s ->
                s.projectId?.trim()?.takeIf { it.isNotBlank() }?.let { put(s.id, it) }
            }
            putAll(roomSessionProjectMap)
        }
    }
    var selectedDomain by rememberSaveable { mutableStateOf(PROJECT_DOMAIN_ALL) }
    var selectedProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeNewChatTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(showHome) {
        if (showHome) activeNewChatTargetId = null
    }
    LaunchedEffect(incomingUyapTask) {
        val task = incomingUyapTask ?: return@LaunchedEffect
        onConsumeUyapTask()
        val domain = task.projectDomain.ifBlank { "Adliye" }
        val smartTitle = com.hermes.mobile.ui.SmartSessionTitle.buildUyapCaseTitle(
            mahkeme = task.mahkeme,
            esasNo = task.esasNo,
            taskType = task.taskType,
            drivePath = task.drivePath.ifBlank { task.caseFolder },
            prompt = task.prompt,
            fallbackTitle = task.title,
        )
        val uyapProject = runCatching {
            projectRepo.ensureProjectByNameSynced(
                port = chatViewModel.projectsPort,
                name = ProjectRepository.UYAP_PLUS_PROJECT_NAME,
                domain = domain,
                description = ProjectRepository.UYAP_PLUS_PROJECT_DESCRIPTION,
            )
        }.getOrNull()
        val targetId = uyapProject?.id ?: ProjectRepository.domainTargetId(domain)
        selectedDomain = uyapProject?.domain ?: domain
        selectedProjectId = uyapProject?.id
        activeNewChatTargetId = targetId
        tab = Tab.Chat
        showHome = false
        chatViewModel.startUyapIncomingTask(
            task = task,
            titleOverride = smartTitle,
            onSessionCreated = { newSid ->
                projectScope.launch {
                    val ensuredProj = uyapProject ?: runCatching {
                        projectRepo.ensureProjectByNameSynced(
                            port = chatViewModel.projectsPort,
                            name = ProjectRepository.UYAP_PLUS_PROJECT_NAME,
                            domain = domain,
                            description = ProjectRepository.UYAP_PLUS_PROJECT_DESCRIPTION,
                        )
                    }.getOrNull()
                    val finalPid = ensuredProj?.id ?: targetId
                    projectRepo.assignSession(newSid, finalPid)
                    if (ProjectRepository.isMacProjectId(finalPid)) {
                        chatViewModel.syncProjectMembershipToGateway(newSid, finalPid)
                    }
                    viewModel.renameSession(newSid, smartTitle)
                    if (activeNewChatTargetId == targetId) activeNewChatTargetId = null
                }
            },
        )
    }
    var projectsSyncing by remember { mutableStateOf(false) }
    // Triple(domain, parentProject, existingToEdit)
    var projectEditorState by remember { mutableStateOf<Triple<String, ProjectEntity?, ProjectEntity?>?>(null) }
    var deleteProjectConfirm by remember { mutableStateOf<ProjectEntity?>(null) }
    var assignSessionDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun syncProjectsFromMac(showToast: Boolean = false) {
        if (projectsSyncing) return
        projectScope.launch {
            projectsSyncing = true
            val res = projectRepo.syncWithRemote(chatViewModel.projectsPort)
            projectsSyncing = false
            if (showToast) {
                val msg = if (res.error != null) {
                    "Mac eşitleme hatası: ${res.error}"
                } else {
                    "Mac ile eşitlendi (${res.syncedFromMac} proje)"
                }
                android.widget.Toast.makeText(projectCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Gateway bağlanır bağlanmaz Mac projelerini otomatik çek + çevrimdışı eklenenleri it
    LaunchedEffect(chat.connection, state.active?.id) {
        if (chat.connection is com.hermes.mobile.data.ConnectionState.Open) {
            syncProjectsFromMac(showToast = false)
        }
    }
    // Tur-11: sesli mesaj durumu (kayıt sayacı + seslendirme fazı) ve sesle
    // yazılan metin. HermesApp gövdesinde toplanıyor: ChatScreen çağrısı bu
    // kapsamda (setContent lambda'sındaki val'lar burada görünmez).
    val voiceMsgState by chatViewModel.voiceMsg.state.collectAsStateWithLifecycle()

    // ── JARVIS-2 (tur24) ──────────────────────────────────────────────
    val jarvisMode by chatViewModel.jarvisMode.collectAsStateWithLifecycle()
    val jarvisLoopPhase by chatViewModel.jarvisLoop.state.collectAsStateWithLifecycle()
    val jarvisCaptions by chatViewModel.captions.collectAsStateWithLifecycle()
    // Döngü kendi çalarından okur — seviye hattı voiceMsg.speakLevel'e bağlı
    // değil; şimdilik 0 (reaktor Speaking'te nefes animasyonuyla çalışır).
    val jarvisSpeakLevel = 0f
    // Tur-23: çalan sesin gerçek seviyesi — asistan şeridi görseli için.
    val voiceSpeakLevel by chatViewModel.voiceMsg.speakLevel.collectAsStateWithLifecycle()
    val voicePrefillState by chatViewModel.voicePrefill.collectAsStateWithLifecycle()
    // Tur-12: "Isıt" durumu — bölümden çıkılsa da ısıtma sürer, dönünce "Hazır ✓".
    val voiceWarmState by chatViewModel.voiceWarmState.collectAsStateWithLifecycle()
    // Tur-21: yerel TTS indirme durumu + yerel LLM sağlık noktası.
    val localTtsState by chatViewModel.localTts.collectAsStateWithLifecycle()
    val localHealthState by chatViewModel.liveLocalHealth.collectAsStateWithLifecycle()
    val panel by panelViewModel.state.collectAsStateWithLifecycle()

    // FR-001: canlı oturum başlık zinciri TEK kaynaktan — liveSessionTitle
    // (rename > gateway başlığı > REST kaynağı > kaynak+zaman). Ham süreç içi
    // id hiçbir ekranda başlık/etiket olmaz (ray, sohbete bağlanma, döküm).
    val restById = remember(state.sessions) { state.sessions.associateBy { it.id } }
    // Tur-16: canlı oturum → REST eşlemesi (aynı dbId'ye iki süreç içi kayıt
    // düşerse son yazan kalır; canlı durum için kabul edilebilir).
    val drawerLiveByDbId = remember(live.sessions) {
        live.sessions.associateBy { it.dbId }
    }
    // Tur-16: çekmece durumları — drawerRowList bu state'leri okuduğu için
    // ÖNCE tanımlanır (ileri referans derleme hatası verirdi).
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var drawerQuery by rememberSaveable { mutableStateOf("") }
    var drawerTab by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val drawerScope = rememberCoroutineScope()
    // Tur-16: çekmece satırları — karar mantığı SessionDrawerLogic'te (testli).
    // Tur22 madde-4: 3. sekme (tab==2) = arşiv görünümü — showArchived sekmeden
    // gelir (drawerArchived state'i KULLANILMIYORDU, ölüydü: grep 0 set yeri).
    val userBranchRecords by com.hermes.mobile.data.SessionBranchStore.recordsFlow.collectAsStateWithLifecycle()
    val drawerAllRows = remember(
        state.sessions, live.sessions, state.flags, state.cronNames, drawerTab, chat.sessionId, userBranchRecords,
    ) {
        drawerRows(
            sessions = state.sessions,
            live = live.sessions,
            liveByDbId = drawerLiveByDbId,
            flags = state.flags,
            cronNames = state.cronNames,
            showArchived = drawerTab == 2,
            currentSessionId = chat.sessionId,
        )
    }
    // J2 (patron): cron/sistem bakım çıktıları "Tümü" listesini kirletmesin —
    // bitmiş bildirim kaynaklı oturumlar yalnız Bildirimler sekmesinde görünür.
    val drawerRowList = remember(drawerAllRows, drawerTab, restById) {
        visibleDrawerRows(drawerAllRows, drawerTab) { row ->
            restById[row.dbId]?.source ?: restById[row.liveId]?.source
        }
    }
    val drawerItemList = remember(drawerRowList, drawerQuery) {
        drawerListItems(drawerRowList, query = drawerQuery, liveOnly = false, grouping = true)
    }
    val followingRowList = remember(state.sessions, live.sessions, state.flags, state.cronNames) {
        drawerRows(state.sessions, live.sessions, drawerLiveByDbId, state.flags, state.cronNames,
            showArchived = true, currentSessionId = chat.sessionId)
    }
    val liveTitleOf = remember(state.flags, state.cronNames, restById) {
        { l: LiveSession ->
            liveSessionTitle(
                l, restById[l.dbId], state.flags, state.cronNames,
                // Tur-4: başlık yedeği de yerelleşir ("Sohbet · …" / "Chat · …").
                en = com.hermes.mobile.ui.serviceLang == com.hermes.mobile.ui.Lang.EN,
            )
        }
    }
    val liveTelemetryMap by chatViewModel.liveTelemetryBySession.collectAsStateWithLifecycle()
    LaunchedEffect(restById, chat.storedSessionId, chat.sessionId) {
        val openRest = chat.storedSessionId?.let { restById[it] }
            ?: chat.sessionId?.let { restById[it] }
        chatViewModel.syncOpenSessionRestTelemetry(openRest)
    }
    val resolveSessionTelemetry: (String, String) -> com.hermes.mobile.data.SessionTelemetrySnapshot? =
        remember(restById, liveTelemetryMap, chat.sessionId, chat.storedSessionId, chat.telemetry) {
            { dbId: String, liveId: String ->
                val restSnap = com.hermes.mobile.data.SessionTelemetryParser.fromRestSession(
                    restById[dbId] ?: restById[liveId],
                )
                val wsSnap = liveTelemetryMap[dbId] ?: liveTelemetryMap[liveId]
                val isOpen = chat.sessionId != null && (
                    chat.sessionId == liveId || chat.sessionId == dbId ||
                        (chat.storedSessionId != null && chat.storedSessionId == dbId)
                    )
                val openSnap = if (isOpen) chat.telemetry else null
                when {
                    openSnap != null -> openSnap.mergeRestFloor(wsSnap).mergeRestFloor(restSnap)
                    wsSnap != null -> wsSnap.mergeRestFloor(restSnap)
                    else -> restSnap
                }?.takeIf { it.hasAnyTelemetry }
            }
        }

    // Tur-2 K3(a): CrashGuard bağlamı — cökme satırında hangi oturumda hangi
    // ekranda olunduğu yazsın ('coktu' yerine 'Sohbet ekranında, sid=…').
    val screenLabel = when {
        detail != null -> "Oturum detayı"
        else -> when (tab) {
            Tab.Chat -> "Sohbet"
            Tab.Feed -> "Akış"
            Tab.Bots -> "Asistanlar"
            Tab.Control -> "Kontrol"
            Tab.Web -> "Web sohbet"
            Tab.Notifications -> "Bildirimler"
            Tab.Following -> "Takip"
            Tab.Panel -> "Pano"
            Tab.Tasks -> "Görevler"
            Tab.Phone -> "Telefon"
            Tab.Modules -> "Modüller"
            Tab.Settings -> "Ayarlar"
        }
    }
    LaunchedEffect(screenLabel, chat.sessionId) {
        CrashGuard.sessionProvider = { chat.sessionId }
        CrashGuard.screenProvider = { screenLabel }
    }

    // FR-006: son açık oturumu geri getir — liste ya da canlı bir kez
    // görüldüğünde ve yalnız bir kez (kullanıcı yeni sohbete geçince
    // `onSessionChanged` settings kaydını zaten temizliyor).
    var lastSessionRestored by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings.lastSession, state.sessions, live.sessions) {
        if (lastSessionRestored) return@LaunchedEffect
        // A share that arrived with this launch already opened a new topic; restoring the last
        // conversation now would replace it (the share would land in the old chat).
        if (chatViewModel.openChatRequest.value > 0) { lastSessionRestored = true; return@LaunchedEffect }
        if (state.sessions.isEmpty() && live.sessions.isEmpty()) return@LaunchedEffect
        val pid = viewModel.state.value.active?.id ?: return@LaunchedEffect
        val saved = settings.lastSession.split("|", limit = 2)
        if (saved.size != 2 || saved[0] != pid || saved[1].isBlank()) return@LaunchedEffect
        val row = lastSessionToRestore(saved[1], drawerRowList, chat.sessionId)
        if (row != null) {
            lastSessionRestored = true
            chatViewModel.continueSession(
                liveId = row.liveId.ifBlank { row.dbId },
                dbId = row.dbId.ifBlank { row.liveId },
                title = row.title,
                initialModel = (restById[row.dbId] ?: restById[row.liveId])?.model,
                initialTelemetry = resolveSessionTelemetry(row.dbId, row.liveId),
            )
            return@LaunchedEffect
        }
        // B4 (CEO kararı): kayıtlı oturum geri yüklenemiyorsa sessiz kalmak
        // YOK — en güncel oturum TEK SATIR bildirimle açılır ("«X» süresi
        // doldu, son oturum açıldı").
        val fallback = com.hermes.mobile.ui.restoreFallback(
            saved[1], drawerRowList, chat.sessionId,
        ) ?: return@LaunchedEffect
        lastSessionRestored = true
        chatViewModel.continueSession(
            liveId = fallback.row.liveId.ifBlank { fallback.row.dbId },
            dbId = fallback.row.dbId.ifBlank { fallback.row.liveId },
            title = fallback.row.title,
            banner = fallback.notice,
            initialModel = (restById[fallback.row.dbId] ?: restById[fallback.row.liveId])?.model,
            initialTelemetry = resolveSessionTelemetry(fallback.row.dbId, fallback.row.liveId),
        )
    }
    val shizukuState by chatViewModel.shizuku.state.collectAsStateWithLifecycle()
    val sharedText by chatViewModel.sharedText.collectAsStateWithLifecycle()
    // Paylaşım hedefi seçim ekranı (ShareProxyActivity / DocumentViewProxyActivity'den gelir).
    val shareTargetVisible by chatViewModel.shareTargetVisible.collectAsStateWithLifecycle()
    val shareTextSnippet by chatViewModel.pendingShareText.collectAsStateWithLifecycle()
    val shareFileNote by chatViewModel.pendingShareFile.collectAsStateWithLifecycle()
    val pendingIncomingShare by chatViewModel.pendingIncomingShare.collectAsStateWithLifecycle()

    // Paylaşım geldiğinde hangi sekmede olursak olalım sohbete geç.
    val openChatRequest by chatViewModel.openChatRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openChatRequest) {
        if (openChatRequest > 0) { tab = Tab.Chat; showHome = false }
    }
    LaunchedEffect(sharedText) {
        if (sharedText != null) { tab = Tab.Chat; showHome = false }
    }

    // Paylaşım hatası uyarısı (YENI-2): sessiz DiagLog değil, her sekmede
    // görünen Toast. Kullanıcı gördükten sonra tüketilir.
    val toastContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(state.actionNotice) {
        val msg = state.actionNotice
        if (!msg.isNullOrBlank()) {
            android.widget.Toast.makeText(toastContext, msg, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.consumeActionNotice()
        }
    }
    val shareWarning by chatViewModel.shareWarning.collectAsStateWithLifecycle()
    LaunchedEffect(shareWarning) {
        val w = shareWarning ?: return@LaunchedEffect
        // Tur22 madde-2: hata anında NET toast — kısa, özürsüz, net (uzun bant
        // ekranı kilitliyordu; LENGTH_SHORT + tüketim aynı).
        android.widget.Toast.makeText(toastContext, w, android.widget.Toast.LENGTH_SHORT).show()
        chatViewModel.clearShareWarning()
    }

    // Tur-19 FR-002: hızlı yanıt/müdahale sonucu — notice geldiği an Toast ve
    // tüketilir (eski Canlı ekranı notice'u gösteriyordu; çekmece YERİNDEyken
    // tek görülebilir kanal toast'tır).
    LaunchedEffect(live.notice) {
        val n = live.notice ?: return@LaunchedEffect
        android.widget.Toast.makeText(toastContext, n, android.widget.Toast.LENGTH_SHORT).show()
        liveViewModel.clearNotice()
    }

    var modelSheet by remember { mutableStateOf(false) }
    var commandSheet by remember { mutableStateOf(false) }
    var reasoningSheet by remember { mutableStateOf(false) }
    val reasoningStatus by chatViewModel.reasoningStatus.collectAsStateWithLifecycle()
    var voiceSheet by remember { mutableStateOf(false) }
    // V3 Jarvis — uygulama içinde de aynı panel (varsayılan asistan olmasa bile).
    // Uygulamadaki ses düğmeleri artık Gemini Live'a (Google) değil buraya gelir.
    var jarvisOpen by remember { mutableStateOf(false) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val screenActivity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val inbox = remember(appContext) { ActivityInbox.get(appContext) }
    val allNotices by inbox.items.collectAsStateWithLifecycle()
    val notices = remember(allNotices, state.active?.id) { noticesForProfile(allNotices, state.active?.id) }
    // V5-2: sessiz türler rozeti şişirmez (kutuda kalır).
    val unreadCount = com.hermes.mobile.data.unreadNoticeCount(notices, settings.mutedNoticeKinds)
    androidx.compose.runtime.SideEffect {
        com.hermes.mobile.data.Notifier.mutedKinds = settings.mutedNoticeKinds
    }
    var previousLive by remember(state.active?.id) { mutableStateOf<List<LiveSession>?>(null) }
    LaunchedEffect(live.sessions, live.fetched, live.error, state.active?.id, state.flags.followed) {
        val pid = state.active?.id ?: return@LaunchedEffect
        if (!live.fetched || live.error != null || live.profileId != pid) return@LaunchedEffect
        followedUpdates(previousLive, live.sessions, state.flags).forEach { update ->
            val row = followingRowList.firstOrNull { it.dbId == update.sessionId || it.liveId == update.sessionId }
            val old = previousLive?.firstOrNull { it.dbId == update.sessionId || it.id == update.sessionId }
            inbox.add(ActivityNotice(profileId = pid, sessionId = update.sessionId,
                title = row?.title ?: old?.let(liveTitleOf) ?: com.hermes.mobile.ui.tr("Takip edilen oturum", "Followed session"),
                text = update.text, kind = "follow"))
        }
        previousLive = live.sessions
    }
    val jarvis = remember { com.hermes.mobile.assistant.JarvisEngine(appContext) { jarvisOpen = false } }
    androidx.compose.runtime.DisposableEffect(jarvis) { onDispose { jarvis.release() } }
    LaunchedEffect(jarvisOpen) { if (jarvisOpen) jarvis.start() else jarvis.stop() }
    var cameraFullScreen by remember { mutableStateOf(false) }
    var exitDialog by remember { mutableStateOf(false) }
    // Tur-16: `backToSessions` KALDIRILDI — ayrı Oturumlar sayfası yok; geri
    // tuşu artık açık çekmeceyi kapatır (ModalNavigationDrawer, FR-001d).
    // (Çekmece state'leri yukarıda, drawerRowList'ten önce tanımlı.)

    // Kısayol / asistan hareketi: hangi ekranda olursak olalım isteneni aç.
    val pendingAction by chatViewModel.pendingAction.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAction) {
        when (pendingAction) {
            // Tur-13: asistan hareketi — sohbet öne gelir, bas-konuş öne çıkar,
            // mikrofon izni sorulur. Kayıt KENDİLİĞİNDEN başlamaz.
            "assistant" -> {
                tab = Tab.Chat
                showHome = false
                onEnterAssistantMode()
            }
            "voice" -> { tab = Tab.Chat; voiceSheet = true }
            "driving" -> {
                onNeedNotification()
                voiceViewModel.startDriving()
            }
            "new" -> { tab = Tab.Chat; showHome = false; chatViewModel.newSession() }
            "chat" -> { tab = Tab.Chat; showHome = false }
            "notifications" -> { tab = Tab.Notifications; showHome = false }
            // "Hey Jarvis" bildirimi (Hermes varsayılan asistan değilken).
            "jarvis" -> { if (onNeedMic()) jarvisOpen = true }
            "camera" -> { tab = Tab.Chat; if (onNeedCamera()) cameraFullScreen = true }
        }
        if (pendingAction != null) chatViewModel.pendingAction.value = null
    }
    var profileSheet by remember { mutableStateOf(false) }
    /** Ayarlar→Sunucular / boş-sohbet CTA: ConnectScreen tam ekranı. */
    var serversScreen by rememberSaveable { mutableStateOf(false) }
    val immersiveChat = tab == Tab.Chat && !showHome && !serversScreen && detail == null && !cameraFullScreen && !shareTargetVisible
    androidx.compose.runtime.DisposableEffect(screenActivity, immersiveChat) {
        val controller = screenActivity?.window?.let { androidx.core.view.WindowInsetsControllerCompat(it, it.decorView) }
        controller?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    var molaPreview by rememberSaveable { mutableStateOf(false) }
    var molaGuide by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val chatVisible = lifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
        tab == Tab.Chat && !showHome && !serversScreen && detail == null &&
        !drawerState.isOpen && !jarvisOpen && !cameraFullScreen && !shareTargetVisible
    androidx.compose.runtime.SideEffect {
        com.hermes.mobile.data.Notifier.visibleSession = if (chatVisible)
            state.active?.id?.let { it to chat.sessionId } else null
    }
    LaunchedEffect(chatVisible, state.active?.id, chat.sessionId, chat.storedSessionId, notices) {
        val pid = state.active?.id
        val sid = chat.sessionId
        if (chatVisible && pid != null && !sid.isNullOrBlank()) {
            inbox.markSessionRead(pid, sid)
            chat.storedSessionId?.takeIf { it.isNotBlank() && it != sid }?.let { inbox.markSessionRead(pid, it) }
        }
    }
    val hermesProfiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeHermesProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val profilesLoading by viewModel.profilesLoading.collectAsStateWithLifecycle()
    val terminalLines by chatViewModel.terminal.collectAsStateWithLifecycle()
    val terminalBusy by chatViewModel.terminalBusy.collectAsStateWithLifecycle()
    val selectedProfile by chatViewModel.selectedProfile.collectAsStateWithLifecycle()
    val sessionProfile by chatViewModel.sessionProfile.collectAsStateWithLifecycle()
    val voice by voiceViewModel.state.collectAsStateWithLifecycle()
    val camera by voiceViewModel.cameraState.collectAsStateWithLifecycle()
    val providers by chatViewModel.modelProviders.collectAsStateWithLifecycle()
    val modelsLoading by chatViewModel.modelsLoading.collectAsStateWithLifecycle()
    val modelsError by chatViewModel.modelsError.collectAsStateWithLifecycle()
    val modelSelecting by chatViewModel.modelSelecting.collectAsStateWithLifecycle()
    val savedPrompts by viewModel.savedPrompts.collectAsStateWithLifecycle()

    // Oturum detayı açıkken donanım geri tuşu listeye döner.
    // (Sıra önemli: Compose'da son kayıtlı BackHandler kazanır — bu blok
    // kök-çıkış handler'ından ÖNCE kayıtlı kalmalı. 2026-09-11)
    BackHandler(enabled = cameraFullScreen) { cameraFullScreen = false }
    BackHandler(enabled = panel.section != null) { panelViewModel.close() }
    BackHandler(enabled = detail != null) { viewModel.closeSession() }
    // Tur-16: açık çekmece + geri = çekmeceyi kapat (SC-003d — sohbetteyken
    // geri uygulamadan ÇIKMAZ, önce çekmece iner). Kayıt sırası: kök-çıkış
    // handler'ından ÖNCE (son kaydedilen kazanır → bu handler geçerli).
    BackHandler(enabled = drawerState.isOpen && !voice.driving && !cameraFullScreen) {
        drawerScope.launch { drawerState.close() }
    }
    // Kök ekranda geri = çıkış; yanlışlıkla basınca sohbet kaybolmasın diye
    // (ayarlardan kapatılabilir) önce sorulur. Çekmece kapalıyken sorulur.
    val inChatOverHome = tab == Tab.Chat && !showHome && !serversScreen && !shareTargetVisible
    BackHandler(
        enabled = settings.confirmExit && detail == null && !cameraFullScreen &&
            panel.section == null && !voice.driving && !drawerState.isOpen && !inChatOverHome &&
            tab == Tab.Chat && !serversScreen && !molaGuide && !molaPreview && !shareTargetVisible
    ) { exitDialog = true }
    // Sohbetteyken geri = tüm akış ana ekranına dön (showHome = true)
    BackHandler(
        enabled = inChatOverHome && detail == null && !cameraFullScreen &&
            panel.section == null && !voice.driving && !drawerState.isOpen
    ) { showHome = true }

    BackHandler(enabled = tab != Tab.Chat && detail == null && !serversScreen && !cameraFullScreen && panel.section == null) {
        tab = Tab.Chat; showHome = true
    }
    BackHandler(enabled = serversScreen && detail == null && !cameraFullScreen) { serversScreen=false }
    BackHandler(enabled = tab == Tab.Phone && phoneMacrosOpen && !serversScreen && !cameraFullScreen && panel.section == null) {
        phoneMacrosOpen = false
    }
    BackHandler(enabled = (molaGuide || molaPreview) && !cameraFullScreen) { molaGuide=false;molaPreview=false }

    if (exitDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { exitDialog = false },
            containerColor = HermesColors.Surface,
            title = { Text("Çıkılsın mı?", color = HermesColors.TextPrimary) },
            text = {
                Text(
                    "Sohbet oturumun kayıtlı — tekrar açınca kaldığın yerden devam edersin.",
                    color = HermesColors.TextMuted,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { exitDialog = false; onFinish() }
                ) { Text("Çık", color = HermesColors.Danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { exitDialog = false }
                ) { Text("Kal", color = HermesColors.TextSecondary) }
            },
        )
    }
    // Tam ekran kipler geri tuşuyla kapansın — sistem davranışı bu.
    // (camera/panel handler'ları yukarıda kök-çıkıştan önce kayıtlı; burada
    // tekrar kaydedilmemeli — son kaydeden kazanır kuralı çıkışı öne alırdı.)

    val studioWide=androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp>=840
    // v9 4 sekmeli temiz alt bar: Sohbet | Akış | Asistanlar | Kontrol
    val mainTabs=listOf(Tab.Chat,Tab.Feed,Tab.Bots,Tab.Control)
    LaunchedEffect(tab) {
        if (tab in CONTROL_SUB_TABS && tab != Tab.Control) {
            lastControlTab = tab
        }
    }
    Row(Modifier.fillMaxSize()) {
    if(studioWide && detail==null && !voice.driving && !cameraFullScreen && !serversScreen && !shareTargetVisible) {
        androidx.compose.material3.NavigationRail {
            mainTabs.forEach { entry ->
                val isSelected = if (entry == Tab.Control) tab in CONTROL_SUB_TABS else tab == entry
                androidx.compose.material3.NavigationRailItem(
                    selected = isSelected,
                    onClick = {
                        if (entry == Tab.Chat) showHome = true
                        tab = if (entry == Tab.Control) lastControlTab else entry
                    },
                    icon = { Icon(entry.icon, entry.label()) },
                    label = { Text(entry.label()) },
                )
            }
        }
    }
    Scaffold(
        modifier=Modifier.weight(1f),
        containerColor = HermesColors.Background,
        bottomBar = {
            // Sürüş kipinde sekme çubuğu da gizlenir — ekranda yalnız
            // büyük durum göstergesi kalmalı.
            if (!studioWide && (tab != Tab.Chat || showHome) && detail == null && !voice.driving && !cameraFullScreen && !serversScreen && !shareTargetVisible && !WindowInsets.isImeVisible) {
                NavigationBar(containerColor = HermesColors.Surface) {
                    mainTabs.forEach { entry ->
                        val isSelected = if (entry == Tab.Control) tab in CONTROL_SUB_TABS else tab == entry
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                // Sohbetteyken "Sohbet" sekmesine tekrar dokunmak duvara döndürür.
                                if (entry == Tab.Chat) showHome = true
                                tab = if (entry == Tab.Control) lastControlTab else entry
                            },
                            icon = {
                                BadgedBox(badge = {
                                    if (entry == Tab.Control && unreadCount > 0) Badge { Text(if (unreadCount > 99) "99+" else unreadCount.toString()) }
                                }) { Icon(entry.icon, contentDescription = entry.label()) }
                            },
                            label = {
                                Text(entry.label(), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = HermesColors.Background,
                                selectedTextColor = HermesColors.Midground,
                                indicatorColor = HermesColors.Midground,
                                unselectedIconColor = HermesColors.TextFaint,
                                unselectedTextColor = HermesColors.TextFaint,
                            ),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        // Sürüş kipi tüm arayüzün üstünde tam ekran açılır; sürerken sekme
        // çubuğu bile görünmemeli.
        // Kamera da sürüş kipi gibi tam ekran. Önizleme daha önce canlı ses
        // sayfasının içindeydi ve gerçek cihazda siyah kalıyordu — gerekçe
        // CameraScreen'in başında.
        if (cameraFullScreen) {
            CameraScreen(
                voice = voice,
                camera = camera,
                onStartCamera = { pv -> voiceViewModel.startCamera(lifecycleOwner, pv) },
                onStopCamera = voiceViewModel::stopCamera,
                onSwitchCamera = voiceViewModel::switchCamera,
                onStartVoice = voiceViewModel::start,
                onStopVoice = voiceViewModel::stop,
                onClose = { cameraFullScreen = false },
            )
            return@Scaffold
        }

        if (voice.driving) {
            DrivingScreen(
                state = voice,
                onToggle = {
                    if (voice.isRunning) voiceViewModel.stop() else voiceViewModel.start()
                },
                onCycleRoute = voiceViewModel::cycleAudioRoute,
                onExit = voiceViewModel::stopDriving,
            )
            return@Scaffold
        }

        // Tur-16: oturum çekmecesi — sohbet ekranı arkada KALIR, liste soldan
        // kayar (Claude/Grok/Gemini). Çekmece yalnız Sohbet sekmesinde ve tam
        // ekranlar (sunucular/döküm/paylaşım hedefi) kapalıyken açılır;
        // ModalNavigationDrawer sürükleme ile açma/kapama davranışını verir
        // (FR-001). Sohbet YERİNDE değişir — NavHost rotası/sayfa eklenmedi,
        // back stack büyümez (SC-003d).
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = tab == Tab.Chat && !showHome && !serversScreen && detail == null && !shareTargetVisible,
            drawerContent = {
                Box(
                    Modifier
                        .fillMaxWidth(0.85f)
                        .fillMaxHeight()
                        .padding(
                            top = innerPadding.calculateTopPadding(),
                            bottom = innerPadding.calculateBottomPadding(),
                        ),
                ) {
                    // K13c: birleştirme durumu — çekmece satırı bunu çizer.
                    val mergeDurum by viewModel.mergeDurum.collectAsStateWithLifecycle()
                    SessionDrawerContent(
                        rows = drawerRowList,
                        items = drawerItemList,
                        query = drawerQuery,
                        onQuery = { drawerQuery = it },
                        tab = drawerTab,
                        onTab = { drawerTab = it },
                        liveSessions = live.sessions,
                        liveTitleOf = liveTitleOf,
                        currentSessionId = chat.sessionId,
                        liveIntervening = live.intervening,
                        liveSending = live.sending,
                        activeProfileName = activeHermesProfile,
                        onNewChat = {
                            activeNewChatTargetId = null
                            drawerScope.launch { drawerState.close() }
                            tab = Tab.Chat; showHome = false
                            chatViewModel.newSession()
                        },
                        onPick = { row ->
                            activeNewChatTargetId = null
                            tab = Tab.Chat; showHome = false
                            drawerScope.launch { drawerState.close() }
                            // Seçim = YERİNDE oturum değişimi (rota yok).
                            chatViewModel.continueSession(
                                liveId = row.liveId.ifBlank { row.dbId },
                                dbId = row.dbId.ifBlank { row.liveId },
                                title = row.title,
                                initialModel = (restById[row.dbId] ?: restById[row.liveId])?.model,
                                initialTelemetry = resolveSessionTelemetry(row.dbId, row.liveId),
                            )
                        },
                        onTogglePin = { row -> viewModel.togglePin(row.dbId.ifBlank { row.liveId }) },
                        onToggleFollow = { row -> viewModel.toggleFollow(row.dbId.ifBlank { row.liveId }) },
                        onRename = { row, text -> viewModel.renameSession(row.dbId.ifBlank { row.liveId }, text) },
                        onSetArchived = { row, archived ->
                            viewModel.setArchived(row.dbId.ifBlank { row.liveId }, archived)
                        },
                        onUndoArchive = { row ->
                            viewModel.setArchived(row.dbId.ifBlank { row.liveId }, false)
                        },
                        onDelete = { row -> viewModel.deleteSession(row.dbId.ifBlank { row.liveId }) },
                        // K21: sağa çek iki aşamalı sil — yerel gizleme + geri al (sunucu kaydı silinmez).
                        onDeleteSwipe = { row ->
                            viewModel.hideSessionLocally(row.dbId.ifBlank { row.liveId })
                        },
                        onUndoDelete = { row ->
                            viewModel.restoreSession(row.dbId.ifBlank { row.liveId })
                        },
                        onOpenTranscript = { row ->
                            // Döküm (tur-14 erişimi korunur): id + başlık çözülü gider.
                            viewModel.openSessionById(
                                row.dbId.ifBlank { row.liveId },
                                row.title,
                                row.liveId.ifBlank { null },
                            )
                        },
                        onConnectLive = { session ->
                            chatViewModel.continueSession(
                                liveId = session.id,
                                dbId = session.dbId,
                                title = liveTitleOf(session),
                                initialModel = (restById[session.dbId] ?: restById[session.id])?.model,
                                initialTelemetry = resolveSessionTelemetry(session.dbId, session.id),
                            )
                        },
                        // Tur-19 FR-002: hızlı yanıt — mevcut intervene (steer)
                        // yolu; sonuç live.notice üzerinden toast olur (aşağıdaki
                        // LaunchedEffect), çekmece/akış YERİNDE kalır.
                        onQuickReply = { session, text ->
                            liveViewModel.intervene(session, InterventionKind.Add, text)
                        },
                        onOpenQuickReply = liveViewModel::openQuickReply,
                        quickLive = live.quickReply,
                        onClearQuickReply = liveViewModel::clearQuickReply,
                        onInterruptLive = { session ->
                            drawerScope.launch { drawerState.close() }
                            liveViewModel.interrupt(session)
                        },
                        onOpenIntervention = { session -> liveViewModel.openIntervention(session) },
                        onCloseIntervention = liveViewModel::closeIntervention,
                        onSubmitIntervention = liveViewModel::intervene,
                        onOpenSettings = {
                            drawerScope.launch { drawerState.close() }
                            tab = Tab.Settings
                        },
                        onDismissDrawer = {
                            drawerScope.launch { drawerState.close() }
                        },
                        // Tur22 madde-3: ilk açılış — sunucudan liste henüz
                        // gelmediyse (boş + yükleniyor) iskelet çizilir.
                        loading = state.loading && state.sessions.isEmpty(),
                        // K13c: birleştirme — sunucuda yapılır, buraya üst veri gelir.
                        merge = mergeDurum,
                        onMergeConfirm = { ids, baslik ->
                            viewModel.mergeSessions(ids, baslik)
                        },
                        onMergeNotifyConsumed = viewModel::mergeBildiriminiTuket,
                        onMoveToNew = { row ->
                            viewModel.moveSessionToNew(row.dbId.ifBlank { row.liveId })
                        },
                        telemetryOf = { row -> resolveSessionTelemetry(row.dbId, row.liveId) },
                        liveTelemetryOf = { session -> resolveSessionTelemetry(session.dbId, session.id) },
                    )
                }
            },
        ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(HermesColors.Background)
                .padding(innerPadding)
                // Tur-8 klavye düzeltmesi: Scaffold'un alt çubuğu (NavigationBar
                // + sistem çubuğu) burada padding olarak UYGULANDI. Tüketilmezse
                // içerideki `imePadding()` aynı yüksekliği İKİNCİ kez ekliyordu:
                // klavye açılınca composer klavyenin 122dp yukarısında asılı
                // kalıyor (ölçüm: composer alt kenarı y=1195, klavye üstü
                // y=1517) ve sohbet alanı 122dp kısalıyordu. Bu satır iç
                // inset sorgularından düşer → composer tam klavye üstüne oturur.
                .consumeWindowInsets(innerPadding)
        ) {
            if (molaGuide) {
                com.hermes.mobile.ui.MolaGuideScreen(
                    onBack = { molaGuide = false },
                    onPreview = { molaGuide = false; molaPreview = true },
                    onOpenSettings = { molaGuide = false; tab = Tab.Settings },
                )
            } else if (molaPreview) {
                com.hermes.mobile.ui.HermesPanelPreviewScreen(onBack = { molaPreview = false },
                    sessionId = chat.storedSessionId ?: chat.sessionId,
                    onOpenGuide = { molaPreview = false; molaGuide = true })
            } else if (serversScreen) {
                // İlk kurulum yolu: sunucu + token tek ekrandan (2026-09-14
                // emülatör denetimi bulgu-1). Profil seçilince kapatılır.
                ConnectScreen(
                    state = state,
                    onSelect = { id ->
                        viewModel.selectProfile(id)
                        serversScreen = false
                    },
                    onSave = { profile ->
                        viewModel.saveProfile(profile)
                        viewModel.selectProfile(profile.id)
                    },
                    onDelete = viewModel::deleteProfile,
                    onRefresh = viewModel::refreshAll,
                    onBack = { serversScreen = false },
                )
            } else if (detail != null) {
                SessionDetailScreen(detail, onBack = viewModel::closeSession)
            } else if (shareTargetVisible) {
                val projectNameMap = remember(projects) { projects.associate { it.id to it.name } }
                val currentOpenTarget = remember(
                    chat.sessionId,
                    chat.storedSessionId,
                    chat.topic,
                    chat.agentBusy,
                    chat.sending,
                    drawerAllRows,
                    projects,
                    sessionProjectMap,
                    restById,
                ) {
                    val liveSid = chat.sessionId?.takeIf { it.isNotBlank() }.orEmpty()
                    val dbSid = chat.storedSessionId?.takeIf { it.isNotBlank() }.orEmpty()
                    if (liveSid.isEmpty() && dbSid.isEmpty()) {
                        null
                    } else {
                        val matchedRow = drawerAllRows.firstOrNull { r ->
                            (liveSid.isNotEmpty() && (r.liveId == liveSid || r.dbId == liveSid)) ||
                                (dbSid.isNotEmpty() && (r.dbId == dbSid || r.liveId == dbSid))
                        }
                        val resolvedTitle = matchedRow?.title?.takeIf { it.isNotBlank() }
                            ?: chat.topic.takeIf { it.isNotBlank() }
                            ?: "Açık Sohbet"
                        val cwd = (restById[dbSid] ?: restById[liveSid])?.cwd
                        val pLabel = ProjectRepository.badgeLabelForSession(
                            sessionKeys = listOfNotNull(
                                dbSid.takeIf { it.isNotEmpty() },
                                liveSid.takeIf { it.isNotEmpty() },
                                matchedRow?.key,
                            ),
                            sessionCwd = cwd,
                            sessionMap = sessionProjectMap,
                            projects = projects,
                            projectNameById = projectNameMap,
                        )
                        com.hermes.mobile.ui.OpenSessionShareTarget(
                            liveId = liveSid.ifBlank { dbSid },
                            dbId = dbSid.ifBlank { liveSid },
                            title = resolvedTitle,
                            busy = chat.agentBusy || chat.sending || (matchedRow?.working == true),
                            projectName = pLabel,
                        )
                    }
                }

                val defaultShareProjectId = remember(selectedProjectId, projects, pendingIncomingShare, shareTextSnippet) {
                    val isUyap = com.hermes.mobile.ui.SmartSessionTitle.isUyapPayload(
                        items = pendingIncomingShare?.items.orEmpty(),
                        sharedText = pendingIncomingShare?.sharedText ?: shareTextSnippet,
                    )
                    if (isUyap) {
                        projects.firstOrNull {
                            it.parentProjectId == null &&
                                it.name.trim().equals(ProjectRepository.UYAP_PLUS_PROJECT_NAME, ignoreCase = true)
                        }?.id ?: selectedProjectId
                    } else {
                        selectedProjectId
                    }
                }

                ShareTargetScreen(
                    textSnippet = pendingIncomingShare?.sharedText ?: shareTextSnippet,
                    fileNote = pendingIncomingShare?.fileNote ?: shareFileNote,
                    recentSessions = state.sessions.take(25),
                    titleOf = { s -> readableTitle(s, state.flags, state.cronNames) },
                    incomingItems = pendingIncomingShare?.items.orEmpty(),
                    suggestedTitle = pendingIncomingShare?.suggestedTitle.orEmpty(),
                    currentOpenSession = currentOpenTarget,
                    candidateRows = drawerAllRows,
                    projects = projects,
                    defaultProjectId = defaultShareProjectId,
                    projectNameOfRow = { row ->
                        val cwd = (restById[row.dbId] ?: restById[row.liveId])?.cwd
                        ProjectRepository.badgeLabelForSession(
                            sessionKeys = listOf(row.dbId, row.liveId, row.key),
                            sessionCwd = cwd,
                            sessionMap = sessionProjectMap,
                            projects = projects,
                            projectNameById = projectNameMap,
                        )
                    },
                    busyOfRow = { row ->
                        row.working || (currentOpenTarget != null &&
                            (row.liveId == currentOpenTarget.liveId || row.dbId == currentOpenTarget.dbId) &&
                            currentOpenTarget.busy)
                    },
                    onCreateTitledTopic = { customTitle, promptNote, chosenPid, sendNow ->
                        val chosenProj = chosenPid?.let { pid -> projects.firstOrNull { it.id == pid } }
                        var targetCwd: String? = null
                        if (chosenProj != null) {
                            val ctx = ProjectRepository.contextFor(chosenProj, projects)
                            targetCwd = ctx.workspacePath.takeIf { it.isNotBlank() }
                            if (ctx.defaultProfile.isNotBlank()) {
                                chatViewModel.selectedProfileValue = ctx.defaultProfile
                            }
                            if (ctx.defaultModel.contains('/')) {
                                val parts = ctx.defaultModel.split('/', limit = 2)
                                chatViewModel.selectModel(parts[0], parts[1])
                            }
                        }
                        activeNewChatTargetId = chosenPid
                        tab = Tab.Chat
                        showHome = false
                        chatViewModel.confirmIncomingShareAsNewTopic(
                            customTitle = customTitle,
                            promptNote = promptNote,
                            sendImmediately = sendNow,
                            workspaceCwd = targetCwd,
                            onSessionCreatedWithTitle = { newSid, finalTitle ->
                                if (chosenPid != null) {
                                    projectScope.launch {
                                        projectRepo.assignSession(newSid, chosenPid)
                                        chatViewModel.syncProjectMembershipToGateway(newSid, chosenPid)
                                        if (activeNewChatTargetId == chosenPid) activeNewChatTargetId = null
                                    }
                                }
                                viewModel.renameSession(newSid, finalTitle)
                            },
                        )
                    },
                    onAppendToOpenSession = { promptNote, sendNow ->
                        val open = currentOpenTarget
                        if (open != null) {
                            tab = Tab.Chat
                            showHome = false
                            chatViewModel.confirmIncomingShareToExistingSession(
                                targetLiveId = open.liveId,
                                targetDbId = open.dbId,
                                targetTitle = open.title,
                                promptNote = promptNote,
                                sendImmediately = sendNow,
                            )
                        }
                    },
                    onPickDrawerRow = { row, promptNote, sendNow ->
                        activeNewChatTargetId = null
                        tab = Tab.Chat
                        showHome = false
                        chatViewModel.confirmIncomingShareToExistingSession(
                            targetLiveId = row.liveId.ifBlank { row.dbId },
                            targetDbId = row.dbId.ifBlank { row.liveId },
                            targetTitle = row.title,
                            promptNote = promptNote,
                            sendImmediately = sendNow,
                        )
                    },
                    onNewTopic = {
                        tab = Tab.Chat
                        showHome = false
                        chatViewModel.confirmIncomingShareAsNewTopic(
                            customTitle = pendingIncomingShare?.suggestedTitle.orEmpty(),
                            promptNote = pendingIncomingShare?.sharedText ?: shareTextSnippet,
                            sendImmediately = false,
                        )
                    },
                    onPickSession = { s ->
                        val title = readableTitle(s, state.flags, state.cronNames)
                        tab = Tab.Chat
                        showHome = false
                        chatViewModel.confirmIncomingShareToExistingSession(
                            targetLiveId = s.id,
                            targetDbId = s.id,
                            targetTitle = title,
                            promptNote = pendingIncomingShare?.sharedText ?: shareTextSnippet,
                            sendImmediately = false,
                        )
                    },
                    onCancel = chatViewModel::cancelPendingShare,
                )
            } else {
                val activeTab = if (tab == Tab.Control) lastControlTab else tab
                Column(Modifier.fillMaxSize()) {
                    if (activeTab in CONTROL_SUB_TABS) {
                        ControlHubBar(
                            active = activeTab,
                            unreadNotifications = unreadCount,
                            onSelect = { chosen ->
                                phoneMacrosOpen = false
                                tab = chosen
                            },
                            onOpenWeb = {
                                appContext.startActivity(HermesWebAppActivity.intent(appContext))
                            },
                        )
                    }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    Tab.Feed -> FeedScreen(
                        profile = state.active,
                        cronSessions = state.sessions,
                        onTransferToChat = { prompt ->
                            activeNewChatTargetId = null
                            chatViewModel.startNewChatAndSend(prompt)
                            tab = Tab.Chat
                            showHome = false
                        },
                        onOpenCronSession = { sid, title ->
                            activeNewChatTargetId = null
                            chatViewModel.continueSession(
                                sid,
                                sid,
                                title,
                                initialModel = restById[sid]?.model,
                                initialTelemetry = resolveSessionTelemetry(sid, sid),
                            )
                            tab = Tab.Chat
                            showHome = false
                        },
                    )
                    Tab.Control -> Unit
                    Tab.Web -> {
                        LaunchedEffect(Unit) {
                            appContext.startActivity(HermesWebAppActivity.intent(appContext))
                            tab=Tab.Chat
                            showHome=true
                        }
                        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) { Text("Web sohbet açılıyor…") }
                    }
                    Tab.Chat -> if (showHome) {
                        val openSpeed by chatViewModel.speed.collectAsStateWithLifecycle()
                        val speedSep = if (com.hermes.mobile.ui.S.lang == com.hermes.mobile.ui.Lang.TR) ',' else '.'
                        fun isOpenChat(row: com.hermes.mobile.ui.DrawerRow) =
                            chat.sessionId != null && (chat.sessionId == row.liveId || chat.sessionId == row.dbId ||
                                (chat.storedSessionId != null && chat.storedSessionId == row.dbId))
                        HomeFeedScreen(
                            busyOf = { row -> row.working || (isOpenChat(row) && (chat.agentBusy || chat.sending)) },
                            speedOf = { row ->
                                openSpeed?.takeIf { it.active && !it.finished && isOpenChat(row) }
                                    ?.let { "≈" + com.hermes.mobile.SpeedFormat.rate(it.tokensPerSecond, speedSep) + " t/s" }
                            },
                            loadError=state.error ?: live.error,
                            // Each home category must receive the full set before applying its own filter.
                            rows = drawerAllRows,
                            loading = state.loading && state.sessions.isEmpty(),
                            refreshing = state.loading && state.sessions.isNotEmpty(),
                            connection = chat.connection,
                            serverName = state.active?.name.orEmpty(),
                            sourceOf = { row -> restById[row.dbId]?.source ?: restById[row.liveId]?.source },
                            messageCountOf = { row ->
                                (restById[row.dbId] ?: restById[row.liveId])?.messageCount ?: 0
                            },
                            showSystemAndSubagents = settings.showSystemAndSubagentsInFeed,
                            onOpen = { row ->
                                activeNewChatTargetId = null
                                val restModel = (restById[row.dbId] ?: restById[row.liveId])?.model
                                chatViewModel.continueSession(
                                    liveId = row.liveId.ifBlank { row.dbId },
                                    dbId = row.dbId.ifBlank { row.liveId },
                                    title = row.title,
                                    initialModel = restModel,
                                    initialTelemetry = resolveSessionTelemetry(row.dbId, row.liveId),
                                )
                                showHome = false
                            },
                            onNewChat = { text ->
                                val activeProj = selectedProjectId?.let { pid -> projects.firstOrNull { it.id == pid } }
                                // Seçili proje varsa ona, yoksa seçili alan çipine ("domain:Yazılım") kesin bağla.
                                val targetId = activeProj?.id
                                    ?: selectedDomain.takeIf { it != PROJECT_DOMAIN_ALL }?.let(ProjectRepository::domainTargetId)
                                activeNewChatTargetId = targetId
                                chatViewModel.pendingProjectCwd = null
                                if (activeProj != null) {
                                    val ctx = ProjectRepository.contextFor(activeProj, projects)
                                    chatViewModel.pendingProjectCwd = ctx.workspacePath.takeIf { it.isNotBlank() }
                                    if (ctx.defaultProfile.isNotBlank()) {
                                        chatViewModel.selectedProfileValue = ctx.defaultProfile
                                    }
                                    if (ctx.defaultModel.contains('/')) {
                                        val parts = ctx.defaultModel.split('/', limit = 2)
                                        chatViewModel.selectModel(parts[0], parts[1])
                                    }
                                }
                                val bindNewSession: ((String) -> Unit)? = targetId?.let { tid ->
                                    { newSid ->
                                        projectScope.launch {
                                            projectRepo.assignSession(newSid, tid)
                                            if (activeNewChatTargetId == tid) activeNewChatTargetId = null
                                        }
                                    }
                                }
                                if (text.isNotBlank()) chatViewModel.startNewChatAndSend(text, onSessionCreated = bindNewSession)
                                else chatViewModel.newSession(onSessionCreated = bindNewSession)
                                showHome = false
                            },
                            onVoice = { if (onNeedMic()) jarvisOpen = true },
                            onRefresh = {
                                viewModel.refreshAll()
                                liveViewModel.refresh(quiet = true)
                                syncProjectsFromMac(showToast = false)
                            },
                            onOpenServers = { serversScreen = true },
                            onTogglePin = { row -> viewModel.togglePin(row.dbId.ifBlank { row.liveId }) },
                            onArchive = { row -> viewModel.setArchived(row.dbId.ifBlank { row.liveId }, true) },
                            onCzip = { row ->
                                activeNewChatTargetId = null
                                chatViewModel.czipContinue(row.dbId.ifBlank { row.liveId }, row.title)
                                showHome = false
                            },
                            onRename = { row, title -> viewModel.renameSession(row.dbId.ifBlank { row.liveId }, title) },
                            onAutoName = { row ->
                                val sid = row.dbId.ifBlank { row.liveId }
                                viewModel.autoNameSessionFromContent(sid, row.title) { resolvedTitle ->
                                    android.widget.Toast.makeText(
                                        toastContext,
                                        "✨ Başlık güncellendi: $resolvedTitle",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onDelete = { row -> viewModel.deleteSession(row.dbId.ifBlank { row.liveId }) },
                            onOpenWeb = { appContext.startActivity(HermesWebAppActivity.intent(appContext)) },
                            projects = projects,
                            sessionProjectMap = sessionProjectMap,
                            selectedDomain = selectedDomain,
                            selectedProjectId = selectedProjectId,
                            projectsSyncing = projectsSyncing,
                            onSyncProjects = { syncProjectsFromMac(showToast = true) },
                            onSelectDomain = { dom ->
                                selectedDomain = dom
                                val selProj = selectedProjectId?.let { pid -> projects.firstOrNull { it.id == pid } }
                                if (dom == PROJECT_DOMAIN_ALL || (selProj != null && !selProj.domain.equals(dom, ignoreCase = true))) {
                                    selectedProjectId = null
                                }
                            },
                            onSelectProject = { pid ->
                                selectedProjectId = pid
                                projectScope.launch {
                                    projectRepo.notifyActiveProject(chatViewModel.projectsPort, pid)
                                }
                            },
                            onRequestCreateProject = { dom, parent ->
                                projectEditorState = Triple(dom, parent, null)
                            },
                            onRequestEditProject = { proj ->
                                projectEditorState = Triple(proj.domain, null, proj)
                            },
                            onTogglePinProject = { proj ->
                                projectScope.launch { projectRepo.togglePin(proj.id, !proj.pinned) }
                            },
                            onDeleteProject = { proj ->
                                deleteProjectConfirm = proj
                            },
                            onRequestAssignProject = { row ->
                                val sid = row.dbId.ifBlank { row.liveId }
                                assignSessionDialog = sid to row.title
                            },
                            onStartProjectChat = { proj ->
                                val ctx = ProjectRepository.contextFor(proj, projects)
                                activeNewChatTargetId = proj.id
                                chatViewModel.pendingProjectCwd = ctx.workspacePath.takeIf { it.isNotBlank() }
                                if (ctx.defaultProfile.isNotBlank()) {
                                    chatViewModel.selectedProfileValue = ctx.defaultProfile
                                }
                                if (ctx.defaultModel.contains('/')) {
                                    val parts = ctx.defaultModel.split('/', limit = 2)
                                    chatViewModel.selectModel(parts[0], parts[1])
                                }
                                chatViewModel.newSession(
                                    onSessionCreated = { newSid ->
                                        projectScope.launch {
                                            projectRepo.assignSession(newSid, proj.id)
                                            if (activeNewChatTargetId == proj.id) activeNewChatTargetId = null
                                        }
                                    },
                                )
                                showHome = false
                            },
                            cwdOf = { row -> restById[row.dbId]?.cwd ?: restById[row.liveId]?.cwd },
                            onQuickCommand = { row, cmdText, kind, openChat ->
                                val isBusyNow = row.working || (isOpenChat(row) && (chat.agentBusy || chat.sending))
                                chatViewModel.dispatchQuickCommandToSession(
                                    liveId = row.liveId,
                                    dbId = row.dbId,
                                    title = row.title,
                                    commandText = cmdText,
                                    isCurrentlyRunning = isBusyNow,
                                    interventionKind = kind,
                                    openInChat = openChat,
                                ) { notice ->
                                    android.widget.Toast.makeText(toastContext, notice, android.widget.Toast.LENGTH_SHORT).show()
                                    liveViewModel.refresh(quiet = true)
                                    viewModel.refreshAll()
                                }
                                if (openChat) showHome = false
                            },
                            onCreateBranch = { parentRow, branchTitle, initialCmd, targetPid, openChat ->
                                val targetProj = targetPid?.let { pid -> projects.firstOrNull { it.id == pid } }
                                val wsCwd = targetProj?.let { ProjectRepository.contextFor(it, projects).workspacePath }
                                    ?.takeIf { it.isNotBlank() }
                                    ?: restById[parentRow.dbId]?.cwd
                                    ?: restById[parentRow.liveId]?.cwd
                                chatViewModel.createSubBranchFromSession(
                                    parentLiveId = parentRow.liveId,
                                    parentDbId = parentRow.dbId,
                                    parentTitle = parentRow.title,
                                    branchTitle = branchTitle,
                                    initialCommand = initialCmd,
                                    workspaceCwd = wsCwd,
                                    projectIdForRecord = targetPid,
                                    openInChat = openChat,
                                ) { newSid, notice ->
                                    if (newSid.isNotBlank() && !targetPid.isNullOrBlank()) {
                                        projectScope.launch { projectRepo.assignSession(newSid, targetPid) }
                                    }
                                    android.widget.Toast.makeText(toastContext, notice, android.widget.Toast.LENGTH_SHORT).show()
                                    liveViewModel.refresh(quiet = true)
                                    viewModel.refreshAll()
                                }
                                if (openChat) showHome = false
                            },
                            onStopSession = { row ->
                                val liveObj = row.liveSession
                                if (liveObj != null && !isOpenChat(row)) {
                                    liveViewModel.interrupt(liveObj)
                                } else {
                                    chatViewModel.interruptSessionById(row.liveId.ifBlank { row.dbId }) { msg ->
                                        android.widget.Toast.makeText(toastContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onAssignSessionsToProject = { sids, targetPid ->
                                projectScope.launch {
                                    sids.forEach { sid ->
                                        if (targetPid == null) projectRepo.unassignSession(sid)
                                        else projectRepo.assignSession(sid, targetPid)
                                        chatViewModel.syncProjectMembershipToGateway(sid, targetPid)
                                    }
                                    val msg = if (targetPid == null) "Projeden çıkarıldı (${sids.size})"
                                    else {
                                        val pName = projects.firstOrNull { it.id == targetPid }?.name ?: "Proje"
                                        "📁 $pName projesine atandı (${sids.size})"
                                    }
                                    android.widget.Toast.makeText(projectCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            telemetryOf = { row -> resolveSessionTelemetry(row.dbId, row.liveId) },
                        )
                    } else {
                        // Tur-16: sol ray KALDIRILDI — oturum değişimi soldan
                        // açılan çekmeceden (ModalNavigationDrawer, FR-007).
                        val activeGw by chatViewModel.gateway.collectAsStateWithLifecycle()
                        val gwLatencyMs = activeGw?.latencyMs?.collectAsStateWithLifecycle()?.value
                        val queuedOutbox by chatViewModel.queuedOutbox.collectAsStateWithLifecycle()
                        chatSavedState.SaveableStateProvider("${state.active?.id}:${chat.sessionId ?: "draft"}") {
                        com.hermes.mobile.ui.ConversationMediaScope(state.active) {
                        androidx.compose.runtime.CompositionLocalProvider(com.hermes.mobile.ui.LocalClarifyResponder provides { key: String, answer: String -> chatViewModel.answerClarify(key, answer) }) {
                        ChatScreen(
                        // Held until the profile is known: the composer's saved state is keyed by
                        // profile+session, so text dropped in before the profile loaded vanished.
                        sharedText = sharedText.takeIf { state.active != null },
                        onSharedTextConsumed = chatViewModel::consumeSharedText,
                        state = chat,
                        fullChatFlow = settings.fullChatFlow,
                        onFullChatFlow = { enabled -> viewModel.settingsStore.update { it.copy(fullChatFlow = enabled) } },
                        speed = chatViewModel.speed,
                        onSend = chatViewModel::send,
                        onNewSession = chatViewModel::newSession,
                        onStop = chatViewModel::stopGeneration,
                        onContinueInCar = {
                            val sid = chat.storedSessionId ?: chat.sessionId
                            val profile = state.active
                            if (sid != null && profile != null &&
                                !androidx.core.app.NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
                                android.widget.Toast.makeText(appContext, "Araç sohbeti için Hermes bildirimlerine izin ver",
                                    android.widget.Toast.LENGTH_LONG).show()
                                appContext.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, appContext.packageName)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            } else if (sid != null && profile != null) {
                                // V5-3: sohbet akışını araç ekranına taşı. AA yalnız aktif
                                // oturumu SIRASINDA gelen bildirimlerin geçmişini gösterir;
                                // konuşma geçmişle başlar ve her mesajda güncellenir.
                                val now = System.currentTimeMillis()
                                val history = chat.items.mapNotNull { item ->
                                    when (item) {
                                        is ChatItem.User -> com.hermes.mobile.data.CarConversation.Msg(
                                            true, item.text,
                                            com.hermes.mobile.data.CarConversation.timeOf(item.ts, now))
                                        is ChatItem.Assistant -> com.hermes.mobile.data.CarConversation.Msg(
                                            false, item.text,
                                            com.hermes.mobile.data.CarConversation.timeOf(item.ts, now))
                                        else -> null
                                    }
                                } + com.hermes.mobile.data.CarConversation.Msg(false,
                                    "Araç sohbeti hazır. Android Auto’daki Hermes mesajına sesle yanıt ver; aynı sohbetten devam edeceğim ve cevabımı EMA ile okuyacağım. EMA’yı durdurmak için Hermes konuşuyor bildirimini kullanabilirsin.",
                                    System.currentTimeMillis())
                                com.hermes.mobile.data.Notifier.carConversationStart(
                                    appContext,
                                    sessionId = sid,
                                    profileId = profile.id,
                                    title = chat.topic.ifBlank { "Hermes" },
                                    history = history,
                                )
                                android.widget.Toast.makeText(appContext,
                                    "Android Auto bağlıyken Hermes mesajına yanıt ver",
                                    android.widget.Toast.LENGTH_LONG).show()
                            }
                        },
                        onDictate = { if (onNeedMic()) chatViewModel.startDictation() },
                        onToggleHandsFree = {
                            // V3: kulaklık düğmesi Jarvis'i açar (Hermes beyni).
                            // Gemini Live (Google) yalnız "Sesli konuşma" kısayolunda.
                            if (onNeedMic()) jarvisOpen = true
                        },
                        onPickImage = onPickImage,
                        onPickFile = onPickFile,
                        onPickUyapFile = { uyapFilesPickerOpen = true },
                        onRemoveAttachment = chatViewModel::removeAttachment,
                        onOpenModelPicker = {
                            chatViewModel.loadModels()
                            modelSheet = true
                        },
                        onSuggestion = chatViewModel::send,
                        onApproval = { key, ok -> chatViewModel.answerApproval(key, ok) },
                        onOpenCommands = { commandSheet = true },
                        onOpenProfiles = {
                            viewModel.loadProfiles()
                            profileSheet = true
                        },
                        onOpenServers = { serversScreen = true },
                        // KALAN-2: ⋯ → Müdahale — çalışan ajana açık sohbetten
                        // talimat (session.steer / session.redirect).
                        onIntervene = chatViewModel::intervene,
                        onFork = chatViewModel::forkSession,
                        // Balona uzun basma → "Buna cevap verme" / "Ayrı dal aç"
                        // (Hermes'in kendi /steer ve /branch komutları; sohbeti
                        // kesmeden aynı hattan koşar).
                        onBubbleAction = { action, text ->
                            when (action) {
                                com.hermes.mobile.ui.BubbleAction.Answer ->
                                    chatViewModel.runSlash("/steer $text")
                                com.hermes.mobile.ui.BubbleAction.Branch ->
                                    chatViewModel.runSlash("/branch")
                                com.hermes.mobile.ui.BubbleAction.Speak -> Unit
                                // Kopyala balon içinde panoya yazılır; sohbet hattına düşmez.
                                com.hermes.mobile.ui.BubbleAction.Copy -> Unit
                            }
                        },
                        onOpenReasoning = {
                            reasoningSheet = true
                            // Sunucunun bildirdiği aktif çabayı öne al — panel
                            // yerel tahmin UYGULAMAZ (SAF), sunucu okuma belirler.
                            chatViewModel.refreshReasoning()
                        },
                        onReasoningLevel = { lvl ->
                            chatViewModel.setReasoningEffort(lvl) { accepted ->
                                if (accepted) viewModel.settingsStore.update { st -> st.copy(reasoningLevel = lvl) }
                            }
                        },
                        reasoningLevel = reasoningStatus.effort ?: settings.reasoningLevel,
                        showLiveThinking = settings.showLiveThinking,
                        onShowLiveThinking = { on ->
                            viewModel.settingsStore.update { st -> st.copy(showLiveThinking = on) }
                        },
                        activeProfileName = activeHermesProfile,
                        conversationNamespace = "${state.active?.id.orEmpty()}|${sessionProfile ?: selectedProfile ?: activeHermesProfile}",
                        readingEnabled = drawerState.isClosed && !modelSheet,
                        onRefreshSubagents = chatViewModel::refreshSubagents,
                        onOpenChildSession = { childSid ->
                            val parentSid = chat.sessionId ?: chat.storedSessionId.orEmpty()
                            if (parentSid.isNotBlank()) {
                                com.hermes.mobile.data.SubagentTreeStore.record(childSid, parentSid)
                            }
                            chatViewModel.openSessionWhenReady(childSid, "Alt görev · ${childSid.takeLast(6)}")
                        },
                        onOpenWebDashboard = {
                            appContext.startActivity(HermesWebAppActivity.intent(appContext,chat.storedSessionId ?: chat.sessionId))
                        },
                        queuedOutbox = queuedOutbox,
                        onRetryOutbox = chatViewModel::retryOutboxNow,
                        onClearOutbox = chatViewModel::clearSessionOutbox,
                        projectBreadcrumb = remember(chat.storedSessionId, chat.sessionId, activeNewChatTargetId, sessionProjectMap, projects, restById) {
                            val sid = chat.storedSessionId?.takeIf { it.isNotBlank() } ?: chat.sessionId
                            val sessCwd = sid?.let { restById[it]?.cwd }
                            ProjectRepository.breadcrumbFor(sid, sessionProjectMap, projects, sessCwd)?.formatted()
                                ?: ProjectRepository.breadcrumbForProject(activeNewChatTargetId, projects)?.formatted()
                        },
                        onAssignProject = {
                            val sid = chat.storedSessionId?.takeIf { it.isNotBlank() } ?: chat.sessionId
                            if (!sid.isNullOrBlank()) {
                                assignSessionDialog = sid to chat.topic.ifBlank { "Sohbet" }
                            } else {
                                projectEditorState = Triple(
                                    if (selectedDomain == PROJECT_DOMAIN_ALL) "Yazılım" else selectedDomain,
                                    null,
                                    null,
                                )
                            }
                        },
                        latencyMs = gwLatencyMs,
                        onReconnect = {
                            chatViewModel.onNetworkChanged(isCellularOnlyNetwork(appContext))
                            chatViewModel.reconnectIfFailed()
                            activeGw?.connect()
                        },
                        onOpenFile = onOpenFile,
                        savedPrompts = savedPrompts,
                        onSavePrompt = viewModel::kaydetPrompt,
                        onUpdatePrompt = viewModel::guncellePrompt,
                        onDeletePrompt = viewModel::silPrompt,
                        onImprovePrompt = chatViewModel::improvePrompt,
                        profiles = hermesProfiles,
                        selectedProfile = selectedProfile.orEmpty(),
                        currentProfile = sessionProfile,
                        onProfileChipClick = { name ->
                            chatViewModel.selectedProfileValue =
                                name.takeIf { it != com.hermes.mobile.ui.ROUTER_CHIP }
                        },
                        // Tur-11: bas-konuş kaydı + sesli okuma.
                        voice = voiceMsgState,
                        voiceSpeakLevel = voiceSpeakLevel,
                        voicePrefill = voicePrefillState,
                        onVoicePrefillConsumed = chatViewModel::consumeVoicePrefill,
                        onVoiceHoldStart = { onRunWithMic(chatViewModel::voiceHoldStart) },
                        onVoiceHoldRelease = chatViewModel::voiceHoldRelease,
                        onVoiceCancel = chatViewModel::voiceCancel,
                        // JARVIS-2 / v9 HOTFIX: ayrı Canlı Jarvis düğmesi + mikrofon izin kapısı.
                        onVoiceQuickTap = { onRunWithMic(chatViewModel::toggleJarvisLoop) },
                        jarvisLoopActive = jarvisLoopPhase.phase !=
                            com.hermes.mobile.data.JarvisLoopLogic.Phase.Off,
                        onSpeak = chatViewModel::speak,
                        // Tur-13: asistan şeridi — anahtarın tek kaynağı
                        // Ayarlar'daki değer; şerit onu yazar.
                        autoReadAssistant = settings.assistantAutoRead,
                        onToggleAssistantAutoRead = { v ->
                            viewModel.settingsStore.update { it.copy(assistantAutoRead = v) }
                        },
                        onExitAssistantMode = chatViewModel::exitAssistantMode,
                        // ☰ mevcut sohbetin üzerinde oturum çekmecesini açar.
                        onOpenDrawer = { drawerScope.launch { drawerState.open() } },
                        onBackToFeed = { showHome = true },
                        // Tur-19 FR-003: eşzamanlılık istatistik şeridi (composer üstü).
                        statusStrip = null,
                        )
                        }
                        }
                        }
                    }
                    Tab.Notifications -> NotificationsScreen(
                        notices = notices,
                        onRead = inbox::markRead,
                        onReadAll = { state.active?.id?.let { pid -> inbox.markKindsRead(pid, com.hermes.mobile.data.NoticeKind.ALL.toSet()) } },
                        onSettings = { tab = Tab.Settings },
                        mutedKinds = settings.mutedNoticeKinds,
                        onToggleMute = { kind ->
                            viewModel.settingsStore.update { st ->
                                st.copy(
                                    mutedNoticeKinds = if (kind in st.mutedNoticeKinds) st.mutedNoticeKinds - kind else st.mutedNoticeKinds + kind,
                                )
                            }
                        },
                        onDelete = { id -> inbox.remove(id) },
                        onOpen = { notice ->
                            notice.sessionId?.let { sid ->
                                val title = followingRowList.firstOrNull { it.dbId == sid || it.liveId == sid }?.title ?: notice.title
                                chatViewModel.openSessionWhenReady(sid, title, notice.profileId)
                            }
                            tab = Tab.Chat; showHome = false
                        },
                    )
                    Tab.Following -> FollowingScreen(
                        rows = followingRowList,
                        loading = state.loading && state.sessions.isEmpty(),
                        error = state.error ?: live.error,
                        onOpen = { row ->
                            chatViewModel.continueSession(
                                liveId = row.liveId.ifBlank { row.dbId },
                                dbId = row.dbId.ifBlank { row.liveId },
                                title = row.title,
                                initialModel = (restById[row.dbId] ?: restById[row.liveId])?.model,
                                initialTelemetry = resolveSessionTelemetry(row.dbId, row.liveId),
                            )
                            tab = Tab.Chat; showHome = false
                        },
                        onUnfollow = { row -> viewModel.toggleFollow(row.dbId.ifBlank { row.liveId }) },
                        onBrowse = { tab = Tab.Chat; showHome = false; drawerScope.launch { drawerState.open() } },
                        onRefresh = { viewModel.refreshAll(); liveViewModel.refresh(); chatViewModel.reconnectIfFailed() },
                        onSettings = { tab = Tab.Settings },
                    )
                    Tab.Panel -> PanelScreen(
                        state = panel,
                        onOpen = panelViewModel::open,
                        onClose = panelViewModel::close,
                        onRefresh = panelViewModel::refresh,
                        onBrowse = panelViewModel::browse,
                        onSelectLogFile = panelViewModel::selectLogFile,
                        onOpenFile = onOpenFile,
                        onToggleCron = panelViewModel::toggleCron,
                        onSetCronSchedule = panelViewModel::setCronSchedule,
                        onTriggerCron = panelViewModel::triggerCron,
                        sparkEnabled = settings.sparkEnabled,
                        statusContent = {
                            HomeScreen(
                                state = state,
                                onGatewayAction = viewModel::gatewayAction,
                                onSelectProfile = viewModel::selectProfile,
                                onSaveProfile = viewModel::saveProfile,
                                onDeleteProfile = viewModel::deleteProfile,
                                onRefresh = viewModel::refreshAll,
                            )
                        },
                        terminalContent = {
                            TerminalScreen(
                                lines = terminalLines,
                                busy = terminalBusy,
                                connected = chat.connection is com.hermes.mobile.data.ConnectionState.Open,
                                onRun = chatViewModel::runTerminal,
                                onClear = chatViewModel::clearTerminal,
                            )
                        },
                    )
                    Tab.Modules -> ModulesTab(
                        rows = followingRowList,
                        onOpenRow = { row ->
                            chatViewModel.continueSession(
                                liveId = row.liveId.ifBlank { row.dbId },
                                dbId = row.dbId.ifBlank { row.liveId },
                                title = row.title,
                                initialModel = (restById[row.dbId] ?: restById[row.liveId])?.model,
                                initialTelemetry = resolveSessionTelemetry(row.dbId, row.liveId),
                            )
                            tab = Tab.Chat; showHome = false
                        },
                        onToggleFollow = { row -> viewModel.toggleFollow(row.dbId.ifBlank { row.liveId }) },
                        onOpenFollowingTab = { tab = Tab.Following },
                        onOpenPanelTab = { tab = Tab.Panel },
                    )
                    Tab.Tasks -> com.hermes.mobile.ui.bots.BotWorkspaceScreen(onOpenSettings={tab=Tab.Settings},onOpenMola={molaGuide=true},profile=state.active,initialTab=6)
                    Tab.Phone -> {
                        if (phoneMacrosOpen) com.hermes.mobile.ui.MacrosScreen(onBack = { phoneMacrosOpen = false })
                        else Column(Modifier.fillMaxSize()) {
                            TextButton(onClick={phoneMacrosOpen=true},modifier=Modifier.fillMaxWidth()) { Text("Makrolar ve otomasyonlar") }
                            Box(Modifier.weight(1f)) { com.hermes.mobile.ui.bots.BotWorkspaceScreen(onOpenSettings={tab=Tab.Settings},onOpenMola={molaGuide=true},profile=state.active,initialTab=2) }
                        }
                    }
                    Tab.Bots -> com.hermes.mobile.ui.BotFrameworkScreen(onOpenSettings = { tab = Tab.Settings }, onOpenMola = { molaGuide = true }, profile = state.active,
                        hermesProfiles = hermesProfiles, onRefreshHermes = viewModel::loadProfiles,
                        onOpenHermes = { agent, session ->
                            if (session == null) { chatViewModel.selectedProfileValue = agent; chatViewModel.newSession() }
                            else chatViewModel.continueSession(
                                liveId = session.id,
                                dbId = session.id,
                                title = session.serverTitle ?: session.displayName ?: agent,
                                agentProfile = agent,
                                initialModel = session.model ?: restById[session.id]?.model,
                            )
                            tab = Tab.Chat; showHome = false
                        })
                    Tab.Settings -> SettingsScreen(
                        onOpenPanel = { tab = Tab.Panel },
                        onOpenMola = { molaGuide = true },
                        shizukuState = shizukuState,
                        onRequestShizuku = chatViewModel.shizuku::requestPermission,
                        onApprovalAnswer = { sessionId, key, approve, reason ->
                            // K18B-G3: merkezi onay kutusu → aynı /approve, /deny yolu.
                            chatViewModel.answerApproval(key, approve, reason, sessionId)
                        },
                        // K18B-G1: kalıcı bot kimlikleri — "bu botla devam et"
                        // aynı profil + modeli geri seçer ve yeni sohbet açar.
                        botRosterProfiles = hermesProfiles,
                        botRosterProviders = providers,
                        onBotContinue = { bot ->
                            val target =
                                com.hermes.mobile.data.BotRosterLogic.resumeTarget(bot)
                            chatViewModel.newSession()
                            chatViewModel.selectedProfileValue = target.profile
                            if (target.provider.isNotBlank() && target.model.isNotBlank()) {
                                chatViewModel.selectModel(target.provider, target.model)
                            }
                            tab = Tab.Chat
                            showHome = false
                        },
                        onBotModelsLoad = chatViewModel::loadModels,
                        settings = settings,
                        customThemes = customThemes,
                        // Tur-13: asistan rolü satırı — ölü değil, onResume'da
                        // ve sistem diyaloğu dönüşünde tazelenir.
                        assistantRole = assistantRoleState,
                        onMakeDefaultAssistant = onMakeDefaultAssistant,
                        // K22: kişisel veri yedeği — toplama ve uygulama aynı
                        // AppViewModel üzerinden; dosya G/Ç'si panelde (SAF).
                        onYedekTopla = viewModel::yedekVerisi,
                        onYedekUygula = viewModel::yedekUygula,
                        onUpdate = viewModel.settingsStore::update,
                        onSaveTheme = viewModel.settingsStore::saveTheme,
                        onDeleteTheme = viewModel.settingsStore::deleteTheme,
                        onImportTheme = viewModel.settingsStore::importTheme,
                        onExportTheme = viewModel.settingsStore::exportTheme,
                        activeProfile = state.active,
                        onOpenServers = { serversScreen = true },
                        // KALAN-4: Ayarlar→Profiller — sohbetin ⋯ menüsüyle aynı
                        // ProfileSheet (tek seçim yolu, iki giriş noktası).
                        onOpenProfiles = {
                            viewModel.loadProfiles()
                            profileSheet = true
                        },
                        activeHermesProfile = activeHermesProfile,
                        // Tur-11: ses hattı sağlık denemesi (GET /health).
                        // Tur-12: yapılandırılmış dönüş (motor motor durum) +
                        // canlı yenileme aynı yolu kullanır; "Isıt" ayrı akış.
                        onVoiceProbe = { chatViewModel.voiceProbe() },
                        onVoiceWarm = { engine -> chatViewModel.voiceWarm(engine) },
                        onVoiceWarmReset = { engine -> chatViewModel.voiceWarmReset(engine) },
                        voiceWarmState = voiceWarmState,
                        // Tur-21: yerel kadın sesi (indirme durumu + indirme/silme).
                        localTtsState = localTtsState,
                        onLocalTtsDownload = { chatViewModel.downloadLocalTts() },
                        onLocalTtsRefresh = { chatViewModel.refreshLocalTtsState() },
                        onLocalTtsDelete = { chatViewModel.deleteLocalTts() },
                        // Tur-21: sesli asistan yerel sağlık noktası.
                        onLocalHealthProbe = { chatViewModel.probeLocalHealth() },
                        localHealth = localHealthState,
                    )
                }
                } // Box(Modifier.weight(1f))
                } // Column(ControlHubBar + content)
            }

            projectEditorState?.let { (initialDom, parentProj, editingProj) ->
                ProjectEditorDialog(
                    initialDomain = initialDom,
                    parentProject = parentProj,
                    existing = editingProj,
                    onDismiss = { projectEditorState = null },
                    onRequestDelete = { target ->
                        projectEditorState = null
                        deleteProjectConfirm = target
                    },
                    onConfirm = { dom, parentId, name, desc, wsPath, model, prof, note ->
                        projectScope.launch {
                            if (editingProj != null) {
                                val res = projectRepo.updateProjectSynced(
                                    port = chatViewModel.projectsPort,
                                    projectId = editingProj.id,
                                    domain = dom,
                                    name = name,
                                    description = desc,
                                    defaultModel = model,
                                    defaultProfile = prof,
                                    systemNote = note,
                                    workspacePath = wsPath,
                                )
                                val msg = if (res.syncedToMac) "Proje güncellendi (Mac eşli ✓)"
                                else if (res.error != null) "Yerel güncellendi (Mac: ${res.error})"
                                else "Proje güncellendi"
                                android.widget.Toast.makeText(projectCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            } else if (parentId != null) {
                                val created = projectRepo.createSubProject(
                                    parentProjectId = parentId,
                                    name = name,
                                    description = desc,
                                    defaultModel = model,
                                    defaultProfile = prof,
                                    systemNote = note,
                                    workspacePath = wsPath,
                                )
                                selectedDomain = created.domain
                                selectedProjectId = created.id
                                android.widget.Toast.makeText(projectCtx, "Alt-proje oluşturuldu", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                val res = projectRepo.createProjectSynced(
                                    port = chatViewModel.projectsPort,
                                    domain = dom,
                                    name = name,
                                    description = desc,
                                    defaultModel = model,
                                    defaultProfile = prof,
                                    systemNote = note,
                                    workspacePath = wsPath,
                                )
                                res.project?.let { created ->
                                    selectedDomain = created.domain
                                    selectedProjectId = created.id
                                }
                                val msg = if (res.syncedToMac) "Proje oluşturuldu (Hermes Mac eşli ✓)"
                                else "Proje yerelde oluşturuldu (Mac bağlanınca eşitlenecek)"
                                android.widget.Toast.makeText(projectCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        projectEditorState = null
                    },
                )
            }

            deleteProjectConfirm?.let { target ->
                ProjectDeleteConfirmDialog(
                    project = target,
                    onDismiss = { deleteProjectConfirm = null },
                    onConfirmDelete = {
                        projectScope.launch {
                            if (selectedProjectId == target.id) selectedProjectId = null
                            val res = projectRepo.deleteProjectSynced(chatViewModel.projectsPort, target.id)
                            val msg = if (res.syncedToMac) "\"${target.name}\" telefon ve Mac'ten silindi"
                            else "\"${target.name}\" silindi"
                            android.widget.Toast.makeText(projectCtx, msg, android.widget.Toast.LENGTH_SHORT).show()
                        }
                        deleteProjectConfirm = null
                    },
                )
            }

            assignSessionDialog?.let { (sid, title) ->
                com.hermes.mobile.ui.QuickAssignProjectDialog(
                    titleSummary = title,
                    sessionCount = 1,
                    projects = projects,
                    currentProjectId = sessionProjectMap[sid],
                    onAssign = { pid ->
                        projectScope.launch {
                            if (pid == null) projectRepo.unassignSession(sid)
                            else projectRepo.assignSession(sid, pid)
                            chatViewModel.syncProjectMembershipToGateway(sid, pid)
                        }
                        assignSessionDialog = null
                    },
                    onCreateNewProject = { dom ->
                        assignSessionDialog = null
                        projectEditorState = Triple(dom, null, null)
                    },
                    onCreateSubProject = { rootProj ->
                        assignSessionDialog = null
                        projectEditorState = Triple(rootProj.domain, rootProj, null)
                    },
                    onDismiss = { assignSessionDialog = null },
                )
            }

            // Tur-2 K3(a): "sik sik kapaniyor" artik sessiz değil — çökme
            // izinden sonraki ilk açılışta kullanıcı ne olduğunu GÖRÜR
            // ("uygulama çöktü" yerine gorunur hata; FR-003).
            CrashRecoveryBanner()
        }
        } // ModalNavigationDrawer (tur-16)


        if (profileSheet) {
            val profilesError by viewModel.profilesError.collectAsStateWithLifecycle()
            ProfileSheet(
                profiles = hermesProfiles,
                activeName = activeHermesProfile,
                loading = profilesLoading,
                error = profilesError,
                onRetry = viewModel::loadProfiles,
                onSelect = { p ->
                    viewModel.selectHermesProfile(p.name) { name ->
                        // Yeni oturumlar bu profilin evinde açılsın; mevcut
                        // oturum eski profilde kalır, o yüzden sıfırlanır.
                        chatViewModel.activeProfile = name
                        chatViewModel.newSession()
                    }
                    profileSheet = false
                },
                onDismiss = { profileSheet = false },
            )
        }

        if (jarvisOpen) {
            val jst by jarvis.state.collectAsStateWithLifecycle()
            BackHandler { jarvisOpen = false }
            com.hermes.mobile.ui.JarvisOverlay(
                state = jst,
                onMic = jarvis::tapMic,
                onClose = { jarvisOpen = false },
                onNewTopic = jarvis::newTopic,
                onOpenChat = {
                    jarvisOpen = false
                    jarvis.lastSessionId?.let { sid ->
                        chatViewModel.openSessionWhenReady(sid, "Jarvis")
                        tab = Tab.Chat
                        showHome = false
                    }
                },
                onAsk = jarvis::ask,
                onCardBounds = { _, _, _, _ -> },
            )
        }
        if (voiceSheet) {
            LiveVoiceSheet(
                state = voice,
                camera = camera,
                onStart = voiceViewModel::start,
                onStop = voiceViewModel::stop,
                onDismiss = { voiceSheet = false },
                onOpenCamera = { voiceSheet = false; cameraFullScreen = true },
                onNeedCameraPermission = onNeedCamera,
                onCycleRoute = voiceViewModel::cycleAudioRoute,
                onStartDriving = {
                    onNeedNotification()
                    voiceSheet = false
                    voiceViewModel.startDriving()
                },
                // Tur-13: "Yerel (Kahya)" seçildi — Gemini Live oturumu kapanır,
                // asistan modu (yerel hat) açılır. İki motor birlikte çalışmaz.
                onUseLocal = {
                    voiceViewModel.stop()
                    voiceSheet = false
                    tab = Tab.Chat
                    onEnterAssistantMode()
                },
            )
        }

        if (uyapFilesPickerOpen) {
            com.hermes.mobile.ui.UyapFilesPickerDialog(
                onAttachStagedFiles = { loaded, note ->
                    chatViewModel.attachStagedItems(loaded)
                    if (note.isNotBlank()) {
                        android.widget.Toast.makeText(
                            appContext,
                            "$note (${loaded.size} dosya eklendi)",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    uyapFilesPickerOpen = false
                },
                onDismiss = { uyapFilesPickerOpen = false },
            )
        }

        if (commandSheet) {
            CommandPalette(
                onRun = chatViewModel::runSlash,
                onDismiss = { commandSheet = false },
            )
        }

        // ── JARVIS-2 (tur24): TAM EKRAN Jarvis modu ──────────────────
        // En üst overlay (son çizilen + en son BackHandler = en yüksek öncelik).
        if (jarvisMode) {
            // Geri = modu kapat (görev 2): mikrofon + altyazı + ekran birlikte iner.
            BackHandler(enabled = true) { chatViewModel.closeJarvisMode() }
            JarvisScreen(
                phase = jarvisLoopPhase.phase,
                level = jarvisSpeakLevel,
                captions = jarvisCaptions,
                langT = { tr, _ -> tr },
                onStop = chatViewModel::closeJarvisMode,
            )
        }

        if (modelSheet) {
            ModelPickerSheet(
                providers = providers,
                currentModel = chat.currentModel,
                currentProvider = chat.currentProvider,
                loading = modelsLoading,
                error = modelsError,
                selecting = modelSelecting,
                onRefresh = { chatViewModel.loadModels(force = true) },
                brokenModels = settings.brokenModels,
                hiddenModels = settings.hiddenModels,
                pinnedModels = settings.pinnedModels,
                modelUsage = settings.modelUsage,
                showBroken = settings.showBrokenModels,
                onTogglePin = { key ->
                    viewModel.settingsStore.update { st ->
                        st.copy(
                            pinnedModels = if (key in st.pinnedModels)
                                st.pinnedModels - key else st.pinnedModels + key
                        )
                    }
                },
                onToggleHidden = { key ->
                    viewModel.settingsStore.update { st ->
                        // Elle geri getirmek otomatik "bozuk" damgasını da siler:
                        // kullanıcı "bu çalışıyor" diyorsa ona güveniyoruz.
                        if (key in st.hiddenModels || key in st.brokenModels)
                            st.copy(
                                hiddenModels = st.hiddenModels - key,
                                brokenModels = st.brokenModels - key,
                            )
                        else st.copy(hiddenModels = st.hiddenModels + key)
                    }
                },
                onToggleShowBroken = {
                    viewModel.settingsStore.update {
                        it.copy(showBrokenModels = !it.showBrokenModels)
                    }
                },
                // V5-2: son kullanılanlar — sıralı liste (son seçim başta, en fazla 5).
                recentModels = settings.recentModels,
                currentThink = reasoningStatus.effort ?: settings.reasoningLevel,
                onThinkChosen = { level ->
                    chatViewModel.setReasoningEffort(level) { accepted ->
                        if (accepted) viewModel.settingsStore.update { st -> st.copy(reasoningLevel = level) }
                    }
                },
                onSelect = { provider, model, persist, think ->
                    chatViewModel.selectModel(provider, model, persist, think) { accepted ->
                        if (accepted) {
                            viewModel.settingsStore.update { st ->
                                val key = "$provider/$model"
                                st.copy(
                                    modelUsage = st.modelUsage + (key to (st.modelUsage[key] ?: 0) + 1),
                                    recentModels = (listOf(key) + st.recentModels.filterNot { it == key }).take(5),
                                    reasoningLevel = think ?: st.reasoningLevel,
                                )
                            }
                            modelSheet = false
                        }
                    }
                },
                onDismiss = { modelSheet = false },
            )
        }
    }
    } // Adaptive navigation row
}

/**
 * Tur-2 K3(a): çökme kurtarma şeridi. Süreç çökmeyle öldüğünde bellek
 * gider — kalıcı iz diag.log'dadır ve [CrashGuard.recoverFromDiagLog] onu
 * açılışta [CrashGuard.lastCrash]'e yükler. Kullanıcı "neden kapandı"
 * sorusunu tahmin etmek yerine görür; dokununca şerit kapanır.
 */
@Composable
private fun CrashRecoveryBanner() {
    // lastCrash @Volatile — recomposition'ı StateFlow akışıyla tetiklemeyi
    // ucuz tutmak için tek seferlik remember yeter: açılışta bir kez okunur.
    var visible by remember { mutableStateOf(CrashGuard.lastCrash != null) }
    val text = CrashGuard.lastCrash
    if (!visible || text == null) return
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxWidth()
            .background(HermesColors.Danger.copy(alpha = 0.92f))
            .clickable {
                CrashGuard.dismissRecovered()
                visible = false
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "⚠ $text",
            color = androidx.compose.ui.graphics.Color.White,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Kontrol sekmesi üst şeridi (v9 4 sekmeli kabuk):
 * Alt bar 4 temiz sekmeye inerken Ayarlar, Görevler, Telefon, Pano, Bildirimler,
 * Takip ve Web arayüzünün tamamı tek dokunuşla erişilebilir kalır.
 */
@Composable
private fun ControlHubBar(
    active: Tab,
    unreadNotifications: Int,
    onSelect: (Tab) -> Unit,
    onOpenWeb: () -> Unit,
) {
    val entries = listOf(
        Tab.Settings,
        Tab.Tasks,
        Tab.Phone,
        Tab.Panel,
        Tab.Notifications,
        Tab.Following,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(HermesColors.Surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { entry ->
            val selected = active == entry
            val badge = if (entry == Tab.Notifications && unreadNotifications > 0) " ($unreadNotifications)" else ""
            Surface(
                onClick = { onSelect(entry) },
                shape = RoundedCornerShape(18.dp),
                color = if (selected) HermesColors.Midground else HermesColors.SurfaceCard,
                modifier = Modifier.border(
                    1.dp,
                    if (selected) HermesColors.Midground else HermesColors.Border,
                    RoundedCornerShape(18.dp),
                ),
            ) {
                Text(
                    text = entry.label() + badge,
                    color = if (selected) HermesColors.OnAccent else HermesColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Surface(
            onClick = onOpenWeb,
            shape = RoundedCornerShape(18.dp),
            color = HermesColors.SurfaceDim,
            modifier = Modifier.border(1.dp, HermesColors.Border, RoundedCornerShape(18.dp)),
        ) {
            Text(
                text = "Web ↗",
                color = HermesColors.Midground,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

internal fun isCellularOnlyNetwork(context: android.content.Context): Boolean = runCatching {
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    val hasWifiOrVpnOrEth = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ||
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    val hasCellular = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
    hasCellular && !hasWifiOrVpnOrEth
}.getOrDefault(false)
