package com.hermes.mobile.data.bots

import android.app.Notification
import android.content.Context
import com.hermes.mobile.data.HermesNotificationListener
import com.hermes.mobile.data.PhoneRead
import com.hermes.mobile.data.bots.rules.RulePrompts
import com.hermes.mobile.data.bots.rules.RuleRuntime
import com.hermes.mobile.data.bots.rules.RuleSources
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 👑 CEO İcra Araçları (yalnızca `bot.mayOrchestrate == true` iken aktif):
 * - `ceo_radar_scan`: SMS, WhatsApp/Telegram, E-Posta (Gmail/Outlook/Samsung Mail), UYAP Plus,
 *   Takvim (48 saat), Görev Panosu, Ortak Havuzlar ve X Akışını tek seferde tarayıp gözden kaçanları çıkarır.
 * - `ceo_brain_learn`: CEO'nun 5 katmanlı Yaşayan Beynine ilke, açık döngü, ders veya VIP kişi kaydeder/kapatır.
 * - `ceo_fleet_audit`: Tüm bot filosunu kullanım, başarı/hata karnesi ve çakışma açısından denetler.
 * - `ceo_retire_bot`: Gereksiz/yinelenen botu güvenli biçimde arşive kaldırır (geçmiş silinmez).
 * - `ceo_evolve_bot`: Hata yapan veya eksik kalan bir botun yönergesini ve becerilerini geliştirir.
 */
internal object CeoActions {
    private val MAIL_PACKAGES = mapOf(
        "com.google.android.gm" to "Gmail",
        "com.microsoft.office.outlook" to "Outlook",
        "com.samsung.android.email.provider" to "Samsung Mail",
        "com.yahoo.mobile.client.android.mail" to "Yahoo Mail",
        "ch.protonmail.android" to "Proton Mail",
        "com.readdle.spark" to "Spark Mail",
        "com.fsck.k9" to "K-9 Mail",
        "ru.yandex.mail" to "Yandex Mail",
    )

    suspend fun radarScan(
        context: Context?,
        scopeFilter: String,
        onStatus: (String) -> Unit,
    ): OpenBotTools.ExecutionResult {
        val want = scopeFilter.trim().lowercase(Locale.US)
        fun includes(key: String) = want.isBlank() || want == "all" || key in want
        onStatus("👑 CEO radarı çalışıyor (SMS · Mail · UYAP · Takvim · Görev)…")
        val now = System.currentTimeMillis()
        val df = SimpleDateFormat("dd.MM HH:mm", Locale.forLanguageTag("tr"))
        val out = StringBuilder()
        out.append("[👑 CEO CANLI İCRA RADARI — ").append(df.format(Date(now))).append("]\n")

        if (context != null && (includes("sms") || includes("mesaj") || includes("whatsapp"))) {
            val msgs = runCatching { RuleSources.waiting(context, RuleRuntime.secret, emptySet()) }
            out.append("\n## 1. Bekleyen SMS & Sohbet Mesajları\n")
            msgs.fold(
                onSuccess = { list ->
                    if (list.isEmpty()) out.append("- Bekleyen okunmamış SMS/sohbet bildirimi yok.\n")
                    else list.take(15).forEach { m ->
                        out.append("- [").append(m.app).append("] **").append(m.sender.ifBlank { "?" }).append("**: ")
                            .append(m.text.replace(Regex("\\s+"), " ").take(220)).append('\n')
                    }
                },
                onFailure = { err -> out.append("- Okunamadı: ").append(err.message ?: "Bildirim erişimi kapalı").append('\n') },
            )
        }

        if (context != null && (includes("mail") || includes("eposta") || includes("gmail"))) {
            out.append("\n## 2. Okunmamış E-Postalar (Gmail / Outlook / Samsung Mail)\n")
            val emails = readMailNotifications(context)
            when {
                emails == null -> out.append("- Bildirim erişimi kapalı olduğu için e-posta bildirimleri okunamadı (Ayarlar → Bildirim erişimi).\n")
                emails.isEmpty() -> out.append("- Bekleyen okunmamış e-posta bildirimi yok.\n")
                else -> emails.take(15).forEach { line -> out.append("- ").append(line).append('\n') }
            }
        }

        if (context != null && includes("uyap")) {
            out.append("\n## 3. UYAP Plus Duruşma & Teslim Tarihleri\n")
            runCatching { RuleSources.uyap(context) }.fold(
                onSuccess = { list ->
                    if (list.isEmpty()) out.append("- Yaklaşan UYAP teslim/duruşma kaydı görünmüyor.\n")
                    else list.forEach { out.append(it.text.take(1_400)).append('\n') }
                },
                onFailure = { out.append("- UYAP Plus köprüsü şu an yanıt vermedi.\n") },
            )
        }

        if (context != null && (includes("takvim") || includes("calendar"))) {
            out.append("\n## 4. Yaklaşan 48 Saat Takvim\n")
            val calGranted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_CALENDAR,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!calGranted) {
                out.append("- Takvim okuma izni kapalı.\n")
            } else {
                val calText = runCatching { PhoneRead(context).upcomingEvents(hours = 48, limit = 20) }.getOrDefault("")
                out.append(calText.ifBlank { "- Yaklaşan 48 saatte etkinlik yok." }).append('\n')
            }
        }

