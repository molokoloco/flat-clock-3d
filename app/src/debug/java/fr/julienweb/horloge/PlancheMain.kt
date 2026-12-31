package fr.julienweb.horloge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Looper
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import java.io.File
import java.util.Calendar

/**
 * Planches rendues sur le téléphone par le vrai moteur **sans installer l'APK** (pas de fenêtre HyperOS à toucher) :
 *
 *     adb push app-debug.apk /data/local/tmp/flatclock.apk
 *     adb shell CLASSPATH=/data/local/tmp/flatclock.apk app_process / fr.julienweb.horloge.PlancheMain <dossier> [style…]
 *
 * Sans style : les 6 modèles. Un style : `nom=cadran,encre,trotteuse,police,chiffres,date,verre`, par exemple
 * `essai=#14503A,blanc,rouge,bebas,romains,oui,40` ; `,24` à la fin : cadran sur 24 heures. `heure=15:42` en premier :
 * une autre heure que 10:08.
 */
object PlancheMain {
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper()
        // Fait par zygote dans une vraie appli ; sans elles, Resources.getFont échoue (« Typeface is not fully initialized »).
        Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
        val dir = File(args[0]).apply { mkdirs() }
        val time = args.getOrNull(1)?.takeIf { it.startsWith("heure=") }
        val specs = args.drop(if (time == null) 1 else 2)
        val styles = if (specs.isNotEmpty()) specs.map(::parse) else Preset.entries.map { it.id to it.style }
        val (hour, minute) = (time?.removePrefix("heure=") ?: "10:08").split(":").map(String::toInt)
        val context = apkContext(System.getenv("CLASSPATH")!!)
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 37)
        }.timeInMillis
        for ((name, style) in styles) {
            val t0 = System.currentTimeMillis()
            val bmp = FlatClockRenderer(context).apply { this.style = style }.renderStill(now, 800)
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            println("$name : ${System.currentTimeMillis() - t0} ms")
        }
    }

    internal fun parse(arg: String): Pair<String, ClockStyle> {
        val (name, spec) = arg.split("=", limit = 2)
        val v = spec.split(",")
        return name to ClockStyle(
            Color.parseColor(v[0]), Ink.entries.first { it.id == v[1] }, SecondHand.entries.first { it.id == v[2] },
            ClockFont.entries.first { it.id == v[3] }, Digits.entries.first { it.id == v[4] }, v[5] == "oui", v[6].toInt(),
            h24 = v.getOrNull(7) == "24",
        )
    }

    /** Contexte dont les ressources (polices) viennent de l'APK poussé, pas de celui installé. */
    internal fun apkContext(apk: String): Context {
        val thread = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null)!!
        val system = thread.javaClass.getMethod("getSystemContext").invoke(thread) as Context
        val info = system.packageManager.getPackageArchiveInfo(apk, 0)!!.applicationInfo!!
        info.sourceDir = apk
        info.publicSourceDir = apk
        return system.createPackageContext("com.android.shell", 0).let {
            it.javaClass.getMethod("createApplicationContext", info.javaClass, Int::class.java)
                .invoke(it, info, Context.CONTEXT_IGNORE_SECURITY) as Context
        }
    }
}
