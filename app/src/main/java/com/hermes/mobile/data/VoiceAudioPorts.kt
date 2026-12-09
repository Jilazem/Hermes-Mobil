package com.hermes.mobile.data

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Kayıt — sözleşmeye uygun **ogg/opus 16 kHz mono**.
 *
 * Sözleşme: `POST /transcribe` multipart `audio`, tercihen ogg/opus, <=60 sn.
 * Süre tavanını [VoiceMessageController] uygular (kayıt durum makinesi);
 * burada yalnız kodlayıcı kurulumu var.
 *
 * OPUS kodlayıcısı API 29'da geldi. Altında (26-28) ogg/opus yazılamıyor;
 * **sessizce hiç kaydetmemek yerine** m4a/AAC'ye düşülür — ses hattındaki
 * whisper zaten AAC'yi çözer, kullanıcı "kayıt olmadı" ile karşılaşmaz.
 * Düşüş [RecorderPort.Recorded.mime] ile taşınır ve tanı kaydına yazılır.
 */
class AndroidVoiceRecorder(private val context: Context) : RecorderPort {

    private val lock = Any()
    private var recorder: MediaRecorder? = null
    private var target: File? = null
    private var lastReleasedAtMs: Long = 0L

    override fun start(target: File): Boolean = synchronized(lock) {
        // Önceki kaydedici hâlâ açıksa temizle; AudioFlinger serbest bırakma penceresini bekle.
        if (recorder != null) cancelLocked()
        val sinceRelease = android.os.SystemClock.elapsedRealtime() - lastReleasedAtMs
        if (lastReleasedAtMs > 0L && sinceRelease in 0L until RELEASE_COOLDOWN_MS) {
            runCatching { Thread.sleep(RELEASE_COOLDOWN_MS - sinceRelease) }
        }
        this.target = target
        val opus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val file = if (opus) target else File(target.parentFile, target.nameWithoutExtension + ".m4a")
        var created: MediaRecorder? = null
        runCatching {
            val r = newRecorder()
            created = r
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(
                if (opus) MediaRecorder.OutputFormat.OGG else MediaRecorder.OutputFormat.MPEG_4,
            )
            r.setAudioEncoder(
                if (opus) MediaRecorder.AudioEncoder.OPUS else MediaRecorder.AudioEncoder.AAC,
            )
            // 16 kHz mono — konuşma için yeterli, yükleme küçük kalır.
            r.setAudioSamplingRate(16_000)
            r.setAudioChannels(1)
            r.setAudioEncodingBitRate(if (opus) 24_000 else 32_000)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            this.target = file
            true
        }.getOrElse { e ->
            DiagLog.e("voice", "kayit baslatilamadi", e)
            // KRİTİK: `recorder` henüz atanmadan prepare()/start() fırlattıysa `created` serbest bırakılmalı!
            runCatching { created?.reset() }
            runCatching { created?.release() }
            runCatching { file.delete() }
            recorder = null
            this.target = null
            lastReleasedAtMs = android.os.SystemClock.elapsedRealtime()
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context)
        else MediaRecorder()

    override fun stop(): RecorderPort.Recorded? = synchronized(lock) {
        val r = recorder ?: return null
        recorder = null
        val file = target
        target = null
        runCatching {
            // stop() istisna atarsa dosya bozuktur: yüklemeye gönderme.
            r.stop()
            r.release()
            lastReleasedAtMs = android.os.SystemClock.elapsedRealtime()
            val f = file?.takeIf { it.exists() && it.length() > 0 } ?: return@synchronized null
            RecorderPort.Recorded(f, mimeOf(f))
        }.getOrElse { e ->
            DiagLog.e("voice", "kayit durdurulamadi", e)
            runCatching { r.release() }
            runCatching { file?.delete() }
            lastReleasedAtMs = android.os.SystemClock.elapsedRealtime()
            null
        }
    }

    override fun cancel() = synchronized(lock) { cancelLocked() }

    private fun cancelLocked() {
        val r = recorder ?: return
        recorder = null
        val file = target
        target = null
        runCatching { r.stop() }
        runCatching { r.release() }
        runCatching { file?.delete() }
        lastReleasedAtMs = android.os.SystemClock.elapsedRealtime()
    }

    /**
     * JARVIS-2 VAD: tepe genlik seviyesi — cihaz durmuşsa 0
     * (tepe genlik (getMaxAmplitude) kayıtlıyken çağrılmalı; try/catch güvenlik ağı).
     */
    override fun amplitude(): Int = synchronized(lock) {
        runCatching {
            recorder?.maxAmplitude?.coerceIn(0, 32_767) ?: 0
        }.getOrDefault(0)
    }

    companion object {
        private const val RELEASE_COOLDOWN_MS = 80L
    }

    private fun mimeOf(file: File): String =
        when (file.extension.lowercase()) {
            "ogg", "opus" -> "audio/ogg"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
}

/**
 * Çalma — [MediaPlayer] ile indirilen sesi çalar/durdurur.
 *
 * Ses `USAGE_MEDIA` + `CONTENT_TYPE_SPEECH`: konuşma için tonlanır, müzik
 * akışına düşer (kulaklıkta/telefon hoparlöründe aynı davranış).
 *
 * Tur-23: `frames` verilirse oynatma sırasında konum→kare eşlemesiyle REAL
 * RMS seviyesi üretilir ve kare hızında (~20 ms) `onLevel`'e bildirilir
 * (MediaPlayer'ın kendi seviye API'si YOK — ses dosyası önceden dilimlenir).
 */
class AndroidVoicePlayer : PlayerPort {

    private var player: MediaPlayer? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var levelTicker: Runnable? = null

    override fun play(
        file: File,
        onDone: () -> Unit,
        onError: (String) -> Unit,
        frames: List<Float>?,
        onLevel: (Float) -> Unit,
    ): Boolean {
        stop()
        return runCatching {
            val p = MediaPlayer()
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener {
                stop()
                onDone()
            }
            p.setOnErrorListener { _, what, extra ->
                DiagLog.w("voice", "mediaplayer hata what=$what extra=$extra")
                stop()
                onError("Ses çalınamadı (kod $what/$extra)")
                true
            }
            p.prepare()
            p.start()
            player = p
            // Seviye tick'ı: yalnız kare varsa (WAV ayrıştırılabilmişse).
            if (frames != null && frames.isNotEmpty()) {
                var prev: Float? = null
                val ticker = object : Runnable {
                    override fun run() {
                        val mp = player ?: return
                        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(-1L)
                        if (pos < 0) return
                        val i = SpeakLevelLogic.frameIndexAt(pos, frames.size)
                        val v = SpeakLevelLogic.smooth(prev, frames[i])
                        prev = v
                        onLevel(v)
                    }
                }
                levelTicker = ticker
                handler.postDelayed(ticker, SpeakLevelLogic.FRAME_MS)
            }
            true
        }.getOrElse { e ->
            DiagLog.e("voice", "ses calinamadi", e)
            stop()
            onError(e.message ?: "Ses çalınamadı")
            false
        }
    }

    override fun stop() {
        levelTicker?.let { handler.removeCallbacks(it) }
        levelTicker = null
        val p = player ?: return
        player = null
        runCatching { if (p.isPlaying) p.stop() }
        runCatching { p.release() }
    }

    /** Çalınıyor mu — UI düğmesi geri bildirimi. */
    val playing: Boolean get() = runCatching { player?.isPlaying == true }.getOrDefault(false)

    /** Ses uzunluğu (ms) — tanı satırı. */
    val durationMs: Int get() = runCatching { player?.duration ?: 0 }.getOrDefault(0)
}
