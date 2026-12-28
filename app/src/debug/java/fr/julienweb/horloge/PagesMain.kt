package fr.julienweb.horloge

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.util.AttributeSet
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.io.File
import java.util.Calendar

/**
 * Le tutoriel et le panneau des réglages, dépliés sur toute leur hauteur, sans installer l'APK (`pages` d'outils.sh) :
 * jour, nuit, et texte à 130 % sur un écran de 360 dp. Mise en page seule : aucun code d'activité ne tourne, les
 * contrôles remplis par MainActivity restent vides, sauf les vignettes des modèles, posées ici. Un processus par image
 * (`tutoriel-jour`, `reglages-nuit`…) : HyperOS tue celui qui les dessine toutes.
 */
object PagesMain {
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0]).apply { mkdirs() }
        val base = PlancheMain.apkContext(System.getenv("CLASSPATH")!!)
        for ((name, night, font, width, dpi) in listOf(
            Case("jour", false, 1f, 394), Case("nuit", true, 1f, 394), Case("grand", false, 1.3f, 360),
            Case("fiche", false, 1f, 432, 400), // 1080 px de large, pour les captures de Google Play
        )) {
            val conf = Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                fontScale = font
                densityDpi = dpi
            }
            val context = ContextThemeWrapper(base.createConfigurationContext(conf), R.style.AppTheme)
            for ((page, layout, panel) in listOf(
                Triple("tutoriel", R.layout.activity_guide, R.id.guide_panel),
                Triple("reglages", R.layout.activity_main, R.id.panel),
            )) if (args.size < 2 || "$page-$name" in args) draw(context, layout, panel, width * dpi / 160, File(dir, "$page-$name.png"))
        }
    }

    private data class Case(val name: String, val night: Boolean, val font: Float, val width: Int, val dpi: Int = 320)

    private fun draw(context: Context, layout: Int, panel: Int, width: Int, out: File) {
        val inflater = LayoutInflater.from(context).cloneInContext(context)
        inflater.factory2 = object : LayoutInflater.Factory2 {
            // L'aperçu en direct lit le capteur et les préférences : une vue vide à sa place. RadioButton et Switch lisent les réglages
            // du système, interdits à ce processus : une autre vue qui se coche, au même style (l'interrupteur ne se voit pas).
            override fun onCreateView(parent: View?, name: String, c: Context, a: AttributeSet): View? = when {
                name.endsWith("ClockPreviewView") -> View(c, a)
                name == "RadioButton" || name == "Switch" || name == "CheckBox" -> CheckedTextView(c, a, 0, a.styleAttribute)
                else -> null
            }
            override fun onCreateView(name: String, c: Context, a: AttributeSet) = onCreateView(null, name, c, a)
        }
        val root = inflater.inflate(layout, null) as ViewGroup
        root.findViewById<RadioGroup>(R.id.presets)?.let { group ->
            val side = context.resources.getDimensionPixelSize(R.dimen.preset_thumb)
            val now = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8) }.timeInMillis
            Preset.entries.forEachIndexed { i, preset ->
                (group.getChildAt(i) as CheckedTextView).apply {
                    setText(preset.label)
                    isChecked = i == 1
                    val bmp = FlatClockRenderer(context).apply { style = preset.style }.renderStill(now, side)
                    setCompoundDrawablesWithIntrinsicBounds(null, BitmapDrawable(resources, bmp), null, null)
                }
            }
            root.findViewById<TextView>(R.id.preset_hint).setText(R.string.preset_hint)
        }
        // Onglets : verrouillage choisi, montre masquée sur l'accueil le jour, sur l'onglet ouvert la nuit.
        root.findViewById<RadioGroup>(R.id.screen)?.let { tabs ->
            (tabs.getChildAt(0) as CheckedTextView).isChecked = true
            val night = context.resources.configuration.isNightModeActive
            tabs.getChildAt(if (night) 0 else 1).isActivated = true
            root.findViewById<CheckedTextView>(if (night) R.id.watch_home else R.id.watch_lock).isChecked = true
            // Sans quoi la case reste à la première image de son animation.
            root.jumpDrawablesToCurrentState()
        }
        val content = root.findViewById<ScrollView>(panel).getChildAt(0)
        (content.parent as ViewGroup).removeView(content)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
        val bmp = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(context.getColor(R.color.ui_ground))
        content.draw(Canvas(bmp))
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("${out.name} : ${bmp.width} x ${bmp.height}")
    }
}
