package fr.julienweb.horloge.settings

import android.content.Context
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import fr.julienweb.horloge.ClockFont

/** Un bout de texte dans une des polices du cadran, à sa graisse et avec ses chiffres alignés, [ratio] fois plus grand que le texte
 * autour : il rapetisse avec lui (MainActivity.fitWords). */
class ClockFontSpan(private val context: Context, private val font: ClockFont, private val ratio: Float) :
    MetricAffectingSpan() {

    override fun updateMeasureState(paint: TextPaint) = apply(paint)
    override fun updateDrawState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        font.applyTo(paint, context)
        paint.textSize = paint.textSize * ratio * font.scale
    }
}
