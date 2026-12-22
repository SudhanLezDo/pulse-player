package com.pulseplayer.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Renaming, deleting and sharing a video. What the app remembers about it (place, size, subtitles) goes along. */
object VideoFiles {
    private val subs = setOf("srt", "ass", "ssa", "vtt", "ttml", "sub", "idx", "smi")

    fun allowed(ctx: Context) = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    /** Android 11 and newer: the system's page where file access is switched on. */
    fun askAccess(ctx: Context) { runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))) } }

    /** @return null when it worked, else what went wrong. The file type stays as it is. */
    suspend fun rename(ctx: Context, path: String, wanted: String): String? = withContext(Dispatchers.IO) {
        val old = File(path)
        val name = wanted.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex(" +"), " ").trim().trimStart('.').trim()
        if (name.isEmpty()) return@withContext "Enter a name."
        if (name == old.nameWithoutExtension) return@withContext null
        val new = File(old.parentFile, if (old.extension.isEmpty()) name else "$name.${old.extension}")
        if (new.name.toByteArray().size > 250) return@withContext "That name is too long."
        if (new.exists() && !new.name.equals(old.name, true)) return@withContext "That name is already used."
        // Found before the video moves, so "Film.srt" and "Film.en.srt" are still next to "Film.mkv"
        val beside = subtitlesOf(old)
        if (!old.renameTo(new)) return@withContext "This video cannot be renamed."
        val moved = beside.mapNotNull { s ->
            val to = File(s.parentFile, name + s.name.substring(old.nameWithoutExtension.length))
            if (!to.exists() && s.renameTo(to)) to.path else null
        }
        carry(ctx, old, new)
        scan(ctx, listOf(path, new.path) + beside.map { it.path } + moved)
        null
    }

    /**
     * A whole series: the show's name in every episode's file name is changed (written with spaces, dots or dashes between the words),
     * each with its subtitles and remembered place. Episodes whose file name does not contain the name are left as they are.
     * Returns how many were renamed, or a message.
     */
    suspend fun renameSeries(ctx: Context, episodes: List<VideoItem>, old: String, wanted: String): Pair<Int, String?> {
        val name = wanted.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex(" +"), " ").trim()
        if (name.isEmpty()) return 0 to "Enter a name."
        val words = old.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return 0 to "This series cannot be renamed."
        val pattern = Regex(words.joinToString("[ ._\\-]+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        var done = 0
        for (e in episodes) {
            val base = File(e.path).nameWithoutExtension
            if (!pattern.containsMatchIn(base)) continue
            if (rename(ctx, e.path, pattern.replaceFirst(base, Regex.escapeReplacement(name))) == null) done++
        }
        return done to if (done == 0) "The episode files do not contain this name, so nothing was renamed." else null
    }

    /** Every episode of a series, with its subtitles. Returns how many could not be deleted. */
    suspend fun deleteSeries(ctx: Context, episodes: List<VideoItem>): Int = episodes.count { !delete(ctx, it.path) }

    suspend fun delete(ctx: Context, path: String): Boolean = withContext(Dispatchers.IO) {
        val f = File(path)
        val size = f.length()
        val beside = subtitlesOf(f)
        if (!f.delete() && f.exists()) return@withContext false
        Resume.sp.edit().remove(path).apply(); Seen.sp.edit().remove(path).apply(); ZoomStore.sp.edit().remove(path).apply(); BarStore.sp.edit().remove("$path|$size").apply()
        Library.privateSubs(ctx, path).deleteRecursively()
        beside.forEach { it.delete() } // its subtitles are of no use without it
        scan(ctx, listOf(path) + beside.map { it.path })
        true
    }

    fun share(ctx: Context, path: String) = MediaScannerConnection.scanFile(ctx.applicationContext, arrayOf(path), null) { _, uri ->
        if (uri != null) runCatching {
            val send = Intent(Intent.ACTION_SEND).setType("video/*").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(null, uri)
            ctx.startActivity(Intent.createChooser(send, null))
        }
    }

    /** Subtitles named after this video, but not those of a neighbour with a longer name ("Film.2.mkv"). */
    private fun subtitlesOf(video: File): List<File> {
        val base = video.nameWithoutExtension
        val files = video.parentFile?.listFiles().orEmpty()
        val longer = files.filter { it != video && Library.isVideo(it) && it.name.startsWith("$base.") }.map { it.nameWithoutExtension }
        return files.filter { f -> f.isFile && f.extension.lowercase() in subs && f.name.startsWith("$base.") && longer.none { f.name.startsWith("$it.") } }
    }

    private fun carry(ctx: Context, old: File, new: File) {
        val a = old.path; val b = new.path; val size = new.length()
        Resume.get(a)?.let { r -> Resume.sp.edit().remove(a).putString(b, "${r.pos}|${r.dur}|${r.time}|${new.nameWithoutExtension}").apply() }
        if (Seen.opened(a)) { val done = Seen.finished(a); Seen.sp.edit().remove(a).putBoolean(b, done).apply() }
        ZoomStore.sp.getString(a, null)?.let { ZoomStore.sp.edit().remove(a).putString(b, it).apply() }
        BarStore.sp.getString("$a|$size", null)?.let { BarStore.sp.edit().remove("$a|$size").putString("$b|$size", it).apply() }
        Library.privateSubs(ctx, a).let { if (it.exists()) it.renameTo(Library.privateSubs(ctx, b)) }
        Thumbs.cacheFile(ctx, a, size).let { if (it.exists()) it.renameTo(Thumbs.cacheFile(ctx, b, size)) }
    }

    /** The system's list of videos follows; after each file the home screen reads it again. */
    private fun scan(ctx: Context, paths: List<String>) {
        Resume.changed()
        MediaScannerConnection.scanFile(ctx.applicationContext, paths.distinct().toTypedArray(), null) { _, _ -> Resume.changed() }
    }
}
