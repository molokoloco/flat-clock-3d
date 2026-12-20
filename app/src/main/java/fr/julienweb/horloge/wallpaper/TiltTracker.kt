package fr.julienweb.horloge.wallpaper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Inclinaison de l'écusson selon l'accéléromètre, la même dans le fond animé et dans l'aperçu des réglages.
 * [onTarget] est appelé quand la cible bouge : à l'appelant de demander une image, puis d'appeler [step] à chacune.
 * Rien n'est écouté entre [stop] et [start], ni quand [force] vaut 0.
 */
class TiltTracker(context: Context, private val onTarget: () -> Unit) : SensorEventListener {

    private companion object {
        /** Inclinaison max de l'écusson (la démo de 2013 démarre à 20°, 20°). */
        const val MAX_DEG = 20.0
        /** Part de l'inclinaison du téléphone reprise par l'écusson : « il flotte un peu ». */
        const val GAIN = 0.6
        /** La position de repos suit lentement la façon de tenir le téléphone (constante de temps, s). */
        const val BASELINE_TAU = 4.0
        /** Amorti de jquery.rotator3d.js : angle += (cible - angle) * 0.1, par image à 60 Hz. */
        const val DAMPING = 0.1
        /**
         * Zone morte de la cible (degrés) : le bruit de l'accéléromètre et la dérive de la position de repos
         * relançaient l'animation sans fin (27 images/s téléphone posé, 14 % d'un cœur, mesuré le 17/12/2026).
         */
        const val DEADBAND = 0.4
        /** Écart (degrés) sous lequel l'écusson rejoint sa cible et l'animation s'arrête. */
        const val SETTLE = 0.02
    }

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accel: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** Réglage « Force du mouvement 3D » : 1 = la 2.1, 0 = écusson immobile et capteur éteint. */
    var force = 1.0
        set(value) {
            if (value == field) return
            field = value
            if (running) listen()
            if (value == 0.0 && pose == null) aim(0.0, 0.0)
        }

    /** Pose imposée (recette, ou démonstration pendant qu'on règle la force) ; nul = le capteur décide. */
    var pose: Pair<Double, Double>? = null
        set(value) {
            field = value
            if (value != null) aim(value.first, value.second)
            else { baseInit = false; if (force == 0.0 || !running) aim(0.0, 0.0) }
        }

    // Rotation affichée et cible (degrés CSS : rotateX, rotateY).
    var curX = 0.0; private set
    var curY = 0.0; private set
    private var targetX = 0.0
    private var targetY = 0.0

    private var running = false
    private var listening = false
    private var lastFrameNanos = 0L

    // Capteur : gravité filtrée, position de repos.
    private val grav = FloatArray(3)
    private var gravInit = false
    private var basePitch = 0.0
    private var baseRoll = 0.0
    private var baseInit = false
    private var lastSensorNanos = 0L

    fun start() {
        running = true
        baseInit = false
        gravInit = false
        listen()
    }

    fun stop() {
        running = false
        lastFrameNanos = 0L
        listen()
    }

    private fun listen() {
        val want = running && force > 0
        if (want == listening) return
        listening = want
        if (want) accel?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        else sensors.unregisterListener(this)
    }

    private fun aim(x: Double, y: Double) {
        targetX = x.coerceIn(-MAX_DEG, MAX_DEG)
        targetY = y.coerceIn(-MAX_DEG, MAX_DEG)
        onTarget()
    }

    /** Ce que donnerait le téléphone incliné de [deg] degrés dans les deux sens, à la force choisie. */
    fun demoPose(deg: Double) = (GAIN * force * deg) to (-GAIN * force * deg)

    /** Avance l'amorti jusqu'à l'image [frameNanos] ; vrai quand l'écusson est posé (plus d'image à demander). */
    fun step(frameNanos: Long): Boolean {
        val dt = if (lastFrameNanos == 0L) 1 / 60.0 else ((frameNanos - lastFrameNanos) / 1e9).coerceIn(0.0, 0.25)
        // Amorti de 2013, rendu indépendant de la fréquence d'affichage (60, 90 ou 120 Hz).
        val a = 1 - (1 - DAMPING).pow(dt * 60)
        curX += (targetX - curX) * a
        curY += (targetY - curY) * a
        val settled = abs(targetX - curX) < SETTLE && abs(targetY - curY) < SETTLE
        if (settled) { curX = targetX; curY = targetY }
        lastFrameNanos = if (settled) 0L else frameNanos
        return settled
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (pose != null) return
        val dt = if (lastSensorNanos == 0L) 0.0 else (e.timestamp - lastSensorNanos) / 1e9
        lastSensorNanos = e.timestamp
        if (!gravInit) {
            e.values.copyInto(grav, 0, 0, 3); gravInit = true
        } else {
            for (i in 0..2) grav[i] += (e.values[i] - grav[i]) * 0.3f
        }
        val (gx, gy, gz) = Triple(grav[0].toDouble(), grav[1].toDouble(), grav[2].toDouble())
        // Tangage : 0° à plat, 90° debout (beta de deviceorientation) ; roulis : bord droit vers le bas < 0 (-gamma).
        val pitch = Math.toDegrees(atan2(gy, gz))
        val roll = Math.toDegrees(atan2(gx, sqrt(gy * gy + gz * gz)))
        if (!baseInit) {
            basePitch = pitch; baseRoll = roll; baseInit = true
        } else {
            val a = 1 - exp(-dt / BASELINE_TAU)
            basePitch += wrap(pitch - basePitch) * a
            baseRoll += (roll - baseRoll) * a
        }
        // rotator3d.js (mobile) : rotationX = beta, rotationY = -gamma.
        val x = (GAIN * force * wrap(pitch - basePitch)).coerceIn(-MAX_DEG, MAX_DEG)
        val y = (GAIN * force * (roll - baseRoll)).coerceIn(-MAX_DEG, MAX_DEG)
        if (abs(x - targetX) > DEADBAND || abs(y - targetY) > DEADBAND) aim(x, y)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun wrap(d: Double): Double {
        var x = d
        while (x > 180) x -= 360
        while (x < -180) x += 360
        return x
    }
}
