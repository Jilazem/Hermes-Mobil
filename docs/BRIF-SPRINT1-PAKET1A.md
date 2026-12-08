# Görev Brifi — Hermes Mobil v9.0 / Sprint 1 — Paket 1A

## Çalışma Ortamı (ZORUNLU)
- Çalışma dizini (izole worktree): `/Volumes/EX/80-YEREL/hermes-workspace/wt-v9-sprint1`
- Dal: `feat/v9-sprint1-temel` (baz: `origin/main` `f83d0e8`)
- `JAVA_HOME`: `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`
- `ANDROID_HOME`: `/Users/gokhanuzman/007-HERMES/20-ARACLAR/android-sdk` (zaten `local.properties` içinde ayarlı)
- Ana yol haritası referansı: `/Volumes/EX/80-YEREL/hermes-workspace/wt-v9-sprint1/docs/ROADMAP-V9.md`
- **KRİTİK:** Başka worktree'lere (`/Volumes/EX/80-YEREL/hermes-workspace/Hermes-Mobil` vb.) DOKUNMA; tüm düzenleme ve testler yalnız `wt-v9-sprint1` içinde yapılır. `git push` yapma, yalnızca yerel dalda commit veya temiz çalışma ağacı bırak.

## Yapılacaklar (5 Somut Adım)

### Adım 1 — Donanım Acil Durdurma (`AgentKillSwitch`)
- Dosya: `app/src/main/java/com/hermes/mobile/data/AgentKillSwitch.kt`
- Sorumluluk:
  - Thread-safe (`AtomicBoolean` + `StateFlow<KillSwitchState>`) acil durdurma durumu (`armed`, `tripped`, `reason`, `trippedAtMs`, `source`).
  - Tetik kaynakları enum'u: `VOLUME_DOWN_DOUBLE_TAP`, `VOICE_COMMAND`, `NOTIFICATION_ACTION`, `UI_BUTTON`, `SAFETY_GATE`.
  - `onVolumeDownKey(nowMs: Long): Boolean`: 600 ms penceresinde 2 kez Ses Kısma basıldığında otomatik `trip(VOLUME_DOWN_DOUBLE_TAP, ...)` tetikler.
  - `onVoiceTranscript(text: String): Boolean`: Türkçe/İngilizce acil durdurma ifadelerini ("dur", "durdur", "iptal et", "stop", "abort", "kill switch") yakalayıp tetikler.
  - `reset()` / `trip(source, reason)` / `assertNotTripped()` (veya `isTripped: Boolean`).
  - `PhoneTools.kt` içindeki `execute(...)` girişinde `AgentKillSwitch.isTripped` kontrolü ekle; tetikliyse aksiyonu çalıştırmadan net hata/iptal yanıtı dön.
- Test: `app/src/test/java/com/hermes/mobile/data/AgentKillSwitchTest.kt` (çift ses kısma zaman penceresi, tek basışta tetiklenmeme, sesli komutlar, reset, thread-safety).

### Adım 2 — Sert Android Onay Kapısı (`ActionSafetyGate`) ve Hash-Zincirli Güven Defteri (`TrustLedger`)
- Dosya 1: `app/src/main/java/com/hermes/mobile/data/ActionSafetyGate.kt`
  - LLM kararına bırakmadan Android katmanında çalışan deterministik güvenlik kapısı.
  - `evaluate(action: SafetyAction): SafetyDecision` -> `ALLOW`, `REQUIRE_CONFIRMATION(reason, riskLevel)`, `BLOCK(reason)`.
  - Kurallar:
    - `isSecureSurface == true` (`FLAG_SECURE` — banka/şifre/ödeme ekranı): daima `BLOCK("FLAG_SECURE korumalı ekran")`.
    - Hassas hedef metinleri/butonları ("gönder", "send", "öde", "pay", "satın al", "buy", "sil", "delete", "kaldır", "ara", "call", "havale", "eft", "onayla" + finans/mesajlaşma paketi): `REQUIRE_CONFIRMATION`.
    - Hassas uygulama paketleri listesi (bankacılık/ayarlar/şifre yöneticileri genişletilebilir allow/deny listesi).
- Dosya 2: `app/src/main/java/com/hermes/mobile/data/TrustLedger.kt`
  - Append-only, SHA-256 hash zincirli (`prevHash` + `timestampMs` + `actor` + `action` + `target` + `decision` -> `entryHash`) yerel denetim defteri.
  - JSONL dosyasına kalıcı yazma (constructor'da `File` veya in-memory destekli, Android bağımsız saf JVM'de de test edilebilir).
  - `verifyChain(): ChainVerificationResult` -> herhangi bir satır değiştirildiğinde veya silindiğinde `valid = false` ve bozuk index'i döner.
- Testler:
  - `app/src/test/java/com/hermes/mobile/data/ActionSafetyGateTest.kt`
  - `app/src/test/java/com/hermes/mobile/data/TrustLedgerTest.kt` (zincir doğrulama + satır tahrifatı tespiti testi zorunlu).

### Adım 3 — `PhoneTools.kt` `runBlocking` Ana İş Parçacığı Koruması ve Timeout
- `app/src/main/java/com/hermes/mobile/data/PhoneTools.kt` satır 541, 560, 585'teki `runBlocking` çağrılarını incele.
- Eşzamanlı sözleşmeyi bozmadan:
  - Main thread'den çağrılırsa ANR yaratmamak için güvenli `withTimeout` + `Dispatchers.IO` koruması (veya güvenli helper `execWithTimeout`) uygula.
  - Mevcut `PhoneTools` testlerinin tamamının yeşil kaldığını doğrula.

### Adım 4 — `AndroidManifest.xml` Temizliği
- `app/src/main/AndroidManifest.xml` satır 84'teki `android:appCategory="game"` satırını `android:appCategory="productivity"` olarak düzelt.

### Adım 5 — 16 KB ELF Page-Size Alignment Denetim Betiği ve Gerçek Rapor
- Dosya: `scripts/check_16kb_alignment.py`
  - `app/libs/*.aar` içindeki tüm `jni/arm64-v8a/*.so` ve `jni/x86_64/*.so` dosyalarının ELF64 program header `PT_LOAD` `p_align` değerlerini saf Python (`struct` + `zipfile`, harici araç gerekmeden) okuyup 16384 (16 KB) hizalı olup olmadığını denetler.
- Betiği gerçekten çalıştır ve çıktısını `docs/16KB-ALIGNMENT-REPORT.md` dosyasına yaz.

## Zorunlu Doğrulama ve Teslim
1. `python3 scripts/check_16kb_alignment.py` çalıştır ve çıktıyı `docs/16KB-ALIGNMENT-REPORT.md` olarak kaydet.
2. `JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew testDebugUnitTest --no-daemon` çalıştır ve %100 yeşil çıktıyı raporla (tüm eski + yeni testler).
3. `git status -s` ve `git diff --stat` ile yalnızca Paket 1A dosyalarının değiştiğini doğrula.
4. Değişiklikleri `feat/v9-sprint1-temel` dalında temiz bir commit olarak kaydet (push yapma).
