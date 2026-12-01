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
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val LOTTERY_RESULTS_CHANNEL_ID = "lottery_results"
private const val MESSAGES_CHANNEL_ID = "reservation_messages"
private val registrationDateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/** Posts inbox alerts to Android's notification tray when the selected channel allows them.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 01.03.01 & 01.03.02 (notified when I win or lose the campsite lottery) | implements
 * US 01.10.01 (opt out of receiving notifications) | major role
 * US 01.14.01 (entrant messages the owner about a reservation) | major role
 * US 02.12.01 (owner messages a user reserving their campsite) | major role
 *
 */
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

    companion object {
        fun create(context: Context): AndroidLotteryNotificationPresenter? =
            createForChannel(context, LOTTERY_RESULTS_CHANNEL_ID, "Lottery results")

        fun createForMessages(context: Context): AndroidLotteryNotificationPresenter? =
            createForChannel(context, MESSAGES_CHANNEL_ID, "Messages")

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
                    val invitation = notification.coHostInvitation
                    val start = invitation?.registrationStart
                    val end = invitation?.registrationEnd
                    NotificationCompat.Builder(context, channelId)
                        .setSmallIcon(R.drawable.ic_launcher_foreground)
                        .setContentTitle(notification.displayTitle())
                        .setContentText(notification.message)
                        .apply {
                            if (start != null && end != null) {
                                val opens = "Registration opens ${registrationDateFormat.format(start)}"
                                val closes = "Closes ${registrationDateFormat.format(end)} (Alberta time)"
                                setContentText(opens)
                                setStyle(NotificationCompat.BigTextStyle().bigText("${notification.message}\n$opens\n$closes"))
                            }
                        }
                        .setOnlyAlertOnce(true)
                        .setAutoCancel(true)
                        .build()
                }
            )
        }
    }
}
