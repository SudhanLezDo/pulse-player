package com.pulseplayer.app

import android.content.SharedPreferences
import java.io.File

/**
 * One memory for all episodes of a series: zoom, subtitles (on or off, which, and their look), sound track and speed.
 * What is set in one episode counts for every other. Films and single videos remember only for themselves.
 */
object ShowStore {
    lateinit var sp: SharedPreferences

    /** The series a file belongs to, or null. */
    fun of(path: String): String? {
        if (!path.startsWith("/")) return null
        val f = File(path)
        val n = VideoName.parse(f.nameWithoutExtension, folderName(f.parent.orEmpty()))
        return if (n.episode != null) "show:" + n.title.lowercase() else null
    }
    private fun owner(path: String) = of(path) ?: path

    // ---- which subtitle and sound. Subtitles are off until somebody switches them on.
    private fun simple(label: String, path: String) = label.replace(path.substringAfterLast('/').substringBeforeLast('.'), "*")
    fun chose(path: String, type: TrackType, t: Track?) =
        sp.edit().putString(owner(path) + "|" + type.name, if (t == null) "off" else t.lang + "|" + simple(t.label, path)).apply()
    /** The track for this video that fits the choice, or null for none. */
    fun wanted(path: String, type: TrackType, tracks: List<Track>): Track? {
        val raw = sp.getString(owner(path) + "|" + type.name, null) ?: return null
        if (raw == "off") return null
        val lang = raw.substringBefore('|'); val label = raw.substringAfter('|')
        val all = tracks.filter { it.type == type }
        return all.firstOrNull { simple(it.label, path) == label } ?: all.firstOrNull { lang.isNotEmpty() && it.lang == lang } ?: if (type == TrackType.SUBTITLE) all.firstOrNull() else null
    }

    /** Subtitle and sound timing: [kind] "sub" or "audio". Films remember them for themselves. */
    fun delay(path: String, kind: String): Long = sp.getLong(owner(path) + "|delay " + kind, 0L)
    fun delayChanged(path: String, kind: String, ms: Long) { sp.edit().putLong(owner(path) + "|delay " + kind, ms).apply() }

    /** Languages for [Prefs.soundLanguage], with the codes that video files use for them. */
    val soundLanguages = linkedMapOf(
        "Tamil" to setOf("ta", "tam"), "English" to setOf("en", "eng"), "Hindi" to setOf("hi", "hin"), "Telugu" to setOf("te", "tel"),
        "Malayalam" to setOf("ml", "mal"), "Kannada" to setOf("kn", "kan")
    )
    /** The sound track in the preferred language, when nothing was chosen for this video or series yet. */
    fun preferredSound(tracks: List<Track>): Track? {
        val name = Prefs.soundLanguage.ifEmpty { return null }
        val codes = soundLanguages[name] ?: return null
        val all = tracks.filter { it.type == TrackType.AUDIO }
        return all.firstOrNull { it.lang.lowercase() in codes } ?: all.firstOrNull { it.label.contains(name, ignoreCase = true) }
    }

    fun speed(path: String): Float? = of(path)?.let { k -> if (sp.contains("$k|speed")) sp.getFloat("$k|speed", 1f) else null }
    fun speedChanged(path: String, v: Float) { of(path)?.let { sp.edit().putFloat("$it|speed", v).apply() } }

    // ---- the look of the subtitles. While an episode is open its series' look is in the settings; the general one waits in "base".
    private var inside: String? = null
    private fun look() = with(Prefs) { listOf(subSize, subBold, subColor, subEdge, subBackground, subPosition, subOverride, subFont).joinToString("|") }
    private fun wear(raw: String) = runCatching {
        val p = raw.split("|", limit = 8)
        with(Prefs) { subSize = p[0].toInt(); subBold = p[1] == "true"; subColor = p[2].toInt(); subEdge = p[3].toInt(); subBackground = p[4].toInt(); subPosition = p[5].toInt(); subOverride = p[6] == "true"; subFont = p[7] }
    }
    fun enter(path: String) {
        val k = of(path)
        if (k == inside) return
        leave()
        if (k == null) return
        sp.edit().putString("base", look()).commit()
        inside = k
        sp.getString("$k|look", null)?.let { wear(it) }
    }
    fun lookChanged() { inside?.let { sp.edit().putString("$it|look", look()).apply() } }
    /** Also at the start of the app, in case it was ended in the middle of an episode. */
    fun leave() {
        inside = null
        val base = sp.getString("base", null) ?: return
        wear(base)
        sp.edit().remove("base").commit()
    }
}
