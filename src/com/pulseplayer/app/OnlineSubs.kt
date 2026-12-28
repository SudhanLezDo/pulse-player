package com.pulseplayer.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class OnlineSub(val url: String, val language: String, val release: String, val score: Int)
/** A film or show the name could mean. */
data class TitleMatch(val id: String, val name: String, val year: String, val series: Boolean)

/** What the file name says: "Show.Name.S02E05.1080p.mkv" is Show Name, season 2, episode 5. */
data class VideoName(val title: String, val season: Int?, val episode: Int?, val year: Int?) {
    val text get() = title + if (season != null && episode != null) " S%02dE%02d".format(season, episode) else year?.let { " $it" } ?: ""

    companion object {
        private val EPISODE = Regex("(?i)(?<![a-z0-9])(?:s(\\d{1,2})[ ._-]*e(\\d{1,3})|(\\d{1,2})x(\\d{2,3}))(?!\\d)")
        private val YEAR = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d|x\\d)")
        private val NOISE = Regex("(?i)(?<![a-z0-9])(?:2160p|1080p|720p|480p|4k|uhd|bluray|blu-ray|brrip|bdrip|webrip|web-dl|web|hdrip|hdtv|dvdrip|dvdscr|x264|x265|h264|h265|hevc|remux|proper|extended|unrated|10bit|8bit|hdr|hdr10|uncut|s\\d{2})(?![a-z0-9])")
        private val SITE = Regex("(?i)^\\s*(?:\\[[^]]*]\\s*)?www\\.[a-z0-9.-]*?\\.[a-z]{2,10}(?:[\\s_]*-+[\\s_]*|[\\s_]+)")
        private fun clean(s: String) = s.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), " ").replace(Regex("[._\\[\\]()-]+"), " ").replace(Regex("\\s+"), " ").trim()

        fun parse(input: String, folder: String = ""): VideoName {
            val raw = input.replace(SITE, "")
            val ep = EPISODE.find(raw)
            // A year at the very start is the title itself ("2012", "1917")
            val year = YEAR.findAll(raw).lastOrNull { it.range.first > 0 && clean(raw.take(it.range.first)).isNotEmpty() }
            val noise = NOISE.find(raw)
            val end = listOfNotNull(ep?.range?.first, year?.range?.first, noise?.range?.first).minOrNull() ?: raw.length
            val title = clean(raw.take(end)).ifEmpty { clean(folder) }.ifEmpty { clean(raw) }.ifEmpty { clean(input) }.ifEmpty { input }
            val g = ep?.groupValues
            return VideoName(title.replaceFirstChar { c -> c.uppercase() }, g?.let { (it[1] + it[3]).toInt() }, g?.let { (it[2] + it[4]).toInt() }, year?.value?.toInt())
        }
    }
}

/**
 * Finds subtitles and saves them next to the video. No account or key is needed: the title is looked up in Cinemeta and
 * the subtitles come from OpenSubtitles, both through Stremio's public add-ons.
 */
object OnlineSubs {
    const val TITLES = "https://v3-cinemeta.strem.io"
    private const val SUBTITLES = "https://opensubtitles-v3.strem.io"
    private const val MAX_BYTES = 8_000_000

    /** Everything found, all languages together. */
    var found by mutableStateOf<List<OnlineSub>>(emptyList()); private set
    var matches by mutableStateOf<List<TitleMatch>>(emptyList()); private set
    var match by mutableStateOf<TitleMatch?>(null); private set
    var status by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var words by mutableStateOf(""); private set

    /** Languages that exist for this video: the preferred one first, then the ones with the most subtitles. */
    val languages: List<String> get() = found.groupBy { it.language }.entries.sortedWith(compareByDescending<Map.Entry<String, List<OnlineSub>>> { it.key == Prefs.subLanguage }.thenByDescending { it.value.size }).map { it.key }
    val language: String? get() = languages.let { l -> if (Prefs.subLanguage in l) Prefs.subLanguage else if ("eng" in l) "eng" else l.firstOrNull() }
    val results: List<OnlineSub> get() = language.let { l -> found.filter { it.language == l } }

    private val special = mapOf("pob" to "Portuguese (Brazil)", "zht" to "Chinese (traditional)", "zho" to "Chinese", "spl" to "Spanish (Latin America)", "spn" to "Spanish (Spain)")
    fun languageLabel(code: String): String = special[code] ?: java.util.Locale(code).displayLanguage.replaceFirstChar { it.uppercase() }
    /** Other players know "en" better than "eng". */
    private fun shortCode(code: String): String = when (code) { "pob" -> "pt-BR"; "zht" -> "zh-TW"; "spl", "spn" -> "es"
        else -> java.util.Locale.getISOLanguages().firstOrNull { runCatching { java.util.Locale(it).isO3Language == code }.getOrDefault(false) } ?: code }

