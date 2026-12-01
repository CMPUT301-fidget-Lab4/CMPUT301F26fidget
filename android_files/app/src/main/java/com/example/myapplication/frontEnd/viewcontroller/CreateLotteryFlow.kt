package com.example.myapplication.frontEnd.viewcontroller

import com.example.myapplication.core.datetime.AlbertaTime

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.CoHostPickerOption
import com.example.myapplication.frontEnd.screens.LotteryViews.CreateLotteryScreen
import com.example.myapplication.frontEnd.screens.LotteryViews.PickBookingPeriodsScreen
import java.time.LocalDateTime
import java.util.UUID

/** Opens the creation form for a signed-in [user] and keeps one controller for that device ID and repository. */
@Composable
fun CreateLotteryRoute(
    lotteryRepository: LotteryRepository,
    user: User?,
    campsites: Map<String, Campsite>,
    onBack: () -> Unit
) {
    if (user == null) return
    val controller = remember(lotteryRepository, user.deviceID) {
        CreateLotteryController(lotteryRepository)
    }
    CreateLotteryFlow(controller, user, campsites, onBack)
}

/**
 * Coordinates the listing and booking-period steps. Both share a saved lottery ID and the
 * same draft. Next validates listing options. Create submits the full draft through
 * [CreateLotteryController]. A successful write calls [onBack], and failures appear on the form.
 *
 * Back from the booking step returns to the listing fields. Back from the first step exits
 * creation. Both the system Back action and the form wait while a write is in progress.
 */
