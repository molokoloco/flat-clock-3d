package fr.julienweb.horloge.wallpaper

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import fr.julienweb.horloge.BuildConfig
import fr.julienweb.horloge.ClockPrefs
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.Preset
import fr.julienweb.horloge.Screen
import fr.julienweb.horloge.Spot

/**
 * « L'horloge de mes rêves » : flatClock3d en fond d'écran animé.
 *
 * Rien ne tourne quand le fond n'est pas visible : capteur désinscrit, aucune image demandée.
 * Visible et immobile : une image par seconde (la trotteuse saute, comme en 2013).
 * En mouvement : une image par vsync tant que l'écusson n'a pas rejoint sa cible ([TiltTracker]).
 *
 * Une place par écran ([Screen], 3.1). Posé à part sur l'accueil et sur le verrouillage, le fond a un moteur par
 * écran, et chacun sait lequel il dessine (getWallpaperFlags, Android 14+). Posé d'un coup sur les deux, un seul
 * moteur les sert : il suit alors le verrouillage, et au déverrouillage la montre glisse vers sa place d'accueil.
 */
class FlatClockWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ClockEngine()

    companion object {
        /**
         * Recette (APK de débogage) : adb shell am broadcast -a fr.julienweb.horloge.DEBUG_TILT --ef rx 15 --ef ry -15
         * (pose imposée ; `--ez off true` la rend au capteur). Décor de tournage : `--es plateau julien:80:50:50`
         * (modèle tel qu'à l'installation, taille, x, y ; rayures de 2013), `julien:80:50:50:65:25:20` (place du
         * verrouillage, puis celle de l'accueil), `--es plateau off` : retour aux réglages. Écran imposé :
         * `--es ecran verrouillage|accueil` (rejoint comme au déverrouillage), `allume` (passage du trait), `off`.
         */
        const val ACTION_DEBUG_TILT = "fr.julienweb.horloge.DEBUG_TILT"
        private const val TAG = "FlatClock"
        /** Durée du glissement d'une place à l'autre (fond commun aux deux écrans). */
        private const val GLIDE_MS = 450L

        /**
         * Décor de tournage (build debug, pour filmer la montre) : modèle, place et rayures imposés sans rien écrire
         * dans les réglages ; nul = les réglages. Commun aux moteurs, y compris ceux créés ensuite (un aperçu rouvert) ;
         * perdu avec le processus. Lu et écrit sur le fil principal seulement.
         */
        private var plateau: Plateau? = null

        /** Écran imposé par la recette (build debug) : l'aperçu joue le verrouillage puis le déverrouillage. */
        private var forced: Screen? = null
    }

    /** Le décor de tournage : un modèle, sa place sur le verrouillage et sur l'accueil (la même s'il n'en a qu'une). */
    private data class Plateau(val preset: Preset, val lock: Spot, val home: Spot) {
        fun spot(s: Screen) = if (s == Screen.HOME) home else lock
        override fun toString() = "${preset.id} verrouillage $lock accueil $home"
    }

    inner class ClockEngine : Engine(), Choreographer.FrameCallback,
        SharedPreferences.OnSharedPreferenceChangeListener {

        private val renderer = FlatClockRenderer(this@FlatClockWallpaperService)
        private val tilt = TiltTracker(this@FlatClockWallpaperService) { requestFrame() }
        private val prefs = ClockPrefs.of(this@FlatClockWallpaperService)
        private val handler = Handler(Looper.getMainLooper())
        private val keyguard = getSystemService(KeyguardManager::class.java)

        private var visible = false
        private var hasSurface = false
        private var framePending = false

        /** Réglages changés depuis la dernière image : appliqués à la prochaine, jamais fond caché. */
        private var prefsDirty = true
        private var photoDirty = true

        private var debugReceiver: BroadcastReceiver? = null
        private var screenReceiver: BroadcastReceiver? = null

        /** Écran dessiné et place de la montre ; glide : place de départ d'un glissement en cours. */
        private var screen: Screen? = null
        private var spot = Spot(ClockPrefs.DEFAULT_SIZE, ClockPrefs.DEFAULT_POS_X, ClockPrefs.DEFAULT_POS)
        private var glide: FloatArray? = null
        private var glideStart = 0L

        /** Écran allumé, passage du trait pas encore joué ; heure de départ du passage en cours (0 = aucun). */
        private var sweepDue = false
        private var sweepStart = 0L

        private val tick = object : Runnable {
            override fun run() {
                followScreen()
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
            registerScreen()
            if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) registerDebug()
        }

        override fun onDestroy() {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            screenReceiver?.let { unregisterReceiver(it) }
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
            if (BuildConfig.DEBUG) Log.i(TAG, "visible=$v écran=${screenNow().id} at ${SystemClock.uptimeMillis()}")
            if (v) {
                // Rendu visible : la montre est déjà à la place de cet écran, sans glisser.
                prefsDirty = true
                applyPrefs()
                tilt.start()
                handler.removeCallbacks(tick)
                handler.post(tick)
                startSweep()
            } else {
                stopAll()
            }
        }

        private fun stopAll() {
            tilt.stop()
            handler.removeCallbacks(tick)
            if (framePending) Choreographer.getInstance().removeFrameCallback(this)
            framePending = false
            sweepStart = 0L
            renderer.streakSweep = 1f
        }

        override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
            prefsDirty = true
            if (key == null || Screen.entries.any { it.photoKey == key }) photoDirty = true
            requestFrame()
        }

        /** Android 14+ : le fond de cet écran a été changé ailleurs (ce moteur peut ne plus servir qu'un écran). */
        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            prefsDirty = true
            requestFrame()
        }

        /** Ne relit les images que si l'une a changé : les décoder à chaque cran de curseur ferait saccader. */
        private fun applyPrefs() {
            if (!prefsDirty) return
            prefsDirty = false
            val decor = plateau
            renderer.style = decor?.preset?.style ?: ClockStyle.load(prefs)
            tilt.force = (decor?.preset?.motion ?: prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION)) / 100.0
            if (photoDirty) {
                photoDirty = false
                renderer.forgetPhotos()
            }
            val s = screenNow()
            screen = s
            renderer.setPhoto(photoOf(s))
            spot = spotOf(s)
            glide = null
            renderer.photoMix = 1f
            place(spot.size / 100f, spot.x / 100f, spot.y / 100f, sharp = true)
        }

        /** Image de l'écran [s] : la sienne, celle de l'accueil, ou les rayures (aucune photo) pendant un tournage. */
        private fun photoOf(s: Screen) = if (plateau != null) null else s.photo(this@FlatClockWallpaperService, prefs)

        private fun spotOf(s: Screen) = plateau?.spot(s) ?: Spot.load(prefs, s)

        // ------------------------------------------------------------ écran

        /**
         * Écran que dessine ce moteur. Un fond posé sur un seul écran le dit (Android 14+) ; un fond commun aux deux
         * (ou l'aperçu) suit le verrouillage.
         */
        private fun screenNow(): Screen {
            forced?.let { return it }
            val which = if (Build.VERSION.SDK_INT >= 34) wallpaperFlags else 0
            return when (which) {
                WallpaperManager.FLAG_LOCK -> Screen.LOCK
                WallpaperManager.FLAG_SYSTEM -> Screen.HOME
                else -> if (!isPreview && keyguard.isKeyguardLocked) Screen.LOCK else Screen.HOME
            }
        }

        /**
         * Le verrouillage a changé sous un fond commun aux deux écrans : la montre glisse vers l'autre place, et l'image
         * de l'autre écran arrive en fondu, au même rythme.
         */
        private fun followScreen() {
            if (!visible || screen == null) return
            val s = screenNow()
            if (s == screen) return
            screen = s
            val fade = renderer.setPhoto(photoOf(s), fade = true)
            val to = spotOf(s)
            if (to == spot && !fade) return
            glide = floatArrayOf(renderer.sizeFraction, renderer.horizontalFraction, renderer.verticalFraction)
            glideStart = SystemClock.uptimeMillis()
            spot = to
            Log.i(TAG, "écran ${s.id} : glisse vers $to")
            requestFrame()
        }

        /** Un pas du glissement ; vrai tant qu'il n'est pas fini. Bitmaps gardés, refaits nets à l'arrivée. */
        private fun stepGlide(): Boolean {
            val from = glide ?: return false
            val t = ((SystemClock.uptimeMillis() - glideStart) / GLIDE_MS.toFloat()).coerceIn(0f, 1f)
            val e = t * t * (3 - 2 * t)
            fun mix(a: Float, b: Int) = a + (b / 100f - a) * e
            renderer.photoMix = e
            place(mix(from[0], spot.size), mix(from[1], spot.x), mix(from[2], spot.y), sharp = t >= 1f)
            if (t >= 1f) glide = null
            return glide != null
        }

        private fun place(size: Float, x: Float, y: Float, sharp: Boolean) {
            renderer.sizeFraction = size
            renderer.horizontalFraction = x
            renderer.verticalFraction = y
            renderer.relayout(sharp)
        }

        /**
         * Écran allumé : le trait de brillance passe une fois, dès que ce fond se voit (écran verrouillé ou, s'il ne
         * le montre pas, accueil après le déverrouillage). Rien sans trait.
         */
        private fun startSweep() {
            if (!sweepDue || !visible) return
            sweepDue = false
            if (renderer.style.streak == 0) return
            sweepStart = SystemClock.uptimeMillis()
            if (BuildConfig.DEBUG) Log.i(TAG, "trait at $sweepStart")
            renderer.streakSweep = 0f
            requestFrame()
        }

        /** Un pas du passage du trait ; vrai tant qu'il n'est pas fini. */
        private fun stepSweep(): Boolean {
            if (sweepStart == 0L) return false
            val t = (SystemClock.uptimeMillis() - sweepStart) / FlatClockRenderer.SWEEP_MS.toFloat()
            renderer.streakSweep = t.coerceAtMost(1f)
            if (t >= 1f) sweepStart = 0L
            return sweepStart != 0L
        }

        /** Écran allumé, éteint, déverrouillé : le verrouillage a pu changer. Diffusions du système seulement. */
        private fun registerScreen() {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (BuildConfig.DEBUG) Log.i(TAG, "${i.action} visible=$visible at ${SystemClock.uptimeMillis()}")
                    if (i.action == Intent.ACTION_SCREEN_ON) {
                        sweepDue = true
                        startSweep()
                    }
                    followScreen()
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            registerReceiver(r, filter, if (Build.VERSION.SDK_INT >= 33) Context.RECEIVER_NOT_EXPORTED else 0)
            screenReceiver = r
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
            val gliding = stepGlide()
            val sweeping = stepSweep()
            drawNow()
            if (!settled || gliding || sweeping) requestFrame()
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
                    i.getStringExtra("plateau")?.let { decor(it); return }
                    i.getStringExtra("ecran")?.let { forceScreen(it); return }
                    tilt.pose = if (i.getBooleanExtra("off", false)) null
                        else i.getFloatExtra("rx", 0f).toDouble() to i.getFloatExtra("ry", 0f).toDouble()
                    Log.i(TAG, "debug tilt=${tilt.pose} at ${SystemClock.uptimeMillis()}")
                    requestFrame()
                }
            }
            registerReceiver(r, IntentFilter(ACTION_DEBUG_TILT), Context.RECEIVER_EXPORTED)
            debugReceiver = r
        }

        /** `verrouillage`, `accueil` : écran imposé, rejoint en glissant ; `allume` : l'écran s'allume ; `off`. */
        private fun forceScreen(arg: String) {
            if (arg == "allume") sweepDue = true else forced = Screen.entries.firstOrNull { it.id == arg }
            Log.i(TAG, "debug écran=$arg imposé=${forced?.id} at ${SystemClock.uptimeMillis()}")
            startSweep()
            followScreen()
        }

        /**
         * `julien:80:50:50` (modèle, taille, x, y ; 80, 50, 50 par défaut), suivi au besoin de la place de l'accueil
         * (`:65:25:20`), ou `off`. Modèle inconnu : rien ne change.
         */
        private fun decor(arg: String) {
            val p = arg.split(":")
            if (p[0] == "off") plateau = null else {
                val preset = Preset.entries.firstOrNull { it.id == p[0] }
                if (preset == null) { Log.w(TAG, "plateau inconnu : $arg"); return }
                fun n(k: Int, d: Int) = p.getOrNull(k)?.toIntOrNull() ?: d
                val lock = Spot(n(1, 80), n(2, 50), n(3, 50))
                plateau = Plateau(preset, lock, if (p.size > 4) Spot(n(4, lock.size), n(5, lock.x), n(6, lock.y)) else lock)
            }
            Log.i(TAG, "plateau=$plateau")
            prefsDirty = true
            requestFrame()
        }
    }
}
