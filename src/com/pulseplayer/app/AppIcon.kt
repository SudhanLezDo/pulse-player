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
    fun set(ctx: Context, key: String) {
        chosen = all.first { it.key == key }
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(component(ctx, key), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        // Android closes the app when the icon it was opened from is switched off, and it did not come back. So the app is first
        // opened again through the new icon, and the old ones are switched off a moment later: the new window survives that.
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setComponent(component(ctx, key))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        val app = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            all.filter { it.key != key }.forEach {
                runCatching { app.packageManager.setComponentEnabledSetting(component(app, it.key), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
            }
        }, 700)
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
