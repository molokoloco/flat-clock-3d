package fr.julienweb.horloge.wallpaper

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Le calcul de l'inclinaison, sans Android : [TiltTracker] le nourrit du capteur, GesteMain et MouvementMain (build debug)
 * d'un téléphone inventé.
 *
 * Mouvement refait pour la 3.5 :
 * - à la sortie de veille, la montre apparaît penchée comme le téléphone ([begin] avec wake), puis se redresse face à
 *   lui en un peu moins d'une seconde ;
 * - ensuite elle suit les légers mouvements et revient toujours de face : la position de repos rejoint celle du
 *   téléphone, vite s'il ne bouge plus, lentement tant qu'il bouge ;
 * - elle a de l'inertie : un ressort amorti, au lieu du rattrapage exponentiel de 2013.
 */
class TiltModel {

    companion object {
        /** Inclinaison max de l'écusson (la démo de 2013 démarre à 20°, 20°). */
        const val MAX_DEG = 20.0
        /** Part de l'inclinaison du téléphone reprise par l'écusson : « il flotte un peu ». */
        const val GAIN = 0.6
        /**
         * Au-delà de 100 %, le mouvement est exagéré :
         * par point de force au-dessus de 1, le gain prend 1,5 point de plus et l'angle
         * max 45 % de plus. À 200 % : 2,5 fois le gain de la 2.1 au lieu de 2, et 29° au plus au lieu de 20, que
         * le 200 % linéaire atteignait dès 17° de téléphone.
         */
        const val BOOST = 1.5
        const val REACH = 0.45
        /**
         * En dessous de 100 %, le début de l'échelle est resserré :
         * le gain suit force^0,4. 30 % donne 62 % du mouvement de la 2.1 au lieu de 30, 60 %
         * en donne 82 ; 0 % reste immobile, 100 % ne change pas.
         */
        const val LOW_CURVE = 0.4

        /** Retour de face (constante de temps, s) : téléphone tenu immobile, et téléphone qui bouge ([MOVING] °/s). */
        const val TAU_STILL = 1.2
        const val TAU_MOVING = 4.0
        const val MOVING = 15.0

        /**
         * Sortie de veille : la montre reste penchée [WAKE_HOLD] s (l'écran finit de s'allumer, le redressement serait
         * joué dans le noir), est de face à [WAKE_FACE], quoi que fasse la main entre-temps ([WAKE_TAU] : la position de
         * repos colle au téléphone), puis suit de nouveau pleinement, en douceur, à [WAKE_BLEND].
         */
        const val WAKE_HOLD = 0.35
        const val WAKE_TAU = 0.06
        const val WAKE_FACE = 0.85
        const val WAKE_BLEND = 2.2
        /** Tenue où l'on regarde le téléphone de face : tangage entre ces deux angles, roulis nul. */
        const val FACE_PITCH_MIN = 25.0
        const val FACE_PITCH_MAX = 75.0
        /** Angle de départ au plus, en part de l'angle max : posé à plat, le téléphone est très loin de la face. */
        const val WAKE_REACH = 0.7

        /** Ressort : pulsation propre (rad/s) et amortissement (1 = sans dépassement ; 0,8 dépasse d'environ 1,5 %). */
        const val SPRING = 9.0
        const val SPRING_DAMPING = 0.8
        private const val SUBSTEP = 1 / 240.0

        /** Lissage de la gravité et de la vitesse du téléphone (constantes de temps, s). */
        const val GRAVITY_TAU = 0.08
        const val SPEED_TAU = 0.25

        /**
         * Zone morte de la cible (degrés) : le bruit de l'accéléromètre et la dérive de la position de repos
         * relançaient l'animation sans fin (27 images/s téléphone posé, 14 % d'un cœur, mesuré le 17/12/2026).
         */
        const val DEADBAND = 0.4
        /** Écusson de face : écart du téléphone (degrés) qui le remet en mouvement, au-dessus du bruit à toute force. */
        const val REST = 0.9
        /** Écart (degrés) et vitesse (degrés/s) sous lesquels l'écusson rejoint sa cible et l'animation s'arrête. */
        const val SETTLE = 0.02
        const val SETTLE_SPEED = 0.2

        fun wrap(d: Double): Double {
            var x = d
            while (x > 180) x -= 360
            while (x < -180) x += 360
            return x
        }
    }

