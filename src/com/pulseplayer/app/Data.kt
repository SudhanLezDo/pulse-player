package com.pulseplayer.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        appContext = this
        Prefs.sp = getSharedPreferences("settings", MODE_PRIVATE)
        migrateAccent()
        if (Prefs.accent == WALLPAPER_ACCENT) { Prefs.dynamic = true; Prefs.accent = 0 } // 0.8.0 had it as a swatch
        // "Watched" came in 0.8.4: badge choices saved before it get it switched on once, like a new install
        if (!Prefs.sp.getBoolean("watchedBadge", false)) {
            if ("watched" !in Prefs.seriesBadges.split(",")) Prefs.seriesBadges = (Prefs.seriesBadges.split(",").filter { it.isNotEmpty() } + "watched").joinToString(",")
            if ("watched" !in Prefs.moviesBadges.split(",")) Prefs.moviesBadges = (Prefs.moviesBadges.split(",").filter { it.isNotEmpty() } + "watched").joinToString(",")
            Prefs.sp.edit().putBoolean("watchedBadge", true).apply()
        }
        Resume.sp = getSharedPreferences("resume", MODE_PRIVATE)
        ZoomStore.sp = getSharedPreferences("zoom", MODE_PRIVATE)
        BarStore.sp = getSharedPreferences("bars", MODE_PRIVATE)
        Seen.sp = getSharedPreferences("seen", MODE_PRIVATE)
        Facts.sp = getSharedPreferences("facts", MODE_PRIVATE)
        Slow.sp = getSharedPreferences("slow", MODE_PRIVATE)
        ShowStore.sp = getSharedPreferences("shows", MODE_PRIVATE)
        Stats.sp = getSharedPreferences("stats", MODE_PRIVATE)
        ShowStore.leave()
        ZoomStore.renew()
        // On phones the subtitle stays where it is when the controls come: just above the seek bar is free in both cases
        if (!Prefs.sp.contains("subPosition") && !isTv(this)) Prefs.subPosition = 12
        Fonts.dir = File(filesDir, "fonts")
        // mpv's libraries (about 24 MB) load the first time its class is used; on a TV (and with Plays everything) that happened on pressing play.
        // Loading them now, in the background, takes it out of the start of a film.
        if (isTv(this) || Prefs.engine == 2) Thread({ runCatching { Class.forName("dev.jdtech.mpv.MPVLib") } }, "mpv-preload").apply { priority = Thread.MIN_PRIORITY }.start()
    }
}

/** A setting that is saved on change and redraws any Compose screen that reads it. */
private class Pref<T : Any>(val key: String, val def: T) : ReadWriteProperty<Any?, T> {
    @Suppress("UNCHECKED_CAST")
    private val state by lazy { mutableStateOf(Prefs.sp.all[key] as? T ?: def) }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        state.value = value
        Prefs.sp.edit().apply {
            when (value) {
                is Int -> putInt(key, value)
                is Boolean -> putBoolean(key, value)
                is String -> putString(key, value)
                else -> error("unsupported setting type")
            }
        }.apply()
    }
}

