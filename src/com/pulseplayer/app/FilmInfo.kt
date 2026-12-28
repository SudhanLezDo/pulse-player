package com.pulseplayer.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** What the internet knows about a film or show. [episodes]: "season:episode" to its name. */
class Film(val year: String, val rating: String, val genres: String, val about: String, val episodes: Map<String, String>, val name: String = "", val poster: String = "", val episodeRatings: Map<String, String> = emptyMap())

/**
 * IMDb rating, year and story from Cinemeta, the free service that also names films for the subtitle search.
 * Asked only when a page with the information is opened, then kept on the device for a month. Can be switched off.
 */
object FilmInfo {
    private const val DAY = 24 * 3600_000L
    /** The seasons on the phone for each show (lower-case name): the show that has them is the one meant. */
    val seasons = java.util.concurrent.ConcurrentHashMap<String, Set<Int>>()

    private fun file(ctx: Context, key: String): File {
        val id = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return File(File(ctx.filesDir, "films").apply { mkdirs() }, id)
    }

    /** Answers already read in this run, so a page can show them in its first picture. */
    private val memory = java.util.concurrent.ConcurrentHashMap<String, Film>()
    private fun key(title: String, year: Int?, series: Boolean) = "$series|${title.lowercase()}|$year"
    fun peek(title: String, year: Int?, series: Boolean): Film? = memory[key(title, year, series)]

    /** Reads (and if needed fetches) the given titles one after the other, before anybody looks at them. */
    suspend fun warm(ctx: Context, titles: List<Triple<String, Int?, Boolean>>) {
        if (!Prefs.filmInfo) return
        titles.distinct().forEach { (t, y, s) -> if (allowed(t, y, s, known = true) && peek(t, y, s) == null) get(ctx, t, y, s) }
    }

    /**
     * What may be looked up online (only its title and year are sent): a series, a name with a year, or, from the Movies shelf
     * ([known]), a long video whose name does not look like a camera or phone recording. Personal videos never leave the phone.
     */
    fun allowed(title: String, year: Int?, series: Boolean, known: Boolean): Boolean {
        if (title.isBlank()) return false
        if (series || year != null) return true
        return known && !personal.containsMatchIn(title.trim())
    }
    private val personal = Regex("^(vid|img|pxl|mov|dsc|dji|gopr|rec|screen[ _-]?record(ing)?|whatsapp[ _-]?video|video|record(ing)?|capture|camera)[-_ ]*\\d|^[\\d _.-]+$|\\d{8}[-_ ]?\\d{4,6}", RegexOption.IGNORE_CASE)

    suspend fun get(ctx: Context, title: String, year: Int?, series: Boolean): Film? = withContext(Dispatchers.IO) {
        get0(ctx, title, year, series)?.also { memory[key(title, year, series)] = it }
    }
    private suspend fun get0(ctx: Context, title: String, year: Int?, series: Boolean): Film? = withContext(Dispatchers.IO) {
        val f = file(ctx, key(title, year, series))
        val age = System.currentTimeMillis() - f.lastModified()
        // An empty file means "not known": asked again the next day. Found without a rating yet (new series): again after two days.
        // (A series without a rating stayed like that for weeks; the user missed it.)
        if (f.exists()) {
            val old = if (f.length() == 0L) null else read(f)
            // Answers saved before posters were kept are asked again once, so the poster comes too
            // A show chosen before the seasons were known (or for other seasons) is chosen again: Avatar got the new show with one season
            val asked = if (series) need(title) else ""
            val text = f.readText()
            val keep = when { f.length() == 0L -> 1; old != null && old.rating.isEmpty() -> 2; !text.contains("\"poster\"") || !text.contains("\"ratings\"") -> 0
                series && asked.isNotEmpty() && !text.contains("\"for\":\"$asked\"") -> 0; else -> 30 }
            if (age < keep * DAY) return@withContext old
        }
        try {
            val all = OnlineSubs.candidates(title, series, year)
            if (all.isEmpty()) { f.writeText(""); return@withContext null }
            fun meta(m: TitleMatch) = OnlineSubs.get("${OnlineSubs.TITLES}/meta/${if (series) "series" else "movie"}/${m.id}.json").getJSONObject("meta")
            // Several shows with one name (Avatar: the cartoon and the new one): the first that has every season on the phone
            val want = if (series) seasons[title.lowercase()].orEmpty() else emptySet()
            var meta = meta(all.first())
            if (want.isNotEmpty() && !has(meta, want)) all.drop(1).take(3).firstNotNullOfOrNull { m -> runCatching { meta(m) }.getOrNull()?.takeIf { has(it, want) } }?.let { meta = it }
            f.writeText(short(meta).put("for", if (series) need(title) else "").toString())
            read(f)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (f.exists()) read(f) else null } // offline: the old answer is better than none
    }

    private fun need(title: String) = seasons[title.lowercase()].orEmpty().joinToString(",")
    private fun has(meta: JSONObject, want: Set<Int>): Boolean {
        val v = meta.optJSONArray("videos") ?: return false
        val there = (0 until v.length()).map { v.getJSONObject(it).optInt("season") }.toSet()
        return there.containsAll(want)
    }

    private fun JSONObject.text(key: String) = optString(key).takeIf { it != "null" }.orEmpty().trim()

    /** Only what is shown; the full answer is many times larger. */
    private fun short(m: JSONObject): JSONObject {
        val names = JSONObject(); val ratings = JSONObject()
        val v = m.optJSONArray("videos") ?: JSONArray()
        for (i in 0 until v.length()) v.getJSONObject(i).let { e ->
            val key = "${e.optInt("season")}:${if (e.has("episode")) e.optInt("episode") else e.optInt("number")}"
            val name = e.text("name").ifEmpty { e.text("title") }
            if (name.isNotEmpty()) names.put(key, name)
            e.text("rating").takeIf { it.isNotEmpty() && it != "0" }?.let { ratings.put(key, it) } // each episode's own rating
        }
        val g = m.optJSONArray("genres") ?: m.optJSONArray("genre") ?: JSONArray()
        return JSONObject().put("name", m.text("name")).put("year", m.text("releaseInfo").ifEmpty { m.text("year") }.trimEnd('–', '-')).put("rating", m.text("imdbRating"))
            .put("genres", (0 until minOf(g.length(), 3)).joinToString(", ") { g.getString(it) }).put("about", m.text("description")).put("episodes", names).put("poster", m.text("poster")).put("ratings", ratings)
    }

    private fun read(f: File): Film? = runCatching {
        val j = JSONObject(f.readText())
        val e = j.getJSONObject("episodes")
        Film(j.getString("year"), j.getString("rating"), j.getString("genres"), j.getString("about"), e.keys().asSequence().associateWith { e.getString(it) }, j.optString("name"), j.optString("poster"),
            j.optJSONObject("ratings")?.let { r -> r.keys().asSequence().associateWith { r.getString(it) } } ?: emptyMap())
    }.getOrNull()
}

@Composable
fun rememberFilm(title: String, year: Int?, series: Boolean, known: Boolean = false): Film? {
    val ctx = LocalContext.current
    // Only films and series are looked up: a film needs its year in the name, a series its episodes. Personal videos
    // ("VID_20261223", a phone recording) are never sent anywhere (the user asked that nothing else leaves the phone)
    val on = Prefs.filmInfo && FilmInfo.allowed(title, year, series, known)
    // What is known already is there in the first picture; the rest follows
    val film by produceState(if (on) FilmInfo.peek(title, year, series) else null, title, year, on) { value = if (on) FilmInfo.get(ctx, title, year, series) else null }
    return film
}
