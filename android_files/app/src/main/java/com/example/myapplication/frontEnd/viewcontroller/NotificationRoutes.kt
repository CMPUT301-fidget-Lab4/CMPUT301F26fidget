package com.example.myapplication.frontEnd.viewcontroller

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.NotificationViews.NOTIFICATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.NotificationViews.NotificationsScreen
import kotlinx.coroutines.tasks.await

private const val NOTIFICATION_PREVIEW_PREFERENCES = "notification_preview"
private const val NOTIFICATION_DISMISSAL_PREFERENCES = "notification_dismissals"

/** Shares the current profile's locally seen and dismissed notifications with the dashboard. */
@Composable
internal fun rememberLocalNotifications(profileId: String?): LocalNotifications {
    val context = LocalContext.current.applicationContext
    val previewPreferences = remember(context) {
        context.getSharedPreferences(NOTIFICATION_PREVIEW_PREFERENCES, Context.MODE_PRIVATE)
    }
    val dismissalPreferences = remember(context) {
        context.getSharedPreferences(NOTIFICATION_DISMISSAL_PREFERENCES, Context.MODE_PRIVATE)
    }
    return remember(previewPreferences, dismissalPreferences, profileId) {
        LocalNotifications(profileId, previewPreferences, dismissalPreferences)
    }
}

internal class LocalNotifications(
    private val profileId: String?,
    private val previewPreferences: SharedPreferences,
    private val dismissalPreferences: SharedPreferences
) {
    private var seenIds by mutableStateOf(profileId?.let { previewPreferences.getStringSet(it, null)?.toSet() }.orEmpty())
    private var dismissedIds by mutableStateOf(
        profileId?.let { dismissalPreferences.getStringSet(it, null)?.toSet() }.orEmpty()
    )

    fun received(inbox: LotteryNotificationInbox): LotteryNotificationInbox? =
        inbox.takeIf { profileId != null && it.userId == profileId }?.let {
            it.copy(notifications = it.notifications.filterNot { notification -> notification.id in dismissedIds })
        }

    fun unseen(inbox: LotteryNotificationInbox): List<AppNotification> =
        received(inbox)?.notifications.orEmpty().filterNot { it.id in seenIds }

    fun markSeen(notifications: List<AppNotification>) {
        val userId = profileId ?: return
        val updatedIds = seenIds + notifications.map { it.id }
        if (updatedIds != seenIds) {
            seenIds = updatedIds
            previewPreferences.edit().putStringSet(userId, updatedIds).apply()
        }
    }

    fun dismiss(userId: String, notifications: List<AppNotification>) {
        if (userId != profileId) return
        val updatedIds = dismissedIds + notifications.map { it.id }
        if (updatedIds != dismissedIds) {
            dismissedIds = updatedIds
            dismissalPreferences.edit().putStringSet(userId, updatedIds).apply()
        }
    }
}

/** Connects the selected notification tab and its actions to the current profile. */
@Composable
internal fun NotificationsRoute(
    navController: NavController,
    lifecycle: Lifecycle,
    currentProfile: State<User?>,
    currentUsers: State<List<User>>,
    notificationRepository: NotificationRepository,
    lotteryRepository: LotteryRepository,
    localNotifications: LocalNotifications,
    onOpenConversation: (String) -> Unit
) {
    val inbox by notificationRepository.inbox.collectAsState()
    val lotteries by lotteryRepository.snapshots.collectAsState()
    val profile = currentProfile.value
    val userId = profile?.deviceID
    val role = profile?.userType?.trim()?.lowercase()
    val senderId = userId?.takeIf { it.isNotBlank() && role in setOf("campsite owner", "admin") }
    var showingSent by rememberSaveable(senderId) { mutableStateOf(false) }
    val receivedInbox = localNotifications.received(inbox)?.let { saved ->
        saved.copy(notifications = saved.notifications.map { notification ->
            val invitation = notification.coHostInvitation
            val registration = lotteries.allLotteries[notification.lotteryId]?.period
            if (invitation == null || registration == null) {
                notification
            } else {
                notification.copy(coHostInvitation = invitation.copy(
                    registrationStart = registration.registrationStart,
                    registrationEnd = registration.registrationEnd
                ))
            }
        })
    }
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(userId, receivedInbox?.notifications, showingSent, lifecycleState) {
        if (userId == null || receivedInbox == null || (senderId != null && showingSent) ||
            lifecycleState != Lifecycle.State.RESUMED || currentProfile.value?.deviceID != userId
        ) return@LaunchedEffect

        // Tray delivery uses its own read flag. Viewing Received only clears the welcome preview.
        localNotifications.markSeen(receivedInbox.notifications)
    }
    val sentHistory = if (senderId != null && showingSent) {
        key(senderId) {
            val history by remember(notificationRepository) {
                notificationRepository.observeSentNotifications(senderId)
            }.collectAsState(SentNotificationHistory())
            history
        }
    } else null
    val returnHome: () -> Unit = {
        if (navController.currentDestination?.route == NOTIFICATIONS_ROUTE) {
            val home = if (currentProfile.value == null) WELCOME_ROUTE else DASHBOARD_ROUTE
            if (!navController.popBackStack(home, inclusive = false)) {
                navController.navigate(home) {
                    popUpTo(navController.graph.id)
                    launchSingleTop = true
                }
            }
        }
    }
    BackHandler(onBack = returnHome)
    NotificationsScreen(
        inbox = receivedInbox,
        onBack = returnHome,
        sentHistory = sentHistory,
        showingSent = senderId != null && showingSent,
        recipientNames = if (showingSent) currentUsers.value.associate { it.deviceID to it.name } else emptyMap(),
        onSelectSent = if (senderId != null) { { showingSent = it } } else null,
        onSendNotification = if (senderId != null) {
            { navController.navigate(if (role == "admin") "AllActiveLotteries" else "MyCampsiteLotteries") }
        } else null,
        onOpenConversation = onOpenConversation.takeIf { userId != null },
        onRespondToCoHostInvitation = if (profile != null && senderId != null) {
            { notification, accept, bookingOverride ->
                val invitation = checkNotNull(notification.coHostInvitation)
                check(currentProfile.value?.deviceID == profile.deviceID && notification.userId == profile.deviceID) {
                    "Sign in as the invited campsite owner to respond."
                }
                lotteryRepository.respondToCoHostInvitation(
                    user = profile,
                    invitationId = notification.id,
                    lotteryId = notification.lotteryId,
                    primaryCampsiteId = invitation.primaryCampsiteId,
                    campsiteId = invitation.campsiteId,
                    bookingStart = invitation.bookingStart,
                    bookingEnd = invitation.bookingEnd,
                    accept = accept,
                    bookingOverride = bookingOverride
                ).await()
            }
        } else null,
        onClearNotifications = receivedInbox?.userId?.let { recipientId ->
            { notifications ->
                if (currentProfile.value?.deviceID == recipientId) {
                    localNotifications.dismiss(recipientId, notifications)
                }
            }
        }
    )
}