object Prefs {
    lateinit var sp: SharedPreferences
    // Subtitles
    var subSize by Pref("subSize", 100)          // percent
    var subFont by Pref("subFont", "Inter") // the streaming apps' look
    var subBold by Pref("subBold", false)
    var subColor by Pref("subColor", 0xFFFFFFFF.toInt())
    var subEdge by Pref("subEdge", 1)            // 0 none, 1 outline, 2 shadow
    var subBackground by Pref("subBackground", 0) // opacity percent
    var subPosition by Pref("subPosition", 6)    // percent from the bottom
    var subOverride by Pref("subOverride", true) // use my style instead of the file's
    var subLanguage by Pref("subLanguage3", "eng") // for the online search, three letters
    // Playback
    var seekStep by Pref("seekStep", 10)
    var autoNext by Pref("autoNext", true)
    var askResume by Pref("askResume", false)
    var matchRefresh by Pref("matchRefresh", false)
    var engine by Pref("engine", 0)              // 0 automatic, 1 power saving (ExoPlayer only), 2 plays everything (mpv only)
    // Folders that are not shown, one path per line
    private var hidden by Pref("hidden", "")
    val hiddenFolders: List<String> get() = hidden.split('\n').filter { it.isNotEmpty() }
    fun hide(folder: String, on: Boolean) { hidden = (hiddenFolders - folder + (if (on) listOf(folder) else emptyList())).joinToString("\n") }
    fun isHidden(path: String) = hiddenFolders.any { path == it || path.startsWith("$it/") }
    var buttons by Pref("buttons", "")          // places of the player's buttons, see Layout
    // Look
    var sortBy by Pref("sortBy", 1)              // 0 name, 1 date, 2 size, 3 length
    var sortDown by Pref("sortDown", true)
    var view by Pref("view", 0)                  // videos: 0 list, 1 grid, 2 large cards
    var folderView by Pref("folderView", 0)      // the same for folders
    var columns by Pref("columns", 2)            // in the grid
    var folderColumns by Pref("folderColumns", 2)
    var episodeView by Pref("episodeView", 0)    // and for the episodes of a show
    var episodeColumns by Pref("episodeColumns", 2)
    var seriesRows by Pref("seriesRows", 0)      // on the Watch page: 0 = one row to swipe (the default for new installs), 1 to 3 rows, 9 = all
    var movieRows by Pref("movieRows", 0)
    var seriesCols by Pref("seriesCols", 0)     // posters side by side in the grid: 0 = as many as fit (3 on a phone)
    var movieCols by Pref("movieCols", 0)
    var seriesList by Pref("seriesList", false)  // the shelf as a list (small poster, name, facts) instead of a grid
    var moviesList by Pref("moviesList", false)
    var allOpen by Pref("allOpen", false)        // "All videos" on the Watch page is unfolded
    var tvView by Pref("tvView", 1)              // pages on the TV: 0 list, 1 cards
    var tvColumns by Pref("tvColumns", 4)
    var tvOff by Pref("tvOff", "")               // player buttons that are hidden on the TV, see TvButton
    var tvSeries by Pref("tvSeries", false)      // first page of the TV: true = all of them, false = one row
    var tvMovies by Pref("tvMovies", false)
    var tvVideos by Pref("tvVideos", false)
    var showLeft by Pref("showLeft", true)       // time left instead of the length
    var filmInfo by Pref("filmInfo", true)      // rating, year and story from the internet
    var accent by Pref("accent", 0)              // see accents in Look.kt
    var boostLimit by Pref("boostLimit", 500)    // the booster stops here: 100 (none) .. 500 %
    var dynamic by Pref("dynamic", false)        // Dynamic colour: the wallpaper's colours instead of the accent (Android 12+)
    var seriesWide by Pref("seriesWide", false)   // series as wide pictures instead of posters
    var moviesWide by Pref("moviesWide", false)   // films as wide pictures instead of posters
    var realPosters by Pref("realPosters", true)  // the real film and series posters from the internet (with the ratings)
    var seriesBadges by Pref("seriesBadges", "rating,quality,size,watched") // what the series posters show
    var moviesBadges by Pref("moviesBadges", "rating,quality,size,watched") // what the film posters show
    var statsOn by Pref("statsOn", true)        // Watch statistics: off, nothing is recorded and Statistics is hidden everywhere
    var vivid by Pref("vivid", 50)              // accent vibrancy, 0 calm .. 50 as designed .. 100 vivid
    var ownHue by Pref("ownHue", 30)            // hue in degrees of "Your own colour" (accent = OWN_ACCENT)
    var theme by Pref("theme", 0)                // 0 system, 1 light, 2 dark
    var frosted by Pref("frosted", true)
    var updateAsked by Pref("updateAsked", "")    // the version the update popup was shown for (it asks once per version)
    var seekStyle by Pref("seekStyle", 0)        // see seekStyles in Look.kt
    var soundLanguage by Pref("soundLanguage", "Tamil") // sound track chosen first when a video has it; "" = the video's own choice
}

data class ResumeEntry(val path: String, val pos: Long, val dur: Long, val time: Long, val title: String)

