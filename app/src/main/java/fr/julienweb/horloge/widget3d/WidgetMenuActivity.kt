package fr.julienweb.horloge.widget3d

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.Toast
import fr.julienweb.horloge.MainActivity
import fr.julienweb.horloge.R

/**
 * Petit menu des widgets : les alarmes de l'Horloge du téléphone, ou les réglages de la montre touchée. Depuis la 3.4,
 * un toucher ouvre droit les alarmes ; ce menu ne sert plus que si aucune appli Horloge ne répond
 * ([PhoneClock.tap]). Le menu de l'appui long (supprimer, ajuster la taille) appartient au lanceur ; il peut y proposer
 * les mêmes réglages ([PlacedWidgets.offerSettings]).
 *
 * Fenêtre flottante sur l'accueil, centrée sur le widget quand le lanceur donne sa place (sourceBounds), au centre
 * de l'écran sinon. Toucher à côté, ou quitter l'accueil, la ferme.
 */
class WidgetMenuActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_widget_menu)
        setFinishOnTouchOutside(true)
        intent.sourceBounds?.let { b ->
            val root = findViewById<View>(R.id.menu_root)
            val screen = resources.displayMetrics
            root.measure(
                View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.AT_MOST),
            )
            val margin = (16 * screen.density).toInt()
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            window.attributes = window.attributes.apply {
                gravity = Gravity.TOP or Gravity.START
                x = (b.centerX() - root.measuredWidth / 2)
                    .coerceIn(margin, maxOf(margin, screen.widthPixels - root.measuredWidth - margin))
                y = (b.centerY() - root.measuredHeight / 2)
                    .coerceIn(margin, maxOf(margin, screen.heightPixels - root.measuredHeight - margin))
            }
        }
        findViewById<Button>(R.id.menu_alarm).setOnClickListener { open(PhoneClock.alarms(this)) }
        findViewById<Button>(R.id.menu_settings).setOnClickListener {
            open(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_WATCH).putExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, PlacedWidgets.MAIN),
            ))
        }
    }

    /** Le menu ne reste pas derrière l'appli ouverte, ni dans les applis récentes. */
    override fun onStop() {
        super.onStop()
        finish()
    }

    private fun open(target: Intent?) {
        if (target == null) Toast.makeText(this, R.string.menu_no_clock, Toast.LENGTH_LONG).show()
        else {
            startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }
}
