package fr.julienweb.horloge.widget3d

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.Preset

/*
 * Un widget par modèle dans la liste du lanceur.
 * Android ne montre dans cette liste que des récepteurs déclarés au manifeste : une classe par modèle, rien d'autre.
 * Le modèle n'est qu'un départ : chaque widget posé a ensuite ses propres réglages ([PlacedWidgets]).
 */
class Y2013WidgetProvider : Clock3dWidgetProvider(Preset.Y2013)
class JulienWidgetProvider : Clock3dWidgetProvider(Preset.JULIEN)
class MonoWidgetProvider : Clock3dWidgetProvider(Preset.MONO)
class StationWidgetProvider : Clock3dWidgetProvider(Preset.STATION)
class ClassicWidgetProvider : Clock3dWidgetProvider(Preset.CLASSIC)
class MinimalWidgetProvider : Clock3dWidgetProvider(Preset.MINIMAL)

/**
 * Widgets de modèle posés sur l'accueil, chacun avec sa montre. Fichier de préférences à part, clés préfixées par le numéro du widget ; rien
 * d'enregistré tant qu'on n'a rien réglé, c'est alors le modèle. Fichier hors sauvegarde (xml/backup_rules.xml) : sur un
 * autre téléphone, ces numéros sont ceux d'autres widgets.
 */
object PlacedWidgets {
    /** Aucun widget en particulier : la montre du fond animé, que suit aussi le widget « Horloge 3D » d'origine. */
    const val MAIN = 0
    private const val NAME = "widget_styles"

    private val PROVIDERS: Map<Preset, Class<out Clock3dWidgetProvider>> = mapOf(
        Preset.Y2013 to Y2013WidgetProvider::class.java,
        Preset.JULIEN to JulienWidgetProvider::class.java,
        Preset.MONO to MonoWidgetProvider::class.java,
        Preset.STATION to StationWidgetProvider::class.java,
        Preset.CLASSIC to ClassicWidgetProvider::class.java,
        Preset.MINIMAL to MinimalWidgetProvider::class.java,
    )

    fun provider(preset: Preset?): Class<out Clock3dWidgetProvider> =
        preset?.let(PROVIDERS::getValue) ?: Clock3dWidgetProvider::class.java

    /** Widgets de modèle posés, dans l'ordre des modèles : numéro et modèle de départ. */
    fun list(context: Context): List<Pair<Int, Preset>> {
        val manager = AppWidgetManager.getInstance(context)
        return PROVIDERS.flatMap { (preset, cls) ->
            manager.getAppWidgetIds(ComponentName(context, cls)).sorted().map { it to preset }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun prefix(id: Int) = "${id}_"

    fun load(context: Context, id: Int, preset: Preset) = ClockStyle.load(prefs(context), prefix(id), preset.style)

    fun save(context: Context, id: Int, style: ClockStyle) = style.save(prefs(context), prefix(id))

    /** Widgets retirés de l'accueil : leur montre s'efface. */
    fun forget(context: Context, ids: IntArray) {
        val prefs = prefs(context)
        val gone = ids.map(::prefix)
        val edit = prefs.edit()
        prefs.all.keys.filter { key -> gone.any(key::startsWith) }.forEach(edit::remove)
        edit.apply()
    }

    /**
     * « Modifier » dans le menu de l'appui long. Android a pour cela `android:configure` et `reconfigurable` (xml des
     * widgets) ; le lanceur de Xiaomi lit une adresse dans les options du widget (dev.mi.com, « Widget », § 3) et
     * l'ouvre. MainActivity y répond (scheme `flatclock` du manifeste).
     */
    fun offerSettings(context: Context, manager: AppWidgetManager, id: Int) {
        val uri = settingsUri(context, id).toString()
        val options = manager.getAppWidgetOptions(id)
        if (options.getString(KEY_MIUI_EDIT) == uri) return
        options.putString(KEY_MIUI_EDIT, uri)
        manager.updateAppWidgetOptions(id, options)
    }

    private fun settingsUri(context: Context, id: Int): Uri = Uri.Builder()
        .scheme("flatclock").authority(context.packageName).path("reglages")
        .appendQueryParameter(PARAM_ID, id.toString()).build()

    const val PARAM_ID = "widget"
    private const val KEY_MIUI_EDIT = "miuiEditUri"
}
