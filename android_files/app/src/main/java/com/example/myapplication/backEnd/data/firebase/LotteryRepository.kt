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
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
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
 * Lottery listings are stored at `campsites/{campsiteName}/lottery/current`. A lottery that
 * covers several campsites is stored once per campsite, and every copy is kept in sync
 * by doing all changes inside Firestore transactions.
 * Completed copies move to `lottery/history_{lotteryId}` when the current copy is replaced.
 * The collection-group listener loads both current and historical records.
 *
 * The application connects the repository to campsite and profile lookups. [snapshots] is the
 * shared index used by listing routes and the activity's foreground draw loop.
 *
 * @param db Firestore used by the listener and transactions.
 * @param campsiteLookup Resolves a campsite ID using the current campsite index.
 * @param userLookup Resolves a waitlist member using the current profile index.
 * @param clock Clock used for waitlist joins, draw timing, and occupancy checks.
 * @param drawRandom Random source used to select winners from valid entrant IDs.
 * @param sessionProfileId Active profile ID used to authorize admin booking-window overrides.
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
    /** Current lottery index, readiness, and most recent listener or decoding error. */
    val snapshots = currentSnapshot.asStateFlow()

    /** Latest resolved lotteries by draw ID, including current and historical records. */
    val allLotteries: Map<String, Lottery> get() = snapshots.value.allLotteries
    /** Whether the collection listener has published a decoded index. */
    val lotteriesLoaded: Boolean get() = snapshots.value.lotteriesLoaded
    /** Last failed listener or document read, if any. Earlier valid records may still be available. */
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

    /** Publishes an error alongside the retained index and notifies derived campsite observers. */
    private fun reportListenerError(error: Exception) {
        currentSnapshot.update { previous ->
            Snapshot(previous.allLotteries, previous.lotteriesLoaded, error, previous.currentCampsitesByLottery)
        }
        collectionListeners.forEach { it() }
    }

    /**
     * Resolves existing campsite and waitlist IDs against the latest listener-backed lookups.
     * The application calls this after a profile or campsite index changes. Observers are
     * notified only when the resolved references change.
     */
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

    /**
     * Finds the next eligible current draw or stale flag repair using the local index.
     *
     * @param activeCampsiteIds Campsites whose current documents are flagged as being in a lottery.
     * @return The delay in milliseconds, `0` for immediately due work, or `null` for no candidate.
     */
    internal fun timeUntilNextDrawMillis(activeCampsiteIds: Set<String>): Long? {
        val now = LocalDateTime.now(clock)
        val snapshot = snapshots.value
        return snapshot.currentCampsitesByLottery.mapNotNull { (lotteryId, campsiteIds) ->
            val lottery = snapshot.allLotteries[lotteryId] ?: return@mapNotNull null
            drawCandidateDelayMillis(lottery, campsiteIds.any { it in activeCampsiteIds }, now)
        }.minOrNull()
    }

    /**
     * Starts a transaction for each due current draw or flag repair and waits for every transaction.
     * Each transaction verifies the listing again against live records.
     *
     * @return A task yielding one outcome per candidate in lottery ID order, including failures.
     */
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
     *
     * @param lotteryId Expected current draw ID.
     * @param campsiteId Participating campsite used to resolve the current listing and its copies.
     * @return The committed, repaired, or skipped outcome. Transaction failures fail the task.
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

    /**
     * Verifies that lower capacity can still accommodate configured winners of an undrawn
     * lottery and actual winners of drawn lotteries whose stay windows have not ended.
     * [CampsiteRepository] calls this before writing a capacity decrease.
     *
     * @throws IllegalStateException if required records are unreadable or the lower capacity is insufficient.
     */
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
     * and the lottery ID to the user's profile. After commit, the supplied profile also receives
     * the membership if its listener has yet to deliver it.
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

    /**
     * Checks the creation form's selected campsites, ownership, occupancy, winner count, waitlist
     * capacity, and registration dates against the current local listing index.
     *
     * @return The first validation message, or `null` when the booking step can open.
     */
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
        now: LocalDateTime = LocalDateTime.now(registrationZone)
    ): String? {
        if (!canCreateLotteries(user) || !isValidDocumentId(user.deviceID)) {
            return "Only a signed-in campsite owner or admin can create a lottery."
        }
        if (!isValidDocumentId(lotteryId)) return "Start a new lottery form before continuing."
        if (!isValidDocumentId(campsiteName)) return "Please select a valid campsite."

        val campsiteIds = listOf(campsiteName) + additionalCampsiteIds
        if (campsiteIds.any { !isValidDocumentId(it) }) return "Please select valid additional campsites."
        if (campsiteIds.distinct().size != campsiteIds.size) return "Select each campsite only once."

        for (campsiteId in campsiteIds) {
            val campsite = campsites[campsiteId] ?: return "Campsite $campsiteId is no longer available."
            if (!canManageCampsite(user, campsite)) return "You do not own campsite $campsiteId."
            if (hasActiveLottery(campsite)) return "Campsite $campsiteId is already in a lottery."
        }

        val numWinners = numWinnersInput.toIntOrNull()
        if (numWinners == null || numWinners < 1) return "Number of winners must be at least 1."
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
        return null
    }

    /**
     * Checks that the entered default stay window follows registration and includes a complete
     * midnight-to-midnight night the booking UI can offer.
     *
     * @return The first validation message, or `null` for a valid window.
     */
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
        now: LocalDateTime = LocalDateTime.now(registrationZone)
    ): String? {
        val error = validateLotteryOptions(user, campsites, campsiteName, additionalCampsiteIds, numWinnersInput,
            waitlistCapacityInput, registrationStartInput, registrationEndInput, lotteryId, now)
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
     * Creates all lottery copies and their shared booking schedule in one transaction.
     * A drawn current lottery is archived before replacement; its booking schedule is retained.
     * Rechecks ownership, occupancy, availability, and booking conflicts against Firestore.
     * No existing lottery or schedule is replaced when a check or write fails.
     *
     * [bookingStart] and [bookingEnd] define the default stay window for every campsite.
     * [campsitePeriods] contains optional overrides, not the complete list of periods.
     * A campsite without an override uses the default. A requested registration start in the
     * past advances to the transaction's current time.
     *
     * @param user Signed-in campsite owner or administrator creating the draw.
     * @param lotteryId New draw ID, also used for the shared schedule document.
     * @param campsiteIds Ordered participating campsite IDs. The first ID denotes the primary copy.
     * @param period Requested registration window in Alberta local time.
     * @param numWinners Winner count, limited by the occupancy of every selected campsite.
     * @param waitlistCapacity Maximum waitlist size, or zero for unlimited capacity.
     * @return A task that completes when the linked records commit and fails for invalid or stale data.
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
        campsitePeriods: Map<String, Booking> = emptyMap()
    ): Task<Void> {
        val selectedCampsiteIds = campsiteIds.toList()
        val selectedPeriods = campsitePeriods.toMap()
        val lottery = Lottery(id = lotteryId, campsites = selectedCampsiteIds.associateWith(campsiteLookup),
            period = Registration(period.registrationStart, period.registrationEnd), numWinners = numWinners,
            waitlistCapacity = waitlistCapacity,
            createdById = user.deviceID,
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
            val campsiteSnapshots = selectedCampsiteIds.associateWith { campsiteId ->
                transaction.get(campsitesCollection.document(campsiteId))
            }
            val existingLotterySnapshots = selectedCampsiteIds.map { campsiteId ->
                transaction.get(lotteryDocument(campsiteId))
            }
            check(!transaction.get(scheduleDocument).exists()) {
                "A booking schedule already exists for this lottery."
            }
            // A start reached while filling in the form means registration opens on creation.
            val registrationStart = maxOf(
                requestedStart,
                LocalDateTime.now(registrationZone)
            )
            check(requestedEnd.isAfter(registrationStart)) {
                "Registration must end in the future."
            }
            for ((campsiteId, campsiteSnapshot) in campsiteSnapshots) {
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

            checkBookingConflicts(transaction, selectedCampsiteIds, lotteryId, bookingStart, bookingEnd, selectedPeriods)

            val primaryCampsite = checkNotNull(campsiteSnapshots[selectedCampsiteIds.first()])
            val ownerId = primaryCampsite.getString("ownerID").orEmpty()
            check(isValidDocumentId(ownerId)) { "The primary campsite needs a valid owner." }
            val lotteryData = creationFields + mapOf(
                "ownerId" to ownerId, "registrationStart" to registrationStart.toString()
            )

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
            transaction.set(scheduleDocument, scheduleFields + ("ownerId" to ownerId))
            null
        }
    }

    /**
     * Changes stay windows and keeps existing bookings and draw results. Owners must manage
     * every participating campsite and preserve stays that fit within their old windows. A
     * verified session admin may bypass the registration, full-night, and overlap restrictions.
     *
     * @param campsiteName Participating campsite used to locate the draw.
     * @param bookingStart Start of the replacement default window.
     * @param bookingEnd End of the replacement default window.
     * @param campsitePeriods Replacement overrides keyed by participating campsite ID.
     * @param lotteryId Selected current or historical draw ID, or `null` to use the current draw.
     * @return Task with the rebuilt schedule after commit. A validation or write failure fails the task.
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
            val saved = checkNotNull(BookingScheduleRepository.fromSnapshot(transaction.get(document))) { "The booking schedule is missing or invalid." }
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
            saved.getBookings().forEach { booking ->
                if (!admin && saved.periodFor(booking.campsiteId).contains(booking.startDate, booking.endDate)) {
                    check(updated.periodFor(booking.campsiteId).contains(booking.startDate, booking.endDate)) { "The new period excludes an existing reservation at ${booking.campsiteId}." }
                }
                updated.restoreBooking(booking)
            }
            if (!admin) checkBookingConflicts(transaction, copies.campsiteIds, lottery.id, bookingStart, bookingEnd, periods)
            transaction.set(document, BookingScheduleRepository.toMap(updated))
            // Creation reads these parents too, so concurrent period edits and creations retry safely.
            copies.campsiteIds.forEach { id ->
                transaction.update(campsitesCollection.document(id), "bookingScheduleUpdatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
            }
            updated
        }
    }

    /**
     * Finds other schedules that list the selected campsites, rereads them in the transaction,
     * and checks the proposed effective window against other windows for each campsite.
     *
     * @throws IllegalStateException if a related schedule is unreadable or the windows overlap.
     */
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
        val closingTime = lottery.period.registrationEnd.atZone(registrationZone).toInstant()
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
            "registrationEndAt" to Timestamp(closingTime.epochSecond, closingTime.nano)
        )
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
            val closing = end.atZone(registrationZone).toInstant()
            updateLotteryCopies(transaction, copies.campsiteIds, mapOf("registrationStart" to start.toString(),
                "registrationEnd" to end.toString(), "registrationEndAt" to Timestamp(closing.epochSecond, closing.nano),
                "numWinners" to numWinners, "waitlistCapacity" to waitlistCapacity))
        }
    }

    /**
     * Checks matching lottery IDs, ownership of every campsite (unless admin),
     * and that the lottery is undrawn before invoking [edit].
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
            check(campsiteSnapshots.all { it.exists() && canEditCampsite(user, it) }) {
                "Only an admin or an owner of every participating campsite can edit this lottery."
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
     *
     * @throws IllegalArgumentException if a required registration date is missing.
     * @throws DateTimeParseException if a registration date contains malformed ISO text.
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

    /** Provides lottery permission and validation checks shared by routes, forms, and transactions. */
    companion object {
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
        /** Owners must own every participating campsite; admins may edit undrawn listings. */
        fun canEditLotteryListing(user: User?, lottery: Lottery, campsites: Map<String, Campsite>): Boolean {
            if (user == null || user.deviceID.isBlank() || lottery.drawn || lottery.campsiteIds.isEmpty()) return false
            return when (user.userType.trim().lowercase()) {
                "admin" -> true
                "campsite owner" -> lottery.campsiteIds.all { campsites[it]?.ownerID == user.deviceID }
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

        /** Allows admins and owners of the draw or any participating campsite to view entrant details. */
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

        /**
         * Checks registration timing, waitlist size, campsite occupancy, and schedule windows.
         * Both the edit form and the write transaction use these business rules.
         *
         * @return The first validation message, or `null` when the proposed listing is valid.
         */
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