/** Which videos were opened or watched to the end. */
object Seen {
    lateinit var sp: SharedPreferences
    fun opened(path: String) = sp.contains(path)
    fun finished(path: String) = sp.getBoolean(path, false)
    fun open(path: String) { if (!sp.contains(path)) sp.edit().putBoolean(path, false).apply() }
    fun finish(path: String) = sp.edit().putBoolean(path, true).apply()
}

/** Episodes of one show, found by their file names. */
/** [version]: set when the same show is there twice in different qualities (or folders): each is its own series, with the same title. */
class Series(val title: String, val episodes: List<VideoItem>, val version: String? = null, private val showYear: Int? = null) {
    /** Unique among the series: lists, pages and keys use it; [title] stays the show's name for ratings, posters and statistics. */
    val id: String get() = title + (version?.let { " · $it" } ?: "")
    /** Where to go on: the episode in progress, else the first one not finished. */
    val next: VideoItem get() = episodes.filter { Resume.get(it.path) != null }.maxByOrNull { Resume.get(it.path)!!.time } ?: episodes.firstOrNull { !Seen.finished(it.path) } ?: episodes.first()
    val year: Int? get() = showYear ?: episodes.firstNotNullOfOrNull { it.name.year } ?: VideoName.parse(episodes.first().path.substringBeforeLast('/').substringAfterLast('/')).year
    /** "5 episodes (3 to 7)" when the first ones are missing, so nobody takes the numbers for a mistake. */
    val count: String get() {
        val n = episodes.mapNotNull { it.name.episode }
        return "${episodes.size} episodes" + (if (seasons <= 1 && n.isNotEmpty() && n.min() > 1) " (${n.min()} to ${n.max()})" else "") + (version?.let { " · $it" } ?: "")
    }
    val seasons get() = episodes.mapNotNull { it.name.season }.distinct().size
}

/** Length and height of videos the system has no list entry for (USB drives on many TVs). Read once per file. */
object Facts {
    lateinit var sp: SharedPreferences
    private fun key(path: String, size: Long) = "2|$path|$size" // 2: the height is that of the picture class
    fun get(path: String, size: Long): Pair<Long, Int>? = sp.getString(key(path, size), null)?.split("|")?.let { p -> (p[0].toLongOrNull() ?: 0) to (p[1].toIntOrNull() ?: 0) }
    /** Only while [may] is true: reading a drive must never disturb a video that plays from it. */
    suspend fun fill(videos: List<VideoItem>, may: () -> Boolean) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        var fresh = 0
        for (v in videos) {
            if (v.height > 0 || !v.path.startsWith("/") || sp.contains(key(v.path, v.size))) continue
            while (!may()) kotlinx.coroutines.delay(1000)
            val r = android.media.MediaMetadataRetriever()
            val (ms, h) = runCatching {
                r.setDataSource(v.path)
                fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0
                n(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION) to classHeight(n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(), n(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt())
            }.getOrDefault(0L to 0)
            runCatching { r.release() }
            if (!File(v.path).exists()) return@withContext // the drive is gone
            sp.edit().putString(key(v.path, v.size), "$ms|$h").apply()
            if (++fresh % 12 == 0) Resume.changed()
        }
        if (fresh % 12 != 0) Resume.changed()
    }
}

/** Kinds of video that this device's own decoder could not play smoothly. They start with the other way of playing from then on. */
object Slow {
    lateinit var sp: SharedPreferences
    fun has(kind: String) = kind.isNotEmpty() && sp.getBoolean(kind, false)
    fun add(kind: String) { if (kind.isNotEmpty()) sp.edit().putBoolean(kind, true).apply() }
}

object Resume {
    lateinit var sp: SharedPreferences

    private fun parse(path: String, raw: String): ResumeEntry? {
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return null
        return ResumeEntry(path, p[0].toLongOrNull() ?: 0, p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0, p[3])
    }

    fun get(path: String): ResumeEntry? = sp.getString(path, null)?.let { parse(path, it) }

