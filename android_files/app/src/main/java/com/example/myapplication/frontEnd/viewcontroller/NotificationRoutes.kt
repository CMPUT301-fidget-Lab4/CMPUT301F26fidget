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
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.NotificationViews.NOTIFICATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.NotificationViews.NotificationsScreen

private const val NOTIFICATION_PREVIEW_PREFERENCES = "notification_preview"

/**
 * Shares local preview history between the dashboard and the notifications destination.
 *
 * @return A history scoped to [profileId] and retained for that profile across recompositions.
 */
@Composable
internal fun rememberNotificationPreviews(profileId: String?): NotificationPreviews {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) {
        context.getSharedPreferences(NOTIFICATION_PREVIEW_PREFERENCES, Context.MODE_PRIVATE)
    }
    return remember(preferences, profileId) { NotificationPreviews(profileId, preferences) }
}

/**
 * Tracks the notification IDs already shown for a profile in local preferences.
 *
 * This history controls dashboard previews independently of the persisted inbox's delivery state.
 */
internal class NotificationPreviews(private val profileId: String?, private val preferences: SharedPreferences) {
    private var seenIds by mutableStateOf(profileId?.let { preferences.getStringSet(it, null)?.toSet() }.orEmpty())

    /**
     * Returns incoming notifications for the active profile that have not been seen locally.
     *
     * An inbox for a different profile produces an empty preview list.
     */
    fun unseen(inbox: LotteryNotificationInbox): List<AppNotification> =
        inbox.takeIf { it.userId == profileId }?.notifications.orEmpty().filterNot { it.id in seenIds }

    /** Updates local state and persists newly seen IDs under the active profile. */
    fun markSeen(notifications: List<AppNotification>) {
        val userId = profileId ?: return
        val updatedIds = seenIds + notifications.map { it.id }
        if (updatedIds != seenIds) {
            seenIds = updatedIds
            preferences.edit().putStringSet(userId, updatedIds).apply()
        }
    }
}

/**
 * Binds notifications to the current profile and the destination lifecycle.
 *
 * A resumed Received tab clears local dashboard previews. Owners and admins can switch to
 * Sent, which observes their outgoing history only while selected. Back returns signed-in
 * users to the dashboard and other users to welcome.
 *
 * @param lifecycle Lifecycle of this navigation entry, used to gate preview updates.
 * @param onOpenConversation Opens the reservation conversation linked to a message notification.
 */
@Composable
internal fun NotificationsRoute(
    navController: NavController,
    lifecycle: Lifecycle,
    currentProfile: State<User?>,
    currentUsers: State<List<User>>,
    notificationRepository: NotificationRepository,
    previews: NotificationPreviews,
    onOpenConversation: (String) -> Unit
) {
    val inbox by notificationRepository.inbox.collectAsState()
    val profile = currentProfile.value
    val userId = profile?.deviceID
    val role = profile?.userType?.trim()?.lowercase()
    val senderId = userId?.takeIf { it.isNotBlank() && role in setOf("campsite owner", "admin") }
    var showingSent by rememberSaveable(senderId) { mutableStateOf(false) }
    val receivedInbox = inbox.takeIf { userId != null && it.userId == userId }
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(userId, receivedInbox?.notifications, showingSent, lifecycleState) {
        if (userId == null || receivedInbox == null || (senderId != null && showingSent) ||
            lifecycleState != Lifecycle.State.RESUMED || currentProfile.value?.deviceID != userId
        ) return@LaunchedEffect

        previews.markSeen(receivedInbox.notifications)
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
        onOpenConversation = onOpenConversation.takeIf { userId != null }
    )
}
