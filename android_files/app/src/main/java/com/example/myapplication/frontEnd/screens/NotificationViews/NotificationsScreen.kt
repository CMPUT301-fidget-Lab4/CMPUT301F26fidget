package com.example.myapplication.frontEnd.screens.NotificationViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.notification.SentWaitlistNotification
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Navigation destination shared by the dashboard notification button and the inbox. */
internal const val NOTIFICATIONS_ROUTE = "NotificationsScreen"

private val sentDateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withZone(AlbertaTime.zone)

/**
 * Shows received notifications independently of Android tray delivery.
 *
 * Senders can view their Sent history and open the waitlist notification flow. Each tab
 * keeps its own scroll position and presents any loading, cache, or failure state.
 *
 * @param inbox Received history for the active profile, if available.
 * @param sentHistory History for the selected sender when viewing Sent.
 * @param recipientNames Current profile names keyed by recipient ID for the sent groups.
 * @param onSelectSent Changes the selected tab when the caller enables sender controls.
 * @param onSendNotification Opens the caller's flow for choosing a waitlist recipient.
 * @param onOpenConversation Opens a received notification's linked reservation thread when available.
 */
@Composable
fun NotificationsScreen(
    inbox: LotteryNotificationInbox?,
    onBack: () -> Unit,
    sentHistory: SentNotificationHistory? = null,
    showingSent: Boolean = false,
    recipientNames: Map<String, String> = emptyMap(),
    onSelectSent: ((Boolean) -> Unit)? = null,
    onSendNotification: (() -> Unit)? = null,
    onOpenConversation: ((String) -> Unit)? = null
) {
    val receivedListState = rememberLazyListState()
    val sentListState = rememberLazyListState()
    val notice = if (showingSent) when {
        sentHistory == null || sentHistory.loading -> "Loading sent notifications…"
        sentHistory.loadFailed -> "Could not load all sent notifications."
        sentHistory.fromCache -> "Showing saved sent notifications while checking for updates."
        sentHistory.notifications.isEmpty() -> "No sent notifications yet."
        else -> null
    } else when {
        inbox == null || inbox.loading -> "Loading notifications…"
        inbox.loadFailed -> "Could not load all notifications."
        inbox.fromCache -> "Showing saved notifications while checking for updates."
        inbox.notifications.isEmpty() -> "No notifications yet."
        else -> null
    }
    AdaptiveContent {
        Column(
            Modifier.fillMaxSize().padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("notificationsBack")) {
                    Text("Back")
                }
                Text(
                    "Notifications",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall
                )
            }
            if (onSelectSent != null) {
                PrimaryTabRow(selectedTabIndex = if (showingSent) 1 else 0) {
                    Tab(
                        selected = !showingSent,
                        onClick = { onSelectSent(false) },
                        text = { Text("Received") },
                        modifier = Modifier.testTag("notificationsReceivedTab")
                    )
                    Tab(
                        selected = showingSent,
                        onClick = { onSelectSent(true) },
                        text = { Text("Sent") },
                        modifier = Modifier.testTag("notificationsSentTab")
                    )
                }
            }
            if (onSendNotification != null) {
                OutlinedButton(onClick = onSendNotification, modifier = Modifier.testTag("notificationsSend")) {
                    Text("Send notification")
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("notificationsList"),
                state = if (showingSent) sentListState else receivedListState,
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                notice?.let { message -> item { Text(message) } }
                if (showingSent) {
                    for (group in sentGroups(sentHistory?.notifications.orEmpty(), recipientNames)) {
                        item(key = "recipient-${group.recipientId}") {
                            Text(
                                group.name,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.testTag("sentRecipient_${group.recipientId}")
                            )
                        }
                        items(group.notifications, key = { "sent-${it.id}" }) { notification ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(AppLayout.Medium)) {
                                    Text(notification.message)
                                    Text(
                                        "${notification.campsiteId} · ${sentDateFormat.format(Instant.ofEpochMilli(notification.sentAt))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(inbox?.notifications.orEmpty(), key = { it.id }) { notification ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(AppLayout.Medium)) {
                                Text(notification.displayTitle(), style = MaterialTheme.typography.titleMedium)
                                Text(notification.message)
                                val reservationId = notification.reservationId
                                if (reservationId != null && onOpenConversation != null) {
                                    TextButton(onClick = { onOpenConversation(reservationId) }) {
                                        Text("Open conversation")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One recipient header and its sent items, keyed by profile identity. */
private data class SentRecipientGroup(
    val recipientId: String,
    val name: String,
    val notifications: List<SentWaitlistNotification>
)

/**
 * Groups by recipient ID and sorts the groups by display name and then ID.
 *
 * Prefers the current profile name, then the first saved recipient name in each group.
 */
private fun sentGroups(
    notifications: List<SentWaitlistNotification>,
    recipientNames: Map<String, String>
): List<SentRecipientGroup> = notifications.groupBy { it.recipientId }.map { (id, messages) ->
    val name = recipientNames[id]?.trim()?.takeIf { it.isNotEmpty() }
        ?: messages.firstNotNullOfOrNull { it.recipientName?.trim()?.takeIf(String::isNotEmpty) }
        ?: "Recipient unavailable"
    SentRecipientGroup(id, name, messages)
}.sortedWith(compareBy<SentRecipientGroup> { it.name.lowercase() }.thenBy { it.recipientId })
