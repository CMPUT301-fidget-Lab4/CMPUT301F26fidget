package com.example.myapplication.features.profile
import com.google.firebase.firestore.DocumentId

/**
 * A profile's link to a lottery waitlist. [lotteryId] identifies the draw and [campsiteName]
 * records the campsite through which the user joined. A shared draw still has one lottery ID.
 */
data class JoinedLottery(
    var lotteryId: String = "",
    var campsiteName: String = ""
)

/**
 * The profile stored at `users/{deviceID}`. The user repository indexes loaded profiles by
 * [deviceID], so routes can look up the user and read their ownership or membership fields.
 *
 * @property userType The role of the user (entrant, campsite owner, admin)
 * @property name The user's display name
 * @property email The user's email address
 * @property phoneNumber The user's phone number
 * @property deviceID The user's unique Android ID
 * @property campsiteIds Owned campsite document IDs used by “View my campsites”. For older
 * profiles the repository fills in missing IDs from campsite ownership records in memory.
 * @property joinedLotteries Lottery references saved by the join and leave transactions.
 * Each lottery keeps its entrant IDs on its own waitlist.
 * @property lotteryAlertsEnabled Whether to post lottery results as device alerts
 * @property profileImage The compressed Base64 profile image, or an empty string when absent
 */
data class User(
    val userType: String = "",
    val name: String = "",
    val email: String = "",
    val phoneNumber: String = "",

    @set:DocumentId
    var deviceID: String = "",

    // IDs of campsites associated with this user
    var campsiteIds: List<String> = emptyList(),
    // Lotteries joined by this entrant
    var joinedLotteries: List<JoinedLottery> = emptyList(),
    val lotteryAlertsEnabled: Boolean = true,
    val profileImage: String = ""
) {

}

/** The profile lookup state used by the welcome screen to choose sign-up, the dashboard, or an error message. */
sealed interface AuthState {
    /** Waiting for the first server profile snapshot. */
    object Loading : AuthState
    /** No profile is registered for this device ID. */
    object NotRegistered : AuthState
    /** The user repository has a profile for this device. */
    class LoggedIn(val user: User) : AuthState

    /** The Firestore profile listener reported an error. */
    object Error : AuthState
}
