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
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import fr.julienweb.horloge.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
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
 */
class FlatClockRenderer(private val context: Context) {

    // ---- Cotes de css/myClock.css ----
    private companion object {
        const val SIZE = 260.0
        const val HALF = 130.0
        const val PERSPECTIVE = 700.0
        val TEAL = Color.rgb(0x02, 0x68, 0x73)
        const val SHADOW_PAD = 20f           // marge du bitmap d'ombre (blur 5px = sigma 5, 4 sigma)
        /** Glissement de l'ombre par degré d'inclinaison (px CSS avant perspective) : la parallaxe. */
        const val SHADOW_PARALLAX = 2.0
        /**
         * Widget : une boîte de 2 x WIDGET_HALF sur 2 x WIDGET_HALF_H px CSS, axe des aiguilles au centre, rendue en
         * WIDGET_SIDE x WIDGET_SIDE_H px. Pour que l'écusson remplisse la largeur (aligné sur les widgets carrés
         * du lanceur), l'ombre du widget est resserrée : décalée vers le bas seulement (WIDGET_SHADOW_DY), même
         * rayon, flou WIDGET_SHADOW_SIGMA. Même taille de cadran vide : drawable/clock3d_dial_v3.xml ; aiguilles :
         * tools/gen-clock3d-hands.py (WIDGET_HALF).
         */
        const val WIDGET_SIDE = 1280
        const val WIDGET_HALF = 133.0
        const val WIDGET_HALF_H = 144.0
        const val WIDGET_SIDE_H = 1386          // round(1280 * 144 / 133)
        const val WIDGET_SHADOW_DY = 6.0
        const val WIDGET_SHADOW_SIGMA = 3f
        const val WIDGET_SHADOW_ALPHA = 0.55f
    }

    private val typeface: Typeface = context.resources.getFont(R.font.orbitron)
    private val dateFormat = SimpleDateFormat("EEE d MMM", Locale.FRENCH)

    private var width = 0
    private var height = 0
    private var density = 1f
    private var k = 1.0          // px écran par px CSS de l'horloge
    private var originX = 0.0    // coin haut gauche de #content à l'écran
    private var originY = 0.0

    var sizeFraction = 0.8f      // main.js : 80 % du plus petit côté
    var verticalFraction = 0.5f

