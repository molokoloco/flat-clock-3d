package fr.julienweb.horloge.wallpaper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import fr.julienweb.horloge.BuildConfig
import java.util.Locale

/**
 * Inclinaison de l'écusson selon l'accéléromètre, la même dans le fond animé et dans l'aperçu des réglages ; le calcul
 * est dans [TiltModel]. [onTarget] est appelé quand la cible bouge : à l'appelant de demander une image, puis d'appeler
 * [step] à chacune. Rien n'est écouté entre [stop] et [start], ni quand [force] vaut 0.
 */
class TiltTracker(context: Context, private val onTarget: () -> Unit) : SensorEventListener {

    private companion object {
        /** Une mesure toutes les 30 ms : à 60 ms (SENSOR_DELAY_UI), la montre prenait du retard sur la main. */
        const val PERIOD_US = 30_000
        /**
         * Journal des angles, build debug seulement (calage des vidéos) : une ligne
         * par mesure du capteur, pas par image (le moteur ne dessine qu'en mouvement). Champs : instant de la mesure
         * (ms, horloge elapsedRealtime), tangage et roulis du téléphone (degrés, gravité filtrée, sans base ni gain),
         * rotation affichée curX, curY. Lu avec `adb logcat -v epoch -s FlatClockTilt`.
         */
        const val LOG_TAG = "FlatClockTilt"
    }

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accel: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val model = TiltModel()

    /** Réglage « Force du mouvement 3D » : 1 = la 2.1, 0 = écusson immobile et capteur éteint. */
    var force: Double
        get() = model.force
        set(value) {
            if (value == model.force) return
            model.force = value
            if (running) listen()
            if (value == 0.0 && pose == null) aim(0.0, 0.0)
        }

    /** Pose imposée (recette, ou démonstration pendant qu'on règle la force) ; nul = le capteur décide. */
    var pose: Pair<Double, Double>? = null
        set(value) {
            field = value
            if (value != null) aim(value.first, value.second)
            else { model.rebase(); if (force == 0.0 || !running) aim(0.0, 0.0) }
        }

    val curX get() = model.curX
    val curY get() = model.curY

    var running = false
        private set
    private var listening = false

    /** [wake] : sortie de veille, la montre apparaît penchée comme le téléphone puis se redresse ; sinon, de face. */
    fun start(wake: Boolean = false) {
        running = true
        model.begin(wake)
        pose?.let { model.aim(it.first, it.second) }
        listen()
    }

    /** Caché un instant : le mouvement reprend où il en était. */
    fun resume() {
        running = true
        listen()
    }

    /** Sortie de veille sans mesure du capteur encore : l'angle à montrer n'est pas connu. */
    val waiting get() = listening && accel != null && pose == null && model.waiting

    fun stop() {
        running = false
        model.pause()
        listen()
    }

    private fun listen() {
        val want = running && force > 0
        if (want == listening) return
        listening = want
        if (want) accel?.let { sensors.registerListener(this, it, PERIOD_US) }
        else sensors.unregisterListener(this)
    }

    private fun aim(x: Double, y: Double) {
        model.aim(x, y)
        onTarget()
    }

    /** Ce que donnerait le téléphone incliné de [deg] degrés dans les deux sens, à la force choisie. */
    fun demoPose(deg: Double) = (model.gain * deg) to (-model.gain * deg)

    /** Avance l'inertie jusqu'à l'image [frameNanos] ; vrai quand l'écusson est posé (plus d'image à demander). */
    fun step(frameNanos: Long) = model.step(frameNanos)

    override fun onSensorChanged(e: SensorEvent) {
        if (pose != null) return
        val moved = model.sense(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(), e.timestamp)
        if (BuildConfig.DEBUG) Log.d(
            LOG_TAG,
            String.format(Locale.ROOT, "%d,%.2f,%.2f,%.3f,%.3f", e.timestamp / 1_000_000, model.pitch, model.roll, curX, curY),
        )
        if (moved) onTarget()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