    /** Réglage « Force du mouvement 3D » : 1 = la 2.1, 0 = écusson immobile. */
    var force = 1.0

    /** Gain et angle max à la force choisie, resserrés en dessous de 1 ([LOW_CURVE]), exagérés au-delà ([BOOST], [REACH]). */
    val gain get() = GAIN * (if (force <= 1) force.pow(LOW_CURVE) else 1 + BOOST * (force - 1))
    val maxDeg get() = if (force <= 1) MAX_DEG else MAX_DEG * (1 + REACH * (force - 1))

    // Rotation affichée, vitesse et cible (degrés CSS : rotateX, rotateY).
    var curX = 0.0; private set
    var curY = 0.0; private set
    private var velX = 0.0
    private var velY = 0.0
    var targetX = 0.0; private set
    var targetY = 0.0; private set
    private var lastFrameNanos = 0L

    // Téléphone : gravité lissée, angles, vitesse, position de repos.
    private val grav = DoubleArray(3)
    var pitch = 0.0; private set
    var roll = 0.0; private set
    private var speedP = 0.0
    private var speedR = 0.0
    private var basePitch = 0.0
    private var baseRoll = 0.0
    private var lastSenseNanos = 0L
    private var sensed = false
    private var waking = false
    private var wakeNanos = 0L
    private var wakeX = 0.0
    private var wakeY = 0.0

    /** Le fond redevient visible : de face, ou penché comme le téléphone à la prochaine mesure si [wake] (veille). */
    fun begin(wake: Boolean) {
        snap(0.0, 0.0)
        rebase()
        waking = wake
    }

    /** La prochaine mesure devient la position de repos. */
    fun rebase() {
        sensed = false
        waking = false
    }

    val waiting get() = waking && !sensed

    fun pause() { lastFrameNanos = 0L }

    fun aim(x: Double, y: Double) {
        targetX = x.coerceIn(-maxDeg, maxDeg)
        targetY = y.coerceIn(-maxDeg, maxDeg)
    }

    private fun snap(x: Double, y: Double) {
        aim(x, y)
        curX = targetX; curY = targetY
        velX = 0.0; velY = 0.0
        lastFrameNanos = 0L
    }

