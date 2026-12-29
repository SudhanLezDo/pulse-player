package com.pulseplayer.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** This version, with what the last check said after it ("0.7.5  ·  Up to date"): the version must always be readable. */
fun Update.withVersion() = listOf("Version ${BuildConfig.VERSION_NAME}", status).filter { it.isNotEmpty() }.joinToString("  ·  ")

/** In-app update: version.json next to the APK on the update site says what the newest version is. */
object Update {
    data class Info(val code: Int, val name: String, val notes: String, val apkUrl: String, val sha256: String)

    var available by mutableStateOf<Info?>(null); private set
    var status by mutableStateOf(""); private set
    var progress by mutableStateOf(0f); private set
    /** From the tap on Update until the first bytes arrive. */
    var starting by mutableStateOf(false); private set
    private var busy = false
    private var checkedAt = 0L

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 20_000; useCaches = false
    }

    suspend fun check(force: Boolean) {
        val base = BuildConfig.UPDATE_BASE
        if (base.isEmpty()) { if (force) status = "Updates are not set up yet"; return }
        if (busy || (!force && System.currentTimeMillis() - checkedAt < 10 * 60_000L)) return
        if (force) status = "Checking…"
        runCatching {
            withContext(Dispatchers.IO) {
                val j = JSONObject(connect("$base/version.json?t=${System.currentTimeMillis()}").inputStream.bufferedReader().use { it.readText() })
                Info(j.getInt("versionCode"), j.getString("versionName"), j.optString("notes"), base + j.getString("apkUrl"), j.getString("sha256"))
            }
        }.onSuccess {
            checkedAt = System.currentTimeMillis()
            available = it.takeIf { i -> i.code > BuildConfig.VERSION_CODE }
            status = if (available == null) "Up to date" else "Version ${it.name} is ready"
        }.onFailure { if (force) status = "Could not check for updates" }
    }

    suspend fun install(ctx: Context) {
        val info = available ?: return
        if (busy) return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            status = "Allow Pulse Player to install apps, then try again"
            runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))) }
            return
        }
        busy = true
        starting = true
        try {
            val apk = withContext(Dispatchers.IO) { download(ctx, info) }
            status = "Opening the installer…"
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    // CLEAR_TASK: the installer leaves a hidden window behind after an update; reopening that old task swallowed the
                    // next install (on a TCL TV the first tap showed nothing, the second worked)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Update failed: ${e.message}"
        } finally {
            busy = false
            starting = false
            progress = 0f
        }
    }

    private fun folder(ctx: Context) = File(ctx.filesDir, "update")
    /** At start: the installed or abandoned file only takes up space. */
    fun clean(ctx: Context) { if (!busy) folder(ctx).deleteRecursively() }

    private fun download(ctx: Context, info: Info): File {
        // Not the cache folder: Android may empty that at any moment when storage is low
        val dir = folder(ctx).apply { deleteRecursively(); mkdirs() }
        if (dir.usableSpace < 120_000_000) throw java.io.IOException("not enough free storage")
        val file = File(dir, "PulsePlayer.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val c = connect(info.apkUrl)
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n); digest.update(buf, 0, n)
                    done += n
                    starting = false
                    if (total > 0) progress = done.toFloat() / total
                    status = if (total > 0) "Downloading ${done * 100 / total}%" else "Downloading ${done / 1_000_000} MB"
                }
            }
        }
        val sum = digest.digest().joinToString("") { "%02x".format(it) }
        check(sum.equals(info.sha256, ignoreCase = true)) { "the download is damaged" }
        return file
    }
}