        if (includes("gorev") || includes("task") || includes("havuz") || includes("pool")) {
            val openTasks = BotTaskStore.tasks.value.filter { it.status != BotTask.STATUS_DONE }
            val pools = BotPoolStore.pools.value.take(5)
            out.append("\n## 5. Görev Panosu & Ortak Havuzlar\n")
            if (openTasks.isEmpty()) {
                out.append("- Açık görev yok.\n")
            } else {
                openTasks.take(12).forEach { t ->
                    out.append("- [").append(t.id).append(" · ").append(BotTask.statusLabel(t.status))
                        .append(" · ").append(BotTask.priorityLabel(t.priority)).append("] ").append(t.title)
                    if (t.botName.isNotBlank()) out.append(" (Bot: ").append(t.botName).append(')')
                    if (t.dueText.isNotBlank()) out.append(" · Tarih: ").append(t.dueText)
                    out.append('\n')
                }
            }
            pools.forEach { p ->
                val broken = p.slots.count { BotPoolRunner.needsSupervisorHeal(it) }
                out.append("- Havuz: **").append(p.title).append("** (").append(p.status).append(" · ")
                    .append(p.doneCount).append('/').append(p.slots.size).append(" hazır")
                if (broken > 0) out.append(" · ⚠ ").append(broken).append(" sorunlu dilim")
                out.append(")\n")
            }
        }

        if (context != null && (includes("x") || includes("feed"))) {
            val xItems = runCatching { RuleSources.xFeed(context, null) }.getOrDefault(emptyList())
            if (xItems.isNotEmpty()) {
                out.append("\n## 6. Bağlı X Akışı (Son Öne Çıkanlar)\n")
                xItems.take(5).forEach { x ->
                    out.append("- ").append(x.sender).append(": ").append(x.text.replace(Regex("\\s+"), " ").take(180)).append('\n')
                }
            }
        }

        val openLoops = CeoBrainStore.brain.value.activeLoops
        if (openLoops.isNotEmpty()) {
            out.append("\n## 7. CEO Beynindeki Açık Döngüler (${openLoops.size})\n")
            openLoops.take(10).forEach { l ->
                out.append("- [").append(l.id).append(" · ").append(l.urgency).append("] ").append(l.title)
                if (l.detail.isNotBlank()) out.append(" — ").append(l.detail.take(120))
                out.append('\n')
            }
        }

