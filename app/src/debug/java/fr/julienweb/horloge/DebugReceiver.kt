package fr.julienweb.horloge

import android.app.Activity
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import java.util.Calendar
import kotlin.concurrent.thread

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
            "leve" -> lift()
            "haut" -> DebugInit.current?.get()?.let { a ->
                val px = intent.getIntExtra("v", 0) * a.resources.displayMetrics.density
                a.findViewById<ScrollView>(R.id.panel).scrollTo(0, px.toInt())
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
