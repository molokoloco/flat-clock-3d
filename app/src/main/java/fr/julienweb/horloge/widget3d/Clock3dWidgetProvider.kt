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
import fr.julienweb.horloge.Preset
import fr.julienweb.horloge.R
import fr.julienweb.horloge.SecondHand
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Ce qui est peint dans l'écusson change à heure fixe : la [date] à minuit ; les chiffres d'un cadran sur
 * 24 heures ([turns], voir [ClockStyle.numeral]) à minuit, midi et 13 h. Le premier de ces moments après [now],
 * une seconde plus tard ; null si rien ne change.
 */
internal fun nextRedraw(now: Long, date: Boolean, turns: Boolean): Long? {
    val hours = if (turns) listOf(0, 12, 13) else if (date) listOf(0) else return null
    return hours.minOf { hour ->
        Calendar.getInstance().run {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 1)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
            timeInMillis
        }
    }
}

/**
 * Widget « Horloge 3D » : l'écusson de flatClock3d figé à plat, dessiné par le même FlatClockRenderer que le
 * fond d'écran animé et avec les mêmes réglages ([ClockStyle]), posé sur le fond d'accueil (transparent, ombre portée
 * comprise). Un widget ne lit pas le capteur et ne redessine pas image par image : l'AnalogClock du système fait
 * tourner les aiguilles (ressources PNG à la même échelle). On ne redessine que pour la date, à minuit, pour les
 * chiffres d'un cadran sur 24 heures ([nextRedraw]), et quand un réglage change. Toucher le widget ouvre les alarmes
 * du téléphone ([PhoneClock.tap]) ; ses réglages sont dans le menu de l'appui long ([PlacedWidgets.offerSettings]).
 *
 * [preset] : modèle de départ d'un widget de la liste ([JulienWidgetProvider] et les autres), qui a ensuite sa propre
 * montre ([PlacedWidgets]) ; null, celui qui suit la montre du fond animé.
 */
open class Clock3dWidgetProvider(private val preset: Preset?) : AppWidgetProvider() {

