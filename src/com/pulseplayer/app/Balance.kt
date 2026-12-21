package com.pulseplayer.app

import android.content.Context
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Left / right balance for headphones, phones and tablets only.
 * Exactly one app does the work: while SoundPulse is on it changes the sound of the whole device, so this class only shows and moves
 * SoundPulse's own value (see LinkProvider there). Otherwise it changes the sound of this player itself, with a value per headphone.
 */
@RequiresApi(28)
class Balance(private val ctx: Context) {
    /** [db] -10 (left) to 10 (right). [linked] = SoundPulse does the work. [boosting] = SoundPulse also makes it louder.
     *  [offer] = SoundPulse is new here and at the centre, but this player has a value for the headphones: take it over?
     *  [boostDb] = SoundPulse's booster, 0 to 20; [canBoost] = this SoundPulse lets the player move it (1.2.43 and later). */
    data class State(val headphone: Boolean = false, val name: String = "", val db: Float = 0f, val linked: Boolean = false, val boosting: Boolean = false, val offer: Float = 0f, val boostDb: Float = 0f, val canBoost: Boolean = false)
    var state by mutableStateOf(State()); private set

    private val link = Uri.parse("content://com.soundpulse.app.link/state")
    private val sp = ctx.getSharedPreferences("balance", Context.MODE_PRIVATE)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("balance").apply { start() }
    private val worker = Handler(thread.looper)
    private var key = ""
    private var movedAt = 0L

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>) = refresh()
    }
    private val watch = object : ContentObserver(main) { override fun onChange(self: Boolean) = refresh() }
    private var watching = false

    private fun ask(what: String, extras: Bundle? = null): Bundle? = runCatching { ctx.contentResolver.call(link, what, null, extras) }.getOrNull()

    /** The same names that SoundPulse uses, so a headphone is the same one in both apps. */
    private fun output(): Pair<String, String>? {
        val all = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        fun name(d: AudioDeviceInfo, other: String) = d.productName?.toString()?.trim()?.ifEmpty { null } ?: other
        all.lastOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == 26 /* BLE headset */ }?.let { val n = name(it, "Bluetooth headphones"); return "bt:" + n.lowercase().replace(Regex("\\s+"), " ") to n }
        all.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE }?.let { val n = name(it, "USB headphones"); return "usb:$n" to n }
        if (all.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES }) return "wired:headset" to "Wired headphones"
        return null
    }

    fun refresh() { worker.removeCallbacks(read); worker.post(read) }
    private val read = Runnable {
        val out = output()
        val b = ask("get")
        val own = out?.let { sp.getFloat(it.first, 0f) } ?: 0f
        val linked = b?.getBoolean("working") == true
        val theirs = if (linked) b!!.getFloat("balanceDb") else 0f
        val offer = if (linked && out != null && !sp.getBoolean("met " + out.first, false) && abs(own) >= 0.05f && abs(theirs) < 0.05f) own else 0f
        // From the first meeting on both keep the same value, so it stays when SoundPulse is switched off
        if (linked && out != null && offer == 0f) sp.edit().putBoolean("met " + out.first, true).putFloat(out.first, theirs).apply()
        val boostDb = if (linked) b!!.getFloat("boostDb") else 0f
        val next = State(out != null, if (linked) b!!.getString("deviceName").orEmpty() else out?.second.orEmpty(), if (linked) theirs else own, linked, boostDb > 0.05f, offer, boostDb, linked && b!!.getBoolean("canBoost"))
        main.post {
            key = out?.first.orEmpty()
            if (b != null && !watching) { watching = true; runCatching { ctx.contentResolver.registerContentObserver(link, false, watch) } }
            // While the finger moves the slider, an older answer must not pull it back
            state = if (android.os.SystemClock.uptimeMillis() - movedAt < 600) next.copy(db = state.db, boostDb = state.boostDb, boosting = state.boosting) else next
            apply()
        }
    }

    fun change(v: Float) {
        val db = ((v * 10).roundToInt() / 10f).coerceIn(-10f, 10f)
        if (!state.headphone || db == state.db) return
        movedAt = android.os.SystemClock.uptimeMillis()
        state = state.copy(db = db, offer = 0f)
        if (state.linked) {
            if (key.isNotEmpty()) sp.edit().putBoolean("met $key", true).apply()
            worker.removeCallbacksAndMessages(this); worker.postAtTime({ ask("set", Bundle().apply { putFloat("balanceDb", db) }) }, this, android.os.SystemClock.uptimeMillis()) }
        else { if (key.isNotEmpty()) sp.edit().putFloat(key, db).apply(); apply() }
    }

    /** SoundPulse's booster for these headphones, in dB. Only while [State.canBoost]. */
    fun boost(db: Float) {
        val v = ((db * 10).roundToInt() / 10f).coerceIn(0f, 20f)
        if (!state.canBoost || v == state.boostDb) return
        movedAt = android.os.SystemClock.uptimeMillis()
        state = state.copy(boostDb = v, boosting = v > 0.05f)
        worker.removeCallbacksAndMessages(boostToken)
        worker.postAtTime({ ask("set", Bundle().apply { putFloat("boostDb", v) }) }, boostToken, android.os.SystemClock.uptimeMillis() + 60)
    }
    private val boostToken = Any()

    fun answer(use: Boolean) {
        val v = state.offer
        sp.edit().putBoolean("met $key", true).apply()
        state = state.copy(offer = 0f)
        if (use) change(v) else refresh()
    }

    // ---- the player's own sound
    private var session = 0
    private var effect: DynamicsProcessing? = null
    private var left = 0f; private var right = 0f

    /** The engine does it itself (mpv): set while that engine plays. */
    var own: ((Float) -> Boolean)? = null
        set(v) { field = v; if (v != null) { drop(); session = 0 }; apply() }
    fun attach(id: Int) { if (id == session && own == null) return; own = null; drop(); session = id; apply() }
    private fun drop() { main.removeCallbacks(glide); runCatching { effect?.release() }; effect = null; left = 0f; right = 0f }

    private fun wanted() = if (state.headphone && !state.linked) state.db else 0f
    private fun apply() {
        own?.let { it(wanted()); return }
        if (session <= 0) return
        if (effect == null) {
            if (abs(wanted()) < 0.05f) return
            // Two channels, and nothing but a gain for each: no equaliser, no compressor, no limiter
            effect = runCatching {
                DynamicsProcessing(0, session, DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2, false, 0, false, 0, false, 0, false).build()).apply { setInputGainAllChannelsTo(0f); enabled = true }
            }.onFailure { android.util.Log.w("PulsePlayer", "balance: ${it.message}") }.getOrNull() ?: return
        }
        main.removeCallbacks(glide); main.post(glide)
    }
    /** In small steps, so a change never clicks. At the centre the effect is taken away again. */
    private val glide = object : Runnable {
        override fun run() {
            val e = effect ?: return
            val w = wanted()
            fun step(now: Float, to: Float) = if (abs(to - now) <= 0.5f) to else now + if (to > now) 0.5f else -0.5f
            left = step(left, -w / 2); right = step(right, w / 2)
            runCatching { e.setInputGainbyChannel(0, left); e.setInputGainbyChannel(1, right) }
            if (left != -w / 2 || right != w / 2) main.postDelayed(this, 20) else if (w == 0f) drop()
        }
    }

    // Last, because it uses everything above
    init { audio.registerAudioDeviceCallback(devices, main); refresh() }

    fun close() {
        audio.unregisterAudioDeviceCallback(devices)
        if (watching) ctx.contentResolver.unregisterContentObserver(watch)
        drop(); thread.quitSafely()
    }

    companion object { val possible get() = Build.VERSION.SDK_INT >= 28 }
}

/** "Centre", "Left 2.3 dB" */
fun balanceText(db: Float) = if (abs(db) < 0.05f) "Centre" else (if (db < 0) "Left " else "Right ") + "%.1f dB".format(abs(db))