    fun save(path: String, title: String, pos: Long, dur: Long) {
        if (dur <= 0) return
        if (pos < 5_000) return // a film that is just opening must not lose its bookmark
        if (pos > dur * 95 / 100) { sp.edit().remove(path).apply(); Seen.finish(path) } // only the end credits are left
        else sp.edit().putString(path, "$pos|$dur|${System.currentTimeMillis()}|$title").apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { saved++ }
    }
    /** Changes at every saved place: the watched % on cards follows it at once (it waited for the next list reload, 2 to 3 s). */
    var saved by androidx.compose.runtime.mutableIntStateOf(0); private set

    fun forget(path: String) = sp.edit().remove(path).apply()

    /** Changes when the list was edited, so the home screen redraws. */
    var edits by androidx.compose.runtime.mutableIntStateOf(0); private set
    fun changed() { android.os.Handler(android.os.Looper.getMainLooper()).post { edits++ } }
    /** Takes a video off "Continue watching" but keeps its place. Time 0 = not listed; playing it again sets a new time. */
    fun unlist(path: String) {
        val r = get(path) ?: return
        sp.edit().putString(path, "${r.pos}|${r.dur}|0|${r.title}").apply()
        edits++
    }

    /** "Clear all" on Continue watching: every video leaves the list, but each keeps its place. */
    /** True while the Continue row plays its leaving animation; the list is emptied right after. */
    var clearing by androidx.compose.runtime.mutableStateOf(false); private set
    fun clearAll() {
        clearing = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ unlistAll(); clearing = false }, 420)
    }
    fun unlistAll() {
        val e = sp.edit()
        recent().forEach { r -> e.putString(r.path, "${r.pos}|${r.dur}|0|${r.title}") }
        e.apply(); edits++
    }

    fun recent(): List<ResumeEntry> = sp.all
        .mapNotNull { (k, v) -> (v as? String)?.let { parse(k, it) } }
        .filter { it.time > 0 && (!it.path.startsWith("/") || File(it.path).exists()) }
        .sortedByDescending { it.time }.take(20)
}

enum class AspectMode(val label: String) {
    /** Nothing chosen yet: the whole picture. */
    AUTO(""),
    FIT("Whole picture"), CROP("Fill screen"), STRETCH("Stretch"), ORIGINAL("Original size"),
    R16_9("16:9"), R4_3("4:3"), R21_9("21:9");

    companion object { val choices = entries - AUTO }
}

/** Picture size, always centred: 100 % is the size given by the mode. */
data class Zoom(val mode: AspectMode = AspectMode.AUTO, val percent: Float = 100f) {
    companion object { const val MIN = 25f; const val MAX = 400f }
}

/** Black bars that are part of the file, as a share of its height (top and bottom each) and width (each side). */
data class Bars(val top: Float = 0f, val side: Float = 0f)

object BarStore {
    lateinit var sp: SharedPreferences
    private fun key(path: String) = path + "|" + (if (path.startsWith("/")) File(path).length() else 0)
    fun get(path: String): Bars? = sp.getString(key(path), null)?.split("|")?.let { p -> runCatching { Bars(p[0].toFloat(), p[1].toFloat()) }.getOrNull() }
    fun save(path: String, b: Bars) = sp.edit().putString(key(path), "${b.top}|${b.side}").apply()
}

object ZoomStore {
    lateinit var sp: SharedPreferences
    /** Once: "Fit at 100 %" used to be the normal state, now that is Automatic. */
    fun renew() {
        if (sp.getBoolean("auto", false)) return
        val e = sp.edit().putBoolean("auto", true)
        sp.all.forEach { (k, v) -> if ((v as? String)?.startsWith("FIT|100") == true) e.remove(k) }
        e.apply()
    }

    private fun folder(path: String) = "dir:" + path.substringBeforeLast('/')

    fun get(path: String): Zoom = (ShowStore.of(path)?.let { sp.getString(it, null) } ?: sp.getString(path, null) ?: sp.getString(folder(path), null))?.let { raw ->
        runCatching {
            val p = raw.split("|")
            Zoom(AspectMode.valueOf(p[0]), p[1].toFloat())
        }.getOrNull()
    } ?: Zoom()