        CeoBrainStore.markRadarScanned(now)
        return OpenBotTools.ExecutionResult("CEO Radarı tarandı", true, RulePrompts.wrap(out.toString().trim()))
    }

    /** Gmail / Outlook / Samsung Mail vb. aktif bildirimleri gizlilik filtresinden geçirerek okur. */
    private fun readMailNotifications(context: Context): List<String>? {
        val active = HermesNotificationListener.activeOrNull() ?: return null
        val out = ArrayList<String>()
        for (sbn in active.sortedByDescending { it.postTime }) {
            val app = MAIL_PACKAGES[sbn.packageName] ?: continue
            val flags = sbn.notification.flags
            if (flags and Notification.FLAG_GROUP_SUMMARY != 0 || flags and Notification.FLAG_ONGOING_EVENT != 0) continue
            val ex = sbn.notification.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val body = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
            if (title.isBlank() && body.isBlank()) continue
            // OTP, şifre, banka doğrulama satırlarını kesinlikle ele!
            if (RuleRuntime.secret.check(title, body, sbn.packageName, app, emptySet()) != null) continue
            val safeTitle = OpenBotImporter.redactSecrets(title).take(80)
            val safeBody = OpenBotImporter.redactSecrets(body).replace(Regex("\\s+"), " ").take(200)
            out += "[$app] **$safeTitle**: $safeBody"
            if (out.size >= 15) break
        }
        return out
    }

    fun brainLearn(args: JsonObject): OpenBotTools.ExecutionResult {
        val kind = args.str("kind").lowercase(Locale.US)
        val content = args.str("content").ifBlank { args.str("title") }.ifBlank { args.str("rule") }
        val detail = args.str("detail").ifBlank { args.str("mistake") }.ifBlank { args.str("note") }
        val category = args.str("category").ifBlank { args.str("area") }.ifBlank { args.str("source") }

        return when (kind) {
            "principle", "ilke", "tercih" -> {
                val saved = CeoBrainStore.learnPrinciple(content, category.ifBlank { "genel" })
                    ?: return OpenBotTools.ExecutionResult("CEO Beyni", false, "Kaydedilecek ilke metni boş.")
                OpenBotTools.ExecutionResult("CEO öğrendi (İlke)", true, "🧠 İlke CEO beynine kaydedildi [${saved.id}] (×${saved.reinforced}): ${saved.text}")
            }
            "open_loop", "loop", "takip", "acik_is" -> {
                val urgency = args.str("urgency").ifBlank { "normal" }
                val saved = CeoBrainStore.upsertOpenLoop(content, category.ifBlank { "radar" }, urgency, detail)
                    ?: return OpenBotTools.ExecutionResult("CEO Beyni", false, "Açık döngü başlığı boş.")
                OpenBotTools.ExecutionResult("CEO takibe aldı", true, "🎯 Açık döngü CEO beynine eklendi [${saved.id} · ${saved.urgency}]: ${saved.title}")
            }
            "resolve_loop", "close_loop", "kapat" -> {
                val target = args.str("id").ifBlank { content }
                val ok = CeoBrainStore.resolveOpenLoop(target)
                OpenBotTools.ExecutionResult("Açık döngü kapatıldı", ok, if (ok) "✓ Açık döngü kapatıldı: $target" else "Eşleşen açık döngü bulunamadı: $target")
            }
            "lesson", "ders" -> {
                val rule = args.str("rule").ifBlank { content }
                val saved = CeoBrainStore.learnLesson(mistake = detail, rule = rule, area = category.ifBlank { "genel" })
                    ?: return OpenBotTools.ExecutionResult("CEO Beyni", false, "Ders kuralı boş.")
                OpenBotTools.ExecutionResult("CEO ders çıkardı", true, "⚡ Kalıcı ders CEO beynine işlendi [${saved.id}]: ${saved.rule}")
            }
            "contact", "kisi", "vip" -> {
                val vip = args.str("vip").equals("true", ignoreCase = true)
                val saved = CeoBrainStore.rememberContact(name = content, relation = category, note = detail, vip = vip)
                    ?: return OpenBotTools.ExecutionResult("CEO Beyni", false, "Kişi/kurum adı boş.")
                OpenBotTools.ExecutionResult("VIP/Kişi kaydedildi", true, "👤 Kişi CEO beynine kaydedildi: ${saved.name} (${saved.relation})")
            }
            else -> OpenBotTools.ExecutionResult(
                "ceo_brain_learn",
                false,
                "Geçersiz 'kind': '$kind'. Geçerliler: principle | open_loop | resolve_loop | lesson | contact",
            )
        }
    }

    fun fleetAudit(): OpenBotTools.ExecutionResult {
        val now = System.currentTimeMillis()
        val bots = PhoneBotStore.bots.value.filterNot { it.archived }
        val convos = PhoneBotStore.conversations.value.groupBy { it.botId }
        val metrics = CeoBrainStore.brain.value.botMetrics
        val twoWeeksMs = 14 * 86_400_000L

        val out = buildString {
            append("[🏥 CEO BOT FİLOSU SAĞLIK & VERİM DENETİMİ (${bots.size} aktif bot)]\n")
            val staleCandidates = ArrayList<String>()
            val failingCandidates = ArrayList<String>()
            val nameGroups = bots.groupBy { it.name.trim().lowercase(Locale.forLanguageTag("tr")) }.filter { it.value.size > 1 }

            bots.forEach { b ->
                val chatList = convos[b.id].orEmpty()
                val lastChat = chatList.maxOfOrNull { it.updatedAt } ?: 0L
                val m = metrics[b.id]
                val totalRuns = (m?.runs ?: 0) + chatList.size
                val lastTouch = maxOf(lastChat, m?.lastUsedAt ?: 0L, b.createdAt)
                val ageDays = ((now - lastTouch) / 86_400_000L).coerceAtLeast(0L)
                val failRate = if (m != null && m.runs > 0) (m.failures * 100) / m.runs else 0

                append("- **").append(b.name).append("** (id=").append(b.id)
                if (b.isMaster) append(" · 👑 CEO")
                if (b.pinned) append(" · 📌")
                append(") · Kullanım: ").append(totalRuns)
                if (m != null && m.runs > 0) {
                    append(" (Başarı: ").append(m.successes).append('/').append(m.runs).append(", Hata: %").append(failRate).append(')')
                }
                append(" · Son hareket: ").append(if (ageDays == 0L) "bugün" else "$ageDays gün önce")
                append(" · Rol: ").append(b.role.take(70)).append('\n')
                if (m != null && m.lastError.isNotBlank()) {
                    append("  ⚠ Son hata: ").append(m.lastError).append('\n')
                }

                if (!b.isMaster && !b.pinned && !b.source.startsWith("hazir:") && totalRuns == 0 && (now - b.createdAt) > twoWeeksMs) {
                    staleCandidates += "${b.name} (id=${b.id}, 14+ gündür 0 kullanım)"
                }
                if (!b.isMaster && m != null && m.failures >= 2 && m.failures >= m.successes) {
                    failingCandidates += "${b.name} (id=${b.id}, ${m.failures}/${m.runs} hata)"
                }
            }

            if (nameGroups.isNotEmpty()) {
                append("\n⚠ Yinelenen İsimli Botlar:\n")
                nameGroups.forEach { (_, list) ->
                    append("- ").append(list.joinToString(" / ") { "${it.name} (${it.id})" }).append('\n')
                }
            }
            if (failingCandidates.isNotEmpty()) {
                append("\n🔧 Geliştirilmesi Gereken Botlar (`ceo_evolve_bot` ile yükseltilebilir):\n")
                failingCandidates.forEach { append("- ").append(it).append('\n') }
            }
            if (staleCandidates.isNotEmpty()) {
                append("\n🧹 Gereksiz / Atıl Adaylar (`ceo_retire_bot` ile arşive alınabilir):\n")
                staleCandidates.forEach { append("- ").append(it).append('\n') }
            }
            append("\nNot: Gereksiz botu arşive almak için `ceo_retire_bot`, sorunlu botu güçlendirmek için `ceo_evolve_bot`, eksik uzman eklemek için `master_fetch_directory` / `master_create_bot` kullan.")
        }.trim()

        CeoBrainStore.markFleetAudited(now)
        return OpenBotTools.ExecutionResult("CEO filo denetimi (${bots.size} bot)", true, out)
    }

    fun retireBot(ceoBot: PhoneBot, args: JsonObject): OpenBotTools.ExecutionResult {
        val targetRef = args.str("bot").ifBlank { args.str("bot_name") }.ifBlank { args.str("bot_id") }
        val reason = args.str("reason").ifBlank { "Gereksiz veya yinelenen rol" }
        val forcePinned = args.str("force_pinned").equals("true", ignoreCase = true)
        if (targetRef.isBlank()) return OpenBotTools.ExecutionResult("ceo_retire_bot", false, "Arşivlenecek bot adı veya kimliği gerekli.")

        val target = MasterBotActions.findInstalledBot(targetRef)
            ?: return OpenBotTools.ExecutionResult("ceo_retire_bot", false, "'$targetRef' adlı aktif bot bulunamadı.")
        if (target.id == ceoBot.id || target.isMaster) {
            return OpenBotTools.ExecutionResult("ceo_retire_bot", false, "CEO kendi kendini veya başka bir Master botu arşive kaldıramaz.")
        }
        if (target.pinned && !forcePinned) {
            return OpenBotTools.ExecutionResult(
                "ceo_retire_bot (korumalı)",
                false,
                "'${target.name}' sabitlenmiş (pinned) bir bot. Gerçekten kaldırmak için kullanıcı onayını al veya `force_pinned='true'` kullan.",
            )
        }
        PhoneBotStore.setArchived(target.id, true)
        CeoBrainStore.learnLesson(
            mistake = "${target.name} botu filoda gereksiz/atıl kaldı ($reason)",
            rule = "Arşivlendi: ${target.name} ($reason); benzer rol gerekirse mevcut uzman botu geliştir.",
            area = "filo",
        )
        return OpenBotTools.ExecutionResult(
            "Bot arşive alındı: ${target.name}",
            true,
            "🧹 '${target.name}' (id=${target.id}) arşive kaldırıldı (Sebep: $reason). Eski sohbet geçmişi silinmedi; istenirse Arşiv ekranından geri getirilebilir.",
        )
    }

    fun evolveBot(ceoBot: PhoneBot, args: JsonObject): OpenBotTools.ExecutionResult {
        val targetRef = args.str("bot").ifBlank { args.str("bot_name") }.ifBlank { args.str("bot_id") }
        val improvement = args.str("improvement").ifBlank { args.str("upgrade_rule") }
        val newPersona = args.str("new_persona")
        val newRole = args.str("new_role")
        val addSkillsRaw = args.str("add_skills")

        if (targetRef.isBlank()) return OpenBotTools.ExecutionResult("ceo_evolve_bot", false, "Geliştirilecek bot adı veya kimliği gerekli.")
        val target = MasterBotActions.findInstalledBot(targetRef)
            ?: return OpenBotTools.ExecutionResult("ceo_evolve_bot", false, "'$targetRef' adlı aktif bot bulunamadı.")

        val validSkills = OpenBotSkillStore.BUILTIN.mapTo(HashSet()) { it.id }
        val extraSkills = addSkillsRaw.split(',', ';', ' ')
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotBlank() && (it in validSkills || OpenBotSkillStore.find(it) != null) }

        val updatedPersona = when {
            newPersona.isNotBlank() -> OpenBotImporter.redactSecrets(newPersona).take(PhoneBotLogic2.MAX_PERSONA)
            improvement.isNotBlank() -> {
                val safeImp = OpenBotImporter.redactSecrets(improvement)
                (target.persona.trimEnd() + "\n\n[CEO Geliştirme Notu]: " + safeImp).take(PhoneBotLogic2.MAX_PERSONA)
            }
            else -> target.persona
        }

        val updated = target.copy(
            role = newRole.ifBlank { target.role }.take(120),
            persona = updatedPersona,
            skills = (target.skills + extraSkills).distinct(),
        )
        val saved = PhoneBotStore.saveBot(updated)
        if (improvement.isNotBlank()) {
            CeoBrainStore.learnLesson(
                mistake = "${saved.name} botunun yönergesi/yeteneği geliştirildi",
                rule = "${saved.name}: ${improvement.take(180)}",
                area = "filo-gelisim",
            )
        }
        return OpenBotTools.ExecutionResult(
            "Bot geliştirildi: ${saved.name}",
            true,
            "🚀 '${saved.name}' (id=${saved.id}) CEO tarafından geliştirildi.\n- Rol: ${saved.role}\n- Beceriler: ${saved.skills.joinToString(", ").ifBlank { "(yok)" }}\n- Güncellenen kural: ${improvement.ifBlank { "Yönerge yenilendi" }.take(200)}",
        )
    }

    private fun JsonObject.str(k: String): String = (get(k) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}
