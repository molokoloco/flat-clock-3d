package fr.julienweb.horloge.settings

import android.content.Context
import android.graphics.Color
import fr.julienweb.horloge.ClockFont
import fr.julienweb.horloge.ClockPrefs
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.Digits
import fr.julienweb.horloge.Ink
import fr.julienweb.horloge.SecondHand
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Une montre enregistrée par l'utilisateur : comme un modèle ([fr.julienweb.horloge.Preset]), avec le nom qu'il lui donne. */
data class SavedWatch(val name: String, val style: ClockStyle, val motion: Int)

/**
 * « Mes montres » (3.4) : les montres enregistrées, dans l'ordre où elles l'ont été, et
 * leur fichier JSON d'échange. Un même format pour les deux : ce qui est gardé dans les préférences est ce qui s'exporte.
 *
 * Le fichier vient de n'importe où : un champ absent prend la valeur de la montre de 2013, un nombre est ramené dans les
 * bornes du réglage, un choix inconnu est ignoré. Ni image de fond, ni place de la montre.
 */
object MyWatches {
    /** Version du format ; un fichier d'une version plus grande est refusé plutôt que lu de travers. */
    const val FORMAT = 1
    const val MAX = 50
    const val NAME_MAX = 24
    /** Un export plein fait moins de 20 Ko. */
    private const val FILE_MAX = 256 * 1024
    private const val APP = "Flat Clock 3D"

    class NewerFormat : Exception()

    private fun prefs(context: Context) = context.getSharedPreferences("mes_montres", Context.MODE_PRIVATE)

    fun load(context: Context): List<SavedWatch> =
        prefs(context).getString("montres", null)?.let { runCatching { decode(it) }.getOrNull() } ?: emptyList()

    fun save(context: Context, watches: List<SavedWatch>) {
        prefs(context).edit().putString("montres", encode(watches)).apply()
    }

    fun sameName(a: String, b: String) = a.equals(b, ignoreCase = true)

    /** Nom sans retour à la ligne ni espaces en trop, coupé à [NAME_MAX] ; vide si rien ne reste. */
    fun clean(name: String): String {
        val s = name.replace(Regex("[\\p{Cc}\\p{Cf}\\s]+"), " ").trim()
        if (s.length <= NAME_MAX) return s
        val end = if (s[NAME_MAX - 1].isHighSurrogate()) NAME_MAX - 1 else NAME_MAX
        return s.substring(0, end).trim()
    }

    /** [base], ou « base 2 », « base 3 »… si le nom est pris. */
    fun freeName(base: String, taken: List<SavedWatch>): String {
        if (taken.none { sameName(it.name, base) }) return base
        return generateSequence(2) { it + 1 }.map { n ->
            val end = " $n"
            base.take(NAME_MAX - end.length).trim() + end
        }.first { name -> taken.none { sameName(it.name, name) } }
    }

    /** Ajoute les montres d'un fichier : celles qu'on a déjà sont sautées, un nom déjà pris reçoit un numéro. */
    fun merge(mine: List<SavedWatch>, added: List<SavedWatch>): List<SavedWatch> {
        val all = mine.toMutableList()
        for (w in added) {
            if (all.size >= MAX) break
            if (all.any { it.style == w.style && it.motion == w.motion }) continue
            all += w.copy(name = freeName(w.name, all))
        }
        return all
    }

    fun encode(watches: List<SavedWatch>): String {
        val list = JSONArray()
        for (w in watches) list.put(
            JSONObject()
                .put("nom", w.name)
                .put("cadran", "#%06X".format(w.style.dial and 0xFFFFFF))
                .put("aiguilles", w.style.ink.id)
                .put("trotteuse", w.style.second.id)
                .put("police", w.style.font.id)
                .put("chiffres", w.style.digits.id)
                .put("24h", w.style.h24)
                .put("date", w.style.date)
                .put("reflet", w.style.glass)
                .put("brillance", w.style.shine)
                .put("taille_brillance", w.style.shineSize)
                .put("trait", w.style.streak)
                .put("mouvement", w.motion)
        )
        return JSONObject().put("appli", APP).put("format", FORMAT).put("montres", list).toString(2)
    }

    /** Lève une exception si [text] n'est pas un fichier de montres, [NewerFormat] s'il vient d'une version suivante. */
    fun decode(text: String): List<SavedWatch> {
        val root = JSONObject(text.removePrefix("\uFEFF"))
        require(root.optString("appli") == APP) { "pas un fichier de Flat Clock 3D" }
        if (root.getInt("format") > FORMAT) throw NewerFormat()
        val list = root.getJSONArray("montres")
        return (0 until minOf(list.length(), MAX)).mapNotNull { i -> list.optJSONObject(i)?.let { read(it, i) } }
    }

    /** Lit [input] sans dépasser [FILE_MAX] : une vidéo choisie par erreur n'est pas chargée en mémoire. */
    fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n < 0) return out.toByteArray()
            out.write(block, 0, n)
            require(out.size() <= FILE_MAX) { "fichier trop gros" }
        }
    }

    private fun read(o: JSONObject, index: Int): SavedWatch {
        val d = ClockStyle.ORIGINAL_2013
        fun <T> pick(key: String, all: List<T>, id: (T) -> String, def: T): T {
            val v = o.optString(key)
            return all.firstOrNull { id(it) == v } ?: def
        }
        val dial = o.optString("cadran").takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }?.let(Color::parseColor) ?: d.dial
        val style = ClockStyle(
            dial = dial,
            ink = pick("aiguilles", Ink.entries, Ink::id, d.ink),
            second = pick("trotteuse", SecondHand.entries, SecondHand::id, d.second),
            font = pick("police", ClockFont.entries, ClockFont::id, d.font),
            digits = pick("chiffres", Digits.entries, Digits::id, d.digits),
            date = o.optBoolean("date", d.date),
            glass = o.optInt("reflet", d.glass).coerceIn(0, ClockStyle.GLASS_MAX),
            shine = o.optInt("brillance", d.shine).coerceIn(0, 100),
            shineSize = o.optInt("taille_brillance", d.shineSize).coerceIn(ClockStyle.SHINE_SIZE_MIN, ClockStyle.SHINE_SIZE_MAX),
            streak = o.optInt("trait", d.streak).coerceIn(0, 100),
            h24 = o.optBoolean("24h", d.h24),
        ).readable()
        val motion = o.optInt("mouvement", ClockPrefs.DEFAULT_MOTION).coerceIn(0, ClockPrefs.MAX_MOTION)
        return SavedWatch(clean(o.optString("nom")).ifEmpty { "Montre ${index + 1}" }, style, motion)
    }
}
