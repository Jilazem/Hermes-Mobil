package com.hermes.mobile.data

/**
 * Paylaşım akışının YÜKLEME KARARI ve VEKİL EL SIKIŞMASI sözleşmesi (saf).
 *
 * Kod denetimi HIGH-2: hedef kararı (resolveShareTarget) saf test edilirken
 * "dosya gerçekten yüklenecek mi, hangi yoldan, temizlik kimin işi" kararı
 * UI içine dağılmıştı; bu yüzden HIGH-1 (dosya sessizce kayboluyor) yeşil
 * testlerin altında yaşadı. Bu dosya o boşluğu kapatır: niyet → yükleme
 * planı kararı burada, UI/ViewModel yalnız planı UYGULAR.
 *
 * Akış sözleşmesi (HIGH-1 teli):
 *  1. ShareProxyActivity EXTRA_STREAM'ı cacheDir/share_inbox'a AKIŞ kopyalar
 *     (büyük dosyada readBytes OOM olmasın — denetmen önerisi #5),
 *  2. kopyanın mutlak yolunu EXTRA_STAGED_FILE ile MainActivity'e taşır,
 *  3. kullanıcı hedefi seçince consumePendingShare planı uygular:
 *     Upload → attachShareFile → HermesClient.uploadManagedFile(File) →
 *     POST /api/files/upload-stream → staging kopyası SİLİNİR,
 *     Unreadable → staging temizliği + DiagLog uyarısı (sessiz kayıp yok),
 *     None → dosya yok; elle temizlense de plan çift emniyet taşır.
 */
sealed interface ShareUploadPlan {
    /** Dosya parçası yok (ya da boş paylaşım): yüklenecek bir şey yok. */
    data object None : ShareUploadPlan

    /**
     * Kopya staging'de okunabilir durumda: seçilen hedefte gerçek yükleme
     * yapılacak. [name] sunucuya gidecek dosya adı, [sizeBytes] boyut ipucu
     * (DiagLog izi için).
     */
    data class Upload(
        val stagedPath: String,
        val name: String,
        val sizeBytes: Long,
    ) : ShareUploadPlan

    /**
     * Dosya vardı ama okunamadı (içerik sağlayıcı kapandı / kopya bozuk):
     * YÜKLEME YOK — ama sessiz kayıp da yok; çağıran DiagLog'a yazar ve
     * [cleanupPaths]'i siler. [stagedPaths] silinecek yarım kopyalar.
     */
    data class Unreadable(
        val name: String,
        val stagedPaths: List<String> = emptyList(),
    ) : ShareUploadPlan
}

/** Planın silmesi gereken staging yolları (cache birikmesin — denetmen #1). */
fun ShareUploadPlan.cleanupPaths(): List<String> = when (this) {
    is ShareUploadPlan.Upload -> listOf(stagedPath)
    is ShareUploadPlan.Unreadable -> stagedPaths
    ShareUploadPlan.None -> emptyList()
}

/**
 * Yükleme kararını üretir (saf, JVM'de test edilir).
 *
 * @param stagedPath  vekilin staging kopyasının yolu; null = kopya yok
 * @param fileNote    "ad (boyut)" etiketi; null/boş = dosya paylaşımı yok
 * @param readable    kopya gerçekten açılabilir mi (vekilde doğrulanır)
 */
fun planShareUpload(
    stagedPath: String?,
    fileNote: String?,
    readable: Boolean = true,
): ShareUploadPlan {
    val hasFile = !fileNote.isNullOrBlank()
    if (!hasFile) return ShareUploadPlan.None
    val name = fileNote.substringBeforeLast(" (").ifBlank { "paylasilan-dosya" }
    if (stagedPath != null && readable) {
        return ShareUploadPlan.Upload(stagedPath = stagedPath, name = name, sizeBytes = -1)
    }
    return ShareUploadPlan.Unreadable(name, stagedPaths = listOfNotNull(stagedPath))
}

/**
 * consume/cancel PAYLASIM KAPANIŞ ADIMININ SAF SONUCU (denetmen YENI-1 test
 * borcu kapanışı): VM yalnız bu sonucu UYGULAR; kararın tamamı burada, JVM
 * testinde kanıtlanır.
 *
 * İKİ çağrı yolu vardır ve SEMANTİKLERİ FARKLIDIR:
 *  - consumePendingShare: kullanıcı hedefi ONAYLADI → applyUpload=true;
 *    Upload planı gerçek yükleme üretir.
 *  - cancelPendingShare: kullanıcı İPTAL ETTİ (Vazgeç / Geri tuşu) →
 *    applyUpload=false; Upload planı ASLA yükleme üretmez, yalnız kopya
 *    silinir ve taslağa hiçbir şey yazılmaz.
 *
 * Eski hata buydu: iptal yolu consume'u çağırıyordu da "Vazgeç" dosyayı
 * sunucuya yüklüyordu (kullanıcı onayı ihlali — denetmen YENI-1).
 */
