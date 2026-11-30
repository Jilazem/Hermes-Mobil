package com.hermes.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hermes.mobile.ui.theme.HermesColors
import com.hermes.mobile.ui.theme.MonoTextStyle

/**
 * Ajan çıktısında geçen dosya yollarını bulup indirilebilir bağlantıya çevirir.
 *
 * Hermes rapor/döküman ürettiğinde yanıtın içinde mutlak yolu yazıyor
 * (`/media/user/EX/GDrive/...`). Masaüstü sürümde bu tıklanabilir; mobilde
 * düz metin olarak kalıyordu ve dosyaya ulaşmanın yolu yoktu.
 *
 * İndirme artık UYGULAMA İÇİNDE yapılır (iş #1021 B2): kimlik
 * `Authorization: *** başlığında taşınır —
 * [com.hermes.mobile.data.ServerFileDownload]. Dosya telefona iner,
 * FileProvider ile açılır; token istek satırına, harici tarayıcıya ve
 * erişim kayıtlarına yazılmaz.
 *
 * ⚠️ Yol tamamen kodlanmalı (`/` → `%2F`); yarım kodlanmış yol 404 dönüyor.
 */
private val FILE_PATH_REGEX = Regex(
    // Mutlak POSIX yolu; sonunda tanıdık bir belge uzantısı olanlar.
    """(/(?:[\w.\-+@ğüşıöçĞÜŞİÖÇ]+/)+[\w.\-+@ğüşıöçĞÜŞİÖÇ ]+\.""" +
        """(?:md|txt|pdf|docx?|xlsx?|csv|json|ya?ml|html?|png|jpe?g|zip|udf|pptx?))"""
)

data class FileRef(
    val path: String,
    /**
     * Set when the "path" was really the tail of a web link the agent wrote (e.g. a
     * `https://host/dl/<id>/rapor.udf?indir=1` share link). Such a file is opened through that
     * link; asking the server's file endpoint for `/dl/<id>/rapor.udf` only ever gave 404.
     */
    val url: String? = null,
) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/').substringAfterLast('/')
    val extension: String get() = name.substringAfterLast('.', "").uppercase()
}

/**
 * Metindeki dosya yollarını çıkarır.
 *
 * Aynı dosya bir yanıtta birden çok geçebiliyor (önce "yazıyorum", sonra
 * "yazıldı"); tekrarlar eleniyor.
 */
fun extractFileRefs(text: String): List<FileRef> =
    FILE_PATH_REGEX.findAll(text)
        .mapNotNull { m ->
            val before = text.getOrNull(m.range.first - 1)
            // A real absolute path starts the text or follows a space/quote/bracket. Anything else
            // (a host, a dot, a letter) means the match sits inside a URL or a relative path.
            if (before == null || before.isWhitespace() || before in "`'\"(<[:") {
                if (before == ':') enclosingUrl(text, m.range.first)?.let { url -> FileRef(m.value.trim(), url) } ?: FileRef(m.value.trim())
                else FileRef(m.value.trim())
            } else enclosingUrl(text, m.range.first)?.let { url -> FileRef(m.value.trim(), url) }
        }
        .distinctBy { it.url ?: it.path }
        .take(8)
        .toList()

/** The http(s) link that contains [index], trailing punctuation removed, or null. */
internal fun enclosingUrl(text: String, index: Int): String? =
    Regex("""https?://[^\s<>"'`)\]]+""").findAll(text)
        .firstOrNull { index in it.range }
        ?.value?.trimEnd('.', ',', ';', ':', '!', '?')

/** İndirilecek adres — YALNIZ yol; token burada YOK (iş #1021 B2). */
fun downloadUrl(baseUrl: String, path: String): String {
    val encodedPath = java.net.URLEncoder.encode(path, "UTF-8")
    return "${baseUrl.trimEnd('/')}/api/files/download?path=$encodedPath"
}

/** Bir yanıtın altına düşen dosya kartları. */
@Composable
fun FileRefRow(refs: List<FileRef>, onOpen: (FileRef) -> Unit) {
    if (refs.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        refs.forEach { ref ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(HermesColors.SurfaceDim, MaterialTheme.shapes.medium)
                    .border(1.dp, HermesColors.BorderStrong, MaterialTheme.shapes.medium)
                    .clickable { onOpen(ref) }
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = HermesColors.Midground,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        ref.name,
                        color = HermesColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            ref.extension.takeIf { it.isNotBlank() },
                            ref.folder.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        style = MonoTextStyle,
                        color = HermesColors.TextFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Download,
                    contentDescription = S.t2("Aç / indir", "Open / download"),
                    tint = HermesColors.TextMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}