    private fun raw(z: Zoom) = "${z.mode.name}|${z.percent}"
    fun save(path: String, z: Zoom) { val show = ShowStore.of(path); if (show != null) sp.edit().remove(path).putString(show, raw(z)).apply() else sp.edit().putString(path, raw(z)).apply() }

    /** Whole series: forget the single-video values in this folder so they all follow the folder. */
    fun saveForFolder(path: String, z: Zoom) {
        val dir = path.substringBeforeLast('/')
        val e = sp.edit()
        sp.all.keys.filter { !it.startsWith("dir:") && it.substringBeforeLast('/') == dir }.forEach { e.remove(it) }
        ShowStore.of(path)?.let { e.remove(it) }
        e.putString(folder(path), raw(z)).apply()
    }
}

object Fonts {
    lateinit var dir: File
    /** name shown -> (asset file, family name used by mpv) */
    private val bundled = linkedMapOf(
        // The streaming apps draw subtitles in their own fonts (Netflix Sans, Amazon Ember, SF Pro), which may not be shipped by others;
        // Inter is the free font closest to them, in the semi-bold weight their subtitles have
        "Inter" to ("Inter-SemiBold.ttf" to "Inter SemiBold"),
        "Poppins" to ("Poppins-Medium.ttf" to "Poppins Medium"),
        "Lato Bold" to ("Lato-Bold.ttf" to "Lato"),
        "Fira Sans" to ("FiraSans-Medium.ttf" to "Fira Sans Medium"),
        "Easy to read" to ("AtkinsonHyperlegible-Regular.ttf" to "Atkinson Hyperlegible"),
        "PT Serif" to ("PTSerif-Regular.ttf" to "PT Serif"),
    )
    private val system = linkedMapOf(
        "System" to "sans-serif", "Condensed" to "sans-serif-condensed", "Serif" to "serif",
        "Monospace" to "monospace", "Casual" to "casual", "Cursive" to "cursive"
    )

    /** Call off the main thread. mpv needs real files, so bundled fonts are copied once. */
    fun prepare(ctx: Context) {
        dir.mkdirs()
        bundled.values.forEach { (asset, _) ->
            val f = File(dir, asset)
            if (!f.exists()) runCatching {
                val tmp = File(dir, "$asset.tmp")
                ctx.assets.open("fonts/$asset").use { i -> tmp.outputStream().use { i.copyTo(it) } }
                tmp.renameTo(f)
            }
        }
        // Personal fonts: any .ttf/.otf in a folder called "Fonts" at the top of a drive
        Library.volumes(ctx).forEach { v ->
            File(v.path, "Fonts").listFiles { f -> f.extension.lowercase() in setOf("ttf", "otf") }?.forEach { f ->
                val to = File(dir, "user-${f.name}")
                if (!to.exists()) runCatching { f.copyTo(to) }
            }
        }
    }

    fun names(): List<String> = listOf("Inter") + system.keys + bundled.keys.drop(1) + userFonts().map { it.name.removePrefix("user-") }
    private fun userFonts() = dir.listFiles { f -> f.name.startsWith("user-") }?.sorted().orEmpty()

    fun typeface(name: String, bold: Boolean): Typeface {
        val base = system[name]?.let { Typeface.create(it, Typeface.NORMAL) }
            ?: runCatching { Typeface.createFromFile(File(dir, bundled[name]?.first ?: "user-$name")) }.getOrNull()
            ?: Typeface.SANS_SERIF
        return if (bold) Typeface.create(base, Typeface.BOLD) else base
    }

    fun mpvFamily(name: String): String = system[name] ?: bundled[name]?.second ?: name.substringBeforeLast('.')
}

data class Volume(val name: String, val path: String, val removable: Boolean)
data class Entry(val file: File, val isDir: Boolean)
data class VideoItem(val path: String, val title: String, val duration: Long, val size: Long, val height: Int, val added: Long = 0, val name: VideoName = VideoName(title, null, null, null)) {
    val isNew get() = System.currentTimeMillis() / 1000 - added < 7 * 86_400 && !Seen.opened(path)
    val folder get() = niceFolder(path.substringBeforeLast('/'))
}

