package com.example.myapplication.features.notification

/**
 * One entrant's lottery result. The document at `notifications/{lotteryId}_{userId}`
 * belongs to [userId]. [type] holds `WIN` or `LOSE`, and [message] is shown in the inbox.
 */
data class AppNotification(
    var id: String = "",
    var userId: String = "",      // the entrant's deviceID
    var lotteryId: String = "",
    var type: String = "",        // "WIN" or "LOSE"
    var message: String = "",
    var read: Boolean = false,
    var createdAt: Long = System.currentTimeMillis()
)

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
