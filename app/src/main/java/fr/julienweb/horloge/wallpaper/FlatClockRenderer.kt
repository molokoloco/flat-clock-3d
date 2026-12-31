package fr.julienweb.horloge.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.animation.PathInterpolator
import fr.julienweb.horloge.ClockFont
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.Digits
import fr.julienweb.horloge.Ink
import fr.julienweb.horloge.SecondHand
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * flatClock3d (molokoloco, 2013) redessiné sur un Canvas Android, mode « emboss » de la démo bureau.
 *
 * Toutes les cotes sont en px CSS de la démo (#content = 260 x 260) ; `k` convertit en px de l'écran.
 * La 3D CSS (perspective 700 px, calques plats, tranche en 50 facettes) est refaite avec des matrices 4x4
 * (M4) : chaque calque plat est projeté par une homographie (Matrix.setPolyToPoly sur ses 4 coins), ce
 * qui est exact pour un plan. Le cadran (fond, chiffres, graduations, aiguilles, date) est peint une fois
 * par seconde dans un bitmap ; seul le placement 3D change à chaque image.
 *
 * Couleurs, police, chiffres, date et verre viennent de [style]. Le modèle « 2013 » redonne la démo au pixel :
 * les valeurs commentées en CSS ci-dessous sont les siennes, les autres styles en partent.
 */
class FlatClockRenderer(private val context: Context) {

    // ---- Cotes de css/myClock.css ----
    companion object {
        private const val SIZE = 260.0
        private const val HALF = 130.0
        /**
         * Brillance (22/12/2026), dans le repère 260 x 260 du verre : disque qui la contient, cercle haut qui découpe la
         * lentille (bas à y = 112, au-dessus du centre), point de lumière en haut à gauche, glissement par degré. Le
         * disque est le verre entier : à 123, la lentille s'arrêtait à 7 px du bord du cadran.
         */
        private const val SHINE_R = 130f
        private const val SHINE_CY = -36f
        private const val SHINE_CR = 148f
        private const val SPOT_X = 90f
        private const val SPOT_Y = 56f
        private const val SPOT_R = 30f
        private const val SHINE_PARALLAX = 0.6
        /**
         * Trait de brillance (22/12/2026), repris du reflet du logo JulienWeb au survol (julienweb.fr,
         * js/jw-sticky-bars.css § 10 : linear-gradient(115deg, transparent 38 %, blanc .5 à 50 %, transparent 62 %),
         * background-size 250 % 100 %, inset 1 %). La bande y couvre 24 % d'une ligne de dégradé de 2,69 diamètres,
         * soit 0,645 diamètre = 168 px sur 260, penchée de 25° (115 - 90). Ici : largeur, abscisse de son milieu
         * montre à plat, angle avec la verticale (haut vers la droite), disque qui la contient, glissement par degré,
         * blanc au milieu à 100 %.
         */
        private const val STREAK_W = 168f
        private const val STREAK_X = 96f
        private const val STREAK_ANGLE = 25f
        private const val STREAK_R = 127f
        private const val STREAK_PARALLAX = 2.5
        private const val STREAK_ALPHA = 0.5f
        /** Passage du trait à l'allumage de l'écran, comme le logo au survol : 0,9 s, cubic-bezier(.2, .7, .2, 1). */
        const val SWEEP_MS = 900L
        private const val PERSPECTIVE = 700.0
        private const val SHADOW_PAD = 20f           // marge du bitmap d'ombre (blur 5px = sigma 5, 4 sigma)
        /** Glissement de l'ombre par degré d'inclinaison (px CSS avant perspective) : la parallaxe. */
        private const val SHADOW_PARALLAX = 2.0
        /**
         * Boîte de la montre figée, axe des aiguilles au centre. Vignettes ([renderStill]) : 2 x WIDGET_HALF sur
         * 2 x WIDGET_HALF_H px CSS, l'écusson à la largeur. Calques du widget ([renderWidget]) : carrée,
         * 2 x WIDGET_HALF_H de côté, rendue en WIDGET_SIDE px. Carrée parce que le lanceur HyperOS réduit les
         * aiguilles de l'AnalogClock du rapport plus petit côté du widget / plus grand côté du cadran vide, quand
         * l'ImageView réduit le corps du rapport le plus petit des deux côtés : avec un cadran et des calques
         * carrés de même taille, les deux règles (et celle d'Android) donnent le même facteur (22/12/2026, widget
         * 5x5 de 1116 x 1149 px : trotteuse 11 px trop courte avec l'ancienne boîte de 1280 x 1386). Ombre
         * resserrée : décalée vers le bas seulement (WIDGET_SHADOW_DY), même rayon, flou WIDGET_SHADOW_SIGMA.
         * Même taille de cadran vide : drawable/clock3d_dial_v4.xml ; aiguilles : tools/gen-clock3d-hands.py
         * (WIDGET_HALF du script = WIDGET_HALF_H).
         */
        const val WIDGET_SIDE = 1280
        private const val WIDGET_HALF = 133.0
        private const val WIDGET_HALF_H = 144.0
        private const val WIDGET_SHADOW_DY = 6.0
        private const val WIDGET_SHADOW_SIGMA = 3f
        private const val WIDGET_SHADOW_ALPHA = 0.55f

        /** Aiguilles : largeur et `top` CSS. Mêmes cotes dans tools/gen-clock3d-hands.py. */
        private const val HOUR_W = 8f
        private const val HOUR_TOP = 64f
        private const val MINUTE_W = 4f
        private const val MINUTE_TOP = 52f
        private const val SECOND_W = 2f
        private const val SECOND_TOP = 36f
        /** div.innerCenter : rayon du cadran intérieur. La trotteuse (130 - SECOND_TOP) va jusqu'à son bord. */
        const val INNER_R = 94f
        /**
         * Le cercle du cadran intérieur, et le bout de la trotteuse qui le suit, en segments droits : Skia découpe
         * un arc en segments selon sa rotation, à ±0,37 px près (mesuré le 21/12/2026) ; un polygone de
         * CIRCLE_STEPS côtés s'écarte du cercle de 0,004 px au plus (cadran de 2048 px).
         */
        private const val CIRCLE_STEPS = 1024
        private const val TIP_STEPS = 8
        /** Moyeu des aiguilles pleines et de la trotteuse rouge (rayon) ; les translucides de 2013 n'en ont pas. */
        private const val CAP = 6f
        private const val RED_CAP = 3.5f

        private val SECOND_RED = Color.rgb(0xE2, 0x23, 0x1A)
        private val ROMANS = arrayOf("XII", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI")

        private fun white(a: Float) = Color.argb((a * 255).roundToInt(), 255, 255, 255)
        private fun black(a: Float) = Color.argb((a * 255).roundToInt(), 0, 0, 0)

        /** Fond de l'écran : la photo recadrée au centre, ou sans photo le fond rayé de 2013. */
        fun loadBackground(photoFile: File?, width: Int, height: Int, density: Float): Bitmap {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val photo = photoFile?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            if (photo != null) {
                val scale = max(width / photo.width.toFloat(), height / photo.height.toFloat())
                val m = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((width - photo.width * scale) / 2f, (height - photo.height * scale) / 2f)
                }
                c.drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG))
                photo.recycle()
            } else {
                drawStripes(c, density)
            }
            return bmp
        }

        /**
         * Sans photo : le fond « cicada stripes » de css/styles.css, à la densité de l'écran. Toujours turquoise :
         * c'est une image de fond, un modèle ne la change pas.
         */
        private fun drawStripes(c: Canvas, density: Float) {
            c.drawColor(ClockStyle.TEAL)
            // Couches de la dernière à la première (la première est au-dessus).
            val layers = listOf(
                Triple(53f, 0.19f, false), Triple(37f, 0.17f, false),
                Triple(29f, 0.13f, true), Triple(13f, 0.07f, true),
            )
            val paint = Paint()
            for ((size, alpha, whiteFirst) in layers) {
                val w = white(alpha); val t = Color.TRANSPARENT
                val colors = if (whiteFirst) intArrayOf(w, w, t, t) else intArrayOf(t, t, w, w)
                paint.shader = LinearGradient(
                    0f, 0f, size * density, 0f, colors, floatArrayOf(0f, 0.5f, 0.5f, 1f), Shader.TileMode.REPEAT,
                )
                c.drawRect(0f, 0f, c.width.toFloat(), c.height.toFloat(), paint)
            }
        }
    }

    /**
     * Couleurs déduites des réglages. Encre translucide sur cadran foncé = les valeurs CSS de 2013.
     * Sur un cadran clair, tout ce qui éclaircissait (voile central, verre, encre) assombrit à la place.
     */
    private class Palette(s: ClockStyle) {
        val light = s.lightDial
        val plain = s.ink != Ink.TRANSLUCENT
        private val dark = s.ink == Ink.BLACK || (!plain && light)
        private fun ink(a: Float) = if (dark) black(a) else white(a)

        val dial = s.dial
        /** Tranche : de la couleur du cadran, nuancée quand il est trop clair ou trop sombre pour qu'on la voie. */
        val side = when {
            light -> blend(s.dial, Color.BLACK, 0.28f)
            Color.luminance(s.dial) < 0.04f -> blend(s.dial, Color.WHITE, 0.16f)
            else -> s.dial
        }
        val hand = ink(if (plain) 1f else if (dark) 0.5f else 0.4f)
        val handShadow = black(if (plain) 0.45f else 0.25f)
        val red = s.second == SecondHand.RED
        val second = if (red) SECOND_RED else hand
        val major = ink(if (plain) 1f else 0.9f)
        val minor = ink(if (plain) 0.82f else if (dark) 0.5f else 0.33f)
        val glow = if (plain) Color.TRANSPARENT else ink(0.25f)
        val date = ink(if (plain) 0.78f else if (dark) 0.5f else 0.33f)
        val unit = ink(if (plain) 0.85f else 0.4f)
        val inner = if (light) black(0.04f) else white(if (plain) 0.08f else 0.16f)
        val innerGlow = if (light) Color.TRANSPARENT else white(if (plain) 0.1f else 0.2f)
        val innerShadow = black(0.2f)

        private fun blend(a: Int, b: Int, t: Float) = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt(),
        )
    }

    private val dateFormat = SimpleDateFormat("EEE d MMM", Locale.FRENCH)

    private var width = 0
    private var height = 0
    private var density = 1f
    private var k = 1.0          // px écran par px CSS de l'horloge
    private var originX = 0.0    // coin haut gauche de #content à l'écran
    private var originY = 0.0

    var sizeFraction = 0.8f      // main.js : 80 % du plus petit côté
    var verticalFraction = 0.5f
    var horizontalFraction = 0.5f

    /** Réglages de la montre. En changer ne refait que ce qui en dépend : cadran, verre ; ni le fond ni l'ombre. */
    var style: ClockStyle = ClockStyle.ORIGINAL_2013
        set(value) {
            if (value == field) return
            val faceChanged =
                value.copy(glass = field.glass, shine = field.shine, shineSize = field.shineSize, streak = field.streak) !=
                    field
            val shineChanged =
                value.shine != field.shine || value.shineSize != field.shineSize || value.streak != field.streak
            val glassChanged = value.glass != field.glass || value.lightDial != field.lightDial
            field = value
            palette = Palette(value)
            sidePaint.color = palette.side
            if (faceChanged) { faceBase?.recycle(); faceBase = null }
            if (glassChanged) {
                refletPaint = buildRefletPaint()
                face?.let { refletRim?.recycle(); refletRim = buildRefletRim(it.width) }
            }
            if (shineChanged) updateShine()
        }
    private var palette = Palette(style)

    /**
     * Fonds décodés, par image (chemin, "" = fond rayé) : deux au plus, ceux du verrouillage et de l'accueil quand un
     * seul fond sert les deux écrans : chacune n'est décodée qu'une fois, pas à chaque déverrouillage.
     */
    private val backgrounds = LinkedHashMap<String, Bitmap>()
    private var photoKey = ""
    private var fadeFrom: String? = null
    private val fadePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var faceBase: Bitmap? = null     // fond, date, chiffres, graduations, cercle intérieur
    private var face: Bitmap? = null         // faceBase + aiguilles
    private var faceKey = ""                 // date et chiffres peints dans faceBase
    private var faceSecond = -1L
    private var shadowBmp: Bitmap? = null
    private var refletRim: Bitmap? = null
    private var fs = 1f                       // px du bitmap de cadran par px CSS

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val sidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.side }
    private val sidePath = Path()
    private val pts = FloatArray(8)
    private val src = FloatArray(8)
    private val homography = Matrix()

    /** Tranche : 50 facettes 17 x 10, coins précalculés dans le repère de #rotator. */
    private val sideCorners: Array<DoubleArray> = buildSides()

    private var refletPaint = buildRefletPaint()
    private val refletShift = Matrix()

    private val shineClip = Path().apply { addCircle(HALF.toFloat(), HALF.toFloat(), SHINE_R, Path.Direction.CW) }
    private val shineCircle = Path()
    private val shineLens = Path()
    private val shineShift = Matrix()
    private val shineLensPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shineSpotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shineSpot = Path()
    private val streakBar = Path().apply {
        addRect(-STREAK_W / 2, -2 * HALF.toFloat(), STREAK_W / 2, 2 * HALF.toFloat(), Path.Direction.CW)
    }
    private val streakClip = Path().apply { addCircle(HALF.toFloat(), HALF.toFloat(), STREAK_R, Path.Direction.CW) }
    private val streakPath = Path()
    private val streakMatrix = Matrix()
    private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Avancée du passage du trait, de 0 (bande hors du verre, à gauche) à 1 (à sa place, l'état ordinaire). */
    var streakSweep = 1f
    private val sweepCurve = PathInterpolator(0.2f, 0.7f, 0.2f, 1f)
    /** Milieu de la bande au départ du passage : entière hors du disque, à gauche. */
    private val sweepFrom = (HALF - (STREAK_R + STREAK_W / 2) / cos(Math.toRadians(STREAK_ANGLE.toDouble()))).toFloat()

    init {
        updateShine()
    }

    /** Fondu d'une image de fond à l'autre ([setPhoto] avec fade), de 0 (l'ancienne) à 1 (la nouvelle, l'ordinaire). */
    var photoMix = 1f

    /** Opacité de la montre et de son ombre dans [draw] : elle apparaît en fondu quand elle change de place. */
    var watchAlpha = 1f

    /**
     * Image de fond à dessiner, nulle ou absente = fond rayé ; [fade] : passer de l'ancienne à la nouvelle au rythme de
     * [photoMix]. Vrai si l'image change.
     */
    fun setPhoto(file: File?, fade: Boolean = false): Boolean {
        val key = file?.takeIf { it.exists() }?.path ?: ""
        if (key == photoKey) return false
        fadeFrom = if (fade) photoKey else null
        photoMix = if (fade) 0f else 1f
        photoKey = key
        return true
    }

    /** Une image a changé sur le disque : fonds à redécoder. */
    fun forgetPhotos() {
        backgrounds.values.forEach { it.recycle() }
        backgrounds.clear()
    }

    fun setSize(w: Int, h: Int, dens: Float) {
        if (w == width && h == height && dens == density) return
        width = w; height = h; density = dens
        forgetPhotos()
        relayout()
    }

    /**
     * Place l'horloge selon [sizeFraction], [horizontalFraction] et [verticalFraction]. [sharp] faux : garde les bitmaps à leur définition
     * précédente (curseur de taille qui glisse) ; rappeler avec vrai au relâchement.
     */
    fun relayout(sharp: Boolean = true) {
        if (width == 0) return
        val diameter = sizeFraction * min(width, height)
        k = diameter / SIZE
        originX = horizontalFraction * width - diameter / 2.0
        originY = verticalFraction * height - diameter / 2.0
        if (face == null || (sharp && face!!.width != faceSize())) rebuildBitmaps()
    }

    // ------------------------------------------------------------------ image

    /** rx, ry : rotateX / rotateY de #rotator, en degrés. */
    fun draw(canvas: Canvas, rx: Double, ry: Double, now: Long) {
        val from = fadeFrom
        if (from != null && photoMix < 1f) {
            canvas.drawBitmap(background(from), 0f, 0f, bitmapPaint)
            fadePaint.alpha = (photoMix.coerceAtLeast(0f) * 255).roundToInt()
            canvas.drawBitmap(background(photoKey), 0f, 0f, fadePaint)
        } else {
            fadeFrom = null
            canvas.drawBitmap(background(photoKey), 0f, 0f, bitmapPaint)
        }
        val a = (watchAlpha.coerceIn(0f, 1f) * 255).roundToInt()
        if (a == 0) return
        val layer = if (a < 255) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), a) else -1
        drawWatch(canvas, rx, ry, now)
        if (layer >= 0) canvas.restoreToCount(layer)
    }

    /** L'horloge et son ombre, sans le fond (l'aperçu des réglages a le sien). */
    fun drawWatch(canvas: Canvas, rx: Double, ry: Double, now: Long) {
        ensureFace(now)
        drawBody(canvas, rx, ry, face!!)
        drawReflet(canvas, rx, ry)
    }

    /** #content { perspective:700px } autour de son centre (130,130). */
    private fun perspective() = M4.around(HALF, HALF, M4.persp(PERSPECTIVE))

    /** #shadowBox translate3d(65,65,-400) rotateY(180) scale(1.6), #shadow rotateX(rx-180) rotateY(ry-180). */
    private fun shadowMatrix(rx: Double, ry: Double): DoubleArray {
        val box = M4.around(HALF, HALF, M4.mul(
            M4.t(65.0 - SHADOW_PARALLAX * ry, 65.0 + SHADOW_PARALLAX * rx, -400.0), M4.ry(180.0), M4.s(1.6),
        ))
        val shadow = M4.around(HALF, HALF, M4.mul(M4.rx(rx - 180), M4.ry(ry - 180)))
        return M4.mul(perspective(), box, shadow)
    }

    private fun rotator(rx: Double, ry: Double) =
        M4.mul(perspective(), M4.around(HALF, HALF, M4.mul(M4.rx(rx), M4.ry(ry))))

    /** Ombre, tranche, cadran (sans le reflet). faceBmp nul : l'ombre seule ; withShadow faux : sans elle. */
    private fun drawBody(canvas: Canvas, rx: Double, ry: Double, faceBmp: Bitmap?, withShadow: Boolean = true) {
        // 1. Ombre détachée.
        if (withShadow) {
            val sb = shadowBmp!!
            val p = SHADOW_PAD.toDouble()
            planeTo(shadowMatrix(rx, ry), -p, -p, SIZE + p, SIZE + p, sb.width.toFloat(), sb.height.toFloat())
            canvas.drawBitmap(sb, homography, bitmapPaint)
        }
        if (faceBmp == null) return

        // 2. Tranche : facettes dont la face extérieure regarde l'observateur (backface-visibility:hidden).
        val rot = rotator(rx, ry)
        sidePath.rewind()
        for (c in sideCorners) {
            for (i in 0..3) M4.project(rot, c[i * 3], c[i * 3 + 1], c[i * 3 + 2], pts, i * 2)
            var area = 0f
            for (i in 0..3) {
                val j = (i + 1) % 4
                area += pts[i * 2] * pts[j * 2 + 1] - pts[j * 2] * pts[i * 2 + 1]
            }
            if (area <= 0f) continue
            toScreen(pts)
            sidePath.moveTo(pts[0], pts[1])
            sidePath.lineTo(pts[2], pts[3]); sidePath.lineTo(pts[4], pts[5]); sidePath.lineTo(pts[6], pts[7])
            sidePath.close()
        }
        canvas.drawPath(sidePath, sidePaint)

        // 3. Cadran (#clock, z = 0).
        planeTo(rot, 0.0, 0.0, SIZE, SIZE, faceBmp.width.toFloat(), faceBmp.height.toFloat())
        canvas.drawBitmap(faceBmp, homography, bitmapPaint)
    }

    /**
     * 4. Reflet (#reflet, translateZ(1px)) : dégradé radial dont background-position suit la rotation. Puis la
     * brillance et le trait de brillance (22/12/2026), absents du CSS de 2013.
     */
    private fun drawReflet(canvas: Canvas, rx: Double, ry: Double) {
        if (style.glass == 0 && style.shine == 0 && style.streak == 0) return
        val refletM = M4.mul(rotator(rx, ry), M4.t(0.0, 0.0, 1.0))
        planeTo(refletM, 0.0, 0.0, SIZE, SIZE, SIZE.toFloat(), SIZE.toFloat())
        canvas.save()
        canvas.concat(homography)
        if (style.glass > 0) {
            refletShift.setTranslate((ry * -5).toFloat(), (rx * -1).toFloat())
            refletPaint.shader.setLocalMatrix(refletShift)
            canvas.drawCircle(HALF.toFloat(), HALF.toFloat(), HALF.toFloat(), refletPaint)
        }
        if (style.shine > 0) drawShine(canvas, rx, ry)
        if (style.streak > 0) drawStreak(canvas, ry)
        if (style.glass > 0) {
            canvas.scale(1f / fs, 1f / fs)
            canvas.drawBitmap(refletRim!!, 0f, 0f, bitmapPaint)
        }
        canvas.restore()
    }

    /**
     * Brillance : lentille blanche en haut du verre, plus un point de lumière en haut à gauche. Elles glissent un peu
     * quand la montre penche, comme le reflet d'une lampe restée en place. Le blanc se voit aussi sur un cadran
     * clair, où le reflet de 2013 ne fait qu'assombrir le pourtour.
     */
    private fun drawShine(canvas: Canvas, rx: Double, ry: Double) {
        val dx = (ry * -SHINE_PARALLAX).toFloat()
        val dy = (rx * -SHINE_PARALLAX).toFloat()
        shineCircle.rewind()
        shineCircle.addCircle(HALF.toFloat() + dx, SHINE_CY + dy, SHINE_CR, Path.Direction.CW)
        shineLens.op(shineClip, shineCircle, Path.Op.INTERSECT)
        shineShift.setTranslate(dx, dy)
        shineLensPaint.shader.setLocalMatrix(shineShift)
        shineSpotPaint.shader.setLocalMatrix(shineShift)
        canvas.drawPath(shineLens, shineLensPaint)
        shineSpot.rewind()
        shineSpot.addCircle(SPOT_X + dx, SPOT_Y + dy, spotRadius(), Path.Direction.CW)
        shineSpot.op(shineClip, Path.Op.INTERSECT) // agrandi, le point reste dans le verre
        canvas.drawPath(shineSpot, shineSpotPaint)
    }

    private fun spotRadius() = SPOT_R * style.shineSize / 100f

    /**
     * Trait de brillance : bande claire large et douce, penchée de [STREAK_ANGLE] degrés, celle du logo JulienWeb
     * au survol. Elle traverse le verre de bord à bord et glisse d'un côté à l'autre quand la montre penche. Pendant
     * un passage ([streakSweep] < 1), elle arrive de la gauche et ralentit jusqu'à sa place.
     */
    private fun drawStreak(canvas: Canvas, ry: Double) {
        val rest = STREAK_X + (ry * -STREAK_PARALLAX).toFloat()
        val x = if (streakSweep >= 1f) rest
        else sweepFrom + (rest - sweepFrom) * sweepCurve.getInterpolation(streakSweep)
        streakMatrix.setRotate(STREAK_ANGLE)
        streakMatrix.postTranslate(x, HALF.toFloat())
        streakBar.transform(streakMatrix, streakPath)
        streakPath.op(streakClip, Path.Op.INTERSECT)
        streakPaint.shader.setLocalMatrix(streakMatrix)
        canvas.drawPath(streakPath, streakPaint)
    }

    /** Dégradés de la brillance et du trait, à la force de [ClockStyle.shine] et de [ClockStyle.streak]. */
    private fun updateShine() {
        val s = style.shine / 100f
        shineLensPaint.shader = LinearGradient(
            0f, HALF.toFloat() - SHINE_R, 0f, SHINE_CY + SHINE_CR, white(0.45f * s), white(0.04f * s),
            Shader.TileMode.CLAMP,
        )
        shineSpotPaint.shader = RadialGradient(
            SPOT_X, SPOT_Y, spotRadius(), white(0.55f * s), white(0f), Shader.TileMode.CLAMP,
        )
        val t = white(STREAK_ALPHA * style.streak / 100f)
        streakPaint.shader = LinearGradient(
            -STREAK_W / 2, 0f, STREAK_W / 2, 0f, intArrayOf(white(0f), t, white(0f)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    // ------------------------------------------------------------------ widget

    /**
     * Calques du widget « Horloge 3D », écusson figé à plat (rx = ry = 0), fond transparent, boîte carrée de
     * [WIDGET_SIDE] px centrée sur l'axe : [body] = ombre resserrée + tranche + cadran sans
     * aiguilles ; [reflet] = verre, posé au-dessus des aiguilles. Les aiguilles sont des ressources PNG
     * (tools/gen-clock3d-hands.py) à la même échelle : le lanceur HyperOS refuse les aiguilles en bitmap.
     */
    class WidgetLayers(val body: Bitmap, val reflet: Bitmap)

    fun renderWidget(now: Long): WidgetLayers {
        val body = boxBitmap(WIDGET_SIDE, square = true)
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val base = buildFaceBase(face!!.width, dateFormat.format(cal.time), cal.get(Calendar.HOUR_OF_DAY))
        val c = Canvas(body)
        drawBoxShadow(c)
        drawBody(c, 0.0, 0.0, base, withShadow = false)
        base.recycle()
        val reflet = Bitmap.createBitmap(body.width, body.height, Bitmap.Config.ARGB_8888)
        drawReflet(Canvas(reflet), 0.0, 0.0)
        recycleBitmaps()
        return WidgetLayers(body, reflet)
    }

    /** La montre entière, aiguilles comprises, dans la boîte du widget : vignettes des modèles et planches. */
    fun renderStill(now: Long, side: Int): Bitmap {
        val bmp = boxBitmap(side)
        val c = Canvas(bmp)
        drawBoxShadow(c)
        ensureFace(now)
        drawBody(c, 0.0, 0.0, face!!, withShadow = false)
        drawReflet(c, 0.0, 0.0)
        recycleBitmaps()
        return bmp
    }

    // ------------------------------------------------------------------ couches de la vue éclatée

    /** Une couche de la vue éclatée : son image et ce qu'il faut savoir d'elle pour l'animer (`couches.json`). */
    class Couche(val id: String, val image: Bitmap, val infos: Map<String, Any>)

    /**
     * La montre à plat (rx = ry = 0) en couches séparées, pour une vue éclatée animée, appelée par
     * CouchesMain (build debug). Toile carrée de [side] px, axe des aiguilles
     * au centre, [pxPerCss] px par px CSS. Couches dans l'ordre de dessin, celles du verre seulement si le
     * modèle en a : ombre, cadran sans aiguilles, les trois aiguilles pointées sur midi (à faire tourner ensuite),
     * reflet, brillance, trait, relief du verre. La tranche n'a pas d'image : à plat, aucune de ses facettes ne regarde
     * l'observateur ([drawBody]) ; sa couleur et sa géométrie sont dans [trancheInfos].
     */
    fun renderLayers(now: Long, side: Int, pxPerCss: Double): List<Couche> {
        width = side; height = side; k = pxPerCss
        originX = side / 2.0 - HALF * k
        originY = originX
        rebuildBitmaps()
        ensureFace(now)
        val n = face!!.width
        fun layer(draw: (Canvas) -> Unit) = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
        // Sur le cadran : peint dans un bitmap à sa définition, puis posé comme drawBody pose le cadran.
        fun onDial(draw: (Canvas) -> Unit) = layer { c ->
            val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            draw(Canvas(bmp))
            planeTo(rotator(0.0, 0.0), 0.0, 0.0, SIZE, SIZE, n.toFloat(), n.toFloat())
            c.drawBitmap(bmp, homography, bitmapPaint)
            bmp.recycle()
        }
        // Sur le verre (translateZ(1px)), dans le repère de drawReflet.
        fun onGlass(draw: (Canvas) -> Unit) = layer { c ->
            planeTo(M4.mul(rotator(0.0, 0.0), M4.t(0.0, 0.0, 1.0)), 0.0, 0.0, SIZE, SIZE, SIZE.toFloat(), SIZE.toFloat())
            c.concat(homography)
            draw(c)
        }
        val p = palette
        val cap = if (p.plain) CAP else 0f
        val disc = { r: Number -> mapOf("masque" to "disque de rayon $r px CSS centré sur l'axe") }
        val hours = Couche(
            "aiguille-heures", onDial { drawHand(it, HOUR_W, HOUR_TOP, 0f, p.hand, 0f) },
            mapOf("z_css" to 0, "rotation" to "heures", "angle" to "heures × 30 + minutes / 2 (degrés, sens horaire)"),
        )
        val minutes = Couche(
            "aiguille-minutes", onDial { drawHand(it, MINUTE_W, MINUTE_TOP, 0f, p.hand, cap) },
            mapOf("z_css" to 0, "rotation" to "minutes", "angle" to "minutes × 6, saute à chaque minute"),
        )
        val seconds = if (style.second == SecondHand.NONE) null else Couche(
            "trotteuse", onDial { drawSecond(it, 0f) },
            mapOf("z_css" to 0, "rotation" to "secondes", "saut" to true, "angle" to "secondes × 6, saute à chaque seconde"),
        )
        // Comme ensureFace : trotteuse translucide de 2013 sous les autres, heures au-dessus des minutes ; sinon
        // heures, minutes, trotteuse.
        val hands = if (!p.plain && !p.red) listOfNotNull(seconds, minutes, hours) else listOfNotNull(hours, minutes, seconds)
        val glass = mutableListOf<Couche>()
        if (style.glass > 0) glass += Couche(
            "reflet",
            onGlass {
                refletShift.reset()
                refletPaint.shader.setLocalMatrix(refletShift)
                it.drawCircle(HALF.toFloat(), HALF.toFloat(), HALF.toFloat(), refletPaint)
            },
            mapOf(
                "z_css" to 1, "force_pct" to style.glass,
                "parallaxe" to "le dégradé glisse dans le disque : dx = -5 × ry, dy = -1 × rx (px CSS)",
            ) + disc(130),
        )
        if (style.shine > 0) glass += Couche(
            "brillance", onGlass { drawShine(it, 0.0, 0.0) },
            mapOf(
                "z_css" to 1, "force_pct" to style.shine, "taille_point_pct" to style.shineSize,
                "parallaxe" to "dx = -$SHINE_PARALLAX × ry, dy = -$SHINE_PARALLAX × rx (px CSS)",
                "parallaxe_css_par_deg" to mapOf("x" to -SHINE_PARALLAX, "y" to -SHINE_PARALLAX),
            ) + disc(SHINE_R.roundToInt()),
        )
        if (style.streak > 0) glass += Couche(
            "trait", onGlass { streakSweep = 1f; drawStreak(it, 0.0) },
            mapOf(
                "z_css" to 1, "force_pct" to style.streak,
                "parallaxe" to "dx = -$STREAK_PARALLAX × ry, rien en rx (px CSS)",
                "parallaxe_css_par_deg" to mapOf("x" to 0, "y" to -STREAK_PARALLAX),
                "passage" to "à l'allumage de l'écran : arrive de la gauche (dx = ${"%.1f".format(Locale.ROOT, sweepFrom - STREAK_X)} px CSS) " +
                    "jusqu'à sa place en $SWEEP_MS ms, cubic-bezier(.2, .7, .2, 1)",
            ) + disc(STREAK_R.roundToInt()),
        )
        if (style.glass > 0) glass += Couche(
            "relief",
            onGlass { it.scale(1f / fs, 1f / fs); it.drawBitmap(refletRim!!, 0f, 0f, bitmapPaint) },
            mapOf("z_css" to 1, "note" to "ombres blanches intérieures du #reflet de 2013, dessinées en dernier"),
        )
        return listOf(
            Couche(
                "ombre", layer { drawBody(it, 0.0, 0.0, null) },
                mapOf(
                    "z_css" to -400,
                    "note" to "image = l'ombre telle que dessinée à plat, perspective comprise. Dans le code : disque " +
                        "noir 15 %, flou 5 px CSS, translate3d(65, 65, -400) scale(1,6) sous la perspective",
                    "parallaxe" to "avant perspective : dx = -$SHADOW_PARALLAX × ry, dy = +$SHADOW_PARALLAX × rx (px CSS à z = -400)",
                ),
            ),
            Couche("cadran", onDial { it.drawBitmap(faceBase!!, 0f, 0f, null) }, mapOf("z_css" to 0)),
        ) + hands + glass
    }

    /** La tranche, sans image (voir [renderLayers]) : de quoi la refaire en 3D. */
    fun trancheInfos(): Map<String, Any> = mapOf(
        "couleur" to String.format(Locale.ROOT, "#%06X", palette.side and 0xFFFFFF),
        "rayon_css" to HALF,
        "z_css_de" to -9, "z_css_a" to 1,
        "facettes" to 50, "largeur_facette_css" to 17,
        "note" to "anneau de 50 facettes de 17 × 10 px CSS, translateZ(-4) : visible seulement quand la montre penche",
    )

    /** Boîte en [side] px de large ([square] : celle des calques du widget), et l'horloge placée dedans. */
    private fun boxBitmap(side: Int, square: Boolean = false): Bitmap {
        // L'ombre resserrée doit tenir dans la boîte (2,5 sigma sous le disque).
        check(HALF + WIDGET_SHADOW_DY + 2.5 * WIDGET_SHADOW_SIGMA <= WIDGET_HALF_H) { "ombre hors de la boîte" }
        val halfW = if (square) WIDGET_HALF_H else WIDGET_HALF
        width = side
        height = (side * WIDGET_HALF_H / halfW).roundToInt()
        k = width / (2 * halfW)
        originX = width / 2.0 - HALF * k
        originY = height / 2.0 - HALF * k
        rebuildBitmaps()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    private fun drawBoxShadow(c: Canvas) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = black(WIDGET_SHADOW_ALPHA)
            maskFilter = BlurMaskFilter(sigmaToRadius((WIDGET_SHADOW_SIGMA * k).toFloat()), BlurMaskFilter.Blur.NORMAL)
        }
        c.drawCircle(
            (originX + HALF * k).toFloat(), (originY + (HALF + WIDGET_SHADOW_DY) * k).toFloat(),
            (HALF * k).toFloat(), shadowPaint,
        )
    }

    private fun recycleBitmaps() {
        listOf(face, faceBase, shadowBmp, refletRim).forEach { it?.recycle() }
        face = null; faceBase = null; shadowBmp = null; refletRim = null
    }

    /** Homographie : rectangle (0,0,bw,bh) d'un bitmap -> plan (x0,y0)-(x1,y1) du calque m, à l'écran. */
    private fun planeTo(m: DoubleArray, x0: Double, y0: Double, x1: Double, y1: Double, bw: Float, bh: Float) {
        M4.project(m, x0, y0, 0.0, pts, 0)
        M4.project(m, x1, y0, 0.0, pts, 2)
        M4.project(m, x1, y1, 0.0, pts, 4)
        M4.project(m, x0, y1, 0.0, pts, 6)
        toScreen(pts)
        src[0] = 0f; src[1] = 0f; src[2] = bw; src[3] = 0f
        src[4] = bw; src[5] = bh; src[6] = 0f; src[7] = bh
        homography.setPolyToPoly(src, 0, pts, 0, 4)
    }

    private fun toScreen(a: FloatArray) {
        for (i in 0 until 8 step 2) {
            a[i] = (originX + k * a[i]).toFloat()
            a[i + 1] = (originY + k * a[i + 1]).toFloat()
        }
    }

    private fun buildSides(): Array<DoubleArray> {
        // circalise({targets:'.side', rotate3d:true, startAngle:0, xRadius:130, yRadius:130}) dans
        // #clockBorder (inset 1px, translateZ(-4px)) ; .side 17 x 10, origine (8.5, 5).
        val n = 50
        val box = 258.0
        val xC = (box - 17) / 2
        val yC = (box - 10) / 2
        return Array(n) { i ->
            val a = 2 * Math.PI * i / n
            val left = HALF * cos(a) + xC
            val top = HALF * sin(a) + yC
            val tan = Math.toDegrees(a + Math.PI / 2)
            val m = M4.mul(
                M4.t(1.0, 1.0, -4.0),
                M4.around(8.5, 5.0, M4.mul(M4.t(left, top), M4.rx(90.0), M4.ry(tan))),
            )
            val out = DoubleArray(12)
            val corners = doubleArrayOf(0.0, 0.0, 17.0, 0.0, 17.0, 10.0, 0.0, 10.0)
            for (c in 0..3) {
                val x = corners[c * 2]; val y = corners[c * 2 + 1]
                val w = m[12] * x + m[13] * y + m[15]
                out[c * 3] = (m[0] * x + m[1] * y + m[3]) / w
                out[c * 3 + 1] = (m[4] * x + m[5] * y + m[7]) / w
                out[c * 3 + 2] = (m[8] * x + m[9] * y + m[11]) / w
            }
            out
        }
    }

    // ------------------------------------------------------------------ fond

    /** Fond de l'image [key], décodé à la première demande ; les autres, hors fondu, sont oubliés au-delà de deux. */
    private fun background(key: String): Bitmap = backgrounds[key]
        ?: loadBackground(key.takeIf { it.isNotEmpty() }?.let(::File), width, height, density).also { bmp ->
            backgrounds[key] = bmp
            val spare = backgrounds.keys.filter { it != key && it != photoKey && it != fadeFrom }
            spare.take((backgrounds.size - 2).coerceAtLeast(0)).forEach { backgrounds.remove(it)?.recycle() }
        }

    // ------------------------------------------------------------------ cadran

    private fun faceSize() = (SIZE * k).roundToInt().coerceIn(64, 2048)

    private fun rebuildBitmaps() {
        recycleBitmaps()
        val n = faceSize()
        fs = n / SIZE.toFloat()
        face = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        faceSecond = -1
        shadowBmp = buildShadow()
        refletRim = buildRefletRim(n)
    }

    private fun ensureFace(now: Long) {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val date = dateFormat.format(cal.time)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        // Les chiffres ne changent qu'ensemble : 12 et 1, 12 et 13, puis 24 et 13.
        val key = "$date ${style.numeral(0, hour)} ${style.numeral(1, hour)}"
        if (faceBase == null || key != faceKey) {
            faceBase?.recycle()
            faceBase = buildFaceBase(face!!.width, date, hour)
            faceKey = key
            faceSecond = -1
        }
        val second = now / 1000
        if (second == faceSecond) return
        faceSecond = second
        val c = Canvas(face!!)
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        c.drawBitmap(faceBase!!, 0f, 0f, null)
        // jquery.myClock.js : sec*6, min*6, hours*30 + min/2.
        val s = cal.get(Calendar.SECOND) * 6f
        val m = cal.get(Calendar.MINUTE) * 6f
        val h = cal.get(Calendar.HOUR_OF_DAY) * 30f + cal.get(Calendar.MINUTE) / 2f
        val p = palette
        val cap = if (p.plain) CAP else 0f
        // 2013 : z-index 10, 11, 12 (trotteuse dessous). Pleine ou rouge, elle passe dessus, comme l'AnalogClock.
        val secondUnder = !p.plain && !p.red
        if (secondUnder) drawSecond(c, s)
        if (secondUnder) drawHand(c, MINUTE_W, MINUTE_TOP, m, p.hand, cap)
        drawHand(c, HOUR_W, HOUR_TOP, h, p.hand, 0f)
        if (!secondUnder) drawHand(c, MINUTE_W, MINUTE_TOP, m, p.hand, cap)
        if (!secondUnder) drawSecond(c, s)
    }

    private fun drawSecond(c: Canvas, deg: Float) {
        if (style.second == SecondHand.NONE) return
        drawHand(c, secondPath(fs, if (palette.red) RED_CAP else 0f), deg, palette.second)
    }

    private fun drawHand(c: Canvas, w: Float, top: Float, deg: Float, color: Int, cap: Float) =
        drawHand(c, handPath(fs, w, top, cap), deg, color)

    /** div.sec/.min/.hour > div.clockwise : de `top` à 146 (260 - bottom 114), arrondi 4px. [s] : px par px CSS. */
    private fun handPath(s: Float, w: Float, top: Float, cap: Float): Path {
        val r = min(4f, w / 2) * s
        val rect = RectF((130 - w / 2) * s, top * s, (130 + w / 2) * s, 146 * s)
        val path = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        if (cap > 0) path.op(Path().apply { addCircle(130 * s, 130 * s, cap * s, Path.Direction.CW) }, Path.Op.UNION)
        return path
    }

    private var secondCache: Path? = null
    private var secondCacheKey = 0f to 0f

    /**
     * La trotteuse, à midi. En 2013 son bout arrondi ne touchait le bord du cadran intérieur qu'en son milieu. Ici
     * son bout est l'arc de ce cercle entre ses deux flancs, sur les points exacts du cercle que peint buildFaceBase :
     * à toute taille et sous tout angle, elle s'arrête au bord, sur toute sa largeur. Talon rond (rayon = demi-largeur,
     * l'arrondi 4px de 2013), moyeu de [cap]. [edge] faux : la trotteuse de 2013 (recette).
     */
    fun secondPath(s: Float, cap: Float = 0f, edge: Boolean = true): Path {
        if (!edge) return handPath(s, SECOND_W, SECOND_TOP, cap)
        secondCache?.let { if (secondCacheKey == s to cap) return it }
        val a = 130.0 * s
        val hw = SECOND_W / 2.0 * s
        val radius = INNER_R.toDouble() * s
        val phi = asin(hw / radius)
        val path = Path()
        for (i in 0..TIP_STEPS) {
            val f = -phi + 2 * phi * i / TIP_STEPS
            val x = (a + radius * sin(f)).toFloat()
            val y = (a - radius * cos(f)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val heel = (146.0 * s - hw).toFloat()
        path.lineTo((a + hw).toFloat(), heel)
        path.arcTo(RectF((a - hw).toFloat(), (heel - hw).toFloat(), (a + hw).toFloat(), (heel + hw).toFloat()), 0f, 180f, false)
        path.close()
        if (cap > 0) path.op(Path().apply { addCircle(130 * s, 130 * s, cap * s, Path.Direction.CW) }, Path.Op.UNION)
        secondCache = path
        secondCacheKey = s to cap
        return path
    }

    /** div.innerCenter, en px pour [s] px par px CSS : polygone de CIRCLE_STEPS côtés. */
    fun innerCircle(s: Float) = Path().apply {
        val a = 130.0 * s
        val radius = INNER_R.toDouble() * s
        for (i in 0 until CIRCLE_STEPS) {
            val f = 2 * Math.PI * i / CIRCLE_STEPS
            val x = (a + radius * sin(f)).toFloat()
            val y = (a - radius * cos(f)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    /** Une aiguille et son ombre 0 0 3px (hors d'elle), tournée de [deg] autour de l'axe. */
    private fun drawHand(c: Canvas, path: Path, deg: Float, color: Int) {
        val s = fs
        c.save()
        c.rotate(deg, 130 * s, 130 * s)
        c.save()
        c.clipOutPath(path)
        c.drawPath(path, blurPaint(palette.handShadow, 3f))
        c.restore()
        c.drawPath(path, fill(color))
        c.restore()
    }

    /** Cadran sans aiguilles ; [hour] : l'heure, pour les chiffres d'un cadran sur 24 heures. */
    private fun buildFaceBase(n: Int, date: String, hour: Int): Bitmap {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = fs
        val p = palette
        val cx = 130 * s
        val disc = Path().apply { addCircle(cx, cx, 130 * s, Path.Direction.CW) }

        // #clock : fond + box-shadow inset 0 0 2px rgba(0,0,0,.5)
        c.drawPath(disc, fill(p.dial))
        insetShadow(c, disc, 0f, 0f, 2f, black(0.5f))

        // Ordre de peinture CSS : z-index auto (date, chiffres, graduations), puis .innerCenter (z 2).
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        style.font.applyTo(textPaint, context)
        // Orbitron se place comme dans le navigateur ; les autres polices et les romains, sur la hauteur des capitales.
        val css = style.font == ClockFont.ORBITRON

        // div.date : top 170, 260 x 24, font 16px/24px, rgba(255,255,255,.33)
        if (style.date) {
            textPaint.textSize = 16 * style.font.scale * s
            textPaint.color = p.date
            if (css) drawLine(c, textPaint, date, 0f, 170f, 260f, 24f, null) else drawCentered(c, textPaint, date, 130f, 182f, null)
        }

        // div.digit : 36 x 36, font 24px/36px, rgba(255,255,255,.33) ; 12, 3, 6, 9 à .9 ;
        // text-shadow 0 0 2px rgba(255,255,255,.25) ; centre à 112 px, tourné vers l'extérieur.
        val roman = style.digits == Digits.ROMAN
        textPaint.textSize = 24 * style.font.scale * s * (if (!roman) 1f else if (css) 0.7f else 0.84f)
        val glow = if (p.glow == Color.TRANSPARENT) null
            else Paint(textPaint).apply { color = p.glow; maskFilter = blur(2f) }
        for (i in 0 until 12) {
            val quarter = i % 3 == 0
            val text = when (style.digits) {
                Digits.ALL -> style.numeral(i, hour).toString()
                Digits.QUARTERS -> if (quarter) style.numeral(i, hour).toString() else null
                Digits.ROMAN -> ROMANS[i]
                Digits.NONE -> null
            }
            val a = Math.toRadians(270.0 + i * 30)
            val bx = (112 * cos(a) + 112).toFloat()
            val by = (112 * sin(a) + 112).toFloat()
            textPaint.color = if (quarter) p.major else p.minor
            c.save()
            c.rotate((270f + i * 30f + 90f) % 360f, (bx + 18) * s, (by + 18) * s)
            if (text == null) {
                // Sans chiffre : un index à sa place, plus long et plus large aux quarts.
                val w = if (quarter) 2f else 1.25f
                val h = if (quarter) 10f else 7f
                val rect = RectF((bx + 18 - w) * s, (by + 18 - h) * s, (bx + 18 + w) * s, (by + 18 + h) * s)
                c.drawRoundRect(rect, w * s, w * s, fill(textPaint.color))
            } else if (css && !roman) {
                drawLine(c, textPaint, text, bx, by, 36f, 36f, glow)
            } else {
                drawCentered(c, textPaint, text, bx + 18, by + 18, glow)
            }
            c.restore()
        }

        // div.unit : 2 x 8, rgba(255,255,255,.4), centre à 90 px (188/2 - 8/2), radial. Pas sous un index, qui le dirait deux fois.
        val unitPaint = fill(p.unit)
        for (i in 0 until 12) {
            if (style.digits == Digits.NONE || (style.digits == Digits.QUARTERS && i % 3 != 0)) continue
            val a = 270f + i * 30f
            val r = Math.toRadians(a.toDouble())
            val ux = (130 + 90 * cos(r)).toFloat()
            val uy = (130 + 90 * sin(r)).toFloat()
            c.save()
            c.rotate(a + 90f, ux * s, uy * s)
            c.drawRect((ux - 1) * s, (uy - 4) * s, (ux + 1) * s, (uy + 4) * s, unitPaint)
            c.restore()
        }

        // div.innerCenter : 188 px, rgba(255,255,255,.16), box-shadow 0 0 3px rgba(0,0,0,.2), 0 0 10px rgba(255,255,255,.2)
        val inner = innerCircle(s)
        c.save()
        c.clipOutPath(inner)
        if (p.innerGlow != Color.TRANSPARENT) c.drawPath(inner, blurPaint(p.innerGlow, 10f))
        c.drawPath(inner, blurPaint(p.innerShadow, 3f))
        c.restore()
        c.drawPath(inner, fill(p.inner))
        return bmp
    }

    /**
     * Une ligne de texte dans une boîte CSS (x, y, w, h) avec line-height = h et text-align:center. Un texte plus large
     * que sa boîte (20, 22, 23 et 24 en Orbitron : 40 px pour 36) déborde des deux côtés ; le navigateur le décalerait.
     */
    private fun drawLine(c: Canvas, p: Paint, text: String, x: Float, y: Float, w: Float, h: Float, glow: Paint?) {
        val s = fs
        val fm = p.fontMetrics
        val tw = p.measureText(text)
        val left = x * s + (w * s - tw) / 2
        val baseline = y * s + (h * s - (fm.descent - fm.ascent)) / 2 - fm.ascent
        glow?.let { c.drawText(text, left, baseline, it) }
        c.drawText(text, left, baseline, p)
    }

    /** Texte centré sur (x, y) : en largeur par son avance, en hauteur par celle de ses capitales. */
    private fun drawCentered(c: Canvas, p: Paint, text: String, x: Float, y: Float, glow: Paint?) {
        val cap = Rect().also { p.getTextBounds("H", 0, 1, it) }
        val left = x * fs - p.measureText(text) / 2
        val baseline = y * fs + cap.height() / 2f
        glow?.let { c.drawText(text, left, baseline, it) }
        c.drawText(text, left, baseline, p)
    }

    /** #shadow : disque rgba(0,0,0,.15), filter: blur(5px). */
    private fun buildShadow(): Bitmap {
        val n = ((SIZE + 2 * SHADOW_PAD) * fs).roundToInt()
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = black(0.15f)
            maskFilter = BlurMaskFilter(sigmaToRadius(5f * fs), BlurMaskFilter.Blur.NORMAL)
        }
        val ctr = (130 + SHADOW_PAD) * fs
        c.drawCircle(ctr, ctr, 130 * fs, p)
        return bmp
    }

    /**
     * #reflet : background-size 360px, « ellipse at center » = farthest-corner, rayon 180 * racine(2), blanc .42 au
     * centre. Invisible sur un cadran clair : c'est alors le pourtour qui s'assombrit.
     */
    private fun buildRefletPaint(): Paint {
        val g = style.glass / 100f
        val (center, edge) = if (palette.light) black(0f) to black(0.24f * g) else white(0.42f * g) to white(0f)
        val gradient = RadialGradient(
            180f, 180f, (180 * sqrt(2.0)).toFloat(),
            intArrayOf(center, center, edge, edge), floatArrayOf(0f, 0.08f, 0.70f, 1f), Shader.TileMode.CLAMP,
        )
        return Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradient }
    }

    /** #reflet (emboss) : box-shadow inset 0 0 5px, inset 5px 10px 10px, inset -5px -10px 10px, blanc .2. */
    private fun buildRefletRim(n: Int): Bitmap {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val disc = Path().apply { addCircle(130 * fs, 130 * fs, 130 * fs, Path.Direction.CW) }
        val g = style.glass / 100f
        val color = if (palette.light) black(0.1f * g) else white(0.2f * g)
        insetShadow(c, disc, 0f, 0f, 5f, color)
        insetShadow(c, disc, 5f, 10f, 10f, color)
        insetShadow(c, disc, -5f, -10f, 10f, color)
        return bmp
    }

    /** box-shadow inset dx dy blur sur un disque de 130 px : l'extérieur décalé, flouté, vu au-dedans. */
    private fun insetShadow(c: Canvas, disc: Path, dx: Float, dy: Float, blurCss: Float, color: Int) {
        val s = fs
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 60 * s
            if (blurCss > 0) maskFilter = blur(blurCss)
        }
        c.save()
        c.clipPath(disc)
        c.drawCircle((130 + dx) * s, (130 + dy) * s, (130 + 30) * s, ring)
        c.restore()
    }

    // ------------------------------------------------------------------ outils

    /** Flou d'un box-shadow / text-shadow CSS : sigma = blur / 2. */
    private fun blur(blurCss: Float) =
        BlurMaskFilter(sigmaToRadius(blurCss / 2 * fs), BlurMaskFilter.Blur.NORMAL)

    private fun blurPaint(color: Int, blurCss: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; maskFilter = blur(blurCss)
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    /** Skia : sigma = 0.57735 * rayon + 0.5. */
    private fun sigmaToRadius(sigma: Float) = max(0.1f, (sigma - 0.5f) / 0.57735f)
}
