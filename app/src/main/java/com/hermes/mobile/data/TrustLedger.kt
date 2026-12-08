package com.hermes.mobile.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/** Defterdeki tek kayıt. */
@Serializable
data class TrustLedgerEntry(
    val prevHash: String,
    val timestampMs: Long,
    val actor: String,
    val action: String,
    val target: String,
    val decision: String,
    val entryHash: String,
)

/** Zincir doğrulama sonucu. */
data class ChainVerificationResult(
    val valid: Boolean,
    /** Bozuk satırın index'i (0 tabanlı); zincir sağlamsa null. */
    val brokenIndex: Int? = null,
    /** Kontrol edilen kayıt sayısı. */
    val entriesChecked: Int = 0,
    /** Geçersizse insan okunur sebep. */
    val reason: String? = null,
)

/**
 * Append-only, SHA-256 hash zincirli yerel denetim defteri.
 *
 * Her kayıt: `prevHash + timestampMs + actor + action + target + decision`
 * → `entryHash`. Zincirin ilk halkası [GENESIS_HASH]'e bağlanır.
 *
 * Android'den bağımsız saf JVM sınıfıdır: `File` verilirse JSONL dosyasına
 * kalıcı yazılır (append), verilmezse yalnız bellek üzerinde çalışır ve birim
 * testlerde dosya sistemi gerekmez.
 */
class TrustLedger(private val file: File? = null) {

    private val lock = Any()
    private val entries = mutableListOf<TrustLedgerEntry>()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        if (file != null && file.exists()) {
            loadFromFileLocked()
        }
    }

    /** Defterdeki kayıtların anlık görüntüsü (değiştirilemez kopya). */
    fun entries(): List<TrustLedgerEntry> = synchronized(lock) { entries.toList() }

    /** Kayıt sayısını döner. */
    fun size(): Int = synchronized(lock) { entryCountLocked() }

    /**
     * Yeni kayıt ekler ve entryHash'i hesaplayıp deftere yazar.
     * `decision` çağıranın verdiği karar metnidir (ör. "ALLOW", "BLOCK: ...").
     */
    fun record(
        actor: String,
        action: String,
        target: String,
        decision: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): TrustLedgerEntry = synchronized(lock) {
        val prev = entries.lastOrNull()?.entryHash ?: GENESIS_HASH
        val hash = computeEntryHash(prev, timestampMs, actor, action, target, decision)
        val entry = TrustLedgerEntry(
            prevHash = prev,
            timestampMs = timestampMs,
            actor = actor,
            action = action,
            target = target,
            decision = decision,
            entryHash = hash,
        )
        entries.add(entry)
        if (file != null) {
            file.parentFile?.mkdirs()
            file.appendText(json.encodeToString(TrustLedgerEntry.serializer(), entry) + "\n")
        }
        entry
    }

    /**
     * Zinciri doğrular.
     *
     * `File` ile kurulmuşsa dosya içeriği, aksi halde bellek okunur.
     * Herhangi bir satır değiştirilirse (entryHash uyuşmaz) ya da aradan bir
     * satır silinirse (prevHash zinciri kopar) `valid = false` ve bozuk
     * index döner.
     */
    fun verifyChain(): ChainVerificationResult = synchronized(lock) {
        val source: List<TrustLedgerEntry> =
            if (file != null && file.exists()) readEntriesFromFileLocked() else entries.toList()

        var prev = GENESIS_HASH
        for ((index, entry) in source.withIndex()) {
            if (entry.prevHash != prev) {
                return ChainVerificationResult(
                    valid = false,
                    brokenIndex = index,
                    entriesChecked = index,
                    reason = "prevHash zinciri kopuk (index $index): beklenen $prev, bulunan ${entry.prevHash}",
                )
            }
            val expected = computeEntryHash(
                entry.prevHash,
                entry.timestampMs,
                entry.actor,
                entry.action,
                entry.target,
                entry.decision,
            )
            if (expected != entry.entryHash) {
                return ChainVerificationResult(
                    valid = false,
                    brokenIndex = index,
                    entriesChecked = index,
                    reason = "entryHash doğrulaması başarısız (index $index): satır değiştirilmiş olabilir",
                )
            }
            prev = entry.entryHash
        }
        ChainVerificationResult(valid = true, brokenIndex = null, entriesChecked = source.size)
    }

    private fun entryCountLocked(): Int =
        if (file != null && file.exists()) readEntriesFromFileLocked().size else entries.size

    private fun loadFromFileLocked() {
        entries.clear()
        entries.addAll(readEntriesFromFileLocked())
    }

    private fun readEntriesFromFileLocked(): List<TrustLedgerEntry> {
        if (file == null || !file.exists()) return emptyList()
        val result = mutableListOf<TrustLedgerEntry>()
        file.readLines().forEachIndexed { lineIndex, raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEachIndexed
            try {
                result.add(json.decodeFromString(TrustLedgerEntry.serializer(), line))
            } catch (e: Exception) {
                // Bozuk JSON satırı doğrulamada yakalanabilsin diye yer tutucu üret:
                // hash doğrulaması zaten başarısız olacaktır.
                result.add(
                    TrustLedgerEntry(
                        prevHash = "PARSE_ERROR_LINE_${lineIndex + 1}",
                        timestampMs = -1L,
                        actor = "PARSE_ERROR",
                        action = "PARSE_ERROR",
                        target = "PARSE_ERROR",
                        decision = line.take(200),
                        entryHash = "PARSE_ERROR_${lineIndex + 1}",
                    ),
                )
            }
        }
        return result
    }

    companion object {
        /** Zincirin ilk halkasının bağlandığı sabit genesis hash. */
        const val GENESIS_HASH: String =
            "0000000000000000000000000000000000000000000000000000000000000000"

        /** Tek kanonik serileştirme: alanlar `|` ile birleştirilir. */
        fun canonicalPayload(
            prevHash: String,
            timestampMs: Long,
            actor: String,
            action: String,
            target: String,
            decision: String,
        ): String = "$prevHash|$timestampMs|$actor|$action|$target|$decision"

        fun computeEntryHash(
            prevHash: String,
            timestampMs: Long,
            actor: String,
            action: String,
            target: String,
            decision: String,
        ): String = sha256Hex(canonicalPayload(prevHash, timestampMs, actor, action, target, decision))

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
