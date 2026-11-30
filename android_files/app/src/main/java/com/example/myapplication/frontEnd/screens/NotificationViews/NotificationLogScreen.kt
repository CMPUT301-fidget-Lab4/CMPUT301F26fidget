package com.example.myapplication.frontEnd.screens.NotificationViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import com.google.firebase.firestore.FirebaseFirestoreException
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val logTimeFormat = DateTimeFormatter.ofPattern("MMM d, yyyy 'at' h:mm a", Locale.CANADA)

/**
 * Admin-only log of the most recent notifications in the app, newest first.
 * Each entry shows its title, message, recipient, time and whether it has been read.
 *
 * @param users Loaded profiles, used to show recipient names.
 * @param notificationRepository Source of the log.
 * @param onBack Called when Back is pressed.
 */
@Composable
fun NotificationLogScreen(
    user: User?,
    users: List<User>,
    notificationRepository: NotificationRepository,
    onBack: () -> Unit
) {
    val isAdmin = user?.userType?.trim().equals("admin", ignoreCase = true)
    var logs by remember { mutableStateOf<List<AppNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var retryCount by remember { mutableStateOf(0) }

    DisposableEffect(isAdmin, retryCount) {
        if (!isAdmin) return@DisposableEffect onDispose {}
        loading = true
        loadError = null
        val registration = notificationRepository.listenForLogs(
            onError = { error ->
                loading = false
                loadError = when ((error as? FirebaseFirestoreException)?.code) {
                    FirebaseFirestoreException.Code.PERMISSION_DENIED -> "Your account cannot read the notification log."
                    FirebaseFirestoreException.Code.UNAVAILABLE -> "Unable to connect. Check your internet connection and try again."
                    else -> "Unable to load the notification log. Please try again."
                }
            },
            onChange = {
                logs = it
                loading = false
                loadError = null
            }
        )
        onDispose { registration.remove() }
    }

    NotificationLogContent(isAdmin, logs, loading, loadError, users, onRetry = { retryCount++ }, onBack = onBack)
}

/** The log's layout for each state: denied, error, loading, empty or the list. */
@Composable
internal fun NotificationLogContent(
    isAdmin: Boolean,
    logs: List<AppNotification>,
    loading: Boolean,
    loadError: String?,
    users: List<User>,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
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
                TextButton(onClick = onBack, modifier = Modifier.testTag("notificationLogBack")) { Text("Back") }
                Text(
                    "Notification logs",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall
                )
            }

            when {
                !isAdmin -> Text("Only admins can review notification logs.", modifier = Modifier.testTag("notificationLogDenied"))
                loadError != null -> Column {
                    Text(loadError, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("notificationLogError"))
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("notificationLogRetry")) { Text("Retry") }
                }
                loading -> CircularProgressIndicator(modifier = Modifier.testTag("notificationLogLoading"))
                logs.isEmpty() -> Text("No notifications yet.", modifier = Modifier.testTag("noNotificationLogs"))
                else -> LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().testTag("notificationLogList"),
                    verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
                ) {
                    items(logs, key = { it.id }) { notification ->
                        val recipient = users.firstOrNull { it.deviceID == notification.userId }
                            ?.name?.takeIf { it.isNotBlank() } ?: notification.userId
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(AppLayout.Medium)) {
                                Text(notification.displayTitle(), style = MaterialTheme.typography.titleMedium)
                                Text(notification.message)
                                Text("To: $recipient", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    Instant.ofEpochMilli(notification.createdAt)
                                        .atZone(AlbertaTime.zone).format(logTimeFormat) +
                                            if (notification.read) " · Read" else " · Unread",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}