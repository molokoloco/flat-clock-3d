package fr.julienweb.horloge

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import fr.julienweb.horloge.widget3d.PlacedWidgets
import java.io.File

/** Aiguilles et chiffres : translucides comme en 2013, ou pleins. */
enum class Ink(val id: String) { TRANSLUCENT("translucide"), WHITE("blanc"), BLACK("noir") }

/** Trotteuse : de la teinte des aiguilles, rouge, ou absente. */
enum class SecondHand(val id: String) { MATCHED("assortie"), RED("rouge"), NONE("sans") }

enum class Digits(val id: String) { ALL("12"), QUARTERS("4"), ROMAN("romains"), NONE("aucun") }

/**
 * Les cinq polices (toutes OFL, voir licenses/). [variation] fixe la graisse des polices variables (sans elle,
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
    PLAYFAIR("playfair", R.font.playfair_display, "'wght' 600", "'lnum' 1", 1.12f),
    /** La police des titres de l'appli et de julienweb.fr. */
    SQUADA("squada", R.font.squada_one, null, null, 1.42f);

    fun applyTo(paint: Paint, context: Context) {
        paint.typeface = typeface(context)
        paint.fontFeatureSettings = features
        variation?.let { paint.fontVariationSettings = it }
    }

    fun typeface(context: Context): Typeface = context.resources.getFont(res)
}

