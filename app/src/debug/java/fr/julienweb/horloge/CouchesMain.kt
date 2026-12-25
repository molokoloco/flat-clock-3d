package fr.julienweb.horloge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Couches de la montre à plat pour une vue éclatée en vidéo, par
 * le vrai moteur et sans installer l'APK :
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.CouchesMain <dossier> [modèle…]
 *
 * Modèle : id d'un [Preset] (`julien` par défaut, `tous` = les six). Par modèle, dans `<dossier>/<id>/` : une PNG RGBA
 * par couche sur la même toile carrée, `couches.json`, `fond.png` (les rayures de 2013 à la taille d'un écran de 1280 px de large)
 * et deux contrôles, la montre entière dessinée d'un coup par le moteur : `controle-midi.png` (12:00:00, que les
 * couches empilées sans rotation doivent redonner) et `controle-101030.png` (10:10:30, l'heure des photos de montres).
 *
 * Toile : 380 px CSS de côté, assez pour l'ombre décalée et floutée (≈ 187 px CSS de l'axe) ; 7 px par px CSS, soit
 * une montre de 1820 px, sous les 2048 px où le moteur plafonne son cadran (8 px par px CSS l'aurait agrandi).
 */
object CouchesMain {
    private const val PX_PAR_CSS = 7.0
    private const val TOILE_CSS = 380
    private const val ECRAN_L = 1280
    private const val ECRAN_H = 2772
    private const val DENSITE = 3.25f

    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0])
        val ids = args.drop(1).ifEmpty { listOf(Preset.JULIEN.id) }
            .let { if (it == listOf("tous")) Preset.entries.map { p -> p.id } else it }
        val context = PlancheMain.apkContext(System.getenv("CLASSPATH")!!)
        val side = (TOILE_CSS * PX_PAR_CSS).roundToInt()
        fun at(h: Int, m: Int, s: Int) = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, s); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        for (id in ids) {
            val preset = Preset.entries.first { it.id == id }
            val out = File(dir, id).apply { mkdirs() }
            val renderer = FlatClockRenderer(context).apply { style = preset.style }
            val couches = renderer.renderLayers(at(12, 0, 0), side, PX_PAR_CSS)
            val liste = JSONArray()
            for (c in couches) {
                save(c.image, File(out, "${c.id}.png"))
                liste.put(JSONObject(c.infos).put("id", c.id).put("fichier", "${c.id}.png"))
            }
            val json = JSONObject()
                .put("modele", id)
                .put("version_appli", BuildConfig.VERSION_NAME)
                .put("canevas_px", side)
                .put("px_par_css", PX_PAR_CSS)
                .put("perspective_css", 700)
                .put("axe", "centre exact de la toile ; montre de 260 px CSS de diamètre, à plat (rx = ry = 0)")
                .put("mouvement_pct", preset.motion)
                .put("parallaxe_css_par_deg", "clé x : par degré de rx, glissement vertical (dy) ; clé y : par degré " +
                    "de ry, glissement horizontal (dx) ; px CSS, signe du code. Le texte « parallaxe » de chaque couche le redit.")
                .put("couches", liste)
                .put("tranche", JSONObject(renderer.trancheInfos()).put("fichier", JSONObject.NULL))
                .put("fond", JSONObject().put("fichier", "fond.png").put("taille_px", "${ECRAN_L}x$ECRAN_H")
                    .put("note", "rayures de 2013 (fond par défaut de l'appli), écran de 1280 px de large"))
                .put("controles", "controle-midi.png et controle-101030.png : la montre entière dessinée d'un coup par le moteur")
            File(out, "couches.json").writeText(json.toString(2))

            for ((name, t) in listOf("controle-midi" to at(12, 0, 0), "controle-101030" to at(10, 10, 30))) {
                val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                renderer.drawWatch(Canvas(bmp), 0.0, 0.0, t)
                save(bmp, File(out, "$name.png"))
            }
            save(FlatClockRenderer.loadBackground(null, ECRAN_L, ECRAN_H, DENSITE), File(out, "fond.png"))
            println("$id : ${couches.joinToString(" ") { it.id }} (${side}x$side)")
        }
    }

    private fun save(bmp: Bitmap, file: File) {
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }
}
