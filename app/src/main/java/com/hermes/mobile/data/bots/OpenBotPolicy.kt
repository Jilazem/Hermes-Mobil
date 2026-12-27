package com.hermes.mobile.data.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Veri tabanlı, ağ çağrısı öncesi politika ve geri alınabilirlik kapısı.
 *
 * İlke (`avenox-hermes-notlari` MIT deseninden):
 * 1. Temel eksen: "Bu iş geri alınabilir mi?" — gri bölge geri alınamaz tarafa yazılır.
 * 2. Reddin ağ çağrısından ÖNCE verilmesi (sonradan temizlik değil).
 * 3. Sessizlik = red; tekil onay başka bağlama taşınmaz.
 */
object OpenBotPolicy {
    const val MODE_ASK_FIRST = "ask_first"
    const val MODE_WORKSPACE = "workspace"
    const val MODE_FULL = "full"

    enum class Reversibility {
        /** Salt okuma, arama, hesaplama, yerel taslak kaydı. */
        Reversible,
        /** Kalıcı yerel hafıza değişikliği, etkileşimli tarayıcı tıklama/yazma, alt bot delegasyonu. */
        GrayArea,
        /** Bilgisayar kabuk komutu, yıkıcı işlem, dış dünyaya etki eden mobil eylem. */
        Irreversible,
    }

    sealed interface Decision {
        data object Allow : Decision
        data class Deny(val reason: String) : Decision
        data class RequireApproval(val summary: String) : Decision
    }

    private val DESTRUCTIVE_SHELL_RX = Regex(
        """(?i)\b(rm\s+-rf|rmdir\s+/s|format\s+[a-z]:|diskpart|shutdown|restart-computer|del\s+/[fsq]|remove-item\s+.*-recurse|hermes\s+update|hermes\s+pm\s+install|hermes\s+plugins\s+(enable|disable)|setup-hermes\.sh|run_tests\.sh)\b""",
    )

