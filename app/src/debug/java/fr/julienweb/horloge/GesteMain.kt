package fr.julienweb.horloge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.TiltModel
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Les six modèles penchés par le même geste de main, chacun à sa force (`Preset.motion`), pour juger d'un coup d'œil
 * si un modèle bouge trop ou trop peu (Gare : 30 % jusqu'à la 3.4, 60 % ensuite) :
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.GesteMain <dossier> [secondes] [i/s] [case]
 *
 * Défauts : 10 s, 30 i/s, cases de 360 px (grille 3 x 2, 1080 x 840). Le geste : téléphone immobile 0,5 s, puis
 * tangage ±12° et roulis ±15° (deux sinus) dont l'amplitude monte en 1,5 s. Chaque case fait tourner le vrai calcul
 * du fond animé (`TiltModel`), à la force du modèle. Sous chaque montre : nom, force, angle affiché le plus grand
 * depuis le début. Images JPEG 90 `f0000.jpg`… ; ffmpeg -framerate 30 -i f%04d.jpg.
 */
object GesteMain {
    /** [TiltModel] à une force, nourri par un téléphone simulé à 60 Hz, tenu à 50° de tangage. */
    private class Suivi(force: Double) {
        val model = TiltModel().apply { this.force = force; begin(wake = false) }
        val gain get() = model.gain
        val maxDeg get() = model.maxDeg
        val curX get() = model.curX
        val curY get() = model.curY
        var pic = 0.0
        private var time = 0.0

        fun step(pitch: Double, roll: Double, dt: Double) {
            time += dt
            val nanos = (time * 1e9).toLong()
            val p = Math.toRadians(50 + pitch)
            val r = Math.toRadians(roll)
            model.sense(9.81 * sin(r), 9.81 * cos(r) * sin(p), 9.81 * cos(r) * cos(p), nanos)
            model.step(nanos)
            pic = maxOf(pic, abs(curX), abs(curY))
        }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0]).apply { mkdirs() }
        val seconds = args.getOrNull(1)?.toDouble() ?: 10.0
        val fps = args.getOrNull(2)?.toInt() ?: 30
        val cell = args.getOrNull(3)?.toInt() ?: 360
        val label = cell / 6
        val context = PlancheMain.apkContext(System.getenv("CLASSPATH")!!)
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 10); set(Calendar.SECOND, 22); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val presets = Preset.entries
        val renderers = presets.map { p ->
            FlatClockRenderer(context).apply { style = p.style; setSize(cell, cell, 3.25f * cell / 1280f) }
        }
        val suivis = presets.map { Suivi(it.motion / 100.0) }
        val noms = presets.map { p -> runCatching { context.getString(p.label) }.getOrDefault(p.id) }
        val cols = 3
        val rows = (presets.size + cols - 1) / cols
        val bmp = Bitmap.createBitmap(cols * cell, rows * (cell + label), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val texte = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = label * 0.42f; textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val petit = Paint(texte).apply { textSize = label * 0.3f; typeface = Typeface.DEFAULT; color = Color.rgb(0xC8, 0xC8, 0xC8) }
        val frames = (seconds * fps).roundToInt()
        val sub = (60 / fps).coerceAtLeast(1)
        for (i in 0 until frames) {
            // Le téléphone simulé avance à 60 Hz ; une image tous les `sub` pas.
            repeat(sub) { k ->
                val t = (i * sub + k + 1).toDouble() / (fps * sub)
                val ramp = ((t - 0.5) / 1.5).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
                val u = (t - 0.5).coerceAtLeast(0.0)
                val pitch = ramp * 12 * sin(2 * PI * u / 4.2)
                val roll = ramp * 15 * sin(2 * PI * u / 3.1)
                suivis.forEach { it.step(pitch, roll, 1.0 / (fps * sub)) }
            }
            canvas.drawColor(Color.rgb(0x16, 0x16, 0x18))
            val t = i.toDouble() / fps
            presets.indices.forEach { n ->
                val x = (n % cols) * cell
                val y = (n / cols) * (cell + label)
                val s = suivis[n]
                canvas.save()
                canvas.translate(x.toFloat(), y.toFloat())
                canvas.clipRect(0, 0, cell, cell)
                renderers[n].draw(canvas, s.curX, s.curY, start + (t * 1000).toLong())
                canvas.restore()
                val cx = x + cell / 2f
                canvas.drawText("${noms[n]}  ${presets[n].motion} %", cx, y + cell + label * 0.48f, texte)
                canvas.drawText(
                    String.format(Locale.FRANCE, "%.1f° / %.1f°  (max %.1f°)", s.curX, s.curY, s.pic),
                    cx, y + cell + label * 0.86f, petit,
                )
            }
            File(dir, "f%04d.jpg".format(i)).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
        val taille = "${bmp.width}x${bmp.height}"
        bmp.recycle()
        println(presets.indices.joinToString("\n") { n ->
            String.format(Locale.FRANCE, "%s %d %% : gain %.2f, max %.0f°, pic affiché %.1f°",
                presets[n].id, presets[n].motion, suivis[n].gain, suivis[n].maxDeg, suivis[n].pic)
        })
        println("$frames images $taille à $fps i/s")
    }
}
