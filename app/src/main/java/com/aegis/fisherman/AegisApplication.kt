package com.aegis.fisherman

import android.app.Application
import android.os.Environment
import android.util.Log
import org.osmdroid.config.Configuration
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class AegisApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        // Install a last-resort uncaught exception handler that writes the stack trace to:
        //   1. Logcat (tag "AegisCrash")
        //   2. App's external Downloads folder so it's reachable from any file manager
        //      (Downloads is one of the few scoped-storage paths that pre-installed Files
        //      apps can read without SAF prompts)
        //   3. App cache dir — pulled via `adb shell run-as com.aegis.fisherman cat ...`
        //      even on devices that block Android/data access.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val text = "Thread: ${thread.name}\n${sw}\n"
            Log.e("AegisCrash", text)
            try {
                val downloads = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                File(downloads, "aegis_last_crash.txt").writeText(text)
            } catch (_: Exception) {
                // best-effort
            }
            try {
                File(cacheDir, "aegis_last_crash.txt").writeText(text)
            } catch (_: Exception) {
                // best-effort
            }
            previous?.uncaughtException(thread, throwable)
        }

        AegisServices.init(this)

        // osmdroid needs a user agent + a writable cache dir for downloaded/pre-loaded map tiles.
        // Tile packs (base map + bathymetry overlay) live under filesDir so they survive
        // without needing external storage permissions.
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = getExternalFilesDir(null) ?: filesDir
            osmdroidTileCache = java.io.File(osmdroidBasePath, "tiles")

            // Performance Boosters:
            tileDownloadThreads = 8 // Double the default for faster satellite loads
            tileFileSystemCacheMaxBytes = 500L * 1024 * 1024 // 500MB cache
            cacheMapTileCount = 100 // Keep more tiles in RAM for smooth panning
        }
    }
}
