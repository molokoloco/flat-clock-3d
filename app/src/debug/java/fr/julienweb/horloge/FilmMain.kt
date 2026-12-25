package fr.julienweb.horloge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.io.File
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Le fond animé filmé image par image par le vrai moteur, quand personne ne tient le téléphone :
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.FilmMain <dossier> [modèle] [LxH] [secondes] [i/s]
 *
 * Défauts : `julien`, 1000x2166 (la taille de `screenrecord` sur le téléphone d'essai), 14 s, 30 i/s. Ce que voit une installation
 * neuve : montre à 80 %, centrée, sur les rayures. Inclinaison : repos 0,5 s, puis deux sinus de périodes différentes
 * (rx ±14°, ry ±20°) dont l'amplitude monte en 1,5 s, comme une main qui penche le téléphone ; trait de brillance
 * passé de 0,2 à 1,1 s, comme à l'allumage de l'écran ; trotteuse qui avance depuis 10:10:22. Images JPEG 95
 * `f0000.jpg`… (en PNG, 600 Mo à rapatrier pour 14 s). Assemblage : ffmpeg -framerate 30 -i f%04d.jpg.
 */
object FilmMain {
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0]).apply { mkdirs() }
        val id = args.getOrNull(1) ?: Preset.JULIEN.id
        val (w, h) = (args.getOrNull(2) ?: "1000x2166").split("x").map { it.toInt() }
        val seconds = args.getOrNull(3)?.toDouble() ?: 14.0
        val fps = args.getOrNull(4)?.toInt() ?: 30
        val context = PlancheMain.apkContext(System.getenv("CLASSPATH")!!)
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 10); set(Calendar.SECOND, 22); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val renderer = FlatClockRenderer(context).apply {
            style = Preset.entries.first { it.id == id }.style
            // Densité du téléphone d'essai (3,25 à 1280 px de large) ramenée à la largeur filmée : mêmes rayures que l'écran.
            setSize(w, h, 3.25f * w / 1280f)
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val frames = (seconds * fps).roundToInt()
        for (i in 0 until frames) {
            val t = i.toDouble() / fps
            val ramp = ((t - 0.5) / 1.5).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
            val u = (t - 0.5).coerceAtLeast(0.0)
            val rx = ramp * 14 * sin(2 * PI * u / 4.2)
            val ry = ramp * 20 * sin(2 * PI * u / 3.1)
            renderer.streakSweep = ((t - 0.2) / 0.9).toFloat().coerceIn(0f, 1f)
            renderer.draw(canvas, rx, ry, start + (t * 1000).toLong())
            File(dir, "f%04d.jpg".format(i)).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }
        bmp.recycle()
        println("$id : $frames images ${w}x$h à $fps i/s (${min(seconds, frames.toDouble() / fps)} s)")
    }
}
