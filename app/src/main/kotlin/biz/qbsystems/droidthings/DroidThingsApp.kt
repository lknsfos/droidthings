package biz.qbsystems.droidthings

import android.app.Application
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class DroidThingsApp : Application() {
    val services by lazy {
        Services(
            AndroidPlatform(this), PreferencesStorage(this), filesDir, cacheDir,
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    override fun onCreate() {
        super.onCreate()
        services.crashes.install("DroidThings ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}")
    }
}
