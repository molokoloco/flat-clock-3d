package fr.julienweb.horloge

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Aiguilles et chiffres : translucides comme en 2013, ou pleins. */
enum class Ink(val id: String) { TRANSLUCENT("translucide"), WHITE("blanc"), BLACK("noir") }

/** Trotteuse : de la teinte des aiguilles, rouge, ou absente. */
enum class SecondHand(val id: String) { MATCHED("assortie"), RED("rouge"), NONE("sans") }

enum class Digits(val id: String) { ALL("12"), QUARTERS("4"), ROMAN("romains"), NONE("aucun") }

/**
 * Les quatre polices (toutes OFL, voir licenses/). [variation] fixe la graisse des polices variables (sans elle,
 * Montserrat sort en Thin) ; [features] demande à Playfair ses chiffres alignés (les siens sont elzéviriens) ;
 * [scale] compense la largeur et la hauteur des chiffres par rapport à Orbitron.
 */
enum class ClockFont(
    val id: String,
    val res: Int,
    val variation: String?,
    val features: String?,
    val scale: Float,
) {
    ORBITRON("orbitron", R.font.orbitron, null, null, 1f),
    MONTSERRAT("montserrat", R.font.montserrat, "'wght' 600", null, 1.04f),
    BEBAS("bebas", R.font.bebas_neue, null, null, 1.34f),
    PLAYFAIR("playfair", R.font.playfair_display, "'wght' 600", "'lnum' 1", 1.12f);

    fun applyTo(paint: Paint, context: Context) {
        paint.typeface = typeface(context)
        paint.fontFeatureSettings = features
        variation?.let { paint.fontVariationSettings = it }
    }

    fun typeface(context: Context): Typeface = context.resources.getFont(res)
}

/** Les 7 réglages de la montre, les mêmes pour le fond animé et pour le widget « Horloge 3D ». */
data class ClockStyle(
    val dial: Int,
    val ink: Ink,
    val second: SecondHand,
    val font: ClockFont,
    val digits: Digits,
    val date: Boolean,
    /** Reflet du verre, en % de celui de 2013. */
    val glass: Int,
) {
    /** Cadran clair : le verre y fait de l'ombre au lieu d'éclaircir, et le translucide devient sombre. */
    val lightDial get() = Color.luminance(dial) > LIGHT

    val preset: Preset? get() = Preset.entries.firstOrNull { it.style == this }

    /** Aiguilles et chiffres se liraient-ils sur ce cadran ? (blanc sur blanc, noir sur noir : non) */
    fun accepts(ink: Ink): Boolean {
        val l = when (ink) {
            Ink.TRANSLUCENT -> return true
            Ink.WHITE -> 1f
            Ink.BLACK -> 0f
        }
        val d = Color.luminance(dial)
        return (maxOf(l, d) + 0.05f) / (minOf(l, d) + 0.05f) >= MIN_CONTRAST
    }

    /** Après un changement de cadran : passe du blanc au noir (ou l'inverse) si la montre devenait illisible. */
    fun readable(): ClockStyle = when {
        accepts(ink) -> this
        ink == Ink.WHITE -> copy(ink = Ink.BLACK)
        else -> copy(ink = Ink.WHITE)
    }

    fun save(prefs: SharedPreferences) {
        prefs.edit()
            .putInt(KEY_DIAL, dial)
            .putString(KEY_INK, ink.id)
            .putString(KEY_SECOND, second.id)
            .putString(KEY_FONT, font.id)
            .putString(KEY_DIGITS, digits.id)
            .putBoolean(KEY_DATE, date)
            .putInt(KEY_GLASS, glass)
            .apply()
    }

    companion object {
        /** Le turquoise de css/myClock.css (2013). */
        val TEAL = Color.rgb(0x02, 0x68, 0x73)
        private const val LIGHT = 0.35f
        private const val MIN_CONTRAST = 2f

        private const val KEY_DIAL = "dial"
        private const val KEY_INK = "ink"
        private const val KEY_SECOND = "second"
        private const val KEY_FONT = "font"
        private const val KEY_DIGITS = "digits"
        private const val KEY_DATE = "date"
        private const val KEY_GLASS = "glass"

        /** Les dix pastilles du réglage « Couleur du cadran » : nom lu par TalkBack, couleur. */
        val DIALS = listOf(
            R.string.dial_teal to TEAL,
            R.string.dial_night to Color.rgb(0x12, 0x23, 0x3F),
            R.string.dial_blue to Color.rgb(0x1F, 0x5F, 0xA8),
            R.string.dial_green to Color.rgb(0x14, 0x50, 0x3A),
            R.string.dial_burgundy to Color.rgb(0x6E, 0x14, 0x23),
            R.string.dial_orange to Color.rgb(0xC6, 0x5A, 0x16),
            R.string.dial_white to Color.rgb(0xF4, 0xF4, 0xF1),
            R.string.dial_silver to Color.rgb(0xB6, 0xBB, 0xC1),
            R.string.dial_anthracite to Color.rgb(0x2D, 0x31, 0x36),
            R.string.dial_black to Color.rgb(0x0A, 0x0A, 0x0B),
        )

        /** Clés absentes (2.1 mise à jour, première ouverture) : la montre de 2013, à l'identique. */
        fun load(prefs: SharedPreferences): ClockStyle {
            val d = Preset.Y2013.style
            fun <T> pick(key: String, all: List<T>, id: (T) -> String, def: T): T {
                val v = prefs.getString(key, null) ?: return def
                return all.firstOrNull { id(it) == v } ?: def
            }
            return ClockStyle(
                dial = prefs.getInt(KEY_DIAL, d.dial) or (0xFF shl 24),
                ink = pick(KEY_INK, Ink.entries, Ink::id, d.ink),
                second = pick(KEY_SECOND, SecondHand.entries, SecondHand::id, d.second),
                font = pick(KEY_FONT, ClockFont.entries, ClockFont::id, d.font),
                digits = pick(KEY_DIGITS, Digits.entries, Digits::id, d.digits),
                date = prefs.getBoolean(KEY_DATE, d.date),
                glass = prefs.getInt(KEY_GLASS, d.glass).coerceIn(0, 100),
            )
        }

        fun load(context: Context) = load(ClockPrefs.of(context))
    }
}

