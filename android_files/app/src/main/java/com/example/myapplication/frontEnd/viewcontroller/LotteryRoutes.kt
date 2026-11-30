package com.example.myapplication.frontEnd.viewcontroller

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.booking.Reservation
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
    val lotterySnapshot by lotteryRepository.snapshots.collectAsState()
    val profiles by userRepository.userSnapshots.collectAsState()
    val lotteries = when (view) {
        LotteryInformationView.JOINED -> userRepository.getJoinedLotteries(lotterySnapshot.allLotteries, profiles)
        LotteryInformationView.OWNED -> lotteryRepository.getOwnedLotteries(user, campsites, lotterySnapshot)
        LotteryInformationView.ACTIVE -> userRepository.getAllActiveLotteryWaitlists(lotterySnapshot.allLotteries, profiles)
    }
    LotteryInformationScreen(
        user = user,
        lotteries = lotteries,
        campsites = campsites,
        onViewWaitlist = onViewWaitlist,
        onBack = onBack,
        loadError = lotterySnapshot.listenerError?.let { "Could not refresh lottery information. Check your connection." },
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
    val lotterySnapshot by lotteryRepository.snapshots.collectAsState()
    val lottery = lotterySnapshot.allLotteries[lotteryId]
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
 * checks the current profile's access and looks up each entrant by profile ID. Owners can
 * notify entrants before the draw and open conversations for their active winners afterward.
 */
@Composable
internal fun LotteryWaitlistRoute(
    lotteryId: String?,
    user: User?,
    campsites: Map<String, Campsite>,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    notificationRepository: NotificationRepository,
    reservationRepository: ReservationRepository,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit
) {
    val lotterySnapshot by lotteryRepository.snapshots.collectAsState()
    val profiles by userRepository.userSnapshots.collectAsState()
    val lottery = userRepository.getLotteryWaitlist(lotterySnapshot.allLotteries[lotteryId], campsites, profiles)
    val ownerId = user?.takeIf { it.userType.trim().equals("campsite owner", ignoreCase = true) }
        ?.deviceID?.takeIf { it.isNotBlank() }
    val drawnLotteryId = lottery?.takeIf { it.drawn && it.winners.isNotEmpty() }?.id
    var reservations by remember(reservationRepository, ownerId, drawnLotteryId) {
        mutableStateOf<List<Reservation>>(emptyList())
    }
    DisposableEffect(reservationRepository, ownerId, drawnLotteryId) {
        val listener = if (ownerId != null && drawnLotteryId != null) {
            reservationRepository.listenForOwner(ownerId, onError = { reservations = emptyList() }) { reservations = it }
        } else null
        onDispose { listener?.remove() }
    }
    val winnerReservations = reservations.asSequence()
        .filter { it.lotteryId == drawnLotteryId && it.ownerId == ownerId && it.isActive() }
        .associate { it.entrantId to it.id }

    LotteryWaitlistScreen(
        user = user,
        lottery = lottery,
        campsites = campsites,
        onBack = onBack,
        loadError = lotterySnapshot.listenerError?.let { "Could not refresh the waitlist. Check your connection." },
        winnerReservations = winnerReservations,
        onOpenConversation = onOpenConversation,
        onSendNotification = if (user != null && lottery != null) {
            { campsiteId, recipientId, message, submissionId ->
                notificationRepository.sendWaitlistNotification(
                    senderId = user.deviceID,
                    recipientId = recipientId,
                    campsiteId = campsiteId,
                    lotteryId = lottery.id,
                    message = message,
                    submissionId = submissionId
                )
            }
        } else null
    )
}