object Library {
    private val videoExt = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mts", "wmv", "asf", "flv", "f4v", "rm", "rmvb", "mpg",
        "mpeg", "m2v", "vob", "3gp", "3g2", "ogv", "ogm", "divx", "mxf", "y4m", "hevc", "h264", "h265", "av1", "ivf", "nut", "wtv", "dv"
    )
    private val subExt = setOf("srt", "ass", "ssa", "vtt", "ttml", "sub", "smi")

    fun isVideo(f: File) = f.extension.lowercase() in videoExt

    /** movie2 before movie10 */
    private val natural = Comparator<File> { a, b ->
        val re = Regex("\\d+|\\D+")
        val x = re.findAll(a.name.lowercase()).map { it.value }.toList()
        val y = re.findAll(b.name.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0].isDigit() && y[i][0].isDigit())
                x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
            if (c != 0) return@Comparator c
        }
        x.size - y.size
    }

    fun volumes(ctx: Context): List<Volume> {
        val sm = ctx.getSystemService(StorageManager::class.java)
        val found = sm.storageVolumes.filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { v ->
                val path = when {
                    v.isPrimary -> Environment.getExternalStorageDirectory().path
                    android.os.Build.VERSION.SDK_INT >= 30 -> v.directory?.path
                    else -> v.uuid?.let { "/storage/$it" }
                } ?: return@mapNotNull null
                Volume(if (v.isPrimary) "Internal storage" else v.getDescription(ctx) ?: "USB drive", path, !v.isPrimary)
            }
        // Some TVs mount USB drives without listing them
        val extra = File("/storage").listFiles().orEmpty()
            .filter { it.isDirectory && it.canRead() && it.name !in setOf("emulated", "self") && found.none { v -> v.path == it.path } }
            .map { Volume("USB drive", it.path, true) }
        return (found + extra).also { all -> names = all.associate { it.path to it.name } }
    }
    /** Drives by path, so that no page shows "425A-12BA" as a name. */
    @Volatile var names: Map<String, String> = emptyMap(); private set

    /** Videos on a drive, found by looking at every folder. */
    private fun search(root: File): List<File> {
        val out = ArrayList<File>()
        fun look(d: File, deep: Int) {
            for (f in d.listFiles().orEmpty()) {
                if (out.size >= 5000) return
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) { if (deep > 0 && f.name != "Android" && f.name != "LOST.DIR" && f.name != "System Volume Information") look(f, deep - 1) } else if (isVideo(f)) out += f
            }
        }
        look(root, 7)
        return out
    }

    fun sort(videos: List<VideoItem>): List<VideoItem> {
        val up = when (Prefs.sortBy) {
            0 -> videos.sortedWith { x, y -> natural.compare(File(x.title), File(y.title)) }
            2 -> videos.sortedBy { it.size }
            3 -> videos.sortedBy { it.duration }
            else -> videos.sortedBy { it.added }
        }
        return if (Prefs.sortDown) up.reversed() else up
    }

    fun series(videos: List<VideoItem>): List<Series> = videos.filter { it.name.episode != null }
        .groupBy { it.name.title.lowercase() }.values.flatMap { g ->
            // Every version of a show has the same name, year and seasons, so all of them are looked up as one show
            // (two copies of Avatar got two different IMDb ratings: one folder named the year, the other did not)
            val title = g.first().name.title
            val year = g.firstNotNullOfOrNull { it.name.year } ?: g.firstNotNullOfOrNull { VideoName.parse(it.path.substringBeforeLast('/').substringAfterLast('/')).year }
            FilmInfo.seasons[title.lowercase()] = g.map { it.name.season ?: 1 }.toSortedSet()
            versions(g).map { (v, list) -> Triple(v, list, title to year) }
        }.filter { it.second.size > 1 }
        .map { (v, list, ty) -> Series(ty.first, list.sortedWith(compareBy({ it.name.season }, { it.name.episode })), v, ty.second) }

    /**
     * One show can be on the phone twice (the user downloaded it in two qualities): then every episode came twice in one series.
     * Exact copies (same episode, same size) count once; otherwise each quality (or, at the same quality, each folder) is its own series.
     */
    private fun versions(g: List<VideoItem>): List<Pair<String?, List<VideoItem>>> {
        fun ep(v: VideoItem) = (v.name.season ?: 1) to v.name.episode
        fun repeats(list: List<VideoItem>) = list.groupBy { ep(it) }.any { it.value.size > 1 }
        val one = g.distinctBy { Triple(it.name.season ?: 1, it.name.episode, it.size) }
        if (!repeats(one)) return listOf(null to one)
        val byQuality = one.groupBy { qualityText(it.height) ?: "" }
        val key: (VideoItem) -> String = if (byQuality.size > 1 && byQuality.values.none { repeats(it) }) { v -> qualityText(v.height) ?: "" }
            else { v -> folderName(v.path.substringBeforeLast('/')) }
        return one.groupBy(key).map { (k, list) -> k.ifEmpty { null } to list }
    }

    /** Folders (only those with videos somewhere inside) and videos. [known] = videos the system has indexed, which makes it quick. */
    fun list(dir: File, known: Set<String> = emptySet()): List<Entry> {
        val all = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }
        return all.filter { it.isDirectory && it.name != "Android" && hasVideos(it, known) }.sortedWith(natural).map { Entry(it, true) } + videosIn(all)
    }
    private fun videosIn(files: List<File>) = files.filter { it.isFile && isVideo(it) }.sortedWith(natural).map { Entry(it, false) }

    private fun hasVideos(dir: File, known: Set<String>): Boolean {
        val start = dir.path + "/"
        if (known.any { it.startsWith(start) }) return true
        // Not indexed (some USB drives): look inside, but never for long
        var left = 1500
        fun look(d: File, deep: Int): Boolean {
            val files = d.listFiles() ?: return false
            left -= files.size
            if (files.any { it.isFile && isVideo(it) }) return true
            return deep > 0 && files.any { left > 0 && it.isDirectory && !it.name.startsWith(".") && look(it, deep - 1) }
        }
        return look(dir, 4)
    }

    fun siblings(path: String): List<String> =
        File(path).parentFile?.let { d -> videosIn(d.listFiles().orEmpty().filter { !it.name.startsWith(".") }).map { it.file.path } }.orEmpty()

    /** Every video the system knows about, newest first. */
    fun videos(ctx: Context): List<VideoItem> = runCatching {
        val out = ArrayList<VideoItem>()
        @Suppress("DEPRECATION") val data = MediaStore.Video.Media.DATA
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(data, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.DATE_ADDED, if (android.os.Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.ORIENTATION else MediaStore.Video.Media.DATE_ADDED),
            null, null, MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue
                val name = VideoName.parse(File(path).nameWithoutExtension, folderName(path.substringBeforeLast('/')))
                out += VideoItem(path, name.text, c.getLong(1), c.getLong(2), classHeight(c.getInt(3), c.getInt(4)), c.getLong(5), name)
                // Tall videos open upright (PlayerActivity.open); a turned recording swaps width and height
                val turned = android.os.Build.VERSION.SDK_INT >= 29 && c.getInt(6) % 180 == 90
                val (w, h) = if (turned) c.getInt(4) to c.getInt(3) else c.getInt(3) to c.getInt(4)
                if (w > 0 && h > w) TallVideos.paths.add(path) else TallVideos.paths.remove(path)
            }
        }
        out
    }.getOrDefault(emptyList()).let { listed ->
        // Many TVs never list what is on a USB drive
        val known = listed.map { it.path }.toHashSet()
        val more = volumes(ctx).filter { it.removable || listed.isEmpty() }.flatMap { v -> runCatching { search(File(v.path)) }.getOrDefault(emptyList()) }.filter { it.path !in known }.map { f ->
            val size = f.length(); val facts = Facts.get(f.path, size)
            val name = VideoName.parse(f.nameWithoutExtension, folderName(f.parent.orEmpty()))
            VideoItem(f.path, name.text, facts?.first?.takeIf { it > 0 } ?: Resume.get(f.path)?.dur ?: 0, size, facts?.second ?: 0, f.lastModified() / 1000, name)
        }
        if (more.isEmpty()) listed else (listed + more).sortedByDescending { it.added }
    }

    /** Subtitle files that belong to this video: same start of name, or the only video in the folder. */
    fun subtitlesFor(ctx: Context, path: String): List<File> {
        val private = privateSubs(ctx, path).listFiles().orEmpty().filter { it.extension.lowercase() in subExt }.sortedBy { it.name }
        if (!path.startsWith("/")) return private
        val video = File(path)
        val dir = video.parentFile ?: return private
        val base = video.nameWithoutExtension.lowercase()
        val files = dir.listFiles().orEmpty()
        val onlyVideo = files.count { it.isFile && isVideo(it) } == 1
        val nested = files.filter { it.isDirectory && it.name.lowercase() in setOf("subs", "subtitles", "sub") }
            .flatMap { it.listFiles().orEmpty().toList() }
        return (files.toList() + nested)
            .filter { it.isFile && it.extension.lowercase() in subExt && (onlyVideo || belongs(it.name.lowercase(), base)) }
            .sortedBy { it.name }.take(30) + private
    }

    /** "show 1.en.srt" belongs to "show 1", "show 10.srt" does not. */
    private fun belongs(sub: String, base: String) = sub.startsWith(base) && sub.getOrNull(base.length)?.isLetterOrDigit() != true

    /** Downloaded subtitles for videos whose own folder cannot be written to. */
    fun privateSubs(ctx: Context, path: String): File {
        val id = java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return File(ctx.filesDir, "subtitles/$id")
    }
}

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Settings to a file and back, to take them to another phone or tablet: every setting with its type, and the app icon.
 * Import writes them and starts the app again, so every screen reads them fresh.
 */
