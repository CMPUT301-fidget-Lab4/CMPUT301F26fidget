package com.example.myapplication.features.notification

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.google.firebase.firestore.Exclude
internal const val PROFILE_CLEANUP_NOTIFICATION_TYPE = "PROFILE_CLEANUP"
internal const val RESERVATION_CONFIRMED_NOTIFICATION_TYPE = "RESERVATION_CONFIRMED"
internal const val RESERVATION_CANCELLED_NOTIFICATION_TYPE = "RESERVATION_CANCELLED"
internal const val WAITLIST_NOTIFICATION_TYPE = "WAITLIST_MESSAGE"
internal const val MESSAGE_NOTIFICATION_TYPE = "RESERVATION_MESSAGE"
internal const val MAX_WAITLIST_NOTIFICATION_LENGTH = 2000

/**
 * Common inbox representation for system, waitlist, and reservation-message alerts.
 *
 * @property userId Profile receiving the alert.
 * @property type Stored category code used by [displayTitle] and the inbox UI.
 * @property read Whether a device alert has been acknowledged in Firestore.
 * @property createdAt Epoch-millisecond sort key. Source-specific timestamps are normalized when read.
 * @property reservationId Optional conversation target supplied by the message-alert adapter.
 * @property campsiteName Optional campsite context supplied by the waitlist-alert adapter.
 */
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
    /** Returns the title for this notification's type, with a generic title for lottery results. */
    internal fun displayTitle(): String = when (type) {
        "WIN" -> "You won!"
        PROFILE_CLEANUP_NOTIFICATION_TYPE -> "Campsite and lottery update"
        RESERVATION_CONFIRMED_NOTIFICATION_TYPE -> "Reservation confirmed"
        RESERVATION_CANCELLED_NOTIFICATION_TYPE -> "Reservation cancelled"
        WAITLIST_NOTIFICATION_TYPE -> "Waitlist update"
        MESSAGE_NOTIFICATION_TYPE -> "New message"
        else -> "Lottery result"
    }
}

/**
 * Builds result notifications with IDs derived from [lotteryId] and the recipient ID.
 * Sends a win to every supplied winner and one loss to each distinct remaining waitlist member.
 * The delivery repository uses those IDs to avoid duplicate writes when resuming a draw.
 */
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

private val stayDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.CANADA)

/**
 * Builds the booking confirmation for [entrantId], adding dates when both are present and an address when supplied.
 */
fun buildReservationConfirmation(
    entrantId: String,
    lotteryId: String,
    campsiteName: String,
    checkIn: LocalDateTime?,
    checkOut: LocalDateTime?,
    address: String
): AppNotification {
    val dates = if (checkIn != null && checkOut != null) {
        " Check-in: ${checkIn.format(stayDateFormat)}. Check-out: ${checkOut.format(stayDateFormat)}."
    } else ""
    val where = if (address.isBlank()) "" else " Address: $address."
    return AppNotification(
        userId = entrantId,
        lotteryId = lotteryId,
        type = RESERVATION_CONFIRMED_NOTIFICATION_TYPE,
        message = "Your reservation at $campsiteName is booked.$dates$where"
    )
}

/** Builds the entrant’s cancellation notice, including the campsite and both stay dates when available. */
fun buildReservationCancellation(
    entrantId: String,
    lotteryId: String,
    campsiteName: String,
    checkIn: LocalDateTime?,
    checkOut: LocalDateTime?
): AppNotification {
    val place = campsiteName.takeIf { it.isNotBlank() }?.let { " at $it" }.orEmpty()
    val dates = if (checkIn != null && checkOut != null) {
        " (${checkIn.format(stayDateFormat)} to ${checkOut.format(stayDateFormat)})"
    } else ""
    return AppNotification(
        userId = entrantId,
        lotteryId = lotteryId,
        type = RESERVATION_CANCELLED_NOTIFICATION_TYPE,
        message = "Your reservation$place$dates was cancelled."
    )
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

/**
 * One persisted waitlist message in the sender's history.
 *
 * @property recipientId Profile that received the message.
 * @property recipientName Display name captured at send time, or `null` when absent from stored data.
 * @property sentAt Server commit time in epoch milliseconds.
 */
data class SentWaitlistNotification(
    val id: String,
    val recipientId: String,
    val recipientName: String?,
    val campsiteId: String,
    val message: String,
    val sentAt: Long
)

/**
 * Status of the sender's waitlist history query. A decoding failure can set [loadFailed]
 * while [notifications] still contains successfully decoded rows. [fromCache] identifies a
 * cached view after server access was established.
 */
data class SentNotificationHistory(
    val notifications: List<SentWaitlistNotification> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val fromCache: Boolean = false
)

/** Combines notification sources into one log, newest first, keeping at most [limit]. */
fun mergeNotificationLogs(
    vararg sources: List<AppNotification>,
    limit: Int = 200
): List<AppNotification> =
    sources.flatMap { it }.sortedByDescending { it.createdAt }.take(limit)