    private var background: Bitmap? = null
    private var photoFile: File? = null
    private var faceBase: Bitmap? = null     // fond, date, chiffres, graduations, cercle intérieur
    private var face: Bitmap? = null         // faceBase + aiguilles
    private var faceDate = ""
    private var faceSecond = -1L
    private var shadowBmp: Bitmap? = null
    private var refletRim: Bitmap? = null
    private var fs = 1f                       // px du bitmap de cadran par px CSS

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val sidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL }
    private val sidePath = Path()
    private val pts = FloatArray(8)
    private val src = FloatArray(8)
    private val homography = Matrix()

    /** Tranche : 50 facettes 17 x 10, coins précalculés dans le repère de #rotator. */
    private val sideCorners: Array<DoubleArray> = buildSides()

    private val refletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // background-size 360px, « ellipse at center » = farthest-corner : rayon 180 * racine(2)
        shader = RadialGradient(
            180f, 180f, (180 * sqrt(2.0)).toFloat(),
            intArrayOf(white(0.42f), white(0.42f), white(0f), white(0f)),
            floatArrayOf(0f, 0.08f, 0.70f, 1f), Shader.TileMode.CLAMP,
        )
    }
    private val refletShift = Matrix()

    fun setPhoto(file: File?) {
        photoFile = file?.takeIf { it.exists() }
        background?.recycle(); background = null
    }

    fun setSize(w: Int, h: Int, dens: Float) {
        if (w == width && h == height && dens == density) return
        width = w; height = h; density = dens
        background?.recycle(); background = null
        relayout()
    }

    fun relayout() {
        if (width == 0) return
        val diameter = sizeFraction * min(width, height)
        val newK = diameter / SIZE
        originX = (width - diameter) / 2.0
        originY = verticalFraction * height - diameter / 2.0
        if (newK != k || faceBase == null) {
            k = newK
            rebuildBitmaps()
        }
    }

    // ------------------------------------------------------------------ image

    /** rx, ry : rotateX / rotateY de #rotator, en degrés. */
    fun draw(canvas: Canvas, rx: Double, ry: Double, now: Long) {
        ensureFace(now)
        canvas.drawBitmap(ensureBackground(), 0f, 0f, null)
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

    /** 4. Reflet (#reflet, translateZ(1px)) : dégradé radial dont background-position suit la rotation. */
    private fun drawReflet(canvas: Canvas, rx: Double, ry: Double) {
        val refletM = M4.mul(rotator(rx, ry), M4.t(0.0, 0.0, 1.0))
        planeTo(refletM, 0.0, 0.0, SIZE, SIZE, SIZE.toFloat(), SIZE.toFloat())
        canvas.save()
        canvas.concat(homography)
        refletShift.setTranslate((ry * -5).toFloat(), (rx * -1).toFloat())
        refletPaint.shader.setLocalMatrix(refletShift)
        canvas.drawCircle(HALF.toFloat(), HALF.toFloat(), HALF.toFloat(), refletPaint)
        canvas.scale(1f / fs, 1f / fs)
        canvas.drawBitmap(refletRim!!, 0f, 0f, bitmapPaint)
        canvas.restore()
    }

    // ------------------------------------------------------------------ widget

    /**
     * Calques du widget « Horloge 3D », écusson figé à plat (rx = ry = 0), fond transparent, boîte de
     * [WIDGET_SIDE] x [WIDGET_SIDE_H] px centrée sur l'axe : [body] = ombre resserrée + tranche + cadran sans
     * aiguilles ; [reflet] = verre, posé au-dessus des aiguilles. Les aiguilles sont des ressources PNG
     * (tools/gen-clock3d-hands.py) à la même échelle : le lanceur HyperOS refuse les aiguilles en bitmap.
     */
    class WidgetLayers(val body: Bitmap, val reflet: Bitmap)

    fun renderWidget(now: Long): WidgetLayers {
        val w = WIDGET_SIDE
        val h = WIDGET_SIDE_H
        width = w; height = h
        k = w / (2 * WIDGET_HALF)
        originX = w / 2.0 - HALF * k
        originY = h / 2.0 - HALF * k
        // L'ombre resserrée doit tenir dans la boîte (2,5 sigma sous le disque).
        check(HALF + WIDGET_SHADOW_DY + 2.5 * WIDGET_SHADOW_SIGMA <= WIDGET_HALF_H) { "ombre hors de la boîte" }
        rebuildBitmaps()
        val date = dateFormat.format(Calendar.getInstance().apply { timeInMillis = now }.time)
        val base = buildFaceBase(face!!.width, date)

        val body = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(body)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = black(WIDGET_SHADOW_ALPHA)
            maskFilter = BlurMaskFilter(sigmaToRadius((WIDGET_SHADOW_SIGMA * k).toFloat()), BlurMaskFilter.Blur.NORMAL)
        }
        c.drawCircle(
            (originX + HALF * k).toFloat(), (originY + (HALF + WIDGET_SHADOW_DY) * k).toFloat(),
            (HALF * k).toFloat(), shadowPaint,
        )
        drawBody(c, 0.0, 0.0, base, withShadow = false)
        val reflet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawReflet(Canvas(reflet), 0.0, 0.0)
        listOf(base, face, faceBase, shadowBmp, refletRim).forEach { it?.recycle() }
        face = null; faceBase = null; shadowBmp = null; refletRim = null
        return WidgetLayers(body, reflet)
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

    private fun ensureBackground(): Bitmap {
        background?.let { return it }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val photo = photoFile?.let { BitmapFactory.decodeFile(it.path) }
        if (photo != null) {
            val scale = max(width / photo.width.toFloat(), height / photo.height.toFloat())
            val m = Matrix().apply {
                setScale(scale, scale)
                postTranslate((width - photo.width * scale) / 2f, (height - photo.height * scale) / 2f)
            }
            c.drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG))
            photo.recycle()
        } else {
            drawStripes(c)
        }
        background = bmp
        return bmp
    }

    /** Sans photo : le fond « cicada stripes » de css/styles.css, à la densité de l'écran. */
    private fun drawStripes(c: Canvas) {
        c.drawColor(TEAL)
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
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }

    // ------------------------------------------------------------------ cadran

    private fun rebuildBitmaps() {
        listOf(faceBase, face, shadowBmp, refletRim).forEach { it?.recycle() }
        val n = (SIZE * k).roundToInt().coerceIn(64, 2048)
        fs = n / SIZE.toFloat()
        face = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        faceBase = null
        faceSecond = -1
        shadowBmp = buildShadow()
        refletRim = buildRefletRim(n)
    }

    private fun ensureFace(now: Long) {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val date = dateFormat.format(cal.time)
        if (faceBase == null || date != faceDate) {
            faceBase?.recycle()
            faceBase = buildFaceBase(face!!.width, date)
            faceDate = date
            faceSecond = -1
        }
        val second = now / 1000
        if (second == faceSecond) return
        faceSecond = second
        val c = Canvas(face!!)
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        c.drawBitmap(faceBase!!, 0f, 0f, null)
        val s = cal.get(Calendar.SECOND)
        val m = cal.get(Calendar.MINUTE)
        val h = cal.get(Calendar.HOUR_OF_DAY)
        // jquery.myClock.js : sec*6, min*6, hours*30 + min/2 ; z-index 10, 11, 12.
        drawHand(c, 2f, 36f, s * 6f)
        drawHand(c, 4f, 52f, m * 6f)
        drawHand(c, 8f, 64f, h * 30f + m / 2f)
    }

    /** div.sec/.min/.hour > div.clockwise : de `top` à 146 (260 - bottom 114), arrondi 4px, ombre 0 0 3px. */
    private fun drawHand(c: Canvas, w: Float, top: Float, deg: Float) {
        val s = fs
        val r = min(4f, w / 2) * s
        val rect = RectF((130 - w / 2) * s, top * s, (130 + w / 2) * s, 146 * s)
        val path = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        c.save()
        c.rotate(deg, 130 * s, 130 * s)
        c.save()
        c.clipOutPath(path)
        c.drawPath(path, blurPaint(black(0.25f), 3f))
        c.restore()
        c.drawPath(path, fill(white(0.4f)))
        c.restore()
    }

    private fun buildFaceBase(n: Int, date: String): Bitmap {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = fs
        val cx = 130 * s
        val disc = Path().apply { addCircle(cx, cx, 130 * s, Path.Direction.CW) }

        // #clock : fond + box-shadow inset 0 0 2px rgba(0,0,0,.5)
        c.drawPath(disc, fill(TEAL))
        insetShadow(c, disc, 0f, 0f, 2f, black(0.5f))

        // Ordre de peinture CSS : z-index auto (date, chiffres, graduations), puis .innerCenter (z 2).
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = this@FlatClockRenderer.typeface }

        // div.date : top 170, 260 x 24, font 16px/24px, rgba(255,255,255,.33)
        textPaint.textSize = 16 * s
        textPaint.color = white(0.33f)
        drawLine(c, textPaint, date, 0f, 170f, 260f, 24f, null)

        // div.digit : 36 x 36, font 24px/36px, rgba(255,255,255,.33) ; 12, 3, 6, 9 à .9 ;
        // text-shadow 0 0 2px rgba(255,255,255,.25) ; centre à 112 px, tourné vers l'extérieur.
        textPaint.textSize = 24 * s
        val glow = Paint(textPaint).apply { color = white(0.25f); maskFilter = blur(2f) }
        for (i in 0 until 12) {
            val a = Math.toRadians(270.0 + i * 30)
            val bx = (112 * cos(a) + 112).toFloat()
            val by = (112 * sin(a) + 112).toFloat()
            textPaint.color = if (i % 3 == 0) white(0.9f) else white(0.33f)
            c.save()
            c.rotate((270f + i * 30f + 90f) % 360f, (bx + 18) * s, (by + 18) * s)
            drawLine(c, textPaint, (if (i == 0) 12 else i).toString(), bx, by, 36f, 36f, glow)
            c.restore()
        }

        // div.unit : 2 x 8, rgba(255,255,255,.4), centre à 90 px (188/2 - 8/2), radial.
        val unitPaint = fill(white(0.4f))
        for (i in 0 until 12) {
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
        val inner = Path().apply { addCircle(cx, cx, 94 * s, Path.Direction.CW) }
        c.save()
        c.clipOutPath(inner)
        c.drawPath(inner, blurPaint(white(0.2f), 10f))
        c.drawPath(inner, blurPaint(black(0.2f), 3f))
        c.restore()
        c.drawPath(inner, fill(white(0.16f)))
        return bmp
    }

    /**
     * Une ligne de texte dans une boîte CSS (x, y, w, h) avec line-height = h et text-align:center
     * (un texte trop large déborde à droite, comme dans le navigateur).
     */
    private fun drawLine(c: Canvas, p: Paint, text: String, x: Float, y: Float, w: Float, h: Float, glow: Paint?) {
        val s = fs
        val fm = p.fontMetrics
        val tw = p.measureText(text)
        val left = x * s + max(0f, (w * s - tw) / 2)
        val baseline = y * s + (h * s - (fm.descent - fm.ascent)) / 2 - fm.ascent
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

    /** #reflet (emboss) : box-shadow inset 0 0 5px, inset 5px 10px 10px, inset -5px -10px 10px, blanc .2. */
    private fun buildRefletRim(n: Int): Bitmap {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val disc = Path().apply { addCircle(130 * fs, 130 * fs, 130 * fs, Path.Direction.CW) }
        insetShadow(c, disc, 0f, 0f, 5f, white(0.2f))
        insetShadow(c, disc, 5f, 10f, 10f, white(0.2f))
        insetShadow(c, disc, -5f, -10f, 10f, white(0.2f))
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

    private fun white(a: Float) = Color.argb((a * 255).roundToInt(), 255, 255, 255)
    private fun black(a: Float) = Color.argb((a * 255).roundToInt(), 0, 0, 0)
}
