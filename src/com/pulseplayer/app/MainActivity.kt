package com.pulseplayer.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.hasExtra("tv")) forceTv = intent.getBooleanExtra("tv", false)
        val tv = isTv(this)
        setContent {
            val dark = wantsDark(tv)
            DisposableEffect(dark) {
                edgeToEdge(dark)
                window.setBackgroundDrawable(ColorDrawable(if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE))
                onDispose { }
            }
            AppTheme(dark) {
                val allowed = remember(refresh) { canRead() }
                LaunchedEffect(allowed) { withContext(Dispatchers.IO) { Fonts.prepare(this@MainActivity); Update.clean(this@MainActivity); Thumbs.clean(this@MainActivity) } }
                if (!allowed) Welcome(::requestAccess) else if (tv) TvHome(refresh, intent.getBooleanExtra("settings", false)) else PhoneHome(refresh)
            }
        }
    }
    /** A drive was plugged in or taken out. */
    private val drives = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context, i: Intent) { refresh++ } }
    override fun onStart() {
        super.onStart()
        val f = android.content.IntentFilter().apply { listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_EJECT).forEach { addAction(it) }; addDataScheme("file") }
        registerReceiver(drives, f)
    }
    // The list turned for a film (PlayerActivity.open); once the player covers it, it follows the phone again
    override fun onStop() { super.onStop(); unregisterReceiver(drives); requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    override fun onResume() { super.onResume(); refresh++ } // new progress, USB drives, permissions

    private fun canRead(): Boolean {
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    /** All-files access also shows subtitle files on USB. Some TVs have no such settings page: ask for videos only. */
    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val pkg = Uri.parse("package:$packageName")
            for (i in listOf(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg), Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)))
                if (runCatching { startActivity(i) }.isSuccess) return
        }
        ask.launch(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

@Composable
private fun Welcome(requestAccess: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    Column(Modifier.fillMaxSize().background(Ink).padding(32.dp, 72.dp), Arrangement.Bottom) {
        Icon(painterResource(R.drawable.ic_play_circle), null, Modifier.pop().size(56.dp), tint = AccentText)
        Text("Your videos,\nyour size.", Modifier.arrive(1).padding(top = 18.dp), color = Paper, fontSize = 42.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.5).sp)
        Text("Allow file access so Pulse Player can find your videos and the subtitles next to them.", Modifier.arrive(2).widthIn(max = 420.dp).padding(top = 14.dp, bottom = 26.dp), color = Quiet, fontSize = 16.sp)
        PillButton("Allow access", Modifier.arrive(3).focusRequester(focus), requestAccess)
    }
}