@Composable
fun CreateLotteryFlow(
    controller: CreateLotteryController,
    user: User,
    campsites: Map<String, Campsite>,
    onBack: () -> Unit,
    initialCampsiteName: String = ""
) {
    val defaultStart = remember {
        LocalDateTime.now(AlbertaTime.zone)
            .withSecond(0).withNano(0)
    }
    val defaultEnd = defaultStart.plusDays(1)
    val defaultBookingStart = defaultEnd.toLocalDate().plusDays(1).atStartOfDay()

    val lotteryId = rememberSaveable(user.deviceID) { UUID.randomUUID().toString() }
    var campsiteName by rememberSaveable(user.deviceID) { mutableStateOf(initialCampsiteName) }
    var additionalCampsiteIds by rememberSaveable(user.deviceID) {
        mutableStateOf(emptyList<String>())
    }
    var invitedCampsiteIds by rememberSaveable(user.deviceID) { mutableStateOf(emptyList<String>()) }
    var numWinners by rememberSaveable(user.deviceID) { mutableStateOf("1") }
    var waitlistCapacity by rememberSaveable(user.deviceID) { mutableStateOf("5") }
    var acceptsCoHosts by rememberSaveable(user.deviceID) { mutableStateOf(false) }
    var allowsCustomCoHostPeriods by rememberSaveable(user.deviceID) { mutableStateOf(false) }
    var registrationStart by rememberSaveable(user.deviceID) {
        mutableStateOf(defaultStart.toString())
    }
    var registrationEnd by rememberSaveable(user.deviceID) {
        mutableStateOf(defaultEnd.toString())
    }
    var bookingStart by rememberSaveable(user.deviceID) {
        mutableStateOf(defaultBookingStart.toString())
    }
    var bookingEnd by rememberSaveable(user.deviceID) {
        mutableStateOf(defaultBookingStart.plusDays(7).toString())
    }
    var customPeriods by rememberSaveable(user.deviceID) { mutableStateOf(false) }
    var campsiteStarts by rememberSaveable(user.deviceID) { mutableStateOf(hashMapOf<String, String>()) }
    var campsiteEnds by rememberSaveable(user.deviceID) { mutableStateOf(hashMapOf<String, String>()) }
    var pickingBookingPeriod by rememberSaveable(user.deviceID) { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val creationState by controller.creationState.collectAsState()
    val isCreating = creationState.isCreating
    val goBack: () -> Unit = {
        if (!isCreating) {
            if (pickingBookingPeriod) {
                pickingBookingPeriod = false
                errorMessage = null
            } else {
                onBack()
            }
        }
    }
    BackHandler(onBack = goBack)

    LaunchedEffect(controller, creationState.result) {
        val result = controller.consumeCreationResult(lotteryId) ?: return@LaunchedEffect
        result.onSuccess {
            onBack()
        }.onFailure { error ->
            errorMessage = error.message ?: "Unable to create the lottery. Please try again."
        }
    }

    if (pickingBookingPeriod) {
        PickBookingPeriodsScreen(
            campsiteName = campsiteName,
            additionalCampsiteIds = additionalCampsiteIds,
            invitedCampsiteNames = invitedCampsiteIds.map { campsites[it]?.name ?: it },
            acceptsCoHosts = acceptsCoHosts,
            allowsCustomCoHostPeriods = allowsCustomCoHostPeriods,
            onAllowsCustomCoHostPeriodsChange = { allowsCustomCoHostPeriods = it; errorMessage = null },
            numWinners = numWinners,
            registrationEnd = registrationEnd,
            bookingStart = bookingStart,
            bookingEnd = bookingEnd,
            errorMessage = errorMessage,
            isCreating = isCreating,
            customPeriods = customPeriods,
            campsiteStarts = campsiteStarts,
            campsiteEnds = campsiteEnds,
            onCustomPeriodsChange = { customPeriods = it; errorMessage = null },
            onCampsiteStartChange = { id, value -> campsiteStarts = HashMap(campsiteStarts + (id to value)); errorMessage = null },
            onCampsiteEndChange = { id, value -> campsiteEnds = HashMap(campsiteEnds + (id to value)); errorMessage = null },
            onBookingStartChange = {
                bookingStart = it
                errorMessage = null
            },
            onBookingEndChange = {
                bookingEnd = it
                errorMessage = null
            },
            onBack = goBack,
            onCreate = {
                // Guard the callback as well as disabling the button during submission.
                if (!isCreating) {
                    errorMessage = null
                    controller.controllercreationLottery(
                        user = user,
                        campsites = campsites,
                        campsiteName = campsiteName,
                        additionalCampsiteIds = additionalCampsiteIds,
                        numWinnersInput = numWinners,
                        waitlistCapacityInput = waitlistCapacity,
                        registrationStartInput = registrationStart,
                        registrationEndInput = registrationEnd,
                        bookingStartInput = bookingStart,
                        bookingEndInput = bookingEnd,
                        lotteryId = lotteryId,
                        campsiteBookingStarts = if (customPeriods) (listOf(campsiteName) + additionalCampsiteIds).associateWith { campsiteStarts[it] ?: bookingStart } else emptyMap(),
                        campsiteBookingEnds = if (customPeriods) (listOf(campsiteName) + additionalCampsiteIds).associateWith { campsiteEnds[it] ?: bookingEnd } else emptyMap(),
                        acceptsCoHosts = acceptsCoHosts,
                        invitedCampsiteIds = invitedCampsiteIds,
                        allowsCustomCoHostPeriods = allowsCustomCoHostPeriods
                    )
                }
            }
        )
    } else {
        val availableCampsites = controller.availableCampsiteNames(user, campsites)
        val canInvite = acceptsCoHosts && campsiteName in availableCampsites &&
            campsites[campsiteName]?.ownerID == user.deviceID
        val availableInvitations = if (canInvite) {
            controller.availableCoHostInviteCampsites(user, campsites, numWinners.toIntOrNull() ?: 0)
        } else emptyList()
        val slotsRemaining = LotteryRepository.MAX_CO_HOSTED_LOTTERY_CAMPSITES -
            1 - additionalCampsiteIds.size - invitedCampsiteIds.size
        CreateLotteryScreen(
            campsiteName = campsiteName,
            additionalCampsiteIds = additionalCampsiteIds,
            numWinners = numWinners,
            waitlistCapacity = waitlistCapacity,
            acceptsCoHosts = acceptsCoHosts,
            maxCoHostedCampsites = LotteryRepository.MAX_CO_HOSTED_LOTTERY_CAMPSITES,
            registrationStart = registrationStart,
            registrationEnd = registrationEnd,
            campsiteNames = availableCampsites,
            errorMessage = errorMessage,
            onCampsiteChange = { selectedName ->
                campsiteName = selectedName
                additionalCampsiteIds = additionalCampsiteIds.filterNot { it == selectedName }
                if (campsites[selectedName]?.ownerID != user.deviceID) invitedCampsiteIds = emptyList()
                errorMessage = null
            },
            onAdditionalCampsitesChange = {
                additionalCampsiteIds = it.toList()
                errorMessage = null
            },
            onNumWinnersChange = {
                numWinners = it
                errorMessage = null
            },
            onWaitlistCapacityChange = {
                waitlistCapacity = it
                errorMessage = null
            },
            onAcceptsCoHostsChange = {
                acceptsCoHosts = it
                if (!it) {
                    invitedCampsiteIds = emptyList()
                    allowsCustomCoHostPeriods = false
                }
                errorMessage = null
            },
            onRegistrationStartChange = {
                registrationStart = it
                errorMessage = null
            },
            onRegistrationEndChange = {
                registrationEnd = it
                errorMessage = null
            },
            onNext = {
                errorMessage = controller.validateLotteryOptions(
                    user = user,
                    campsites = campsites,
                    campsiteName = campsiteName,
                    additionalCampsiteIds = additionalCampsiteIds,
                    numWinnersInput = numWinners,
                    waitlistCapacityInput = waitlistCapacity,
                    registrationStartInput = registrationStart,
                    registrationEndInput = registrationEnd,
                    lotteryId = lotteryId,
                    acceptsCoHosts = acceptsCoHosts,
                    invitedCampsiteIds = invitedCampsiteIds
                )
                if (errorMessage == null) pickingBookingPeriod = true
            },
            onBack = goBack,
            coHostChoices = if (canInvite) (availableInvitations + invitedCampsiteIds).distinct().map { id ->
                val selected = id in invitedCampsiteIds
                CoHostPickerOption(
                    campsiteId = id,
                    name = campsites[id]?.name?.ifBlank { id } ?: id,
                    supportingText = if (id in availableInvitations) null else "Unavailable. Tap to remove.",
                    selected = selected,
                    enabled = selected || slotsRemaining > 0
                )
            } else emptyList(),
            onCoHostChoice = { option ->
                if (option.campsiteId in invitedCampsiteIds) {
                    invitedCampsiteIds = invitedCampsiteIds - option.campsiteId
                } else if (canInvite && slotsRemaining > 0 && option.campsiteId in availableInvitations) {
                    invitedCampsiteIds = invitedCampsiteIds + option.campsiteId
                }
                errorMessage = null
            }
        )
    }
}
