package com.pulseplayer.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** One part of the media details: "Video", "Audio 2" … and its lines. */
class Facet(val title: String, val lines: List<Pair<String, String>>)

/** Everything a file says about itself: container, picture, every sound track and every subtitle. */
@OptIn(UnstableApi::class)
object Details {
    suspend fun read(ctx: Context, path: String): List<Facet> = withContext(Dispatchers.IO) {
        val file = if (path.startsWith("/")) File(path) else null
        val uri = if (file != null) Uri.fromFile(file) else Uri.parse(path)
        val size = file?.length() ?: 0
        // The system's own reader knows length and number of pictures; it may refuse a file that the player can still play
        var ms = 0L; var pictures = 0L; var turned = 0L
        if (!path.startsWith("http")) {
            val r = MediaMetadataRetriever()
            runCatching {
                if (file != null) r.setDataSource(path) else r.setDataSource(ctx, uri)
                fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0
                ms = n(MediaMetadataRetriever.METADATA_KEY_DURATION); turned = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                if (Build.VERSION.SDK_INT >= 28) pictures = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
            }
            runCatching { r.release() }
        }
        val formats = ArrayList<Format>()
        runCatching {
            MetadataRetriever.Builder(ctx, MediaItem.fromUri(uri)).build().use { m ->
                val groups = m.retrieveTrackGroups().get(12, TimeUnit.SECONDS)
                for (g in 0 until groups.length) formats += groups.get(g).getFormat(0)
                if (ms <= 0) ms = runCatching { m.retrieveDurationUs().get(4, TimeUnit.SECONDS) / 1000 }.getOrDefault(0).coerceAtLeast(0)
            }
        }
        val out = ArrayList<Facet>()
        out += Facet("File", listOfNotNull(
            "Name" to (file?.name ?: uri.lastPathSegment ?: path),
            file?.let { "Folder" to folderPath(it.parent.orEmpty()) },
            "Type" to (containers[(file?.extension ?: uri.lastPathSegment.orEmpty().substringAfterLast('.', "")).lowercase()] ?: file?.extension?.uppercase().orEmpty()),
            if (size > 0) "Size" to sizeText(size) else null,
            if (ms > 0) "Length" to formatTime(ms) else null,
            if (size > 0 && ms > 0) "Data rate" to rate((size * 8000.0 / ms).toInt()) else null,
            file?.let { "Date" to java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(it.lastModified()) }
        ).filter { it.second.isNotEmpty() })
        val kinds = formats.groupBy { androidx.media3.common.MimeTypes.getTrackType(it.sampleMimeType) }
        kinds[C.TRACK_TYPE_VIDEO].orEmpty().let { l -> l.forEachIndexed { i, f -> out += Facet(if (l.size > 1) "Video ${i + 1}" else "Video", video(f, ms, pictures, turned)) } }
        kinds[C.TRACK_TYPE_AUDIO].orEmpty().let { l -> l.forEachIndexed { i, f -> out += Facet(if (l.size > 1) "Audio ${i + 1}" else "Audio", audio(f)) } }
        kinds[C.TRACK_TYPE_TEXT].orEmpty().let { l -> l.forEachIndexed { i, f -> out += Facet(if (l.size > 1) "Subtitle ${i + 1}" else "Subtitle", text(f)) } }
        if (file != null) Library.subtitlesFor(ctx, path).let { l -> if (l.isNotEmpty()) out += Facet("Subtitle files", l.map { (names[it.extension.lowercase()] ?: it.extension.uppercase()) to it.name }) }
        out.filter { it.lines.isNotEmpty() }
    }

