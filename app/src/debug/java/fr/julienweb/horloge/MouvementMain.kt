package fr.julienweb.horloge

import fr.julienweb.horloge.wallpaper.TiltModel
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.system.exitProcess

/**
 * Contrôle de [TiltModel] sur le PC, sans téléphone ni Android : capteur à 33 Hz
 * bruité, images à 60 ou 120 Hz seulement quand le fond en demanderait une.
 */
object MouvementMain {
    private class Trace(val t: DoubleArray, val x: DoubleArray, val y: DoubleArray, val drawn: BooleanArray)

    private fun run(
        force: Double, seconds: Double, wake: Boolean, hz: Int = 60, noise: Double = 0.03, seed: Long = 1,
        phone: (Double) -> Pair<Double, Double>,
    ): Trace {
        val m = TiltModel().apply { this.force = force; begin(wake) }
        val rnd = Random(seed)
        val n = (seconds * hz).toInt()
        val tr = Trace(DoubleArray(n), DoubleArray(n), DoubleArray(n), BooleanArray(n))
        var next = 0.0
        var pending = true
        for (i in 0 until n) {
            val t = i.toDouble() / hz
            while (next <= t) {
                val (p, r) = phone(next).let { Math.toRadians(it.first) to Math.toRadians(it.second) }
                fun g() = noise * rnd.nextGaussian()
                if (m.sense(9.81 * sin(r) + g(), 9.81 * cos(r) * sin(p) + g(), 9.81 * cos(r) * cos(p) + g(), (next * 1e9).toLong() + 1))
                    pending = true
                next += 0.03
            }
            tr.drawn[i] = pending
            if (pending) pending = !m.step((t * 1e9).toLong() + 1)
            tr.t[i] = t; tr.x[i] = m.curX; tr.y[i] = m.curY
        }
        return tr
    }

    private var failed = 0
    private fun check(name: String, ok: Boolean, detail: String) {
        if (!ok) failed++
        println("${if (ok) "OK " else "NON"} $name : $detail")
    }

    private fun f(v: Double) = String.format(Locale.FRANCE, "%.2f", v)
    private fun Trace.ang(i: Int) = hypot(x[i], y[i])
    private fun Trace.at(s: Double) = ang(t.indexOfFirst { it >= s })

    @JvmStatic
    fun main(args: Array<String>) {
        System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, "UTF-8"))
        // Réveils : immobile de biais, sorti de la poche en 0,6 s, posé à plat, tenu de face, presque debout.
        val wakes = mapOf<String, (Double) -> Pair<Double, Double>>(
            "tenu de biais" to { _ -> 50.0 to 25.0 },
            "levé vers soi" to { t -> val k = (t / 0.6).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }; (10 + 45 * k) to (-30 * (1 - k)) },
            "à plat" to { _ -> 0.0 to 0.0 },
            "de face" to { _ -> 50.0 to 0.0 },
            "tête en bas" to { _ -> -120.0 to 10.0 },
        )
        for (force in listOf(0.6, 1.0, 2.0)) for ((name, phone) in wakes) {
            val tr = run(force, 6.0, true, phone = phone)
            val start = tr.ang(0)
            val peak = tr.t.indices.maxOf { tr.ang(it) }
            val face = tr.t.indices.lastOrNull { tr.ang(it) > max(0.1 * peak, 0.5) }?.let { tr.t[it] } ?: 0.0
            check("réveil $name, force $force", face <= 1.0 && tr.at(4.0) < 0.5,
                "départ ${f(start)}°, 0,35 s ${f(tr.at(0.35))}°, 0,6 s ${f(tr.at(0.6))}°, 0,9 s ${f(tr.at(0.9))}°, " +
                    "de face (10 %) à ${f(face)} s, 4 s ${f(tr.at(4.0))}°")
        }
        // Légers mouvements : ±6° en 2 s ; l'écusson suit, sans saccade.
        for (hz in listOf(60, 120)) {
            val tr = run(2.0, 10.0, false, hz) { t -> 50.0 to 6 * sin(PI * t) }
            val late = tr.t.indices.filter { tr.t[it] > 4 }
            val amp = late.maxOf { abs(tr.y[it]) }
            val jerk = late.maxOf { abs(tr.y[it] - 2 * tr.y[it - 1] + tr.y[it - 2]) * hz * hz }
            check("légers mouvements, $hz Hz", amp in 5.0..12.0, "amplitude ${f(amp)}° pour 6° de téléphone, accélération max ${f(jerk)} °/s²")
        }
        // Le téléphone change de tenue de 15° puis ne bouge plus : retour exact de face.
        val hold = run(2.0, 12.0, false) { t -> 50.0 to (if (t < 2) 0.0 else if (t < 2.4) (t - 2) / 0.4 * 15 else 15.0) }
        val back = hold.t.indices.last { hold.ang(it) > 1.0 }.let { hold.t[it] } - 2.4
        check("changement de tenue", back < 6 && hold.at(11.0) == 0.0, "pic ${f(hold.t.indices.maxOf { hold.ang(it) })}°, sous 1° après ${f(back)} s, à 11 s ${f(hold.at(11.0))}°")
        // Repos : posé, puis tenu avec un tremblement ; part des images dessinées après 5 s.
        for ((name, noise) in listOf("posé" to 0.03, "posé, capteur bruyant" to 0.08)) {
            val tr = run(2.0, 65.0, true, noise = noise) { _ -> 5.0 to 1.0 }
            val late = tr.t.indices.filter { tr.t[it] > 5 }
            val part = late.count { tr.drawn[it] } / late.size.toDouble()
            check(name, part < 0.02, "${f(part * 100)} % des images dessinées en une minute")
        }
        if (failed > 0) { println("$failed limite(s) dépassée(s)"); exitProcess(1) }
    }
}
