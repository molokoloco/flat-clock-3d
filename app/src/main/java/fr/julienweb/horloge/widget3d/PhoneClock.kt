package fr.julienweb.horloge.widget3d

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.provider.AlarmClock
import fr.julienweb.horloge.ClockPrefs

/** Les alarmes de l'appli Horloge du téléphone, sans permission et sans fenêtre de choix. */
object PhoneClock {

    /**
     * Applis Horloge qui savent montrer leurs alarmes, la préférée d'abord : celle choisie dans les réglages, sinon
     * celle par défaut dans Android, sinon une qui ouvre droit sur ses alarmes. Celle de Xiaomi exige pour cela la
     * permission SET_ALARM ; l'appli n'en demande aucune, elle passe donc après (l'Horloge de Google, installée en plus, est préférée).
     */
    fun all(context: Context): List<ActivityInfo> {
        val pm = context.packageManager
        val ask = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        val picked = ClockPrefs.of(context).getString(ClockPrefs.KEY_ALARM_APP, null)
        val usual = pm.resolveActivity(ask, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        return pm.queryIntentActivities(ask, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo }
            .distinctBy { it.packageName }
            .sortedWith(
                compareByDescending<ActivityInfo> { it.packageName == picked }
                    .thenByDescending { it.packageName == usual }
                    .thenByDescending { allowed(context, it) }
                    .thenBy { it.packageName },
            )
    }

    /** Intention à ouvrir, null si aucune Horloge n'est installée. À défaut de ses alarmes, l'appli par son icône. */
    fun alarms(context: Context): Intent? {
        val clock = all(context).firstOrNull() ?: return null
        val intent = if (allowed(context, clock)) {
            Intent(AlarmClock.ACTION_SHOW_ALARMS).setClassName(clock.packageName, clock.name)
        } else context.packageManager.getLaunchIntentForPackage(clock.packageName)
        return intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Toucher d'un widget : droit sur les alarmes. Aucune appli Horloge ne répond : le petit menu,
     * qui le dit et mène aux réglages du widget [id].
     */
    fun tap(context: Context, id: Int): PendingIntent {
        val intent = alarms(context) ?: return Clock3dWidgetProvider.menuIntent(context, id)
        return PendingIntent.getActivity(
            context, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun allowed(context: Context, activity: ActivityInfo): Boolean {
        val permission = activity.permission ?: return true
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}