    private fun folderPath(p: String) = Library.names.entries.firstOrNull { p == it.key || p.startsWith(it.key + "/") }?.let { it.value + p.removePrefix(it.key).replace("/", " / ") } ?: p
    private fun rate(bits: Int) = if (bits >= 1_000_000) "%.1f Mbit/s".format(bits / 1e6) else "${bits / 1000} kbit/s"
    private fun language(f: Format) = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }?.ifBlank { null }
    private fun bits(f: Format) = listOf(f.averageBitrate, f.peakBitrate, f.bitrate).firstOrNull { it > 0 }

    private fun video(f: Format, ms: Long, pictures: Long, turned: Long): List<Pair<String, String>> {
        val codecs = f.codecs.orEmpty()
        val color = f.colorInfo
        val deep = color?.lumaBitdepth?.takeIf { it > 0 } ?: when { codecs.startsWith("hvc1.2") || codecs.startsWith("hev1.2") -> 10; codecs.startsWith("av01") -> codecs.split(".").getOrNull(3)?.toIntOrNull() ?: 0; codecs.startsWith("avc1.6E", true) -> 10; codecs.startsWith("hvc1.1") || codecs.startsWith("hev1.1") || codecs.startsWith("avc1") -> 8; else -> 0 }
        val light = when {
            f.sampleMimeType == "video/dolby-vision" -> "Dolby Vision"
            color?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            color?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> "SDR"
        }
        val fps = if (f.frameRate > 0) f.frameRate else if (pictures > 0 && ms > 0) pictures * 1000f / ms else 0f
        return listOfNotNull(
            "Codec" to (names[f.sampleMimeType] ?: f.sampleMimeType?.substringAfter('/').orEmpty()),
            if (codecs.isNotEmpty()) "Profile" to codecs else null,
            if (f.width > 0) "Resolution" to "${f.width} × ${f.height}" + (qualityText(minOf(f.width, f.height).let { h -> if (f.width >= 3800) 2160 else if (f.width >= 1900) 1080 else h })?.let { "  ($it)" } ?: "") else null,
            if (f.width > 0 && f.height > 0) "Shape" to "%.2f : 1".format(f.width * f.pixelWidthHeightRatio / f.height) else null,
            if (fps > 0) "Frame rate" to "%.3f".format(Locale.US, fps).trimEnd('0').trimEnd('.') + " per second" else null,
            bits(f)?.let { "Data rate" to rate(it) },
            if (deep > 0) "Colour depth" to "$deep bit" else null,
            "Brightness" to light,
            when (color?.colorSpace) { C.COLOR_SPACE_BT2020 -> "BT.2020"; C.COLOR_SPACE_BT709 -> "BT.709"; C.COLOR_SPACE_BT601 -> "BT.601"; else -> null }?.let { "Colours" to it },
            if (turned > 0) "Turned" to "$turned°" else null
        ).filter { it.second.isNotEmpty() }
    }

    private fun audio(f: Format) = listOfNotNull(
        "Codec" to (names[f.sampleMimeType] ?: f.sampleMimeType?.substringAfter('/').orEmpty()),
        language(f)?.let { "Language" to it },
        f.label?.let { "Title" to it },
        if (f.channelCount > 0) "Channels" to (when (f.channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${f.channelCount}" }) else null,
        if (f.sampleRate > 0) "Sample rate" to "%.1f kHz".format(Locale.US, f.sampleRate / 1000f).replace(".0 ", " ") else null,
        bits(f)?.let { "Data rate" to rate(it) }
    ).filter { it.second.isNotEmpty() }

    private fun text(f: Format) = listOfNotNull(
        "Type" to (names[f.sampleMimeType] ?: names[f.codecs] ?: f.codecs ?: f.sampleMimeType?.substringAfter('/').orEmpty()),
        language(f)?.let { "Language" to it }, f.label?.let { "Title" to it },
        if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" to "Yes" else null
    ).filter { it.second.isNotEmpty() }

    private val containers = mapOf("mkv" to "Matroska (MKV)", "mp4" to "MPEG-4 (MP4)", "m4v" to "MPEG-4 (M4V)", "mov" to "QuickTime (MOV)", "avi" to "AVI", "webm" to "WebM", "ts" to "MPEG-TS", "m2ts" to "Blu-ray (M2TS)", "mts" to "AVCHD (MTS)", "wmv" to "Windows Media (WMV)", "flv" to "Flash Video (FLV)", "mpg" to "MPEG", "mpeg" to "MPEG", "vob" to "DVD (VOB)", "3gp" to "3GP", "ogv" to "Ogg")
    private val names = mapOf(
        "video/hevc" to "HEVC (H.265)", "video/avc" to "AVC (H.264)", "video/av01" to "AV1", "video/x-vnd.on2.vp9" to "VP9", "video/x-vnd.on2.vp8" to "VP8", "video/dolby-vision" to "Dolby Vision",
        "video/mpeg2" to "MPEG-2", "video/mpeg" to "MPEG-1", "video/mp4v-es" to "MPEG-4 Part 2", "video/3gpp" to "H.263", "video/wvc1" to "VC-1",
        "audio/mp4a-latm" to "AAC", "audio/ac3" to "Dolby Digital (AC-3)", "audio/eac3" to "Dolby Digital Plus (E-AC-3)", "audio/eac3-joc" to "Dolby Digital Plus with Atmos", "audio/ac4" to "Dolby AC-4", "audio/true-hd" to "Dolby TrueHD",
        "audio/vnd.dts" to "DTS", "audio/vnd.dts.hd" to "DTS-HD", "audio/vnd.dts.hd;profile=lbr" to "DTS Express", "audio/vnd.dts.uhd;profile=p2" to "DTS:X", "audio/flac" to "FLAC", "audio/opus" to "Opus", "audio/vorbis" to "Vorbis", "audio/mpeg" to "MP3", "audio/mpeg-L2" to "MP2", "audio/raw" to "PCM", "audio/alac" to "ALAC",
        "application/x-subrip" to "SubRip (SRT)", "text/x-ssa" to "Styled (ASS)", "text/vtt" to "WebVTT", "application/pgs" to "Blu-ray pictures (PGS)", "application/vobsub" to "DVD pictures (VobSub)", "application/ttml+xml" to "TTML", "application/x-quicktime-tx3g" to "MP4 text", "application/dvbsubs" to "DVB pictures", "application/cea-608" to "Closed captions",
        "srt" to "SubRip", "ass" to "Styled", "ssa" to "Styled", "vtt" to "WebVTT", "sub" to "SUB", "ttml" to "TTML", "smi" to "SAMI"
    )
}

@Composable
fun rememberDetails(path: String): List<Facet>? {
    val ctx = LocalContext.current
    return produceState<List<Facet>?>(null, path) { value = null; value = Details.read(ctx, path) }.value
}

/** For fingers: the text can be marked and copied. */
@Composable
fun DetailsList(path: String, ink: Color, quiet: Color) {
    val all = rememberDetails(path)
    if (all == null) { Text("Reading…", Modifier.padding(vertical = 12.dp), color = quiet, fontSize = 14.sp); return }
    SelectionContainer { Column(Modifier.fillMaxWidth()) {
        all.forEachIndexed { i, f ->
            Text(f.title, Modifier.padding(top = if (i == 0) 2.dp else 16.dp, bottom = 4.dp), color = if (palette.dark) Glow else AccentText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            f.lines.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(k, Modifier.weight(0.36f), color = quiet, fontSize = 13.sp, lineHeight = 18.sp)
                    Text(v, Modifier.weight(0.64f).padding(start = 10.dp), color = ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    } }
}
