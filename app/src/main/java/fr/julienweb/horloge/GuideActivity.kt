package fr.julienweb.horloge

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import fr.julienweb.horloge.wallpaper.WallpaperPicker
import fr.julienweb.horloge.widget3d.MenuZoneWidgetProvider

/**
 * Tutoriel, ouvert par le lien en tête des réglages : poser un widget, ou mieux, le fond animé puis
 * le widget invisible. Chaque étape a le bouton qui la fait ; « Régler les deux écrans » et « Choisir un modèle »
 * ouvrent les réglages au bon endroit, par-dessus : Retour ramène à l'étape en cours.
 */
class GuideActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        fitSystemBars()
        findViewById<View>(R.id.guide_back).setOnClickListener { finish() }
        findViewById<View>(R.id.guide_wallpaper).setOnClickListener { WallpaperPicker.open(this) }
        findViewById<View>(R.id.guide_screens).setOnClickListener { settings(MainActivity.ACTION_PHOTO) }
        findViewById<View>(R.id.guide_menu_zone).setOnClickListener { requestPin(MenuZoneWidgetProvider::class.java) }
        findViewById<View>(R.id.guide_models).setOnClickListener { settings(MainActivity.ACTION_MODELS) }
    }

    private fun settings(action: String) = startActivity(Intent(this, MainActivity::class.java).setAction(action))
}
