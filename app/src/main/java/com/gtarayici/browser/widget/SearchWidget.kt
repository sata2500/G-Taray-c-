package com.gtarayici.browser.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R

/** Ana ekran arama çubuğu: dokununca yeni sekmede arama; yanında gizli sekme ve QR kod. Ağ kullanmaz, kendini yenilemez. */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        fun open(action: String) = PendingIntent.getActivity(
            context,
            action.hashCode(),
            Intent(context, BrowserActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val views = RemoteViews(context.packageName, R.layout.widget_search).apply {
            setOnClickPendingIntent(R.id.widget_search, open(BrowserActivity.ACTION_NEW_TAB))
            setOnClickPendingIntent(R.id.widget_private, open(BrowserActivity.ACTION_NEW_PRIVATE_TAB))
            setOnClickPendingIntent(R.id.widget_qr, open(BrowserActivity.ACTION_SCAN_QR))
        }
        manager.updateAppWidget(ids, views)
    }

    companion object {
        /** Kullanılan ana ekran uygulaması, uygulama içinden parçacık eklemeyi destekliyor mu? */
        fun canPin(context: Context): Boolean = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

        /** Ana ekran uygulamasının "ekleyeyim mi?" penceresini açar. */
        fun pin(context: Context) {
            AppWidgetManager.getInstance(context)?.requestPinAppWidget(ComponentName(context, SearchWidget::class.java), null, null)
        }
    }
}
