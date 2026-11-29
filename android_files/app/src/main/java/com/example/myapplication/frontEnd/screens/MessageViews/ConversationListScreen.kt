package com.example.myapplication.frontEnd.screens.MessageViews

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.features.media.PhotoCodec
import com.example.myapplication.features.messaging.Message
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.AppLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lists every conversation the user is part of, newest first.
 *
 * A conversation is all the messages about one reservation. Each row shows
 * the other person's name and photo, and the latest message from either participant.
 * Tapping a row opens [ConversationScreen].
 *
 * Admins also get a button to the owner message log ([MessageLogScreen]).
 *
 * New conversations are started from a reservation on the reservations screen,
 * since every message has to belong to a reservation.
 *
 * @param navController Used to open conversations and go back.
 * @param user The logged-in user.
 * @param findUser Looks up a user by device ID, for showing names and photos.
 * @param messageRepository Loads the user's messages.
 */
@Composable
fun ConversationListScreen(
    navController: NavController,
    user: User?,
    findUser: (String) -> User?,
    messageRepository: MessageRepository
) {
    if (user == null) {
        MessageListLayout("Messages", "returnFromMessages", onBack = { navController.popBackStack() }) {
            item { Text("You need to be logged in to see messages.") }
        }
        return
    }

    var messages by remember(user.deviceID, messageRepository) { mutableStateOf<List<Message>>(emptyList()) }

    // Listen while the screen is open
    DisposableEffect(user.deviceID, messageRepository) {
        val registration = messageRepository.listenToUserMessages(user.deviceID) { messages = it }
        onDispose { registration.remove() }
    }

    // Messages arrive newest first, so each group's first message is its latest,
    // and the groups stay in newest-first order.
    val conversations = messages.groupBy { it.reservationId }.entries.toList()
    val isAdmin = user.userType.equals("admin", ignoreCase = true)

    MessageListLayout(
        title = "Messages",
        backTag = "returnFromMessages",
        onBack = { navController.popBackStack() },
        modifier = Modifier.testTag("conversationList")
    ) {
        if (isAdmin) {
            item {
                OutlinedButton(
                    onClick = { navController.navigate("MessageLog") { launchSingleTop = true } },
                    modifier = Modifier.testTag("messageLogButton")
                ) {
                    Text("Owner message log")
                }
            }
        }

        if (conversations.isEmpty()) {
            item { Text("No messages yet. You can start messaging from a reservation on My Reservations.") }
        } else {
            items(conversations, key = { it.key }) { (reservationId, thread) ->
                val latest = thread.first()
                val other = latest.otherParticipant(user.deviceID)?.let(findUser)
                val unread = thread.any { it.recipientId == user.deviceID && !it.read }

                ConversationRow(
                    name = other?.name?.takeIf { it.isNotBlank() } ?: "Unknown user",
                    profileImage = other?.profileImage.orEmpty(),
                    preview = latest.text,
                    unread = unread,
                    onClick = {
                        navController.navigate("Conversation/${Uri.encode(reservationId)}") { launchSingleTop = true }
                    }
                )
            }
        }
    }
}

/**
 * One conversation in the list.
 */
@Composable
private fun ConversationRow(
    name: String,
    profileImage: String,
    preview: String,
    unread: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("conversationRow")
    ) {
        Row(
            modifier = Modifier.padding(AppLayout.Medium),
            horizontalArrangement = Arrangement.spacedBy(AppLayout.Medium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ConversationAvatar(profileImage)
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ConversationAvatar(image: String) {
    val bitmap by key(image) {
        produceState<ImageBitmap?>(null) {
            if (image.isNotEmpty()) {
                value = withContext(Dispatchers.Default) { PhotoCodec.decode(image)?.asImageBitmap() }
            }
        }
    }
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val decoded = bitmap
        if (decoded == null) {
            Icon(
                Icons.Filled.Person, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp).testTag("conversationProfileImagePlaceholder")
            )
        } else {
            Image(
                decoded, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().testTag("conversationProfileImage")
            )
        }
    }
}
