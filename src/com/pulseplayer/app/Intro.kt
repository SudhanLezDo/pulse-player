package com.pulseplayer.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where an episode's intro and end credits are, in ms; -1 = not found. */
data class Marks(val introStart: Long = -1, val introEnd: Long = -1, val credits: Long = -1) {
    val hasIntro get() = introStart >= 0 && introEnd > introStart
}

/**
 * Skip intro without a server: the intro (and the end credits) sound the same in every episode of a season, so two episodes are
 * compared by the sound of their first 10 and last 6 minutes. Where the same stretch is found, it is looked up in each episode
 * on its own, so it may start at a different time in every one. All on the phone; nothing is sent anywhere.
 */
object Intro {
    private const val RATE = 5512            // the sound, made small: enough for music, little work
    private const val N = 1024               // one look at the sound (0.19 s)
    private const val HOP = 512              // a new look every 0.09 s
    private const val MS = HOP * 1000.0 / RATE
    private const val HEAD = 10 * 60_000L
    private const val TAIL = 6 * 60_000L
    private const val VERSION = 3 // 3: looser matching (short intros, talking over the music); 2: Dolby and DTS read through mpv, and dark end credits, so older "nothing found" answers are asked again

    /** One quiet thread at low priority, so the picture never waits for it. */
    val worker = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "intro") }.asCoroutineDispatcher()

    val ahead = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "intro-ahead") }.asCoroutineDispatcher()
    /** Looks at these episodes in the background, one after the other, skipping those already done. */
    fun lookAhead(paths: List<String>, all: List<String>) {
        kotlinx.coroutines.CoroutineScope(ahead).launch { paths.forEach { p -> if (raw(p) == null) runCatching { scan(p, all) } } }
    }

    private val prefs by lazy { appContext.getSharedPreferences("intro", 0) }
    private class Print(val start: Long, val hash: IntArray, val loud: BooleanArray)
    private val prints = LruCache<String, Print>(6)

    // ---------------------------------------------------------------- saved answers

    /** What is known about this file, with the user's own intro length for its season applied. */
    fun saved(path: String): Marks? {
        val v = prefs.getString(path, null)?.split("|") ?: return null
        if (v.size < 6 || v[0] != "$VERSION" || v[1] != "${File(path).length()}") return null
        val m = Marks(v[2].toLong(), v[3].toLong(), v[4].toLong())
        val own = prefs.getLong("len:" + season(path), 0L)
        return if (own > 0 && m.introStart >= 0) m.copy(introEnd = m.introStart + own) else m
    }
    private fun tried(path: String) = prefs.getString(path, null)?.split("|")?.getOrNull(5)?.toIntOrNull() ?: 0
    private fun save(path: String, m: Marks, tried: Int) {
        prefs.edit().putString(path, "$VERSION|${File(path).length()}|${m.introStart}|${m.introEnd}|${m.credits}|$tried").apply()
    }
    private fun raw(path: String): Marks? = prefs.getString(path, null)?.split("|")?.takeIf { it.size >= 6 && it[0] == "$VERSION" && it[1] == "${File(path).length()}" }?.let { Marks(it[2].toLong(), it[3].toLong(), it[4].toLong()) }

    private fun name(path: String) = VideoName.parse(File(path).nameWithoutExtension)
    private fun season(path: String) = name(path).let { "${it.title.lowercase()}|${it.season ?: 1}" }

    /** The user held Skip intro where the intro really ends: that length is kept for the whole season. */
    fun endsHere(path: String, at: Long) {
        val m = raw(path) ?: return
        if (at > m.introStart + 3000) prefs.edit().putLong("len:" + season(path), at - m.introStart).apply()
    }

    // ---------------------------------------------------------------- finding them

    /**
     * Intro and credits of [path], comparing it with up to three other episodes of the same season from [list] (nearest first).
     * Blocking: call on [worker]. Null when it is no episode or cannot be read.
     */
    fun scan(path: String, list: List<String>): Marks? {
        if (!path.startsWith("/")) return null
        val me = name(path)
        val ep = me.episode ?: return null
        val mates = list.asSequence().filter { it != path && it.startsWith("/") }.map { it to name(it) }
            .filter { (_, n) -> n.episode != null && n.episode != ep && n.title.equals(me.title, true) && (n.season ?: 1) == (me.season ?: 1) }
            .sortedBy { abs(it.second.episode!! - ep) }.take(3).map { it.first }.toList()
        val known = raw(path)
        // Done before, and no new episode to compare with since then
        if (known != null && (known.hasIntro && known.credits > 0 || tried(path) >= mates.size)) return saved(path)
        var m = known ?: Marks()
        for (other in mates) {
            if (m.hasIntro && m.credits > 0) break
            val theirs = raw(other) ?: Marks()
            var t = theirs
            if (!m.hasIntro) common(head(path), head(other), 8_000, 180_000)?.let { (a, b) -> m = m.copy(introStart = a.first, introEnd = a.last); t = t.copy(introStart = b.first, introEnd = b.last) }
            if (m.credits < 0) common(tail(path), tail(other), 10_000, TAIL - 20_000)?.let { (a, b) -> m = m.copy(credits = a.first); t = t.copy(credits = b.first) }
            if (t != theirs) save(other, t, tried(other))
        }
        // No shared end music: where the picture turns into names on black
        if (m.credits < 0) darkCredits(path).takeIf { it > 0 }?.let { m = m.copy(credits = it) }
        save(path, m, mates.size)
        log("marks " + File(path).name + ": " + m + " (mates " + mates.size + ")")
        return saved(path)
    }

    private fun head(path: String) = prints.get("h$path") ?: read(path, false)?.also { prints.put("h$path", it) }
    private fun tail(path: String) = prints.get("t$path") ?: read(path, true)?.also { prints.put("t$path", it) }

    /** The longest stretch that sounds the same in both, as ms ranges in each, or null (none, or so long that the files are copies). */
    private fun common(a: Print?, b: Print?, least: Long, most: Long): Pair<LongRange, LongRange>? {
        if (a == null || b == null) return null
        val na = a.hash.size; val nb = b.hash.size
        var bestLen = 0; var bestA = 0; var bestB = 0
        // Every shift of one against the other; a stretch may have short gaps (a sound effect over the music)
        for (d in -(nb - 1) until na) {
            val i0 = max(0, d); val i1 = min(na, nb + d)
            if (i1 - i0 <= bestLen) continue
            var start = -1; var last = -1; var good = 0
            var i = i0
            while (i <= i1) {
                val ok = i < i1 && a.loud[i] && b.loud[i - d] && Integer.bitCount(a.hash[i] xor b.hash[i - d]) <= 11
                if (ok) { if (start < 0) { start = i; good = 0 }; last = i; good++ }
                else if (start >= 0 && (i == i1 || i - last > 16)) {
                    val len = last - start + 1
                    if (len > bestLen && good * 10 >= len * 5) { bestLen = len; bestA = start; bestB = start - d }
                    start = -1
                }
                i++
            }
        }
        // Gaps let a stretch run on into its neighbours by chance; its ends are pulled back to where the match is solid again
        if (bestLen > 0) {
            val d = bestA - bestB
            fun same(i: Int) = i >= 0 && i < na && i - d >= 0 && i - d < nb && a.loud[i] && b.loud[i - d] && Integer.bitCount(a.hash[i] xor b.hash[i - d]) <= 11
            fun solid(from: Int) = (from until from + 8).count { same(it) } >= 6
            var s = bestA; var e = bestA + bestLen - 8
            while (s < e && !solid(s)) s++
            while (e > s && !solid(e)) e--
            while (s > 0 && same(s - 1)) s-- // and back out to the first frame that matches
            var last = e + 7
            while (last > s && !same(last)) last--
            bestA = s; bestB = s - d; bestLen = last - s + 1
        }
        val ms = (bestLen * MS).toLong()
        log("common best " + ms + " ms at a=" + (a.start + bestA * MS).toLong() + " b=" + (b.start + bestB * MS).toLong())
        if (ms < least || ms > most) return null
        fun range(p: Print, at: Int) = (p.start + (at * MS).toLong())..(p.start + ((at + bestLen) * MS).toLong())
        return range(a, bestA) to range(b, bestB)
    }

    // ---------------------------------------------------------------- the sound and its fingerprint

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    // 33 bands from 300 to 2000 Hz, spaced like hearing: the differences between neighbours give 32 bits a look
    private val edges = IntArray(34) { (300.0 * (2000.0 / 300.0).pow(it / 33.0) * N / RATE).roundToInt() }

    private fun read(path: String, end: Boolean): Print? = runCatching {
        val t = System.currentTimeMillis()
        // The phone's own decoders first (quick); Dolby, DTS and the like that the phone cannot read go through the app's own (mpv's)
        val phone = runCatching { pcm(path, end) }.onFailure { log("phone decoder: $it") }.getOrNull()?.takeIf { it.second.size > RATE * 60 }
        val sound = phone ?: runCatching { pcmMpv(path, end) }.onFailure { log("mpv decoder: $it") }.getOrNull()
        val p = sound?.let { (start, s) -> print(start, s) }
        val took = System.currentTimeMillis() - t
        log("read " + File(path).name + " end=" + end + " by=" + (if (phone != null) "phone" else "mpv") + " frames=" + p?.hash?.size + " loud=" + p?.loud?.count { it } + " in " + took + " ms")
        p
    }.onFailure { log("read failed " + File(path).name + ": " + it) }.getOrNull()

    /** The same sound through a second, hidden mpv: no picture, sound written to a file as fast as it decodes. */
    private fun pcmMpv(path: String, end: Boolean): Pair<Long, FloatArray>? {
        val out = File(appContext.cacheDir, if (end) "intro-tail.raw" else "intro-head.raw")
        out.delete()
        val mpv = dev.jdtech.mpv.MPVLib.create(appContext) ?: return null
        try {
            listOf("config" to "no", "load-scripts" to "no", "ytdl" to "no", "input-default-bindings" to "no", "terminal" to "no",
                "vid" to "no", "sid" to "no", "ao" to "pcm", "ao-pcm-file" to out.path, "ao-pcm-waveheader" to "no",
                "audio-format" to "s16", "audio-channels" to "mono", "audio-samplerate" to "$RATE", "audio-pitch-correction" to "no",
                "untimed" to "yes", "idle" to "yes", "keep-open" to "no", "hr-seek" to "yes",
                "start" to (if (end) "-${TAIL / 1000}" else "0"), "length" to "${(if (end) TAIL else HEAD) / 1000}")
                .forEach { (k, v) -> mpv.setOptionString(k, v) }
            mpv.init()
            mpv.command(arrayOf("loadfile", path))
            var duration = 0.0; var started = false
            val begun = System.currentTimeMillis()
            while (System.currentTimeMillis() - begun < 180_000) {
                Thread.sleep(100)
                mpv.getPropertyDouble("duration")?.let { if (it > 0) duration = it }
                val idle = mpv.getPropertyBoolean("idle-active") == true
                if (!idle) started = true
                if (started && idle) break
                if (!started && System.currentTimeMillis() - begun > 15_000) return null // the file did not open
            }
            if (end && duration * 1000 < TAIL + 60_000) return null
            if (!out.exists() || out.length() < RATE * 2 * 30) return null
            val shorts = java.nio.ByteBuffer.wrap(out.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val s = FloatArray(shorts.remaining()) { shorts.get(it) / 32768f }
            return (if (end) (duration * 1000).toLong() - TAIL else 0L) to s
        } finally { runCatching { mpv.destroy() }; out.delete() }
    }

    /**
     * Where the end credits begin when their music is not shared: from the end back, while the picture stays dark
     * (white names on black). Null-like -1 when the end is not dark.
     */
    private fun darkCredits(path: String): Long {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val dur = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return -1
            if (dur < 8 * 60_000) return -1
            var t = dur - 4_000; var start = -1L; var misses = 0
            while (t > dur - 6 * 60_000) {
                val f = (if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 64, 36)
                    else r.getFrameAtTime(t * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) ?: break
                val small = android.graphics.Bitmap.createScaledBitmap(f, 32, 18, true)
                var dark = 0
                for (y in 0 until 18) for (x in 0 until 32) { val c = small.getPixel(x, y); if ((((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10 < 40) dark++ }
                if (dark >= 32 * 18 * 85 / 100) { start = t; misses = 0 } else if (++misses >= 2) break
                t -= 5_000
            }
            log("dark end of " + File(path).name + ": " + start)
            return if (start > 0 && dur - start >= 20_000) start else -1
        } catch (e: Exception) { return -1 } finally { runCatching { r.release() } }
    }
    private fun log(s: String) { android.util.Log.i("PulseIntro", s) }

    private fun print(start: Long, s: FloatArray): Print? {
        val frames = if (s.size < N) 0 else (s.size - N) / HOP + 1
        if (frames < 50) return null
        val hash = IntArray(frames); val loud = BooleanArray(frames)
        val re = FloatArray(N); val im = FloatArray(N)
        var prev = DoubleArray(33); var now = DoubleArray(33)
        for (f in 0 until frames) {
            val off = f * HOP
            var e = 0.0
            for (k in 0 until N) { val v = s[off + k]; e += v * v; re[k] = v * window[k]; im[k] = 0f }
            fft(re, im)
            for (b in 0 until 33) { var sum = 0.0; for (k in edges[b] until edges[b + 1]) sum += re[k] * re[k] + im[k] * im[k]; now[b] = sum }
            loud[f] = f > 0 && e / N > 1e-5 // silence matches silence, so quiet parts never count
            var h = 0
            for (m in 0 until 32) if ((now[m] - now[m + 1]) - (prev[m] - prev[m + 1]) > 0) h = h or (1 shl m)
            hash[f] = h
            val t = prev; prev = now; now = t
        }
        return Print(start, hash, loud)
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val a = -2 * PI / len
            val wr = cos(a).toFloat(); val wi = sin(a).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val u = i + k; val v = u + len / 2
                    val tr = re[v] * cr - im[v] * ci; val ti = re[v] * ci + im[v] * cr
                    re[v] = re[u] - tr; im[v] = im[u] - ti; re[u] += tr; im[u] += ti
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** The first 10 minutes ([end] false) or the last 6 of the sound, as one quiet channel at [RATE]; with the time it starts at. */
    private fun pcm(path: String, end: Boolean): Pair<Long, FloatArray>? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val length = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
            val from = if (end) (length - TAIL).coerceAtLeast(0) else 0L
            val until = if (end) length else HEAD
            if (end && length < TAIL + 60_000) return null
            if (from > 0) ex.seekTo(from * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            val out = FloatArray(((until - from) / 1000 + 2).toInt() * RATE)
            var size = 0
            var startUs = -1L
            try {
                codec.configure(fmt, null, null, 0); codec.start()
                var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false
                val info = MediaCodec.BufferInfo()
                var inDone = false; var outDone = false
                var acc = 0f; var cnt = 0; var phase = 0
                val stop = System.currentTimeMillis() + 90_000
                while (!outDone && size < out.size && System.currentTimeMillis() < stop) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(1_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0 || ex.sampleTime > until * 1000) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 1_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        float = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        if (info.size > 0 && info.presentationTimeUs >= from * 1000) {
                            if (startUs < 0) startUs = info.presentationTimeUs
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val fb = if (float) buf.asFloatBuffer() else null
                            val sb = if (float) null else buf.asShortBuffer()
                            val total = fb?.remaining() ?: sb!!.remaining()
                            var k = 0
                            while (k + ch <= total && size < out.size) {
                                var mono = 0f
                                for (c in 0 until ch) mono += if (fb != null) fb.get(k + c) else sb!!.get(k + c) / 32768f
                                acc += mono / ch; cnt++
                                phase += RATE
                                if (phase >= rate) { out[size++] = acc / cnt; acc = 0f; cnt = 0; phase -= rate }
                                k += ch
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        codec.releaseOutputBuffer(o, false)
                    }
                }
            } finally { runCatching { codec.stop() }; codec.release() }
            if (startUs < 0) return null
            return startUs / 1000 to out.copyOf(size)
        } finally { ex.release() }
    }
}
