package com.example.myapplication.frontEnd.viewcontroller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.campsite.AddressGeocoder
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.campsite.normalizeCampsiteTags
import com.example.myapplication.features.feedback.Rating
import com.example.myapplication.features.feedback.Review
import com.example.myapplication.features.lottery.JoinWaitlistResult
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteFeedbackState
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.tasks.await

/**
 * Supplies campsite screen data and handles the actions sent by [CampsiteRoute].
 * It reads the current repository snapshots, checks permissions and input, and sends
 * validated data to the repositories. The repositories enforce their write rules in Firestore.
 */
internal class CampsiteController(
    private val campsiteRepository: CampsiteRepository,
    private val geocoder: AddressGeocoder,
    private val lotteryRepository: LotteryRepository? = null,
    private val feedbackRepository: FeedbackRepository? = null,
    private val findUser: (String) -> User? = { null }
) {
    /** Observable campsite data and availability catalog for the current flow. */
    val snapshots get() = campsiteRepository.snapshots
    /** Observable lottery data, when waitlist operations are configured for this flow. */
    val lotterySnapshots get() = lotteryRepository?.snapshots

    /**
     * Catalog state supplied to a public or owned list.
     *
     * @property campsites Visible records keyed by Firestore campsite ID.
     * @property bookingSchedules Shared availability catalog used by date filters.
     */
    data class ListState(
        val campsites: Map<String, Campsite>,
        val bookingSchedules: BookingScheduleRepository.Catalog
    )

    /**
     * Combines the campsite selection, waitlist presentation, and editing access for the route.
     *
     * @property campsite Selected record, or null when the snapshot does not contain the route ID.
     * @property waitlist Waitlist presentation for the viewer, if they are eligible to enter lotteries.
     * @property canEdit Whether to show campsite management controls.
     */
    data class DetailsState(
        val campsite: Campsite?,
        val waitlist: CampsiteWaitlistState?,
        val canEdit: Boolean
    )

    /**
     * Search starts with all campsites. The owned list looks up each ID in the user's
     * [User.campsiteIds] and skips any campsite that is missing or now has another owner.
     */
    fun listState(snapshot: CampsiteRepository.Snapshot, user: User?, ownedOnly: Boolean): ListState =
        ListState(visibleCampsites(snapshot.campsitesMap, user, ownedOnly), snapshot.bookingSchedules)

    /** Resolves the owner index against the catalog and skips stale IDs or records with another owner. */
    private fun visibleCampsites(
        campsites: Map<String, Campsite>,
        user: User?,
        ownedOnly: Boolean
    ): Map<String, Campsite> {
        if (!ownedOnly) return campsites
        if (user == null) return emptyMap()

        return buildMap {
            for (id in user.campsiteIds) {
                val campsite = campsites[id] ?: continue
                if (isOwner(campsite, user)) put(id, campsite)
            }
        }
    }

    /**
     * Builds the details state from the current catalog and lottery listener status.
     *
     * @param name The campsite name used as the Firestore document ID.
     * @param lotterySnapshot Optional listener state for distinguishing loading and refresh failures.
     * @return Display data for the details screen, including whether it can offer editing.
     */
    fun detailsState(
        snapshot: CampsiteRepository.Snapshot,
        lotterySnapshot: LotteryRepository.Snapshot?,
        name: String,
        user: User?
    ): DetailsState {
        val campsite = snapshot.campsitesMap[name]
        return DetailsState(campsite, waitlistState(campsite, user, lotterySnapshot), canManageCampsite(campsite, user))
    }

    /** Requests a fresh availability catalog after a load failure. */
    fun retryBookingSchedules() = campsiteRepository.retryBookingSchedules()

    /** Looks up the selected campsite by its name, which is also its document ID. */
    fun findCampsite(name: String): Campsite? = campsiteRepository.findCampsite(name)

    /** Supplies the current undrawn lottery summary for a campsite row. */
    fun currentLottery(campsite: Campsite): Lottery? = LotteryRepository.currentCampsiteLottery(campsite)

    /** Campsite owners and admins may register a new site. */
    fun canRegister(user: User?): Boolean = user?.userType == "campsite owner" || user?.userType == "admin"

    /** Compares the campsite owner ID with the current application profile ID. */
    private fun isOwner(campsite: Campsite?, user: User?): Boolean =
        campsite != null && user != null && campsite.ownerID == user.deviceID

    /** Accepts the admin role after trimming whitespace and ignoring case. */
    private fun isAdmin(user: User?): Boolean =
        user?.userType?.trim().equals("admin", ignoreCase = true)

    /** Shows management actions for an existing campsite to admins and its campsite owner. */
    fun canManageCampsite(campsite: Campsite?, user: User?): Boolean =
        campsite != null && (isAdmin(user) ||
            (user?.userType?.trim().equals("campsite owner", ignoreCase = true) && isOwner(campsite, user)))

    /** Loads the latest record for a user who can edit it. */
    fun editableCampsite(name: String, user: User?): Campsite? =
        findCampsite(name)?.takeIf { canManageCampsite(it, user) }

    /** Submits an encoded photo update only if the current record still permits editing. */
    fun updatePhoto(name: String, user: User?, photo: String) {
        if (editableCampsite(name, user) != null) campsiteRepository.updateCampsitePhoto(name, photo)
    }

    /** Values entered on the registration screen. Occupancy stays text until [registerCampsite] validates it. */
    data class RegistrationDraft(
        val name: String,
        val addressNumber: String,
        val streetName: String,
        val city: String,
        val province: String,
        val description: String,
        val occupancy: String,
        val tags: List<String>,
        val policies: String,
        val photo: String
    )

    /**
     * Validates the registering profile and draft, then resolves the street address.
     *
     * The repository creates the campsite and records its ID on the owner's profile in one
     * transaction. This function suspends until the write completes so the flow can close on success.
     *
     * @throws IllegalArgumentException If the role, fields, occupancy, campsite name, or address is invalid.
     */
    suspend fun registerCampsite(user: User?, draft: RegistrationDraft) {
        require(user != null && canRegister(user)) { "Only campsite owners can register a campsite" }
        val name = draft.name.trim()
        val description = draft.description.trim()
        require(name.isNotEmpty() && draft.addressNumber.isNotBlank() && draft.streetName.isNotBlank() &&
                draft.city.isNotBlank() && draft.province.isNotBlank() && description.isNotEmpty()) {
            "Fill in the name, address, city, province and description"
        }
        require('/' !in name) { "The name cannot contain a /" }
        val occupancy = positiveOccupancy(draft.occupancy)
        require(!campsiteRepository.campsiteExists(name)) { "A campsite with that name already exists" }

        val address = "${draft.addressNumber.trim()} ${draft.streetName.trim()}, ${draft.city.trim()}, ${draft.province.trim()}"
        val coordinates = requireNotNull(geocoder.findCoordinates(address)) {
            "Could not find that address. Enter a full street address, e.g. 20922 62 Ave NW"
        }
        val campsite = Campsite(
            name = name,
            location = CampsiteLocation(address).withCoordinates(coordinates),
            description = description,
            occupancy = occupancy,
            photo = draft.photo,
            tags = normalizeCampsiteTags(draft.tags),
            termsAndConditions = draft.policies.trim(),
            ownerID = user.deviceID
        )
        campsiteRepository.addCampsite(campsite).await()
    }

    /**
     * Validates editor fields and waits for the updated details to be saved.
     *
     * Changing the address requires geocoding and a second access check before submitting the
     * edit. Keeping the same address reuses the stored location.
     *
     * @param campsiteName Document ID of the campsite being edited.
     * @param occupancy Raw input that must parse as a positive whole number.
     * @param tags User-supplied tags, normalized before persistence.
     * @throws IllegalArgumentException If editing is denied or the details or address are invalid.
     */
    suspend fun saveCampsiteEdits(
        campsiteName: String,
        user: User?,
        address: String,
        description: String,
        occupancy: String,
        tags: List<String>,
        policies: String
    ) {
        val accessError = "You don't have access to edit this campsite."
        val campsite = requireNotNull(editableCampsite(campsiteName, user)) { accessError }
        val newAddress = address.trim()
        val newDescription = description.trim()
        require(newAddress.isNotEmpty() && newDescription.isNotEmpty()) { "Fill in the address and description" }
        val newOccupancy = positiveOccupancy(occupancy)
        val currentLocation = campsite.location
        val location = if (currentLocation != null && newAddress == currentLocation.address) {
            currentLocation
        } else {
            val coordinates = requireNotNull(geocoder.findCoordinates(newAddress)) { "Could not find that address" }
            requireNotNull(editableCampsite(campsiteName, user)) { accessError }
            CampsiteLocation(newAddress).withCoordinates(coordinates)
        }
        campsiteRepository.updateCampsiteDetails(
            campsiteName = campsiteName,
            location = location,
            description = newDescription,
            occupancy = newOccupancy,
            tags = normalizeCampsiteTags(tags),
            termsAndConditions = policies.trim()
        ).await()
    }

    /**
     * Parses the shared occupancy input of both campsite forms.
     *
     * @throws IllegalArgumentException If [text] does not contain a positive whole number.
     */
    private fun positiveOccupancy(text: String): Int {
        val occupancy = text.trim().toIntOrNull()
        require(occupancy != null && occupancy > 0) { "Maximum occupancy must be a positive number" }
        return occupancy
    }

    /** Tracks the current write and its confirmed membership until the listener catches up. */
    private var waitlistOperation by mutableStateOf<WaitlistOperation?>(null)

    /**
     * Supplies the waitlist section for a signed-in profile viewing [campsite].
     * The displayed lottery ID travels with the button so a tap always identifies the listing
     * the user actually saw. A missing lottery can mean loading, a load failure or no listing.
     */
    fun waitlistState(
        campsite: Campsite?,
        user: User?,
        lotterySnapshot: LotteryRepository.Snapshot? = null
    ): CampsiteWaitlistState? {
        if (user == null || !LotteryRepository.canEnterLottery(user.userType)) return null

        val lottery = displayedLottery(campsite)
        val operation = waitlistOperation
        val listingOperation = operation?.takeIf { it.lotteryId == lottery?.id }
        val committedMembership = listingOperation?.committedMembership
        val listenerHasMember = lottery != null && user.deviceID in lottery.waitlist
        val awaitingListener = committedMembership != null && committedMembership != listenerHasMember
        val refreshFailed = if (lotterySnapshot != null) lotterySnapshot.listenerError != null
            else lotteryRepository?.listenerError != null
        val loaded = lotterySnapshot?.lotteriesLoaded ?: lotteryRepository?.lotteriesLoaded
        val canChangeMembership = lotteryRepository != null && user.deviceID.isNotBlank()
        val status = when {
            refreshFailed && lottery == null -> CampsiteWaitlistStatus.LOAD_FAILED
            loaded == false -> CampsiteWaitlistStatus.LOADING
            lottery == null -> CampsiteWaitlistStatus.UNAVAILABLE
            lottery.drawn -> CampsiteWaitlistStatus.DRAWN
            committedMembership ?: listenerHasMember -> CampsiteWaitlistStatus.JOINED
            else -> joinStatus(lottery, user.deviceID)
        }
        return CampsiteWaitlistState(
            lotteryId = lottery?.id,
            status = status,
            canChangeMembership = canChangeMembership,
            actionEnabled = canChangeMembership && operation?.pending == null && !awaitingListener,
            pending = operation?.pending,
            refreshFailed = refreshFailed && lottery != null,
            joinResult = listingOperation?.joinResult
                ?: operation?.joinResult?.takeIf { it == JoinWaitlistResult.LISTING_CHANGED },
            leaveResult = listingOperation?.leaveResult
        )
    }

    /**
     * Handles Join or Leave from a details button. Rechecks the selected listing and the
     * user's eligibility, then sends the campsite name, user and displayed lottery ID to
     * [LotteryRepository.joinLotteryWaitlist] or [LotteryRepository.leaveLotteryWaitlist].
     * The repository checks the persisted records again when it performs the transaction.
     */
    fun changeWaitlist(
        action: CampsiteWaitlistAction,
        campsiteName: String,
        user: User?,
        displayedLotteryId: String?
    ) {
        val repository = lotteryRepository ?: return
        if (user == null || displayedLotteryId == null || waitlistOperation?.pending != null) return

        val current = waitlistState(findCampsite(campsiteName), user) ?: return
        if (current.lotteryId != displayedLotteryId) {
            if (action == CampsiteWaitlistAction.JOIN) {
                waitlistOperation = WaitlistOperation(displayedLotteryId, joinResult = JoinWaitlistResult.LISTING_CHANGED)
            }
            return
        }
        if (!current.actionEnabled || current.status != action.requiredStatus) return

        val request = WaitlistOperation(displayedLotteryId, pending = action)
        waitlistOperation = request
        when (action) {
            CampsiteWaitlistAction.JOIN -> repository.joinLotteryWaitlist(campsiteName, user, displayedLotteryId) { result ->
                if (waitlistOperation === request) {
                    waitlistOperation = WaitlistOperation(
                        displayedLotteryId,
                        committedMembership = if (result == JoinWaitlistResult.JOINED) true else null,
                        joinResult = result
                    )
                }
            }
            CampsiteWaitlistAction.LEAVE -> repository.leaveLotteryWaitlist(campsiteName, user, displayedLotteryId) { success ->
                if (waitlistOperation === request) {
                    waitlistOperation = WaitlistOperation(
                        displayedLotteryId,
                        committedMembership = if (success) false else null,
                        leaveResult = success
                    )
                }
            }
        }
    }

    /**
     * Returns membership decisions to the Firestore listener once it agrees with a successful
     * write. Until then [waitlistState] shows the confirmed result and holds the next tap.
     */
    fun reconcileWaitlist(campsite: Campsite?, user: User?) {
        val operation = waitlistOperation ?: return
        val membership = operation.committedMembership ?: return
        val lottery = displayedLottery(campsite) ?: return
        if (user != null && lottery.id == operation.lotteryId && (user.deviceID in lottery.waitlist) == membership) {
            waitlistOperation = operation.copy(committedMembership = null)
        }
    }

    /** Discards this details visit's button result and detaches any outstanding write callback. */
    fun clearWaitlist() {
        waitlistOperation = null
    }

    /** Chooses the most recent matching undrawn lottery, or the latest draw to explain that entry has ended. */
    private fun displayedLottery(campsite: Campsite?): Lottery? {
        if (campsite == null) return null
        return LotteryRepository.currentCampsiteLottery(campsite)
            ?: campsite.lotteryCollection.filter { campsite.name in it.campsiteIds }
                .maxByOrNull { it.period.registrationStart }
    }

    /** Checks all participating owners and registration rules, then supplies the reason the Join button is unavailable. */
    private fun joinStatus(lottery: Lottery, userId: String): CampsiteWaitlistStatus {
        val now = LocalDateTime.now(AlbertaTime.zone)
        // After a successful leave the listener may still count the entrant against capacity.
        val availableLottery = if (userId in lottery.waitlist) lottery.copy(waitlist = lottery.waitlist - userId) else lottery
        val ownerIds = lottery.campsiteIds.mapNotNull { findCampsite(it)?.ownerID }
        return when {
            LotteryRepository.canJoinWaitlist(availableLottery, userId, ownerIds, now) -> CampsiteWaitlistStatus.OPEN
            now.isBefore(lottery.period.registrationStart) -> CampsiteWaitlistStatus.NOT_OPEN
            !lottery.period.registrationIsOpen(now) -> CampsiteWaitlistStatus.CLOSED
            availableLottery.waitlistCapacity > 0 && availableLottery.waitlist.size >= availableLottery.waitlistCapacity ->
                CampsiteWaitlistStatus.FULL
            else -> CampsiteWaitlistStatus.INELIGIBLE
        }
    }

    /** Whether the details screen can show live reviews and ratings. */
    internal val hasFeedback: Boolean get() = feedbackRepository != null

    /** Opens the feedback section for one campsite and viewer when feedback is available. */
    internal fun feedbackFor(campsiteName: String, user: User?): Feedback? =
        feedbackRepository?.let { Feedback(campsiteName, user, it) }

    /**
     * Connects the ratings and reviews on one details screen to [FeedbackRepository].
     * The campsite name is the Firestore campsite ID. The viewer's device ID identifies their
     * own feedback, while [findUser] resolves the public display names of other authors.
     */
    internal inner class Feedback(
        private val campsiteName: String,
        private val user: User?,
        private val repository: FeedbackRepository
    ) {
        private var reviews by mutableStateOf(emptyList<Review>())
        private var ratings by mutableStateOf(emptyList<Rating>())
        private var message by mutableStateOf<CampsiteFeedbackState.Message?>(null)
        private var submitting by mutableStateOf(false)
        /** Separates a pending check-in lookup from a successful empty result or a listener failure. */
        private var checkInResult by mutableStateOf<Result<LocalDateTime?>?>(null)
        /** Guards late Firestore callbacks after the feedback section has disposed its listeners. */
        private var active = false

        /** Eligible reservation check-in in Alberta local time, when the listener has resolved one. */
        val checkIn: LocalDateTime? get() = checkInResult?.getOrNull()

        /** A reserved stay at this campsite must have started before the viewer can post. */
        var canSubmit by mutableStateOf(false)
            private set

        /** Admins may edit and remove feedback left by other users. */
        val canModerate = isAdmin(user)

        /** The current campsite owner and admins may reply to reviews. */
        private val canReply: Boolean
            get() = canManageCampsite(findCampsite(campsiteName), user)

        /** Combines live feedback, resolved author names, and the latest viewer eligibility and result. */
        val state: CampsiteFeedbackState
            get() {
                val authorIds = reviews.flatMap { it.replies.keys + it.entrantId } + ratings.map { it.entrantId }
                val authorNames = buildMap {
                    for (id in authorIds.distinct()) {
                        val name = findUser(id)?.name?.trim()
                        if (!name.isNullOrEmpty()) put(id, name)
                    }
                }
                return CampsiteFeedbackState(
                    reviews = reviews,
                    ratings = ratings,
                    authorNames = authorNames,
                    ownRating = ratings.firstOrNull { it.entrantId == user?.deviceID },
                    ownReview = reviews.firstOrNull { it.entrantId == user?.deviceID },
                    eligibilityMessage = when {
                        user == null || canSubmit || canModerate -> null
                        checkInResult == null -> "Checking your reservation…"
                        checkInResult?.isFailure == true -> "Could not check your reservation. Reopen this screen to try again."
                        else -> checkIn?.let {
                            "Reviews open at check-in on ${it.format(reviewCheckInFormat)} Alberta time. You can post during your stay."
                        } ?: "You can rate and review a campsite during or after a confirmed stay."
                    },
                    message = message,
                    submitting = submitting
                )
            }

        /**
         * Starts the feedback listeners and observes the viewer's reservation check-in when signed in.
         *
         * @return Cleanup callback that detaches the listeners and disables updates when the section leaves composition.
         */
        fun observe(): () -> Unit {
            active = true
            val reviewListener = repository.listenToReviews(campsiteName) { if (active) reviews = it }
            val ratingListener = repository.listenToRatings(campsiteName) { if (active) ratings = it }
            val checkInListener = user?.let { viewer ->
                repository.listenForCheckIn(viewer, campsiteName) { result ->
                    if (active) {
                        checkInResult = result
                        refreshCheckIn()
                    }
                }
            }
            return {
                active = false
                reviewListener.remove()
                ratingListener.remove()
                checkInListener?.remove()
            }
        }

        /** Reevaluates posting eligibility against Alberta local time while this feedback session is active. */
        fun refreshCheckIn() {
            if (active) canSubmit = checkIn?.let { !LocalDateTime.now(AlbertaTime.zone).isBefore(it) } == true

        }



        /** Submits the viewer's stars and optional review while the latest eligibility state permits posting. */
        fun submitFeedback(stars: Int, draft: String) {
            if (!active || !canSubmit || user == null || submitting) return
            submitting = true
            message = null
            repository.submitFeedback(user, campsiteName, stars, draft) { error ->
                submitting = false
                showResult(error, "Thanks! Your feedback was saved.")
            }
        }

        /**
         * Submits an administrator edit for the selected rating or review.
         *
         * @param stars Replacement rating, or null when no stars are supplied.
         * @param onResult Receives an error message, or null when the repository saves the edit.
         */
        fun editFeedback(rating: Rating?, review: Review?, stars: Int?, text: String, onResult: (String?) -> Unit) {
            if (!active || !canModerate || user == null) {
                onResult("Only admins can edit another entrant's feedback.")
                return
            }
            repository.editFeedback(user, rating, review, stars, text) { error ->
                if (error == null) showResult(null, "Feedback updated.")
                onResult(error)
            }
        }

        /**
         * Sets or clears the signed-in viewer's like on the selected review.
         *
         * @param onResult Receives an error message, or null on success.
         */
        fun setReviewLike(reviewId: String, liked: Boolean, onResult: (String?) -> Unit) {
            if (!active || user == null) {
                onResult("Sign in to like a review.")
                return
            }
            repository.setReviewLike(user, reviewId, liked, onResult)
        }

        /**
         * Saves a review reply for the active campsite owner or an administrator.
         *
         * @param onResult Receives an error message, or null on success.
         */
        fun saveReviewReply(reviewId: String, text: String, onResult: (String?) -> Unit) {
            if (!active || user == null || !canReply) {
                onResult("Only the campsite owner or an admin can reply.")
                return
            }
            repository.saveReviewReply(user, reviewId, text, onResult)
        }

        /** Publishes a result message only while the feedback section is observing this campsite. */
        private fun showResult(error: String?, confirmation: String) {
            if (active) message = CampsiteFeedbackState.Message(error ?: confirmation, isError = error != null)
        }
    }
}

