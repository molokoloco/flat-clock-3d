package fr.julienweb.horloge.widget3d

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.RemoteViews
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.Ink
import fr.julienweb.horloge.R
import fr.julienweb.horloge.SecondHand
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Widget « Horloge 3D » : l'écusson de flatClock3d figé à plat, dessiné par le même FlatClockRenderer que le
 * fond d'écran animé et avec les mêmes réglages ([ClockStyle]), posé sur le fond d'accueil (transparent, ombre portée
 * comprise). Un widget ne lit pas le capteur et ne redessine pas image par image : l'AnalogClock du système fait
 * tourner les aiguilles (ressources PNG à la même échelle). On ne redessine que pour la date, à minuit, et quand un
 * réglage change. Toucher le widget ouvre un petit menu : alarmes, réglages ([WidgetMenuActivity]).
 */
class Clock3dWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_MIDNIGHT, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED ->
                refresh(context)
        }
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
    }

    /** Le rendu (~0,3 s) se fait hors du fil principal ; goAsync garde le processus en vie jusqu'au bout. */
    private fun refresh(context: Context) {
        val pending = goAsync()
        renderer.execute {
            try { updateAll(context.applicationContext) } finally { pending?.finish() }
        }
    }

    companion object {
        private const val TAG = "Clock3dWidget"
        private const val ACTION_MIDNIGHT = "fr.julienweb.horloge.widget3d.MIDNIGHT"
        /** Un curseur qui glisse ne redessine le widget qu'une fois posé. */
        private const val SETTLE_MS = 500L
        private const val VARIANTS = 4

        /** Un seul fil : les rendus se suivent, le dernier réglage a toujours le dernier mot. */
        private val renderer = Executors.newSingleThreadExecutor()
        private val handler = Handler(Looper.getMainLooper())
        private var waiting: Runnable? = null

        /** Réglage changé : un seul redessin, [SETTLE_MS] après le dernier changement. Fil principal. */
        fun refreshSoon(context: Context) {
            waiting?.let { handler.removeCallbacks(it) }
            val app = context.applicationContext
            waiting = Runnable { waiting = null; renderer.execute { updateAll(app) } }
                .also { handler.postDelayed(it, SETTLE_MS) }
        }

        /** L'écran des réglages se ferme : le redessin en attente part tout de suite. */
        fun flush() {
            waiting?.let { handler.removeCallbacks(it); it.run() }
        }

        private fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, Clock3dWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val t0 = System.currentTimeMillis()
            val style = ClockStyle.load(context)
            val layers = FlatClockRenderer(context).apply { this.style = style }.renderWidget(t0)
            makeUnique(context, layers)
            val layout = layoutFor(style)
            val views = RemoteViews(context.packageName, layout).apply {
                setImageViewBitmap(R.id.body3d, layers.body)
                setImageViewBitmap(R.id.reflet3d, layers.reflet)
                setOnClickPendingIntent(R.id.reflet3d, menuIntent(context))
            }
            manager.updateAppWidget(ids, views)
            if (style.date) scheduleMidnight(context)
            else context.getSystemService(AlarmManager::class.java).cancel(midnightIntent(context))
            Log.i(TAG, "${ids.size} widget(s), ${context.resources.getResourceEntryName(layout)} : " +
                "${System.currentTimeMillis() - t0} ms")
        }

        /**
         * Le lanceur HyperOS garde les images reçues d'après leur contenu et en ressort une déjà libérée quand on
         * revient au réglage d'avant (A, B, A) : le cadran disparaît et un second envoi identique n'y change rien
         * (20/12/2026). On ne lui envoie donc jamais deux fois de suite les mêmes pixels : l'opacité tourne sur
         * [VARIANTS] valeurs, de 255 à 252 sur 255, ce qui ne se voit pas.
         */
        private fun makeUnique(context: Context, layers: FlatClockRenderer.WidgetLayers) {
            val prefs = context.getSharedPreferences("widget3d", Context.MODE_PRIVATE)
            val turn = (prefs.getInt("envoi", 0) + 1) % VARIANTS
            prefs.edit().putInt("envoi", turn).apply()
            if (turn == 0) return
            for (layer in listOf(layers.body, layers.reflet)) {
                Canvas(layer).drawColor(Color.argb(255 - turn, 0, 0, 0), PorterDuff.Mode.DST_IN)
            }
        }

        /**
         * Une mise en page par jeu d'aiguilles : le lanceur HyperOS refuse les aiguilles en bitmap, il ne prend que des
         * ressources. Générées avec leurs PNG par tools/gen-clock3d-hands.py.
         */
        private fun layoutFor(s: ClockStyle): Int = when (s.ink) {
            Ink.TRANSLUCENT -> if (s.lightDial) when (s.second) {
                SecondHand.MATCHED -> R.layout.widget_clock3d_sombre_assortie
                SecondHand.RED -> R.layout.widget_clock3d_sombre_rouge
                SecondHand.NONE -> R.layout.widget_clock3d_sombre_sans
            } else when (s.second) {
                SecondHand.MATCHED -> R.layout.widget_clock3d
                SecondHand.RED -> R.layout.widget_clock3d_clair_rouge
                SecondHand.NONE -> R.layout.widget_clock3d_clair_sans
            }
            Ink.WHITE -> when (s.second) {
                SecondHand.MATCHED -> R.layout.widget_clock3d_blanc_assortie
                SecondHand.RED -> R.layout.widget_clock3d_blanc_rouge
                SecondHand.NONE -> R.layout.widget_clock3d_blanc_sans
            }
            Ink.BLACK -> when (s.second) {
                SecondHand.MATCHED -> R.layout.widget_clock3d_noir_assortie
                SecondHand.RED -> R.layout.widget_clock3d_noir_rouge
                SecondHand.NONE -> R.layout.widget_clock3d_noir_sans
            }
        }

        /**
         * Modifiable : le lanceur y ajoute la place du widget (sourceBounds), où le menu s'ouvre. Intention explicite,
         * vers une activité non exportée de l'appli : rien d'autre ne peut en être tiré.
         */
        internal fun menuIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 2,
            Intent(context, WidgetMenuActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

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
