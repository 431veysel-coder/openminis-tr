package com.openminis.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.openminis.app.MainActivity
import com.openminis.app.R
import com.openminis.app.miniapp.platform.MiniAppWidgetStore
import org.json.JSONObject

/**
 * [T-miniapp-platform] Ana ekran MiniApp widget'ı (2×1).
 *
 * `minis.widget.set({title, text})` en son hangi MiniApp'ten geldiyse onun
 * başlık/metnini gösterir; dokununca o MiniApp'in görüntüleyicisi açılır.
 */
class MiniappWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) render(context, appWidgetManager, id)
    }

    private fun render(context: Context, appWidgetManager: AppWidgetManager, widgetId: Int) {
        // Widget'a bağlı MiniApp varsa onun verisi, yoksa en son gönderen.
        val bound = boundApp(context, widgetId)
        val latest = bound?.let { it to MiniAppWidgetStore.get(context, it) } ?: latestWidget(context)
        val appId = latest?.first
        val data = latest?.second
        val intent = if (appId != null) {
            Intent(Intent.ACTION_VIEW, Uri.parse("minis://miniapp/" + Uri.encode(appId))).apply {
                setClass(context, MainActivity::class.java)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse("minis://action/new_chat")).apply {
                setClass(context, MainActivity::class.java)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val pending = PendingIntent.getActivity(
            context, 1, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val views = RemoteViews(context.packageName, R.layout.widget_miniapp)
        views.setTextViewText(R.id.widget_miniapp_title, data?.optString("title")?.ifBlank { null } ?: "MiniApp")
        views.setTextViewText(R.id.widget_miniapp_text, data?.optString("text")?.ifBlank { null } ?: "MiniApp'ten widget metni gönderin")
        views.setOnClickPendingIntent(R.id.widget_miniapp_root, pending)
        appWidgetManager.updateAppWidget(widgetId, views)
    }

    companion object {
        /** `minis.widget.set` sonrası tüm widget'ları tazele. */
        fun refresh(context: Context) {
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(context, MiniappWidgetProvider::class.java))
            if (ids.isEmpty()) return
            MiniappWidgetProvider().onUpdate(context, mgr, ids)
        }

        private const val PREFS = "miniapp_widget_bind"

        /** Widget id → bağlı MiniApp id (null = "en son gönderen"). */
        fun boundApp(context: Context, widgetId: Int): String? =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(widgetId.toString(), null)

        fun bind(context: Context, widgetId: Int, appId: String?) {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (appId == null) p.edit().remove(widgetId.toString()).apply()
            else p.edit().putString(widgetId.toString(), appId).apply()
            refresh(context)
        }

        private fun latestWidget(context: Context): Pair<String, JSONObject>? {
            val prefs = context.applicationContext.getSharedPreferences("miniapp_widgets", Context.MODE_PRIVATE)
            val latestId = prefs.getString("__latest", null) ?: return null
            val raw = prefs.getString(latestId, null) ?: return null
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            return latestId to o
        }
    }
}
