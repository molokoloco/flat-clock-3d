package fr.julienweb.horloge.settings

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fonds d'écran livrés avec le téléphone, proposés comme image de fond de la montre, sans aucune permission.
 *
 * - Xiaomi, Redmi, POCO (HyperOS, MIUI) : fichiers de `/product/media/wallpaper` (ou `/system/media/wallpaper`),
 *   étiquetés `system_file`, donc lisibles par toute appli. Sur un POCO d'essai : 40 images, séries
 *   Magazine, East, Classic, SoftLight, plus les fonds de base. Les fonds téléchargés par l'appli Thèmes restent dans
 *   son espace privé : hors d'atteinte.
 * - Samsung (One UI) : images de l'APK `com.samsung.android.wallpaper.res` (`/system/priv-app/wallpaper-res`,
 *   `system_file`), lu comme une archive ; le paquet est déclaré dans `<queries>` du manifeste. Sur un Galaxy S20 d'essai (One UI 5.1) :
 *   16 images carrées de 3000 à 3200 px, `wallpaper_001` à `009`, `oneui5_graphical_*`,
 *   `pattern_500_*`.
 * - Ailleurs : le fond par défaut du téléphone ([WallpaperManager.getBuiltInDrawable], sans permission), une image.
 *
 * Écartés partout : détourages (`*_mask`), vignettes (`*_thumb`), fonds DeX, couleurs unies et images de moins de
 * [MIN_SIDE] px. Les images ne sont que lues sur le téléphone de l'utilisateur, jamais copiées dans l'appli : elles
 * appartiennent au fabricant.
 */
object PhoneWallpapers {

    private val DIRS = listOf("/product/media/wallpaper", "/system/media/wallpaper")
    private val PACKAGES = listOf("com.samsung.android.wallpaper.res")
    private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    private val SKIP = Regex("(_mask|_thumb)$|^(dex_|default_|color_)", RegexOption.IGNORE_CASE)

    /** Plus petit côté accepté, en px : écarte vignettes et icônes rangées avec les fonds. */
    private const val MIN_SIDE = 720

    sealed interface Item {
        /** Clé gardée dans les préférences pour retrouver le fond choisi. */
        val key: String

        /** Fichier du système. */
        data class Path(val file: File) : Item {
            override val key get() = file.path
        }

        /** Image rangée dans l'APK [apk] du paquet [pkg]. */
        data class Packed(val pkg: String, val apk: String, val entry: String) : Item {
            override val key get() = "$pkg:$entry"
        }

        /** Fond par défaut du téléphone. */
        data object BuiltIn : Item {
            override val key get() = "defaut"
        }
    }

    /** Lecture du disque : hors du fil de l'interface. */
    fun list(context: Context): List<Item> {
        val found = systemFiles() + packed(context)
        if (found.isNotEmpty()) return found
        return if (builtIn(context) != null) listOf(Item.BuiltIn) else emptyList()
    }

    private fun keep(name: String) =
        name.substringAfterLast('.').lowercase() in EXTENSIONS && !SKIP.containsMatchIn(name.substringBeforeLast('.'))

    private fun large(open: () -> InputStream): Boolean {
        val (w, h) = runCatching { bounds(open) }.getOrDefault(0 to 0)
        return minOf(w, h) >= MIN_SIDE
    }

    private fun systemFiles(): List<Item> {
        val seen = HashSet<String>()
        return DIRS.flatMap { dir ->
            val root = File(dir)
            root.walkTopDown()
                .onFail { _, _ -> }
                .filter { it.isFile && keep(it.name) }
                .filter { seen.add(it.relativeTo(root).path) }
                .filter { f -> large { f.inputStream() } }
                .sortedBy { it.relativeTo(root).path.lowercase() }
                .map { Item.Path(it) }
                .toList()
        }
    }

    private fun packed(context: Context): List<Item> = PACKAGES.flatMap { pkg ->
        val apk = runCatching { context.packageManager.getApplicationInfo(pkg, 0).sourceDir }.getOrNull()
            ?: return@flatMap emptyList()
        runCatching {
            ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .filter { it.startsWith("res/drawable") && keep(it.substringAfterLast('/')) }
                    .distinctBy { it.substringAfterLast('/') }
                    .filter { name -> large { zip.getInputStream(zip.getEntry(name)) } }
                    // Les fonds photo d'abord (`wallpaper_*`), puis les graphiques et les motifs.
                    .sortedWith(compareBy({ !it.substringAfterLast('/').startsWith("wallpaper") }, { it }))
                    .map { Item.Packed(pkg, apk, it) }
                    .toList()
            }
        }.getOrDefault(emptyList())
    }

    private fun builtIn(context: Context): Drawable? =
        runCatching { WallpaperManager.getInstance(context).getBuiltInDrawable() }.getOrNull()

    private fun open(item: Item): () -> InputStream = when (item) {
        is Item.Path -> { { item.file.inputStream().buffered() } }
        is Item.Packed -> { {
            val zip = ZipFile(item.apk)
            object : FilterInputStream(zip.getInputStream(zip.getEntry(item.entry)).buffered()) {
                override fun close() {
                    super.close()
                    zip.close()
                }
            }
        } }
        Item.BuiltIn -> error("pas de fichier")
    }

    private fun bounds(open: () -> InputStream): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        return o.outWidth to o.outHeight
    }

    /** Décode l'image en divisant sa taille par la puissance de 2 que [sample] choisit d'après largeur et hauteur. */
    private fun decode(open: () -> InputStream, sample: (Int, Int) -> Int): Bitmap? {
        val (w, h) = bounds(open)
        if (w <= 0 || h <= 0) return null
        val o = BitmapFactory.Options().apply { inSampleSize = sample(w, h) }
        return open().use { BitmapFactory.decodeStream(it, null, o) }
    }

    /** Vignette [w] x [h] px, recadrée au centre comme un fond d'écran. Hors du fil de l'interface. */
    fun thumbnail(context: Context, item: Item, w: Int, h: Int): Bitmap? = runCatching {
        val full = when (item) {
            Item.BuiltIn -> builtIn(context)?.let { render(it, w * 2, h * 2) }
            else -> decode(open(item)) { iw, ih ->
                var s = 1
                while (iw / (s * 2) >= w && ih / (s * 2) >= h) s *= 2
                s
            }
        } ?: return null
        crop(full, w, h).also { if (it !== full) full.recycle() }
    }.getOrNull()

    /** Image entière, réduite pour que son grand côté reste au-dessus de [longest] px. Hors du fil de l'interface. */
    fun full(context: Context, item: Item, longest: Int): Bitmap? = runCatching {
        when (item) {
            Item.BuiltIn -> builtIn(context)?.let { d ->
                if (d is BitmapDrawable && d.bitmap != null) d.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                else render(d, d.intrinsicWidth.coerceAtLeast(1080), d.intrinsicHeight.coerceAtLeast(1920))
            }
            else -> decode(open(item)) { iw, ih ->
                var s = 1
                while (max(iw, ih) / (s * 2) >= longest) s *= 2
                s
            }
        }
    }.getOrNull()

    private fun render(d: Drawable, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, w, h)
        d.draw(Canvas(bmp))
        return bmp
    }

    private fun crop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val cw = (w / scale).roundToInt().coerceAtMost(src.width)
        val ch = (h / scale).roundToInt().coerceAtMost(src.height)
        val part = Bitmap.createBitmap(src, (src.width - cw) / 2, (src.height - ch) / 2, cw, ch)
        return Bitmap.createScaledBitmap(part, w, h, true).also { if (it !== part && part !== src) part.recycle() }
    }
}
