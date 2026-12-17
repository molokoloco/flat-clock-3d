package fr.julienweb.horloge.wallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * « L'horloge de mes rêves » : flatClock3d en fond d'écran animé.
 *
 * Rien ne tourne quand le fond n'est pas visible : capteur désinscrit, aucune image demandée.
 * Visible et immobile : une image par seconde (la trotteuse saute, comme en 2013).
 * En mouvement : une image par vsync tant que l'écusson n'a pas rejoint sa cible.
 */
class FlatClockWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ClockEngine()

    companion object {
        const val PREFS = "flatclock"
        const val KEY_SIZE = "size"          // % du plus petit côté de l'écran
        const val KEY_POS = "pos"            // % de la hauteur, centre de l'horloge
        const val KEY_PHOTO = "photo"        // horodatage de la dernière photo choisie
        const val PHOTO_FILE = "fond.jpg"
        const val DEFAULT_SIZE = 80
        const val DEFAULT_POS = 50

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

        /** Recette (APK de débogage) : adb shell am broadcast -a fr.julienweb.horloge.DEBUG_TILT --ef rx 15 --ef ry -15 */
        const val ACTION_DEBUG_TILT = "fr.julienweb.horloge.DEBUG_TILT"
        private const val TAG = "FlatClock"
    }

    inner class ClockEngine : Engine(), SensorEventListener, Choreographer.FrameCallback,
        SharedPreferences.OnSharedPreferenceChangeListener {

        private val renderer = FlatClockRenderer(this@FlatClockWallpaperService)
        private val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val handler = Handler(Looper.getMainLooper())
        private val sensors = getSystemService(SensorManager::class.java)
        private val accel: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        private var visible = false
        private var hasSurface = false
        private var framePending = false
        private var lastFrameNanos = 0L

        // Rotation affichée et cible (degrés CSS : rotateX, rotateY).
        private var curX = 0.0
        private var curY = 0.0
        private var targetX = 0.0
        private var targetY = 0.0

        // Capteur : gravité filtrée, position de repos.
        private val grav = FloatArray(3)
        private var gravInit = false
        private var basePitch = 0.0
        private var baseRoll = 0.0
        private var baseInit = false
        private var lastSensorNanos = 0L

        private var debugTilt: Pair<Double, Double>? = null
        private var debugReceiver: BroadcastReceiver? = null

        private val tick = object : Runnable {
            override fun run() {
                requestFrame()
                // Prochaine seconde pile (+5 ms de marge).
                handler.postDelayed(this, 1005 - System.currentTimeMillis() % 1000)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(false)
            setOffsetNotificationsEnabled(false)
            applyPrefs()
            prefs.registerOnSharedPreferenceChangeListener(this)
            if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) registerDebug()
        }

        override fun onDestroy() {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            debugReceiver?.let { unregisterReceiver(it) }
            stopAll()
            super.onDestroy()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            hasSurface = true
            renderer.setSize(width, height, resources.displayMetrics.density)
            requestFrame()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            hasSurface = false
            stopAll()
            super.onSurfaceDestroyed(holder)
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            drawNow()
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            if (v) {
                baseInit = false
                gravInit = false
                accel?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
                handler.removeCallbacks(tick)
                handler.post(tick)
            } else {
                stopAll()
            }
        }

        private fun stopAll() {
            sensors.unregisterListener(this)
            handler.removeCallbacks(tick)
            if (framePending) Choreographer.getInstance().removeFrameCallback(this)
            framePending = false
            lastFrameNanos = 0L
        }

        override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
            applyPrefs()
            requestFrame()
        }

        private fun applyPrefs() {
            renderer.sizeFraction = prefs.getInt(KEY_SIZE, DEFAULT_SIZE) / 100f
            renderer.verticalFraction = prefs.getInt(KEY_POS, DEFAULT_POS) / 100f
            renderer.setPhoto(getFileStreamPath(PHOTO_FILE))
            renderer.relayout()
        }

        // ------------------------------------------------------------ capteur

        override fun onSensorChanged(e: SensorEvent) {
            if (debugTilt != null) return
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
            val x = (GAIN * wrap(pitch - basePitch)).coerceIn(-MAX_DEG, MAX_DEG)
            val y = (GAIN * (roll - baseRoll)).coerceIn(-MAX_DEG, MAX_DEG)
            if (abs(x - targetX) > DEADBAND || abs(y - targetY) > DEADBAND) {
                targetX = x; targetY = y
                requestFrame()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        private fun wrap(d: Double): Double {
            var x = d
            while (x > 180) x -= 360
            while (x < -180) x += 360
            return x
        }

        // ------------------------------------------------------------ images

        private fun requestFrame() {
            if (!visible || !hasSurface || framePending) return
            framePending = true
            Choreographer.getInstance().postFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            framePending = false
            if (!visible || !hasSurface) return
            val dt = if (lastFrameNanos == 0L) 1 / 60.0 else ((frameTimeNanos - lastFrameNanos) / 1e9).coerceIn(0.0, 0.25)
            lastFrameNanos = frameTimeNanos
            // Amorti de 2013, rendu indépendant de la fréquence d'affichage (60, 90 ou 120 Hz).
            val a = 1 - (1 - DAMPING).pow(dt * 60)
            curX += (targetX - curX) * a
            curY += (targetY - curY) * a
            val settled = abs(targetX - curX) < SETTLE && abs(targetY - curY) < SETTLE
            if (settled) { curX = targetX; curY = targetY }
            drawNow()
            if (settled) lastFrameNanos = 0L else requestFrame()
        }

        private fun drawNow() {
            if (!hasSurface) return
            val holder = surfaceHolder
            val canvas = try { holder.lockHardwareCanvas() } catch (e: Exception) { null } ?: return
            try {
                renderer.draw(canvas, curX, curY, System.currentTimeMillis())
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        // ------------------------------------------------------------ recette

        private fun registerDebug() {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.getBooleanExtra("off", false)) {
                        debugTilt = null; baseInit = false
                    } else {
                        val rx = i.getFloatExtra("rx", 0f).toDouble()
                        val ry = i.getFloatExtra("ry", 0f).toDouble()
                        debugTilt = rx to ry
                        targetX = rx; targetY = ry
                    }
                    Log.i(TAG, "debug tilt=$debugTilt at ${SystemClock.uptimeMillis()}")
                    requestFrame()
                }
            }
            registerReceiver(r, IntentFilter(ACTION_DEBUG_TILT), Context.RECEIVER_EXPORTED)
            debugReceiver = r
        }
    }
}
