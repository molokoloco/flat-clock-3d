package fr.julienweb.horloge.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import fr.julienweb.horloge.ClockPrefs
import fr.julienweb.horloge.ClockStyle
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.TiltTracker
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Le fond animé en direct, en haut des réglages : même moteur, même capteur, même trotteuse.
 *
 * De près, la montre remplit la hauteur de la vue. Pendant qu'on règle sa taille ou sa place ([showScreen]), la vue
 * recule et montre tout l'écran du téléphone, seule façon de juger ces deux réglages. Un doigt posé sur l'aperçu fait
 * de même, et la montre le suit ; deux doigts changent sa taille. La vue s'agrandit alors ([onGrow]), deux lignes se
 * croisent au centre de la montre et [onPlacing] donne les valeurs en direct (trop petit et peu précis avant).
 * [onMoved] donne la taille et la place quand le dernier doigt se lève.
 *
 * Montre masquée sur l'écran réglé ([shown]) : la vue reste sur tout l'écran, sans elle. Elle ne revient que le temps
 * d'un réglage de son allure ([peek]), qui vaut aussi pour l'autre écran.
 */
class ClockPreviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        /** Bornes du centre de la montre, % de l'écran : au moins un morceau reste visible. */
        val RANGE = 10..90
        /** Bornes de la taille, % du plus petit côté. */
        val SIZES = 30..95
        private const val MARGIN_DP = 16f
        private const val CORNER_DP = 20f
        private const val SCREEN_CORNER_DP = 12f
        /** Recul et retour lents, sans à-coup. */
        private const val ZOOM_OUT_MS = 600L
        private const val ZOOM_IN_MS = 900L
        /** Doigt levé : tout l'écran reste affiché ce temps, de quoi reprendre la montre et la replacer sans que la vue bouge. */
        private const val HOLD_MS = 3000L
        /** Emplacement choisi : le recul se termine avant que [HOLD_MS] commence. */
        private const val GLIMPSE_MS = ZOOM_OUT_MS + 100
        /** Montre masquée : temps où elle se montre après un réglage de son allure. */
        private const val PEEK_MS = 3000L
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

    /** Faux : montre masquée sur l'écran réglé ; elle s'efface en reculant, et la vue ne revient pas sur elle. */
    var shown = true
        set(value) {
            if (value == field) return
            field = value
            // Page qui s'ouvre : pas de montre qui s'efface sous les yeux.
            if (isLaidOut) showScreen(false) else far = if (value) 0f else 1f
        }

    /** La montre a été déplacée ou redimensionnée du doigt. */
    var onMoved: (size: Int, x: Int, y: Int) -> Unit = { _, _, _ -> }
    /** Place à prendre par la vue : 0, la sienne ; 1, toute la page. */
    var onGrow: (Float) -> Unit = {}
    /** [placing] vient de changer, ou la montre de bouger sous le doigt. */
    var onPlacing: () -> Unit = {}
    /** On place la montre du doigt, jusqu'à ce que la vue revienne sur elle. */
    var placing = false
        private set
    private var grown = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    /** Milieu des doigts posés et leur écart, au dernier événement. */
    private var midX = 0f
    private var midY = 0f
    private var span = 0f
    /** Place et taille sans arrondi : chaque geste y ajoute de petits pas. */
    private var exactX = 0f
    private var exactY = 0f
    private var exactSize = 0f
    private var dragging = false
    /** Doigt posé sur l'aperçu déjà agrandi : un simple toucher le referme. */
    private var wasGrown = false
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG)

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
        // Page quittée pendant qu'on place la montre : elle se rouvre avec ses réglages.
        if (placing) {
            removeCallbacks(later)
            zoom?.cancel()
            far = if (shown) 0f else 1f
            grow(0f)
            sliding = false
            layoutDirty = true
            endPlacing()
        }
    }

    private fun grow(to: Float) {
        if (to == grown) return
        grown = to
        onGrow(to)
    }

    private fun endPlacing() {
        if (!placing) return
        placing = false
        onPlacing()
    }

    /** Recule sur tout l'écran (curseur de taille ou de hauteur tenu), puis revient sur la montre, si elle est affichée. */
    fun showScreen(show: Boolean) = showScreen(show, wide = false, HOLD_MS)

    private fun showScreen(show: Boolean, wide: Boolean, hold: Long) {
        removeCallbacks(back)
        peeking = false
        sliding = show
        if (!show) layoutDirty = true
        zoomTo(if (show || !shown) 1f else 0f, if (show || !shown) 0 else hold, if (wide) 1f else 0f)
    }

    /**
     * L'attente passe par la file de la vue, pas par l'animation : l'agrandissement en cours va à son terme, et les trois
     * secondes restent sur un téléphone aux animations coupées.
     */
    private fun zoomTo(goal: Float, delay: Long, wide: Float = 0f) {
        removeCallbacks(later)
        later = Runnable { zoomNow(goal, wide) }
        if (delay > 0) postDelayed(later, delay) else later.run()
    }
    private var later = Runnable {}

    /** Referme l'aperçu agrandi sans attendre (touche Retour). */
    fun close() {
        if (placing) showScreen(false, wide = false, 0)
    }

    private fun zoomNow(goal: Float, wide: Float) {
        zoom?.cancel()
        val fromFar = far
        val fromGrown = grown
        zoom = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (goal > far) ZOOM_OUT_MS else ZOOM_IN_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                far = fromFar + (goal - fromFar) * t
                grow(fromGrown + (wide - fromGrown) * t)
                if (wide == 0f) endPlacing()
                invalidate()
            }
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

    /** Allure de la montre changée : masquée, elle se montre de près un instant, sinon le réglage se ferait à l'aveugle. */
    fun peek() {
        if (shown) return
        removeCallbacks(back)
        // Curseur tenu : un appel par cran, un seul rapprochement.
        if (!peeking) { peeking = true; zoomTo(0f, 0) }
        if (!held) postDelayed(back, PEEK_MS)
    }
    private var peeking = false

    /** Un curseur est tenu : la montre masquée reste visible jusqu'à ce qu'il soit lâché, même immobile. */
    var held = false
        set(value) {
            field = value
            if (!peeking) return
            // Reprise juste après un réglage : le retour déjà programmé effacerait la montre sous le doigt.
            removeCallbacks(back)
            if (!value) postDelayed(back, PEEK_MS)
        }

    /** Incline la montre comme le ferait le téléphone, tant que le curseur de force est tenu. */
    fun showMotion(show: Boolean) {
        tilt.pose = if (show) tilt.demoPose(DEMO_DEG) else null
        peek()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!movable) {
            if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                wasGrown = grown == 1f
                exactX = posX.toFloat(); exactY = posY.toFloat(); exactSize = size.toFloat()
                gather(e)
                showScreen(true, wide = shown, HOLD_MS)
                if (shown) { placing = true; onPlacing() }
            }
            // Un doigt de plus ou de moins : le milieu saute, la montre non.
            MotionEvent.ACTION_POINTER_DOWN -> gather(e)
            MotionEvent.ACTION_POINTER_UP -> gather(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> if (shown) follow(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tap = !dragging && e.actionMasked == MotionEvent.ACTION_UP
                showScreen(false, wide = false, if (tap && wasGrown) 0 else HOLD_MS)
                if (dragging) onMoved(size, posX, posY)
                dragging = false
                if (tap) performClick()
            }
        }
        return true
    }

    /** Un doigt déplace la montre, deux doigts la déplacent et changent sa taille. */
    private fun follow(e: MotionEvent) {
        val (x, y, gap) = fingers(e)
        if (!dragging) {
            if (hypot(x - midX, y - midY) < slop && abs(gap - span) < slop) return
            dragging = true
            gather(e)
            return
        }
        // Un pixel du doigt vaut un pixel de l'écran réduit, à la taille que la vue a en ce moment.
        val whole = height / screen.height().toFloat()
        exactX = within(exactX + 100 * (x - midX) / (screen.width() * whole), RANGE)
        exactY = within(exactY + 100 * (y - midY) / (screen.height() * whole), RANGE)
        if (span > 0 && gap > 0) exactSize = within(exactSize * gap / span, SIZES)
        midX = x; midY = y; span = gap
        posX = exactX.roundToInt()
        posY = exactY.roundToInt()
        size = exactSize.roundToInt()
        onPlacing()
    }

    private fun within(v: Float, range: IntRange) = v.coerceIn(range.first.toFloat(), range.last.toFloat())

    private fun gather(e: MotionEvent, lifted: Int = -1) {
        val (x, y, gap) = fingers(e, lifted)
        midX = x; midY = y; span = gap
    }

    /** Milieu des deux premiers doigts posés et leur écart, 0 avec un seul. */
    private fun fingers(e: MotionEvent, lifted: Int = -1): Triple<Float, Float, Float> {
        val down = (0 until e.pointerCount).filter { it != lifted }
        val a = down[0]
        val b = down.getOrNull(1) ?: return Triple(e.getX(a), e.getY(a), 0f)
        return Triple(
            (e.getX(a) + e.getX(b)) / 2, (e.getY(a) + e.getY(b)) / 2,
            hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)),
        )
    }

    override fun onDetachedFromWindow() {
        zoom?.cancel()
        removeCallbacks(back)
        removeCallbacks(later)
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
        if (shown && grown > 0f) {
            drawGuide(canvas, posX == 50) { canvas.drawLine(x, 0f, x, h, guidePaint) }
            drawGuide(canvas, posY == 50) { canvas.drawLine(w / 2 - half, y, w / 2 + half, y, guidePaint) }
        }
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        canvas.translate(-cx, -cy)
        val alpha = if (shown) 1f else 1f - far
        if (alpha > 0f) {
            if (alpha < 1f) canvas.saveLayerAlpha(null, (alpha * 255).roundToInt())
            renderer.drawWatch(canvas, tilt.curX, tilt.curY, System.currentTimeMillis())
            if (alpha < 1f) canvas.restore()
        }
        canvas.restore()

        if (running && !settled) postInvalidateOnAnimation()
    }

    /** Ligne claire bordée de sombre, lisible sur toute image ; pleine quand la montre est au milieu de l'écran. */
    private fun drawGuide(canvas: Canvas, centered: Boolean, line: () -> Unit) {
        val light = if (centered) 2f else 1f
        guidePaint.color = Color.BLACK
        guidePaint.alpha = (90 * grown).roundToInt()
        guidePaint.strokeWidth = (light + 1.5f) * density
        line()
        guidePaint.color = Color.WHITE
        guidePaint.alpha = ((if (centered) 255 else 170) * grown).roundToInt()
        guidePaint.strokeWidth = light * density
        line()
    }

    private fun lerp(a: Float, b: Float) = a + (b - a) * far
}
