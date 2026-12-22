package com.pulseplayer.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.session.MediaSession
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Background play (phones and tablets, switched on per film in the player's menu): keeps the app running while the player is
 * not on the screen, and shows the film like a music player. The film itself stays in PlayerActivity; this only holds the
 * notification and a wake lock. Its buttons are sent back to the player as [CONTROL] broadcasts.
 */
class PlaybackService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // At once, before anything else can happen: a foreground service must show its notification quickly
        val n = build(this)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build(this)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
        if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PulsePlayer:background").apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        super.onDestroy()
    }

    companion object {
        const val CONTROL = "com.pulseplayer.app.CONTROL"
        private const val ID = 7
        private const val CHANNEL = "playback"

        /** What the notification shows; set by the player before it starts or updates the service. */
        var title = ""
        var detail = ""
        var picture: Bitmap? = null
        var playing = true
        var session: MediaSession.Token? = null

        /** Started and not yet stopped: Android crashes an app that stops such a service before it has shown its notification. */
        private var started = 0L
        fun start(ctx: Context) = runCatching { ctx.startForegroundService(Intent(ctx, PlaybackService::class.java)); started = android.os.SystemClock.uptimeMillis() }
        /** New state (play / pause): the notification is replaced in place. */
        fun update(ctx: Context) = runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx)) }
        fun stop(ctx: Context) {
            if (started == 0L) return
            val wait = 600 - (android.os.SystemClock.uptimeMillis() - started) // give it the moment to show its notification first
            started = 0L
            val go = Runnable { runCatching { ctx.stopService(Intent(ctx, PlaybackService::class.java)) } }
            if (wait > 0) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(go, wait) else go.run()
        }

        private fun build(ctx: Context): Notification {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Background play", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            fun action(icon: Int, label: String, what: String, code: Int) = Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(ctx, icon), label,
                PendingIntent.getBroadcast(ctx, code, Intent(CONTROL).setPackage(ctx.packageName).putExtra("do", what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ).build()
            // Tapping it brings the player back, with its picture
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2).also { s -> session?.let { s.setMediaSession(it) } }
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_play_circle)
                .setContentTitle(title).setContentText(detail).setLargeIcon(picture)
                .setContentIntent(open).setOngoing(playing).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(action(R.drawable.ic_fast_rewind, "Back 10 seconds", "back", 11))
                .addAction(action(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (playing) "Pause" else "Play", "toggle", 12))
                .addAction(action(R.drawable.ic_fast_forward, "Forward 10 seconds", "forward", 13))
                .setStyle(style)
                .build()
        }
    }
}