private val reviewCheckInFormat = DateTimeFormatter.ofPattern("MMM d, yyyy 'at' h:mm a")

/**
 * Drives the waitlist section of the campsite details screen. [CampsiteController.waitlistState]
 * selects one status for the displayed lottery and user. Only [OPEN] and [JOINED] display buttons.
 */
internal enum class CampsiteWaitlistStatus {
    /** The lottery listener is loading its first set of listings. */
    LOADING,
    /** The listener failed before it supplied a matching listing. */
    LOAD_FAILED,
    /** Loading finished without a lottery for this campsite. */
    UNAVAILABLE,
    /** The selected lottery has already been drawn. */
    DRAWN,
    /** The user belongs to the waitlist. They can leave an undrawn lottery even after registration closes. */
    JOINED,
    /** Registration starts in the future. */
    NOT_OPEN,
    /** The registration period has ended. */
    CLOSED,
    /** The waitlist has reached its configured capacity. */
    FULL,
    /** Another entry rule prevents joining, such as owning one of the participating campsites. */
    INELIGIBLE,
    /** The entrant can join the displayed listing. */
    OPEN
}

/**
 * The action sent when a user taps a waitlist button. [CampsiteController.changeWaitlist]
 * rechecks [requiredStatus] against the latest listing before submitting the request.
 */
