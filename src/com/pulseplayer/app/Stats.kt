package com.pulseplayer.app

import android.content.SharedPreferences
import java.io.File
import java.time.LocalDate

/**
 * How much was watched: per day, per series or film, and how many videos were watched to the end.
 * Kept on this device only. Counted in memory and written now and then, so playing never waits for the disk.
 */
object Stats {
    lateinit var sp: SharedPreferences
    private val pending = HashMap<String, Long>()

    /** The series, or the film's own name. */
    fun nameOf(path: String): String {
        val f = File(path.substringBefore('?'))
        val n = VideoName.parse(f.nameWithoutExtension, if (path.startsWith("/")) folderName(f.parent.orEmpty()) else "")
        return n.title.ifBlank { f.nameWithoutExtension }
    }

    @Synchronized fun add(path: String, ms: Long) {
        if (ms <= 0 || !Prefs.statsOn) return // Watch statistics off: nothing at all is recorded
        pending.merge("day:" + LocalDate.now(), ms, Long::plus)
        pending.merge("name:" + nameOf(path), ms, Long::plus)
        pending.merge("total", ms, Long::plus)
        pending.merge("video:$path", ms, Long::plus)
        if (sessionPath != path) { endSession(); sessionPath = path; sessionStart = System.currentTimeMillis() }
        sessionMs += ms
    }

    // ---- one video: each time it is watched (the user wanted to see how often and how long, in the player)
    private var sessionPath: String? = null; private var sessionStart = 0L; private var sessionMs = 0L
    /** A sitting ends when the player closes or another video starts. Under 30 s it does not count as a watch. */
    @Synchronized fun endSession() {
        val p = sessionPath ?: return
        if (!Prefs.statsOn) { sessionPath = null; sessionMs = 0; return }
        if (sessionMs >= 30_000) {
            val list = (sp.getString("sessions:$p", "").orEmpty().split(";").filter { it.isNotEmpty() } + "$sessionStart|$sessionMs").takeLast(40)
            sp.edit().putString("sessions:$p", list.joinToString(";")).apply()
        }
        sessionPath = null; sessionMs = 0
    }
    /** [sessions]: start time and length of each watch, newest first, the one going on now included. */
    data class Video(val total: Long, val sessions: List<Pair<Long, Long>>, val finished: Int)
    /** A whole series: its time (also from before per-video statistics existed), how often its episodes were watched, how many are finished. */
    data class Series(val total: Long, val watches: Int, val finished: Int, val episodes: Int)
    @Synchronized fun series(paths: List<String>): Series {
        val name = paths.firstOrNull()?.let { nameOf(it) } ?: return Series(0, 0, 0, 0)
        val total = sp.getLong("name:$name", 0L) + (pending["name:$name"] ?: 0L)
        return Series(total, paths.sumOf { of(it).sessions.size }, paths.count { Seen.finished(it) }, paths.size)
    }
    @Synchronized fun of(path: String): Video {
        val saved = sp.getString("sessions:$path", "").orEmpty().split(";").mapNotNull { s -> s.split("|").takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { x -> b.toLongOrNull()?.let { y -> x to y } } } }
        val now = if (sessionPath == path && sessionMs >= 30_000) listOf(sessionStart to sessionMs) else emptyList()
        return Video(sp.getLong("video:$path", 0L) + (pending["video:$path"] ?: 0L), (saved + now).sortedByDescending { it.first }, sp.getInt("done:$path", 0))
    }
    @Synchronized fun save() {
        if (pending.isEmpty()) return
        val e = sp.edit()
        pending.forEach { (k, v) -> e.putLong(k, sp.getLong(k, 0L) + v) }
        if (!sp.contains("since")) e.putString("since", LocalDate.now().toString())
        e.apply()
        pending.clear()
    }
    fun finished(path: String) {
        if (!Prefs.statsOn) return
        sp.edit().putInt("finished", sp.getInt("finished", 0) + 1).putInt("done:$path", sp.getInt("done:$path", 0) + 1).apply(); save() }

    data class Summary(val total: Long, val today: Long, val week: Long, val month: Long, val days: List<Pair<LocalDate, Long>>, val top: List<Pair<String, Long>>, val finished: Int, val since: LocalDate?)

    fun summary(): Summary {
        save()
        val all = sp.all
        fun day(d: LocalDate) = (all["day:$d"] as? Long) ?: 0L
        val today = LocalDate.now()
        val days = (6 downTo 0).map { today.minusDays(it.toLong()) }.map { it to day(it) }
        val month = (0 until 30).sumOf { day(today.minusDays(it.toLong())) }
        val top = all.filterKeys { it.startsWith("name:") }.map { it.key.removePrefix("name:") to ((it.value as? Long) ?: 0L) }.sortedByDescending { it.second }.take(5)
        return Summary((all["total"] as? Long) ?: 0L, day(today), days.sumOf { it.second }, month, days, top, (all["finished"] as? Int) ?: 0,
            (all["since"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
    }
    fun clear() { synchronized(this) { pending.clear() }; sp.edit().clear().apply() }
}

/** "3 h 20 min", "45 min", "under a minute" */
fun watchTime(ms: Long): String {
    val m = ms / 60_000
    return when { m < 1 -> if (ms > 0) "Under a minute" else "Nothing yet"; m < 60 -> "$m min"; m % 60 == 0L -> "${m / 60} h"; else -> "${m / 60} h ${m % 60} min" }
}
