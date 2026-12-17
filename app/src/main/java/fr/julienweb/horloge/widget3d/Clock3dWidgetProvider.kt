package fr.julienweb.horloge.widget3d

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import fr.julienweb.horloge.R
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.util.Calendar

/**
 * Widget « Horloge 3D » : l'écusson de flatClock3d figé à plat, dessiné par le même FlatClockRenderer que le
 * fond d'écran animé, posé sur le fond d'accueil (transparent, ombre portée comprise). Un widget ne lit pas
 * le capteur et ne redessine pas image par image : l'AnalogClock du système fait tourner les aiguilles
 * (ressources PNG à la même échelle). Calques de taille fixe : on ne redessine que pour la date, à minuit.
 */
class Clock3dWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(context, manager, it) }
        scheduleMidnight(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MIDNIGHT, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED -> {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, Clock3dWidgetProvider::class.java))
                ids.forEach { update(context, manager, it) }
                if (ids.isNotEmpty()) scheduleMidnight(context)
            }
        }
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
    }

    companion object {
        private const val TAG = "Clock3dWidget"
        private const val ACTION_MIDNIGHT = "fr.julienweb.horloge.widget3d.MIDNIGHT"

        fun update(context: Context, manager: AppWidgetManager, id: Int) {
            val t0 = System.currentTimeMillis()
            val layers = FlatClockRenderer(context).renderWidget(t0)
            val views = RemoteViews(context.packageName, R.layout.widget_clock3d).apply {
                setImageViewBitmap(R.id.body3d, layers.body)
                setImageViewBitmap(R.id.reflet3d, layers.reflet)
            }
            manager.updateAppWidget(id, views)
            Log.i(TAG, "widget $id : calques en ${System.currentTimeMillis() - t0} ms")
        }

        private fun midnightIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, Clock3dWidgetProvider::class.java).setAction(ACTION_MIDNIGHT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** La date est peinte dans l'écusson : redessin peu après minuit (alarme non exacte, sans réveil). */
        private fun scheduleMidnight(context: Context) {
            val next = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 1)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            context.getSystemService(AlarmManager::class.java)
                .setWindow(AlarmManager.RTC, next, 10 * 60 * 1000L, midnightIntent(context))
        }
    }
}
