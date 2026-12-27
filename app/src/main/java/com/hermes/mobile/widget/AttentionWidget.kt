package com.hermes.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.hermes.mobile.R
import com.hermes.mobile.data.AttentionSnapshot

/** Widget metinleri (saf, birim testli). */
object AttentionWidgetText {
    fun headline(counts: AttentionSnapshot.Counts): String =
        if (counts.needsYou > 0) "${counts.needsYou} senden bekliyor" else "Senden bekleyen yok"

    fun detail(counts: AttentionSnapshot.Counts): String {
        val parts = ArrayList<String>()
        if (counts.unread > 0) parts += "${counts.unread} okunmamış"
        if (counts.working > 0) parts += "${counts.working} çalışıyor"
        return if (parts.isEmpty()) "Her şey yolunda" else parts.joinToString(" · ")
    }
}

/**
 * 5. aşama: ana ekran widget'ı. Uygulama açıkken hesaplanan sayıları
 * ([AttentionSnapshot]) gösterir; dokununca Bugün ekranı açılır.
 */
class AttentionWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context)) }
    }

    companion object {
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, AttentionWidget::class.java))
            if (ids.isEmpty()) return
            val v = views(context)
            ids.forEach { manager.updateAppWidget(it, v) }
        }

        private fun views(context: Context): RemoteViews {
            val counts = AttentionSnapshot.read(context)
            val open = PendingIntent.getActivity(
                context,
                4_902,
                Intent(context, com.hermes.mobile.MainActivity::class.java)
                    .putExtra("hermes_action", "today")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return RemoteViews(context.packageName, R.layout.widget_attention).apply {
                setTextViewText(R.id.widget_needs, AttentionWidgetText.headline(counts))
                setTextViewText(R.id.widget_detail, AttentionWidgetText.detail(counts))
                setOnClickPendingIntent(R.id.widget_root, open)
            }
        }
    }
}
