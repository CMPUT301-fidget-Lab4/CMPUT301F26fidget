package com.example.myapplication.frontEnd.screens.LotteryViews

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.notification.MAX_WAITLIST_NOTIFICATION_LENGTH
import com.example.myapplication.features.profile.User
import com.example.myapplication.data.firebase.LotteryRepository.Companion.canLeaveLotteryWaitlist
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Shows a lottery's roster. A caller that supplies a send callback can open a draft for an entrant.
 *
 * @param lottery Live lottery record, or null for the unavailable state.
 * @param showContactDetails Enables email and phone when the caller has verified access.
 * @param loadError Listener error shown alongside the last available data.
 * @param senderId Sender excluded from recipient selection.
 * @param winnerReservations Active winner reservations the viewer can message, keyed by entrant ID.
 * @param onOpenConversation Opens the selected winner's reservation conversation.
 * @param onSendNotification Receives recipient ID, message, and submission ID. Normal completion
 * confirms delivery, and an exception keeps the draft open for retry.
 * @param onBack Returns to the previous screen.
 */
@Composable
fun WaitlistScreen(
    lottery: Lottery?,
    onBack: () -> Unit,
    showContactDetails: Boolean = false,
    loadError: String? = null,
    senderId: String? = null,
    winnerReservations: Map<String, String> = emptyMap(),
    onOpenConversation: ((String) -> Unit)? = null,
    onSendNotification: (suspend (recipientId: String, message: String, submissionId: String) -> Unit)? = null
) {
    val entries = lottery?.waitlist.orEmpty().entries.sortedWith(
        compareBy({ it.value?.name?.lowercase().orEmpty() }, { it.key })
    )
    val winnerIds = lottery?.takeIf { it.drawn }?.winners.orEmpty().toSet()
    var selectedId by rememberSaveable(lottery?.id) { mutableStateOf<String?>(null) }
    var composing by rememberSaveable(lottery?.id) { mutableStateOf(false) }
    var sentTo by rememberSaveable(lottery?.id) { mutableStateOf<String?>(null) }
    val selected = entries.firstOrNull { it.key == selectedId && it.key != senderId }
    val selectable = onSendNotification != null
    LaunchedEffect(selectable, selected?.key) {
        if (!selectable || selected == null) {
            selectedId = null
            composing = false
        }
    }
    AdaptiveContent {
        Column(Modifier.fillMaxSize().padding(AppLayout.Medium), verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
            val listModifier = Modifier.fillMaxWidth().weight(1f)
            LazyColumn(
                modifier = if (selectable) listModifier.selectableGroup() else listModifier,
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                item(key = "heading") {
                    Text("Lottery waitlist", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("waitlistTitle"))
                }
                loadError?.let { message ->
                    item(key = "error") { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("waitlistLoadError")) }
                }
                item(key = "summary") {
                    Column(verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                        if (lottery == null) Text("This lottery is unavailable.", modifier = Modifier.testTag("waitlistUnavailable")) else {
                            Text(lottery.campsiteIds.joinToString(), modifier = Modifier.testTag("waitlistCampsites"))
                            Text(waitlistSummary(lottery), modifier = Modifier.testTag("waitlistCount"))
                            if (lottery.drawn) Text("Lottery drawn. Showing its recorded sign-ups.")
                            if (entries.isEmpty()) Text("No entrants have joined this waitlist.", modifier = Modifier.testTag("waitlistEmpty"))
                        }
                    }
                }
                items(entries, key = { "entrant-${it.key}" }) { entry ->
                    val profile = entry.value
                    val row = Modifier.fillMaxWidth().testTag("waitlistEntrant_${entry.key}")
                    val canSelect = selectable && entry.key != senderId
                    val isSelected = canSelect && entry.key == selectedId
                    Card(
                        modifier = if (canSelect) {
                            row.selectable(selected = isSelected, role = Role.RadioButton) {
                                selectedId = entry.key
                                sentTo = null
                            }
                        } else row,
                        colors = if (isSelected) {
                            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        } else CardDefaults.cardColors()
                    ) {
                        Column(Modifier.padding(AppLayout.Medium), verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                            Text(entrantName(profile), modifier = Modifier.testTag("waitlistEntrantName_${entry.key}"))
                            if (showContactDetails && profile != null) {
                                Text("Email: ${profile.email.ifBlank { "Not provided" }}", modifier = Modifier.testTag("waitlistEntrantEmail_${entry.key}"))
                                Text("Phone: ${profile.phoneNumber.ifBlank { "Not provided" }}", modifier = Modifier.testTag("waitlistEntrantPhone_${entry.key}"))
                            }
                            if (entry.key in winnerIds) {
                                Text("Winner", style = MaterialTheme.typography.labelLarge)
                                val reservationId = winnerReservations[entry.key]
                                if (reservationId != null && onOpenConversation != null) {
                                    OutlinedButton(
                                        onClick = { onOpenConversation(reservationId) },
                                        modifier = Modifier.testTag("messageWinner_${entry.key}")
                                    ) { Text("Message winner") }
                                }
                            }
                        }
                    }
                }
            }
            sentTo?.let { recipient ->
                Text(
                    "Notification sent to $recipient.",
                    modifier = Modifier.testTag("waitlistNotificationSuccess")
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                Button(onClick = onBack, modifier = Modifier.testTag("waitlistBack")) { Text("Back") }
                if (selectable && selected != null) {
                    Button(
                        onClick = {
                            sentTo = null
                            composing = true
                        },
                        modifier = Modifier.testTag("waitlistSendNotification")
                    ) { Text("Send Notification") }
                }
            }
        }
    }
    if (composing && selected != null && onSendNotification != null) {
        val recipient = entrantName(selected.value)
        key(selected.key) {
            WaitlistNotificationDialog(
                recipient = recipient,
                onSend = { message, submissionId -> onSendNotification(selected.key, message, submissionId) },
                onSent = {
                    sentTo = recipient
                    composing = false
                },
                onCancel = { composing = false }
            )
        }
    }
}

