package com.example.myapplication.data.firebase

import com.example.myapplication.core.datetime.AlbertaTime

import com.google.firebase.firestore.ListenerRegistration
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.profile.JoinedLottery
import com.example.myapplication.features.profile.User
import com.example.myapplication.features.lottery.BookingScheduleReference
import com.example.myapplication.features.lottery.JoinWaitlistResult
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.LotteryDrawOutcome
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.notification.CO_HOST_INVITATION_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.util.Collections
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * The primary lottery document and the IDs of all campsites sharing it.
 * The first campsite in the stored list holds the primary copy.
 */
private class LotteryCopies(
    val primarySnapshot: DocumentSnapshot,
    val campsiteIds: List<String>
)

/** Parsed registration dates, winner count and capacity used to save a validated listing edit. */
private data class ListingDetails(
    val registrationStart: LocalDateTime,
    val registrationEnd: LocalDateTime,
    val numWinners: Int,
    val waitlistCapacity: Int
)

/**
 * Reads and writes lotteries in Firestore.
 *
 * Lotteries are stored at campsites/{campsiteName}/lottery/current. A lottery that
 * covers several campsites is stored once per campsite, and every copy is kept in sync
 * by doing all changes inside Firestore transactions.
 * Completed copies move to lottery/history_<lotteryId> when current is replaced.
 * The collection-group listener loads both current and historical records.
 *
 * @property db the Firestore instance to use
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 * US 01.03.01 & 01.03.02 (win or lose notification) | major role
 * US 01.01.06 (join an active lottery from details) | major role
 * US 01.02.01 (join the waiting list) | implements
 * US 01.02.02 (leave the waiting list) | implements
 * US 02.01.03 (update campsite details) | major role
 * US 02.04.01, 02.04.02, 02.04.08 (list one or several campsites including with other
 * owners in a lottery) | implements
 * US 02.04.03 (set a registration period) | implements
 * US 02.04.04 (set a booking period) | implements
 * US 02.04.05 (set number of winners) | implements
 * US 02.04.06 (update lottery listing) | implements
 * US 02.04.07 (optional waitlist capacity) | implements
 * US 02.05.01 (automatic draw after registration ends) | implements
 * US 02.09.01 (owner views waitlist entrants) | major role
 *
 *
 */
