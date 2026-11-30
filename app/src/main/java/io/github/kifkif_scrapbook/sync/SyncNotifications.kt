package io.github.kifkif_scrapbook.sync

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.kifkif_scrapbook.MainActivity
import io.github.kifkif_scrapbook.R

/**
 * KifKif's two notifications:
 *  - a quiet, permanent one while background sync runs (Android requires it);
 *  - "Lina added 3 new things" when a sync brings new items while KifKif is closed.
 * They only ever show a name and a number, never what was added (lock screen privacy).
 */
object SyncNotifications {
    /** Public so Settings can open this category's switch ("hide this notification"). */
    const val CHANNEL_BACKGROUND = "background_sync"
    private const val CHANNEL_NEW = "new_from_friend"
    const val BACKGROUND_ID = 1
    private const val NEW_ID = 2
    /** Extra on the intent that opens KifKif from a notification. */
    const val EXTRA_OPEN = "kifkif_open"
    const val OPEN_FRIEND = "friend"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_BACKGROUND, "Sync at home", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while KifKif syncs automatically on your home Wi-Fi."
                setShowBadge(false)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEW, "New from your friend", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When your friend added something to their collection."
            }
        )
    }

    private fun openApp(context: Context, toFriend: Boolean): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (toFriend) putExtra(EXTRA_OPEN, OPEN_FRIEND)
        }
        return PendingIntent.getActivity(
            context,
            if (toFriend) 1 else 0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** The quiet notification of the background sync service. */
    fun background(context: Context): Notification {
        ensureChannels(context)
        return Notification.Builder(context, CHANNEL_BACKGROUND)
            .setSmallIcon(R.drawable.ic_stat_kifkif)
            .setContentTitle("KifKif syncs at home")
            .setContentText("Your collections update when you're both on the same Wi-Fi.")
            .setContentIntent(openApp(context, toFriend = false))
            // Not "ongoing": on Android 14+ it can be swiped away and stays gone; sync keeps running.
            .build()
    }

    /** "Lina added 3 new things": shown only if notifications are allowed. */
    fun newItems(context: Context, friendName: String, count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannels(context)
        val who = friendName.ifBlank { "Your friend" }
        val what = if (count == 1) "1 new thing" else "$count new things"
        val notification = Notification.Builder(context, CHANNEL_NEW)
            .setSmallIcon(R.drawable.ic_stat_kifkif)
            .setContentTitle("$who added $what")
            .setContentText("Open KifKif to see their collection.")
            .setContentIntent(openApp(context, toFriend = true))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(NEW_ID, notification)
    }
}
