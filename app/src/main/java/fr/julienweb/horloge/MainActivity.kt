package fr.julienweb.horloge

import android.app.Activity
import android.content.ActivityNotFoundException
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import fr.julienweb.horloge.settings.ClockFontSpan
import fr.julienweb.horloge.settings.ClockPreviewView
import fr.julienweb.horloge.settings.PhoneWallpapers
import fr.julienweb.horloge.settings.SwatchDrawable
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.WallpaperPicker
import fr.julienweb.horloge.widget3d.Clock3dWidgetProvider
import fr.julienweb.horloge.widget3d.MenuZoneWidgetProvider
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Les réglages, et tout ce que fait l'appli : la montre en direct en haut, les 5 modèles, les 7 réglages de la montre
 * (fond animé et widget), les 4 du fond animé, et en bas les deux boutons qui posent le fond et le widget.
 *
 * Ouverte par l'icône, par le menu du widget « Horloge 3D », par la roue dentée de l'aperçu système du fond animé
 * et par les raccourcis de l'icône (xml/shortcuts.xml, actions ACTION_*).
 *
 * Un réglage est enregistré dès qu'il est choisi, ou quand on lâche son curseur : le fond animé le lit à sa prochaine
 * image, le widget est redessiné une fois, une demi-seconde après le dernier changement.
 */
class MainActivity : Activity() {

    private val prefs by lazy { ClockPrefs.of(this) }
    /** État de l'écran des réglages seul, à part : le fond animé n'a pas à se relire quand il change. */
    private val ui by lazy { getSharedPreferences("reglages", MODE_PRIVATE) }
    /** Écran dont on règle la place et la taille ; l'aperçu le montre. */
    private var editing = Screen.LOCK
    private val preview by lazy { findViewById<ClockPreviewView>(R.id.preview) }
    private val background = Executors.newSingleThreadExecutor()
    /** Vignettes des fonds du téléphone : à part, pour ne pas retarder le fond de l'aperçu. */
    private val thumbs = Executors.newSingleThreadExecutor()

    private var style = Preset.Y2013.style
    /** Couleur du cadran en teinte, saturation, luminosité : gardée à part, un gris n'a plus de teinte à relire. */
    private val hsv = FloatArray(3)
    private var otherOpen = false

