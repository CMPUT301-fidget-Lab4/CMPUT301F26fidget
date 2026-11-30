package com.example.myapplication.frontEnd.screens.MessageViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.messaging.Message
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout

/** Height below which the composer uses compact controls. */
private val ShortConversationHeight = 320.dp
/** Minimum width for placing Back beside Send in a compact viewport. */
private val InlineConversationActionsWidth = 360.dp

/**
 * Observes messages and reservation details for a reservation conversation.
 *
 * The reservation supplies its participants even before the first message. The header can
 * fall back to a lottery or schedule for campsite names. Incoming unread messages are
 * marked as read, and leaving composition detaches both listeners. Send failures keep the draft.
 *
 * @param reservationId Firestore reservation ID shared by the thread and its messages.
 * @param findUser Resolves participant names by application profile ID.
 * @param findLottery Supplies the current lottery record for an unconfirmed reservation's campsite list.
 */
@Composable
fun ConversationScreen(
    navController: NavController,
    reservationId: String,
    user: User?,
    findUser: (String) -> User?,
    messageRepository: MessageRepository,
    reservationRepository: ReservationRepository,
    scheduleRepository: BookingScheduleRepository,
    findLottery: (String) -> Lottery?
) {
    val goBack: () -> Unit = { navController.popBackStack() }
    if (user == null) {
        MessageListLayout("Conversation", "returnFromConversation", onBack = goBack) {
            item { Text("You need to be logged in to see messages.") }
        }
        return
    }

    val viewerId = user.deviceID
    var messages by remember(messageRepository, reservationId, viewerId) { mutableStateOf<List<Message>>(emptyList()) }
    var reservation by remember(reservationRepository, reservationId, viewerId) { mutableStateOf<Reservation?>(null) }
    var draft by rememberSaveable(reservationId, viewerId) { mutableStateOf("") }
    var sending by remember(reservationId, viewerId) { mutableStateOf(false) }
    var errorMessage by remember(reservationId, viewerId) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    DisposableEffect(messageRepository, reservationId, viewerId) {
        val registration = messageRepository.listenToConversation(reservationId) { messages = it }
        onDispose { registration.remove() }
    }
    DisposableEffect(reservationRepository, reservationId, viewerId) {
        val registration = reservationRepository.listenToReservation(reservationId) { record ->
            reservation = record?.takeIf { it.ownerId == viewerId || it.entrantId == viewerId }
        }
        onDispose { registration.remove() }
    }

    LaunchedEffect(reservationId, viewerId, messages.size) {
        if (messages.any { it.recipientId == user.deviceID && !it.read }) {
            messageRepository.markConversationRead(reservationId, user.deviceID)
        }
    }

    val booking = reservation
    val otherId = when {
        booking == null -> messages.firstOrNull { it.involves(viewerId) }?.otherParticipant(viewerId)
        booking.entrantId == viewerId -> booking.ownerId
        else -> booking.entrantId
    }?.takeIf(String::isNotBlank)
    val title = otherId?.let { displayName(it, findUser) } ?: "Conversation"
    val bookedCampsite = booking?.campsiteId?.takeIf(String::isNotBlank)
    val lotteryId = booking?.lotteryId?.takeIf(String::isNotBlank)
    val lotteryCampsites = if (lotteryId != null && bookedCampsite == null) {
        findLottery(lotteryId)?.campsiteIds.orEmpty().filter(String::isNotBlank)
    } else emptyList()
    val scheduleId = lotteryId?.takeIf { bookedCampsite == null && lotteryCampsites.isEmpty() }
    val scheduledCampsites = remember(scheduleRepository, scheduleId) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(scheduleRepository, scheduleId) {
        if (scheduleId != null) {
            scheduleRepository.getSchedule(scheduleId) { schedule ->
                scheduledCampsites.value = schedule?.registration?.campsiteIds.orEmpty().filter(String::isNotBlank)
            }
        }
    }
    val campsiteNames = when {
        bookedCampsite != null -> listOf(bookedCampsite)
        booking != null -> lotteryCampsites.ifEmpty { scheduledCampsites.value }.distinct()
        else -> listOfNotNull(messages.lastOrNull { it.involves(viewerId) && it.campsiteId.isNotBlank() }?.campsiteId)
    }
    val showSendError = errorMessage != null

    LaunchedEffect(messages.size, showSendError) {
        if (showSendError) listState.animateScrollToItem(maxOf(messages.size, 1))
        else if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    AdaptiveContent {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = AppLayout.Medium, vertical = AppLayout.Small)
        ) {
            val shortViewport = maxHeight < ShortConversationHeight
            val backInComposer = shortViewport && maxWidth >= InlineConversationActionsWidth
            val draftLines = when {
                shortViewport -> 1
                LocalDensity.current.fontScale >= 1.8f -> 2
                else -> 4
            }
            val maxBubbleWidth = maxWidth * 0.82f

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("conversationTitle")
                    )
                    if (campsiteNames.isNotEmpty()) {
                        val label = if (campsiteNames.size == 1) "Campsite" else "Campsites"
                        Text(
                            text = "$label: ${campsiteNames.joinToString()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("conversationCampsite")
                        )
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("messageList"),
                    verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
                ) {
                    if (messages.isEmpty()) item { Text("No messages yet.") }
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message, mine = message.isFrom(user.deviceID), maxWidth = maxBubbleWidth)
                    }
                    errorMessage?.let { error ->
                        item { Text(error, color = MaterialTheme.colorScheme.error) }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { if (it.length <= Message.MAX_LENGTH) draft = it },
                        placeholder = { Text("Write a message") },
                        maxLines = draftLines,
                        modifier = Modifier.weight(1f).testTag("messageInput")
                    )
                    Button(
                        enabled = draft.isNotBlank() && !sending,
                        onClick = {
                            sending = true
                            messageRepository.sendMessage(reservationId, user, draft) { sent ->
                                sending = false
                                if (sent) {
                                    draft = ""
                                    errorMessage = null
                                } else {
                                    errorMessage = "Couldn't send. This reservation may no longer be active."
                                }
                            }
                        },
                        modifier = Modifier.testTag("sendMessageButton")
                    ) {
                        Text("Send")
                    }
                    if (backInComposer) ConversationBackButton(goBack)
                }

                if (!backInComposer) ConversationBackButton(goBack)
            }
        }
    }
}

/** Returns to the preceding destination from the conversation header or the compact message composer. */
@Composable
private fun ConversationBackButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.testTag("returnFromConversation")) {
        Text("Back")
    }
}

/** Own messages align right and other messages align left. */
@Composable
private fun MessageBubble(message: Message, mine: Boolean, maxWidth: Dp) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (mine) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = maxWidth).testTag(if (mine) "myMessage" else "theirMessage")
        ) {
            Column(Modifier.padding(AppLayout.Small)) {
                Text(message.text)
                Text(
                    text = formatMessageTime(message.sentAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
