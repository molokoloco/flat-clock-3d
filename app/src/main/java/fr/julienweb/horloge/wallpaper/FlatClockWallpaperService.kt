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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
 * moteur les sert : il suit alors le verrouillage, et au déverrouillage la montre est tout de suite à sa place
 * d'accueil, sans traverser l'écran.
 * Montre masquée sur un écran ([Screen.showsWatch]) : son image seule, sans capteur ni image par seconde.
 */
class FlatClockWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ClockEngine()

    companion object {
        /**
         * Recette (APK de débogage) : adb shell am broadcast -a fr.julienweb.horloge.DEBUG_TILT --ef rx 15 --ef ry -15
         * (pose imposée ; `--ez off true` la rend au capteur). Décor de tournage : `--es plateau julien:80:50:50`
         * (modèle tel qu'à l'installation, taille, x, y ; rayures de 2013), `julien:80:50:50:65:25:20` (place du
         * verrouillage, puis celle de l'accueil), `--es plateau off` : retour aux réglages. Écran imposé :
         * `--es ecran verrouillage|accueil` (rejoint comme au déverrouillage), `allume` (sortie de veille : montre
         * penchée, passage du trait), `off`.
         */
        const val ACTION_DEBUG_TILT = "fr.julienweb.horloge.DEBUG_TILT"
        private const val TAG = "FlatClock"
        /** Fondu d'un écran à l'autre (fond commun aux deux) : l'image, et la montre si elle a changé de place. */
        private const val FADE_MS = 300L
        /** Le trait de brillance attend que l'écran ait fini de s'allumer (fondu d'HyperOS, environ 0,5 s). */
        private const val SWEEP_DELAY_MS = 500L
        /**
         * Déverrouillage en cours, annoncé par le système (WallpaperManager.COMMAND_KEYGUARD_GOING_AWAY, constante
         * masquée du SDK) avant que KeyguardManager ne le dise. Sans confirmation au bout de [LEAVING_MS], oublié.
         */
        private const val GOING_AWAY = "android.wallpaper.keyguardgoingaway"
        private const val LEAVING_MS = 1500L
        /** Écran verrouillé affiché : on regarde s'il s'ouvre toutes les [WATCH_MS], pendant [WATCH_FOR_MS] au plus. */
        private const val WATCH_MS = 100L
        private const val WATCH_FOR_MS = 15_000L
        /** Montre penchée du réveil : jouée par le premier fond qui se voit dans ce délai, une seule fois. */
        private const val WAKE_MS = 1500L
        /** Au réveil, première image retenue jusqu'à la mesure du capteur, ce délai au plus : sinon de face, puis un saut. */
        private const val WAKE_WAIT_MS = 200L
        /** Fond caché moins longtemps que ça (HyperOS le cache 5 à 10 ms pendant le réveil) : le mouvement continue. */
        private const val BLINK_MS = 400L

        /**
         * Sortie de veille, commune à tous les moteurs (fil principal) : heure du premier signe, écran allumé ou fond
         * visible, dans l'ordre où ils arrivent ; [wakeTaken] : un moteur a déjà montré la montre penchée.
         */
        private var asleep = false
        private var wakeAt = 0L
        private var wakeTaken = true

        private fun awake() {
            if (!asleep) return
            asleep = false
            wakeAt = SystemClock.uptimeMillis()
            wakeTaken = false
        }

        private fun takeWake(): Boolean {
            if (wakeTaken || SystemClock.uptimeMillis() - wakeAt > WAKE_MS) return false
            wakeTaken = true
            return true
        }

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
        private val power = getSystemService(PowerManager::class.java)

        private var visible = false
        private var hasSurface = false
        private var framePending = false

        /** Réglages changés depuis la dernière image : appliqués à la prochaine, jamais fond caché. */
        private var prefsDirty = true
        private var photoDirty = true

        private var debugReceiver: BroadcastReceiver? = null
        private var screenReceiver: BroadcastReceiver? = null

        /** Écran dessiné et place de la montre ; fadeStart : début du fondu en cours (0 = aucun). */
        private var screen: Screen? = null
        private var spot = Spot(ClockPrefs.DEFAULT_SIZE, ClockPrefs.DEFAULT_POS_X, ClockPrefs.DEFAULT_POS)
        private var fadeStart = 0L
        private var fadeWatch = false
        /** Montre dessinée sur l'écran en cours ; dans un fondu, elle apparaît si vrai, s'efface sinon ([fadeWatch]). */
        private var shown = true

        /** Sortie de veille dont ce moteur a joué le passage du trait ; départ du passage en cours (0 = aucun). */
        private var sweptWake = wakeAt
        private var sweepStart = 0L

        /** Fond caché depuis cette heure, capteur en marche (0 = capteur éteint : aucun mouvement à reprendre). */
        private var hiddenAt = 0L
        /** Première image du réveil retenue jusqu'à cette heure, sauf mesure du capteur entre-temps. */
        private var holdUntil = 0L
        /** Heure de l'annonce du déverrouillage (0 = aucune). */
        private var leavingAt = 0L
        private var watchUntil = 0L

        private val watch = object : Runnable {
            override fun run() {
                followScreen()
                if (visible && screen == Screen.LOCK && SystemClock.uptimeMillis() < watchUntil) handler.postDelayed(this, WATCH_MS)
            }
        }

        private val tick = object : Runnable {
            override fun run() {
                followScreen()
                if (shown) requestFrame()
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
            // Processus relancé pendant la veille : son extinction n'a pas été annoncée à ce moteur.
            if (!power.isInteractive) asleep = true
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
                // Rendu visible : la montre est déjà à la place de cet écran.
                prefsDirty = true
                applyPrefs()
                val now = SystemClock.uptimeMillis()
                // Fond montré un instant pendant la veille (affichage permanent) : le réveil reste à venir.
                if (power.isInteractive) awake()
                // Montre masquée ici : pas de capteur, et le réveil reste à jouer par l'autre écran.
                if (!shown) Unit
                else if (takeWake()) startTilted()
                else if (now - hiddenAt < BLINK_MS) tilt.resume()
                else tilt.start()
                watchUntil = now + WATCH_FOR_MS
                handler.removeCallbacks(watch)
                if (common()) handler.post(watch)
                handler.removeCallbacks(tick)
                handler.post(tick)
                startSweep()
                // Même sans montre : le système remontre la dernière image, peut-être celle d'avant, montre comprise.
                requestFrame()
            } else {
                hiddenAt = if (tilt.running) SystemClock.uptimeMillis() else 0L
                val fading = fadeStart != 0L
                stopAll()
                // Le système peut remontrer la dernière image : pas une montre à moitié apparue.
                if (fading) drawNow()
            }
        }

        /** Sortie de veille : la montre part penchée comme le téléphone. */
        private fun startTilted() {
            tilt.stop()
            tilt.start(wake = true)
            holdUntil = SystemClock.uptimeMillis() + WAKE_WAIT_MS
            requestFrame()
        }

        private fun stopAll() {
            tilt.stop()
            handler.removeCallbacks(tick)
            handler.removeCallbacks(watch)
            endFade()
            if (framePending) Choreographer.getInstance().removeFrameCallback(this)
            framePending = false
            // Caché avant le départ du trait : il reste à jouer.
            if (sweepStart > SystemClock.uptimeMillis()) sweptWake = 0L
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
            shown = shownOn(s)
            endFade()
            place(spot.size / 100f, spot.x / 100f, spot.y / 100f, sharp = true)
        }

        /** Image de l'écran [s] : la sienne, celle de l'accueil, ou les rayures (aucune photo) pendant un tournage. */
        private fun photoOf(s: Screen) = if (plateau != null) null else s.photo(this@FlatClockWallpaperService, prefs)

        private fun spotOf(s: Screen) = plateau?.spot(s) ?: Spot.load(prefs, s)

        private fun shownOn(s: Screen) = plateau != null || s.showsWatch(prefs)

        // ------------------------------------------------------------ écran

        /**
         * Écran que dessine ce moteur. Un fond posé sur un seul écran le dit (Android 14+) ; un fond commun aux deux
         * (ou l'aperçu) suit le verrouillage.
         */
        private fun screenNow(): Screen {
            forced?.let { return it }
            // Aperçu du système : l'écran qui a la montre, s'il n'y en a qu'un.
            if (isPreview && !shownOn(Screen.HOME) && shownOn(Screen.LOCK)) return Screen.LOCK
            val which = if (Build.VERSION.SDK_INT >= 34) wallpaperFlags else 0
            return when (which) {
                WallpaperManager.FLAG_LOCK -> Screen.LOCK
                WallpaperManager.FLAG_SYSTEM -> Screen.HOME
                else -> if (!isPreview && !leaving() && keyguard.isKeyguardLocked) Screen.LOCK else Screen.HOME
            }
        }

        /** Un seul moteur pour les deux écrans : le verrouillage décide de ce qu'il dessine. */
        private fun common() = !isPreview && (Build.VERSION.SDK_INT < 34 ||
            wallpaperFlags != WallpaperManager.FLAG_LOCK && wallpaperFlags != WallpaperManager.FLAG_SYSTEM)

        private fun leaving() = leavingAt != 0L && SystemClock.uptimeMillis() - leavingAt < LEAVING_MS

        /** Le système prévient les fonds d'écran que le verrouillage s'en va : la montre rejoint sa place dès cet instant. */
        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: Bundle?, resultRequested: Boolean): Bundle? {
            if (action == GOING_AWAY) {
                if (BuildConfig.DEBUG) Log.i(TAG, "$action at ${SystemClock.uptimeMillis()}")
                leavingAt = SystemClock.uptimeMillis()
                followScreen()
                // Déverrouillage abandonné : retour à la place du verrouillage.
                handler.postDelayed(watch, LEAVING_MS + WATCH_MS)
            }
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        /**
         * Le verrouillage a changé sous un fond commun aux deux écrans : la montre passe d'un coup à la place de l'autre
         * écran, sans trajet, et y apparaît en fondu avec l'image de cet écran. Masquée sur l'écran d'arrivée, elle s'efface
         * là où elle est.
         */
        private fun followScreen() {
            if (!visible || screen == null) return
            val s = screenNow()
            if (s == screen) return
            screen = s
            val fade = renderer.setPhoto(photoOf(s), fade = true)
            val to = spotOf(s)
            val was = shown
            shown = shownOn(s)
            if (BuildConfig.DEBUG) Log.i(TAG, "écran ${s.id} : montre ${if (shown) "en $to" else "masquée"}${if (leaving()) ", déverrouillage annoncé" else ""}")
            if (shown == was && (!shown || to == spot) && !fade) return
            fadeWatch = shown != was || shown && to != spot
            if (shown) {
                spot = to
                place(to.size / 100f, to.x / 100f, to.y / 100f, sharp = true)
            }
            // Réveil passé sur un écran sans montre : elle apparaît ici penchée, et le trait se joue plus bas.
            if (shown && !was && takeWake()) startTilted()
            // Après les bitmaps refaits, dont le calcul mangerait le début du fondu.
            fadeStart = SystemClock.uptimeMillis()
            stepFade()
            startSweep()
            requestFrame()
        }

        /** Un pas du fondu ; vrai tant qu'il n'est pas fini. */
        private fun stepFade(): Boolean {
            if (fadeStart == 0L) return false
            val t = ((SystemClock.uptimeMillis() - fadeStart) / FADE_MS.toFloat()).coerceIn(0f, 1f)
            val e = t * t * (3 - 2 * t)
            renderer.photoMix = e
            val a = if (fadeWatch) e else 1f
            renderer.watchAlpha = if (shown) a else if (fadeWatch) 1f - e else 0f
            if (t >= 1f) fadeStart = 0L
            return fadeStart != 0L
        }

        private fun endFade() {
            fadeStart = 0L
            renderer.photoMix = 1f
            renderer.watchAlpha = if (shown) 1f else 0f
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
            if (!visible || !shown || sweptWake == wakeAt) return
            sweptWake = wakeAt
            if (renderer.style.streak == 0) return
            // Au réveil, après l'allumage de l'écran ; à l'accueil déverrouillé plus tard, tout de suite.
            sweepStart = maxOf(SystemClock.uptimeMillis(), wakeAt + SWEEP_DELAY_MS)
            if (BuildConfig.DEBUG) Log.i(TAG, "trait at $sweepStart")
            renderer.streakSweep = 0f
            requestFrame()
        }

        /** Un pas du passage du trait ; vrai tant qu'il n'est pas fini. */
        private fun stepSweep(): Boolean {
            if (sweepStart == 0L) return false
            val t = (SystemClock.uptimeMillis() - sweepStart) / FlatClockRenderer.SWEEP_MS.toFloat()
            renderer.streakSweep = t.coerceIn(0f, 1f)
            if (t >= 1f) sweepStart = 0L
            return sweepStart != 0L
        }

        /** Écran allumé, éteint, déverrouillé : le verrouillage a pu changer. Diffusions du système seulement. */
        private fun registerScreen() {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (BuildConfig.DEBUG) Log.i(TAG, "${i.action} visible=$visible at ${SystemClock.uptimeMillis()}")
                    if (i.action == Intent.ACTION_SCREEN_OFF) {
                        // Diffusion arrivée en retard, écran déjà rallumé : pas de second réveil.
                        asleep = !power.isInteractive
                        leavingAt = 0L
                    }
                    if (i.action == Intent.ACTION_SCREEN_ON) {
                        awake()
                        // L'écran d'abord : la montre de l'autre ne doit pas prendre le réveil.
                        followScreen()
                        // Fond resté visible toute la veille (affichage permanent) : c'est ici qu'il se réveille.
                        if (visible && shown && takeWake()) startTilted()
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
            val now = SystemClock.uptimeMillis()
            if (tilt.waiting && now < holdUntil) {
                // Le fondu attend aussi, sinon son début passerait sans être vu.
                if (fadeStart != 0L) fadeStart = now
                requestFrame()
                return
            }
            val settled = tilt.step(frameTimeNanos)
            val fading = stepFade()
            val sweeping = stepSweep()
            drawNow()
            if (shown && !settled || fading || sweeping) requestFrame()
        }

        private fun drawNow() {
            if (!hasSurface) return
            applyPrefs()
            // Le capteur suit la montre : allumé quand elle apparaît, éteint une fois effacée.
            val moving = visible && (shown || fadeStart != 0L && fadeWatch)
            if (moving != tilt.running) if (moving) tilt.start() else tilt.stop()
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

        /** `verrouillage`, `accueil` : écran imposé, rejoint en fondu ; `allume` : l'écran s'allume ; `off`. */
        private fun forceScreen(arg: String) {
            if (arg == "allume") {
                asleep = true
                awake()
                wakeTaken = true
                if (visible) {
                    tilt.start(wake = true)
                    holdUntil = wakeAt + WAKE_WAIT_MS
                }
            } else forced = Screen.entries.firstOrNull { it.id == arg }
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
