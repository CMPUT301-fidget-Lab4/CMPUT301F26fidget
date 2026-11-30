package com.example.myapplication.features.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.myapplication.R

private const val LOTTERY_RESULTS_CHANNEL_ID = "lottery_results"
private const val MESSAGES_CHANNEL_ID = "reservation_messages"

/** Posts inbox alerts to Android's notification tray when the selected channel allows them. */
internal class AndroidLotteryNotificationPresenter(
    private val manager: NotificationManager,
    private val canPost: () -> Boolean,
    private val buildNotification: (AppNotification) -> Notification
) {
    /** Posts [notification] using [id] as its tag, returning false when posting is disabled. */
    fun post(id: String, notification: AppNotification): Boolean {
        if (!canPost()) return false
        manager.notify(id, 0, buildNotification(notification))
        return true
    }

    /** Creates tray presenters for the two channels observed by the application. */
    companion object {
        /** Creates a presenter for lottery alerts, or returns null if the notification service is unavailable. */
        fun create(context: Context): AndroidLotteryNotificationPresenter? =
            createForChannel(context, LOTTERY_RESULTS_CHANNEL_ID, "Lottery results")

        /** Creates a presenter for message alerts, or returns null if the notification service is unavailable. */
        fun createForMessages(context: Context): AndroidLotteryNotificationPresenter? =
            createForChannel(context, MESSAGES_CHANNEL_ID, "Messages")

        /**
         * Registers the chosen channel and checks its availability and notification permission before
         * each post. The presenter uses type-based titles and reuses the inbox ID as the Android tag.
         */
        private fun createForChannel(
            context: Context,
            channelId: String,
            channelName: String
        ): AndroidLotteryNotificationPresenter? {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return null
            manager.createNotificationChannel(
                NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_HIGH)
            )
            return AndroidLotteryNotificationPresenter(
                manager,
                canPost = {
                    val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    val channel = manager.getNotificationChannel(channelId)
                    permissionGranted && manager.areNotificationsEnabled() &&
                        channel != null && channel.importance != NotificationManager.IMPORTANCE_NONE
                },
                buildNotification = { notification ->
                    NotificationCompat.Builder(context, channelId)
                        .setSmallIcon(R.drawable.ic_launcher_foreground)
                        .setContentTitle(notification.displayTitle())
                        .setContentText(notification.message)
                        .setOnlyAlertOnce(true)
                        .setAutoCancel(true)
                        .build()
                }
            )
        }
    }
}
