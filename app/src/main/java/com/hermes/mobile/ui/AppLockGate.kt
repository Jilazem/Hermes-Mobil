package com.hermes.mobile.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hermes.mobile.ui.theme.HermesColors

/** Biyometrik kilit karar mantığı — Android sınıflarından bağımsız, test edilebilir. */
internal object AppLockLogic {
    /** Uygulama kısa bir sistem penceresine (izin/share) döndüğünde hemen kilitlenmesin. */
    const val GRACE_MS: Long = 20_000L

    fun shouldRelock(
        enabled: Boolean,
        authenticated: Boolean,
        stoppedAtMs: Long,
        nowMs: Long,
        graceMs: Long = GRACE_MS,
    ): Boolean =
        enabled && authenticated && stoppedAtMs >= 0L && nowMs - stoppedAtMs >= graceMs

    fun shouldAutoPrompt(
        enabled: Boolean,
        authenticated: Boolean,
        deviceSecure: Boolean,
        prompting: Boolean,
        denied: Boolean,
    ): Boolean =
        enabled && !authenticated && deviceSecure && !prompting && !denied
}

/**
 * Uygulama açılışında ve uzun arka plan dönüşünde cihaz kilidini sorar.
 *
 * - `biometricLock` ayarı açıkken içerik `KeyguardManager` doğrulaması olmadan çizilmez.
 * - Ayar açıkken pencere `FLAG_SECURE` ile ekran görüntüsü / son uygulamalar
 *   önizlemesinden korunur.
 * - Cihazda PIN/parmak izi ayarlı değilse kullanıcıya güvenlik ayarları yolu
 *   ve kilidi kapatma seçeneği gösterilir; kilitli ekranda çıkış yolu yoktur.
 */
@Composable
internal fun AppLockGate(
    enabled: Boolean,
    onDisable: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyguard = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    val deviceSecure = remember(keyguard) { keyguard?.isDeviceSecure == true }

    var authenticated by rememberSaveable { mutableStateOf(!enabled) }
    var stoppedAt by rememberSaveable { mutableLongStateOf(-1L) }
    var prompting by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var resumeTick by remember { mutableIntStateOf(0) }

    val credentialLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        prompting = false
        if (result.resultCode == Activity.RESULT_OK) {
            authenticated = true
            denied = false
            stoppedAt = -1L
        } else {
            authenticated = false
            denied = true
        }
    }

    val lockTitle = S.t2("Hermes kilitli", "Hermes is locked")
    val lockDescription = S.t2("Devam etmek için cihaz kilidini aç", "Unlock your device to continue")

    @Suppress("DEPRECATION")
    fun launchPrompt() {
        if (!enabled || prompting || !deviceSecure) return
        val intent = keyguard?.createConfirmDeviceCredentialIntent(lockTitle, lockDescription) ?: return
        prompting = true
        denied = false
        runCatching { credentialLauncher.launch(intent) }
            .onFailure { prompting = false }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    stoppedAt = SystemClock.elapsedRealtime()
                }
                Lifecycle.Event.ON_START -> {
                    if (enabled) {
                        if (AppLockLogic.shouldRelock(
                                enabled = enabled,
                                authenticated = authenticated,
                                stoppedAtMs = stoppedAt,
                                nowMs = SystemClock.elapsedRealtime(),
                            )
                        ) {
                            authenticated = false
                            denied = false
                        }
                        stoppedAt = -1L
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    resumeTick++
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            authenticated = true
            denied = false
            prompting = false
        }
    }

    LaunchedEffect(resumeTick, enabled, authenticated, deviceSecure) {
        if (resumeTick > 0 && AppLockLogic.shouldAutoPrompt(
                enabled = enabled,
                authenticated = authenticated,
                deviceSecure = deviceSecure,
                prompting = prompting,
                denied = denied,
            )
        ) {
            launchPrompt()
        }
    }

    DisposableEffect(activity, enabled) {
        if (activity != null) {
            if (enabled) {
                activity.window.setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE,
                )
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose {
            if (activity != null && enabled) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    if (enabled && !authenticated) {
        AppLockScreen(
            deviceSecure = deviceSecure,
            denied = denied,
            onUnlock = { launchPrompt() },
            onOpenSecuritySettings = {
                // Cihazda güvenlik ayarları ekranı yoksa uygulama kilit ekranında kalır.
                try {
                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                } catch (e: Exception) {
                    android.util.Log.w("HermesAppLock", "Güvenlik ayarları açılamadı", e)
                }
            },
            onDisable = {
                authenticated = true
                prompting = false
                denied = false
                onDisable()
            },
        )
    } else {
        content()
    }
}

@Composable
private fun AppLockScreen(
    deviceSecure: Boolean,
    denied: Boolean,
    onUnlock: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onDisable: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HermesColors.Background)
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.Lock,
            contentDescription = null,
            tint = HermesColors.Focus,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            S.t2("Hermes kilitli", "Hermes is locked"),
            color = HermesColors.TextPrimary,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        if (!deviceSecure) {
            Text(
                S.t2(
                    "Cihazda PIN, desen veya biyometrik kilit ayarlı değil. " +
                        "Önce cihaz güvenliğini ayarla ya da uygulama kilidini kapat.",
                    "No PIN, pattern or biometric lock is set on this device. " +
                        "Set up device security first or turn off the app lock.",
                ),
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onOpenSecuritySettings) {
                Text(S.t2("Cihaz güvenliği ayarları", "Device security settings"), color = HermesColors.TextPrimary)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onDisable) {
                Text(S.t2("Kilidi kapat ve devam et", "Turn off lock and continue"), color = HermesColors.TextPrimary)
            }
        } else {
            Text(
                if (denied) {
                    S.t2(
                        "Kimlik doğrulanmadı. Tekrar dene veya uygulamayı arka plana gönder.",
                        "Verification failed. Try again or move the app to the background.",
                    )
                } else {
                    S.t2(
                        "Devam etmek için parmak izi, yüz veya cihaz kilidini kullan.",
                        "Use fingerprint, face or device credential to continue.",
                    )
                },
                color = HermesColors.TextMuted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onUnlock) {
                Text(S.t2("Kilidi aç", "Unlock"), color = HermesColors.OnAccent)
            }
        }
    }
}
