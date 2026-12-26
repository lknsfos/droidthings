package biz.qbsystems.droidthings

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * Keeps the connection to the Mac alive while an image is being made. Draw Things cancels a
 * generation when the client goes away, so the phone must not sleep half way through.
 */
class GenerationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val generator get() = (application as DroidThingsApp).services.generator
    private val imports get() = (application as DroidThingsApp).services.imports
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Generation progress", NotificationManager.IMPORTANCE_LOW),
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidThings:generation").apply { acquire(MAX_AWAKE_MS) }
        @Suppress("DEPRECATION")
        wifiLock = getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "DroidThings:generation").apply { acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIFICATION, notification(generator.running.value, imports.state.value.working), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (intent?.action == ACTION_CANCEL) if (generator.running.value != null) generator.cancel() else imports.cancel()
        watcher?.cancel()
        watcher = scope.launch {
            combine(generator.running, imports.state) { running, imports -> running to imports.working }
                // Android drops notifications that come too fast.
                .distinctUntilChangedBy { (running, importing) -> listOf(running?.label, importing?.label, importing?.run { (fraction * 50).toInt() }) }
                .collect { (running, importing) ->
                    if (running == null && importing == null) stopSelf(startId)
                    else getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(running, importing))
                }
        }
        return START_NOT_STICKY
    }

    // Android limits how long this kind of service may run each day.
    override fun onTimeout(startId: Int, fgsType: Int) {
        generator.interrupt()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun notification(running: Running?, importing: Importing?): Notification {
        val importOnly = importing?.takeIf { running == null }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, GenerationService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val fraction = if (importOnly != null) importOnly.fraction else running?.fraction
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_create)
            .setContentTitle(importOnly?.let { "Adding ${it.name}" } ?: "Making an image")
            .setContentText(importOnly?.label ?: listOfNotNull(running?.label, running?.timeLeft(System.currentTimeMillis())).joinToString(" · "))
            .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
            .setContentIntent(open)
            .addAction(0, "Cancel", cancel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "generation"
        private const val NOTIFICATION = 1
        private const val ACTION_CANCEL = "cancel"
        private const val MAX_AWAKE_MS = 2 * 60 * 60 * 1000L

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, GenerationService::class.java))
    }
}