    /** Celui du manifeste, posé avant la 3.4 aussi : il suit la montre du fond animé. */
    constructor() : this(null)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REDRAW, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED ->
                refresh(context)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) = PlacedWidgets.forget(context, ids)

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(redrawIntent(context, javaClass))
    }

    /** Le rendu (~0,3 s) se fait hors du fil principal ; goAsync garde le processus en vie jusqu'au bout. */
    private fun refresh(context: Context) {
        val pending = goAsync()
        renderer.execute {
            try { updateAll(context.applicationContext, preset) } finally { pending?.finish() }
        }
    }

    companion object {
        private const val TAG = "Clock3dWidget"
        /** Nom d'avant la 3.7, quand il n'y avait que minuit : une alarme déjà posée reste la même à la mise à jour. */
        private const val ACTION_REDRAW = "fr.julienweb.horloge.widget3d.MIDNIGHT"
        /** Un curseur qui glisse ne redessine le widget qu'une fois posé. */
        private const val SETTLE_MS = 500L
        private const val VARIANTS = 4
        private const val MENU_CODE = 1000
        /** Widgets de modèle : un seul compte pour tous, deux d'entre eux peuvent être réglés à l'identique. */
        private const val MODEL_VARIANTS = 6

        /** Un seul fil : les rendus se suivent, le dernier réglage a toujours le dernier mot. */
        private val renderer = Executors.newSingleThreadExecutor()
        private val handler = Handler(Looper.getMainLooper())
        private var waiting: Runnable? = null
        private var waitingId = PlacedWidgets.MAIN

        /**
         * Réglage changé, pour le widget de modèle [id], ou pour ceux qui suivent le fond animé ([PlacedWidgets.MAIN]) :
         * un seul redessin, [SETTLE_MS] après le dernier changement. Fil principal.
         */
        fun refreshSoon(context: Context, id: Int = PlacedWidgets.MAIN) {
            if (id != waitingId) flush()
            waiting?.let { handler.removeCallbacks(it) }
            waitingId = id
            val app = context.applicationContext
            waiting = Runnable {
                waiting = null
                renderer.execute {
                    if (id == PlacedWidgets.MAIN) updateAll(app, null)
                    else PlacedWidgets.list(app).firstOrNull { it.first == id }?.let { updateAll(app, it.second, id) }
                }
            }.also { handler.postDelayed(it, SETTLE_MS) }
        }

        /** L'écran des réglages se ferme, ou passe à une autre montre : le redessin en attente part tout de suite. */
        fun flush() {
            waiting?.let { handler.removeCallbacks(it); it.run() }
        }

        /** L'appli d'alarme a changé (choisie, installée ou retirée) : tous les widgets repartent avec le bon toucher. */
        fun refreshAlarms(context: Context) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences("widget3d", Context.MODE_PRIVATE)
            val clock = PhoneClock.alarms(app)?.component?.flattenToString().orEmpty()
            if (prefs.getString("alarmes", null) == clock) return
            renderer.execute {
                updateAll(app, null)
                Preset.entries.forEach { updateAll(app, it) }
                prefs.edit().putString("alarmes", clock).apply()
            }
        }

        /** Redessine les widgets de [preset] posés, ou le seul widget [only]. Même montre : un seul rendu. */
        private fun updateAll(context: Context, preset: Preset?, only: Int? = null) {
            val manager = AppWidgetManager.getInstance(context)
            val provider = PlacedWidgets.provider(preset)
            val ids = manager.getAppWidgetIds(ComponentName(context, provider)).toList()
            if (ids.isEmpty()) return
            val styles = ids.associateWith {
                if (preset == null) ClockStyle.load(context) else PlacedWidgets.load(context, it, preset)
            }
            ids.filter { only == null || it == only }.groupBy(styles::getValue).forEach { (style, same) ->
                draw(context, manager, preset, style, same)
            }
            val next = nextRedraw(System.currentTimeMillis(), styles.values.any { it.date }, styles.values.any { it.turns })
            val alarms = context.getSystemService(AlarmManager::class.java)
            val intent = redrawIntent(context, provider)
            // Alarme non exacte, sans réveil : au plus tard 10 minutes après, ou au prochain allumage de l'écran.
            if (next == null) alarms.cancel(intent) else alarms.setWindow(AlarmManager.RTC, next, 10 * 60 * 1000L, intent)
        }

        private fun draw(context: Context, manager: AppWidgetManager, preset: Preset?, style: ClockStyle, ids: List<Int>) {
            val t0 = System.currentTimeMillis()
            val layers = FlatClockRenderer(context).apply { this.style = style }.renderWidget(t0)
            makeUnique(context, layers, preset)
            val layout = layoutFor(style)
            for (id in ids) {
                PlacedWidgets.offerSettings(context, manager, id)
                manager.updateAppWidget(id, RemoteViews(context.packageName, layout).apply {
                    setImageViewBitmap(R.id.body3d, layers.body)
                    setImageViewBitmap(R.id.reflet3d, layers.reflet)
                    setOnClickPendingIntent(
                        R.id.reflet3d, PhoneClock.tap(context, if (preset == null) PlacedWidgets.MAIN else id),
                    )
                })
            }
            Log.i(TAG, "${preset?.id ?: "fond animé"} : ${ids.size} widget(s), " +
                "${context.resources.getResourceEntryName(layout)} : ${System.currentTimeMillis() - t0} ms")
        }

        /**
         * Le lanceur HyperOS garde les images reçues d'après leur contenu et en ressort une déjà libérée quand on
         * revient au réglage d'avant (A, B, A) : le cadran disparaît et un second envoi identique n'y change rien
         * (20/12/2026). On ne lui envoie donc jamais deux fois de suite les mêmes pixels : l'opacité tourne sur
         * [VARIANTS] valeurs, de 255 à 252 sur 255, ce qui ne se voit pas. Les widgets
         * de modèle comptent à part, de 251 à 246 : jamais les pixels du widget qui suit le fond animé.
         */
        private fun makeUnique(context: Context, layers: FlatClockRenderer.WidgetLayers, preset: Preset?) {
            val prefs = context.getSharedPreferences("widget3d", Context.MODE_PRIVATE)
            val key = if (preset == null) "envoi" else "envoi_modeles"
            val turn = (prefs.getInt(key, 0) + 1) % if (preset == null) VARIANTS else MODEL_VARIANTS
            prefs.edit().putInt(key, turn).apply()
            val fade = if (preset == null) turn else VARIANTS + turn
            if (fade == 0) return
            for (layer in listOf(layers.body, layers.reflet)) {
                Canvas(layer).drawColor(Color.argb(255 - fade, 0, 0, 0), PorterDuff.Mode.DST_IN)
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
         * vers une activité non exportée de l'appli : rien d'autre ne peut en être tiré. [id] : widget dont le menu
         * ouvre les réglages ; un code par widget, sinon Android leur donnerait la même intention.
         */
        internal fun menuIntent(context: Context, id: Int): PendingIntent = PendingIntent.getActivity(
            context, MENU_CODE + id,
            Intent(context, WidgetMenuActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun redrawIntent(context: Context, provider: Class<*>): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, provider).setAction(ACTION_REDRAW),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
