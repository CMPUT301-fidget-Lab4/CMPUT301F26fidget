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

/**
 * Validates the creation draft through [LotteryRepository] and exposes the write result to the form.
 *
 * @param clock Time source for validating listing and booking inputs. Defaults to Alberta time.
 */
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


    private val mutableCreationState = MutableStateFlow(CreationState())
    /** Observed by [CreateLotteryFlow] to disable controls during a write and handle completion. */
    val creationState: StateFlow<CreationState> = mutableCreationState.asStateFlow()

    /** Returns the campsite choices the repository makes available to [user] for a new lottery. */
    fun availableCampsiteNames(user: User, campsites: Map<String, Campsite>): List<String> =
        lotteryRepository.availableCampsiteNames(user, campsites)

    /** Checks the first form step against the repository's listing rules. A null result allows the booking step to open. */
    fun validateLotteryOptions(
        user: User, campsites: Map<String, Campsite>, campsiteName: String, additionalCampsiteIds: List<String>,
        numWinnersInput: String, waitlistCapacityInput: String, registrationStartInput: String,
        registrationEndInput: String, lotteryId: String
    ): String? = lotteryRepository.validateLotteryOptions(user, campsites, campsiteName, additionalCampsiteIds,
        numWinnersInput, waitlistCapacityInput, registrationStartInput, registrationEndInput, lotteryId, LocalDateTime.now(clock))

    /**
     * Validates both form steps and submits one creation write at a time.
     *
     * Valid inputs are converted to registration and booking values. Missing bounds in a
     * custom campsite entry fall back to the default booking period. The Firestore result
     * is published through [creationState].
     *
     * @param lotteryId Saved draft ID shared by the form and its write result.
     * @param campsiteBookingStarts Optional start overrides keyed by campsite ID.
     * @param campsiteBookingEnds Optional end overrides keyed by campsite ID.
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
        campsiteBookingEnds: Map<String, String>
    ) {
        if (mutableCreationState.value.isCreating) return
        val validationError = lotteryRepository.validateCreationInputs(user, campsites, campsiteName, additionalCampsiteIds, numWinnersInput,
            waitlistCapacityInput, registrationStartInput, registrationEndInput, bookingStartInput, bookingEndInput,
            lotteryId, campsiteBookingStarts, campsiteBookingEnds, LocalDateTime.now(clock))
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
            campsitePeriods = campsitePeriods
        ).addOnSuccessListener {
            finishCreation(lotteryId, Result.success(Unit))
        }.addOnFailureListener { exception ->
            finishCreation(lotteryId, Result.failure(exception))
        }
    }

    /**
     * Clears any stored completion when the form checks for a result.
     *
     * @return The completion when its request ID matches [lotteryId], or null otherwise.
     */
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
