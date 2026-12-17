package fr.julienweb.horloge

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.Toast
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.WallpaperPicker
import fr.julienweb.horloge.wallpaper.WallpaperSettingsActivity
import fr.julienweb.horloge.widget3d.Clock3dWidgetProvider

/**
 * Accueil de l'appli : l'horloge 3D (mêmes calques que le widget), le fond animé, les widgets.
 * Les raccourcis de l'icône (xml/shortcuts.xml) arrivent ici avec une action ACTION_*.
 */
class MainActivity : Activity() {

    private var layers: FlatClockRenderer.WidgetLayers? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<Button>(R.id.set_wallpaper).setOnClickListener { WallpaperPicker.open(this) }
        findViewById<Button>(R.id.open_wallpaper).setOnClickListener {
            startActivity(Intent(this, WallpaperSettingsActivity::class.java))
        }
        findViewById<Button>(R.id.add_widget3d).setOnClickListener { requestPin(Clock3dWidgetProvider::class.java) }
        findViewById<Button>(R.id.add_widget).setOnClickListener { requestPin(ClockWidgetProvider::class.java) }
        renderClock()
        if (savedInstanceState == null) handleShortcut(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcut(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        layers?.let { it.body.recycle(); it.reflet.recycle() }
        layers = null
    }

    private fun handleShortcut(intent: Intent?) {
        when (intent?.action) {
            ACTION_WALLPAPER -> WallpaperPicker.open(this)
            ACTION_PHOTO -> startActivity(Intent(this, WallpaperSettingsActivity::class.java))
            ACTION_WIDGET3D -> requestPin(Clock3dWidgetProvider::class.java)
        }
    }

    /** Écusson et verre rendus hors du fil principal (~0,3 s à 1280 px), aiguilles par l'AnalogClock du layout. */
    private fun renderClock() {
        Thread {
            val l = FlatClockRenderer(this).renderWidget(System.currentTimeMillis())
            if (isDebuggable()) dumpLayers(l)
            runOnUiThread {
                if (isDestroyed) { l.body.recycle(); l.reflet.recycle(); return@runOnUiThread }
                layers = l
                findViewById<ImageView>(R.id.body3d).setImageBitmap(l.body)
                findViewById<ImageView>(R.id.reflet3d).setImageBitmap(l.reflet)
            }
        }.start()
    }

    private fun isDebuggable() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Build debug : calques en PNG dans files/, pour l'icône (tools/gen-icon.py, via adb run-as). */
    private fun dumpLayers(l: FlatClockRenderer.WidgetLayers) {
        runCatching {
            openFileOutput("layer_body.png", MODE_PRIVATE).use { l.body.compress(Bitmap.CompressFormat.PNG, 100, it) }
            openFileOutput("layer_reflet.png", MODE_PRIVATE).use { l.reflet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { Log.w(TAG, "calques non écrits", it) }
    }

    private fun requestPin(cls: Class<*>) {
        val manager = getSystemService(AppWidgetManager::class.java)
        val provider = ComponentName(this, cls)
        val asked = manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(provider, null, null)
        if (!asked) {
            Toast.makeText(this, R.string.pin_unsupported, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val TAG = "FlatClockMain"
        const val ACTION_WALLPAPER = "fr.julienweb.horloge.action.WALLPAPER"
        const val ACTION_PHOTO = "fr.julienweb.horloge.action.PHOTO"
        const val ACTION_WIDGET3D = "fr.julienweb.horloge.action.WIDGET3D"
    }
}
