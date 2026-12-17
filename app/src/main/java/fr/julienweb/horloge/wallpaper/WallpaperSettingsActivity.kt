package fr.julienweb.horloge.wallpaper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import fr.julienweb.horloge.R
import fr.julienweb.horloge.wallpaper.FlatClockWallpaperService.Companion as W
import kotlin.math.max

/** Réglages du fond d'écran : photo (Photo Picker, sans permission), taille, hauteur, pose. */
class WallpaperSettingsActivity : Activity() {

    private val prefs by lazy { getSharedPreferences(W.PREFS, Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_wallpaper_settings)

        findViewById<Button>(R.id.pick_photo).setOnClickListener { pickPhoto() }
        findViewById<Button>(R.id.clear_photo).setOnClickListener {
            deleteFile(W.PHOTO_FILE)
            prefs.edit().putLong(W.KEY_PHOTO, 0L).apply()
            Toast.makeText(this, R.string.photo_cleared, Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.set_wallpaper).setOnClickListener { WallpaperPicker.open(this) }

        bindSlider(R.id.size_bar, R.id.size_label, R.string.size_label, W.KEY_SIZE, W.DEFAULT_SIZE, 30, 95)
        bindSlider(R.id.pos_bar, R.id.pos_label, R.string.pos_label, W.KEY_POS, W.DEFAULT_POS, 20, 80)
    }

    private fun bindSlider(barId: Int, labelId: Int, textId: Int, key: String, def: Int, min: Int, maxV: Int) {
        val bar = findViewById<SeekBar>(barId)
        val label = findViewById<TextView>(labelId)
        bar.min = min
        bar.max = maxV
        bar.progress = prefs.getInt(key, def)
        label.text = getString(textId, bar.progress)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                label.text = getString(textId, v)
                if (fromUser) prefs.edit().putInt(key, v).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
    }

    private fun pickPhoto() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, REQ_PHOTO)
    }

    @Deprecated("Activity sans AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_PHOTO || resultCode != RESULT_OK || uri == null) return
        Thread { savePhoto(uri) }.start()
    }

    /** Copie la photo, déjà tournée selon l'EXIF par ImageDecoder, réduite à la taille de l'écran. */
    private fun savePhoto(uri: Uri) {
        val ok = runCatching {
            val screen = resources.displayMetrics.let { max(it.widthPixels, it.heightPixels) }
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                var sample = 1
                while (longest / (sample * 2) >= screen) sample *= 2
                d.setTargetSampleSize(sample)
            }
            val tmp = getFileStreamPath(W.PHOTO_FILE + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bmp.recycle()
            check(tmp.renameTo(getFileStreamPath(W.PHOTO_FILE)))
            prefs.edit().putLong(W.KEY_PHOTO, System.currentTimeMillis()).apply()
        }.isSuccess
        runOnUiThread {
            Toast.makeText(this, if (ok) R.string.photo_saved else R.string.photo_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val REQ_PHOTO = 1
    }
}
