package fr.julienweb.horloge

import android.app.Activity
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.SeekBar
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.widget3d.Clock3dWidgetProvider
import fr.julienweb.horloge.widget3d.WidgetMenuActivity
import java.nio.ByteBuffer
import java.util.Calendar
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Recette par adb (HyperOS refuse `adb shell input`) :
 *
 *     adb shell am broadcast -n fr.julienweb.horloge/.DebugReceiver --es cmd planche   # 5 modèles -> files/planche_*.png
 *     … --es cmd calques                  # calques du widget « 2013 » -> files/layer_*.png (tools/gen-icon.py)
 *     … --es cmd modele --es id gare      # enregistre un modèle sans passer par l'écran
 *     … --es cmd theme --es id clair      # thème de l'appli seule : clair, sombre, auto
 *
 * Réglages à l'écran : de vrais touchers, envoyés à la fenêtre de l'activité. `vue` = nom d'id ou étiquette (tag).
 *     … --es cmd touche --es vue ink:blanc
 *     … --es cmd glisse --es vue glass_bar --ei v 30 [--ez tenu true]      # tenu : sans lever le doigt
 *     … --es cmd deplace --es vue preview --ef x1 .4 --ef y1 .3 [--ez tenu true]
 *     … --es cmd leve                     # lève le doigt resté posé
 *     … --es cmd haut --ei v 600          # défilement du panneau, en dp
 *     … --es cmd police --ef v 1.3        # taille du texte de l'appli seule, puis l'activité recréée ; 0 = système
 *
 * 3.1 :
 *     … --es cmd trotteuse                # bout de la trotteuse contre bord du cadran -> files/trotteuse.txt
 *     … --es cmd menu [--es bornes "l t r b"]   # menu du widget, ouvert depuis l'activité à l'écran
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        fun f(k: String) = intent.getFloatExtra(k, .5f)
        val held = intent.getBooleanExtra("tenu", false)
        when (val cmd = intent.getStringExtra("cmd")) {
            "planche", "calques" -> {
                val pending = goAsync()
                thread {
                    try { if (cmd == "planche") planche(context) else calques(context) } finally { pending.finish() }
                }
            }
            "modele" -> {
                val preset = Preset.entries.first { it.id == intent.getStringExtra("id") }
                preset.style.save(ClockPrefs.of(context))
                Clock3dWidgetProvider.refreshSoon(context)
                Log.i(TAG, "modèle ${preset.id}")
            }
            "theme" -> context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
                when (intent.getStringExtra("id")) {
                    "clair" -> UiModeManager.MODE_NIGHT_NO
                    "sombre" -> UiModeManager.MODE_NIGHT_YES
                    else -> UiModeManager.MODE_NIGHT_AUTO
                },
            )
            "touche" -> onView(intent) { a, v, r -> drag(a, v, listOf(r.exactCenterX() to r.exactCenterY()), false) }
            "glisse" -> onView(intent) { a, v, r ->
                val bar = v as SeekBar
                fun at(value: Int) = r.left + bar.paddingLeft +
                    (r.width() - bar.paddingLeft - bar.paddingRight) * (value - bar.min) / (bar.max - bar.min).toFloat()
                val y = r.exactCenterY()
                val from = at(bar.progress)
                val to = at(intent.getIntExtra("v", bar.progress))
                // Dépasse puis revient : le seuil de glissement est franchi même pour un petit écart.
                val over = to + if (to >= from) 60 else -60
                drag(a, v, listOf(from to y, over to y) + (1..8).map { over + (to - over) * it / 8 to y }, held)
            }
            "deplace" -> onView(intent) { a, v, r ->
                fun x(t: Float) = r.left + t * r.width()
                fun y(t: Float) = r.top + t * r.height()
                val path = (0..12).map { i ->
                    val t = i / 12f
                    x(f("x0") + (f("x1") - f("x0")) * t) to y(f("y0") + (f("y1") - f("y0")) * t)
                }
                drag(a, v, path, held)
            }
            "trotteuse" -> thread { trotteuse(context) }
            "menu" -> {
                val a = DebugInit.current?.get()
                if (a == null) { Log.w(TAG, "aucune activité à l'écran"); return }
                val i = Intent(a, WidgetMenuActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                intent.getStringExtra("bornes")?.let { i.sourceBounds = Rect.unflattenFromString(it) }
                a.startActivity(i)
            }
            "leve" -> lift()
            "haut" -> DebugInit.current?.get()?.let { a ->
                val px = intent.getIntExtra("v", 0) * a.resources.displayMetrics.density
                a.findViewById<ScrollView>(R.id.panel).scrollTo(0, px.toInt())
            }
            // Retenue même appli en arrière-plan : l'écran suivant la prend en s'ouvrant.
            "police" -> {
                DebugInit.fontScale = intent.getFloatExtra("v", 0f)
                DebugInit.current?.get()?.recreate()
            }
            else -> Log.w(TAG, "commande inconnue : $cmd")
        }
    }

    /** Amène la vue à l'écran, puis donne son rectangle dans la fenêtre. */
    private fun onView(intent: Intent, then: (Activity, View, Rect) -> Unit) {
        val a = DebugInit.current?.get()
        if (a == null) { Log.w(TAG, "aucune activité à l'écran"); return }
        val name = intent.getStringExtra("vue")!!
        val root = a.window.decorView
        @Suppress("DiscouragedApi")
        val id = a.resources.getIdentifier(name.substringBefore(':'), "id", a.packageName)
        val v = root.findViewWithTag<View>(name) ?: root.findViewById<View?>(id)
        if (v == null) { Log.w(TAG, "vue inconnue : $name"); return }
        v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true)
        handler.postDelayed({
            val at = IntArray(2).also { v.getLocationInWindow(it) }
            then(a, v, Rect(at[0], at[1], at[0] + v.width, at[1] + v.height))
        }, 150)
    }

    private fun drag(a: Activity, v: View, path: List<Pair<Float, Float>>, held: Boolean) {
        lift()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, p: Pair<Float, Float>) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, p.first, p.second, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            a.window.decorView.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, path.first())
        path.drop(1).forEachIndexed { i, p -> handler.postDelayed({ send(MotionEvent.ACTION_MOVE, p) }, 120L + 16 * i) }
        val end = {
            send(MotionEvent.ACTION_UP, path.last())
            Log.i(TAG, "touché ${v.tag ?: v.resources.getResourceEntryName(v.id)}, actif=${v.isEnabled}")
            Unit
        }
        if (held) finger = end else handler.postDelayed(end, 150L + 16 * path.size)
    }

    private fun lift() {
        finger?.invoke()
        finger = null
    }

    /** Les 5 modèles à 10:08:37 (pose des horlogers), boîte du widget en 800 px, fond transparent. */
    private fun planche(context: Context) {
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8); set(Calendar.SECOND, 37)
        }.timeInMillis
        for (preset in Preset.entries) {
            val bmp = FlatClockRenderer(context).apply { style = preset.style }.renderStill(now, 800)
            write(context, "planche_${preset.id}.png", bmp)
        }
        Log.i(TAG, "planche écrite")
    }

    private fun calques(context: Context) {
        val l = FlatClockRenderer(context).renderWidget(System.currentTimeMillis())
        write(context, "layer_body.png", l.body)
        write(context, "layer_reflet.png", l.reflet)
        Log.i(TAG, "calques écrits")
    }

    /**
     * Bout de la trotteuse contre bord du cadran intérieur, pour chaque taille de cadran de 64 à 2048 px (celles du
     * fond animé, de l'aperçu et du widget) et sous 5 angles. Mesuré sur les tracés du moteur, rendus ici par le
     * téléphone avec anticrénelage : le long de rayons répartis sur la largeur de l'aiguille, la position du bord est
     * la somme de l'opacité (au 1/8 de px). Écart positif : la trotteuse s'arrête avant le bord ; négatif : elle
     * dépasse. Le pire écart, avec la trotteuse de 2013 (bout arrondi) puis celle de la 3.1 (coupée sur le cercle).
     * Puis la montre réglée, entière, en 3 tailles à 10:08:00 (trotteuse à midi) : files/trotteuse_*.png.
     */
    private fun trotteuse(context: Context) {
        val r = FlatClockRenderer(context)
        val angles = floatArrayOf(0f, 6f, 45f, 90f, 174f)
        val out = StringBuilder()
        val t0 = SystemClock.uptimeMillis()
        // Gammes : vignettes des modèles, cadran du fond animé (30 à 95 % de l'écran) et du widget, au-delà.
        val ranges = listOf(64..199, 200..383, 384..1280, 1281..2048)
        // Témoin : le cercle du cadran tourné, mesuré contre lui-même ; plancher de la méthode et du tracé.
        val series = listOf<Pair<String, (Float) -> Path>>(
            "2013 (bout arrondi)" to { s -> r.secondPath(s, 0f, false) },
            "3.1 (coupée sur le cercle)" to { s -> r.secondPath(s, 0f, true) },
            "témoin : le cercle tourné contre lui-même" to { s -> r.innerCircle(s) },
        )
        for ((label, shape) in series) {
            out.append(label).append("\n")
            for (range in ranges) {
                var worst = 0.0
                var at = ""
                var count = 0
                for (n in range) {
                    for (deg in angles) {
                        val g = gap(r, n / 260f, deg, shape(n / 260f))
                        count++
                        if (abs(g) > abs(worst)) { worst = g; at = "cadran de $n px, $deg°" }
                    }
                }
                out.append("  cadran de ${range.first} à ${range.last} px : $count mesures, pire écart ")
                    .append("%+.3f".format(worst)).append(" px, $at\n")
            }
        }
        for (n in intArrayOf(384, 602, 1024, 1216, 1251)) {
            val s = n / 260f
            out.append("cadran de $n px, à midi : 2013 ").append("%.3f".format(gap(r, s, 0f, r.secondPath(s, 0f, false))))
                .append(" px, 3.1 ").append("%.3f".format(gap(r, s, 0f, r.secondPath(s, 0f, true)))).append(" px\n")
        }
        out.append("durée ${SystemClock.uptimeMillis() - t0} ms\n")
        context.openFileOutput("trotteuse.txt", Context.MODE_PRIVATE).use { it.write(out.toString().toByteArray()) }
        out.lines().filter { it.isNotEmpty() }.forEach { Log.i(TAG, it) }

        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8); set(Calendar.SECOND, 0)
        }.timeInMillis
        for (side in intArrayOf(320, 640, 1280)) {
            val bmp = FlatClockRenderer(context).apply { style = ClockStyle.load(context) }.renderStill(now, side)
            write(context, "trotteuse_$side.png", bmp)
        }
        Log.i(TAG, "trotteuse : fini")
    }

    /**
     * Écart (px) entre le bout de la trotteuse et le bord du cercle intérieur, le pire sur la largeur de l'aiguille.
     * Aiguille de moins de 4 px de large : son pixel à moitié couvert fausse un rayon seul ; le bord est alors pris
     * sur la masse de toute sa largeur (somme en travers), qui ne dépend pas de sa place dans la grille de pixels.
     */
    private fun gap(r: FlatClockRenderer, s: Float, deg: Float, shape: Path): Double {
        val radius = FlatClockRenderer.INNER_R * s
        val half = s                                    // demi-largeur de la trotteuse (2 px CSS)
        val a = Math.toRadians(deg.toDouble())
        val dx = sin(a); val dy = -cos(a)               // de l'axe vers le bout
        val px = cos(a); val py = sin(a)                // en travers de l'aiguille
        val axis = 130.0 * s
        val tipX = axis + radius * dx; val tipY = axis + radius * dy
        val reach = half + 6.0
        val w = ((2 * (reach + 4)).toInt() + 4 + 7) / 8 * 8
        var rowBytes = w
        val ox = floor(tipX - w / 2.0); val oy = floor(tipY - w / 2.0)
        fun raster(draw: (Canvas) -> Unit): ByteArray {
            val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ALPHA_8)
            val c = Canvas(bmp)
            c.translate(-ox.toFloat(), -oy.toFloat())
            draw(c)
            rowBytes = bmp.rowBytes
            val buf = ByteArray(bmp.byteCount)
            bmp.copyPixelsToBuffer(ByteBuffer.wrap(buf))
            bmp.recycle()
            return buf
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val hand = raster { c -> c.rotate(deg, axis.toFloat(), axis.toFloat()); c.drawPath(shape, paint) }
        val disc = raster { c -> c.drawPath(r.innerCircle(s), paint) }
        fun alpha(buf: ByteArray, x: Double, y: Double): Double {
            val fx = x - ox - 0.5; val fy = y - oy - 0.5
            val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
            val tx = fx - x0; val ty = fy - y0
            fun at(i: Int, j: Int) = if (i in 0 until w && j in 0 until w) (buf[j * rowBytes + i].toInt() and 0xFF) / 255.0 else 0.0
            return (at(x0, y0) * (1 - tx) + at(x0 + 1, y0) * tx) * (1 - ty) +
                (at(x0, y0 + 1) * (1 - tx) + at(x0 + 1, y0 + 1) * tx) * ty
        }
        /** Position du bord le long du rayon décalé de u : début + somme de l'opacité rapportée à celle du dedans. */
        fun edgeAt(buf: ByteArray, u: Double): Double? {
            val step = 0.125
            val inside = alpha(buf, tipX - reach * dx + u * px, tipY - reach * dy + u * py)
            if (inside < 0.05) return null
            var sum = 0.0
            var t = -reach
            while (t < 6.0) {
                sum += alpha(buf, tipX + t * dx + u * px, tipY + t * dy + u * py) / inside * step
                t += step
            }
            return -reach + sum
        }
        // à 1,5 px au moins des flancs de l'aiguille, dont les pixels sont à demi couverts
        if (half < 2.0) {
            val band = half + 1.5
            /** Bord le long de l'axe : début + somme de la masse en travers, rapportée à celle du dedans (2 px). */
            fun edgeMass(buf: ByteArray): Double? {
                val step = 0.125
                fun mass(t: Double): Double {
                    var m = 0.0
                    var u = -band
                    while (u <= band + 1e-9) {
                        m += alpha(buf, tipX + t * dx + u * px, tipY + t * dy + u * py) * step
                        u += step
                    }
                    return m
                }
                var inside = 0.0
                for (i in 0..16) inside += mass(-reach + i * step) / 17
                if (inside < 0.05) return null
                var sum = 0.0
                var t = -reach
                while (t < 6.0) {
                    sum += mass(t) / inside * step
                    t += step
                }
                return -reach + sum
            }
            val e = edgeMass(hand) ?: return 0.0
            return (edgeMass(disc) ?: return 0.0) - e
        }
        val offsets = if (half < 2.0) listOf(0.0)
            else generateSequence(-(half - 1.5)) { it + 0.25 }.takeWhile { it <= half - 1.5 + 1e-9 }.toList()
        var worst = 0.0
        for (u in offsets) {
            val e = edgeAt(hand, u) ?: continue
            val g = (edgeAt(disc, u) ?: continue) - e
            if (abs(g) > abs(worst)) worst = g
        }
        return worst
    }

    private fun write(context: Context, name: String, bmp: Bitmap) {
        context.openFileOutput(name, Context.MODE_PRIVATE).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    private companion object {
        const val TAG = "FlatClockDebug"
        val handler = Handler(Looper.getMainLooper())
        var finger: (() -> Unit)? = null
    }
}
