package fr.julienweb.horloge

import android.content.SharedPreferences
import fr.julienweb.horloge.widget3d.nextRedraw
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Contrôles du cadran sur 24 heures (3.7), sur le PC (`heures` d'outils.sh) : chiffres peints à chaque heure, montres
 * enregistrées avant ce réglage, heures où les widgets se redessinent. Code 1 au premier écart.
 */
object HeuresMain {
    private var failed = 0

    private fun check(what: String, ok: Boolean) {
        println((if (ok) "ok   " else "ÉCHEC ") + what)
        if (!ok) failed++
    }

    /** Préférences en mémoire : rien n'est lu ni écrit dans celles de l'appli. */
    private class Memory : SharedPreferences {
        val map = HashMap<String, Any?>()
        @Suppress("UNCHECKED_CAST") private fun <T> value(k: String?, d: T) = (if (k in map) map[k] else d) as T
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(k: String?, d: String?) = value(k, d)
        override fun getStringSet(k: String?, d: MutableSet<String>?) = value(k, d)
        override fun getInt(k: String?, d: Int) = value(k, d)
        override fun getLong(k: String?, d: Long) = value(k, d)
        override fun getFloat(k: String?, d: Float) = value(k, d)
        override fun getBoolean(k: String?, d: Boolean) = value(k, d)
        override fun contains(k: String?) = k in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit() = object : SharedPreferences.Editor {
            private fun put(k: String?, v: Any?) = apply { map[k!!] = v }
            override fun putString(k: String?, v: String?) = put(k, v)
            override fun putStringSet(k: String?, v: MutableSet<String>?) = put(k, v)
            override fun putInt(k: String?, v: Int) = put(k, v)
            override fun putLong(k: String?, v: Long) = put(k, v)
            override fun putFloat(k: String?, v: Float) = put(k, v)
            override fun putBoolean(k: String?, v: Boolean) = put(k, v)
            override fun remove(k: String?) = apply { map.remove(k) }
            override fun clear() = apply { map.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }

    /** [style] enregistré par une version d'avant la 3.7, qui n'écrivait pas la clé. */
    private fun old(style: ClockStyle, prefix: String = "") =
        Memory().also { style.save(it, prefix); it.map.remove(prefix + "h24") }

    @JvmStatic
    fun main(args: Array<String>) {
        val julien = Preset.JULIEN.style
        fun dial(s: ClockStyle, hour: Int) = (0..11).map { s.numeral(it, hour) }
        val morning = listOf(12) + (1..11)
        val noon = listOf(12) + (13..23)
        val evening = listOf(24) + (13..23)
        check("24 heures, de 0 h à 11 h : 12, 1 à 11", (0..11).all { dial(julien, it) == morning })
        check("24 heures, 12 h : 12, 13 à 23", dial(julien, 12) == noon)
        check("24 heures, de 13 h à 23 h : 24, 13 à 23", (13..23).all { dial(julien, it) == evening })
        check("12 heures : 12, 1 à 11 toute la journée", (0..23).all { dial(julien.copy(h24 = false), it) == morning })
        check("romains et sans chiffres : rien ne change", listOf(Digits.ROMAN, Digits.NONE).all { d ->
            (0..23).all { dial(julien.copy(digits = d), it) == morning } && !julien.copy(digits = d).turns })
        check("modèles : 24 heures pour Julien seul", Preset.entries.filter { it.style.h24 } == listOf(Preset.JULIEN))

        for (p in Preset.entries) {
            val m = Memory().also { p.style.save(it) }
            check("${p.id} : enregistré puis relu", ClockStyle.load(m) == p.style)
            check("${p.id} d'avant la 3.7 : reste ce modèle", ClockStyle.load(old(p.style)).preset == p)
            check("${p.id} : widget jamais réglé", ClockStyle.load(Memory(), "7_", p.style) == p.style)
        }
        val mine = julien.copy(glass = 51, h24 = false)
        check("montre à soi d'avant la 3.7 : 12 heures", ClockStyle.load(old(mine)) == mine)
        check("widget Julien retouché avant la 3.7 : 12 heures", ClockStyle.load(old(mine, "7_"), "7_", julien) == mine)
        val twelve = julien.copy(h24 = false)
        check("Julien remis sur 12 heures : y reste", ClockStyle.load(Memory().also { twelve.save(it) }) == twelve)
        check("aucune clé (2.1) : montre de 2013", ClockStyle.load(Memory()) == ClockStyle.ORIGINAL_2013)

        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        fun next(at: String, date: Boolean, turns: Boolean) =
            nextRedraw(f.parse(at)!!.time, date, turns)?.let { f.format(it) }
        check("widget sans date sur 12 heures : pas d'alarme", next("2026-12-31 10:00:00", date = false, turns = false) == null)
        check("date seule : minuit", next("2026-12-31 10:00:00", date = true, turns = false) == "2027-01-01 00:00:01")
        for ((at, to) in listOf(
            "2026-12-31 00:00:01" to "2026-12-31 12:00:01", "2026-12-31 11:59:59" to "2026-12-31 12:00:01",
            "2026-12-31 12:00:01" to "2026-12-31 13:00:01", "2026-12-31 12:09:00" to "2026-12-31 13:00:01",
            "2026-12-31 13:00:01" to "2027-01-01 00:00:01", "2026-12-31 23:59:59" to "2027-01-01 00:00:01",
            // Changements d'heure de 2027 : 28 mars et 31 octobre.
            "2027-03-28 00:30:00" to "2027-03-28 12:00:01", "2027-10-31 00:30:00" to "2027-10-31 12:00:01",
        )) {
            check("24 heures, $at : $to", next(at, date = true, turns = true) == to && next(at, date = false, turns = true) == to)
        }
        println(if (failed == 0) "TOUT EST BON" else "$failed ÉCHEC(S)")
        kotlin.system.exitProcess(if (failed == 0) 0 else 1)
    }
}
