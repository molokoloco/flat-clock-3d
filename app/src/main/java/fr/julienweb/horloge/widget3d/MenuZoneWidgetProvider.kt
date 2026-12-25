package fr.julienweb.horloge.widget3d

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import fr.julienweb.horloge.R

/**
 * Widget invisible : transparent à poser sur la montre du fond animé, à l'accueil. Le fond animé ne
 * reçoit pas les touchers de façon fiable ; ce widget les prend et ouvre directement les alarmes du téléphone (jusqu'à la 3.3,
 * il ouvrait le menu du widget Horloge 3D). Les réglages de la montre sont dans le menu de
 * l'appui long ([PlacedWidgets.offerSettings]). Rien à redessiner : updatePeriodMillis = 0.
 */
class MenuZoneWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { PlacedWidgets.offerSettings(context, manager, it) }
        val views = RemoteViews(context.packageName, R.layout.widget_menu_zone).apply {
            setOnClickPendingIntent(R.id.menu_zone, PhoneClock.tap(context, PlacedWidgets.MAIN))
        }
        manager.updateAppWidget(ids, views)
    }

    companion object {
        /** Autre appli d'alarme choisie, ou l'une d'elles installée ou retirée : le toucher la suit. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, MenuZoneWidgetProvider::class.java))
            if (ids.isNotEmpty()) MenuZoneWidgetProvider().onUpdate(context, manager, ids)
        }
    }
}