/** Cinq montres toutes faites. Un modèle fixe les 7 réglages de la montre, jamais le fond animé. */
enum class Preset(val id: String, val label: Int, val style: ClockStyle) {
    Y2013(
        "2013", R.string.preset_2013,
        ClockStyle(ClockStyle.TEAL, Ink.TRANSLUCENT, SecondHand.MATCHED, ClockFont.ORBITRON, Digits.ALL, true, 100),
    ),
    MONO(
        "noir-et-blanc", R.string.preset_mono,
        ClockStyle(
            Color.rgb(0x0A, 0x0A, 0x0B), Ink.WHITE, SecondHand.MATCHED, ClockFont.MONTSERRAT, Digits.QUARTERS, false, 45,
        ),
    ),
    STATION(
        "gare", R.string.preset_station,
        ClockStyle(Color.rgb(0xF4, 0xF4, 0xF1), Ink.BLACK, SecondHand.RED, ClockFont.BEBAS, Digits.ALL, false, 50),
    ),
    CLASSIC(
        "classique", R.string.preset_classic,
        ClockStyle(
            Color.rgb(0x12, 0x23, 0x3F), Ink.WHITE, SecondHand.MATCHED, ClockFont.PLAYFAIR, Digits.ROMAN, true, 60,
        ),
    ),
    MINIMAL(
        "minimal", R.string.preset_minimal,
        ClockStyle(
            Color.rgb(0x2D, 0x31, 0x36), Ink.WHITE, SecondHand.NONE, ClockFont.MONTSERRAT, Digits.NONE, false, 30,
        ),
    ),
}

/** Emplacements tout faits de la montre dans le fond animé : taille et centre, en % de l'écran. */
enum class Placement(val id: String, val size: Int, val x: Int, val y: Int) {
    /** Celui de la démo de 2013, et de la 2.1. */
    CENTER("centre", ClockPrefs.DEFAULT_SIZE, ClockPrefs.DEFAULT_POS_X, ClockPrefs.DEFAULT_POS),
    /** La place et la taille d'un widget 2 x 2 en haut à gauche de l'accueil, à côté de la météo. */
    TOP_LEFT("haut-gauche", 47, 31, 21);

    val spot get() = Spot(size, x, y)
}

/**
 * Les deux écrans du fond animé, chacun avec sa place et sa taille de montre (3.1). L'accueil garde les clés de la
 * 2.1 et de la 3.0 ; le verrouillage a les siennes, et tant qu'il n'a pas été réglé, il reprend celles de l'accueil.
 */
enum class Screen(val id: String, val sizeKey: String, val xKey: String, val yKey: String) {
    LOCK("verrouillage", "lock_size", "lock_pos_x", "lock_pos"),
    HOME("accueil", ClockPrefs.KEY_SIZE, ClockPrefs.KEY_POS_X, ClockPrefs.KEY_POS),
}

/** Place de la montre sur un écran : taille en % du plus petit côté, centre en % de la largeur et de la hauteur. */
data class Spot(val size: Int, val x: Int, val y: Int) {

    fun save(prefs: SharedPreferences, screen: Screen) {
        prefs.edit().putInt(screen.sizeKey, size).putInt(screen.xKey, x).putInt(screen.yKey, y).apply()
    }

    companion object {
        fun load(prefs: SharedPreferences, screen: Screen): Spot {
            val home = Spot(
                prefs.getInt(ClockPrefs.KEY_SIZE, ClockPrefs.DEFAULT_SIZE),
                prefs.getInt(ClockPrefs.KEY_POS_X, ClockPrefs.DEFAULT_POS_X),
                prefs.getInt(ClockPrefs.KEY_POS, ClockPrefs.DEFAULT_POS),
            )
            if (screen == Screen.HOME) return home
            return Spot(
                prefs.getInt(screen.sizeKey, home.size),
                prefs.getInt(screen.xKey, home.x),
                prefs.getInt(screen.yKey, home.y),
            )
        }
    }
}

/** Préférences `flatclock`, partagées par le fond animé, le widget et les réglages. Clés de la 2.1 conservées. */
object ClockPrefs {
    const val NAME = "flatclock"
    const val KEY_SIZE = "size"          // % du plus petit côté de l'écran
    const val KEY_POS = "pos"            // % de la hauteur, centre de l'horloge
    const val KEY_POS_X = "pos_x"        // % de la largeur, centre de l'horloge
    const val KEY_PHOTO = "photo"        // horodatage de la dernière photo choisie, 0 = fond rayé
    const val KEY_MOTION = "motion"      // force du mouvement 3D, % de celle de la 2.1
    const val PHOTO_FILE = "fond.jpg"

    const val DEFAULT_SIZE = 80
    const val DEFAULT_POS = 50
    const val DEFAULT_POS_X = 50
    const val DEFAULT_MOTION = 100

    fun of(context: Context): SharedPreferences = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
}
