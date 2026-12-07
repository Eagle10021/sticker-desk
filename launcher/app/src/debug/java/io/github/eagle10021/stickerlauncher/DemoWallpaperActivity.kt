package io.github.eagle10021.stickerlauncher

import android.app.Activity
import android.app.WallpaperManager
import android.os.Bundle
import java.io.File

/** Debug builds only: sets cache/wallpaper.png as the wallpaper, for testing colours. */
class DemoWallpaperActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { File(cacheDir, "wallpaper.png").inputStream().use { getSystemService(WallpaperManager::class.java).setStream(it) } }
        finish()
    }
}
