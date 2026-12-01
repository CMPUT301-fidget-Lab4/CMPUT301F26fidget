package com.example.myapplication.frontEnd.screens.NotificationViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.CoHostInvitation
import com.example.myapplication.features.notification.CoHostInvitationStatus
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.notification.SentWaitlistNotification
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryDateTimeFields
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Navigation destination shared by the dashboard notification button and the inbox. */
internal const val NOTIFICATIONS_ROUTE = "NotificationsScreen"

private val sentDateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withZone(AlbertaTime.zone)

/**
 * Shows saved notifications even when device alerts are disabled. When [onSelectSent] is
 * available, the sender can switch to [sentHistory] and open the waitlist composer flow.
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
    onOpenConversation: ((String) -> Unit)? = null,
    onRespondToCoHostInvitation: (suspend (AppNotification, Boolean, Booking?) -> Unit)? = null,
    onClearNotifications: ((List<AppNotification>) -> Unit)? = null
) {
    val receivedListState = rememberLazyListState()
    val sentListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var confirmingInvitationId by rememberSaveable(inbox?.userId) { mutableStateOf<String?>(null) }
    var respondingTo by remember(inbox?.userId) { mutableStateOf<String?>(null) }
    val savedResponses = remember(inbox?.userId) { mutableStateMapOf<String, CoHostInvitationStatus>() }
    val responseErrors = remember(inbox?.userId) { mutableStateMapOf<String, String>() }
    val received = inbox?.notifications.orEmpty()
    // Pending invitations can only be accepted or declined from the inbox.
    val dismissible = received.filterNot { it.coHostInvitation?.status == CoHostInvitationStatus.PENDING }
    val clearReceived = onClearNotifications?.takeIf {
        !showingSent && inbox?.loading == false && dismissible.isNotEmpty()
    }
    fun respond(notification: AppNotification, accept: Boolean, bookingOverride: Booking? = null) {
        val submit = onRespondToCoHostInvitation ?: return
        if (respondingTo != null || notification.id in savedResponses ||
            notification.coHostInvitation?.status != CoHostInvitationStatus.PENDING
        ) return
        respondingTo = notification.id
        responseErrors.remove(notification.id)
        scope.launch {
            try {
                submit(notification, accept, bookingOverride)
                savedResponses[notification.id] =
                    if (accept) CoHostInvitationStatus.ACCEPTED else CoHostInvitationStatus.DECLINED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                responseErrors[notification.id] = (error as? IllegalStateException)?.message
                    ?: (error.cause as? IllegalStateException)?.message
                    ?: "Could not respond to the invitation. Check your connection and try again."
            } finally {
                respondingTo = null
            }
        }
    }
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
            if (onSendNotification != null || clearReceived != null) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = when {
                        onSendNotification == null -> Arrangement.End
                        clearReceived == null -> Arrangement.Start
                        else -> Arrangement.SpaceBetween
                    },
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    if (onSendNotification != null) {
                        OutlinedButton(onClick = onSendNotification, modifier = Modifier.testTag("notificationsSend")) {
                            Text("Send notification")
                        }
                    }
                    if (clearReceived != null) {
                        TextButton(
                            onClick = { clearReceived(dismissible) },
                            modifier = Modifier.testTag("notificationsClearAll")
                        ) {
                            Text(if (dismissible.size == received.size) "Clear all" else "Clear other notifications")
                        }
                    }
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
                    items(received, key = { it.id }) { notification ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(AppLayout.Medium)) {
                                Text(notification.displayTitle(), style = MaterialTheme.typography.titleMedium)
                                Text(notification.message)
                                val invitation = notification.coHostInvitation
                                if (invitation != null) {
                                    CoHostInvitationDetails(
                                        invitation = invitation,
                                        notificationId = notification.id,
                                        status = if (invitation.status == CoHostInvitationStatus.PENDING) {
                                            savedResponses[notification.id] ?: invitation.status
                                        } else invitation.status,
                                        error = responseErrors[notification.id],
                                        saving = respondingTo == notification.id,
                                        canRespond = respondingTo == null && onRespondToCoHostInvitation != null,
                                        onAccept = { confirmingInvitationId = notification.id },
                                        onDecline = { respond(notification, accept = false) }
                                    )
                                }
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
    val confirmation = received.firstOrNull { it.id == confirmingInvitationId && it.id !in savedResponses }
    val invite = confirmation?.coHostInvitation
    if (!showingSent && confirmation != null && invite?.status == CoHostInvitationStatus.PENDING &&
        onRespondToCoHostInvitation != null
    ) {
        CoHostInvitationConfirmation(
            invitationId = confirmation.id,
            invitation = invite,
            canSubmit = respondingTo == null,
            onDismiss = { confirmingInvitationId = null },
            onConfirm = { bookingOverride ->
                confirmingInvitationId = null
                respond(confirmation, accept = true, bookingOverride = bookingOverride)
            }
        )
    }
}

@Composable
private fun CoHostInvitationDetails(
    invitation: CoHostInvitation,
    notificationId: String,
    status: CoHostInvitationStatus,
    error: String?,
    saving: Boolean,
    canRespond: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Column(
        modifier = Modifier.padding(top = AppLayout.Small),
        verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
    ) {
        CoHostInvitationTimes(invitation)
        when {
            status == CoHostInvitationStatus.ACCEPTED -> Text("Invitation accepted")
            status == CoHostInvitationStatus.DECLINED -> Text("Invitation declined")
            saving -> Text("Saving your response…")
            canRespond -> Row(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                OutlinedButton(onClick = onAccept, modifier = Modifier.testTag("acceptCoHostInvitation_$notificationId")) {
                    Text("Accept")
                }
                TextButton(onClick = onDecline, modifier = Modifier.testTag("declineCoHostInvitation_$notificationId")) {
                    Text("Decline")
                }
            }
        }
        if (error != null && status == CoHostInvitationStatus.PENDING) {
            Text(
                error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

@Composable
private fun CoHostInvitationConfirmation(
    invitationId: String,
    invitation: CoHostInvitation,
    canSubmit: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Booking?) -> Unit
) {
    var custom by rememberSaveable(invitationId) { mutableStateOf(false) }
    var startText by rememberSaveable(invitationId, invitation.bookingStart) {
        mutableStateOf(invitation.bookingStart.toString())
    }
    var endText by rememberSaveable(invitationId, invitation.bookingEnd) {
        mutableStateOf(invitation.bookingEnd.toString())
    }
    val useCustomDates = invitation.allowsCustomCoHostPeriods && custom
    val start = LocalDateTime.parse(startText)
    val end = LocalDateTime.parse(endText)
    val error = if (useCustomDates) Booking.validationError(start, end, invitation.registrationEnd) else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Accept co-host invitation?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                Text("Add ${invitation.campsiteId} to the lottery hosted at ${invitation.primaryCampsiteId}.")
                CoHostInvitationTimes(invitation)
                if (invitation.allowsCustomCoHostPeriods) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)
                    ) {
                        Text("Set booking times for my campsite", modifier = Modifier.weight(1f))
                        Switch(
                            checked = custom,
                            onCheckedChange = { custom = it },
                            modifier = Modifier.testTag("customCoHostInvitationBooking")
                        )
                    }
                }
                if (useCustomDates) {
                    LotteryDateTimeFields(
                        label = "Booking starts",
                        value = startText,
                        onValueChange = { startText = it },
                        testTagPrefix = "coHostInvitationBookingStart"
                    )
                    LotteryDateTimeFields(
                        label = "Booking ends",
                        value = endText,
                        onValueChange = { endText = it },
                        testTagPrefix = "coHostInvitationBookingEnd"
                    )
                    if (error != null) {
                        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        if (useCustomDates) Booking(campsiteId = invitation.campsiteId, startDate = start, endDate = end)
                        else null
                    )
                },
                enabled = canSubmit && error == null,
                modifier = Modifier.testTag("confirmCoHostInvitation")
            ) { Text("Confirm dates and accept") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CoHostInvitationTimes(invitation: CoHostInvitation) {
    invitation.registrationStart?.let { start ->
        Text("Registration opens ${sentDateFormat.format(start)}", style = MaterialTheme.typography.bodySmall)
    }
    invitation.registrationEnd?.let { end ->
        Text("Registration closes ${sentDateFormat.format(end)}", style = MaterialTheme.typography.bodySmall)
    }
    Text(
        "Booking times: ${sentDateFormat.format(invitation.bookingStart)} to " +
            "${sentDateFormat.format(invitation.bookingEnd)} (Alberta time).",
        style = MaterialTheme.typography.bodySmall
    )
    Text(
        if (invitation.allowsCustomCoHostPeriods) "You can choose booking times for your campsite."
        else "Fixed booking times.",
        style = MaterialTheme.typography.bodySmall
    )
}

private data class SentRecipientGroup(
    val recipientId: String,
    val name: String,
    val notifications: List<SentWaitlistNotification>
)

/** Groups by identity so recipients who share a name still have separate histories. */
private fun sentGroups(
    notifications: List<SentWaitlistNotification>,
    recipientNames: Map<String, String>
): List<SentRecipientGroup> = notifications.groupBy { it.recipientId }.map { (id, messages) ->
    val name = recipientNames[id]?.trim()?.takeIf { it.isNotEmpty() }
        ?: messages.firstNotNullOfOrNull { it.recipientName?.trim()?.takeIf(String::isNotEmpty) }
        ?: "Recipient unavailable"
    SentRecipientGroup(id, name, messages)
}.sortedWith(compareBy<SentRecipientGroup> { it.name.lowercase() }.thenBy { it.recipientId })
