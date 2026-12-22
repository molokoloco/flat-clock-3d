package fr.julienweb.horloge

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.Configuration
import android.content.res.Resources
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import java.lang.ref.WeakReference

/** Créé avant tout le reste (c'est le propre d'un ContentProvider) : retient l'activité à l'écran pour DebugReceiver. */
class DebugInit : ContentProvider(), Application.ActivityLifecycleCallbacks {

    override fun onCreate(): Boolean {
        (context!!.applicationContext as Application).registerActivityLifecycleCallbacks(this)
        return true
    }

    override fun onActivityResumed(activity: Activity) {
        current = WeakReference(activity)
        // Les touchers de la recette ne comptent pas pour le système : sans cela, il verrouille au bout de 2 min.
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override fun onActivityPaused(activity: Activity) { if (current?.get() === activity) current = null }

    /**
     * Taille du texte de l'appli seule (commande `police`), avant que l'activité ne gonfle ses vues : HyperOS refuse à
     * adb d'écrire `font_scale` dans les réglages du système. 0 = celle du système.
     */
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        val r = activity.resources
        val scale = fontScale.takeIf { it > 0f } ?: Resources.getSystem().configuration.fontScale
        if (r.configuration.fontScale == scale) return
        @Suppress("DEPRECATION")
        r.updateConfiguration(Configuration(r.configuration).apply { fontScale = scale }, r.displayMetrics)
    }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        var current: WeakReference<Activity>? = null
        var fontScale = 0f
    }
}