    /** Une mesure de l'accéléromètre ; vrai si la cible a bougé (une image à demander). */
    fun sense(ax: Double, ay: Double, az: Double, nanos: Long): Boolean {
        val dt = if (sensed) ((nanos - lastSenseNanos) / 1e9).coerceIn(0.0, 0.25) else 0.0
        lastSenseNanos = nanos
        val g = if (sensed) 1 - exp(-dt / GRAVITY_TAU) else 1.0
        grav[0] += (ax - grav[0]) * g
        grav[1] += (ay - grav[1]) * g
        grav[2] += (az - grav[2]) * g
        val (gx, gy, gz) = grav
        // Tangage : 0° à plat, 90° debout (beta de deviceorientation) ; roulis : bord droit vers le bas < 0 (-gamma).
        val p = Math.toDegrees(atan2(gy, gz))
        val r = Math.toDegrees(atan2(gx, sqrt(gy * gy + gz * gz)))
        if (!sensed) {
            sensed = true
            pitch = p; roll = r
            speedP = 0.0; speedR = 0.0
            basePitch = p; baseRoll = r
            if (waking) {
                wakeNanos = nanos
                val reach = if (gain > 0) WAKE_REACH * maxDeg / gain else 0.0
                val face = p.coerceIn(FACE_PITCH_MIN, FACE_PITCH_MAX)
                wakeX = gain * wrap(p - face).coerceIn(-reach, reach)
                wakeY = gain * r.coerceIn(-reach, reach)
                snap(wakeX, wakeY)
                return true
            }
        } else if (dt > 0) {
            // Vitesse lissée par axe, avec son signe : le bruit s'annule au lieu de passer pour un mouvement.
            val s = 1 - exp(-dt / SPEED_TAU)
            speedP += (wrap(p - pitch) / dt - speedP) * s
            speedR += ((r - roll) / dt - speedR) * s
            pitch = p; roll = r
            val a = 1 - exp(-dt / returnTau(nanos))
            basePitch = wrap(basePitch + wrap(p - basePitch) * a)
            baseRoll += (r - baseRoll) * a
        }
        // rotator3d.js (mobile) : rotationX = beta, rotationY = -gamma.
        val lean = wakeLean(nanos)
        val dp = wrap(pitch - basePitch)
        val dr = roll - baseRoll
        var x = (lean * wakeX + gain * dp).coerceIn(-maxDeg, maxDeg)
        var y = (lean * wakeY + gain * dr).coerceIn(-maxDeg, maxDeg)
        // Presque de face : exactement de face, au lieu de rester à une zone morte près ; il y reste jusqu'à [REST].
        val rest = targetX == 0.0 && targetY == 0.0 && lean == 0.0 && abs(dp) < REST && abs(dr) < REST
        if (rest || abs(x) < DEADBAND && abs(y) < DEADBAND) { x = 0.0; y = 0.0 }
        if (x == targetX && y == targetY) return false
        val still = x == 0.0 && y == 0.0
        if (!still && abs(x - targetX) <= DEADBAND && abs(y - targetY) <= DEADBAND) return false
        aim(x, y)
        return true
    }

    /** Part de l'angle du réveil encore affichée : 1 jusqu'à [WAKE_HOLD], 0 à [WAKE_FACE] et hors réveil. */
    private fun wakeLean(nanos: Long): Double {
        if (!waking) return 0.0
        val t = (((nanos - wakeNanos) / 1e9 - WAKE_HOLD) / (WAKE_FACE - WAKE_HOLD)).coerceIn(0.0, 1.0)
        return 1 - t * t * (3 - 2 * t)
    }

    /** Constante de temps du retour de face. */
    private fun returnTau(nanos: Long): Double {
        val moving = (hypot(speedP, speedR) / MOVING).coerceIn(0.0, 1.0)
        val usual = TAU_STILL + (TAU_MOVING - TAU_STILL) * moving
        if (!waking) return usual
        val age = (nanos - wakeNanos) / 1e9
        return when {
            age < WAKE_FACE -> WAKE_TAU
            age < WAKE_BLEND -> WAKE_TAU * (usual / WAKE_TAU).pow((age - WAKE_FACE) / (WAKE_BLEND - WAKE_FACE))
            else -> { waking = false; usual }
        }
    }

    /** Avance le ressort jusqu'à l'image [frameNanos] ; vrai quand l'écusson est posé (plus d'image à demander). */
    fun step(frameNanos: Long): Boolean {
        val dt = if (lastFrameNanos == 0L) 1 / 60.0 else ((frameNanos - lastFrameNanos) / 1e9).coerceIn(0.0, 0.25)
        // Pas fixes et courts : le même mouvement à 60, 90 ou 120 Hz.
        val n = ceil(dt / SUBSTEP).toInt()
        val h = if (n == 0) 0.0 else dt / n
        repeat(n) {
            velX += (SPRING * SPRING * (targetX - curX) - 2 * SPRING_DAMPING * SPRING * velX) * h
            velY += (SPRING * SPRING * (targetY - curY) - 2 * SPRING_DAMPING * SPRING * velY) * h
            curX += velX * h
            curY += velY * h
        }
        val settled = abs(targetX - curX) < SETTLE && abs(targetY - curY) < SETTLE &&
            abs(velX) < SETTLE_SPEED && abs(velY) < SETTLE_SPEED
        if (settled) { curX = targetX; curY = targetY; velX = 0.0; velY = 0.0 }
        lastFrameNanos = if (settled) 0L else frameNanos
        return settled
    }
}
