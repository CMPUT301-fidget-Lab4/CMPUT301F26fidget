package com.example.myapplication.features.lottery

import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.profile.User
import com.google.firebase.firestore.Exclude
import java.time.LocalDateTime

/** Identifies the Firestore document at `bookingSchedules/{id}` that holds this lottery's stay windows and bookings. */
data class BookingScheduleReference(val id: String)

/**
 * One draw shared by its participating campsites. Opening any of those campsites can lead
 * to the same waitlist. A successful join adds the entrant's device ID to [waitlist]
 * and a matching lottery reference to their profile.
 *
 * @property id Identifies this draw across its campsite copies and the entrant's joined lotteries.
 * @property ownerId Device ID of the primary campsite's owner.
 * @property campsites Participating campsite document IDs mapped to their loaded listings.
 * @property period Alberta dates and times when an entrant can join.
 * @property numWinners Requested number of winners.
 * @property waitlistCapacity Maximum number of entries. Zero means unlimited.
 * @property waitlist Entrant device IDs mapped to their loaded profiles. A key still counts
 * toward capacity when its profile value is null.
 * @property winners Device IDs selected by the draw.
 * @property drawn Whether the draw has taken place, including a draw with no winners.
 * @property bookingSchedule Reference used to load the dates winners can book.
 * @property acceptsCoHosts Whether owners can contribute campsites before registration opens.
 * @property coHostedCampsiteIds Sites contributed by other owners. Pending invitations are separate.
 * @property allowsCustomCoHostPeriods Whether each contributor may set their own site's booking times.
 * Older lotteries default to using the shared booking window.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 02.04.01 & 02.04.02 & 02.04.08 (list one or several campsites, including with other owners, in a lottery) | major role
 * US 02.04.03 (set a registration period) | major role
 * US 02.04.05 (set the number of lottery winners) | major role
 * US 02.04.07 (optionally set a waitlist capacity) | major role
 * US 02.05.01 (automatically draw winners after registration ends) | major role
 * US 01.02.01 & 01.02.02 (join and leave the waiting list) | major role
 * US 02.09.01 (owner views entrants on the waitlist) | major role
 *
 */
data class Lottery(
    var id: String = "",
    var ownerId: String = "",
    @get:Exclude var campsites: Map<String, Campsite?>,
    var period: Registration = Registration(),
    var numWinners: Int = 1,
    var waitlistCapacity: Int = 0,
    @get:Exclude var waitlist: Map<String, User?> = emptyMap(),
    var winners: List<String> = emptyList(),
    var drawn: Boolean = false,
    @get:Exclude val bookingSchedule: BookingScheduleReference = BookingScheduleReference(id),
    /** User who created the lottery; distinct from the primary campsite owner. Empty for legacy records. */
    val createdById: String = "",
    val acceptsCoHosts: Boolean = false,
    val coHostedCampsiteIds: List<String> = emptyList(),
    val allowsCustomCoHostPeriods: Boolean = false
) {
    /** Builds the maps from stored IDs. Their values stay null until the corresponding records are resolved. */
    constructor(
        id: String = "", ownerId: String = "", campsiteIds: List<String> = emptyList(),
        period: Registration = Registration(), numWinners: Int = 1, waitlistCapacity: Int = 0,
        waitlist: List<String> = emptyList(), winners: List<String> = emptyList(), drawn: Boolean = false,
        bookingSchedule: BookingScheduleReference = BookingScheduleReference(id), createdById: String = "",
        acceptsCoHosts: Boolean = false, coHostedCampsiteIds: List<String> = emptyList(),
        allowsCustomCoHostPeriods: Boolean = false
    ) : this(id, ownerId, campsiteIds.associateWith { null }, period, numWinners, waitlistCapacity,
        waitlist.associateWith { null }, winners, drawn, bookingSchedule, createdById, acceptsCoHosts,
        coHostedCampsiteIds, allowsCustomCoHostPeriods)

    /** Identity allowed to manage shared settings. Older lotteries only record [ownerId]. */
    @get:Exclude
    val hostId: String get() = createdById.ifBlank { ownerId }

    /** Additions and withdrawals close as soon as entrant registration starts. */
    fun isAcceptingCoHosts(now: LocalDateTime): Boolean = acceptsCoHosts && !drawn &&
        waitlist.isEmpty() && winners.isEmpty() && now.isBefore(period.registrationStart)

    /** Lists the participating campsite IDs. Replacing the IDs retains the loaded objects for keys that still exist. */
    @get:Exclude
    var campsiteIds: List<String>
        get() = campsites.keys.toList()
        set(ids) { campsites = ids.associateWith { campsites[it] } }

    /** Device IDs used to persist waitlist membership and select winners, including entrants with unresolved profiles. */
    @get:Exclude
    val waitlistIds: List<String> get() = waitlist.keys.toList()
}

/** Result of trying to draw one lottery. The foreground draw loop uses it to track progress or retry failures. */
internal sealed interface LotteryDrawOutcome {
    val lotteryId: String

    /** The draw selected winners and committed the result. */
    data class Committed(override val lotteryId: String) : LotteryDrawOutcome
    /** A previous draw had completed and this transaction cleared stale campsite lottery flags. */
    data class Repaired(override val lotteryId: String) : LotteryDrawOutcome
    /** The transaction found no draw or repair to perform on the expected active listing. */
    data class Skipped(override val lotteryId: String) : LotteryDrawOutcome
    /** The draw task failed. [error] carries the underlying cause for logging. */
    data class Failed(override val lotteryId: String, val error: Exception) : LotteryDrawOutcome
}

/**
 * Reply to a campsite's join request. The details route uses [JoinWaitlistResult.JOINED] to display membership
 * immediately and uses the other outcomes to explain why the entrant could not join.
 */
enum class JoinWaitlistResult {
    /** The join transaction committed successfully. */
    JOINED,

    /** The expected lottery could no longer be selected or loaded for the campsite. */
    LISTING_CHANGED,

    /** The request failed a role, membership, or other eligibility check. */
    INELIGIBLE,

    /** The repository could not complete the transaction. */
    FAILED
}
