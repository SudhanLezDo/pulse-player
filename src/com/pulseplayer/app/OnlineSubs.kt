package com.pulseplayer.app

import android.content.Context
import android.net.Uri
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
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class OnlineSub(
    val fileId: Long, val language: String, val release: String, val downloads: Int,
    val exactMatch: Boolean, val machineMade: Boolean, val hearingImpaired: Boolean
)

/** What the file name says: "Show.Name.S02E05.1080p.mkv" is Show Name, season 2, episode 5. */
data class VideoName(val title: String, val season: Int?, val episode: Int?, val year: Int?) {
    val text get() = title + if (season != null && episode != null) " S%02dE%02d".format(season, episode) else year?.let { " $it" } ?: ""

    companion object {
        private val EPISODE = Regex("(?i)(?<![a-z0-9])(?:s(\\d{1,2})[ ._-]*e(\\d{1,3})|(\\d{1,2})x(\\d{2,3}))(?!\\d)")
        private val YEAR = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d|x\\d)")
        private val NOISE = Regex("(?i)(?<![a-z0-9])(?:2160p|1080p|720p|480p|4k|uhd|bluray|blu-ray|brrip|bdrip|webrip|web-dl|web|hdrip|hdtv|dvdrip|dvdscr|x264|x265|h264|h265|hevc|remux|proper|extended|unrated|10bit|8bit|hdr|hdr10|uncut|s\\d{2})(?![a-z0-9])")
        private val SITE = Regex("(?i)^\\s*(?:\\[[^]]*]\\s*)?www\\.\\S+\\s*-\\s*")
        private fun clean(s: String) = s.replace(Regex("\\[[^]]*]|\\([^)]*\\)"), " ").replace(Regex("[._\\[\\]()-]+"), " ").replace(Regex("\\s+"), " ").trim()

        fun parse(input: String, folder: String = ""): VideoName {
            val raw = input.replace(SITE, "")
            val ep = EPISODE.find(raw)
            // A year at the very start is the title itself ("2012", "1917")
            val year = YEAR.findAll(raw).lastOrNull { it.range.first > 0 && clean(raw.take(it.range.first)).isNotEmpty() }
            val noise = NOISE.find(raw)
            val end = listOfNotNull(ep?.range?.first, year?.range?.first, noise?.range?.first).minOrNull() ?: raw.length
            val title = clean(raw.take(end)).ifEmpty { clean(folder) }.ifEmpty { clean(raw) }
            val g = ep?.groupValues
            return VideoName(title.replaceFirstChar { c -> c.uppercase() }, g?.let { (it[1] + it[3]).toInt() }, g?.let { (it[2] + it[4]).toInt() }, year?.value?.toInt())
        }
    }
}

/** Finds subtitles on OpenSubtitles.com and saves them next to the video. */
object OnlineSubs {
    private const val API = "https://api.opensubtitles.com/api/v1"
    private const val MAX_BYTES = 8_000_000

    var results by mutableStateOf<List<OnlineSub>>(emptyList()); private set
    var status by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var languages by mutableStateOf<List<Pair<String, String>>>(emptyList()); private set
    var words by mutableStateOf(""); private set

    fun languageLabel(code: String) = if (code == "all") "All languages"
        else languages.firstOrNull { it.first == code }?.second ?: java.util.Locale.forLanguageTag(code).displayLanguage

    /** A new video: forget the last search. */
    fun reset(path: String, title: String) {
        results = emptyList(); status = ""
        words = VideoName.parse(title, if (path.startsWith("/")) File(path).parentFile?.name.orEmpty() else "").text
    }