/** Supplies a roster label even when the entrant profile has been deleted or has no name. */
private fun entrantName(user: User?): String =
    user?.name?.takeIf { it.isNotBlank() } ?: "Entrant profile unavailable"

/**
 * Keeps the draft and the last submitted text and ID across recreation.
 *
 * Retrying identical trimmed text reuses the submission ID. The dialog blocks editing and
 * dismissal while sending, closes on success, and keeps the draft when the send fails.
 *
 * @param onSend Persists the trimmed message with its retry ID.
 */
@Composable
private fun WaitlistNotificationDialog(
    recipient: String,
    onSend: suspend (message: String, submissionId: String) -> Unit,
    onSent: () -> Unit,
    onCancel: () -> Unit
) {
    var message by rememberSaveable { mutableStateOf("") }
    var submittedMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var submissionId by rememberSaveable { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val text = message.trim()
    val tooLong = text.length > MAX_WAITLIST_NOTIFICATION_LENGTH

    AlertDialog(
        modifier = Modifier.testTag("waitlistNotificationDialog"),
        onDismissRequest = { if (!sending) onCancel() },
        title = { Text("Send Notification") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                Text("To $recipient")
                OutlinedTextField(
                    value = message,
                    onValueChange = { value ->
                        message = value
                        failed = false
                    },
                    modifier = Modifier.fillMaxWidth().testTag("waitlistNotificationMessage"),
                    enabled = !sending,
                    isError = tooLong,
                    label = { Text("Message") },
                    supportingText = if (tooLong) {
                        { Text("Use $MAX_WAITLIST_NOTIFICATION_LENGTH characters or fewer.") }
                    } else null,
                    minLines = 2,
                    maxLines = 5
                )
                if (failed) {
                    Text(
                        "Could not send the notification. Try again.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("waitlistNotificationError")
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !sending && text.isNotEmpty() && !tooLong,
                modifier = Modifier.testTag("waitlistNotificationSend"),
                onClick = {
                    if (sending || text.isEmpty() || tooLong) return@TextButton
                    val id = submissionId?.takeIf { submittedMessage == text }
                        ?: UUID.randomUUID().toString()
                    submittedMessage = text
                    submissionId = id
                    sending = true
                    failed = false
                    scope.launch {
                        try {
                            onSend(text, id)
                            onSent()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            sending = false
                        }
                    }
                }
            ) { Text(if (sending) "Sending…" else "Send") }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!sending) onCancel() },
                enabled = !sending,
                modifier = Modifier.testTag("waitlistNotificationCancel")
            ) { Text("Cancel") }
        }
    )
}