    /** A new video: forget the last search. */
    fun reset(path: String, title: String) {
        found = emptyList(); matches = emptyList(); match = null; status = ""
        words = VideoName.parse(title, if (path.startsWith("/")) File(path).parentFile?.name.orEmpty() else "").text
    }

    suspend fun search(path: String, newWords: String = words) = work("Searching…") {
        words = newWords.trim()
        found = emptyList(); matches = emptyList(); match = null
        val name = VideoName.parse(words)
        val year = name.year ?: if (path.startsWith("/")) VideoName.parse(File(path).parentFile?.name.orEmpty()).year else null
        val series = name.episode != null
        val sorted = withContext(Dispatchers.IO) { ranked(name.title, series, year).ifEmpty { ranked(name.title, !series, year) } }
        matches = sorted.take(5)
        val best = sorted.firstOrNull()
        // Only go on by itself when the name fits; a wrong film would give wrong subtitles
        val fits = best != null && fits(best, name.title)
        if (fits) load(best!!, name, path) else status = if (best == null) "No film or show with this name." else "Which one is it?"
    }

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun fits(m: TitleMatch, title: String) = plain(m.name).let { it.contains(plain(title)) || plain(title).contains(it) }
    /** Same name and year, then same name, then same year, then the site's own order. */
    private fun ranked(title: String, series: Boolean, year: Int?) = titles(title, series).sortedByDescending {
        (if (plain(it.name) == plain(title)) 2 else 0) + (if (year != null && it.year.startsWith("$year")) (if (plain(it.name).contains(plain(title))) 3 else 1) else 0)
    }
    /** The film or show with this name, or null when nothing fits. Call off the main thread. */
    fun lookup(title: String, series: Boolean, year: Int?): TitleMatch? = ranked(title, series, year).firstOrNull()?.takeIf { fits(it, title) }
    /** Every film or show that could be meant, best first. */
    fun candidates(title: String, series: Boolean, year: Int?): List<TitleMatch> = ranked(title, series, year).filter { fits(it, title) }

    /** The user picked another film or show with the same name. */
    suspend fun choose(path: String, m: TitleMatch) = work("Searching…") { load(m, VideoName.parse(words), path) }

