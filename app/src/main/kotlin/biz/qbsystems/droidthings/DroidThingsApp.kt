package biz.qbsystems.droidthings

import android.app.Application
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class DroidThingsApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings by lazy { SettingsStore(this) }
    val gallery by lazy { GalleryStore(this) }
    val server by lazy { ServerRepository(this, settings, scope) }
    val generator by lazy { Generator(this, server, settings, gallery, scope) }

    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
    }

    companion object {
        /** Shown on the Mac as the device that asked for the image. */
        val deviceName: String get() = Build.MODEL ?: "Android"
    }
}
