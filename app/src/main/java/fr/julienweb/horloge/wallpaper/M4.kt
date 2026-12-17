package fr.julienweb.horloge.wallpaper

import kotlin.math.cos
import kotlin.math.sin

/**
 * Matrices 4x4 (rangées d'abord) qui suivent les fonctions de transformation CSS : y vers le bas, z vers
 * l'observateur, angles en degrés. Une composition CSS `a b c` s'écrit `mul(a, b, c)`.
 */
internal object M4 {
    fun id() = doubleArrayOf(
        1.0, 0.0, 0.0, 0.0,
        0.0, 1.0, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
        0.0, 0.0, 0.0, 1.0,
    )

    fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(16)
        for (i in 0..3) for (j in 0..3) {
            var s = 0.0
            for (k in 0..3) s += a[i * 4 + k] * b[k * 4 + j]
            r[i * 4 + j] = s
        }
        return r
    }

    fun mul(vararg ms: DoubleArray): DoubleArray = ms.reduce { acc, m -> mul(acc, m) }

    fun t(x: Double, y: Double, z: Double = 0.0) = id().also { it[3] = x; it[7] = y; it[11] = z }

    /** `scale(s)` CSS : x et y seulement. */
    fun s(k: Double) = id().also { it[0] = k; it[5] = k }

    fun rx(deg: Double): DoubleArray {
        val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
        return id().also { it[5] = c; it[6] = -s; it[9] = s; it[10] = c }
    }

    fun ry(deg: Double): DoubleArray {
        val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
        return id().also { it[0] = c; it[2] = s; it[8] = -s; it[10] = c }
    }

    /** `perspective: d` du parent, origine de perspective comprise par l'appelant. */
    fun persp(d: Double) = id().also { it[14] = -1.0 / d }

    /** Transformation CSS autour de `transform-origin` (ox, oy). */
    fun around(ox: Double, oy: Double, m: DoubleArray) = mul(t(ox, oy), m, t(-ox, -oy))

    /** Projette (x, y, z) et écrit (X/W, Y/W) dans out[i], out[i+1]. */
    fun project(m: DoubleArray, x: Double, y: Double, z: Double, out: FloatArray, i: Int) {
        val px = m[0] * x + m[1] * y + m[2] * z + m[3]
        val py = m[4] * x + m[5] * y + m[6] * z + m[7]
        val w = m[12] * x + m[13] * y + m[14] * z + m[15]
        out[i] = (px / w).toFloat()
        out[i + 1] = (py / w).toFloat()
    }
}
