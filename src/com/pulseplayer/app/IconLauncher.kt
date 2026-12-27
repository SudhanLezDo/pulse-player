package com.pulseplayer.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Every app icon (activity-alias) opens this invisible screen, which opens the real home screen by its own class and closes.
 * So the app never runs as an icon alias, and switching the icon (enabling one alias, disabling the others) cannot close it.
 * Before this, on some phones (the user's Oppo) the app closed and stayed closed when its icon was changed.
 */
class IconLauncher : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { intent?.extras?.let { putExtras(it) } })
        finish()
    }
}
