package com.hermes.mobile.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Bildirim çubuğundaki "Onayla / Reddet" eylemlerinin saf Kotlin çözücüsü (v9.3.0).
 */
object ApprovalActionLogic {
    const val ACTION_APPROVE = "com.hermes.mobile.ACTION_APPROVAL_APPROVE"
    const val ACTION_DENY = "com.hermes.mobile.ACTION_APPROVAL_DENY"
    const val EXTRA_ENTRY_ID = "hermes_approval_entry_id"
    const val EXTRA_SESSION_ID = "hermes_approval_session_id"
    /** Sunucudaki istek kimliği: uygulama yeniden başlasa da doğru komut yanıtlanır. */
    const val EXTRA_PROMPT_ID = "hermes_approval_prompt_id"

    data class ParsedAction(
        val entryId: String,
        val sessionId: String,
        val approve: Boolean,
    )

    fun parse(action: String?, entryId: String?, sessionId: String?): ParsedAction? {
        val approve = when (action) {
            ACTION_APPROVE -> true
            ACTION_DENY -> false
            else -> return null
        }
        val cleanId = entryId?.trim().orEmpty()
        val cleanSid = sessionId?.trim().orEmpty()
        if (cleanId.isEmpty() || cleanSid.isEmpty()) return null
        return ParsedAction(entryId = cleanId, sessionId = cleanSid, approve = approve)
    }

    fun notificationTag(entryId: String): String = "approval:$entryId"

    fun notificationId(entryId: String): Int = 4920 + (entryId.hashCode() and 0x0FFF)
}

/**
 * Uygulama arka plandayken bildirim üzerindeki "✓ Onayla" / "✕ Reddet" tuşlarını
 * uygulamayı açmadan doğrudan aktif [GatewayLink] bağlantısına, isteğin kimliğiyle iletir.
 * Bağlantı kopuksa veya iletim başarısızsa kararı [ApprovalCenter.reopen] ile geri açar
 * — hiçbir onay kararı sessizce kaybolmaz.
 */
class ApprovalActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val parsed = ApprovalActionLogic.parse(
            action = intent.action,
            entryId = intent.getStringExtra(ApprovalActionLogic.EXTRA_ENTRY_ID),
            sessionId = intent.getStringExtra(ApprovalActionLogic.EXTRA_SESSION_ID),
        ) ?: return

        if (!ApprovalCenter.decide(parsed.entryId, parsed.approve)) {
            Notifier.cancelApproval(context, parsed.entryId)
            return
        }

        val gw = GatewayLink.client
        if (gw == null) {
            ApprovalCenter.reopen(parsed.entryId)
            DiagLog.w("approval", "bildirim onayı iletilemedi (WS bağlı değil) · id=${parsed.entryId}")
            return
        }

        val promptId = ApprovalCenter.entries.value.firstOrNull { it.id == parsed.entryId }?.promptId
            ?: intent.getStringExtra(ApprovalActionLogic.EXTRA_PROMPT_ID)?.takeIf { it.isNotBlank() }
        val pending = goAsync()
        val appContext = context.applicationContext ?: context
        receiverScope.launch {
            try {
                runCatching { gw.respondApproval(parsed.sessionId, promptId, parsed.approve) }
                    .onSuccess { outcome ->
                        if (outcome == ApprovalOutcome.AlreadyClosed) ApprovalCenter.markSettledElsewhere(parsed.entryId)
                        Notifier.cancelApproval(appContext, parsed.entryId)
                        DiagLog.i("approval", "bildirimden yanıtlandı · id=${parsed.entryId} · approve=${parsed.approve}")
                    }
                    .onFailure { err ->
                        ApprovalCenter.reopen(parsed.entryId)
                        DiagLog.w("approval", "bildirim onayı gönderilemedi · id=${parsed.entryId} · ${err.message}")
                    }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashGuard.handler)
    }
}
