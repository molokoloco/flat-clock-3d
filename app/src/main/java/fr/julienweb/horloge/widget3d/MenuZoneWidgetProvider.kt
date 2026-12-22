package fr.julienweb.horloge.widget3d

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import fr.julienweb.horloge.R

/**
 * Widget invisible : transparent à poser sur la montre du fond animé, à l'accueil. Le fond animé ne
 * reçoit pas les touchers de façon fiable ; ce widget les prend et ouvre le même menu que l'Horloge 3D (alarmes,
 * réglages), centré sur lui. Rien à redessiner : updatePeriodMillis = 0.
 */
class MenuZoneWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_menu_zone).apply {
            setOnClickPendingIntent(R.id.menu_zone, Clock3dWidgetProvider.menuIntent(context))
        }
        manager.updateAppWidget(ids, views)
    }
}
