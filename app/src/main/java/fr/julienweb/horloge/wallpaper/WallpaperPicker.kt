package fr.julienweb.horloge.wallpaper

import android.app.Activity
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent

/**
 * Ouvre l'aperçu système du fond animé, où l'on choisit accueil, verrouillage ou les deux.
 * Sur HyperOS, Paramètres > Fond d'écran (appli Thèmes) ne liste pas les fonds animés des autres applis :
 * ce bouton est le seul chemin, d'où sa place en tête de l'appli et dans les raccourcis de l'icône.
 */
object WallpaperPicker {
    fun open(activity: Activity) {
        val component = ComponentName(activity, FlatClockWallpaperService::class.java)
        try {
            activity.startActivity(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component),
            )
        } catch (e: ActivityNotFoundException) {
            activity.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        }
    }
}