object SettingsBackup {
    private val skip = setOf("updateAsked") // belongs to this device's update state, not to the settings

    fun export(ctx: android.content.Context, uri: android.net.Uri): Boolean = runCatching {
        val prefs = org.json.JSONObject()
        Prefs.sp.all.forEach { (k, v) ->
            if (k in skip || v == null) return@forEach
            val t = when (v) { is Int -> "i"; is Boolean -> "b"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> return@forEach }
            prefs.put(k, org.json.JSONObject().put("t", t).put("v", v))
        }
        val j = org.json.JSONObject().put("app", "Pulse Player").put("format", 1).put("version", BuildConfig.VERSION_NAME)
            .put("icon", AppIcon.current(ctx).key).put("settings", prefs)
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(j.toString(2).toByteArray()) }
    }.isSuccess

    /** Null when it worked, else a short message. */
    fun import(ctx: android.content.Context, uri: android.net.Uri): String? {
        val j = runCatching { org.json.JSONObject(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }.getOrNull()
            ?: return "This file cannot be read."
        if (j.optString("app") != "Pulse Player") return "This is not a Pulse Player settings file."
        val s = j.optJSONObject("settings") ?: return "This file has no settings."
        // The other device ends up exactly like this one: what the file does not name goes back to its default
        val kept = Prefs.sp.all.filterKeys { it in skip }
        val e = Prefs.sp.edit().clear()
        kept.forEach { (k, v) -> if (v is String) e.putString(k, v) }
        s.keys().forEach { k ->
            if (k in skip) return@forEach
            val o = s.optJSONObject(k) ?: return@forEach
            when (o.optString("t")) {
                "i" -> e.putInt(k, o.optInt("v")); "b" -> e.putBoolean(k, o.optBoolean("v")); "l" -> e.putLong(k, o.optLong("v"))
                "f" -> e.putFloat(k, o.optDouble("v").toFloat()); "s" -> e.putString(k, o.optString("v"))
            }
        }
        e.commit()
        j.optString("icon").takeIf { k -> AppIcon.all.any { it.key == k } }?.let { AppIcon.set(ctx, it) }
        return null
    }

    /** Start again with the imported settings. */
    fun restart(ctx: android.content.Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
        ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }
}

/** Videos the system knows to be taller than wide: they open upright, without turning the screen first. */
object TallVideos { val paths: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet() }
