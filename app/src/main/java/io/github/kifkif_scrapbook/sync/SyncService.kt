package io.github.kifkif_scrapbook.sync

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.github.kifkif_scrapbook.AppSettings

/**
 * Background sync at home (option in Settings, off by default).
 *
 * While it runs, KifKif keeps looking for the friend's phone on the Wi-Fi even
 * when the app is closed, and syncs when it finds it. Android requires a
 * visible notification for this; ours is quiet (lowest importance).
 * It reuses exactly the same discovery and encrypted exchange as the app (LanSync).
 */
class SyncService : Service() {

    private var holding = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppSettings.init(this)
        if (!AppSettings.autoSync) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = SyncNotifications.background(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    SyncNotifications.BACKGROUND_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(SyncNotifications.BACKGROUND_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start background sync: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!holding) {
            holding = true
            LanSync.get(this).acquire("service")
        }
        // If Android stops the service to free memory, restart it when possible.
        return START_STICKY
    }

    override fun onDestroy() {
        if (holding) {
            holding = false
            LanSync.get(this).release("service")
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "KifKifService"

        /** Starts background sync if the option is on. Safe to call often. */
        fun startIfEnabled(context: Context) {
            AppSettings.init(context)
            if (!AppSettings.autoSync) return
            try {
                context.startForegroundService(Intent(context, SyncService::class.java))
            } catch (e: Exception) {
                // Android may refuse when KifKif is in the background; it starts next time the app opens.
                Log.w(TAG, "Start refused: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SyncService::class.java))
        }
    }
}

/** Restarts background sync after the phone restarts or KifKif is updated (if the option is on). */
class SyncBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> SyncService.startIfEnabled(context)
        }
    }
}
