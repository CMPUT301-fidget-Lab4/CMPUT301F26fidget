package com.example.myapplication.frontEnd.viewcontroller

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.EditLotteryScreen
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryInformationScreen
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryWaitlistScreen

/** Selects the signed-in user's entries, an owner's campsite lotteries, or the admin overview of undrawn lotteries. */
internal enum class LotteryInformationView { JOINED, OWNED, ACTIVE }

/**
 * Resolves the listings for [view] and supplies them to [LotteryInformationScreen].
 * In the joined view, Leave submits the selected lottery ID and a participating campsite
 * to [LotteryRepository.leaveLotteryWaitlist]. The screen receives the success flag for that tap.
 *
 * @param onViewWaitlist Opens the roster for the selected lottery ID.
 * @param onEditLottery Opens the listing editor for the selected lottery ID.
 */
@Composable
internal fun LotteryInformationRoute(
    view: LotteryInformationView,
    user: User?,
    campsites: Map<String, Campsite>,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    onBack: () -> Unit,
    onViewWaitlist: (String) -> Unit,
    onEditLottery: (String) -> Unit
) {
    val lotteries = when (view) {
        LotteryInformationView.JOINED -> userRepository.getJoinedLotteries(lotteryRepository.allLotteries)
        LotteryInformationView.OWNED -> lotteryRepository.getOwnedLotteries(user, campsites)
        LotteryInformationView.ACTIVE -> userRepository.getAllActiveLotteryWaitlists(lotteryRepository.allLotteries)
    }
    LotteryInformationScreen(
        user = user,
        lotteries = lotteries,
        campsites = campsites,
        onViewWaitlist = onViewWaitlist,
        onBack = onBack,
        loadError = lotteryRepository.listenerError?.let { "Could not refresh lottery information. Check your connection." },
        onEditLottery = onEditLottery,
        onLeaveLottery = if (view == LotteryInformationView.JOINED) {
            { lottery, complete ->
                val campsiteId = lottery.campsiteIds.firstOrNull()
                if (user != null && campsiteId != null) {
                    lotteryRepository.leaveLotteryWaitlist(campsiteId, user, lottery.id, complete)
                } else {
                    complete(false)
                }
            }
        } else {
            null
        },
        showAllActiveLotteries = view == LotteryInformationView.ACTIVE,
        personalJoinedOnly = view == LotteryInformationView.JOINED
    )
}

/**
 * Opens the listing identified by [lotteryId] and checks whether [user] can edit it.
 * Loads the linked booking schedule so the repository can validate the registration dates
 * against the stay dates. Save forwards the draft inputs and delivers the write result to the form.
 */
@Composable
internal fun EditLotteryRoute(
    lotteryId: String?,
    user: User?,
    campsites: Map<String, Campsite>,
    lotteryRepository: LotteryRepository,
    scheduleRepository: BookingScheduleRepository,
    onBack: () -> Unit
) {
    val lottery = lotteryRepository.allLotteries[lotteryId]
    val canEdit = lottery != null && LotteryRepository.canEditLotteryListing(user, lottery, campsites)
    val scheduleId = lottery?.bookingSchedule?.id?.takeIf { canEdit }
    var schedule by remember(scheduleRepository, scheduleId) { mutableStateOf<BookingSchedule<Lottery>?>(null) }
    var scheduleLoading by remember(scheduleRepository, scheduleId) { mutableStateOf(scheduleId != null) }
    LaunchedEffect(scheduleRepository, scheduleId) {
        if (scheduleId != null) {
            scheduleRepository.getSchedule(scheduleId) {
                schedule = it
                scheduleLoading = false
            }
        }
    }

    EditLotteryScreen(
        lottery = lottery,
        canEdit = canEdit,
        onSave = { start, end, winners, capacity, complete ->
            lotteryRepository.updateLotteryFromInput(user, lottery, campsites, start, end, winners, capacity, schedule)
                .addOnSuccessListener { complete(Result.success(Unit)) }
                .addOnFailureListener { complete(Result.failure(it)) }
        },
        onBack = onBack,
        scheduleAvailable = schedule != null,
        scheduleLoading = scheduleLoading
    )
}

/**
 * Resolves the roster for [lotteryId] through [UserRepository.getLotteryWaitlist], which
 * checks the current profile's access and looks up each entrant by device ID.
 */
@Composable
internal fun LotteryWaitlistRoute(
    lotteryId: String?,
    user: User?,
    campsites: Map<String, Campsite>,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    onBack: () -> Unit
) {
    LotteryWaitlistScreen(
        user = user,
        lottery = userRepository.getLotteryWaitlist(lotteryRepository.allLotteries[lotteryId], campsites),
        campsites = campsites,
        onBack = onBack,
        loadError = lotteryRepository.listenerError?.let { "Could not refresh the waitlist. Check your connection." }
    )
}