internal enum class CampsiteWaitlistAction(val requiredStatus: CampsiteWaitlistStatus) {
    /** The Join Waitlist button asks to add the user to an open lottery. */
    JOIN(CampsiteWaitlistStatus.OPEN),
    /** The Leave waitlist button asks to remove the user from a lottery they have joined. */
    LEAVE(CampsiteWaitlistStatus.JOINED)
}

/**
 * Describes what the campsite details screen displays and what its button can do.
 *
 * @property lotteryId Identifies the listing the user saw when they tapped Join or Leave.
 * @property status Selects a button or an explanation of why membership cannot change.
 * @property canChangeMembership The controller has a lottery repository and an identified user.
 * @property actionEnabled The button can accept a tap with no outstanding membership change.
 * @property pending Action being submitted, used to label the button while it completes.
 * @property refreshFailed The screen is showing a previous listing after a refresh error.
 * @property joinResult Outcome of the last join, including when the displayed listing changed.
 * @property leaveResult True after a successful leave, false after failure, or null before a result.
 */
internal data class CampsiteWaitlistState(
    val lotteryId: String?,
    val status: CampsiteWaitlistStatus,
    val canChangeMembership: Boolean,
    val actionEnabled: Boolean,
    val pending: CampsiteWaitlistAction?,
    val refreshFailed: Boolean,
    val joinResult: JoinWaitlistResult?,
    val leaveResult: Boolean?
)

/**
 * Tracks a single request while its write and the lottery listener finish independently.
 * [committedMembership] is true after joining and false after leaving. The controller clears
 * it when the listener reports the same membership, keeping the result message visible.
 */
private data class WaitlistOperation(
    val lotteryId: String,
    val pending: CampsiteWaitlistAction? = null,
    val committedMembership: Boolean? = null,
    val joinResult: JoinWaitlistResult? = null,
    val leaveResult: Boolean? = null
)
