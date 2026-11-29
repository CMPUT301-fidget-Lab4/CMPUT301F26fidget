package com.example.myapplication.features.notification

import com.google.firebase.firestore.Exclude

internal const val PROFILE_CLEANUP_NOTIFICATION_TYPE = "PROFILE_CLEANUP"
internal const val WAITLIST_NOTIFICATION_TYPE = "WAITLIST_MESSAGE"
internal const val MESSAGE_NOTIFICATION_TYPE = "RESERVATION_MESSAGE"
internal const val MAX_WAITLIST_NOTIFICATION_LENGTH = 2000

/** An inbox item for [userId], with a [type] for its title and a [message] for its details. */
data class AppNotification(
    var id: String = "",
    var userId: String = "",
    var lotteryId: String = "",
    var type: String = "",
    var message: String = "",
    var read: Boolean = false,
    var createdAt: Long = System.currentTimeMillis(),
    @get:Exclude val reservationId: String? = null,
    @get:Exclude val campsiteName: String? = null
) {
    internal fun displayTitle(): String = when (type) {
        "WIN" -> "You won!"
        PROFILE_CLEANUP_NOTIFICATION_TYPE -> "Campsite and lottery update"
        WAITLIST_NOTIFICATION_TYPE -> "Waitlist update"
        MESSAGE_NOTIFICATION_TYPE -> "New message"
        else -> "Lottery result"
    }
}

/** Builds one WIN notification per winner and one LOSE per remaining entrant. */
fun buildResultNotifications(
    lotteryId: String,
    campsiteName: String,
    waitlist: List<String>,
    winners: List<String>
): List<AppNotification> {
    val winnerSet = winners.toSet()
    val losers = waitlist.distinct().filterNot { it in winnerSet }
    fun make(userId: String, type: String, message: String) = AppNotification(
        id = "${lotteryId}_$userId", userId = userId,
        lotteryId = lotteryId, type = type, message = message
    )
    return winners.map { make(it, "WIN", "You won the lottery for $campsiteName! Check your invitations.") } +
            losers.map { make(it, "LOSE", "You weren't selected in the lottery for $campsiteName.") }
}

/**
 * The current state of one profile's notification inbox. [userId] identifies the intended
 * recipient, allowing screens to drop results from a previous profile. [loading],
 * [loadFailed], and [fromCache] let the UI explain the status of [notifications].
 */
data class LotteryNotificationInbox(
    val userId: String? = null,
    val notifications: List<AppNotification> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val fromCache: Boolean = false
)

/** One persisted waitlist message in the sender's notification history. */
data class SentWaitlistNotification(
    val id: String,
    val recipientId: String,
    val recipientName: String?,
    val campsiteId: String,
    val message: String,
    val sentAt: Long
)

/** The result of loading waitlist notifications sent by the current profile. */
data class SentNotificationHistory(
    val notifications: List<SentWaitlistNotification> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val fromCache: Boolean = false
)
