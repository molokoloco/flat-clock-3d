package fr.julienweb.horloge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.io.File
import java.util.Calendar

/**
 * Écrans entiers du fond animé, rendus par le vrai moteur sans installer l'APK (captures de la fiche Google Play :
 * l'écran de verrouillage et l'aperçu système ajoutent l'horloge, les notifications ou les boutons d'HyperOS).
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.FondMain <dossier> [LxH] vue…
 *
 * Une vue : `nom=style@rx,ry,taille,x,y`. `style` = id d'un modèle (`2013`, `gare`…) ou la forme de [PlancheMain]
 * (`#14503A,blanc,rouge,bebas,12,oui,40`) ; rx, ry = inclinaison en degrés (±20 dans l'appli, ±29 à 200 %) ; taille, x, y
 * en % comme les réglages. Défaut 1080x1920, densité 2,625 (420 dpi), 10:08:37.
 *
 * Image de fond (sinon le fond rayé) : `…@x,y,…@/data/local/tmp/a.jpg` ; fondu d'un écran à l'autre (un fond commun,
 * au déverrouillage) : `…@a.jpg+b.jpg:0.5`, de l'image a vers b, à mi-chemin ; `-` = fond rayé.
 */
object FondMain {
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0]).apply { mkdirs() }
        var rest = args.drop(1)
        var (w, h) = 1080 to 1920
        Regex("""(\d+)x(\d+)""").matchEntire(rest.firstOrNull() ?: "")?.let {
            w = it.groupValues[1].toInt(); h = it.groupValues[2].toInt(); rest = rest.drop(1)
        }
        val context = PlancheMain.apkContext(System.getenv("CLASSPATH")!!)
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8); set(Calendar.SECOND, 37)
        }.timeInMillis
        for (arg in rest) {
            val (name, spec) = arg.split("=", limit = 2)
            val parts = spec.split("@")
            val styleSpec = parts[0]
            val v = parts[1].split(",").map { it.toDouble() }
            val style = Preset.entries.firstOrNull { it.id == styleSpec }?.style
                ?: PlancheMain.parse("x=$styleSpec").second
            val renderer = FlatClockRenderer(context).apply {
                this.style = style
                sizeFraction = v[2].toFloat() / 100f
                horizontalFraction = v[3].toFloat() / 100f
                verticalFraction = v[4].toFloat() / 100f
                setSize(w, h, 2.625f)
            }
            parts.getOrNull(2)?.let { image ->
                val pics = image.substringBefore(":").split("+").map { p -> File(p).takeIf { p != "-" } }
                renderer.setPhoto(pics[0])
                if (pics.size > 1) {
                    renderer.setPhoto(pics[1], fade = true)
                    renderer.photoMix = image.substringAfter(":", "0.5").toFloat()
                }
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            renderer.draw(Canvas(bmp), v[0], v[1], now)
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            println("$name : ${w}x$h")
        }
    }
}
