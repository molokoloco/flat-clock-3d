package fr.julienweb.horloge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Les six modèles penchés par le même geste de main, chacun à sa force (`Preset.motion`), pour juger d'un coup d'œil
 * si un modèle bouge trop ou trop peu (Gare à 30 %) :
 *
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.GesteMain <dossier> [secondes] [i/s] [case]
 *
 * Défauts : 10 s, 30 i/s, cases de 360 px (grille 3 x 2, 1080 x 840). Le geste : téléphone immobile 0,5 s, puis
 * tangage ±12° et roulis ±15° (deux sinus) dont
 * l'amplitude monte en 1,5 s. Chaque case refait le calcul de `TiltTracker` : base qui suit le téléphone en 4 s, gain
 * et angle max de la force, zone morte de 0,4°, amorti de 2013 à 60 Hz. Sous chaque montre : nom, force, angle
 * affiché le plus grand depuis le début. Images JPEG 90 `f0000.jpg`… ; ffmpeg -framerate 30 -i f%04d.jpg.
 */
object GesteMain {
    private const val GAIN = 0.6
    private const val MAX_DEG = 20.0
    private const val BOOST = 1.5
    private const val REACH = 0.45
    private const val BASELINE_TAU = 4.0
    private const val DAMPING = 0.1
    private const val DEADBAND = 0.4

    /** Le calcul de TiltTracker pour une force, nourri par un téléphone simulé à 60 Hz. */
    private class Suivi(val force: Double) {
        val gain = GAIN * (if (force <= 1) force else 1 + BOOST * (force - 1))
        val maxDeg = if (force <= 1) MAX_DEG else MAX_DEG * (1 + REACH * (force - 1))
        var basePitch = 0.0; var baseRoll = 0.0
        var targetX = 0.0; var targetY = 0.0
        var curX = 0.0; var curY = 0.0
        var pic = 0.0

        fun step(pitch: Double, roll: Double, dt: Double) {
            val a = 1 - exp(-dt / BASELINE_TAU)
            basePitch += (pitch - basePitch) * a
            baseRoll += (roll - baseRoll) * a
            val x = (gain * (pitch - basePitch)).coerceIn(-maxDeg, maxDeg)
            val y = (gain * (roll - baseRoll)).coerceIn(-maxDeg, maxDeg)
            if (abs(x - targetX) > DEADBAND || abs(y - targetY) > DEADBAND) { targetX = x; targetY = y }
            val d = 1 - (1 - DAMPING).pow(dt * 60)
            curX += (targetX - curX) * d
            curY += (targetY - curY) * d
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
