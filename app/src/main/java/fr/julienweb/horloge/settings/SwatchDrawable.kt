package fr.julienweb.horloge.settings

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Une pastille de couleur : un disque, cerclé de [ring] quand la case qui la porte est cochée. */
class SwatchDrawable(
    private val color: Int,
    private val edge: Int,
    private val ring: Int,
    private val density: Float,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var checked = false

    override fun draw(canvas: Canvas) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val r = 18 * density
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawCircle(cx, cy, r, paint)
        // Liseré : sans lui, le blanc se perd sur le fond clair et le noir sur le fond sombre.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = edge
        canvas.drawCircle(cx, cy, r - density / 2, paint)
        if (checked) {
            paint.strokeWidth = 2.5f * density
            paint.color = ring
            canvas.drawCircle(cx, cy, r + 4 * density, paint)
        }
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = android.R.attr.state_checked in state
        if (now == checked) return false
        checked = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Sans effet depuis Android 10")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
