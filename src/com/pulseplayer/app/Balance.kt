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
 * Left / right balance for headphones, phones and tablets only. The player's own: it changes the sound of this player,
 * with a value per headphone, whether SoundPulse is installed or not (the user wants no link between the two apps).
 */
@RequiresApi(28)
class Balance(private val ctx: Context) {
    /** [db] -10 (left) to 10 (right). */
    data class State(val headphone: Boolean = false, val name: String = "", val db: Float = 0f)
    var state by mutableStateOf(State()); private set

    private val sp = ctx.getSharedPreferences("balance", Context.MODE_PRIVATE)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var key = ""

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(d: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(d: Array<out AudioDeviceInfo>) = refresh()
    }

    /** One value per headphone, by its name. */
    private fun output(): Pair<String, String>? {
        val all = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        fun name(d: AudioDeviceInfo, other: String) = d.productName?.toString()?.trim()?.ifEmpty { null } ?: other
        all.lastOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == 26 /* BLE headset */ }?.let { val n = name(it, "Bluetooth headphones"); return "bt:" + n.lowercase().replace(Regex("\\s+"), " ") to n }
        all.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE }?.let { val n = name(it, "USB headphones"); return "usb:$n" to n }
        if (all.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES }) return "wired:headset" to "Wired headphones"
        return null
    }

    fun refresh() {
        val out = output()
        key = out?.first.orEmpty()
        state = State(out != null, out?.second.orEmpty(), out?.let { sp.getFloat(it.first, 0f) } ?: 0f)
        apply()
    }

    fun change(v: Float) {
        val db = ((v * 10).roundToInt() / 10f).coerceIn(-10f, 10f)
        if (!state.headphone || db == state.db) return
        state = state.copy(db = db)
        if (key.isNotEmpty()) sp.edit().putFloat(key, db).apply()
        apply()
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

    private fun wanted() = if (state.headphone) state.db else 0f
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
        drop()
    }

    companion object { val possible get() = Build.VERSION.SDK_INT >= 28 }
}

/** "Centre", "Left 2.3 dB" */
fun balanceText(db: Float) = if (abs(db) < 0.05f) "Centre" else (if (db < 0) "Left " else "Right ") + "%.1f dB".format(abs(db))
