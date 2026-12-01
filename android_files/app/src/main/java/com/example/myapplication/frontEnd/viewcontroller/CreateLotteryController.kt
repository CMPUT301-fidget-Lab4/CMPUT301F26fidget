package com.example.myapplication.frontEnd.viewcontroller

import com.example.myapplication.core.datetime.AlbertaTime

import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.profile.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.time.LocalDateTime

/** Delegates validation and persistence to the repository and tracks UI completion without navigation or view code. */
class CreateLotteryController(
    private val lotteryRepository: LotteryRepository,
    private val clock: Clock = Clock.system(AlbertaTime.zone)
) {
    /**
     * State of the creation request for [lotteryId]. [isCreating] disables repeated submission.
     * Once the request finishes, the form consumes [result] to return or show the error.
     */
    data class CreationState(
        val isCreating: Boolean = false,
        val result: Result<Unit>? = null,
        val lotteryId: String? = null
    )


    /*The following models getters and setters in classes though in regards in composble functions */
    private val mutableCreationState = MutableStateFlow(CreationState())
    /** Observed by [CreateLotteryFlow] to disable controls during a write and handle completion. */
    val creationState: StateFlow<CreationState> = mutableCreationState.asStateFlow()

    /** Returns the campsite choices the repository makes available to [user] for a new lottery. */
    fun availableCampsiteNames(user: User, campsites: Map<String, Campsite>): List<String> =
        lotteryRepository.availableCampsiteNames(user, campsites)

    fun availableCoHostInviteCampsites(user: User, campsites: Map<String, Campsite>, numWinners: Int): List<String> =
        lotteryRepository.availableCoHostInviteCampsites(user, campsites, numWinners)

    /** Checks the first form step against the repository's listing rules. A null result allows the booking step to open. */
    fun validateLotteryOptions(
        user: User, campsites: Map<String, Campsite>, campsiteName: String, additionalCampsiteIds: List<String>,
        numWinnersInput: String, waitlistCapacityInput: String, registrationStartInput: String,
        registrationEndInput: String, lotteryId: String, acceptsCoHosts: Boolean = false,
        invitedCampsiteIds: List<String> = emptyList()
    ): String? = lotteryRepository.validateLotteryOptions(user, campsites, campsiteName, additionalCampsiteIds,
        numWinnersInput, waitlistCapacityInput, registrationStartInput, registrationEndInput, lotteryId,
        LocalDateTime.now(clock), acceptsCoHosts, invitedCampsiteIds)

    /**
     * Validates both steps through the repository, converts the valid form values,
     * then submits the lottery, booking policy and invitations in one repository operation.
     * Firestore listeners synchronize campsite collections after persistence.
     */
    fun controllercreationLottery(
        user: User,
        campsites: Map<String, Campsite>,
        campsiteName: String,
        additionalCampsiteIds: List<String>,
        numWinnersInput: String,
        waitlistCapacityInput: String,
        registrationStartInput: String,
        registrationEndInput: String,
        bookingStartInput: String,
        bookingEndInput: String,
        lotteryId: String,
        campsiteBookingStarts: Map<String, String>,
        campsiteBookingEnds: Map<String, String>,
        acceptsCoHosts: Boolean = false,
        invitedCampsiteIds: List<String> = emptyList(),
        allowsCustomCoHostPeriods: Boolean = false
    ) {
        if (mutableCreationState.value.isCreating) return
        val validationError = lotteryRepository.validateCreationInputs(user, campsites, campsiteName, additionalCampsiteIds, numWinnersInput,
            waitlistCapacityInput, registrationStartInput, registrationEndInput, bookingStartInput, bookingEndInput,
            lotteryId, campsiteBookingStarts, campsiteBookingEnds, LocalDateTime.now(clock), acceptsCoHosts,
            invitedCampsiteIds)
        if (validationError != null) {
            finishCreation(lotteryId, Result.failure(IllegalArgumentException(validationError)))
            return
        }
        mutableCreationState.value = CreationState(isCreating = true, lotteryId = lotteryId)
        val campsitePeriods = (campsiteBookingStarts.keys + campsiteBookingEnds.keys).associateWith { id ->
            Booking(campsiteId = id,
                startDate = LocalDateTime.parse(campsiteBookingStarts[id] ?: bookingStartInput),
                endDate = LocalDateTime.parse(campsiteBookingEnds[id] ?: bookingEndInput))
        }
        lotteryRepository.createLottery(
            user = user,
            lotteryId = lotteryId,
            campsiteIds = listOf(campsiteName) + additionalCampsiteIds,
            period = Registration(LocalDateTime.parse(registrationStartInput), LocalDateTime.parse(registrationEndInput)),
            numWinners = numWinnersInput.toInt(),
            waitlistCapacity = waitlistCapacityInput.toInt(),
            bookingStart = LocalDateTime.parse(bookingStartInput),
            bookingEnd = LocalDateTime.parse(bookingEndInput),
            campsitePeriods = campsitePeriods,
            acceptsCoHosts = acceptsCoHosts,
            invitedCampsiteIds = invitedCampsiteIds,
            allowsCustomCoHostPeriods = allowsCustomCoHostPeriods
        ).addOnSuccessListener {
            finishCreation(lotteryId, Result.success(Unit))
        }.addOnFailureListener { exception ->
            finishCreation(lotteryId, Result.failure(exception))
        }
    }

    /** Clears the pending result and returns it when [lotteryId] matches the completed request. */
    fun consumeCreationResult(lotteryId: String): Result<Unit>? {
        val state = mutableCreationState.value
        val result = state.result ?: return null
        mutableCreationState.value = state.copy(result = null)
        return if (lotteryId == state.lotteryId) result else null
    }

    /** Records success or failure under the submitted lottery ID for the creation flow to consume. */
    private fun finishCreation(
        lotteryId: String,
        result: Result<Unit>
    ) {
        mutableCreationState.value = CreationState(result = result, lotteryId = lotteryId)
    }

}
