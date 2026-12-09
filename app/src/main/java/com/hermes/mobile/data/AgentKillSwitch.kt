package com.hermes.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

/** Kill switch'i tetikleyen kaynak. */
enum class KillSwitchSource {
    VOLUME_DOWN_DOUBLE_TAP,
    VOICE_COMMAND,
    NOTIFICATION_ACTION,
    UI_BUTTON,
    SAFETY_GATE,
}

/** Kill switch'in dışarıya yayınlanan durumu. */
data class KillSwitchState(
    val armed: Boolean = true,
    val tripped: Boolean = false,
    val reason: String? = null,
    val trippedAtMs: Long? = null,
    val source: KillSwitchSource? = null,
)

/**
 * Donanım / yazılım acil durdurma (kill switch).
 *
 * Thread-safe: tetik durumu [AtomicBoolean], dışa yayın [StateFlow] üzerinden
 * yapılır; ses-kısma basış zamanları [ConcurrentLinkedDeque] ile tutulur ve
 * [onVolumeDownKey] senkronize bölümde değerlendirilir.
 *
 * Kullanım: `execute(...)` girişinde [isTripped] kontrol edilir; tetikliyse
 * hiçbir aksiyon çalıştırılmadan net bir iptal yanıtı döner.
 */
class AgentKillSwitch {

    private val tripped = AtomicBoolean(false)
    private val _state = MutableStateFlow(KillSwitchState())
    val state: StateFlow<KillSwitchState> = _state.asStateFlow()

    val isTripped: Boolean get() = tripped.get()

    /** Son ses-kısma basış zamanları (ms). Yalnız [WINDOW_MS] penceresi tutulur. */
    private val volumeDownPresses = ConcurrentLinkedDeque<Long>()

    /** İki basış arasındaki en büyük aralık. */
    val windowMs: Long = WINDOW_MS

    /**
     * Ses-kısma tuşu basımını kaydeder.
     *
     * [WINDOW_MS] (600 ms) penceresinde iki basış birikirse kill switch
     * otomatik olarak [KillSwitchSource.VOLUME_DOWN_DOUBLE_TAP] ile tetiklenir.
     * @return bu basış switch'i tetiklediyse true
     */
    fun onVolumeDownKey(nowMs: Long): Boolean {
        synchronized(volumeDownPresses) {
            pruneLocked(nowMs)
            volumeDownPresses.addLast(nowMs)
            if (volumeDownPresses.size >= 2) {
                trip(
                    KillSwitchSource.VOLUME_DOWN_DOUBLE_TAP,
                    "Ses kısma tuşuna $WINDOW_MS ms içinde çift basış",
                    nowMs,
                )
                return true
            }
            return false
        }
    }

    /**
     * Erişilebilirlik servisinin [android.accessibilityservice.AccessibilityService.onKeyEvent]
     * geri çağrısı için saf (Android-bağımsız, test edilebilir) donanım tuş filtresi.
     *
     * Yalnızca ilk basış (`action == ACTION_DOWN (0)` ve `repeatCount == 0`) işlenir;
     * ses kısmak için basılı tutmanın ürettiği tekrar olayları (`repeatCount > 0`) yok sayılır.
     */
    fun onHardwareKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        nowMs: Long,
    ): Boolean {
        if (keyCode != KEYCODE_VOLUME_DOWN || action != KEY_ACTION_DOWN || repeatCount != 0) {
            return false
        }
        return onVolumeDownKey(nowMs)
    }

    /**
     * Sesli komut metninde acil durdurma ifadesi arar (TR/EN).
     * Yakalanırsa [KillSwitchSource.VOICE_COMMAND] ile tetikler.
     * @return ifade yakalandıysa true
     */
    fun onVoiceTranscript(text: String): Boolean {
        val normalized = normalize(text)
        if (normalized.isBlank()) return false
        val matched = EMERGENCY_PHRASES.firstOrNull { phrase -> matchesPhrase(normalized, phrase) }
        if (matched != null) {
            trip(KillSwitchSource.VOICE_COMMAND, "Sesli acil durdurma ifadesi: \"$matched\"")
            return true
        }
        return false
    }

    /** Kill switch'i tetikler. Zaten tetikliyse ilk tetik korunur. */
    fun trip(source: KillSwitchSource, reason: String): Boolean =
        trip(source, reason, System.currentTimeMillis())

    /** Zaman damgası enjekte edilebilir tetik (testler için). */
    fun trip(source: KillSwitchSource, reason: String, nowMs: Long): Boolean {
        if (tripped.compareAndSet(false, true)) {
            _state.value = KillSwitchState(
                armed = true,
                tripped = true,
                reason = reason,
                trippedAtMs = nowMs,
                source = source,
            )
            return true
        }
        return false
    }

    /** Kill switch'i kurulum durumuna geri döndürür. */
    fun reset() {
        synchronized(volumeDownPresses) { volumeDownPresses.clear() }
        tripped.set(false)
        _state.value = KillSwitchState(armed = true, tripped = false)
    }

    /** Tetrigündeyse [IllegalStateException] fırlatır; değilse sessiz döner. */
    fun assertNotTripped() {
        if (isTripped) {
            val s = _state.value
            throw IllegalStateException(
                "Kill switch tetikli (${s.source}): ${s.reason ?: "sebep belirtilmedi"}",
            )
        }
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - WINDOW_MS
        while (true) {
            val oldest = volumeDownPresses.peekFirst() ?: break
            if (oldest < cutoff) volumeDownPresses.pollFirst() else break
        }
    }

    private fun normalize(text: String): String =
        // 'İ' önce düz 'i'ye çevrilir; sonra locale-bağımsız küçültme yapılır
        // (Türkçe locale 'I'→'ı' bozması ASCII ifadeleri ("kill switch") bozar).
        text.replace('İ', 'i')
            .lowercase(Locale.ROOT)
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun matchesPhrase(normalized: String, phrase: String): Boolean {
        // Çok kelimeli ifadeler ("iptal et", "kill switch") alt-dize olarak;
        // tek kelimelikler kelime sınırı ile (böylece "durum" "dur" sayılmaz).
        return if (' ' in phrase) {
            normalized.contains(phrase)
        } else {
            Regex("(^|[^\\p{L}0-9])${Regex.escape(phrase)}([^\\p{L}0-9]|$)")
                .containsMatchIn(normalized)
        }
    }

    companion object {
        const val WINDOW_MS: Long = 600L
        /** Android KeyEvent sabitleri — saf JVM birim testleri için yalın kopya. */
        const val KEYCODE_VOLUME_DOWN: Int = 25
        const val KEY_ACTION_DOWN: Int = 0

        /** TR + EN acil durdurma ifadeleri (normalize edilmiş, küçük harf). */
        val EMERGENCY_PHRASES: List<String> = listOf(
            "dur",
            "durdur",
            "iptal et",
            "stop",
            "abort",
            "kill switch",
        )

        /** Uygulama genelinde paylaşılan tekil örnek. */
        @JvmStatic
        val shared = AgentKillSwitch()

        /** `AgentKillSwitch.isTripped` kısayolu — [shared] üzerinde. */
        val isTripped: Boolean get() = shared.isTripped

        fun assertNotTripped() = shared.assertNotTripped()
    }
}