    private suspend fun load(m: TitleMatch, name: VideoName, path: String) {
        match = m; found = emptyList()
        val id = if (m.series) "series/${m.id}:${name.season ?: 1}:${name.episode ?: 1}" else "movie/${m.id}"
        val file = path.substringAfterLast('/').lowercase()
        found = withContext(Dispatchers.IO) {
            val a = get("$SUBTITLES/subtitles/$id.json").optJSONArray("subtitles") ?: JSONArray()
            (0 until a.length()).mapNotNull { i ->
                val s = a.getJSONObject(i)
                val url = s.optString("url")
                if (!url.startsWith("https://")) return@mapNotNull null
                val release = listOf("movieReleaseName", "subtitleFileName").map { s.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" } ?: m.name
                OnlineSub(url, s.optString("lang").lowercase().ifEmpty { "und" }, release.trim(), similarity(file, release.lowercase()))
            }.distinctBy { it.url }.sortedByDescending { it.score }
        }
        status = if (found.isEmpty()) "No subtitles for this one yet." else ""
    }

    /**
     * The other episodes of a series, after a subtitle was chosen for one: for each, the best match of the same show and language,
     * saved like a chosen one. Runs quietly, without touching the search shown in the player. Returns how many were saved.
     */
    suspend fun fetchSeries(ctx: Context, m: TitleMatch, language: String, paths: List<String>, progress: (Int) -> Unit): Int = withContext(Dispatchers.IO) {
        var saved = 0
        paths.forEachIndexed { i, p ->
            runCatching {
                val name = VideoName.parse(File(p).nameWithoutExtension)
                val a = get("$SUBTITLES/subtitles/series/${m.id}:${name.season ?: 1}:${name.episode ?: 1}.json").optJSONArray("subtitles") ?: JSONArray()
                val file = p.substringAfterLast('/').lowercase()
                val best = (0 until a.length()).map { a.getJSONObject(it) }
                    .filter { it.optString("lang").lowercase() == language && it.optString("url").startsWith("https://") }
                    .maxByOrNull { s -> similarity(file, listOf("movieReleaseName", "subtitleFileName").map { s.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty().lowercase()) }
                    ?: return@runCatching
                val bytes = bytes(best.optString("url"))
                if (String(bytes, Charsets.UTF_8).contains("-->")) { save(ctx, bytes, p, shortCode(language)); saved++ }
            }
            withContext(Dispatchers.Main) { progress(i + 1) }
        }
        saved
    }

    private val SPLIT = Regex("[^a-z0-9]+")
    private val SOURCE = setOf("bluray", "brrip", "bdrip", "web", "webrip", "dl", "hdtv", "dvdrip", "hdrip", "cam", "remux", "nf", "amzn", "dsnp")
    /** Subtitles made for the same release are in time with the picture: same source counts most, then shared words. */
    private fun similarity(file: String, release: String): Int {
        val f = file.split(SPLIT).toSet(); val r = release.split(SPLIT).toSet()
        return (f intersect r intersect SOURCE).size * 4 + (f intersect r).size
    }

    private fun titles(title: String, series: Boolean): List<TitleMatch> {
        val type = if (series) "series" else "movie"
        val a = get("$TITLES/catalog/$type/top/search=${URLEncoder.encode(title, "UTF-8").replace("+", "%20")}.json").optJSONArray("metas") ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { m ->
            val id = m.optString("imdb_id").ifEmpty { m.optString("id") }
            if (!id.startsWith("tt")) null else TitleMatch(id, m.optString("name"), m.optString("releaseInfo").takeIf { it != "null" }.orEmpty(), series)
        }
    }

    private suspend fun work(label: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true; status = label
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { status = message(e) } finally { busy = false }
    }

    /** @return the saved file and whether it is next to the video; null when it failed ([status] says why). */
    suspend fun download(ctx: Context, sub: OnlineSub, path: String): Pair<File, Boolean>? {
        var saved: Pair<File, Boolean>? = null
        work("Downloading…") {
            saved = withContext(Dispatchers.IO) {
                val bytes = bytes(sub.url)
                val text = String(bytes, Charsets.UTF_8)
                if (!text.contains("-->")) throw IOException("This file is not a subtitle. Try another one.")
                save(ctx, bytes, path, shortCode(sub.language))
            }
            status = ""
        }
        return saved
    }

    /** Next to the video as "Movie.en.srt", so any other player finds it too. Some TVs mount drives read-only: then keep it in the app. */
    private fun save(ctx: Context, bytes: ByteArray, path: String, language: String): Pair<File, Boolean> {
        val video = File(path)
        if (path.startsWith("/")) {
            runCatching { write(video.parentFile!!, video.nameWithoutExtension, language, bytes) }.getOrNull()?.let { return it to true }
        }
        val base = if (path.startsWith("/")) video.nameWithoutExtension else "subtitle"
        return write(Library.privateSubs(ctx, path).apply { mkdirs() }, base, language, bytes) to false
    }

    private fun write(dir: File, base: String, language: String, bytes: ByteArray): File {
        val lang = language.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "und" }
        var file = File(dir, "$base.$lang.srt")
        var n = 2
        while (file.exists()) { // never overwrite a subtitle that is already there
            if (file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) return file
            file = File(dir, "$base.$lang.${n++}.srt")
        }
        val tmp = File(dir, ".${file.name}.part")
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() } // a USB drive may be pulled out at any time
            if (!tmp.renameTo(file)) throw IOException("Could not save the file")
        } finally {
            tmp.delete()
        }
        return file
    }

    private val userAgent = "PulsePlayer/${BuildConfig.VERSION_NAME}"
    private class ServiceError(val code: Int) : IOException("HTTP $code")

    fun get(url: String) = JSONObject(String(bytes(url), Charsets.UTF_8))

    private fun bytes(url: String): ByteArray {
        var last: IOException? = null
        repeat(2) { // mobile networks drop connections now and then
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 12_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", userAgent)
                if (c.responseCode !in 200..299) throw ServiceError(c.responseCode)
                return c.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw IOException("The answer is too large")
                    }
                    out.toByteArray()
                }
            } catch (e: ServiceError) { throw e } catch (e: IOException) { last = e } finally { c.disconnect() }
        }
        throw last!!
    }

    private fun message(e: Throwable): String = when (e) {
        is ServiceError -> if (e.code == 404) "Nothing found for this one." else "The subtitle service is not available right now. Try again later."
        is java.net.UnknownHostException, is java.net.ConnectException -> "No internet connection."
        is java.net.SocketTimeoutException -> "The connection is too slow. Try again."
        is org.json.JSONException -> "The subtitle service gave no useful answer. Try again later."
        else -> e.message ?: "Something went wrong. Try again."
    }
}
