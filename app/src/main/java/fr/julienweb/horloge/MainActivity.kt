package fr.julienweb.horloge

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.appwidget.AppWidgetManager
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
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import fr.julienweb.horloge.settings.ClockFontSpan
import fr.julienweb.horloge.settings.ClockPreviewView
import fr.julienweb.horloge.settings.MyWatches
import fr.julienweb.horloge.settings.PhoneWallpapers
import fr.julienweb.horloge.settings.SavedWatch
import fr.julienweb.horloge.settings.SwatchDrawable
import fr.julienweb.horloge.wallpaper.FlatClockRenderer
import fr.julienweb.horloge.wallpaper.WallpaperPicker
import fr.julienweb.horloge.widget3d.Clock3dWidgetProvider
import fr.julienweb.horloge.widget3d.MenuZoneWidgetProvider
import fr.julienweb.horloge.widget3d.PhoneClock
import fr.julienweb.horloge.widget3d.PlacedWidgets
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Les réglages, et tout ce que fait l'appli : la montre en direct en haut, les 6 modèles, les 11 réglages de la montre,
 * les 4 du fond animé, et en bas les deux boutons qui posent le fond et le widget.
 *
 * Dès qu'un widget de modèle est posé, une rangée « Montre à régler » choisit laquelle : celle du fond animé, ou celle
 * d'un widget ([PlacedWidgets]). Pour un widget, seuls les réglages de la montre restent à l'écran.
 *
 * Ouverte par l'icône, par le menu d'un widget ou son appui long (qui disent lequel), par la roue dentée de l'aperçu
 * système du fond animé et par les raccourcis de l'icône (xml/shortcuts.xml, actions ACTION_*).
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
    /** Montre réglée : celle du fond animé ([PlacedWidgets.MAIN]) ou le numéro d'un widget de modèle posé. */
    private var target = PlacedWidgets.MAIN
    private var placed = emptyList<Pair<Int, Preset>>()
    private val preview by lazy { findViewById<ClockPreviewView>(R.id.preview) }
    private val background = Executors.newSingleThreadExecutor()
    /** Vignettes des fonds du téléphone : à part, pour ne pas retarder le fond de l'aperçu. */
    private val thumbs = Executors.newSingleThreadExecutor()

    private var style = ClockStyle.ORIGINAL_2013
    /** Couleur du cadran en teinte, saturation, luminosité : gardée à part, un gris n'a plus de teinte à relire. */
    private val hsv = FloatArray(3)
    private var otherOpen = false
    /** « Mes montres », et la dernière choisie ou enregistrée (deux peuvent avoir les mêmes réglages). */
    private var mine = emptyList<SavedWatch>()
    private var picked: String? = null // "" : un modèle de l'appli
    private val mineTiles = mutableListOf<RadioButton>()
    private var dialog: AlertDialog? = null

    /** Remettent chaque contrôle en accord avec [style] et les préférences. */
    private val refreshers = mutableListOf<() -> Unit>()
    /** Enregistrent un curseur encore tenu quand l'écran se ferme. */
    private val pending = mutableMapOf<Int, () -> Unit>()
    /** Image montrée dans l'aperçu (nom et date du fichier, "" = fond par défaut) ; null : rien encore. */
    private var shownPhoto: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        placed = PlacedWidgets.list(this)
        target = savedInstanceState?.getInt(STATE_TARGET) ?: targetOf(intent) ?: PlacedWidgets.MAIN
        style = loadTarget()
        editing = Screen.entries.firstOrNull { it.id == ui.getString("ecran", null) } ?: Screen.LOCK
        setContentView(R.layout.activity_main)
        fitSystemBars()
        mine = MyWatches.load(this)
        bindPresets()
        bindDial()
        bindWatch()
        bindWallpaper()
        findViewById<Button>(R.id.set_wallpaper).setOnClickListener { WallpaperPicker.open(this) }
        findViewById<Button>(R.id.add_widget3d).setOnClickListener { requestPin(Clock3dWidgetProvider::class.java) }
        findViewById<Button>(R.id.add_menu_zone).setOnClickListener { requestPin(MenuZoneWidgetProvider::class.java) }
        for (id in intArrayOf(R.id.guide, R.id.guide_again)) {
            findViewById<View>(id).setOnClickListener { startActivity(Intent(this, GuideActivity::class.java)) }
        }
        bindAbout()
        bindHeader()
        fitWords(findViewById(R.id.panel))
        bindMine() // après fitWords : un nom libre passe sur deux lignes au lieu de rapetisser
        otherOpen = isOtherDial()
        answerLauncher(intent)
        if (savedInstanceState == null) handleShortcut(intent)
    }

    /**
     * En-tête : nom de l'appli, puis version et date de construction, « JulienWeb.fr » en lien (souligné, couleur des
     * liens). Tout l'en-tête se touche et ouvre le site.
     */
    private fun bindHeader() {
        val site = getString(R.string.site_name)
        val text = getString(R.string.app_version, BuildConfig.VERSION_NAME, BuildConfig.BUILD_DATE, site)
        val start = text.lastIndexOf(site)
        findViewById<TextView>(R.id.app_version).text = SpannableString(text).apply {
            if (start >= 0) {
                val end = start + site.length
                setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(getColor(R.color.ui_link)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        findViewById<View>(R.id.header).apply {
            contentDescription = getString(R.string.header_desc, BuildConfig.VERSION_NAME, BuildConfig.BUILD_DATE)
            // L'article Flat Clock 3D, pas l'accueil du site.
            setOnClickListener { openUrl(R.string.product_url) }
        }
    }

    /**
     * À propos : avis (formulaire de la page de l'appli), note sur Google Play, partage, confidentialité, code source. L'adresse
     * de l'avis est la même pour tous : rien de personnel, seulement les `utm_` qui comptent les visites venues de l'appli.
     */
    private fun bindAbout() {
        findViewById<View>(R.id.feedback).setOnClickListener {
            openUri(getString(R.string.product_url) + "?utm_source=flat-clock-3d&utm_medium=app&utm_campaign=avis#avis")
        }
        findViewById<View>(R.id.rate).setOnClickListener {
            // Google Play nommé : sans lui, HyperOS propose aussi GetApps (Xiaomi). Absent → la page web de Play.
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
                    .setPackage("com.android.vending"))
            } catch (_: ActivityNotFoundException) {
                openUri("https://play.google.com/store/apps/details?id=$packageName")
            }
        }
        findViewById<View>(R.id.share).setOnClickListener {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, getString(R.string.share_text, getString(R.string.product_url)))
            startActivity(Intent.createChooser(send, null))
        }
        findViewById<View>(R.id.privacy).setOnClickListener { openUrl(R.string.privacy_url) }
        findViewById<View>(R.id.source).setOnClickListener { openUrl(R.string.source_url) }
    }

    /**
     * Pages en ligne (règles de confidentialité, exigées par Google Play ; article Flat Clock 3D, page de l'appli ; dépôt
     * GitHub) : le navigateur les ouvre, l'appli reste sans permission Internet.
     */
    private fun openUrl(url: Int) = openUri(getString(url))

    private fun openUri(uri: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        targetOf(intent)?.let { setTarget(it) }
        answerLauncher(intent)
        handleShortcut(intent)
    }

    override fun onResume() {
        super.onResume()
        showSpot()
        preview.motion = prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION)
        showTargets()
        showClocks()
        // Enregistrée depuis les réglages ouverts par le tutoriel : cet écran-ci ne doit pas l'effacer en écrivant sa liste.
        val known = MyWatches.load(this)
        if (known != mine) {
            mine = known
            showMine()
        }
        show(loadTarget())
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TARGET, target)
    }

    override fun onDestroy() {
        dialog?.dismiss()
        background.shutdown()
        thumbs.shutdownNow()
        super.onDestroy()
    }

    private fun handleShortcut(intent: Intent?) {
        when (intent?.action) {
            ACTION_WALLPAPER -> WallpaperPicker.open(this)
            ACTION_WIDGET3D -> requestPin(Clock3dWidgetProvider::class.java)
            ACTION_PHOTO -> reveal(R.id.wallpaper_group)
            ACTION_MODELS -> reveal(R.id.presets_card)
        }
    }

    /** Amène une partie du panneau en haut, et TalkBack sur son titre. Si la page a changé (retour d'un widget au fond animé), après sa mise en place. */
    private fun reveal(id: Int) {
        val scroll = findViewById<ScrollView>(R.id.panel)
        val part = findViewById<ViewGroup>(id)
        fun go() {
            scroll.scrollTo(0, part.top)
            part.getChildAt(0).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
        scroll.post {
            if (!scroll.isLayoutRequested) go()
            else scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    v.removeOnLayoutChangeListener(this)
                    v.post { go() }
                }
            })
        }
    }

    // ------------------------------------------------------------------ état

    /** Montre un réglage sans l'enregistrer (curseur tenu). */
    private fun show(s: ClockStyle) {
        style = s
        preview.style = s
        refreshers.forEach { it() }
    }

    /** Réglage en cours : montré, même si la montre est masquée sur l'écran réglé. */
    private fun tryOut(s: ClockStyle) {
        show(s)
        preview.peek()
    }

    /** Choisit un réglage : montré, enregistré, et reporté sur le widget. */
    private fun choose(s: ClockStyle) {
        tryOut(s)
        if (target == PlacedWidgets.MAIN) s.save(prefs) else PlacedWidgets.save(this, target, s)
        Clock3dWidgetProvider.refreshSoon(this, target)
    }

    // ------------------------------------------------------------------ montre à régler

    /**
     * Montre demandée par qui ouvre l'écran : le menu d'un widget, l'appui long du lanceur (numéro en extra) ou de
     * celui de Xiaomi (adresse `flatclock:`), un raccourci du fond animé ; null : garder celle en cours.
     */
    private fun targetOf(intent: Intent): Int? = when (intent.action) {
        ACTION_WALLPAPER, ACTION_PHOTO, ACTION_WIDGET3D, ACTION_MODELS -> PlacedWidgets.MAIN
        ACTION_WATCH, AppWidgetManager.ACTION_APPWIDGET_CONFIGURE, Intent.ACTION_VIEW -> {
            val asked = intent.data?.takeIf { it.isHierarchical }?.getQueryParameter(PlacedWidgets.PARAM_ID)?.toIntOrNull()
                ?: intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, PlacedWidgets.MAIN)
            // Le widget invisible et celui d'origine n'ont pas leur montre : celle du fond animé.
            asked.takeIf { id -> PlacedWidgets.list(this).any { it.first == id } } ?: PlacedWidgets.MAIN
        }
        else -> null
    }

    /** Ouverte par le lanceur pour régler un widget : sans ce résultat, il retirerait celui qu'on vient de poser. */
    private fun answerLauncher(intent: Intent) {
        if (intent.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) return
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
    }

    private fun loadTarget(): ClockStyle {
        val preset = placed.firstOrNull { it.first == target }?.second
        return if (preset == null) ClockStyle.load(prefs) else PlacedWidgets.load(this, target, preset)
    }

    private fun setTarget(id: Int) {
        pending.values.toList().forEach { it() }
        pending.clear()
        Clock3dWidgetProvider.flush()
        target = id
        showTargets()
        show(loadTarget())
        otherOpen = isOtherDial()
        refreshers.forEach { it() }
    }

    /** Rangée « Montre à régler », cachée sans widget de modèle ; et ce qui ne concerne que le fond animé. */
    private fun showTargets() {
        placed = PlacedWidgets.list(this)
        if (placed.none { it.first == target }) target = PlacedWidgets.MAIN
        val main = target == PlacedWidgets.MAIN
        fun visible(id: Int, yes: Boolean) { findViewById<View>(id).visibility = if (yes) View.VISIBLE else View.GONE }
        visible(R.id.target_group, placed.isNotEmpty())
        visible(R.id.wallpaper_group, main)
        visible(R.id.motion_group, main)
        visible(R.id.preview_hint, main)
        findViewById<TextView>(R.id.light_title).setText(if (main) R.string.group_light else R.string.group_light_widget)
        visible(R.id.actions, main)
        preview.movable = main
        findViewById<TextView>(R.id.presets_note).setText(if (main) R.string.presets_note else R.string.presets_note_widget)
        findViewById<TextView>(R.id.watch_note).setText(if (main) R.string.watch_note else R.string.watch_note_widget)

        val group = findViewById<RadioGroup>(R.id.targets)
        group.removeAllViews()
        val pad = (14 * resources.displayMetrics.density).roundToInt()
        fun option(id: Int, text: String) {
            val b = RadioButton(this, null, 0, R.style.Segment_Option)
            b.id = View.generateViewId()
            b.text = text
            b.tag = "montre:$id"
            b.setPadding(pad, b.paddingTop, pad, b.paddingBottom)
            b.setOnClickListener { if (id != target) setTarget(id) }
            group.addView(b, RadioGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (id == target) {
                group.check(b.id)
                val scroll = group.parent as HorizontalScrollView
                scroll.post { if (b.right > scroll.width) scroll.scrollTo(b.right - scroll.width, 0) }
            }
        }
        option(PlacedWidgets.MAIN, getString(R.string.target_main))
        for ((preset, same) in placed.groupBy({ it.second }, { it.first })) same.forEachIndexed { i, id ->
            val name = getString(R.string.target_widget, getString(preset.label))
            option(id, if (same.size == 1) name else "$name ${i + 1}")
        }
    }

    // ------------------------------------------------------------------ alarmes

    /**
     * Appli ouverte par un toucher sur un widget, au choix dès qu'il y a plusieurs Horloges. Le constructeur et
     * Google appellent la leur « Horloge » : l'icône et la marque les distinguent.
     */
    private fun showClocks() {
        MenuZoneWidgetProvider.refresh(this)
        Clock3dWidgetProvider.refreshAlarms(this)
        val clocks = PhoneClock.all(this)
        findViewById<View>(R.id.alarm_group).visibility = if (clocks.size > 1) View.VISIBLE else View.GONE
        val group = findViewById<RadioGroup>(R.id.alarm_app)
        group.removeAllViews()
        if (clocks.size < 2) return
        val names = clocks.map { it.applicationInfo.loadLabel(packageManager).toString() }
        val side = resources.getDimensionPixelSize(R.dimen.app_icon)
        // Ordre fixe : la rangée ne bouge pas quand on choisit.
        clocks.zip(names).sortedBy { it.first.packageName }.forEach { (clock, name) ->
            val b = RadioButton(this, null, 0, R.style.Segment_Option)
            b.id = View.generateViewId()
            b.text = if (names.count { it == name } == 1) name else getString(R.string.alarm_app_of, name, maker(clock.packageName))
            b.tag = "alarmes:${clock.packageName}"
            val icon = clock.applicationInfo.loadIcon(packageManager).apply { setBounds(0, 0, side, side) }
            b.setCompoundDrawables(null, icon, null, null)
            b.compoundDrawablePadding = side / 5
            b.setPadding(b.paddingLeft, side / 4, b.paddingRight, side / 4)
            b.setOnClickListener {
                prefs.edit().putString(ClockPrefs.KEY_ALARM_APP, clock.packageName).apply()
                MenuZoneWidgetProvider.refresh(this)
                Clock3dWidgetProvider.refreshAlarms(this)
            }
            group.addView(b, RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            if (clock === clocks.first()) group.check(b.id)
        }
        fitWords(group)
    }

    private fun maker(pkg: String) =
        if (pkg.startsWith("com.google.")) "Google" else Build.MANUFACTURER.replaceFirstChar(Char::uppercase)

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
                    picked = ""
                    chooseWatch(preset.style, preset.motion)
                }
            }
        }
        refreshers += {
            val own = activeMine()
            val active = style.preset
            when {
                own != null -> group.check(mineTiles[mine.indexOf(own)].id)
                active != null -> group.check(tiles[active.ordinal].id)
                else -> group.clearCheck()
            }
            hint.text = when {
                own != null -> getString(R.string.preset_mine, own.name)
                active != null -> getString(R.string.preset_hint)
                else -> getString(R.string.preset_custom)
            }
        }
        // La rangée défile : à l'ouverture, le modèle en cours est amené à l'écran s'il dépasse.
        val scroll = findViewById<HorizontalScrollView>(R.id.presets_scroll)
        scroll.post {
            val tile = activeMine()?.let { mineTiles[mine.indexOf(it)] } ?: style.preset?.let { tiles[it.ordinal] } ?: return@post
            val end = tile.right + group.paddingRight
            if (end > scroll.width) scroll.scrollTo(end - scroll.width, 0)
        }
        // Vignettes dessinées par le vrai moteur, à 10 h 08 (pose des horlogers), hors du fil principal.
        for ((i, preset) in Preset.entries.withIndex()) drawTile(tiles[i], preset.style)
    }

    private fun drawTile(tile: RadioButton, watch: ClockStyle) {
        val side = resources.getDimensionPixelSize(R.dimen.preset_thumb)
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 8); set(Calendar.SECOND, 37)
        }.timeInMillis
        background.execute {
            val bmp = FlatClockRenderer(this).apply { style = watch }.renderStill(now, side)
            runOnUiThread { tile.setCompoundDrawablesWithIntrinsicBounds(null, BitmapDrawable(resources, bmp), null, null) }
        }
    }

    /** Modèle ou montre enregistrée touchés dans la rangée. */
    private fun chooseWatch(s: ClockStyle, motion: Int) {
        // Le mouvement 3D d'abord : le curseur le reprend au rafraîchissement de choose().
        // Un widget est à plat : il laisse celui du fond animé tranquille.
        if (target == PlacedWidgets.MAIN) {
            prefs.edit().putInt(ClockPrefs.KEY_MOTION, motion).apply()
            preview.motion = motion
        }
        choose(s)
        otherOpen = false
        refreshers.forEach { it() }
    }

    // ------------------------------------------------------------------ mes montres

    /** Montre enregistrée à l'écran : de préférence la dernière touchée, si deux ont les mêmes réglages. */
    private fun activeMine(): SavedWatch? {
        val same = mine.filter { it.style == style }
        if (picked == "" && style.preset != null) return null
        return same.firstOrNull { it.name == picked } ?: same.firstOrNull()
    }

    private fun bindMine() {
        findViewById<Button>(R.id.save_watch).setOnClickListener { askSave() }
        findViewById<Button>(R.id.import_watches).setOnClickListener {
            // Tous les fichiers : un .json reçu par message n'a souvent pas le bon type.
            openPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT)
        }
        findViewById<Button>(R.id.export_watches).setOnClickListener {
            openPicker(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, getString(R.string.export_file)),
                REQ_EXPORT,
            )
        }
        showMine()
    }

    /** Vignettes de « Mes montres », en tête de la rangée des modèles ; appui long : renommer, supprimer. */
    private fun showMine() {
        val group = findViewById<RadioGroup>(R.id.presets)
        group.clearCheck()
        mineTiles.forEach(group::removeView)
        mineTiles.clear()
        val width = resources.getDimensionPixelSize(R.dimen.preset_tile)
        mine.forEachIndexed { i, watch ->
            val b = RadioButton(this, null, 0, R.style.PresetTile)
            b.id = View.generateViewId()
            b.text = watch.name
            b.maxLines = 2
            b.ellipsize = TextUtils.TruncateAt.END
            b.tag = "ma-montre:${i + 1}"
            b.setOnClickListener {
                picked = watch.name
                chooseWatch(watch.style, watch.motion)
            }
            b.setOnLongClickListener { manage(watch); true }
            mineTiles += b
            group.addView(b, i, RadioGroup.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT))
            drawTile(b, watch.style)
        }
        findViewById<View>(R.id.export_watches).isEnabled = mine.isNotEmpty()
    }

    private fun setMine(list: List<SavedWatch>) {
        mine = list
        MyWatches.save(this, list)
        showMine()
        refreshers.forEach { it() }
    }

    private fun askSave() {
        val known = mine.firstOrNull { it.name == picked }
        val start = known?.name ?: MyWatches.freeName(getString(R.string.my_watch), mine)
        askName(R.string.save_watch, R.string.save, start, clash = R.string.replace) { name ->
            val watch = SavedWatch(name, style, prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION))
            val at = mine.indexOfFirst { MyWatches.sameName(it.name, name) }
            if (at < 0 && mine.size >= MyWatches.MAX) {
                toast(getString(R.string.watches_full, MyWatches.MAX))
                return@askName
            }
            picked = name
            setMine(if (at < 0) mine + watch else mine.toMutableList().also { it[at] = watch })
            toast(getString(R.string.watch_saved, name))
        }
    }

    private fun manage(watch: SavedWatch) {
        val items = arrayOf(getString(R.string.rename), getString(R.string.delete))
        openDialog(AlertDialog.Builder(this).setTitle(watch.name).setItems(items) { _, which ->
            if (which == 0) {
                askName(R.string.rename, R.string.rename, watch.name, clash = 0, self = watch) { name ->
                    if (picked == watch.name) picked = name
                    setMine(mine.map { if (it == watch) it.copy(name = name) else it })
                }
            } else {
                openDialog(
                    AlertDialog.Builder(this).setTitle(getString(R.string.delete_ask, watch.name))
                        .setMessage(R.string.delete_note)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.delete) { _, _ -> setMine(mine - watch) }
                )
            }
        })
    }

    /**
     * Demande un nom. Déjà pris par une autre montre que [self] : le bouton devient [clash] (« Remplacer »), ou s'éteint
     * si [clash] vaut 0.
     */
    private fun askName(title: Int, action: Int, start: String, clash: Int, self: SavedWatch? = null, done: (String) -> Unit) {
        val field = EditText(this).apply {
            setText(start)
            setSelectAllOnFocus(true)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(MyWatches.NAME_MAX))
            contentDescription = getString(R.string.watch_name)
        }
        val pad = (20 * resources.displayMetrics.density).roundToInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(field)
        }
        val d = openDialog(
            AlertDialog.Builder(this).setTitle(title).setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(action) { _, _ -> done(MyWatches.clean(field.text.toString())) }
        )
        val ok = d.getButton(AlertDialog.BUTTON_POSITIVE)
        fun check() {
            val name = MyWatches.clean(field.text.toString())
            val taken = mine.any { it != self && MyWatches.sameName(it.name, name) }
            ok.isEnabled = name.isNotEmpty() && !(taken && clash == 0)
            ok.setText(if (taken && clash != 0) clash else action)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) = check()
        })
        check()
        field.requestFocus()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    private fun openDialog(b: AlertDialog.Builder): AlertDialog = b.show().also { dialog = it }

    private fun openPicker(intent: Intent, code: Int) {
        try {
            startActivityForResult(intent, code)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.no_files_app))
        }
    }

    private fun exportWatches(uri: Uri) {
        val list = mine
        background.execute {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(MyWatches.encode(list).toByteArray()) }
            }.isSuccess
            runOnUiThread {
                toast(if (ok) resources.getQuantityString(R.plurals.exported, list.size, list.size) else getString(R.string.export_failed))
            }
        }
    }

    private fun importWatches(uri: Uri) = background.execute {
        val read = runCatching {
            val bytes = contentResolver.openInputStream(uri)!!.use { MyWatches.readCapped(it) }
            MyWatches.decode(String(bytes))
        }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            val added = read.getOrNull()
            if (added == null) {
                toast(getString(if (read.exceptionOrNull() is MyWatches.NewerFormat) R.string.import_newer else R.string.import_failed))
                return@runOnUiThread
            }
            val all = MyWatches.merge(mine, added)
            val n = all.size - mine.size
            if (n > 0) setMine(all)
            // Une seule montre dans le fichier : c'est elle qu'on veut voir, même si on l'a déjà.
            val only = added.singleOrNull()?.let { w -> mine.firstOrNull { it.style == w.style && it.motion == w.motion } }
            // Jamais sur un widget : il ne change que si l'on touche la vignette.
            val onScreen = only != null && target == PlacedWidgets.MAIN
            if (only != null && onScreen) {
                picked = only.name
                chooseWatch(only.style, only.motion)
            }
            // La rangée des montres est en haut de la page, le bouton Importer tout en bas.
            if (n > 0 || only != null) findViewById<ScrollView>(R.id.panel).smoothScrollTo(0, 0)
            if (n > 0 || only != null) findViewById<HorizontalScrollView>(R.id.presets_scroll).let { scroll ->
                scroll.post { scroll.smoothScrollTo(mineTiles.getOrNull(mine.indexOf(only))?.left ?: 0, 0) }
            }
            toast(when {
                only != null && onScreen && !preview.shown ->
                    getString(if (n > 0) R.string.import_one_off else R.string.import_known_off, only.name)
                only != null && onScreen -> getString(if (n > 0) R.string.import_one else R.string.import_known, only.name)
                only != null -> getString(R.string.import_widget, only.name)
                n > 0 -> resources.getQuantityString(R.plurals.imported, n, n)
                mine.size >= MyWatches.MAX -> getString(R.string.watches_full, MyWatches.MAX)
                else -> getString(R.string.import_nothing)
            })
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ montre

    private fun bindWatch() {
        val ink = segment(R.id.ink, Ink.entries, Ink::id, { it.ink }) { copy(ink = it) }
        segment(R.id.second, SecondHand.entries, SecondHand::id, { it.second }) { copy(second = it) }
        val font = segment(R.id.font, ClockFont.entries, ClockFont::id, { it.font }) { copy(font = it) }
        segment(R.id.digits, Digits.entries, Digits::id, { it.digits }) { copy(digits = it) }
        val hours = segment(R.id.hours, listOf(false, true), { if (it) "24" else "12" }, { it.h24 }) { copy(h24 = it) }

        // Le matin, choisir 24 heures ne change rien à l'écran : la note dit ce qui viendra, et avec quels chiffres.
        val hoursNote = findViewById<TextView>(R.id.hours_note)
        refreshers += {
            val numbers = style.copy(h24 = true).turns
            for (i in 0 until hours.childCount) hours.getChildAt(i).isEnabled = numbers
            hoursNote.setText(if (numbers) R.string.hours_note else R.string.hours_note_off)
            hoursNote.visibility = if (numbers && !style.h24) View.GONE else View.VISIBLE
        }

        // Une encre qui se confondrait avec le cadran n'est pas proposée.
        val note = findViewById<TextView>(R.id.ink_note)
        refreshers += {
            Ink.entries.forEachIndexed { i, v -> ink.getChildAt(i).isEnabled = style.accepts(v) }
            note.text = when {
                !style.accepts(Ink.WHITE) -> getString(R.string.ink_white_hidden)
                !style.accepts(Ink.BLACK) -> getString(R.string.ink_black_hidden)
                else -> ""
            }
            note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE
        }

        // Chaque police se présente avec ses propres chiffres.
        val names = resources.getStringArray(R.array.font_names)
        ClockFont.entries.forEachIndexed { i, f ->
            val text = SpannableString(getString(R.string.font_sample) + "\n" + names[i])
            text.setSpan(
                ClockFontSpan(this, f, FONT_SAMPLE), 0, text.indexOf('\n'), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            (font.getChildAt(i) as RadioButton).apply {
                this.text = text
                contentDescription = names[i] // TalkBack lit « Orbitron », pas « 1234 Orbitron »
            }
        }

        val date = findViewById<Switch>(R.id.date)
        // Pas un clic : le pouce glissé bascule l'interrupteur sans cliquer.
        date.setOnCheckedChangeListener { _, on -> if (on != style.date) choose(style.copy(date = on)) }
        refreshers += { date.isChecked = style.date }

        slider(
            R.id.glass_bar, R.id.glass_value, R.string.label_glass, 0..ClockStyle.GLASS_MAX, get = { style.glass }, text = ::percent,
            live = { tryOut(style.copy(glass = it)) }, commit = { choose(style.copy(glass = it)) },
        )
        slider(
            R.id.shine_bar, R.id.shine_value, R.string.label_shine, 0..100, get = { style.shine }, text = ::percent,
            live = { tryOut(style.copy(shine = it)) }, commit = { choose(style.copy(shine = it)) },
        )
        slider(
            R.id.shine_size_bar, R.id.shine_size_value, R.string.label_shine_size,
            ClockStyle.SHINE_SIZE_MIN..ClockStyle.SHINE_SIZE_MAX, get = { style.shineSize }, text = ::percent,
            live = { tryOut(style.copy(shineSize = it)) }, commit = { choose(style.copy(shineSize = it)) },
        )
        slider(
            R.id.streak_bar, R.id.streak_value, R.string.label_streak, 0..100, get = { style.streak }, text = ::percent,
            live = { tryOut(style.copy(streak = it)) }, commit = { choose(style.copy(streak = it)) },
        )
    }

    /**
     * Boutons accolés, onglets, vignettes des modèles : leur case a une largeur fixe. Avec une grande police du système
     * (130 %), un mot plus large que sa case (« Translucides », « Montserrat », « Classique ») était coupé en plein
     * milieu ; le texte de ce bouton rapetisse plutôt, juste assez pour que son mot le plus long tienne.
     */
    private fun fitWords(root: View) {
        if (root is ViewGroup) for (i in 0 until root.childCount) fitWords(root.getChildAt(i))
        if (root !is RadioButton) return
        val base = root.textSize
        root.addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ ->
            val b = v as RadioButton
            val room = (r - l - b.totalPaddingLeft - b.totalPaddingRight).toFloat()
            if (r - l == oldR - oldL || room <= 0f) return@addOnLayoutChangeListener
            val paint = TextPaint(b.paint).apply { textSize = base }
            // Mesuré avec ses styles : l'échantillon d'une police est plus grand que son nom.
            val widest = Regex("[^ \n]+").findAll(b.text).maxOfOrNull { w ->
                Layout.getDesiredWidth(b.text, w.range.first, w.range.last + 1, paint)
            } ?: 0f
            val size = if (widest > room) base * room / widest else base
            if (size != b.textSize) b.post { b.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
        }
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
                background = SwatchDrawable(color, getColor(R.color.ui_edge), getColor(R.color.ui_control), density)
                tag = "cadran:${getString(name)}"
                setOnClickListener {
                    otherOpen = false
                    choose(setDial(color))
                }
                // 6 pastilles, puis 5 et « Autre ».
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
            live = { hsv[i] = it / unit; tryOut(setDial(Color.HSVToColor(hsv))) },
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
        // Fond par défaut pour l'écran réglé seul : le verrouillage peut le garder sous une image d'accueil.
        clear.setOnClickListener {
            val s = editing
            deleteFile(s.photoFile)
            prefs.edit().putLong(s.photoKey, 0L).apply()
            ui.edit().remove(wallKey(s)).apply()
            loadPhoto()
            refreshers.forEach { it() }
        }
        refreshers += { clear.isEnabled = editing.photo(this, prefs) != null }
        // Deux images, une par onglet : le nom le dit, la note dit si le verrouillage reprend celle de l'accueil.
        val imageLabel = findViewById<TextView>(R.id.image_label)
        val imageNote = findViewById<TextView>(R.id.image_note)
        refreshers += {
            val lockOwn = Screen.LOCK.ownPhoto(prefs)
            imageLabel.setText(if (editing == Screen.LOCK) R.string.image_lock else R.string.image_home)
            imageNote.setText(
                when {
                    editing == Screen.LOCK -> if (lockOwn) R.string.image_lock_own else R.string.image_lock_shared
                    else -> if (lockOwn) R.string.image_home_own else R.string.image_home_shared
                }
            )
        }
        bindPhoneWalls()

        // Écran réglé : image, place et taille sont propres au verrouillage et à l'accueil. La case de chaque onglet y affiche
        // ou masque la montre ; masquée, sa place n'a rien à régler.
        val screens = findViewById<RadioGroup>(R.id.screen)
        fun edit(s: Screen) {
            editing = s
            ui.edit().putString("ecran", s.id).apply()
            showSpot()
            loadPhoto()
            refreshers.forEach { it() }
            preview.glimpse()
        }
        Screen.entries.forEachIndexed { i, s ->
            val tab = screens.getChildAt(i)
            tab.tag = "ecran:${s.id}"
            tab.setOnClickListener { edit(s) }
            val box = findViewById<CheckBox>(if (s == Screen.LOCK) R.id.watch_lock else R.id.watch_home)
            box.setOnCheckedChangeListener { _, on ->
                if (on != s.showsWatch(prefs)) {
                    prefs.edit().putBoolean(s.watchKey, on).apply()
                    // Son onglet s'ouvre aussi : l'aperçu montre ce qui vient de changer.
                    edit(s)
                }
            }
            refreshers += {
                val shows = s.showsWatch(prefs)
                box.isChecked = shows
                tab.isActivated = !shows
            }
        }
        refreshers += { screens.check(screens.getChildAt(Screen.entries.indexOf(editing)).id) }

        val hint = findViewById<TextView>(R.id.screen_hint)
        val spotGroup = findViewById<View>(R.id.spot_group)
        refreshers += {
            val shows = editing.showsWatch(prefs)
            val text = getString(
                when {
                    shows -> if (editing == Screen.LOCK) R.string.screen_hint_lock else R.string.screen_hint_home
                    editing == Screen.LOCK -> R.string.watch_off_lock
                    else -> R.string.watch_off_home
                }
            )
            // Lue par TalkBack quand elle change (accessibilityLiveRegion) : ne pas la reposer à chaque réglage.
            if (hint.text.toString() != text) hint.text = text
            showCaption()
            spotGroup.visibility = if (shows) View.VISIBLE else View.GONE
            preview.shown = shows || target != PlacedWidgets.MAIN
            preview.contentDescription = getString(if (preview.shown) R.string.preview_desc else R.string.preview_desc_off)
        }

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
                    place(p.size(editing), p.x, p.y)
                    preview.glimpse()
                }
            }
        }
        refreshers += {
            val now = Placement.entries.indexOfFirst {
                it.size(editing) == preview.size && it.x == preview.posX && it.y == preview.posY
            }
            if (now < 0) places.clearCheck() else places.check(places.getChildAt(now).id)
        }
        preview.onMoved = ::place
        preview.onPlacing = {
            showCaption()
            catchBack(preview.placing)
        }
        preview.onGrow = ::growPreview

        fun bar(bar: Int, value: Int, label: Int, range: IntRange, get: () -> Int, put: (Int) -> Unit,
                text: (Int) -> String, live: (Int) -> Unit, hold: (Boolean) -> Unit) = slider(
            bar, value, label, range, get = get, text = text,
            live = live,
            commit = { live(it); put(it); refreshers.forEach { r -> r() } },
            hold = hold,
        )
        fun spot() = Spot.load(prefs, editing)
        bar(R.id.size_bar, R.id.size_value, R.string.label_size, ClockPreviewView.SIZES, { spot().size },
            { spot().copy(size = it).save(prefs, editing) }, ::percent, { preview.size = it }, preview::showScreen)
        bar(R.id.pos_x_bar, R.id.pos_x_value, R.string.label_pos_x, ClockPreviewView.RANGE, { spot().x },
            { spot().copy(x = it).save(prefs, editing) }, ::percent, { preview.posX = it }, preview::showScreen)
        bar(R.id.pos_bar, R.id.pos_value, R.string.label_pos_y, ClockPreviewView.RANGE, { spot().y },
            { spot().copy(y = it).save(prefs, editing) }, ::percent, { preview.posY = it }, preview::showScreen)
        bar(R.id.motion_bar, R.id.motion_value, R.string.label_motion, 0..ClockPrefs.MAX_MOTION,
            { prefs.getInt(ClockPrefs.KEY_MOTION, ClockPrefs.DEFAULT_MOTION) },
            { prefs.edit().putInt(ClockPrefs.KEY_MOTION, it).apply() },
            { if (it == 0) getString(R.string.motion_none) else percent(it) },
            { preview.motion = it; preview.peek() }, preview::showMotion)
    }

    /** Au-dessus de l'aperçu : le geste à faire, puis la place et la taille de la montre tant qu'on la tient. */
    private fun showCaption() {
        val lock = editing == Screen.LOCK
        findViewById<TextView>(R.id.preview_hint).text = when {
            preview.placing -> getString(
                if (lock) R.string.drag_values_lock else R.string.drag_values_home,
                preview.posX, preview.posY, preview.size,
            )
            editing.showsWatch(prefs) -> getString(if (lock) R.string.drag_hint_lock else R.string.drag_hint_home)
            else -> getString(if (lock) R.string.drag_off_lock else R.string.drag_off_home)
        }
    }

    /** Aperçu agrandi : Retour le referme au lieu de quitter les réglages. */
    private fun catchBack(on: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || on == (backCatcher != null)) return
        if (on) {
            val catcher = OnBackInvokedCallback { preview.close() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, catcher)
            backCatcher = catcher
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCatcher as OnBackInvokedCallback)
            backCatcher = null
        }
    }
    /** Un OnBackInvokedCallback, type absent avant Android 13. */
    private var backCatcher: Any? = null

    /** Android 12, sans rappel de retour. */
    @Deprecated("Remplacé par catchBack à partir d'Android 13")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (preview.placing) preview.close() else super.onBackPressed()
    }

    /** L'aperçu prend la place du panneau, sans dépasser la hauteur d'un écran entier à sa largeur. */
    private fun growPreview(t: Float) {
        val panel = findViewById<View>(R.id.panel)
        val room = (preview.height + panel.height).toFloat()
        if (room <= 0f) return
        val whole = preview.width * preview.screenHeight.toFloat() / preview.screenWidth
        val goal = (100 * whole / room).coerceIn(PREVIEW_SHARE, 100f)
        val share = PREVIEW_SHARE + (goal - PREVIEW_SHARE) * t
        (preview.layoutParams as LinearLayout.LayoutParams).weight = share
        (panel.layoutParams as LinearLayout.LayoutParams).weight = 100f - share
        preview.requestLayout()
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
                preview.held = true
                hold(true)
            }
            override fun onStopTrackingTouch(s: SeekBar) {
                if (!held) return
                held = false
                pending.remove(barId)
                commit(s.progress)
                hold(false)
                preview.held = false
            }
        })
        refreshers += {
            if (!held) {
                bar.progress = get()
                describe(bar.progress)
            }
        }
    }

    /** Fond de l'aperçu, celui de l'écran réglé, relu seulement s'il a changé. */
    private fun loadPhoto() {
        val file = editing.photo(this, prefs)
        val shown = file?.let { "${it.name}@${it.lastModified()}" } ?: ""
        if (shown == shownPhoto) return
        shownPhoto = shown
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
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_IMPORT -> return importWatches(uri)
            REQ_EXPORT -> return exportWatches(uri)
            REQ_PHOTO -> Unit
            else -> return
        }
        val target = editing
        background.execute { savePhoto(uri, target) }
    }

    /** Copie la photo, déjà tournée selon l'EXIF par ImageDecoder, réduite à la taille de l'écran. */
    private fun savePhoto(uri: Uri, target: Screen) = saveBackground(target, null) { side ->
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            var sample = 1
            while (longest / (sample * 2) >= side) sample *= 2
            d.setTargetSampleSize(sample)
        }
    }

    /**
     * Enregistre l'image de fond de [target], que [decode] lit à au moins [side] px de grand côté ; [phoneWall] retient
     * quel fond du téléphone c'est (null pour une photo).
     */
    private fun saveBackground(target: Screen, phoneWall: String?, decode: (side: Int) -> Bitmap) {
        val ok = runCatching {
            val bmp = decode(max(preview.screenWidth, preview.screenHeight))
            val tmp = getFileStreamPath(target.photoFile + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            bmp.recycle()
            check(tmp.renameTo(getFileStreamPath(target.photoFile)))
            prefs.edit().putLong(target.photoKey, System.currentTimeMillis()).apply()
            ui.edit().putString(wallKey(target), phoneWall).apply()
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
            val now = ui.getString(wallKey(if (editing.ownPhoto(prefs)) editing else Screen.HOME), null)
            tiles.forEach { (key, tile) ->
                tile.foreground = if (key != now) null else GradientDrawable().apply {
                    setStroke((3 * d).roundToInt(), getColor(R.color.ui_control))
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
                            val target = editing
                            this@MainActivity.background.execute {
                                saveBackground(target, key) { side ->
                                    checkNotNull(PhoneWallpapers.full(this@MainActivity, item, side))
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

    companion object {
        /** Part de l'aperçu face au panneau, au repos : son `layout_weight` dans activity_main.xml. */
        private const val PREVIEW_SHARE = 30f
        /** Chiffres d'une police dans son bouton : 20 sp pour un nom à 12 sp. */
        private const val FONT_SAMPLE = 20 / 12f
        private const val REQ_PHOTO = 1
        private const val REQ_IMPORT = 2
        private const val REQ_EXPORT = 3
        private const val STATE_TARGET = "montre"
        /** Dans les préférences de l'écran : fond du téléphone pris comme image (`PhoneWallpapers.Item.key`). */
        private const val KEY_PHONE_WALL = "fond_tel"

        /** Clé du fond du téléphone pris pour [s] : celle de la 3.2 pour l'accueil, suffixée pour le verrouillage. */
        private fun wallKey(s: Screen) = if (s == Screen.HOME) KEY_PHONE_WALL else "${KEY_PHONE_WALL}_${s.id}"
        const val ACTION_WALLPAPER = "fr.julienweb.horloge.action.WALLPAPER"
        const val ACTION_PHOTO = "fr.julienweb.horloge.action.PHOTO"
        /** Réglages d'une montre, avec le numéro du widget en extra. */
        const val ACTION_WATCH = "fr.julienweb.horloge.action.WATCH"
        /** Rangée des modèles, pour la montre du fond animé (dernière étape du tutoriel). */
        const val ACTION_MODELS = "fr.julienweb.horloge.action.MODELS"
        const val ACTION_WIDGET3D = "fr.julienweb.horloge.action.WIDGET3D"
    }
}
