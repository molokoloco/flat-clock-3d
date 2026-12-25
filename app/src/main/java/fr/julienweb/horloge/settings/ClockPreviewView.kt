package fr.julienweb.horloge.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import fr.julienweb.horloge.ClockPrefs
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.TiltTracker
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Le fond animé en direct, en haut des réglages : même moteur, même capteur, même trotteuse.
 *
 * De près, la montre remplit la hauteur de la vue. Pendant qu'on règle sa taille ou sa place ([showScreen]), la vue
 * recule et montre tout l'écran du téléphone, seule façon de juger ces deux réglages. Un doigt posé sur l'aperçu fait
 * de même, et la montre le suit : [onMoved] donne sa nouvelle place quand il se lève.
 */
class ClockPreviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        /** Bornes du centre de la montre, % de l'écran : au moins un morceau reste visible. */
        val RANGE = 10..90
        private const val MARGIN_DP = 16f
        private const val CORNER_DP = 20f
        private const val SCREEN_CORNER_DP = 12f
        private const val ZOOM_MS = 260L
        /** Temps laissé pour voir le résultat avant de revenir sur la montre. */
        private const val HOLD_MS = 500L
        private const val GLIMPSE_MS = 900L
        /** Inclinaison montrée pendant qu'on règle la force du mouvement (degrés du téléphone). */
        private const val DEMO_DEG = 16.0
    }

    private val screen = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
    private val density = resources.displayMetrics.density
    private val renderer = FlatClockRenderer(context)
    private val tilt = TiltTracker(context) { postInvalidateOnAnimation() }

    private var photo: Bitmap? = null
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val photoMatrix = Matrix()
    private val clip = Path()

    private var running = false
    private var layoutDirty = true
    private var sliding = false
    /** 0 : de près ; 1 : tout l'écran. */
    private var far = 0f
    private var zoom: ValueAnimator? = null

    var style: ClockStyle = ClockStyle.ORIGINAL_2013
        set(value) { field = value; invalidate() }

    /** % du plus petit côté de l'écran. */
    var size = ClockPrefs.DEFAULT_SIZE
        set(value) { if (value != field) { field = value; layoutDirty = true; invalidate() } }

    /** Centre de la montre, % de la largeur et de la hauteur de l'écran. */
    var posX = ClockPrefs.DEFAULT_POS_X
        set(value) { if (value != field) { field = value; layoutDirty = true; invalidate() } }
    var posY = ClockPrefs.DEFAULT_POS
        set(value) { if (value != field) { field = value; layoutDirty = true; invalidate() } }

    /** Faux pour la montre d'un widget : sa place se règle sur l'accueil, pas ici. */
    var movable = true

    /** La montre a été déplacée du doigt. */
    var onMoved: (x: Int, y: Int) -> Unit = { _, _ -> }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var fromX = 0
    private var fromY = 0
    private var dragging = false

    /** Force du mouvement 3D, %. */
    var motion = ClockPrefs.DEFAULT_MOTION
        set(value) {
            field = value
            tilt.force = value / 100.0
            if (tilt.pose != null) tilt.pose = tilt.demoPose(DEMO_DEG)
        }

    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 1005 - System.currentTimeMillis() % 1000)
        }
    }

    /** Largeur et hauteur du fond attendu par [setPhoto] : l'écran entier. */
    val screenWidth get() = screen.width()
    val screenHeight get() = screen.height()

    fun setPhoto(bmp: Bitmap) {
        val old = photo
        photo = bmp
        if (old !== bmp) old?.recycle()
        invalidate()
    }

    fun start() {
        if (running) return
        running = true
        tilt.start()
        post(tick)
    }

    fun stop() {
        running = false
        tilt.stop()
        removeCallbacks(tick)
    }

    /** Recule sur tout l'écran (curseur de taille ou de hauteur tenu), puis revient sur la montre. */
    fun showScreen(show: Boolean) {
        removeCallbacks(back)
        sliding = show
        if (!show) layoutDirty = true
        zoom?.cancel()
        zoom = ValueAnimator.ofFloat(far, if (show) 1f else 0f).apply {
            duration = ZOOM_MS
            startDelay = if (show) 0 else HOLD_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { far = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** Montre un instant tout l'écran : un emplacement vient d'être choisi. */
    fun glimpse() {
        showScreen(true)
        removeCallbacks(back)
        postDelayed(back, GLIMPSE_MS)
    }
    private val back = Runnable { showScreen(false) }

    /** Incline la montre comme le ferait le téléphone, tant que le curseur de force est tenu. */
    fun showMotion(show: Boolean) {
        tilt.pose = if (show) tilt.demoPose(DEMO_DEG) else null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                fromX = posX; fromY = posY
                dragging = false
                if (movable) showScreen(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!movable || !dragging && hypot(e.x - downX, e.y - downY) < slop) return true
                dragging = true
                // Un pixel du doigt vaut un pixel de l'écran réduit.
                val whole = height / screen.height().toFloat()
                posX = (fromX + 100 * (e.x - downX) / (screen.width() * whole)).roundToInt().coerceIn(RANGE)
                posY = (fromY + 100 * (e.y - downY) / (screen.height() * whole)).roundToInt().coerceIn(RANGE)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (movable) showScreen(false)
                if (dragging) onMoved(posX, posY) else if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
                dragging = false
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        zoom?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        renderer.style = style
        if (layoutDirty) {
            layoutDirty = false
            renderer.sizeFraction = size / 100f
            renderer.horizontalFraction = posX / 100f
            renderer.verticalFraction = posY / 100f
            renderer.setSize(screen.width(), screen.height(), density)
            renderer.relayout(sharp = !sliding)
        }
        val settled = tilt.step(drawingTime * 1_000_000L)

        val w = width.toFloat()
        val h = height.toFloat()
        val sw = screen.width().toFloat()
        val sh = screen.height().toFloat()
        val diameter = size / 100f * min(sw, sh)
        val near = min(1f, (h - 2 * MARGIN_DP * density) / diameter)
        val whole = h / sh

        val scale = lerp(near, whole)
        val photoScale = lerp(max(near, w / sw), whole)
        // Centre de la montre, dans l'écran du téléphone puis dans la vue.
        val cx = posX / 100f * sw
        val cy = posY / 100f * sh
        val x = lerp(w / 2, w / 2 + (cx - sw / 2) * whole)
        val y = lerp(h / 2, cy * whole)

        val half = lerp(w / 2, sw * whole / 2)
        val corner = lerp(CORNER_DP, SCREEN_CORNER_DP) * density
        clip.rewind()
        clip.addRoundRect(w / 2 - half, 0f, w / 2 + half, h, corner, corner, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clip)
        photo?.let {
            // Le fond suit la montre, sans jamais découvrir un bord du cadre.
            val edge = w / 2 - half
            val left = (x - cx * photoScale).coerceIn(min(edge, w - edge - sw * photoScale), edge)
            val top = (y - cy * photoScale).coerceIn(min(0f, h - sh * photoScale), 0f)
            photoMatrix.setScale(photoScale * sw / it.width, photoScale * sh / it.height)
            photoMatrix.postTranslate(left, top)
            canvas.drawBitmap(it, photoMatrix, photoPaint)
        } ?: canvas.drawColor(ClockStyle.TEAL)
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        canvas.translate(-cx, -cy)
        renderer.drawWatch(canvas, tilt.curX, tilt.curY, System.currentTimeMillis())
        canvas.restore()

        if (running && !settled) postInvalidateOnAnimation()
    }

    private fun lerp(a: Float, b: Float) = a + (b - a) * far
}
