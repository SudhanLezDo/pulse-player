package com.pulseplayer.app

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionToken
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Plays only the sound of a video, also with the screen off and in Android Auto. It never decodes a picture.
 * Bookmarks are shared with the video player, so either one goes on where the other stopped.
 */
@OptIn(UnstableApi::class)
class SoundService : MediaLibraryService() {
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private val io = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    private val main = Handler(Looper.getMainLooper())
    private var length = 0L // of the current item; the player forgets it when it moves on
    private val keep = object : Runnable { override fun run() { save(); main.postDelayed(this, 5000) } }

    override fun onCreate() {
        super.onCreate()
        running = this
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(Prefs.seekStep * 1000L).setSeekForwardIncrementMs(Prefs.seekStep * 1000L).build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(on: Boolean) { main.removeCallbacks(keep); if (on) main.postDelayed(keep, 5000) else save() }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) length = player.duration.coerceAtLeast(0)
                if (state == Player.STATE_ENDED) player.currentMediaItem?.let { bookmark(it, length) }
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (old.mediaItemIndex != new.mediaItemIndex) { old.mediaItem?.let { bookmark(it, if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) length else old.positionMs) }; length = 0 }
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                item ?: return
                Seen.open(path(item.mediaId))
                session?.setSessionActivity(openVideo(path(item.mediaId)))
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !Prefs.autoNext) player.pause()
                // Next and previous also go on where each video was left
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
                    Resume.get(path(item.mediaId))?.let { if (player.currentPosition < 5000) player.seekTo(it.pos) }
            }
            override fun onTracksChanged(t: Tracks) {
                val sound = t.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (sound.isNotEmpty() && sound.none { it.isSupported }) failed()
            }
            override fun onPlayerError(e: PlaybackException) = failed()
        })
        session = MediaLibrarySession.Builder(this, player, Tree()).setSessionActivity(openVideo(null))
            .setMediaButtonPreferences(listOf(
                CommandButton.Builder(CommandButton.ICON_SKIP_BACK).setDisplayName("Back ${Prefs.seekStep} seconds").setPlayerCommand(Player.COMMAND_SEEK_BACK).build(),
                CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD).setDisplayName("Forward ${Prefs.seekStep} seconds").setPlayerCommand(Player.COMMAND_SEEK_FORWARD).build()
            )).build()
    }

    private fun failed() {
        Toast.makeText(this, "This phone can't play the sound of this video by itself", Toast.LENGTH_LONG).show()
        player.stop()
    }

    private fun openVideo(path: String?): PendingIntent {
        val i = if (path == null) Intent(this, MainActivity::class.java)
            else Intent(this, PlayerActivity::class.java).setData(if (path.startsWith("/")) Uri.fromFile(File(path)) else Uri.parse(path))
        return PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun bookmark(item: MediaItem, at: Long) { if (length > 0) path(item.mediaId).let { p -> Resume.save(p, rawTitle(p), at, length) } }
    private fun save() { player.currentMediaItem?.let { bookmark(it, player.currentPosition) } }

    val playing get() = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.mediaItemCount > 0

    /** The picture comes back: remember the place and be quiet. @return whether something was loaded here. */
    fun handOver(): Boolean {
        val had = player.currentMediaItem != null
        save()
        player.stop(); player.clearMediaItems()
        stopSelf()
        return had
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) { if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf() }
    override fun onDestroy() {
        save()
        main.removeCallbacks(keep)
        session?.release(); session = null
        player.release()
        io.shutdown()
        if (running === this) running = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- what the car (or another controller) can browse

    private fun folder(id: String, title: String, detail: String? = null) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setSubtitle(detail).setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()

    private fun video(path: String, length: Long = 0): MediaItem {
        val n = VideoName.parse(rawTitle(path))
        val left = Resume.get(path)
        val detail = listOfNotNull(episodeText(n), if (left != null) "${longTime(left.dur - left.pos)} left" else if (length > 0) longTime(length) else null).joinToString(" · ")
        return MediaItem.Builder().setMediaId(VIDEO + path).setUri(if (path.startsWith("/")) Uri.fromFile(File(path)) else Uri.parse(path))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(n.title).setSubtitle(detail).setArtist(detail).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MOVIE).build()).build()
    }

    private fun withPicture(item: MediaItem): MediaItem {
        val b = runCatching { runBlocking { Thumbs.get(this@SoundService, path(item.mediaId)) } }.getOrNull() ?: return item
        val small = Bitmap.createScaledBitmap(b, 480, (480 * b.height / b.width).coerceAtLeast(1), true)
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build()
    }

    private fun home() = HomeData(Resume.recent(), emptyList(), Library.videos(this))

    private fun children(id: String): List<MediaItem> {
        val d = home()
        return when {
            id == ROOT -> listOfNotNull(
                folder("recent", "Continue"), if (d.series.isNotEmpty()) folder("series", "Series") else null,
                if (d.movies.isNotEmpty()) folder("movies", "Movies") else null, folder("folders", "Folders")
            )
            id == "recent" -> d.recent.map { video(it.path) }
            id == "series" -> d.series.map { folder("show:" + it.title, it.title, "${it.episodes.size} episodes") }
            id == "movies" -> d.movies.map { video(it.path, it.duration) }
            id == "folders" -> d.folders.map { (dir, v) -> folder("dir:$dir", niceFolder(dir), if (v.size == 1) "1 video" else "${v.size} videos") }
            id.startsWith("show:") -> d.series.firstOrNull { it.title == id.drop(5) }?.episodes.orEmpty().map { video(it.path, it.duration) }
            id.startsWith("dir:") -> d.folders.firstOrNull { it.first == id.drop(4) }?.second.orEmpty().map { video(it.path, it.duration) }
            else -> emptyList()
        }
    }

    /** The chosen video with the rest of its folder around it, and the place where it was left. */
    private fun queue(path: String, at: Long): MediaSession.MediaItemsWithStartPosition {
        val all = if (path.startsWith("/")) Library.siblings(path).ifEmpty { listOf(path) } else listOf(path)
        val n = all.indexOf(path).coerceAtLeast(0)
        return MediaSession.MediaItemsWithStartPosition(all.mapIndexed { i, p -> video(p).let { if (i == n) withPicture(it) else it } }, n, if (at != C.TIME_UNSET) at else Resume.get(path)?.pos ?: 0)
    }

    private inner class Tree : MediaLibrarySession.Callback {
        /** Only this app, the system and the car may look at the list of videos. */
        override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (c.packageName == packageName || c.isTrusted || s.isAutoCompanionController(c) || s.isAutomotiveController(c) || s.isMediaNotificationController(c)) super.onConnect(s, c)
            else MediaSession.ConnectionResult.reject()

        override fun onGetLibraryRoot(s: MediaLibrarySession, c: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Pulse Player"), params))

        override fun onGetChildren(s: MediaLibrarySession, c: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            io.submit(Callable {
                val from = page.toLong() * pageSize
                LibraryResult.ofItemList(ImmutableList.copyOf(children(parentId).drop(from.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)), params)
            })

        override fun onGetItem(s: MediaLibrarySession, c: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
            io.submit(Callable { if (mediaId.startsWith(VIDEO)) LibraryResult.ofItem(video(path(mediaId)), null) else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) })

        override fun onAddMediaItems(s: MediaSession, c: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            io.submit(Callable { items.filter { it.mediaId.startsWith(VIDEO) }.map { video(path(it.mediaId)) }.toMutableList() })

        override fun onSetMediaItems(s: MediaSession, c: MediaSession.ControllerInfo, items: MutableList<MediaItem>, index: Int, at: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            io.submit(Callable {
                val first = items.firstOrNull()
                val words = first?.requestMetadata?.searchQuery
                val p = if (first != null && first.mediaId.startsWith(VIDEO)) path(first.mediaId)
                    else find(words).firstOrNull()?.path ?: Resume.recent().firstOrNull()?.path ?: throw UnsupportedOperationException("nothing to play")
                queue(p, at)
            })

        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            io.submit(Callable { queue(Resume.recent().firstOrNull()?.path ?: throw UnsupportedOperationException("nothing to resume"), C.TIME_UNSET) })

        override fun onSearch(s: MediaLibrarySession, c: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> =
            io.submit(Callable { val n = find(query).size; main.post { s.notifySearchResultChanged(c, query, n, params) }; LibraryResult.ofVoid(params) })

        override fun onGetSearchResult(s: MediaLibrarySession, c: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            io.submit(Callable { LibraryResult.ofItemList(ImmutableList.copyOf(find(query).drop(page * pageSize).take(pageSize).map { video(it.path, it.duration) }), params) })
    }

    /** "Play Band of Brothers": a series goes on with its next episode. */
    private fun find(words: String?): List<VideoItem> {
        if (words.isNullOrBlank()) return emptyList()
        val d = home()
        return d.series.filter { it.title.contains(words, true) }.map { it.next } + d.videos.filter { it.title.contains(words, true) }
    }

    companion object {
        private const val ROOT = "root"
        private const val VIDEO = "v:"
        var running: SoundService? = null; private set
        private fun path(id: String) = id.removePrefix(VIDEO)
        private fun rawTitle(path: String) = if (path.startsWith("/")) File(path).nameWithoutExtension else Resume.get(path)?.title ?: Uri.parse(path).lastPathSegment ?: path

        /** Car test app only: writes the menu a car gets to the log. adb shell am start -n com.pulseplayer.app.car/com.pulseplayer.app.MainActivity --ez tree true */
        fun logTree(ctx: Context) {
            val app = ctx.applicationContext
            val now = androidx.core.content.ContextCompat.getMainExecutor(app)
            val f = MediaBrowser.Builder(app, SessionToken(app, ComponentName(app, SoundService::class.java))).buildAsync()
            f.addListener({
                val b = f.get()
                fun walk(id: String, deep: Int) {
                    val r = b.getChildren(id, 0, 50, null)
                    r.addListener({ r.get().value?.forEach { i ->
                        android.util.Log.i("CarTree", "  ".repeat(deep) + "${i.mediaMetadata.title} | ${i.mediaMetadata.subtitle} | " + if (i.mediaMetadata.isPlayable == true) "plays" else "opens")
                        if (i.mediaMetadata.isBrowsable == true && deep < 3) walk(i.mediaId, deep + 1)
                    } }, now)
                }
                walk(ROOT, 0)
            }, now)
        }

        /** Goes on with the sound of [path]. The connection is closed again; the service lives as long as it plays. */
        fun start(ctx: Context, path: String, at: Long) {
            val app = ctx.applicationContext
            val f = MediaController.Builder(app, SessionToken(app, ComponentName(app, SoundService::class.java))).buildAsync()
            f.addListener({
                val c = runCatching { f.get() }.getOrNull() ?: return@addListener
                c.setMediaItem(MediaItem.Builder().setMediaId(VIDEO + path).build(), at)
                c.prepare(); c.play()
                Handler(Looper.getMainLooper()).postDelayed({ c.release() }, 4000)
            }, androidx.core.content.ContextCompat.getMainExecutor(app))
        }
    }
}
