package fr.julienweb.horloge

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Toast

// Ce que les réglages (MainActivity) et le tutoriel (GuideActivity) ont en commun.

/**
 * Bord à bord, imposé dès `targetSdk 36` (Android 16 ignore `windowOptOutEdgeToEdgeEnforcement`) : la fenêtre
 * passe sous la barre d'état et la barre de navigation. Le contenu s'en écarte ; son fond (`ground`) reste dessous,
 * comme l'ancienne couleur des barres.
 */
internal fun Activity.fitSystemBars() {
    val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    root.setOnApplyWindowInsetsListener { v, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsets.CONSUMED
    }
}

/** Demande au lanceur de poser le widget [cls] ; s'il refuse, dit comment le faire à la main. */
internal fun Activity.requestPin(cls: Class<*>) {
    val manager = getSystemService(AppWidgetManager::class.java)
    val asked = manager.isRequestPinAppWidgetSupported &&
        manager.requestPinAppWidget(ComponentName(this, cls), null, null)
    if (!asked) Toast.makeText(this, R.string.pin_unsupported, Toast.LENGTH_LONG).show()
}
