package com.pulseplayer.app

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The real posters of films and series (Settings › Posters from the internet), from the same free source as the ratings.
 * Each is downloaded once and kept in the app's cache, so it shows offline afterwards; without one the card keeps the picture
 * taken from the video.
 */
object Posters {
    private val memory = object : LruCache<String, ImageBitmap>(24 * 1024) { override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024 }
    private val worker = Dispatchers.IO.limitedParallelism(2)

    private fun file(ctx: Context, url: String) = File(File(ctx.cacheDir, "posters").apply { mkdirs() }, "p-${url.hashCode()}.jpg")

    suspend fun get(ctx: Context, url: String): ImageBitmap? {
        if (url.isBlank()) return null
        memory.get(url)?.let { return it }
        return withContext(worker) {
            val f = file(ctx, url)
            if (!f.exists() || f.length() == 0L) runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 12000
                c.inputStream.use { input -> val tmp = File(f.path + ".part"); tmp.outputStream().use { input.copyTo(it) }; tmp.renameTo(f) }
            }
            if (!f.exists()) return@withContext null
            // About the size of a card: no need for the full poster in memory
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
            val sample = generateSequence(1) { it * 2 }.first { size.outWidth / (it * 2) < 420 }
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()?.also { memory.put(url, it) }
        }
    }
}

/** The poster of a film or series, when posters are on and one is known; null otherwise (then the video's picture is used). */
@Composable
fun rememberPoster(title: String, year: Int?, series: Boolean, known: Boolean = false): ImageBitmap? {
    val ctx = LocalContext.current
    val film = rememberFilm(title, year, series, known)
    val on = Prefs.realPosters
    val url = if (on) film?.poster.orEmpty() else ""
    val picture by produceState<ImageBitmap?>(null, url) { value = if (url.isEmpty()) null else Posters.get(ctx, url) }
    return picture
}