data class SettleOutcome(
    /** Yüklenmesi gereken dosya (yalnız hedef-onayı + Upload planı). */
    val attachName: String?,
    /** Görünür uyarı vakası: "unreadable" | "not_connected" | null. */
    val warnCase: String?,
    /** Silinecek staging yolları (her vakada). */
    val cleanupPaths: List<String>,
    /** Taslağa düşecek metin — YALNIZ onay yolunda, iptalde null. */
    val draftText: String?,
)

/**
 * Paylaşım kapanışı saf kararı. İki yol:
 *  - applyUpload=true (consume): onay → Upload planı yüklenir, metin düşer;
 *    Unreadable → "unreadable" uyarısı + temizlik.
 *  - applyUpload=false (cancel/Vazgeç/Geri): YÜKLEME YOK, metin DÜŞMEZ;
 *    Unreadable olsa bile sessizce temizlenir (kullanıcı zaten vazgeçti),
 *    yalnız staging dosyaları silinir.
 */
fun settleShare(
    plan: ShareUploadPlan,
    text: String?,
    applyUpload: Boolean,
    profilePresent: Boolean,
): SettleOutcome = when {
    // İptal: hiçbir şey yüklenmez/yazılmaz; yalnız kopyalar silinir.
    !applyUpload -> SettleOutcome(null, null, plan.cleanupPaths(), null)
    plan is ShareUploadPlan.Unreadable ->
        SettleOutcome(null, "unreadable", plan.cleanupPaths(), text)
    // Profil yok: yüklenemez — görünür uyarı + kopya silinir, metin düşer.
    plan is ShareUploadPlan.Upload && !profilePresent ->
        SettleOutcome(null, "not_connected", plan.cleanupPaths(), text)
    plan is ShareUploadPlan.Upload ->
        SettleOutcome(plan.name, null, emptyList(), text)
    else -> SettleOutcome(null, null, plan.cleanupPaths(), text)
}

/**
 * Çoklu dosya ve "Birlikte Aç" (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW`)
 * akışında diskte hazırlanmış her bir ek dosyanın doğrulanmış üst verisi.
 */
data class StagedIncomingItem(
    val stagedPath: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isVisionImage: Boolean = false,
    val contextHint: String? = null,
)

/**
 * Süreç içi tek kullanımlık çoklu dosya paylaşım taşıyıcısı.
 * Intent Bundle boyut sınırına (TransactionTooLargeException) takılmadan 1..30 dosyanın
 * tüm üst verisini `ShareProxyActivity` → `MainActivity`'ye güvenli nonce ile taşır.
 */
object ShareBatchHandoff {
    private val rng = java.security.SecureRandom()
    private val pending = java.util.concurrent.ConcurrentHashMap<String, List<StagedIncomingItem>>()

    fun issue(items: List<StagedIncomingItem>): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val id = bytes.joinToString("") { "%02x".format(it) }
        pending[id] = items
        return id
    }

    fun consume(batchId: String?): List<StagedIncomingItem>? {
        if (batchId.isNullOrBlank()) return null
        return pending.remove(batchId)
    }

    internal fun clearForTests() {
        pending.clear()
    }
}

/** Vekil → MainActivity niyet el sıkışması: ekstrap anahtarlarının TEK kaynağı. */
object ShareHandoff {
    const val EXTRA_IS_SHARE = "hermes_is_share"
    const val EXTRA_SHARED_TEXT = "hermes_shared_text"
    const val EXTRA_SHARED_FILE = "hermes_shared_file"
    const val EXTRA_SHARE_TOKEN = "hermes_share_token"
    const val EXTRA_STAGED_FILE = "hermes_staged_file"
    const val EXTRA_SHARE_BATCH_ID = "hermes_share_batch_id"

    /**
     * Süreç-ömrü singleton gizli (denetmen3 fast-follow: nonce self-asserted
     * ORTA bulgusu). Vekil EXTRA_SHARE_TOKEN olarak BU secret'i koyar;
     * MainActivity `token == secret` karşılaştırır. Dış uygulama süreç belleğini
     * okuyamaz → uydurma token'la handoff taklidi kapanır (eskiden yalnız
     * bos-olmayan token yetiyordu — "bilemez" iddiası yanlıştı).
     */
    val secret: String = java.util.UUID.randomUUID().toString()

    /**
     * Handoff ancak vekilin bastığı gerçek secret ile kabul edilir
     * (denetmen önerisi #3'ün gerçek karşılığı — sembolik değil).
     */
    fun accepted(isShare: Boolean, token: String?): Boolean =
        isShare && token != null && token == secret

    /** Sözleşme haritası: vekilin koyacağı anahtarlar (test referansı). */
    val contractKeys: Set<String> = setOf(
        EXTRA_IS_SHARE, EXTRA_SHARED_TEXT, EXTRA_SHARED_FILE,
        EXTRA_SHARE_TOKEN, EXTRA_STAGED_FILE, EXTRA_SHARE_BATCH_ID,
    )
}
