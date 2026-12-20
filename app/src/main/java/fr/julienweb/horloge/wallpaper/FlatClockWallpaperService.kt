package fr.julienweb.horloge.wallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import fr.julienweb.horloge.ClockPrefs
import fr.julienweb.horloge.ClockStyle

/**
 * « L'horloge de mes rêves » : flatClock3d en fond d'écran animé.
 *
 * Rien ne tourne quand le fond n'est pas visible : capteur désinscrit, aucune image demandée.
 * Visible et immobile : une image par seconde (la trotteuse saute, comme en 2013).
 * En mouvement : une image par vsync tant que l'écusson n'a pas rejoint sa cible ([TiltTracker]).
 */
class FlatClockWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ClockEngine()

    companion object {
        /** Recette (APK de débogage) : adb shell am broadcast -a fr.julienweb.horloge.DEBUG_TILT --ef rx 15 --ef ry -15 */
        const val ACTION_DEBUG_TILT = "fr.julienweb.horloge.DEBUG_TILT"
        private const val TAG = "FlatClock"
    }

    inner class ClockEngine : Engine(), Choreographer.FrameCallback,
        SharedPreferences.OnSharedPreferenceChangeListener {

        private val renderer = FlatClockRenderer(this@FlatClockWallpaperService)
        private val tilt = TiltTracker(this@FlatClockWallpaperService) { requestFrame() }
        private val prefs = ClockPrefs.of(this@FlatClockWallpaperService)
        private val handler = Handler(Looper.getMainLooper())

        private var visible = false
        private var hasSurface = false
        private var framePending = false

        /** Réglages changés depuis la dernière image : appliqués à la prochaine, jamais fond caché. */
        private var prefsDirty = true
        private var photoDirty = true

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
            applyPrefs()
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
                applyPrefs()
                tilt.start()
                handler.removeCallbacks(tick)
                handler.post(tick)
            } else {
                stopAll()
            }
        }

        private fun stopAll() {
            tilt.stop()
            handler.removeCallbacks(tick)
            if (framePending) Choreographer.getInstance().removeFrameCallback(this)
            framePending = false
        }

        override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
            prefsDirty = true
            if (key == null || key == ClockPrefs.KEY_PHOTO) photoDirty = true
            requestFrame()
        }

        /** Ne relit la photo que si elle a changé : la décoder à chaque cran de curseur ferait saccader. */
        private fun applyPrefs() {
            if (!prefsDirty) return
            prefsDirty = false
            renderer.sizeFraction = prefs.getInt(ClockPrefs.KEY_SIZE, ClockPrefs.DEFAULT_SIZE) / 100f
            renderer.verticalFraction = prefs.getInt(ClockPrefs.KEY_POS, ClockPrefs.DEFAULT_POS) / 100f
            renderer.horizontalFraction = prefs.getInt(ClockPrefs.KEY_POS_X, ClockPrefs.DEFAULT_POS_X) / 100f
            renderer.style = ClockStyle.load(prefs)
            tilt.force = prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION) / 100.0
            if (photoDirty) {
                photoDirty = false
                renderer.setPhoto(getFileStreamPath(ClockPrefs.PHOTO_FILE))
            }
            renderer.relayout()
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
            val settled = tilt.step(frameTimeNanos)
            drawNow()
            if (!settled) requestFrame()
        }

        private fun drawNow() {
            if (!hasSurface) return
            applyPrefs()
            val holder = surfaceHolder
            val canvas = try { holder.lockHardwareCanvas() } catch (e: Exception) { null } ?: return
            try {
                renderer.draw(canvas, tilt.curX, tilt.curY, System.currentTimeMillis())
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        // ------------------------------------------------------------ recette

        private fun registerDebug() {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    tilt.pose = if (i.getBooleanExtra("off", false)) null
                        else i.getFloatExtra("rx", 0f).toDouble() to i.getFloatExtra("ry", 0f).toDouble()
                    Log.i(TAG, "debug tilt=${tilt.pose} at ${SystemClock.uptimeMillis()}")
                    requestFrame()
                }
            }
            registerReceiver(r, IntentFilter(ACTION_DEBUG_TILT), Context.RECEIVER_EXPORTED)
            debugReceiver = r
        }
    }
}
