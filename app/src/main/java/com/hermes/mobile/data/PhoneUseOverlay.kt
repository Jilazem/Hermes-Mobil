package com.hermes.mobile.data

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.hermes.mobile.data.bots.AskKind
import com.hermes.mobile.data.bots.LocalBotEngine
import com.hermes.mobile.data.bots.PhoneRun
import com.hermes.mobile.data.bots.PhoneUseLive
import com.hermes.mobile.ui.bots.botOrbBitmap
import com.hermes.mobile.ui.bots.look
import com.hermes.mobile.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Bot başka uygulamadayken telefonun üstünde duran kart: ne yaptığı, tek dokunuşla Durdur
 * ve gerektiğinde izin sorusu. Erişilebilirlik katmanıdır; ek izin istemez, botun okuduğu
 * ekrana girmez.
 */
class PhoneUseOverlay(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val wm = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private var card: View? = null
    private var shownKey = ""
    private val hide = Runnable { PhoneUseLive.run.value?.takeIf { it.result != null }?.let { PhoneUseLive.dismiss(it.runId) } }

    fun start() { scope.launch { PhoneUseLive.run.collect { render(it) } } }
    fun stop() { scope.cancel(); main.removeCallbacks(hide); main.removeCallbacks(recheck); remove() }

    private val recheck = Runnable { render(PhoneUseLive.run.value) }

    private fun remove() { card?.let { v -> runCatching { wm.removeView(v) } }; card = null; shownKey = "" }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), service.resources.displayMetrics).toInt()

    private fun render(run: PhoneRun?) {
        main.removeCallbacks(hide)
        main.removeCallbacks(recheck)
        if (run == null) { remove(); return }
        // Botun sohbeti zaten açıksa aynı kart orada; üstteki başlığı ve geri düğmesini örtmesin.
        if (Notifier.appVisible && LocalBotEngine.visibleConversation == run.conversationId) { remove(); if (run.result == null) main.postDelayed(recheck, 700); return }
        val key = "${run.runId}|${run.now}|${run.ask?.id}|${run.result}"
        if (key == shownKey) return
        val view = runCatching { build(run) }.getOrElse { DiagLog.w("bots", "bot kartı çizilemedi: ${it.javaClass.simpleName}"); return }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = dp(34); title = "Hermes bot" }
        val old = card
        runCatching { wm.addView(view, params) }.onSuccess { card = view; shownKey = key; old?.let { v -> runCatching { wm.removeView(v) } } }
            .onFailure { DiagLog.w("bots", "bot kartı eklenemedi: ${it.javaClass.simpleName}") }
        if (run.result != null) main.postDelayed(hide, 15_000)
    }

    private fun build(run: PhoneRun): View {
        val (pal, wing) = run.bot.look()
        val ask = run.ask
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.parseColor("#101428")); setStroke(dp(1), Color.parseColor(if (ask != null) "#FFB84D" else "#3A4270")) }
            setPadding(dp(10), dp(8), dp(12), dp(if (ask != null) 12 else 8))
            elevation = dp(8).toFloat()
        }
        val row = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(ImageView(service).apply { setImageBitmap(botOrbBitmap(pal, wing, dp(44), plain = true, waiting = ask != null)) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val words = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        words.addView(label(run.bot.name + if (ask != null) tr(" soruyor", " asks") else "", 14f, "#FFFFFF", bold = true, lines = 1))
        words.addView(label(run.result ?: if (ask != null) ask.kind.title else run.now.ifBlank { tr("Başlıyor", "Starting") }, 13f, "#B8C0E0", lines = if (run.result != null) 4 else 2))
        row.addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (run.result != null) {
            row.addView(button(tr("Sohbeti aç", "Open chat"), "#A6A1F8", "#0A0D1C") { openChat(run); PhoneUseLive.dismiss(run.runId) })
        } else row.addView(button(tr("Durdur", "Stop"), "#FF6B7A", "#16060A") { LocalBotEngine.stop(run.conversationId) })
        box.addView(row)
        if (ask != null) {
            box.addView(label(if (ask.kind == AskKind.Hands) "${ask.what}." else tr("${ask.what}. Yapayım mı?", "${ask.what}. Should I?"), 15f, "#FFFFFF", lines = 9).apply { setPadding(dp(6), dp(8), dp(6), dp(10)) })
            // Hangi iş için sorduğu: kullanıcının kendi sözü, ekrandan okunan bir metin değil.
            if (run.task.isNotBlank()) box.addView(label(tr("İş: ${run.task}", "Task: ${run.task}"), 12f, "#8F98C4", lines = 2).apply { setPadding(dp(6), 0, dp(6), dp(10)) })
            val buttons = LinearLayout(service)
            buttons.addView(button(if (ask.kind == AskKind.Hands) tr("Vazgeç", "Cancel") else tr("Hayır", "No"), "#2A3052", "#FFFFFF", big = true) { PhoneUseLive.answer(ask.id, false) }, LinearLayout.LayoutParams(0, dp(48), 1f))
            buttons.addView(View(service), LinearLayout.LayoutParams(dp(10), 1))
            buttons.addView(button(if (ask.kind == AskKind.Hands) tr("Geçtim", "Done") else tr("Evet, yap", "Yes, do it"), "#FFB84D", "#1C1200", big = true) { PhoneUseLive.answer(ask.id, true) }, LinearLayout.LayoutParams(0, dp(48), 1f))
            box.addView(buttons)
        }
        return LinearLayout(service).apply { setPadding(dp(10), 0, dp(10), 0); clipToPadding = false; addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
    }

    private fun openChat(run: PhoneRun) = runCatching {
        service.startActivity(Intent(service, com.hermes.mobile.MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra("hermes_action", "bot:${run.bot.id}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private fun label(t: String, sp: Float, color: String, bold: Boolean = false, lines: Int = 2) = TextView(service).apply {
        text = t; textSize = sp; setTextColor(Color.parseColor(color)); maxLines = lines; ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun button(t: String, back: String, front: String, big: Boolean = false, onClick: () -> Unit) = TextView(service).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.parseColor(front)); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val shape = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.parseColor(back)) }
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#55FFFFFF")), shape, null)
        setPadding(dp(16), dp(12), dp(16), dp(12)); minHeight = dp(if (big) 48 else 44); isClickable = true
        // Üstünü başka bir pencere örterse dokunuş geçmez (sahte kart tuzağı).
        filterTouchesWhenObscured = true
        setOnClickListener { onClick() }
    }
}