    /** Remettent chaque contrôle en accord avec [style] et les préférences. */
    private val refreshers = mutableListOf<() -> Unit>()
    /** Enregistrent un curseur encore tenu quand l'écran se ferme. */
    private val pending = mutableMapOf<Int, () -> Unit>()
    private var shownPhoto = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        style = ClockStyle.load(prefs)
        editing = Screen.entries.firstOrNull { it.id == ui.getString("ecran", null) } ?: Screen.LOCK
        setContentView(R.layout.activity_main)
        fitSystemBars()
        bindPresets()
        bindDial()
        bindWatch()
        bindWallpaper()
        findViewById<Button>(R.id.set_wallpaper).setOnClickListener { WallpaperPicker.open(this) }
        findViewById<Button>(R.id.add_widget3d).setOnClickListener { requestPin(Clock3dWidgetProvider::class.java) }
        findViewById<Button>(R.id.add_widget).setOnClickListener { requestPin(ClockWidgetProvider::class.java) }
        findViewById<Button>(R.id.add_menu_zone).setOnClickListener { requestPin(MenuZoneWidgetProvider::class.java) }
        findViewById<View>(R.id.privacy).setOnClickListener { openPrivacy() }
        otherOpen = isOtherDial()
        if (savedInstanceState == null) handleShortcut(intent)
    }

    /**
     * Règles de confidentialité en ligne : Google Play exige d'y mener depuis l'appli. Le navigateur ouvre la page,
     * l'appli reste sans permission Internet.
     */
    private fun openPrivacy() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.privacy_url))))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Bord à bord, imposé dès `targetSdk 36` (Android 16 ignore `windowOptOutEdgeToEdgeEnforcement`) : la fenêtre
     * passe sous la barre d'état et la barre de navigation. Le contenu s'en écarte ; son fond (`ground`) reste dessous,
     * comme l'ancienne couleur des barres.
     */
    private fun fitSystemBars() {
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcut(intent)
    }

    override fun onResume() {
        super.onResume()
        showSpot()
        preview.motion = prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION)
        show(ClockStyle.load(prefs))
        loadPhoto()
        preview.start()
    }

    override fun onPause() {
        pending.values.toList().forEach { it() }
        pending.clear()
        preview.stop()
        super.onPause()
    }

    override fun onStop() {
        Clock3dWidgetProvider.flush()
        super.onStop()
    }

    override fun onDestroy() {
        background.shutdown()
        thumbs.shutdownNow()
        super.onDestroy()
    }

    private fun handleShortcut(intent: Intent?) {
        when (intent?.action) {
            ACTION_WALLPAPER -> WallpaperPicker.open(this)
            ACTION_WIDGET3D -> requestPin(Clock3dWidgetProvider::class.java)
            ACTION_PHOTO -> {
                val scroll = findViewById<ScrollView>(R.id.panel)
                scroll.post { scroll.scrollTo(0, findViewById<View>(R.id.section_wallpaper).top) }
            }
        }
    }

    // ------------------------------------------------------------------ état

    /** Montre un réglage sans l'enregistrer (curseur tenu). */
    private fun show(s: ClockStyle) {
        style = s
        preview.style = s
        refreshers.forEach { it() }
    }

    /** Choisit un réglage : montré, enregistré, et reporté sur le widget. */
    private fun choose(s: ClockStyle) {
        show(s)
        s.save(prefs)
        Clock3dWidgetProvider.refreshSoon(this)
    }

    private fun setDial(color: Int) = style.copy(dial = color).readable()

    private fun isOtherDial() = ClockStyle.DIALS.none { it.second == style.dial }

    // ------------------------------------------------------------------ modèles

    private fun bindPresets() {
        val group = findViewById<RadioGroup>(R.id.presets)
        val hint = findViewById<TextView>(R.id.preset_hint)
        val tiles = Preset.entries.mapIndexed { i, preset ->
            (group.getChildAt(i) as RadioButton).apply {
                setText(preset.label)
                tag = "modele:${preset.id}"
                setOnClickListener {
                    choose(preset.style)
                    otherOpen = false
                    refreshers.forEach { it() }
                }
            }
        }
        refreshers += {
            val active = style.preset
            if (active == null) group.clearCheck() else group.check(tiles[active.ordinal].id)
            hint.setText(if (active == null) R.string.preset_custom else R.string.preset_hint)
        }
        // Vignettes dessinées par le vrai moteur, à 10 h 08 (pose des horlogers), hors du fil principal.
        val side = resources.getDimensionPixelSize(R.dimen.preset_thumb)
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8); set(Calendar.SECOND, 37)
        }.timeInMillis
        for ((i, preset) in Preset.entries.withIndex()) background.execute {
            val bmp = FlatClockRenderer(this).apply { style = preset.style }.renderStill(now, side)
            runOnUiThread {
                val d = BitmapDrawable(resources, bmp)
                tiles[i].setCompoundDrawablesWithIntrinsicBounds(null, d, null, null)
            }
        }
    }

    // ------------------------------------------------------------------ montre

    private fun bindWatch() {
        val ink = segment(R.id.ink, Ink.entries, Ink::id, { it.ink }) { copy(ink = it) }
        segment(R.id.second, SecondHand.entries, SecondHand::id, { it.second }) { copy(second = it) }
        val font = segment(R.id.font, ClockFont.entries, ClockFont::id, { it.font }) { copy(font = it) }
        segment(R.id.digits, Digits.entries, Digits::id, { it.digits }) { copy(digits = it) }

        // Une encre qui se confondrait avec le cadran n'est pas proposée.
        val note = findViewById<TextView>(R.id.ink_note)
        refreshers += {
            Ink.entries.forEachIndexed { i, v -> ink.getChildAt(i).isEnabled = style.accepts(v) }
            note.text = when {
                !style.accepts(Ink.WHITE) -> getString(R.string.ink_white_hidden)
                !style.accepts(Ink.BLACK) -> getString(R.string.ink_black_hidden)
                else -> ""
            }
        }

        // Chaque police se présente avec ses propres chiffres.
        val names = resources.getStringArray(R.array.font_names)
        val sample = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, resources.displayMetrics)
        ClockFont.entries.forEachIndexed { i, f ->
            val text = SpannableString(getString(R.string.font_sample) + "\n" + names[i])
            text.setSpan(
                ClockFontSpan(this, f, sample), 0, text.indexOf('\n'), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            (font.getChildAt(i) as RadioButton).text = text
        }

        val date = findViewById<Switch>(R.id.date)
        date.setOnClickListener { choose(style.copy(date = date.isChecked)) }
        refreshers += { date.isChecked = style.date }

        slider(
            R.id.glass_bar, R.id.glass_value, R.string.label_glass, 0..100, get = { style.glass }, text = ::percent,
            live = { show(style.copy(glass = it)) }, commit = { choose(style.copy(glass = it)) },
        )
    }

    /** Un choix parmi quelques-uns, en boutons accolés ; les libellés sont dans la mise en page, dans l'ordre de [values]. */
    private fun <T> segment(
        groupId: Int, values: List<T>, id: (T) -> String, get: (ClockStyle) -> T, set: ClockStyle.(T) -> ClockStyle,
    ): RadioGroup {
        val group = findViewById<RadioGroup>(groupId)
        values.forEachIndexed { i, v ->
            group.getChildAt(i).apply {
                tag = "${resources.getResourceEntryName(groupId)}:${id(v)}"
                setOnClickListener { choose(style.set(v)) }
            }
        }
        refreshers += { group.check(group.getChildAt(values.indexOf(get(style))).id) }
        return group
    }

    // ------------------------------------------------------------------ couleur du cadran

    private fun bindDial() {
        val rows = listOf(findViewById<LinearLayout>(R.id.dial_row1), findViewById<LinearLayout>(R.id.dial_row2))
        val value = findViewById<TextView>(R.id.dial_value)
        val density = resources.displayMetrics.density
        val height = resources.getDimensionPixelSize(R.dimen.touch)
        val swatches = ClockStyle.DIALS.mapIndexed { i, (name, color) ->
            RadioButton(this).apply {
                contentDescription = getString(name)
                tooltipText = getString(name)
                buttonDrawable = null
                background = SwatchDrawable(color, getColor(R.color.hairline), getColor(R.color.brand), density)
                tag = "cadran:${getString(name)}"
                setOnClickListener {
                    otherOpen = false
                    choose(setDial(color))
                }
                // 6 pastilles, puis 4 et « Autre », qui en vaut deux.
                val row = rows[i / 6]
                row.addView(this, i % 6, LinearLayout.LayoutParams(0, height, 1f))
            }
        }
        val other = findViewById<RadioButton>(R.id.dial_other)
        val panel = findViewById<View>(R.id.dial_hsv)
        other.setOnClickListener {
            otherOpen = !otherOpen
            refreshers.forEach { it() }
        }
        refreshers += {
            swatches.forEachIndexed { i, s -> s.isChecked = ClockStyle.DIALS[i].second == style.dial }
            other.isChecked = isOtherDial()
            panel.visibility = if (otherOpen) View.VISIBLE else View.GONE
            value.text = ClockStyle.DIALS.firstOrNull { it.second == style.dial }?.let { getString(it.first) }
                ?: "#%06X".format(style.dial and 0xFFFFFF)
            // Relit la couleur seulement si elle vient d'ailleurs (modèle, pastille).
            if (Color.HSVToColor(hsv) != style.dial) Color.colorToHSV(style.dial, hsv)
            tint(R.id.sat_bar, Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2])), Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2])))
            tint(R.id.val_bar, Color.BLACK, Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f)))
        }
        tint(R.id.hue_bar, *IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360, 0.85f, 0.85f)) })

        fun axis(bar: Int, label: Int, range: IntRange, i: Int, unit: Float) = slider(
            bar, 0, label, range, get = { (hsv[i] * unit).roundToInt() }, text = { it.toString() },
            live = { hsv[i] = it / unit; show(setDial(Color.HSVToColor(hsv))) },
            commit = { hsv[i] = it / unit; choose(setDial(Color.HSVToColor(hsv))) },
        )
        axis(R.id.hue_bar, R.string.label_hue, 0..359, 0, 1f)
        axis(R.id.sat_bar, R.string.label_sat, 0..100, 1, 100f)
        axis(R.id.val_bar, R.string.label_val, 4..100, 2, 100f)
    }

    /** Piste d'un curseur de couleur : ce qu'on obtient à chaque endroit. */
    private fun tint(barId: Int, vararg colors: Int) {
        val bar = findViewById<SeekBar>(barId)
        val track = bar.progressDrawable as? GradientDrawable ?: GradientDrawable().also {
            it.orientation = GradientDrawable.Orientation.LEFT_RIGHT
            it.cornerRadius = 6 * resources.displayMetrics.density
            bar.progressDrawable = it
        }
        track.colors = colors
    }

    // ------------------------------------------------------------------ fond animé

    private fun bindWallpaper() {
        findViewById<Button>(R.id.pick_photo).setOnClickListener { pickPhoto() }
        val clear = findViewById<Button>(R.id.clear_photo)
        clear.setOnClickListener {
            deleteFile(ClockPrefs.PHOTO_FILE)
            prefs.edit().putLong(ClockPrefs.KEY_PHOTO, 0L).apply()
            ui.edit().remove(KEY_PHONE_WALL).apply()
            loadPhoto()
            refreshers.forEach { it() }
        }
        refreshers += { clear.isEnabled = getFileStreamPath(ClockPrefs.PHOTO_FILE).exists() }
        bindPhoneWalls()

        // Écran réglé : place et taille sont propres au verrouillage et à l'accueil.
        val screens = findViewById<RadioGroup>(R.id.screen)
        Screen.entries.forEachIndexed { i, s ->
            screens.getChildAt(i).apply {
                tag = "ecran:${s.id}"
                setOnClickListener {
                    editing = s
                    ui.edit().putString("ecran", s.id).apply()
                    showSpot()
                    refreshers.forEach { it() }
                    preview.glimpse()
                }
            }
        }
        refreshers += { screens.check(screens.getChildAt(Screen.entries.indexOf(editing)).id) }

        // Emplacements tout faits, curseurs, ou montre déplacée du doigt dans l'aperçu : trois façons, mêmes préférences.
        val places = findViewById<RadioGroup>(R.id.placement)
        fun place(size: Int, x: Int, y: Int) {
            preview.size = size
            preview.posX = x
            preview.posY = y
            Spot(size, x, y).save(prefs, editing)
            refreshers.forEach { it() }
        }
        Placement.entries.forEachIndexed { i, p ->
            places.getChildAt(i).apply {
                tag = "emplacement:${p.id}"
                setOnClickListener {
                    place(p.size, p.x, p.y)
                    preview.glimpse()
                }
            }
        }
        refreshers += {
            val now = Placement.entries.indexOfFirst {
                it.size == preview.size && it.x == preview.posX && it.y == preview.posY
            }
            if (now < 0) places.clearCheck() else places.check(places.getChildAt(now).id)
        }
        preview.onMoved = { x, y -> place(preview.size, x, y) }

        fun bar(bar: Int, value: Int, label: Int, range: IntRange, get: () -> Int, put: (Int) -> Unit,
                text: (Int) -> String, live: (Int) -> Unit, hold: (Boolean) -> Unit) = slider(
            bar, value, label, range, get = get, text = text,
            live = live,
            commit = { live(it); put(it); refreshers.forEach { r -> r() } },
            hold = hold,
        )
        fun spot() = Spot.load(prefs, editing)
        bar(R.id.size_bar, R.id.size_value, R.string.label_size, 30..95, { spot().size },
            { spot().copy(size = it).save(prefs, editing) }, ::percent, { preview.size = it }, preview::showScreen)
        bar(R.id.pos_x_bar, R.id.pos_x_value, R.string.label_pos_x, ClockPreviewView.RANGE, { spot().x },
            { spot().copy(x = it).save(prefs, editing) }, ::percent, { preview.posX = it }, preview::showScreen)
        bar(R.id.pos_bar, R.id.pos_value, R.string.label_pos_y, ClockPreviewView.RANGE, { spot().y },
            { spot().copy(y = it).save(prefs, editing) }, ::percent, { preview.posY = it }, preview::showScreen)
        bar(R.id.motion_bar, R.id.motion_value, R.string.label_motion, 0..200,
            { prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION) },
            { prefs.edit().putInt(ClockPrefs.KEY_MOTION, it).apply() },
            { if (it == 0) getString(R.string.motion_none) else percent(it) },
            { preview.motion = it }, preview::showMotion)
    }

    /** L'aperçu prend la place et la taille de l'écran réglé. */
    private fun showSpot() {
        val s = Spot.load(prefs, editing)
        preview.size = s.size
        preview.posX = s.x
        preview.posY = s.y
    }

    private fun percent(v: Int) = getString(R.string.percent, v)

    /**
     * Un curseur : [live] à chaque cran, [commit] quand on le lâche (ou au clavier, cran par cran), [hold] quand on le
     * prend puis le lâche.
     */
    private fun slider(
        barId: Int, valueId: Int, label: Int, range: IntRange, get: () -> Int, text: (Int) -> String,
        live: (Int) -> Unit, commit: (Int) -> Unit, hold: (Boolean) -> Unit = {},
    ) {
        val bar = findViewById<SeekBar>(barId)
        val value = if (valueId == 0) null else findViewById<TextView>(valueId)
        var held = false
        bar.min = range.first
        bar.max = range.last
        bar.contentDescription = getString(label)
        fun describe(v: Int) {
            value?.text = text(v)
            bar.stateDescription = text(v)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                if (!fromUser) return
                describe(v)
                if (held) live(v) else commit(v)
            }
            override fun onStartTrackingTouch(s: SeekBar) {
                held = true
                pending[barId] = { onStopTrackingTouch(s) }
                hold(true)
            }
            override fun onStopTrackingTouch(s: SeekBar) {
                if (!held) return
                held = false
                pending.remove(barId)
                commit(s.progress)
                hold(false)
            }
        })
        refreshers += {
            if (!held) {
                bar.progress = get()
                describe(bar.progress)
            }
        }
    }

    /** Fond de l'aperçu, relu seulement s'il a changé. */
    private fun loadPhoto() {
        val stamp = prefs.getLong(ClockPrefs.KEY_PHOTO, 0L)
        if (stamp == shownPhoto) return
        shownPhoto = stamp
        val file = getFileStreamPath(ClockPrefs.PHOTO_FILE)
        val density = resources.displayMetrics.density
        background.execute {
            val bmp = FlatClockRenderer.loadBackground(file, preview.screenWidth, preview.screenHeight, density)
            runOnUiThread { if (isDestroyed) bmp.recycle() else preview.setPhoto(bmp) }
        }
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
        background.execute { savePhoto(uri) }
    }

    /** Copie la photo, déjà tournée selon l'EXIF par ImageDecoder, réduite à la taille de l'écran. */
    private fun savePhoto(uri: Uri) = saveBackground(null) { screen ->
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            var sample = 1
            while (longest / (sample * 2) >= screen) sample *= 2
            d.setTargetSampleSize(sample)
        }
    }

    /**
     * Enregistre l'image de fond, que [decode] lit à au moins [screen] px de grand côté ; [phoneWall] retient quel fond
     * du téléphone c'est (null pour une photo).
     */
    private fun saveBackground(phoneWall: String?, decode: (screen: Int) -> Bitmap) {
        val ok = runCatching {
            val bmp = decode(max(preview.screenWidth, preview.screenHeight))
            val tmp = getFileStreamPath(ClockPrefs.PHOTO_FILE + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bmp.recycle()
            check(tmp.renameTo(getFileStreamPath(ClockPrefs.PHOTO_FILE)))
            prefs.edit().putLong(ClockPrefs.KEY_PHOTO, System.currentTimeMillis()).apply()
            ui.edit().putString(KEY_PHONE_WALL, phoneWall).apply()
        }.isSuccess
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (ok) loadPhoto() else Toast.makeText(this, R.string.photo_failed, Toast.LENGTH_SHORT).show()
            refreshers.forEach { it() }
        }
    }

    /**
     * Fonds livrés avec le téléphone ([PhoneWallpapers]) : une vignette par fond, au format de l'écran ; un toucher la
     * prend comme image de fond. Rangée cachée quand le téléphone n'en laisse lire aucun.
     */
    private fun bindPhoneWalls() {
        val row = findViewById<LinearLayout>(R.id.phone_walls)
        val d = resources.displayMetrics.density
        val w = (64 * d).roundToInt()
        val h = (w * preview.screenHeight.toFloat() / preview.screenWidth.coerceAtLeast(1)).roundToInt()
        val tiles = ArrayList<Pair<String, ImageView>>()
        fun mark() {
            val now = ui.getString(KEY_PHONE_WALL, null)
            tiles.forEach { (key, tile) ->
                tile.foreground = if (key != now) null else GradientDrawable().apply {
                    setStroke((3 * d).roundToInt(), getColor(R.color.brand))
                    cornerRadius = 12 * d
                }
            }
        }
        refreshers += ::mark
        thumbs.execute {
            val items = PhoneWallpapers.list(this)
            items.forEachIndexed { i, item ->
                if (isDestroyed) return@execute
                val bmp = PhoneWallpapers.thumbnail(this, item, w, h) ?: return@forEachIndexed
                val key = item.key
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    val tile = ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundResource(R.drawable.phone_wall_tile)
                        clipToOutline = true
                        contentDescription = getString(R.string.phone_wall_item, i + 1)
                        tag = "fond-tel:${i + 1}"
                        setOnClickListener {
                            this@MainActivity.background.execute {
                                saveBackground(key) { screen ->
                                    checkNotNull(PhoneWallpapers.full(this@MainActivity, item, screen))
                                }
                            }
                        }
                    }
                    row.addView(tile, LinearLayout.LayoutParams(w, h).apply {
                        if (row.childCount > 0) marginStart = (8 * d).roundToInt()
                    })
                    tiles += key to tile
                    findViewById<View>(R.id.phone_walls_note).visibility = View.VISIBLE
                    findViewById<View>(R.id.phone_walls_scroll).visibility = View.VISIBLE
                    mark()
                }
            }
        }
    }

    // ------------------------------------------------------------------ widgets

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
        private const val REQ_PHOTO = 1
        /** Dans les préférences de l'écran : fond du téléphone pris comme image (`PhoneWallpapers.Item.key`). */
        private const val KEY_PHONE_WALL = "fond_tel"
        const val ACTION_WALLPAPER = "fr.julienweb.horloge.action.WALLPAPER"
        const val ACTION_PHOTO = "fr.julienweb.horloge.action.PHOTO"
        const val ACTION_WIDGET3D = "fr.julienweb.horloge.action.WIDGET3D"
    }
}
