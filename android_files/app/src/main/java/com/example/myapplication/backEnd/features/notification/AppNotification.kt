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
internal const val CO_HOST_INVITATION_NOTIFICATION_TYPE = "CO_HOST_INVITATION"
internal const val MAX_WAITLIST_NOTIFICATION_LENGTH = 2000

/** An inbox item for [userId], with a [type] for its title and a [message] for its details.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 01.03.01 & 01.03.02 (notified when I win or lose the campsite lottery) | implements
 * US 01.05.01 (confirmation of my campsite reservation) | implements
 * US 01.07.02 (confirmation of my campsite cancellation) | implements
 * US 02.10.01 (owner sends notifications to waitlist entrants) | major role
 * US 02.10.02 (owner views all notifications they sent) | major role
 * US 03.08.01 (admin reviews logs of all notifications) | implements
 *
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
    @get:Exclude val campsiteName: String? = null,
    @get:Exclude val coHostInvitation: CoHostInvitation? = null
) {
    internal fun displayTitle(): String = when (type) {
        "WIN" -> "You won!"
        PROFILE_CLEANUP_NOTIFICATION_TYPE -> "Campsite and lottery update"
        RESERVATION_CONFIRMED_NOTIFICATION_TYPE -> "Reservation confirmed"
        RESERVATION_CANCELLED_NOTIFICATION_TYPE -> "Reservation cancelled"
        WAITLIST_NOTIFICATION_TYPE -> "Waitlist update"
        MESSAGE_NOTIFICATION_TYPE -> "New message"
        CO_HOST_INVITATION_NOTIFICATION_TYPE -> "Co-host invitation"
        else -> "Lottery result"
    }
}

/**
 * The offer shown to the invited campsite owner before they accept.
 *
 * @property campsiteId The invitee's campsite, distinct from [primaryCampsiteId].
 * @property bookingStart Start of the offered default stay window.
 * @property bookingEnd End of the offered default stay window.
 * @property status The recipient's persisted response.
 * @property registrationStart The contribution cutoff. Older invitations may omit it.
 * @property registrationEnd The earliest allowed start of a custom stay.
 * @property allowsCustomCoHostPeriods Whether the recipient may replace the default window for their site.
 */
data class CoHostInvitation(
    val campsiteId: String,
    val primaryCampsiteId: String,
    val bookingStart: LocalDateTime,
    val bookingEnd: LocalDateTime,
    val status: CoHostInvitationStatus,
    val registrationStart: LocalDateTime? = null,
    val registrationEnd: LocalDateTime? = null,
    val allowsCustomCoHostPeriods: Boolean = false
)

/** An invitation is pending until the recipient accepts or declines it. */
enum class CoHostInvitationStatus { PENDING, ACCEPTED, DECLINED }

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

private val stayDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.CANADA)

/** Tells the entrant their reservation is booked, with the dates and the campsite's address. */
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

/** Tells the entrant their reservation was cancelled. */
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

/** Combines notification sources into one log, newest first, keeping at most [limit]. */
/** this is really just for testing */
fun mergeNotificationLogs(
    vararg sources: List<AppNotification>,
    limit: Int = 200
): List<AppNotification> =
    sources.flatMap { it }.sortedByDescending { it.createdAt }.take(limit)