    suspend fun loadLanguages() {
        if (languages.isNotEmpty()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val a = call("GET", "$API/infos/languages").getJSONArray("data")
                (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("language_code").lowercase() to it.getString("language_name") }.sortedBy { it.second }
            }
        }.onSuccess { languages = it }.onFailure { if (it is CancellationException) throw it else status = message(it) }
    }

    suspend fun search(path: String, newWords: String = words) {
        if (busy) return
        words = newWords.trim()
        if (BuildConfig.SUBTITLE_KEY.isEmpty()) { status = "Online subtitles are not set up yet"; return }
        busy = true; results = emptyList(); status = "Searching…"
        try {
            val name = VideoName.parse(words)
            val found = withContext(Dispatchers.IO) {
                val hash = if (path.startsWith("/")) runCatching { movieHash(File(path)) }.getOrNull() else null
                find(name, hash, name.year).ifEmpty { if (name.year != null) find(name, hash, null) else emptyList() }
            }
            results = found
            status = if (found.isEmpty()) "Nothing found. Try other words or another language." else ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = message(e)
        } finally {
            busy = false
        }
    }

    private fun find(name: VideoName, hash: String?, year: Int?): List<OnlineSub> {
        // The service wants lower-case values and parameters in alphabetical order
        val params = sortedMapOf("query" to name.title.lowercase())
        if (Prefs.subLanguage != "all") params["languages"] = Prefs.subLanguage
        if (hash != null) params["moviehash"] = hash
        if (name.season != null && name.episode != null) {
            params["season_number"] = "${name.season}"; params["episode_number"] = "${name.episode}"
        } else if (year != null) params["year"] = "$year"
        val query = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val data = call("GET", "$API/subtitles?$query").optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).mapNotNull { i ->
            val a = data.getJSONObject(i).optJSONObject("attributes") ?: return@mapNotNull null
            val files = a.optJSONArray("files") ?: return@mapNotNull null
            if (files.length() != 1) return@mapNotNull null // split over several CDs: would not fit one video file
            val f = files.getJSONObject(0)
            OnlineSub(
                f.getLong("file_id"), a.optString("language").lowercase(),
                a.optString("release").takeIf { it.isNotBlank() && it != "null" } ?: f.optString("file_name", "Subtitle"),
                a.optInt("download_count"), a.optBoolean("moviehash_match"),
                a.optBoolean("ai_translated") || a.optBoolean("machine_translated"), a.optBoolean("hearing_impaired")
            )
        }.sortedWith(compareByDescending<OnlineSub> { it.exactMatch }.thenBy { it.machineMade }.thenByDescending { it.downloads })
    }

    /** @return the saved file and whether it is next to the video; null when it failed ([status] says why). */
    suspend fun download(ctx: Context, sub: OnlineSub, path: String): Pair<File, Boolean>? {
        if (busy) return null
        busy = true; status = "Downloading…"
        try {
            val saved = withContext(Dispatchers.IO) {
                val answer = call("POST", "$API/download", JSONObject().put("file_id", sub.fileId).put("sub_format", "srt"))
                val link = answer.getString("link")
                if (!link.startsWith("https://")) throw IOException("Unexpected download address")
                val c = URL(link).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", userAgent)
                val bytes = c.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw IOException("The file is too large to be a subtitle")
                    }
                    out.toByteArray()
                }
                if (!String(bytes, Charsets.UTF_8).contains("-->")) throw IOException("The downloaded file is not a subtitle")
                save(ctx, bytes, path, sub.language)
            }
            status = ""
            return saved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = message(e)
            return null
        } finally {
            busy = false
        }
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

    /** OpenSubtitles' fingerprint of a file: size plus the 64-bit sums of its first and last 64 KB. */
    private fun movieHash(f: File): String? {
        val chunk = 65536
        val size = f.length()
        if (size < chunk * 2) return null
        var sum = size
        RandomAccessFile(f, "r").use { r ->
            for (start in longArrayOf(0, size - chunk)) {
                val b = ByteArray(chunk)
                r.seek(start); r.readFully(b)
                val longs = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
                while (longs.hasRemaining()) sum += longs.get()
            }
        }
        return "%016x".format(sum)
    }

    private val userAgent = "PulsePlayer v${BuildConfig.VERSION_NAME}"

    private class ServiceError(val code: Int, text: String) : IOException(text)

    private fun call(method: String, url: String, body: JSONObject? = null): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("Api-Key", BuildConfig.SUBTITLE_KEY)
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ServiceError(code, runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty())
            return JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    private fun message(e: Throwable): String = when {
        e is ServiceError && e.code in setOf(401, 403) -> "OpenSubtitles refused the app's key"
        e is ServiceError && e.code == 406 -> e.message?.ifBlank { null } ?: "Today's download limit is used up. Try again tomorrow."
        e is ServiceError && e.code == 429 -> "Too many requests. Wait a few seconds and try again."
        e is ServiceError -> "OpenSubtitles is not available right now (${e.code})"
        e is java.net.UnknownHostException || e is java.net.ConnectException -> "No internet connection"
        e is java.net.SocketTimeoutException -> "The connection is too slow. Try again."
        else -> e.message ?: "Something went wrong"
    }
}