/**
 * Shows contact details to a participating campsite owner or an administrator.
 *
 * Owners can notify entrants through a campsite they own before the draw and message active
 * winners afterward. Administrators can send through any available participating campsite,
 * including after the draw.
 *
 * @param winnerReservations Active winner reservations available for messaging, keyed by entrant ID.
 * @param onSendNotification Persists the notice for the selected campsite, entrant, and submission ID.
 */
@Composable
fun LotteryWaitlistScreen(
    user: User?,
    lottery: Lottery?,
    campsites: Map<String, Campsite>,
    onBack: () -> Unit,
    loadError: String? = null,
    winnerReservations: Map<String, String> = emptyMap(),
    onOpenConversation: ((String) -> Unit)? = null,
    onSendNotification: (suspend (campsiteId: String, recipientId: String, message: String, submissionId: String) -> Unit)? = null
) {
    val role = user?.userType?.trim()?.lowercase()
    val senderId = user?.deviceID?.takeIf { it.isNotBlank() }
    val administrator = role == "admin"
    val ownedCampsiteId = if (senderId != null && (role == "campsite owner" || administrator)) {
        lottery?.campsiteIds?.firstOrNull { campsites[it]?.ownerID == senderId }
    } else null
    val sendingCampsiteId = ownedCampsiteId ?: if (administrator && senderId != null) {
        lottery?.campsiteIds?.firstOrNull(campsites::containsKey)
    } else null
    if (lottery != null && (administrator || ownedCampsiteId != null)) {
        key(senderId, sendingCampsiteId) {
            WaitlistScreen(
                lottery = lottery,
                onBack = onBack,
                showContactDetails = true,
                loadError = loadError,
                senderId = senderId,
                winnerReservations = winnerReservations,
                onOpenConversation = onOpenConversation,
                onSendNotification = if (sendingCampsiteId != null && (administrator || !lottery.drawn) && onSendNotification != null) {
                    { recipientId, message, submissionId ->
                        onSendNotification(sendingCampsiteId, recipientId, message, submissionId)
                    }
                } else null
            )
        }
    } else {
        AdaptiveContent {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(AppLayout.Medium),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
            ) {
                Text(if (lottery == null) "This lottery is unavailable." else "You cannot view this lottery's waitlist.", modifier = Modifier.testTag("waitlistAccessMessage"))
                Button(onClick = onBack, modifier = Modifier.testTag("waitlistBack")) { Text("Back") }
            }
        }
    }
}

/**
 * Shows Leave waitlist when [user] belongs to the undrawn [lottery] and the repository's role check permits leaving.
 * Tapping starts [onLeave] and disables repeat taps while the result is pending. [onResult] lets
 * the lottery information screen report success or failure even if the listing disappears from the list.
 */
@Composable
fun LeaveWaitlistButton(
    user: User?,
    lottery: Lottery,
    onLeave: ((Boolean) -> Unit) -> Unit,
    onResult: (Boolean) -> Unit,
    testTag: String = "leaveWaitlist_${lottery.id}"
) {
    if (!canLeaveLotteryWaitlist(user, lottery)) return
    var leaving by remember(user?.deviceID, lottery.id) { mutableStateOf(false) }
    var left by remember(user?.deviceID, lottery.id) { mutableStateOf(false) }
    OutlinedButton(enabled = !leaving && !left, modifier = Modifier.testTag(testTag), onClick = {
        if (leaving || left) return@OutlinedButton
        leaving = true
        onLeave { success ->
            leaving = false
            left = success
            onResult(success)
        }
    }) { Text(if (leaving) "Leaving..." else "Leave waitlist") }
}