/** Les 11 réglages de la montre, les mêmes pour le fond animé et pour le widget « Horloge 3D ». */
data class ClockStyle(
    val dial: Int,
    val ink: Ink,
    val second: SecondHand,
    val font: ClockFont,
    val digits: Digits,
    val date: Boolean,
    /** Reflet du verre, en % de celui de 2013 (100), jusqu'à [GLASS_MAX]. */
    val glass: Int,
    /** Brillance du verre (22/12/2026) : lueur blanche en haut du cadran, absente en 2013 ; 0 = sans, 100 = la plus forte. */
    val shine: Int = 0,
    /** Taille du point de lumière de la brillance, en % de celle de départ ([SHINE_SIZE_MIN] à [SHINE_SIZE_MAX]). */
    val shineSize: Int = 100,
    /**
     * Trait de brillance (22/12/2026) : bande claire en biais, celle du logo JulienWeb au survol, qui passe une fois
     * à l'allumage de l'écran sur le fond animé ; 0 = sans.
     */
    val streak: Int = 0,
    /** Cadran sur 24 heures : l'après-midi, 13 à 24 à la place de 1 à 12 ([numeral]). */
    val h24: Boolean = false,
) {
    /** Cadran clair : le verre y fait de l'ombre au lieu d'éclaircir, et le translucide devient sombre. */
    val lightDial get() = Color.luminance(dial) > LIGHT

    val preset: Preset? get() = Preset.entries.firstOrNull { it.style == this }

    /** Vrai si les chiffres changent l'après-midi. Les romains (XXIII, trop large) et le cadran sans chiffres restent. */
    val turns: Boolean get() = h24 && (digits == Digits.ALL || digits == Digits.QUARTERS)

    /**
     * Nombre peint à la position [i] (0 en haut, puis dans le sens des aiguilles) quand il est [hour] heures. En haut, 12
     * reste jusqu'à 13 h : avec 24, midi et demi se lirait minuit et demi.
     */
    fun numeral(i: Int, hour: Int): Int = when {
        !turns || hour < 12 -> if (i == 0) 12 else i
        i == 0 -> if (hour == 12) 12 else 24
        else -> i + 12
    }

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

    /** [prefix] : montre d'un widget à part ([PlacedWidgets]) ; vide, celle du fond animé. */
    fun save(prefs: SharedPreferences, prefix: String = "") {
        prefs.edit()
            .putInt(prefix + KEY_DIAL, dial)
            .putString(prefix + KEY_INK, ink.id)
            .putString(prefix + KEY_SECOND, second.id)
            .putString(prefix + KEY_FONT, font.id)
            .putString(prefix + KEY_DIGITS, digits.id)
            .putBoolean(prefix + KEY_DATE, date)
            .putInt(prefix + KEY_GLASS, glass)
            .putInt(prefix + KEY_SHINE, shine)
            .putInt(prefix + KEY_SHINE_SIZE, shineSize)
            .putInt(prefix + KEY_STREAK, streak)
            .putBoolean(prefix + KEY_H24, h24)
            .apply()
    }

    companion object {
        /** Le turquoise de css/myClock.css (2013). */
        val TEAL = Color.rgb(0x02, 0x68, 0x73)
        /** Le jaune de JulienWeb (julienweb.fr, couleur secondaire de la charte) : cadran du modèle Julien. */
        val YELLOW = Color.rgb(0xF5, 0xFF, 0x00)
        private const val LIGHT = 0.35f
        private const val MIN_CONTRAST = 2f

        private const val KEY_DIAL = "dial"
        private const val KEY_INK = "ink"
        private const val KEY_SECOND = "second"
        private const val KEY_FONT = "font"
        private const val KEY_DIGITS = "digits"
        private const val KEY_DATE = "date"
        private const val KEY_GLASS = "glass"
        private const val KEY_SHINE = "shine"
        private const val KEY_SHINE_SIZE = "shine_size"
        private const val KEY_STREAK = "streak"
        private const val KEY_H24 = "h24"

        /** Reflet le plus fort : deux fois celui de 2013. */
        const val GLASS_MAX = 200
        const val SHINE_SIZE_MIN = 50
        const val SHINE_SIZE_MAX = 300

        /** Les onze pastilles du réglage « Couleur du cadran » : nom lu par TalkBack, couleur. */
        val DIALS = listOf(
            R.string.dial_yellow to YELLOW,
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

        /**
         * La montre de 2013, celle du modèle « 2013 » : aussi celle des clés absentes, pour qu'une mise à jour ne
         * change la montre de personne.
         */
        val ORIGINAL_2013 = ClockStyle(TEAL, Ink.TRANSLUCENT, SecondHand.MATCHED, ClockFont.ORBITRON, Digits.ALL, true, 100)

        @Volatile private var seedChecked = false

        /**
         * Installation neuve, jamais mise à jour, sans montre enregistrée : le modèle Julien (mouvement 3D à 200 %
         * compris) et la montre à 65 % sur l'écran de verrouillage, écrits une fois. Une mise à jour (2.1, 3.x) garde
         * la montre de 2013 des clés absentes, son mouvement à 100 %, et un verrouillage qui reprend la taille de
         * l'accueil.
         */
        fun seed(context: Context, prefs: SharedPreferences) {
            if (seedChecked) return
            seedChecked = true
            if (prefs.contains(KEY_DIAL)) return
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (info.firstInstallTime != info.lastUpdateTime) return
            Preset.JULIEN.style.save(prefs)
            val edit = prefs.edit()
            if (!prefs.contains(ClockPrefs.KEY_MOTION)) edit.putInt(ClockPrefs.KEY_MOTION, Preset.JULIEN.motion)
            if (!prefs.contains(Screen.LOCK.sizeKey)) edit.putInt(Screen.LOCK.sizeKey, ClockPrefs.DEFAULT_LOCK_SIZE)
            edit.apply()
        }

        /**
         * Clés absentes : [d], la montre de 2013 à l'identique (2.1 mise à jour), ou le modèle d'un widget. Montre
         * enregistrée avant le réglage 12 h / 24 h (3.7) : elle reste sur 12 heures, sauf si c'est un modèle à
         * l'identique, qu'elle suit : le modèle Julien passe à 24 heures.
         */
        fun load(prefs: SharedPreferences, prefix: String = "", d: ClockStyle = ORIGINAL_2013): ClockStyle {
            fun <T> pick(key: String, all: List<T>, id: (T) -> String, def: T): T {
                val v = prefs.getString(prefix + key, null) ?: return def
                return all.firstOrNull { id(it) == v } ?: def
            }
            val s = ClockStyle(
                dial = prefs.getInt(prefix + KEY_DIAL, d.dial) or (0xFF shl 24),
                ink = pick(KEY_INK, Ink.entries, Ink::id, d.ink),
                second = pick(KEY_SECOND, SecondHand.entries, SecondHand::id, d.second),
                font = pick(KEY_FONT, ClockFont.entries, ClockFont::id, d.font),
                digits = pick(KEY_DIGITS, Digits.entries, Digits::id, d.digits),
                date = prefs.getBoolean(prefix + KEY_DATE, d.date),
                glass = prefs.getInt(prefix + KEY_GLASS, d.glass).coerceIn(0, GLASS_MAX),
                shine = prefs.getInt(prefix + KEY_SHINE, d.shine).coerceIn(0, 100),
                shineSize = prefs.getInt(prefix + KEY_SHINE_SIZE, d.shineSize).coerceIn(SHINE_SIZE_MIN, SHINE_SIZE_MAX),
                streak = prefs.getInt(prefix + KEY_STREAK, d.streak).coerceIn(0, 100),
                h24 = prefs.getBoolean(prefix + KEY_H24, false),
            )
            if (prefs.contains(prefix + KEY_H24)) return s
            return Preset.entries.firstOrNull { it.style.copy(h24 = false) == s }?.style ?: s
        }

        fun load(context: Context) = load(ClockPrefs.of(context))
    }
}

/**
 * Six montres toutes faites, dans l'ordre de la rangée (qui défile). Un modèle fixe les 11 réglages de la montre et
 * le mouvement 3D ([motion]), jamais l'image du fond ni la place de la montre. La 2013 d'origine en tête,
 * puis Julien, en jaune JulienWeb ; reflet à 50 %, car sur un cadran clair il assombrit le pourtour (à 200 %, le jaune
 * tournait au kaki) ; brillance 56 % et trait 62 %, valeurs réglées à la main ; trotteuse rouge depuis la 3.5 (noire
 * avant) ; 24 heures depuis la 3.7, le seul des six. Le Minimal garde son cadran anthracite.
 * Mouvement : 2013 à 100 % ; Julien et Classique à 200 % ; Noir et blanc 80 % ; Minimal 50 % ;
 * Gare 30 % jusqu'à la 3.4, 60 % depuis la 3.5. Le modèle reste coché si l'on bouge ensuite le mouvement.
 */
enum class Preset(val id: String, val label: Int, val style: ClockStyle, val motion: Int = ClockPrefs.MAX_MOTION) {
    Y2013("2013", R.string.preset_2013, ClockStyle.ORIGINAL_2013, ClockPrefs.DEFAULT_MOTION),
    JULIEN(
        "julien", R.string.preset_julien,
        ClockStyle(
            ClockStyle.YELLOW, Ink.BLACK, SecondHand.RED, ClockFont.ORBITRON, Digits.ALL, true, 50,
            shine = 56, shineSize = 140, streak = 62, h24 = true,
        ),
    ),
    MONO(
        "noir-et-blanc", R.string.preset_mono,
        ClockStyle(
            Color.rgb(0x0A, 0x0A, 0x0B), Ink.WHITE, SecondHand.MATCHED, ClockFont.MONTSERRAT, Digits.QUARTERS, false, 45,
            streak = 60,
        ),
        motion = 80,
    ),
    STATION(
        "gare", R.string.preset_station,
        ClockStyle(Color.rgb(0xF4, 0xF4, 0xF1), Ink.BLACK, SecondHand.RED, ClockFont.BEBAS, Digits.ALL, false, 50),
        motion = 60,
    ),
    CLASSIC(
        "classique", R.string.preset_classic,
        ClockStyle(
            Color.rgb(0x12, 0x23, 0x3F), Ink.WHITE, SecondHand.MATCHED, ClockFont.PLAYFAIR, Digits.ROMAN, true, 60,
            shine = 45, shineSize = 120,
        ),
    ),
    MINIMAL(
        "minimal", R.string.preset_minimal,
        ClockStyle(
            Color.rgb(0x2D, 0x31, 0x36), Ink.WHITE, SecondHand.NONE, ClockFont.MONTSERRAT, Digits.NONE, false, 30,
            streak = 35,
        ),
        motion = 50,
    ),
}

/** Emplacements tout faits de la montre dans le fond animé : taille et centre, en % de l'écran. */
enum class Placement(val id: String, val size: Int, val x: Int, val y: Int) {
    /** Celui de la démo de 2013, et de la 2.1 ; plus petit sur l'écran de verrouillage ([size]). */
    CENTER("centre", ClockPrefs.DEFAULT_SIZE, ClockPrefs.DEFAULT_POS_X, ClockPrefs.DEFAULT_POS),
    /** La place et la taille d'un widget 2 x 2 en haut à gauche de l'accueil, à côté de la météo. */
    TOP_LEFT("haut-gauche", 47, 31, 21);

    /** Plus petite sur l'écran de verrouillage, où 80 % était un peu trop grand. */
    fun size(screen: Screen) = if (this == CENTER && screen == Screen.LOCK) ClockPrefs.DEFAULT_LOCK_SIZE else size
}

/**
 * Les deux écrans du fond animé, chacun avec sa place et sa taille de montre (3.1), et son image de fond (3.3).
 * L'accueil garde les clés et le fichier de la 2.1 et de la 3.0 ; le verrouillage a les siens, et tant qu'il n'a pas
 * été réglé, il reprend ceux de l'accueil. La montre se masque sur l'un, l'autre ou les deux (3.5) : l'écran garde
 * alors son image seule. Rendre l'écran à un autre fond demanderait la permission SET_WALLPAPER, et l'appli n'en a aucune.
 *
 * Une image par écran : par exemple détaillée sur le verrouillage, plus sobre sur l'accueil où il y a les icônes.
 */
enum class Screen(
    val id: String, val sizeKey: String, val xKey: String, val yKey: String,
    /** Horodatage de la dernière image choisie pour cet écran, 0 = fond par défaut ; [photoFile] : l'image. */
    val photoKey: String, val photoFile: String,
    /** Montre affichée sur cet écran ; absent = oui. */
    val watchKey: String,
) {
    LOCK("verrouillage", "lock_size", "lock_pos_x", "lock_pos", "lock_photo", "fond_verrouillage.jpg", "lock_watch"),
    HOME("accueil", ClockPrefs.KEY_SIZE, ClockPrefs.KEY_POS_X, ClockPrefs.KEY_POS, ClockPrefs.KEY_PHOTO,
        ClockPrefs.PHOTO_FILE, "home_watch");

    /** Faux : le fond animé ne dessine que l'image de cet écran. */
    fun showsWatch(prefs: SharedPreferences) = prefs.getBoolean(watchKey, true)

    /** Vrai si cet écran a son propre fond (image ou fond par défaut) ; faux : le verrouillage suit l'accueil. */
    fun ownPhoto(prefs: SharedPreferences) = this == HOME || prefs.contains(photoKey)

    /** Image de fond de cet écran, ou null pour le fond par défaut. */
    fun photo(context: Context, prefs: SharedPreferences): File? =
        context.getFileStreamPath(if (ownPhoto(prefs)) photoFile else HOME.photoFile).takeIf { it.exists() }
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
    const val KEY_PHOTO = "photo"        // horodatage de la dernière image de l'accueil, 0 = fond par défaut
    const val KEY_MOTION = "motion"      // force du mouvement 3D, % de celle de la 2.1
    const val KEY_ALARM_APP = "alarm_app"  // paquet de l'appli Horloge choisie, absent = celle de PhoneClock
    const val PHOTO_FILE = "fond.jpg"    // image de l'accueil, et du verrouillage tant qu'il n'a pas la sienne

    const val DEFAULT_SIZE = 80
    /** Écran de verrouillage, installation neuve et emplacement « Au centre ». */
    const val DEFAULT_LOCK_SIZE = 65
    const val DEFAULT_POS = 50
    const val DEFAULT_POS_X = 50
    const val DEFAULT_MOTION = 100
    const val MAX_MOTION = 200

    /** Réglages de la montre ; à la première lecture d'une installation neuve, le modèle Julien ([ClockStyle.seed]). */
    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE).also { ClockStyle.seed(context, it) }
}
