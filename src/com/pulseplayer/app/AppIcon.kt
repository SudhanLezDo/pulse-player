package com.pulseplayer.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp

/**
 * The launcher icon (and the TV banner), chosen in the settings. It is separate from the accent colour.
 * Each choice is an activity-alias in the manifest; exactly one of them is enabled at a time.
 * The colours here are those of res/drawable/ic_bg_*.xml; the banners come from test-tools/banners.mjs.
 */
object AppIcon {
    class Choice(val key: String, val name: String, val colors: List<Color>)

    val all = listOf(
        Choice("Classic", "Classic", listOf(Color(0xFFE8743A), Color(0xFF7A2B3C), Color(0xFF150D18))),
        Choice("Ocean", "Ocean", listOf(Color(0xFF2E9BE0), Color(0xFF1F3C7A), Color(0xFF0B1020))),
        Choice("Forest", "Forest", listOf(Color(0xFF3DBE7A), Color(0xFF1E5C46), Color(0xFF0A1510))),
        Choice("Berry", "Berry", listOf(Color(0xFFE0457B), Color(0xFF7A2150), Color(0xFF160A12))),
        Choice("Violet", "Violet", listOf(Color(0xFF8C6CF0), Color(0xFF3E2B7A), Color(0xFF100B1A))),
        Choice("Midnight", "Midnight", listOf(Color(0xFF5A6478), Color(0xFF262B36), Color(0xFF0B0D12))),
    )

    /** Read once, then kept, so the logo in the app can follow it without asking the system on every picture. */
    private var chosen by androidx.compose.runtime.mutableStateOf<Choice?>(null)

    private fun component(ctx: Context, key: String) = ComponentName(ctx, "${ctx.packageName}.Icon$key")

    /** The enabled one, read from the system so it is right even after a reinstall. */
    fun current(ctx: Context): Choice = chosen ?: read(ctx).also { chosen = it }
    private fun read(ctx: Context): Choice {
        val pm = ctx.packageManager
        return all.firstOrNull { c ->
            when (pm.getComponentEnabledSetting(component(ctx, c.key))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> c.key == "Classic" // as in the manifest
                else -> false
            }
        } ?: all.first()
    }

    /** The new one first, then the others off, so there is never a moment without an icon. Some launchers close the app once. */
    /** The launcher icon of a choice, also shown in Recents. */
    fun mipmap(key: String) = when (key) { "Ocean" -> R.mipmap.ic_launcher_ocean; "Forest" -> R.mipmap.ic_launcher_forest; "Berry" -> R.mipmap.ic_launcher_berry; "Violet" -> R.mipmap.ic_launcher_violet; "Midnight" -> R.mipmap.ic_launcher_midnight; else -> R.mipmap.ic_launcher }
    /** Recents shows the chosen icon: the app runs as MainActivity (not as an icon alias), so it would show the default one otherwise. */
    fun showInRecents(a: android.app.Activity) {
        // As a picture: an icon given by resource did not show on Android 16
        runCatching {
            val px = (48 * a.resources.displayMetrics.density).toInt()
            val d = a.getDrawable(mipmap(current(a).key)) ?: return
            val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, px, px); d.draw(android.graphics.Canvas(bmp))
            @Suppress("DEPRECATION") a.setTaskDescription(android.app.ActivityManager.TaskDescription(null, bmp))
        }
    }
    fun set(ctx: Context, key: String) {
        chosen = all.first { it.key == key }
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(component(ctx, key), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        // The app runs as MainActivity, never as an icon alias (IconLauncher), so the icons switch in place without closing it
        all.filter { it.key != key }.forEach {
            runCatching { pm.setComponentEnabledSetting(component(ctx, it.key), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
        }
        // The picker is a popup: its context wraps the Activity, so look through the wrappers for it
        generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity }?.let { showInRecents(it as android.app.Activity) }
    }
}

/** How a choice looks: the phone's Classic is the dark tile with the orange sign, all others the gradient with the white sign. */
@Composable
fun AppIconPreview(c: AppIcon.Choice, size: Dp, tv: Boolean, modifier: Modifier = Modifier) {
    val classicPhone = c.key == "Classic" && !tv
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(if (classicPhone) Brush.linearGradient(listOf(Color(0xFF24180F), Color(0xFF24180F))) else Brush.linearGradient(c.colors, Offset.Zero, Offset.Infinite)),
        contentAlignment = Alignment.Center
    ) { Image(painterResource(if (classicPhone) R.drawable.ic_fg else R.drawable.ic_fg_tv), null, Modifier.requiredSize(size * 1.45f)) }
}
