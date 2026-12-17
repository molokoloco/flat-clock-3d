package fr.julienweb.horloge

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews

/**
 * Widget horloge. Le système anime seul les aiguilles de l'AnalogClock :
 * pas de service, d'alarme ni de boucle, updatePeriodMillis = 0.
 */
class ClockWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, RemoteViews(context.packageName, R.layout.widget_clock))
    }
}