class LotteryRepository(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val campsiteLookup: (String) -> Campsite? = { null },
    private val userLookup: (String) -> User? = { null },
    private val clock: Clock = Clock.system(AlbertaTime.zone),
    private val drawRandom: Random = Random.Default,
    private val sessionProfileId: String? = null
) {
    private val campsitesCollection = db.collection("campsites")

    /**
     * Latest lottery index and listener status. Shared campsites resolve to the same lottery entry.
     * The previous index remains available when a refresh fails.
     */
    class Snapshot internal constructor(
        val allLotteries: Map<String, Lottery> = emptyMap(),
        val lotteriesLoaded: Boolean = false,
        val listenerError: Exception? = null,
        internal val currentCampsitesByLottery: Map<String, List<String>> = emptyMap()
    )

    private val currentSnapshot = MutableStateFlow(Snapshot())
    val snapshots = currentSnapshot.asStateFlow()

    val allLotteries: Map<String, Lottery> get() = snapshots.value.allLotteries
    val lotteriesLoaded: Boolean get() = snapshots.value.lotteriesLoaded
    val listenerError: Exception? get() = snapshots.value.listenerError

    private var lotteryListener: ListenerRegistration? = null
    private val collectionListeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    /** Listings managed by this campsite owner, separate from personal joined membership. */
    fun getOwnedLotteries(
        user: User?,
        campsites: Map<String, Campsite>,
        snapshot: Snapshot = snapshots.value
    ): List<Lottery> {
        if (user?.userType?.trim()?.equals("campsite owner", true) != true) return emptyList()
        return snapshot.allLotteries.values.filter { canViewLotteryWaitlist(user, it, campsites) }
            .distinctBy { it.id }.sortedByDescending { it.period.registrationStart }
    }

    /** Delivers changes synchronously to the derived campsite collection. */
    internal fun observeLotteries(onChange: () -> Unit): ListenerRegistration {
        collectionListeners.add(onChange)
        return ListenerRegistration { collectionListeners.remove(onChange) }
    }


    /**
     * Observes current and archived lottery documents across campsites. Prefers the primary copy
     * for each lottery ID and notifies observers when the local records change. Repeated calls
     * reuse the active listener.
     */
    fun startListening() {
        if (lotteryListener != null) return
        lotteryListener = db.collectionGroup("lottery").addSnapshotListener { snapshot, error ->
            if (error != null) {
                close()
                reportListenerError(error)
                return@addSnapshotListener
            }
            if (snapshot == null) {
                reportListenerError(IllegalStateException("No lottery snapshot returned."))
                return@addSnapshotListener
            }
            try {
                var parseError: Exception? = null
                val currentCampsitesByLottery = snapshot.documents.mapNotNull { document ->
                    if (document.id != "current") return@mapNotNull null
                    val lotteryId = document.getString("id") ?: return@mapNotNull null
                    val campsiteId = document.reference.parent.parent?.id ?: return@mapNotNull null
                    lotteryId to campsiteId
                }.groupBy({ it.first }, { it.second })
                val documents = snapshot.documents.sortedByDescending { it.getBoolean("isPrimary") == true }
                    .distinctBy { it.getString("id") }
                val knownIds = documents.mapNotNull { it.getString("id") }.toSet()
                val loaded = documents.mapNotNull { document ->
                    try {
                        parseLottery(document)?.also { check(it.id.isNotBlank()) { "Lottery ID is missing." } }
                    } catch (exception: Exception) { parseError = exception; null }
                }.associateBy { it.id }
                // A malformed record must not hide unrelated lotteries or erase its last valid value.
                currentSnapshot.update { previous ->
                    val lotteries = previous.allLotteries.filterKeys { it in knownIds } + loaded
                    Snapshot(Collections.unmodifiableMap(lotteries), true, parseError, currentCampsitesByLottery)
                }
            } catch (exception: Exception) {
                reportListenerError(exception)
                return@addSnapshotListener
            }
            collectionListeners.forEach { it() }
        }
    }

    private fun reportListenerError(error: Exception) {
        currentSnapshot.update { previous ->
            Snapshot(previous.allLotteries, previous.lotteriesLoaded, error, previous.currentCampsitesByLottery)
        }
        collectionListeners.forEach { it() }
    }

    /** Called when canonical campsite/user listeners change, never as a write-success shortcut. */
    fun refreshReferences() {
        val previous = currentSnapshot.getAndUpdate { snapshot ->
            val lotteries = snapshot.allLotteries.mapValues { (_, lottery) ->
                val campsites = lottery.campsites.keys.associateWith(campsiteLookup)
                val entrants = lottery.waitlist.keys.associateWith(userLookup)
                if (campsites != lottery.campsites || entrants != lottery.waitlist) {
                    lottery.copy(campsites = campsites, waitlist = entrants)
                } else {
                    lottery
                }
            }
            if (lotteries == snapshot.allLotteries) {
                snapshot
            } else {
                Snapshot(
                    Collections.unmodifiableMap(lotteries),
                    snapshot.lotteriesLoaded,
                    snapshot.listenerError,
                    snapshot.currentCampsitesByLottery
                )
            }
        }
        if (previous !== currentSnapshot.value) collectionListeners.forEach { it() }
    }

    /** Removes the Firestore lottery listener and leaves the last loaded records available to readers. */
    fun close() { lotteryListener?.remove(); lotteryListener = null }

    /** The time zone used for registration dates and times. */
    private val registrationZone = AlbertaTime.zone

    /** Returns the current lottery document reference under the named campsite. */
    private fun lotteryDocument(campsiteName: String) =
        campsitesCollection.document(campsiteName).collection("lottery").document("current")

    /** Returns the archived copy for a specific lottery previously hosted at the named campsite. */
    private fun historicalLotteryDocument(campsiteName: String, lotteryId: String) =
        campsitesCollection.document(campsiteName).collection("lottery").document("history_$lotteryId")

    // Drawing winners

    /** A null delay means there is no current work. Zero means a draw or flag repair is due. */
    internal fun timeUntilNextDrawMillis(activeCampsiteIds: Set<String>): Long? {
        val now = LocalDateTime.now(clock)
        val snapshot = snapshots.value
        return snapshot.currentCampsitesByLottery.mapNotNull { (lotteryId, campsiteIds) ->
            val lottery = snapshot.allLotteries[lotteryId] ?: return@mapNotNull null
            drawCandidateDelayMillis(lottery, campsiteIds.any { it in activeCampsiteIds }, now)
        }.minOrNull()
    }

    /** Finds due candidates in the shared projection, then rechecks every decision at commit. */
    internal fun drawClosedLotteries(activeCampsiteIds: Set<String>): Task<List<LotteryDrawOutcome>> {
        val now = LocalDateTime.now(clock)
        val snapshot = snapshots.value
        val draws = snapshot.currentCampsitesByLottery.toSortedMap().mapNotNull { (lotteryId, campsiteIds) ->
            val lottery = snapshot.allLotteries[lotteryId] ?: return@mapNotNull null
            val delay = drawCandidateDelayMillis(lottery, campsiteIds.any { it in activeCampsiteIds }, now)
            if (delay != 0L) return@mapNotNull null
            val campsiteId = lottery.campsiteIds.firstOrNull()?.takeIf { it in campsiteIds }
                ?: campsiteIds.first()
            lotteryId to drawLottery(lotteryId, campsiteId)
        }
        if (draws.isEmpty()) return Tasks.forResult(emptyList())

        val executor = Executor { it.run() }
        return Tasks.whenAllComplete(executor, draws.map { it.second }).continueWith(executor) {
            draws.map { (lotteryId, draw) ->
                if (draw.isSuccessful) draw.result else LotteryDrawOutcome.Failed(
                    lotteryId, draw.exception ?: IllegalStateException("Lottery transaction did not complete.")
                )
            }
        }
    }

    /**
     * Rechecks the lottery and participating campsites in a transaction before drawing. A committed
     * draw records the winners, creates their reservation invitations, and queues results for delivery.
     * A previously drawn lottery with stale campsite flags can be repaired without drawing again.
     */
    internal fun drawLottery(lotteryId: String, campsiteId: String): Task<LotteryDrawOutcome> =
        db.runTransaction<LotteryDrawOutcome> { transaction ->
            val skipped = LotteryDrawOutcome.Skipped(lotteryId)
            val copies = readLotteryCopies(transaction, campsiteId, expectedLotteryId = lotteryId)
                ?: return@runTransaction skipped
            val lottery = parseLottery(copies.primarySnapshot) ?: return@runTransaction skipped
            if (!lottery.drawn && !isDrawDue(lottery, LocalDateTime.now(clock))) return@runTransaction skipped

            val primaryCampsiteId = copies.primarySnapshot.reference.parent.parent?.id ?: campsiteId
            val campsites = copies.campsiteIds.associateWith { id ->
                transaction.get(campsitesCollection.document(id))
            }
            val activeCampsites = campsites.values.filter { it.getBoolean("inLottery") == true }
            if (activeCampsites.isEmpty()) return@runTransaction skipped

            // A previous draw may have left active flags. Only repair copies verified above.
            if (lottery.drawn) {
                activeCampsites.forEach { transaction.update(it.reference, "inLottery", false) }
                return@runTransaction LotteryDrawOutcome.Repaired(lotteryId)
            }

            check(isValidDocumentId(lottery.id)) { "The lottery has an invalid ID." }
            check(campsites.values.all { it.exists() }) { "A participating campsite no longer exists." }
            val ownerId = campsites.getValue(primaryCampsiteId).getString("ownerID").orEmpty()
            val entrantIds = lottery.waitlistIds.filter(::isValidDocumentId).distinct()
            val winners = if (entrantIds.isEmpty()) {
                emptyList()
            } else {
                // The campsite editor guards normal writes. Bound existing inconsistent records
                // by the live capacity, since each winner may choose any listed campsite.
                val smallestOccupancy = campsites.values.minOf {
                    checkNotNull(it.getLong("occupancy")) { "A participating campsite has no occupancy." }
                }
                check(smallestOccupancy > 0) { "A participating campsite has no usable occupancy." }
                selectWinners(entrantIds, lottery.numWinners, smallestOccupancy, drawRandom)
            }

            updateLotteryCopies(transaction, copies.campsiteIds, mapOf("winners" to winners, "drawn" to true))
            activeCampsites.forEach { transaction.update(it.reference, "inLottery", false) }
            for (entrantId in winners) {
                val invitationId = "${lottery.id}_$entrantId"
                transaction.set(
                    db.collection("reservations").document(invitationId),
                    Reservation(
                        id = invitationId,
                        lotteryId = lottery.id,
                        ownerId = ownerId,
                        entrantId = entrantId,
                        status = ReservationStatus.INVITED
                    )
                )
            }
            if (entrantIds.isNotEmpty()) {
                // A committed result can be delivered after a restart or an inbox write failure.
                transaction.set(db.collection(PENDING_NOTIFICATION_DRAWS).document(lottery.id), mapOf(
                    "campsiteName" to primaryCampsiteId,
                    "remainingEntrantIds" to entrantIds,
                    "winnerIds" to winners
                ))
            }
            LotteryDrawOutcome.Committed(lotteryId)
        }

    /** Returns true once registration has ended for a lottery configured to select at least one winner. */
    private fun isDrawDue(lottery: Lottery, now: LocalDateTime): Boolean =
        lottery.numWinners > 0 && !now.isBefore(lottery.period.registrationEnd)

    /** Returns the delay before a draw, zero for immediately due work, or null when the listing needs no work. */
    private fun drawCandidateDelayMillis(lottery: Lottery, hasStaleFlag: Boolean, now: LocalDateTime): Long? =
        when {
            lottery.drawn && hasStaleFlag -> 0L
            lottery.drawn || lottery.numWinners < 1 -> null
            isDrawDue(lottery, now) -> 0L
            else -> Duration.between(now, lottery.period.registrationEnd).toMillis().coerceAtLeast(1)
        }

    /** Shuffles the entrant IDs and selects up to the configured winner count and smallest campsite capacity. */
    private fun selectWinners(
        entrantIds: List<String>,
        configuredWinnerCount: Int,
        smallestOccupancy: Long,
        random: Random
    ): List<String> =
        entrantIds.shuffled(random).take(minOf(configuredWinnerCount.toLong(), smallestOccupancy).toInt())

    /** Capacity changes must preserve outstanding places for undrawn and drawn lotteries. */
    internal fun checkCampsiteOccupancyReduction(transaction: Transaction, campsiteId: String, occupancy: Int) {
        val current = transaction.get(lotteryDocument(campsiteId))
        if (current.exists() && current.getBoolean("drawn") != true) {
            val copies = checkNotNull(readLotteryCopies(transaction, campsiteId)) {
                "The active lottery could not be read. Try again before reducing occupancy."
            }
            val configuredWinners = copies.primarySnapshot.getLong("numWinners") ?: 1L
            check(occupancy >= configuredWinners) {
                "Minimum occupancy is $configuredWinners while this campsite has an undrawn lottery."
            }
        }

        // Find future stay windows after reading the campsite parent. Creating a lottery or
        // changing its booking window also writes that parent, so concurrent changes retry.
        val schedules = db.collection("bookingSchedules").whereArrayContains("campsiteIds", campsiteId)
        val matchingSchedules = Tasks.await(schedules.get(Source.SERVER), 15, TimeUnit.SECONDS)
        val now = LocalDateTime.now(clock)
        for (record in matchingSchedules.documents) {
            val schedule = checkNotNull(BookingScheduleRepository.fromSnapshot(transaction.get(record.reference))) {
                "A booking schedule could not be read. Try again before reducing occupancy."
            }
            if (!schedule.periodFor(campsiteId).endDate.isAfter(now)) continue
            val lotteryId = schedule.registration.id
            check(isValidDocumentId(lotteryId)) { "The booking schedule has an invalid lottery ID." }
            val copies = checkNotNull(readLotteryCopies(transaction, campsiteId, lotteryId, includeHistory = true)) {
                "A lottery with a future stay could not be read. Try again before reducing occupancy."
            }
            val snapshot = copies.primarySnapshot
            if (snapshot.getBoolean("drawn") == true) {
                val winners = readStringList(snapshot, "winners").distinct().size
                check(occupancy >= winners) {
                    "Minimum occupancy is $winners until this lottery's stay window ends."
                }
            }
        }
    }

    // Joining and leaving the waitlist

    /**
     * Removes the user from the lottery waitlist across every participating campsite
     * and updates their saved joined lotteries in the same transaction.
     * Updates the supplied user's local joined lotteries after the transaction commits.
     *
     * @param campsiteName Name of a campsite participating in the lottery.
     * @param user Member requesting removal from the waitlist.
     * @param expectedLotteryId Displayed lottery ID, or null to use the current lottery.
     * @param onResult Receives true after removal commits, or false if it is rejected or fails.
     */
    fun leaveLotteryWaitlist(
        campsiteName: String,
        user: User,
        expectedLotteryId: String? = null,
        onResult: (Boolean) -> Unit
    ) {
        val entrantId = user.deviceID

        if (!isValidDocumentId(campsiteName) || !isValidDocumentId(entrantId)) {
            onResult(false)
            return
        }

        db.runTransaction<String?> { transaction ->

            val lotteryCopies = readLotteryCopies(transaction, campsiteName)
                ?: return@runTransaction null

            val lottery = parseLottery(lotteryCopies.primarySnapshot)
                ?: return@runTransaction null

            // Check whether the user can leave.
            if ((expectedLotteryId != null && lottery.id != expectedLotteryId) || !canLeaveLotteryWaitlist(user, lottery)) {
                return@runTransaction null
            }

            val userDocument = db.collection("users").document(entrantId)
            val userSnapshot = transaction.get(userDocument)

            check(userSnapshot.exists()) {
                "The entrant account no longer exists."
            }

            val existingLotteries = readJoinedLotteries(userSnapshot)

            // Remove this lottery from the user's joined lotteries.
            val joinedLotteries = existingLotteries.filterNot { entry ->
                (entry as? Map<*, *>)?.get("lotteryId") == lottery.id
            }

            // Remove the entrant from every participating lottery copy.
            val updatedWaitlist = lottery.waitlistIds.filterNot {
                it == entrantId
            }

            updateLotteryCopies(
                transaction,
                lotteryCopies.campsiteIds,
                mapOf("waitlist" to updatedWaitlist)
            )

            // Update the user's joined lotteries in Firebase.
            transaction.update(
                userDocument,
                "joinedLotteries",
                joinedLotteries
            )

            lottery.id

        }.addOnSuccessListener { lotteryId ->

            if (lotteryId != null) {
                user.joinedLotteries = user.joinedLotteries.filterNot {
                    it.lotteryId == lotteryId
                }
            }

            onResult(lotteryId != null)

        }.addOnFailureListener {
            onResult(false)
        }
    }


    /**
     * Handles the Join Waitlist tap from campsite details. The request identifies the campsite,
     * the user asking to join and the lottery that was on screen when they tapped.
     *
     * Rechecks the lottery ID, registration window, capacity, ownership, winner and waitlist
     * membership, and the stored user's role and joined lotteries against Firestore records.
     * On success, one transaction adds the user's device ID to every participating lottery copy
     * and the lottery ID to the user's profile. The callback lets the route update the screen.
     *
     * @param campsiteName Name of a campsite participating in the lottery.
     * @param user Profile requesting a spot on the waitlist.
     * @param expectedLotteryId Displayed lottery ID used to guard against a changed listing.
     * @param onResult Receives [JoinWaitlistResult.JOINED] after commit, [JoinWaitlistResult.LISTING_CHANGED]
     * if the displayed lottery can no longer be resolved, [JoinWaitlistResult.INELIGIBLE] if a join rule
     * fails, or [JoinWaitlistResult.FAILED] if Firestore fails the transaction.
     */
    fun joinLotteryWaitlist(
        campsiteName: String,
        user: User,
        expectedLotteryId: String,
        onResult: (JoinWaitlistResult) -> Unit
    ) {
        if (!canEnterLottery(user.userType)) {
            onResult(JoinWaitlistResult.INELIGIBLE)
            return
        }

        val entrantId = user.deviceID
        if (!isValidDocumentId(campsiteName) || !isValidDocumentId(entrantId) || !isValidDocumentId(expectedLotteryId)) {
            onResult(JoinWaitlistResult.INELIGIBLE)
            return
        }

        db.runTransaction<JoinWaitlistResult> { transaction ->
            val lotteryCopies = readLotteryCopies(transaction, campsiteName, expectedLotteryId)
                ?: return@runTransaction JoinWaitlistResult.LISTING_CHANGED

            val lottery = parseLottery(lotteryCopies.primarySnapshot)
                ?: return@runTransaction JoinWaitlistResult.LISTING_CHANGED

            // Read current ownership inside the transaction. A concurrent ownership change
            // forces a retry instead of letting an owner join through a stale screen.
            val campsiteSnapshots = lotteryCopies.campsiteIds.map { id ->
                transaction.get(campsitesCollection.document(id))
            }
            if (campsiteSnapshots.any { !it.exists() } ||
                !canJoinWaitlist(lottery, entrantId, campsiteSnapshots.mapNotNull { it.getString("ownerID") },
                    LocalDateTime.now(clock))) {
                return@runTransaction JoinWaitlistResult.INELIGIBLE
            }

            val userDocument = db.collection("users").document(entrantId)
            val userSnapshot = transaction.get(userDocument)

            if (!userSnapshot.exists() || !canEnterLottery(userSnapshot.getString("userType").orEmpty())) {
                return@runTransaction JoinWaitlistResult.INELIGIBLE
            }

            val existingLotteries = readJoinedLotteries(userSnapshot)

            // Check whether the user has already joined this lottery.
            val alreadyJoined = existingLotteries.any { entry ->
                (entry as? Map<*, *>)?.get("lotteryId") == lottery.id
            }

            if (alreadyJoined) {
                return@runTransaction JoinWaitlistResult.INELIGIBLE
            }

            // Add the new lottery to the user's joined lotteries.
            val joinedLotteries = existingLotteries + mapOf(
                "lotteryId" to lottery.id,
                "campsiteName" to campsiteName
            )

            // Update all participating lottery copies.
            updateLotteryCopies(
                transaction,
                lotteryCopies.campsiteIds,
                mapOf("waitlist" to lottery.waitlistIds + entrantId)
            )

            // Update the user's joined lotteries in Firebase.
            transaction.update(
                userDocument,
                "joinedLotteries",
                joinedLotteries
            )

            JoinWaitlistResult.JOINED
        }.addOnSuccessListener { result ->
            // The profile listener may already have delivered this committed membership.
            if (result == JoinWaitlistResult.JOINED && user.joinedLotteries.none { it.lotteryId == expectedLotteryId }) {
                user.joinedLotteries += JoinedLottery(expectedLotteryId, campsiteName)
            }

            onResult(result)

        }.addOnFailureListener {
            onResult(JoinWaitlistResult.FAILED)
        }
    }

    /** Owners see their available campsites; admins can choose any available campsite. */
    fun availableCampsiteNames(user: User, campsites: Map<String, Campsite>): List<String> {
        if (!canCreateLotteries(user) || !isValidDocumentId(user.deviceID)) return emptyList()
        return campsites.filter { (campsiteId, campsite) ->
            isValidDocumentId(campsiteId) && !hasActiveLottery(campsite) && canManageCampsite(user, campsite)
        }.keys.sorted()
    }

    /** Other owners' open campsites that can receive an invitation for this winner count. */
    fun availableCoHostInviteCampsites(user: User, campsites: Map<String, Campsite>, numWinners: Int): List<String> {
        if (!user.userType.trim().equals("campsite owner", ignoreCase = true) ||
            !isValidDocumentId(user.deviceID) || numWinners < 1
        ) return emptyList()
        return campsites.filter { (id, campsite) ->
            isValidDocumentId(id) && isValidDocumentId(campsite.ownerID) && campsite.ownerID != user.deviceID &&
                !hasActiveLottery(campsite) && campsite.occupancy >= numWinners
        }.keys.sorted()
    }

    /** Returns a message for invalid options, or null when the booking step can be opened. */
    fun validateLotteryOptions(
        user: User,
        campsites: Map<String, Campsite>,
        campsiteName: String,
        additionalCampsiteIds: List<String>,
        numWinnersInput: String,
        waitlistCapacityInput: String,
        registrationStartInput: String,
        registrationEndInput: String,
        lotteryId: String,
        now: LocalDateTime = LocalDateTime.now(registrationZone),
        acceptsCoHosts: Boolean = false,
        invitedCampsiteIds: List<String> = emptyList()
    ): String? {
        if (!canCreateLotteries(user) || !isValidDocumentId(user.deviceID)) {
            return "Only a signed-in campsite owner or admin can create a lottery."
        }
        if (!isValidDocumentId(lotteryId)) return "Start a new lottery form before continuing."
        if (!isValidDocumentId(campsiteName)) return "Please select a valid campsite."

        val campsiteIds = listOf(campsiteName) + additionalCampsiteIds
        if (campsiteIds.any { !isValidDocumentId(it) }) return "Please select valid additional campsites."
        if (campsiteIds.distinct().size != campsiteIds.size) return "Select each campsite only once."
        if (acceptsCoHosts && campsiteIds.size + invitedCampsiteIds.size > MAX_CO_HOSTED_LOTTERY_CAMPSITES) {
            return "A co-hosted lottery can list up to $MAX_CO_HOSTED_LOTTERY_CAMPSITES campsites."
        }

        for (campsiteId in campsiteIds) {
            val campsite = campsites[campsiteId] ?: return "Campsite $campsiteId is no longer available."
            if (!canManageCampsite(user, campsite)) return "You do not own campsite $campsiteId."
            if (hasActiveLottery(campsite)) return "Campsite $campsiteId is already in a lottery."
        }

        val numWinners = numWinnersInput.toIntOrNull()
        if (numWinners == null || numWinners < 1) return "Number of winners must be at least 1."
        if (invitedCampsiteIds.isNotEmpty()) {
            if (!acceptsCoHosts || campsites[campsiteName]?.ownerID != user.deviceID) {
                return "Choose a campsite you own and allow co-hosting to invite other owners."
            }
            if (invitedCampsiteIds.distinct().size != invitedCampsiteIds.size ||
                !availableCoHostInviteCampsites(user, campsites, numWinners).containsAll(invitedCampsiteIds)
            ) return "Review the campsites available to invite."
        }
        for (campsiteId in campsiteIds) {
            if (numWinners > checkNotNull(campsites[campsiteId]).occupancy) {
                return "Number of winners exceeds the occupancy of $campsiteId."
            }
        }
        val waitlistCapacity = waitlistCapacityInput.toIntOrNull()
        if (waitlistCapacity == null || waitlistCapacity < 0) return "Waitlist capacity must be 0 or greater."

        val registrationStart = parseDateTime(registrationStartInput)
            ?: return "Please select a valid registration start."
        val registrationEnd = parseDateTime(registrationEndInput)
            ?: return "Please select a valid registration end."
        if (!registrationEnd.isAfter(registrationStart)) return "Registration must end after it starts."
        if (!registrationEnd.isAfter(now)) return "Registration must end in the future."
        if (acceptsCoHosts && !registrationStart.isAfter(now)) {
            return "Choose a future registration start to give co-hosts time to add campsites."
        }
        return null
    }

    /** A shared period must follow registration and include a whole night the reservation UI can book. */
    fun validateBookingPeriod(
        registrationEndInput: String,
        bookingStartInput: String,
        bookingEndInput: String
    ): String? {
        val registrationEnd = parseDateTime(registrationEndInput)
            ?: return "Please select a valid registration end first."
        val bookingStart = parseDateTime(bookingStartInput)
            ?: return "Please select a valid booking start."
        val bookingEnd = parseDateTime(bookingEndInput)
            ?: return "Please select a valid booking end."
        return Booking.validationError(bookingStart, bookingEnd, registrationEnd)
    }

    /** Use loaded lottery state; fall back to the flag until its records are available. */
    private fun hasActiveLottery(campsite: Campsite): Boolean =
        campsite.lotteryCollection?.takeIf { it.isNotEmpty() }?.any { !it.drawn } ?: campsite.inLottery

    /** Checks the profile role before offering lottery creation to an admin or campsite owner. */
    private fun canCreateLotteries(user: User): Boolean =
        user.userType.equals("admin", ignoreCase = true) ||
            user.userType.equals("campsite owner", ignoreCase = true)

    /** Allows an administrator or the campsite's recorded owner to select it during lottery creation. */
    private fun canManageCampsite(user: User, campsite: Campsite): Boolean =
        user.userType.equals("admin", ignoreCase = true) || campsite.ownerID == user.deviceID


    /** Parses a local date and time entered in the creation form, returning null for invalid input. */
    private fun parseDateTime(value: String): LocalDateTime? = try {
        LocalDateTime.parse(value)
    } catch (_: DateTimeParseException) {
        null
    }

    /**
     * Checks the creation form before submission, including default and campsite-specific stay windows.
     * Returns the first validation message, or null when the supplied inputs pass these checks.
     */
    fun validateCreationInputs(
        user: User, campsites: Map<String, Campsite>, campsiteName: String, additionalCampsiteIds: List<String>,
        numWinnersInput: String, waitlistCapacityInput: String, registrationStartInput: String, registrationEndInput: String,
        bookingStartInput: String, bookingEndInput: String, lotteryId: String,
        campsiteBookingStarts: Map<String, String>, campsiteBookingEnds: Map<String, String>,
        now: LocalDateTime = LocalDateTime.now(registrationZone),
        acceptsCoHosts: Boolean = false,
        invitedCampsiteIds: List<String> = emptyList()
    ): String? {
        val error = validateLotteryOptions(user, campsites, campsiteName, additionalCampsiteIds, numWinnersInput,
            waitlistCapacityInput, registrationStartInput, registrationEndInput, lotteryId, now, acceptsCoHosts,
            invitedCampsiteIds)
            ?: validateBookingPeriod(registrationEndInput, bookingStartInput, bookingEndInput)
        if (error != null) return error
        val selectedIds = listOf(campsiteName) + additionalCampsiteIds
        for (id in campsiteBookingStarts.keys + campsiteBookingEnds.keys) {
            if (id !in selectedIds) return "Booking periods must belong to selected campsites."
            val start = parseDateTime(campsiteBookingStarts[id] ?: bookingStartInput)
            val end = parseDateTime(campsiteBookingEnds[id] ?: bookingEndInput)
            if (start == null || end == null) return "$id: Select valid booking dates."
            Booking.validationError(start, end, LocalDateTime.parse(registrationEndInput))?.let { return "$id: $it" }
        }
        return null
    }


    /**
     * Creates the lottery copies, shared booking schedule and invitation inbox records in one transaction.
     * A drawn current lottery is archived before replacement; its booking schedule is retained.
     * Rechecks ownership, occupancy, availability, and booking conflicts against Firestore.
     * No existing lottery or schedule is replaced when a check or write fails.
     *
     * [bookingStart] and [bookingEnd] define the default stay window for every campsite.
     * [campsitePeriods] contains optional overrides, not the complete list of periods.
     * A campsite without an override uses the default.
     *
     * @param acceptsCoHosts Opens contributions until [period] starts.
     * @param invitedCampsiteIds Campsites whose owners can accept an invitation to list them.
     * @param allowsCustomCoHostPeriods Lets contributors choose a stay that starts at or after registration closes.
     */
    fun createLottery(
        user: User,
        lotteryId: String,
        campsiteIds: List<String>,
        period: Registration,
        numWinners: Int,
        waitlistCapacity: Int,
        bookingStart: LocalDateTime,
        bookingEnd: LocalDateTime,
        campsitePeriods: Map<String, Booking> = emptyMap(),
        acceptsCoHosts: Boolean = false,
        invitedCampsiteIds: List<String> = emptyList(),
        allowsCustomCoHostPeriods: Boolean = false
    ): Task<Void> {
        val selectedCampsiteIds = campsiteIds.toList()
        val invitations = invitedCampsiteIds.toList()
        val selectedPeriods = campsitePeriods.toMap()
        val lottery = Lottery(id = lotteryId, campsites = selectedCampsiteIds.associateWith(campsiteLookup),
            period = Registration(period.registrationStart, period.registrationEnd), numWinners = numWinners,
            waitlistCapacity = waitlistCapacity,
            createdById = user.deviceID, acceptsCoHosts = acceptsCoHosts,
            allowsCustomCoHostPeriods = acceptsCoHosts && allowsCustomCoHostPeriods,
            bookingSchedule = com.example.myapplication.features.lottery.BookingScheduleReference(lotteryId))
        val userId = user.deviceID
        val isAdmin = user.userType.equals("admin", ignoreCase = true)
        val isOwner = user.userType.equals("campsite owner", ignoreCase = true)
        val requestedStart = lottery.period.registrationStart
        val requestedEnd = lottery.period.registrationEnd
        val defaultBookingError = Booking.validationError(bookingStart, bookingEnd, lottery.period.registrationEnd)
        val validationError = when {
            !isValidDocumentId(userId) || (!isAdmin && !isOwner) ->
                "Only an administrator or campsite owner can create a lottery."
            !isValidDocumentId(lotteryId) -> "Invalid lottery ID."
            selectedCampsiteIds.isEmpty() || selectedCampsiteIds.any { !isValidDocumentId(it) } ||
                selectedCampsiteIds.distinct().size != selectedCampsiteIds.size ->
                "Select unique, valid campsites."
            invitations.isNotEmpty() && (!acceptsCoHosts || !isOwner) ->
                "Only campsite owners who allow co-hosting can invite other owners."
            invitations.distinct().size != invitations.size ||
                invitations.any { !isValidDocumentId(it) || it in selectedCampsiteIds } ->
                "Choose unique campsites to invite."
            acceptsCoHosts && selectedCampsiteIds.size + invitations.size > MAX_CO_HOSTED_LOTTERY_CAMPSITES ->
                "A co-hosted lottery can list up to $MAX_CO_HOSTED_LOTTERY_CAMPSITES campsites."
            defaultBookingError != null -> defaultBookingError
            selectedPeriods.keys.any { it !in selectedCampsiteIds } -> "Booking periods must belong to selected campsites."
            selectedPeriods.any { (id, booking) -> booking.entrantId != null || booking.campsiteId != id } ->
                "Campsite stay windows must be unassigned bookings for their campsite."
            else -> selectedPeriods.entries.firstNotNullOfOrNull { (id, period) ->
                period.validationError(lottery.period.registrationEnd)?.let { "$id: $it" }
            } ?: lotteryValidationError(lottery)
        }
        if (validationError != null) {
            return Tasks.forException(IllegalArgumentException(validationError))
        }

        val schedule = BookingSchedule(lottery, bookingStart, bookingEnd, selectedPeriods)
        // Capture wire values before the asynchronous transaction; callers may keep editing their objects.
        val creationFields = lotteryFields(lottery, selectedCampsiteIds)
        val scheduleFields = BookingScheduleRepository.toMap(schedule)
        val schedulesCollection = db.collection("bookingSchedules")
        val scheduleDocument = schedulesCollection.document(lotteryId)
        return db.runTransaction<Void> { transaction ->
            // Read campsite parents first. Concurrent creations change these documents,
            // which makes Firestore retry before committing a conflicting creation.
            val allCampsiteIds = selectedCampsiteIds + invitations
            val campsiteSnapshots = allCampsiteIds.associateWith { campsiteId ->
                transaction.get(campsitesCollection.document(campsiteId))
            }
            val existingLotterySnapshots = selectedCampsiteIds.map { campsiteId ->
                transaction.get(lotteryDocument(campsiteId))
            }
            val invitedListings = invitations.associateWith { transaction.get(lotteryDocument(it)) }
            check(!transaction.get(scheduleDocument).exists()) {
                "A booking schedule already exists for this lottery."
            }
            // A start reached while filling in the form means registration opens on creation.
            val now = LocalDateTime.now(registrationZone)
            check(!acceptsCoHosts || requestedStart.isAfter(now)) {
                "Choose a future registration start to give co-hosts time to add campsites."
            }
            val registrationStart = maxOf(requestedStart, now)
            check(requestedEnd.isAfter(registrationStart)) {
                "Registration must end in the future."
            }
            for (campsiteId in selectedCampsiteIds) {
                val campsiteSnapshot = campsiteSnapshots.getValue(campsiteId)
                check(campsiteSnapshot.exists()) { "Campsite $campsiteId no longer exists." }
                check(isAdmin || campsiteSnapshot.getString("ownerID") == userId) {
                    "You must own every selected campsite to create this lottery."
                }
                val occupancy = campsiteSnapshot.getLong("occupancy")
                check(occupancy != null && occupancy >= numWinners) {
                    "Campsite $campsiteId must have room for at least $numWinners winners."
                }
            }
            // The current document may belong to a completed lottery. Replace only drawn
            // lotteries; a missing drawn flag is treated as undrawn for legacy records.
            // Read this inside the transaction so concurrent creations cannot replace each other.
            check(existingLotterySnapshots.all { !it.exists() || it.getBoolean("drawn") == true }) {
                "A selected campsite has an undrawn lottery. Wait until it has been drawn."
            }
            val invitedOwners = invitations.associateWith { id ->
                val campsite = campsiteSnapshots.getValue(id)
                val owner = campsite.getString("ownerID").orEmpty()
                check(campsite.exists() && isValidDocumentId(owner) && owner != userId) {
                    "$id is no longer available to invite."
                }
                val listing = invitedListings.getValue(id)
                check(!listing.exists() || listing.getBoolean("drawn") == true) {
                    "$id is already in an active lottery."
                }
                check((campsite.getLong("occupancy") ?: 0L) >= numWinners) {
                    "$id does not have room for the lottery's winner count."
                }
                owner
            }

            val sitesUsingProposedDates = if (lottery.allowsCustomCoHostPeriods) selectedCampsiteIds else allCampsiteIds
            checkBookingConflicts(transaction, sitesUsingProposedDates, lotteryId, bookingStart, bookingEnd, selectedPeriods)

            val primaryCampsiteId = selectedCampsiteIds.first()
            val primaryCampsite = campsiteSnapshots.getValue(primaryCampsiteId)
            val ownerId = primaryCampsite.getString("ownerID").orEmpty()
            check(isValidDocumentId(ownerId)) { "The primary campsite needs a valid owner." }
            val lotteryData = creationFields + buildMap {
                put("ownerId", ownerId)
                put("registrationStart", registrationStart.toString())
                if (acceptsCoHosts) put("registrationStartAt", registrationTimestamp(registrationStart))
                if (invitations.isNotEmpty()) put("invitedCampsiteIds", invitations)
            }

            // Every read and validation has finished. These writes commit or fail together.
            existingLotterySnapshots.filter { it.exists() }.forEach { previous ->
                val previousId = checkNotNull(previous.getString("id")) { "The previous lottery needs an ID." }
                check(isValidDocumentId(previousId)) { "The previous lottery has an invalid ID." }
                // Same collection group as current, so live listeners include this completed lottery.
                transaction.set(
                    previous.reference.parent.document("history_$previousId"),
                    checkNotNull(previous.data) + ("isHistorical" to true)
                )
            }
            for (campsiteId in selectedCampsiteIds) {
                val campsiteOwnerId = checkNotNull(campsiteSnapshots.getValue(campsiteId).getString("ownerID"))
                transaction.set(
                    lotteryDocument(campsiteId),
                    lotteryData + mapOf(
                        "isPrimary" to (campsiteId == selectedCampsiteIds.first()),
                        "campsiteOwnerId" to campsiteOwnerId
                    )
                )
                transaction.update(campsitesCollection.document(campsiteId), mapOf("inLottery" to true))
            }
            transaction.set(scheduleDocument, scheduleFields + buildMap {
                put("ownerId", ownerId)
                if (acceptsCoHosts) put("coHostPrimaryCampsiteId", primaryCampsiteId)
            })
            for ((id, recipient) in invitedOwners) {
                val noticeId = coHostInvitationId(lotteryId, id)
                transaction.set(db.collection(SYSTEM_NOTIFICATIONS).document(noticeId), mapOf(
                    "id" to noticeId, "userId" to recipient, "lotteryId" to lotteryId,
                    "type" to CO_HOST_INVITATION_NOTIFICATION_TYPE,
                    "message" to "The owner of $primaryCampsiteId invited $id to co-host.",
                    "read" to false, "createdAt" to clock.millis(), "campsiteId" to id,
                    "primaryCampsiteId" to primaryCampsiteId, "bookingStart" to bookingStart.toString(),
                    "bookingEnd" to bookingEnd.toString(), "inviteStatus" to "PENDING",
                    "registrationStart" to registrationStart.toString(), "registrationEnd" to requestedEnd.toString(),
                    "allowsCustomCoHostPeriods" to lottery.allowsCustomCoHostPeriods
                ))
            }
            null
        }
    }

    /**
     * Records the recipient's response to a pending invitation.
     * Acceptance writes the response and the campsite's membership together before registration opens.
     * Declining leaves the lottery and schedule unchanged.
     *
     * @param bookingStart The start of the default window shown in the invitation.
     * @param bookingEnd The end of the default window shown in the invitation.
     * @param bookingOverride A flexible lottery's optional stay window for [campsiteId].
     */
    fun respondToCoHostInvitation(
        user: User,
        invitationId: String,
        lotteryId: String,
        primaryCampsiteId: String,
        campsiteId: String,
        bookingStart: LocalDateTime,
        bookingEnd: LocalDateTime,
        accept: Boolean,
        bookingOverride: Booking? = null
    ): Task<Void> {
        if (user.userType.trim().lowercase() !in setOf("campsite owner", "admin") ||
            !listOf(user.deviceID, lotteryId, primaryCampsiteId, campsiteId, invitationId).all(::isValidDocumentId) ||
            invitationId != coHostInvitationId(lotteryId, campsiteId)
        ) return Tasks.forException(IllegalArgumentException("This co-host invitation is unavailable."))
        if (accept) {
            return changeCoHostedCampsite(user, lotteryId, primaryCampsiteId, campsiteId, true,
                bookingStart, bookingEnd, invitationId, bookingOverride)
        }
        return db.runTransaction<Void> { transaction ->
            val notice = checkPendingCoHostInvitation(transaction, invitationId, user.deviceID, lotteryId,
                primaryCampsiteId, campsiteId, bookingStart, bookingEnd)
            transaction.update(notice, mapOf("inviteStatus" to "DECLINED", "read" to true))
            null
        }
    }

    private fun coHostInvitationId(lotteryId: String, campsiteId: String) = "cohost_${lotteryId}_$campsiteId"

    private fun checkPendingCoHostInvitation(
        transaction: Transaction,
        invitationId: String,
        userId: String,
        lotteryId: String,
        primaryCampsiteId: String,
        campsiteId: String,
        bookingStart: LocalDateTime?,
        bookingEnd: LocalDateTime?
    ): DocumentReference {
        val ref = db.collection(SYSTEM_NOTIFICATIONS).document(invitationId)
        val notice = transaction.get(ref)
        check(notice.getString("type") == CO_HOST_INVITATION_NOTIFICATION_TYPE &&
            notice.getString("userId") == userId && notice.getString("lotteryId") == lotteryId &&
            notice.getString("primaryCampsiteId") == primaryCampsiteId && notice.getString("campsiteId") == campsiteId
        ) { "This co-host invitation is unavailable." }
        check(notice.getString("inviteStatus") == "PENDING") { "This invitation already has a response." }
        check(notice.getString("bookingStart") == bookingStart?.toString() &&
            notice.getString("bookingEnd") == bookingEnd?.toString()
        ) { "The invitation changed. Open it again to review the stay dates." }
        return ref
    }

    /**
     * Adds or withdraws one owner-controlled campsite before registration. Commits the campsite's
     * active flag, every lottery copy, and the booking schedule membership together.
     *
     * @param expectedBookingStart When supplied, verifies the start shown to the contributor.
     * @param expectedBookingEnd When supplied, verifies the end shown to the contributor.
     */
    fun changeCoHostedCampsite(
        user: User,
        lotteryId: String,
        primaryCampsiteId: String,
        campsiteId: String,
        add: Boolean,
        expectedBookingStart: LocalDateTime? = null,
        expectedBookingEnd: LocalDateTime? = null
    ): Task<Void> = changeCoHostedCampsite(user, lotteryId, primaryCampsiteId, campsiteId, add,
        expectedBookingStart, expectedBookingEnd, invitationId = null, bookingOverride = null)

    private fun changeCoHostedCampsite(
        user: User,
        lotteryId: String,
        primaryCampsiteId: String,
        campsiteId: String,
        add: Boolean,
        expectedBookingStart: LocalDateTime?,
        expectedBookingEnd: LocalDateTime?,
        invitationId: String?,
        bookingOverride: Booking?
    ): Task<Void> {
        val role = user.userType.trim().lowercase()
        val canContribute = role == "campsite owner" || (role == "admin" && (!add || invitationId != null))
        if (!canContribute ||
            !listOf(user.deviceID, lotteryId, primaryCampsiteId, campsiteId).all(::isValidDocumentId) ||
            primaryCampsiteId == campsiteId
        ) {
            return Tasks.forException(IllegalArgumentException("Choose a campsite you own to co-host."))
        }
        return db.runTransaction<Void> { transaction ->
            val invitation = invitationId?.let {
                checkPendingCoHostInvitation(transaction, it, user.deviceID, lotteryId, primaryCampsiteId,
                    campsiteId, expectedBookingStart, expectedBookingEnd)
            }
            val copies = checkNotNull(readLotteryCopies(transaction, primaryCampsiteId, lotteryId)) {
                "This lottery has changed. Reopen it before making changes."
            }
            val lottery = checkNotNull(parseLottery(copies.primarySnapshot))
            check(lottery.campsiteIds.firstOrNull() == primaryCampsiteId && lottery.hostId != user.deviceID) {
                "This action is for owners contributing to another owner's lottery."
            }
            check(lottery.isAcceptingCoHosts(LocalDateTime.now(clock))) {
                "This lottery has closed co-hosting."
            }

            val campsiteRef = campsitesCollection.document(campsiteId)
            val campsite = transaction.get(campsiteRef)
            check(campsite.exists() && campsite.getString("ownerID") == user.deviceID) {
                "You can only change campsites you own."
            }
            val isContribution = campsiteId in lottery.coHostedCampsiteIds
            check(campsiteId !in copies.campsiteIds || isContribution) {
                "Only contributed campsites can be changed here."
            }
            if (isContribution == add && invitation == null) return@runTransaction null

            val campsiteLotteryRef = lotteryDocument(campsiteId)
            val previous = transaction.get(campsiteLotteryRef)
            val scheduleRef = db.collection("bookingSchedules").document(lottery.bookingSchedule.id)
            val schedule = checkNotNull(BookingScheduleRepository.fromSnapshot(transaction.get(scheduleRef))) {
                "The lottery's booking schedule is missing or invalid."
            }
            check(schedule.registration.campsiteIds == lottery.campsiteIds) {
                "This lottery's campsite list is out of sync with its booking schedule."
            }
            if (add) {
                if (bookingOverride != null) {
                    check(lottery.allowsCustomCoHostPeriods) { "This lottery uses fixed booking times." }
                    checkCoHostPeriod(transaction, lottery, campsiteId, bookingOverride)
                } else {
                    val period = if (isContribution) schedule.periodFor(campsiteId) else schedule.periodFor("")
                    check((expectedBookingStart == null || period.startDate == expectedBookingStart) &&
                        (expectedBookingEnd == null || period.endDate == expectedBookingEnd)
                    ) { "The stay dates changed. Review the current booking times before confirming." }
                }
                if (isContribution && invitation != null) {
                    if (bookingOverride != null) writeCoHostPeriod(transaction, scheduleRef, bookingOverride)
                    transaction.update(invitation, mapOf("inviteStatus" to "ACCEPTED", "read" to true))
                    return@runTransaction null
                }
                check(lottery.campsiteIds.size < MAX_CO_HOSTED_LOTTERY_CAMPSITES) {
                    "This lottery already has $MAX_CO_HOSTED_LOTTERY_CAMPSITES campsites."
                }
                check(!previous.exists() || previous.getBoolean("drawn") == true) {
                    "$campsiteId is already in an active lottery."
                }
                check((campsite.getLong("occupancy") ?: 0L) >= lottery.numWinners) {
                    "$campsiteId does not have room for the lottery's winner count."
                }
                if (bookingOverride == null) {
                    checkBookingConflicts(transaction, listOf(campsiteId), lotteryId, schedule.bookingStart,
                        schedule.bookingEnd, emptyMap())
                }
            } else {
                check(schedule.getBookings().none { it.campsiteId == campsiteId }) {
                    "$campsiteId already has a reservation for this lottery."
                }
            }

            val nextIds = if (add) lottery.campsiteIds + campsiteId else lottery.campsiteIds - campsiteId
            val nextContributions = if (add) lottery.coHostedCampsiteIds + campsiteId
                else lottery.coHostedCampsiteIds - campsiteId
            val changes = mapOf(
                "campsiteIds" to nextIds,
                "coHostedCampsiteIds" to nextContributions,
                "coHostChangeCampsiteId" to campsiteId
            )
            if (add) {
                if (previous.exists()) {
                    val previousId = checkNotNull(previous.getString("id"))
                    transaction.set(historicalLotteryDocument(campsiteId, previousId),
                        checkNotNull(previous.data) + ("isHistorical" to true))
                }
                transaction.set(campsiteLotteryRef, checkNotNull(copies.primarySnapshot.data) + changes +
                    mapOf("isPrimary" to false, "campsiteOwnerId" to user.deviceID))
            } else {
                transaction.delete(campsiteLotteryRef)
            }
            updateLotteryCopies(transaction, copies.campsiteIds - campsiteId, changes)
            transaction.update(campsiteRef, "inLottery", add)
            if (bookingOverride != null) {
                transaction.update(scheduleRef, FieldPath.of("campsiteIds"), nextIds,
                    FieldPath.of("campsitePeriods", campsiteId), coHostPeriodFields(bookingOverride))
            } else if (!add && campsiteId in schedule.campsitePeriods) {
                transaction.update(scheduleRef, FieldPath.of("campsiteIds"), nextIds,
                    FieldPath.of("campsitePeriods", campsiteId), FieldValue.delete())
            } else {
                transaction.update(scheduleRef, "campsiteIds", nextIds)
            }
            if (invitation != null) {
                transaction.update(invitation, mapOf("inviteStatus" to "ACCEPTED", "read" to true))
            }
            null
        }
    }

    /**
     * Updates one contributed campsite's booking window before registration opens.
     * Requires a flexible lottery, current campsite ownership, and a conflict-free stay at or after registration closes.
     *
     * @param period The new unassigned booking window for the contributor's campsite.
     */
    fun updateCoHostedBookingPeriod(
        user: User,
        lotteryId: String,
        primaryCampsiteId: String,
        period: Booking
    ): Task<Void> {
        val campsiteId = period.campsiteId
        if (user.userType.trim().lowercase() !in setOf("campsite owner", "admin") ||
            !listOf(user.deviceID, lotteryId, primaryCampsiteId, campsiteId).all(::isValidDocumentId)
        ) return Tasks.forException(IllegalArgumentException("Choose a campsite you own to edit its booking times."))
        return db.runTransaction<Void> { transaction ->
            val copies = checkNotNull(readLotteryCopies(transaction, primaryCampsiteId, lotteryId)) {
                "This lottery is no longer available."
            }
            val lottery = checkNotNull(parseLottery(copies.primarySnapshot))
            check(lottery.allowsCustomCoHostPeriods) { "This lottery uses fixed booking times." }
            check(lottery.isAcceptingCoHosts(LocalDateTime.now(clock))) { "Registration is open. Booking times are locked." }
            check(lottery.campsiteIds.firstOrNull() == primaryCampsiteId &&
                campsiteId in lottery.coHostedCampsiteIds && lottery.hostId != user.deviceID
            ) { "Only a campsite you co-host can be edited here." }
            val campsite = transaction.get(campsitesCollection.document(campsiteId))
            check(campsite.getString("ownerID") == user.deviceID) { "You can only change campsites you own." }
            val scheduleRef = db.collection("bookingSchedules").document(lottery.bookingSchedule.id)
            val schedule = checkNotNull(BookingScheduleRepository.fromSnapshot(transaction.get(scheduleRef))) {
                "The lottery's booking schedule is missing or invalid."
            }
            check(schedule.getBookings().none { it.campsiteId == campsiteId }) {
                "This campsite already has a reservation for this lottery."
            }
            checkCoHostPeriod(transaction, lottery, campsiteId, period)
            writeCoHostPeriod(transaction, scheduleRef, period)
            null
        }
    }

    private fun checkCoHostPeriod(transaction: Transaction, lottery: Lottery, campsiteId: String, period: Booking) {
        check(period.campsiteId == campsiteId && period.entrantId == null) {
            "Booking times must belong to your contributed campsite."
        }
        period.validationError(lottery.period.registrationEnd)?.let { error(it) }
        checkBookingConflicts(transaction, listOf(campsiteId), lottery.id, period.startDate, period.endDate, emptyMap())
    }

    private fun writeCoHostPeriod(transaction: Transaction, schedule: DocumentReference, period: Booking) {
        transaction.update(schedule, FieldPath.of("coHostPeriodEditCampsiteId"), period.campsiteId,
            FieldPath.of("campsitePeriods", period.campsiteId), coHostPeriodFields(period))
    }

    private fun coHostPeriodFields(period: Booking) =
        mapOf("start" to period.startDate.toString(), "end" to period.endDate.toString())

    /**
     * Changes stay windows without replacing bookings or lottery results.
     * Supply [lotteryId] when editing a selected current or historical lottery.
     * Omitting it retains the current-lottery behavior for existing callers.
     */
    fun updateBookingPeriods(
        user: User,
        campsiteName: String,
        bookingStart: LocalDateTime,
        bookingEnd: LocalDateTime,
        campsitePeriods: Map<String, Booking> = emptyMap(),
        lotteryId: String? = null
    ): Task<BookingSchedule<Lottery>> {
        if (!isValidDocumentId(campsiteName)) return Tasks.forException(IllegalArgumentException("Invalid campsite ID."))
        if (lotteryId != null && !isValidDocumentId(lotteryId)) return Tasks.forException(IllegalArgumentException("Invalid lottery ID."))
        val role = user.userType.trim()
        val admin = role.equals("admin", ignoreCase = true)
        if (!isValidDocumentId(user.deviceID) ||
            (!admin && !role.equals("campsite owner", ignoreCase = true))) {
            return Tasks.forException(IllegalArgumentException("Only a signed-in campsite owner or admin may change booking periods."))
        }
        val periods = campsitePeriods.toMap()
        return db.runTransaction<BookingSchedule<Lottery>> { transaction ->
            if (admin) {
                check(sessionProfileId == user.deviceID &&
                    transaction.get(db.collection("users").document(user.deviceID)).getString("userType")
                        ?.trim()?.equals("admin", ignoreCase = true) == true
                ) { "Only a signed-in admin can override booking periods." }
            }
            val copies = checkNotNull(readLotteryCopies(transaction, campsiteName, expectedLotteryId = lotteryId, includeHistory = true)) { "Lottery copies are missing or inconsistent." }
            val lottery = checkNotNull(parseLottery(copies.primarySnapshot))
            val campsites = copies.campsiteIds.map { transaction.get(campsitesCollection.document(it)) }
            check(campsites.all { it.exists() && canEditCampsite(user, it) }) { "Only an admin or owner of every campsite may change booking periods." }
            val document = db.collection("bookingSchedules").document(lottery.id)
            val scheduleSnapshot = transaction.get(document)
            val saved = checkNotNull(BookingScheduleRepository.fromSnapshot(scheduleSnapshot)) { "The booking schedule is missing or invalid." }
            check(periods.keys.all { it in copies.campsiteIds }) { "Booking periods must belong to selected campsites." }
            check(periods.all { (id, booking) -> booking.entrantId == null && booking.campsiteId == id }) {
                "Campsite stay windows must be unassigned bookings for their campsite."
            }
            val requiredRegistrationEnd = lottery.period.registrationEnd.takeUnless { admin }
            Booking.validationError(bookingStart, bookingEnd, requiredRegistrationEnd)
                ?.let { error("Default booking period. $it") }
            periods.forEach { (id, period) ->
                period.validationError(requiredRegistrationEnd)
                    ?.let { error("$id. $it") }
            }
            val updated = BookingSchedule(lottery, bookingStart, bookingEnd, periods)
            if (scheduleSnapshot.getString("coHostPrimaryCampsiteId") != null) {
                if (readStringList(copies.primarySnapshot, "invitedCampsiteIds").isNotEmpty()) {
                    check(updated.bookingStart == saved.bookingStart && updated.bookingEnd == saved.bookingEnd) {
                        "Default booking times are locked after co-host invitations are sent."
                    }
                }
                check(lottery.coHostedCampsiteIds.all { updated.periodFor(it) == saved.periodFor(it) }) {
                    "Contributors manage their own booking times when the lottery allows custom periods."
                }
            }
            saved.getBookings().forEach { booking ->
                if (!admin && saved.periodFor(booking.campsiteId).contains(booking.startDate, booking.endDate)) {
                    check(updated.periodFor(booking.campsiteId).contains(booking.startDate, booking.endDate)) { "The new period excludes an existing reservation at ${booking.campsiteId}." }
                }
                updated.restoreBooking(booking)
            }
            if (!admin) checkBookingConflicts(transaction, copies.campsiteIds, lottery.id, bookingStart, bookingEnd, periods)
            transaction.set(document, BookingScheduleRepository.toMap(updated) +
                BookingScheduleRepository.coHostMetadata(scheduleSnapshot))
            // Creation reads these parents too, so concurrent period edits and creations retry safely.
            copies.campsiteIds.forEach { id ->
                transaction.update(campsitesCollection.document(id), "bookingScheduleUpdatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
            }
            updated
        }
    }

    /** Discover schedules, then transactionally re-read them before any writes. */
    private fun checkBookingConflicts(
        transaction: Transaction,
        campsiteIds: List<String>,
        lotteryId: String,
        start: LocalDateTime,
        end: LocalDateTime,
        periods: Map<String, Booking>
    ) {
        val queries = campsiteIds.chunked(10).map {
            db.collection("bookingSchedules").whereArrayContainsAny("campsiteIds", it).get(Source.SERVER)
        }
        val results = Tasks.await(Tasks.whenAllSuccess<QuerySnapshot>(queries), 15, TimeUnit.SECONDS)
        results.flatMap { it.documents }.distinctBy { it.id }.filterNot { it.id == lotteryId }.forEach { snapshot ->
            val saved = checkNotNull(BookingScheduleRepository.fromSnapshot(transaction.get(snapshot.reference))) {
                "An existing booking schedule could not be read."
            }
            campsiteIds.filter { it in saved.registration.campsiteIds }.forEach { id ->
                val existing = saved.periodFor(id)
                check(existing.endDate.isAfter(existing.startDate)) { "An existing booking schedule has invalid dates." }
                check(!(periods[id] ?: Booking(campsiteId = id, startDate = start, endDate = end)).overlaps(existing)) {
                    "The booking period overlaps an existing schedule for $id."
                }
            }
        }
    }

    /** Returns the first invalid setting, or null when the lottery can be saved. */
    private fun lotteryValidationError(lottery: Lottery): String? {
        if (lottery.id.isBlank() || lottery.numWinners < 1 || lottery.waitlistCapacity < 0) {
            return "Set a lottery ID, at least one winner, and a nonnegative waitlist capacity."
        }
        if (!lottery.period.registrationStart.isBefore(lottery.period.registrationEnd)) {
            return "Registration end must be after its start."
        }
        return null
    }

    /**
     * Firestore fields shared by every copy. Dates use ISO text, with an additional
     * closing timestamp for sorting and filtering.
     */
    private fun lotteryFields(lottery: Lottery, campsiteIds: List<String>): Map<String, Any> {
        return mapOf(
            "id" to lottery.id,
            "ownerId" to lottery.ownerId,
            "createdById" to lottery.createdById,
            "bookingScheduleId" to lottery.bookingSchedule.id,
            "campsiteIds" to campsiteIds,
            "numWinners" to lottery.numWinners,
            "waitlistCapacity" to lottery.waitlistCapacity,
            "waitlist" to lottery.waitlistIds,
            "winners" to lottery.winners.toList(),
            "drawn" to lottery.drawn,
            "registrationStart" to lottery.period.registrationStart.toString(),
            "registrationEnd" to lottery.period.registrationEnd.toString(),
            "registrationEndAt" to registrationTimestamp(lottery.period.registrationEnd)
        ) + if (lottery.acceptsCoHosts) mapOf(
            "acceptsCoHosts" to true, "coHostedCampsiteIds" to lottery.coHostedCampsiteIds,
            "allowsCustomCoHostPeriods" to lottery.allowsCustomCoHostPeriods
        ) else emptyMap()
    }

    private fun registrationTimestamp(date: LocalDateTime): Timestamp {
        val instant = date.atZone(registrationZone).toInstant()
        return Timestamp(instant.epochSecond, instant.nano)
    }

    // Listing updates

    /**
     * Updates the existing listing and its secondary copies in one transaction.
     * Checks current ownership, membership count, occupancy, and booking periods before writing.
     * @param expectedLotteryId Rejects a different lottery that replaced the
     * selected listing while its form was open. Historical/drawn records are not editable.
     * @return Task that commits all listing copies together, or fails without saving changes.
     */
    fun updateLottery(user: User, campsiteName: String, period: Registration,
        numWinners: Int, waitlistCapacity: Int, expectedLotteryId: String): Task<Void> {
        val start = period.registrationStart
        val end = period.registrationEnd
        if (!end.isAfter(start) || numWinners < 1 || waitlistCapacity < 0) {
            return Tasks.forException(IllegalArgumentException("Invalid registration dates, winner count, or capacity."))
        }
        return editLottery(user, campsiteName, expectedLotteryId) { transaction, copies, saved ->
            val now = LocalDateTime.now(registrationZone)
            check(!saved.acceptsCoHosts || !start.isAfter(now) || saved.period.registrationStart.isAfter(now)) {
                "Registration has already opened. The co-hosting period cannot reopen."
            }
            val schedule = checkNotNull(BookingScheduleRepository.fromSnapshot(
                transaction.get(db.collection("bookingSchedules").document(saved.bookingSchedule.id)))) {
                "The booking schedule is missing or invalid."
            }
            val occupancies = copies.campsiteIds.associateWith { id ->
                transaction.get(campsitesCollection.document(id)).getLong("occupancy")?.toInt() ?: 0
            }
            validateLotteryListingDetails(saved, occupancies, schedule, start, end, numWinners, waitlistCapacity)?.let { error ->
                throw IllegalStateException(error)
            }
            val changes = mapOf("registrationStart" to start.toString(),
                "registrationEnd" to end.toString(), "registrationEndAt" to registrationTimestamp(end),
                "numWinners" to numWinners, "waitlistCapacity" to waitlistCapacity)
            updateLotteryCopies(transaction, copies.campsiteIds, changes +
                if (saved.acceptsCoHosts) mapOf("registrationStartAt" to registrationTimestamp(start)) else emptyMap())
        }
    }

    /**
     * Checks that the lottery is undrawn and the actor may manage shared settings.
     * The edit must finish all its reads before performing any writes.
     */
    private fun editLottery(
        user: User,
        campsiteName: String,
        expectedLotteryId: String,
        edit: (Transaction, LotteryCopies, Lottery) -> Unit
    ): Task<Void> {
        if (!isValidDocumentId(campsiteName)) {
            return Tasks.forException(IllegalArgumentException("Invalid campsite ID."))
        }
        return db.runTransaction<Void> { transaction ->
            val lotteryCopies = checkNotNull(readLotteryCopies(transaction, campsiteName)) {
                "The lottery was not found or its copies are inconsistent."
            }
            val savedLottery = checkNotNull(parseLottery(lotteryCopies.primarySnapshot)) {
                "The lottery was not found."
            }
            check(savedLottery.id == expectedLotteryId) {
                "This listing has been replaced. Reopen lottery information before editing."
            }
            // Read all owner records before invoking an edit that could perform writes.
            val campsiteSnapshots = lotteryCopies.campsiteIds.map { campsiteId ->
                transaction.get(campsitesCollection.document(campsiteId))
            }
            check(campsiteSnapshots.all { it.exists() } &&
                canEditSharedSettings(user, savedLottery, campsiteSnapshots.all { canEditCampsite(user, it) })
            ) {
                "Only the lottery host or an administrator can edit these settings."
            }
            check(!savedLottery.drawn) { "The lottery has been drawn and cannot be edited." }
            edit(transaction, lotteryCopies, savedLottery)
            null
        }
    }

    /** Admins can edit any campsite; other users must match its owner ID. */
    private fun canEditCampsite(user: User, campsite: DocumentSnapshot): Boolean =
        user.deviceID.isNotBlank() && (user.userType.trim().equals("admin", ignoreCase = true) ||
            (user.userType.trim().equals("campsite owner", ignoreCase = true) && campsite.getString("ownerID") == user.deviceID))

    /** Applies the same changes to every participating campsite's lottery document. */
    private fun updateLotteryCopies(
        transaction: Transaction,
        campsiteIds: List<String>,
        changes: Map<String, Any>
    ) {
        for (campsiteId in campsiteIds) {
            transaction.update(lotteryDocument(campsiteId), changes)
        }
    }

    // Reading from Firestore

    /**
     * Reads the primary copy and verifies that every copy has the same lottery ID.
     * Returns null for missing or inconsistent copies. Schedule edits may include archived copies.
     */
    private fun readLotteryCopies(
        transaction: Transaction,
        campsiteName: String,
        expectedLotteryId: String? = null,
        includeHistory: Boolean = false
    ): LotteryCopies? {
        /** Reads a campsite's current copy, falling back to the requested archived ID when history is enabled. */
        fun readCopy(id: String): DocumentSnapshot {
            val current = transaction.get(lotteryDocument(id))
            return if (includeHistory && expectedLotteryId != null && current.getString("id") != expectedLotteryId) {
                transaction.get(historicalLotteryDocument(id, expectedLotteryId))
            } else current
        }
        val selectedSnapshot = readCopy(campsiteName)
        val lotteryId = selectedSnapshot.getString("id")
        if (lotteryId.isNullOrBlank()) return null
        if (expectedLotteryId != null && lotteryId != expectedLotteryId) return null

        // The first nonblank campsite ID identifies the primary copy.
        val storedCampsiteIds = readStringList(selectedSnapshot, "campsiteIds")
        val primaryCampsiteId = storedCampsiteIds.firstOrNull { it.isNotBlank() } ?: campsiteName
        if (!isValidDocumentId(primaryCampsiteId)) return null

        val primarySnapshot = if (primaryCampsiteId == campsiteName) {
            selectedSnapshot
        } else {
            readCopy(primaryCampsiteId)
        }
        if (primarySnapshot.getString("id") != lotteryId) return null

        val campsiteIds = participatingCampsiteIds(
            campsiteName, readStringList(primarySnapshot, "campsiteIds") + primaryCampsiteId
        )
        if (campsiteIds.any { !isValidDocumentId(it) }) return null

        for (campsiteId in campsiteIds) {
            val copySnapshot = when (campsiteId) {
                campsiteName -> selectedSnapshot
                primaryCampsiteId -> primarySnapshot
                else -> readCopy(campsiteId)
            }
            if (copySnapshot.getString("id") != lotteryId) return null
        }

        return LotteryCopies(primarySnapshot, campsiteIds)
    }

    /**
     * Parses a lottery, or returns null for a missing document. Absent optional fields
     * default to one winner, unlimited capacity, empty lists, and an undrawn lottery.
     * Missing or malformed registration dates throw an exception.
     */
    internal fun parseLottery(snapshot: DocumentSnapshot): Lottery? {
        if (!snapshot.exists()) return null

        val period = Registration(
            registrationStart = readRegistrationDate(snapshot, "registrationStart"),
            registrationEnd = readRegistrationDate(snapshot, "registrationEnd")
        )
        return Lottery(
            id = snapshot.getString("id").orEmpty(),
            ownerId = snapshot.getString("ownerId").orEmpty(),
            createdById = snapshot.getString("createdById").orEmpty(),
            campsites = readStringList(snapshot, "campsiteIds").associateWith(campsiteLookup),
            period = period,
            numWinners = snapshot.getLong("numWinners")?.toInt() ?: 1,
            waitlistCapacity = snapshot.getLong("waitlistCapacity")?.toInt() ?: 0,
            waitlist = readStringList(snapshot, "waitlist").associateWith(userLookup),
            winners = readStringList(snapshot, "winners"),
            drawn = snapshot.getBoolean("drawn") ?: false,
            acceptsCoHosts = snapshot.getBoolean("acceptsCoHosts") ?: false,
            coHostedCampsiteIds = readStringList(snapshot, "coHostedCampsiteIds"),
            allowsCustomCoHostPeriods = snapshot.getBoolean("allowsCustomCoHostPeriods") ?: false,
            bookingSchedule = com.example.myapplication.features.lottery.BookingScheduleReference(
                snapshot.getString("bookingScheduleId") ?: snapshot.getString("id").orEmpty())
        )
    }

    /** Reads a required ISO date, throwing if it is missing or malformed. */
    private fun readRegistrationDate(snapshot: DocumentSnapshot, field: String): LocalDateTime {
        val dateText = requireNotNull(snapshot.getString(field)) { "Missing $field" }
        return LocalDateTime.parse(dateText)
    }

    /** Reads string values only; missing fields or fields of other types become empty lists. */
    private fun readStringList(snapshot: DocumentSnapshot, field: String): List<String> {
        val values = snapshot.get(field) as? List<*> ?: return emptyList()
        return values.filterIsInstance<String>()
    }

    /** Keeps unknown legacy entries intact when updating a user's joined lotteries. */
    private fun readJoinedLotteries(userSnapshot: DocumentSnapshot): List<Any> =
        (userSnapshot.get("joinedLotteries") as? List<*>).orEmpty().filterNotNull()

    // Small helpers

    /** Includes the selected campsite, preserving stored order while removing blanks and duplicates. */
    private fun participatingCampsiteIds(campsiteName: String, campsiteIds: List<String>): List<String> =
        (campsiteIds + campsiteName).filter { it.isNotBlank() }.distinct()

    /** Repository IDs must contain a nonwhitespace character and cannot include a path separator. */
    private fun isValidDocumentId(value: String): Boolean = value.isNotBlank() && '/' !in value

    /**
     * Accepts raw edit-form values, validates them in the repository, and updates the
     * existing listing. The transaction rechecks current records before writing.
     * Screens do not parse inputs or construct replacement lottery models.
     * @return A failed task for invalid details, unavailable data, or a rejected save.
     */
    fun updateLotteryFromInput(
        user: User?, lottery: Lottery?, campsites: Map<String, Campsite>,
        registrationStartInput: String, registrationEndInput: String,
        numWinnersInput: String, waitlistCapacityInput: String,
        bookingSchedule: BookingSchedule<Lottery>?
    ): Task<Void> {
        val details = validatedListingInputs(user, lottery, campsites, registrationStartInput,
            registrationEndInput, numWinnersInput, waitlistCapacityInput, bookingSchedule)
            .getOrElse { return Tasks.forException(IllegalArgumentException(it.message, it)) }
        val saved = checkNotNull(lottery)
        return updateLottery(
            checkNotNull(user), saved.campsiteIds.first(),
            Registration(details.registrationStart, details.registrationEnd),
            details.numWinners, details.waitlistCapacity, expectedLotteryId = saved.id
        )
    }

    companion object {
        /** Matches the number of campsite ownership checks supported by the waitlist rules. */
        const val MAX_CO_HOSTED_LOTTERY_CAMPSITES = 8

        /**
         * Checks whether a role allows access to waitlist actions.
         *
         * @param userType Profile role. The check trims whitespace and ignores case.
         * @return True for entrants, campsite owners, and admins. Joining also checks lottery ownership.
         */
        internal fun canEnterLottery(userType: String): Boolean =
            userType.trim().lowercase() in setOf("entrant", "campsite owner", "admin")

        /**
         * Checks if an entrant ID may join the waitlist for this lottery.
         *
         * The lottery must be undrawn, open for registration, and below capacity when a
         * limit is set. Creators, owners, winners, and existing members cannot join.
         *
         * @param lottery Lottery whose registration period and waitlist are checked.
         * @param entrantId Device ID of the user requesting a spot.
         * @param campsiteOwnerIds Owners of the participating campsites. The campsite details route uses loaded
         * campsite data, and the join transaction reads ownership from Firestore.
         * @param now Current Alberta time used for registration boundaries.
         */
        fun canJoinWaitlist(
            lottery: Lottery,
            entrantId: String,
            campsiteOwnerIds: Collection<String> = lottery.campsites.values.mapNotNull { it?.ownerID },
            now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
        ): Boolean = entrantId.isNotBlank() && '/' !in entrantId &&
            entrantId != lottery.createdById && entrantId != lottery.ownerId &&
            entrantId !in campsiteOwnerIds && !lottery.drawn &&
            lottery.period.registrationIsOpen(now) &&
            entrantId !in lottery.waitlist && entrantId !in lottery.winners &&
            (lottery.waitlistCapacity <= 0 || lottery.waitlist.size < lottery.waitlistCapacity)
        /** The host manages a shared listing. Other listings use their existing campsite ownership check. */
        fun canEditLotteryListing(user: User?, lottery: Lottery, campsites: Map<String, Campsite>): Boolean {
            if (user == null || lottery.drawn || lottery.campsiteIds.isEmpty()) return false
            return canEditSharedSettings(user, lottery,
                lottery.campsiteIds.all { campsites[it]?.ownerID == user.deviceID })
        }

        private fun canEditSharedSettings(user: User, lottery: Lottery, ownsEveryCampsite: Boolean): Boolean {
            if (user.deviceID.isBlank()) return false
            return when (user.userType.trim().lowercase()) {
                "admin" -> true
                "campsite owner" -> if (lottery.acceptsCoHosts) user.deviceID == lottery.hostId
                    else ownsEveryCampsite
                else -> false
            }
        }

        /**
         * Checks whether the user can leave an undrawn lottery's waitlist.
         * A member can still leave after registration closes.
         *
         * @param user Profile requesting removal from the waitlist, if signed in.
         * @param lottery Lottery whose draw state and membership are checked.
         */
        fun canLeaveLotteryWaitlist(user: User?, lottery: Lottery): Boolean =
            user != null && user.deviceID.isNotBlank() &&
                canEnterLottery(user.userType) &&
                !lottery.drawn && user.deviceID in lottery.waitlist

        /** Whether a profile may view entrant details for this lottery. */
        fun canViewLotteryWaitlist(user: User?, lottery: Lottery, campsites: Map<String, Campsite>): Boolean {
            if (user == null) return false
            return when (user.userType.trim().lowercase()) {
                "admin" -> true
                "campsite owner" -> lottery.ownerId == user.deviceID ||
                    lottery.campsiteIds.any { campsites[it]?.ownerID == user.deviceID }
                else -> false
            }
        }

        /**
         * Selects the matching undrawn lottery with the latest registration start.
         *
         * @param campsite Campsite whose associated lotteries are considered.
         * @return Selected lottery, or null when there is no matching undrawn lottery.
         */
        fun currentCampsiteLottery(campsite: Campsite): Lottery? = campsite.lotteryCollection.orEmpty()
            .filter { campsite.name in it.campsiteIds && !it.drawn }
            .maxByOrNull { it.period.registrationStart }

        /**
         * Validates raw listing inputs without writes. Returns the first error, or null.
         * Used by the edit action and tests; all parsing and business checks live here.
         * @param bookingSchedule Required default and per-campsite stay windows.
         * @param now Alberta time used to reject registration ends in the past.
         */
        fun validateLotteryListingInputs(
            user: User?, lottery: Lottery?, campsites: Map<String, Campsite>,
            registrationStartInput: String, registrationEndInput: String,
            numWinnersInput: String, waitlistCapacityInput: String,
            bookingSchedule: BookingSchedule<Lottery>?,
            now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
        ): String? = validatedListingInputs(
            user, lottery, campsites, registrationStartInput, registrationEndInput,
            numWinnersInput, waitlistCapacityInput, bookingSchedule, now
        ).exceptionOrNull()?.message

        /**
         * Parses the edit form, checks the user's edit permission and validates the values against the
         * loaded campsites and booking schedule. A failed result carries the message shown by the form.
         */
        private fun validatedListingInputs(
            user: User?, lottery: Lottery?, campsites: Map<String, Campsite>,
            registrationStartInput: String, registrationEndInput: String,
            numWinnersInput: String, waitlistCapacityInput: String,
            bookingSchedule: BookingSchedule<Lottery>?,
            now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
        ): Result<ListingDetails> = runCatching {
            require(lottery != null && canEditLotteryListing(user, lottery, campsites)) {
                "This lottery is unavailable, already drawn, or you do not have permission to edit it."
            }
            val start = parseListingDate(registrationStartInput, "Please select a valid registration start.")
            val end = parseListingDate(registrationEndInput, "Please select a valid registration end.")
            val winners = requireNotNull(numWinnersInput.trim().toIntOrNull()) { "Enter a whole number of winners." }
            val capacity = requireNotNull(waitlistCapacityInput.trim().toIntOrNull()) { "Enter a whole number for waitlist capacity." }
            requireNotNull(bookingSchedule) { "The booking schedule is missing or invalid." }
            val error = validateLotteryListingDetails(
                lottery, campsites.mapValues { it.value.occupancy }, bookingSchedule, start, end, winners, capacity, now
            )
            if (error != null) throw IllegalArgumentException(error)
            ListingDetails(start, end, winners, capacity)
        }

        /** Parses a date and time from the edit form and attaches the field's error message to an invalid value. */
        private fun parseListingDate(input: String, message: String): LocalDateTime =
            try {
                LocalDateTime.parse(input.trim())
            } catch (error: DateTimeParseException) {
                throw IllegalArgumentException(message, error)
            }

        /** Validates the transaction's authoritative values before any listing write. */
        private fun validateLotteryListingDetails(
            lottery: Lottery, occupancyByCampsite: Map<String, Int>, bookingSchedule: BookingSchedule<Lottery>,
            registrationStart: LocalDateTime, registrationEnd: LocalDateTime,
            numWinners: Int, waitlistCapacity: Int,
            now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
        ): String? = when {
            lottery.drawn -> "A drawn lottery cannot be edited."
            lottery.campsiteIds.isEmpty() -> "The lottery has no available campsites."
            numWinners < 1 -> "Number of winners must be at least 1."
            waitlistCapacity < 0 -> "Waitlist capacity must be 0 or greater."
            !registrationEnd.isAfter(registrationStart) -> "Registration must end after it starts."
            !registrationEnd.isAfter(now) -> "Registration must end in the future."
            waitlistCapacity > 0 && waitlistCapacity < lottery.waitlist.size -> "Capacity cannot be less than the current waitlist."
            lottery.campsiteIds.any { it !in occupancyByCampsite } -> "A participating campsite is no longer available."
            lottery.campsiteIds.any { numWinners > occupancyByCampsite.getValue(it) } -> "Number of winners exceeds a participating campsite's occupancy."
            else -> bookingSchedule.registrationEndError(registrationEnd, lottery.campsiteIds)
        }
    }
}