    fun normalizeMode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        MODE_ASK_FIRST -> MODE_ASK_FIRST
        MODE_FULL -> MODE_FULL
        else -> MODE_WORKSPACE
    }

    fun modeTitle(mode: String?): String = when (normalizeMode(mode)) {
        MODE_ASK_FIRST -> "Önce Sor"
        MODE_FULL -> "Tam Otonom"
        else -> "Çalışma Alanı"
    }

    data class MasterGrantBounds(
        val permissionMode: String,
        val phoneUseAllowed: Boolean,
        val notes: List<String>,
    )

    /**
     * Başmimar (Master Bot) başka bir botu oluştururken veya yetkilendirirken uygulanan güvenlik tavanı:
     * - Hiçbir bot kendiliğinden ikinci bir `isMaster=true` yaratamaz.
     * - `phoneUse=true` (telefon ekran otomasyonu) dış veri / prompt-injection ile sessizce açılamaz;
     *   yalnız kullanıcının Bot Düzenle ekranındaki açık anahtarıyla etkinleştirilir.
     * - `MODE_FULL` kademesi yalnız Başmimar'ın kendisi kullanıcı tarafından `MODE_FULL` yapıldıysa verilebilir;
     *   aksi hâlde `MODE_WORKSPACE` tavanına indirgenir.
     */
    fun sanitizeMasterGrant(
        masterBot: PhoneBot,
        currentTarget: PhoneBot?,
        requestedMode: String?,
        requestedPhoneUse: Boolean?,
    ): MasterGrantBounds {
        val notes = ArrayList<String>()
        val targetMode = if (requestedMode.isNullOrBlank()) {
            currentTarget?.permissionMode ?: MODE_WORKSPACE
        } else {
            val norm = normalizeMode(requestedMode)
            if (norm == MODE_FULL && normalizeMode(masterBot.permissionMode) != MODE_FULL) {
                notes += "Güvenlik tavanı: 'Tam Otonom' yerine 'Çalışma Alanı' kademesi atandı (Tam Otonom için Bot Düzenle'den kullanıcı onayı gerekir)."
                MODE_WORKSPACE
            } else norm
        }
        val phoneUse = when {
            requestedPhoneUse == false -> false
            requestedPhoneUse == true -> {
                if (currentTarget?.phoneUse == true) true
                else {
                    notes += "Güvenlik tavanı: 'Telefonu Kullan' (ekran kontrolü) uzaktan açılamaz; kullanıcı Bot Düzenle ekranından açmalıdır."
                    false
                }
            }
            else -> currentTarget?.phoneUse ?: false
        }
        return MasterGrantBounds(permissionMode = targetMode, phoneUseAllowed = phoneUse, notes = notes)
    }

    fun classify(toolName: String, argsJson: String): Reversibility {
        val args = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun arg(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        return when (toolName) {
            "web_search", "fetch_x", "fetch_url", "read_x_feed", "memory_search", "calc", "save_brief",
            "master_list_bots", "master_fetch_directory",
            "ceo_radar_scan", "ceo_fleet_audit",
            "brain_search", "brain_today", "brain_doctor", "hermes_inspect_sessions",
            "workspace_read", "workspace_list", "memory_topic_read",
            ->
                Reversibility.Reversible
            "task_manage" -> {
                val action = arg("action").lowercase().ifBlank { "list" }
                if (action == "list") Reversibility.Reversible else Reversibility.GrayArea
            }
            "browser_open" -> {
                val interactive = arg("click_index").isNotBlank() || arg("click_text").isNotBlank() || arg("type_index").isNotBlank()
                if (interactive) Reversibility.GrayArea else Reversibility.Reversible
            }
            "memory_save", "memory_delete", "delegate_bot",
            "workspace_write", "memory_topic_write", "memory_consolidate",
            "skill_save", "bot_send_message", "routine_draft",
            "master_create_bot", "master_authorize_bot", "master_run_pool",
            "ceo_brain_learn", "ceo_retire_bot", "ceo_evolve_bot",
            "brain_save",
            -> Reversibility.GrayArea
            "hermes_dispatch_task" -> {
                // Yalnız kullanıcı açıkça "Hermes'e ver / müdahale et" dediğinde çalışır; kendiliğinden müdahale yasak.
                if (arg("user_requested").equals("true", ignoreCase = true)) Reversibility.GrayArea
                else Reversibility.Irreversible
            }
            "mobile_use" -> Reversibility.Irreversible
            "computer_use" -> {
                val action = arg("action").lowercase().ifBlank { "status" }
                when (action) {
                    "status", "read_file", "list_dir", "windows" -> Reversibility.Reversible
                    "open_url" -> Reversibility.GrayArea
                    else -> Reversibility.Irreversible
                }
            }
            else -> Reversibility.Irreversible
        }
    }

    /** Ağ veya cihaz çağrısı yapılmadan ÖNCE deterministik karar verir. */
    fun checkBeforeExecute(bot: PhoneBot, toolName: String, argsJson: String): Decision {
        val args = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun arg(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        // 0. CEO (Master Bot) yetki sınırı: master_* ve ceo_* yönetim araçlarını yalnız CEO çalıştırabilir.
        if ((toolName.startsWith("master_") || toolName.startsWith("ceo_")) && !bot.mayOrchestrate) {
            return Decision.Deny("Bu yönetim aracı yalnızca CEO (Master Bot) yetkisine sahip bota açıktır.")
        }

        // 1. Mutlak güvenlik duvarı: yıkıcı bilgisayar komutları mod ne olursa olsun ağa çıkmadan reddedilir.
        if (toolName == "computer_use") {
            val cmd = arg("command")
            if (cmd.isNotBlank() && DESTRUCTIVE_SHELL_RX.containsMatchIn(cmd)) {
                return Decision.Deny("Yıkıcı veya korumalı sistem komutu ağ çağrısı öncesi politika kapısıyla engellendi.")
            }
        }

        val rev = classify(toolName, argsJson)
        val mode = normalizeMode(bot.permissionMode)

        return when (rev) {
            Reversibility.Reversible -> Decision.Allow
            Reversibility.GrayArea -> when (mode) {
                MODE_ASK_FIRST -> {
                    // Bellek silme ve dış masaüstü tarayıcı açma gri bölge → Ask First modunda onay ister.
                    if (toolName == "memory_delete" || (toolName == "computer_use" && arg("action").equals("open_url", true))) {
                        Decision.RequireApproval("$toolName (${arg("query").ifBlank { arg("url") }.take(80)})")
                    } else Decision.Allow
                }
                else -> Decision.Allow
            }
            Reversibility.Irreversible -> when {
                // mobile_use zaten kendi PhoneUseGuard + PhoneUseLive.ask (300s) onay kapısını kullanır.
                toolName == "mobile_use" -> Decision.Allow
                mode == MODE_FULL -> Decision.Allow
                else -> {
                    val detail = if (toolName == "hermes_dispatch_task") {
                        "Hermes'e müdahale/görev devri yalnız kullanıcı açıkça istediğinde yapılır (user_requested='true')"
                    } else {
                        "Bilgisayar (${arg("target").ifBlank { "win11" }}): ${arg("command").ifBlank { arg("action") }.take(100)}"
                    }
                    Decision.RequireApproval(detail)
                }
            }
        }
    }
}
