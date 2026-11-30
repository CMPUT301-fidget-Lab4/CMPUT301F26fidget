package com.example.myapplication.booking

import androidx.compose.material3.R as MaterialResources
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.data.firebase.LotteryRepository
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.*
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.ListenerRegistration
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Exercises role-specific reservation feeds, access revocation, and booking controls with local fixtures. */
@RunWith(AndroidJUnit4::class)
class ReservationAccessTests {
    @get:Rule val compose = createComposeRule()
    private val reservations = mockk<ReservationRepository>()
    private val schedules = mockk<BookingScheduleRepository>()
    private val lotteries = mockk<LotteryRepository>()
    private val listener = mockk<ListenerRegistration>(relaxed = true)
    private lateinit var emit: (List<Reservation>) -> Unit
    private val firstBookingDate = LocalDateTime.of(2035, 1, 1, 0, 0)
    private val lottery = Lottery(
        id = "lottery", campsiteIds = listOf("camp"),
        period = Registration(firstBookingDate.minusDays(1), firstBookingDate)
    )
    private val schedule = BookingSchedule(lottery, firstBookingDate, firstBookingDate.plusDays(9))
    private fun reservation(status: ReservationStatus, reason: String = "") = Reservation(
        id = status.name, lotteryId = "lottery", ownerId = "owner", entrantId = "entrant",
        campsiteId = "camp", status = status, cancellationReason = reason
    )

    private fun show(
        role: String,
        items: List<Reservation>,
        category: ReservationCategory? = null,
        liveCampsite: Boolean = true,
        adminManagement: Boolean = role == "admin",
        onReviewCampsite: ((String) -> Unit)? = null
    ) {
        every { reservations.listenForEntrant(any(), any(), any(), any()) } answers {
            arg<(Boolean) -> Unit>(2)(false)
            emit = arg(3); emit(items); listener
        }
        every { reservations.listenForOwner(any(), any(), any(), any()) } answers {
            arg<(Boolean) -> Unit>(2)(false)
            emit = arg(3); emit(items); listener
        }
        every { reservations.listenForAdmin(any(), any(), any()) } answers {
            arg<(Boolean) -> Unit>(1)(false)
            emit = arg(2); emit(items); listener
        }
        every { schedules.getSchedule(any(), any()) } answers {
            secondArg<(BookingSchedule<Lottery>?) -> Unit>()(schedule)
        }
        every { lotteries.snapshots } returns MutableStateFlow(
            LotteryRepository.Snapshot(mapOf(lottery.id to lottery), lotteriesLoaded = true)
        )
        val campsites = if (liveCampsite) mapOf("camp" to Campsite(name = "camp", ownerID = "owner", occupancy = 2).apply {
            lotteryCollection = listOf(lottery)
        }) else emptyMap()
        val userId = if (role == "campsite owner") "owner" else role
        compose.setContent {
            ReservationScreen(rememberNavController(), User(userType = role, deviceID = userId),
                campsites, reservations, schedules, lotteryRepository = lotteries, category = category,
                adminManagement = adminManagement, onReviewCampsite = onReviewCampsite)
        }
    }

    private fun changePickerHour(tag: String, hour: Int) {
        compose.onNodeWithTag(tag).performClick()
        compose.onNodeWithText("Select time").assertExists()
        val fields = compose.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
        if (fields.fetchSemanticsNodes().isNotEmpty()) {
            fields[0].performTextReplacement(hour.toString().padStart(2, '0'))
        } else {
            val description = InstrumentationRegistry.getInstrumentation().targetContext
                .getString(MaterialResources.string.m3c_time_picker_hour_suffix, hour)
            compose.onNode(hasContentDescription(description) and hasClickAction()).performClick()
        }
        compose.onNodeWithText("OK").performClick()
    }

    private fun acceptInvitation(invitation: Reservation) {
        val start = schedule.periodFor("camp").startDate
        val end = start.plusDays(1)
        every { reservations.reserve(invitation, "camp", start, end, 2, any()) } answers {
            lastArg<(Boolean) -> Unit>()(true)
        }

        compose.onNodeWithTag("reservationList").performScrollToNode(hasTestTag("reserveButton"))
        compose.onNodeWithTag("reserveButton").performClick()
        compose.onNodeWithText("Reserve a campsite").assertExists()
        val inDialog = hasAnyAncestor(isDialog())
        compose.onNode(hasText("camp") and inDialog).performClick()

        val dateList = compose.onNode(hasScrollAction() and inDialog)
        val acceptPolicies = hasTestTag("acceptReservationPolicies")
        dateList.performScrollToNode(acceptPolicies)
        compose.onNode(acceptPolicies).performClick()
        val firstNight = start.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))
        dateList.performScrollToNode(hasText(firstNight))
        compose.onNodeWithText(firstNight).performClick()
        compose.onNodeWithText("Confirm").performClick()

        verify(exactly = 1) { reservations.reserve(invitation, "camp", start, end, 2, any()) }
        compose.onNodeWithText("Reserve a campsite").assertDoesNotExist()
    }

    /** An entrant still sees the cancellation in the personal feed while account deletion removes actions for that reservation. */
    @Test fun deletedProfileCancellationHasNoRebookOrManagementActions() {
        show("entrant", listOf(reservation(ReservationStatus.CANCELLED, "PROFILE_DELETED")), ReservationCategory.CANCELLED)
        compose.onNodeWithTag("rebookButton").assertDoesNotExist()
        compose.onNodeWithTag("manageBookingPeriods").assertDoesNotExist()
        compose.onNodeWithTag("rejectButton").assertDoesNotExist()
        verify(exactly = 1) { reservations.listenForEntrant("entrant", any(), any(), any()) }
        verify(exactly = 0) { reservations.listenForAdmin(any(), any(), any()) }
        verify(exactly = 0) { reservations.listenForOwner(any(), any(), any(), any()) }
    }

    @Test fun ordinaryEntrantCancellationStillAllowsRebooking() {
        show("entrant", listOf(reservation(ReservationStatus.CANCELLED)))
        compose.onNodeWithTag("rebookButton").assertExists()
    }

    /** A historical lottery alone is insufficient to offer date selection. */
    @Test fun historicalScheduleWithoutLiveCampsitesHasNoRebookButton() {
        show("entrant", listOf(reservation(ReservationStatus.CANCELLED)), liveCampsite = false)
        compose.onNodeWithTag("rebookButton").assertDoesNotExist()
    }

    @Test fun entrantCategoriesFilterTheirReservations() {
        show("entrant", listOf(reservation(ReservationStatus.INVITED), reservation(ReservationStatus.CANCELLED)), ReservationCategory.CURRENT)
        compose.onNodeWithText("Current reservations").assertExists()
        compose.onNodeWithTag("reserveButton").assertExists()
        compose.onNodeWithTag("rebookButton").assertDoesNotExist()
        compose.onNodeWithTag("manageBookingPeriods").assertDoesNotExist()
    }

    /** The review action passes the reserved campsite ID to the navigation callback. */
    @Test fun confirmedPersonalReservationOpensFeedbackForItsCampsite() {
        val stay = reservation(ReservationStatus.RESERVED).copy(
            bookingStart = schedule.bookingStart.toString(),
            bookingEnd = schedule.bookingEnd.toString()
        )
        val openReview = mockk<(String) -> Unit>(relaxed = true)
        show("entrant", listOf(stay), ReservationCategory.CURRENT, onReviewCampsite = openReview)

        compose.onNodeWithTag("reviewReservationCampsite").performClick()
        verify(exactly = 1) { openReview(stay.campsiteId) }
    }

    @Test fun ownersKeepManagementControls() {
        show("campsite owner", listOf(reservation(ReservationStatus.INVITED)))
        compose.onNodeWithTag("manageBookingPeriods").assertExists()
        compose.onNodeWithTag("rejectButton").assertExists()
        compose.onNodeWithTag("reserveButton").assertDoesNotExist()
        verify(exactly = 1) { reservations.listenForOwner("owner", any(), any(), any()) }
    }

    @Test fun ownerCanAcceptInvitationFromAnotherOwner() {
        val invitation = reservation(ReservationStatus.INVITED).copy(
            ownerId = "another-owner", entrantId = "owner"
        )
        show("campsite owner", listOf(invitation), ReservationCategory.CURRENT)

        compose.onNodeWithText("You won a lottery!").assertExists()
        compose.onNodeWithTag("declineButton").assertExists()
        compose.onNodeWithTag("rejectButton").assertDoesNotExist()
        acceptInvitation(invitation)
    }

    /** Even a legacy invitation naming the same profile on both sides uses personal actions in the personal feed. */
    @Test fun aLegacyInvitationAssignedToTheOwnerUsesPersonalActions() {
        val invitation = reservation(ReservationStatus.INVITED).copy(entrantId = "owner")
        show("campsite owner", listOf(invitation), ReservationCategory.CURRENT)

        compose.onNodeWithText("Invitations").assertExists()
        compose.onNodeWithTag("declineButton").assertExists()
        compose.onNodeWithTag("rejectButton").assertDoesNotExist()
        compose.onNodeWithTag("reserveButton").performClick()
        compose.onNodeWithText("Reserve a campsite").assertExists()
    }

    @Test fun adminsKeepManagementControls() {
        show("admin", listOf(reservation(ReservationStatus.INVITED)))
        compose.onNodeWithTag("manageBookingPeriods").assertExists()
        compose.onNodeWithTag("rejectButton").assertExists()
        compose.onNodeWithTag("editReservationTime").assertDoesNotExist()
        compose.onNodeWithTag("checkInNow").assertDoesNotExist()
        verify(exactly = 1) { reservations.listenForAdmin(any(), any(), any()) }
    }

    /** An admin’s own reservations subscribe to their entrant feed and render entrant controls. */
    @Test fun adminPersonalReservationsUseTheEntrantFeedAndActions() {
        val invitation = reservation(ReservationStatus.INVITED).copy(entrantId = "admin")
        show("admin", listOf(invitation), ReservationCategory.CURRENT, adminManagement = false)

        compose.onNodeWithText("You won a lottery!").assertExists()
        compose.onNodeWithTag("reserveButton").assertExists()
        compose.onNodeWithTag("rejectButton").assertDoesNotExist()
        compose.onNodeWithTag("manageBookingPeriods").assertDoesNotExist()
        verify(exactly = 1) { reservations.listenForEntrant("admin", any(), any(), any()) }
        verify(exactly = 0) { reservations.listenForAdmin(any(), any(), any()) }
    }

    @Test fun entrantCannotOpenTheAdminReservationFeed() {
        show("entrant", emptyList(), ReservationCategory.CURRENT, adminManagement = true)

        compose.onNodeWithText("Only admins can manage all reservations.").assertExists()
        verify(exactly = 0) { reservations.listenForAdmin(any(), any(), any()) }
    }

    /** An administrator can move a past booking and see the updated reservation after save. */
    @Test fun adminEditsAndSavesTheBookingTimeForAPastStay() {
        val start = LocalDateTime.of(2025, 6, 3, 15, 30)
        val end = start.plusDays(1).withHour(11)
        val savedStart = start.withHour(16)
        val original = reservation(ReservationStatus.RESERVED).copy(
            bookingStart = start.toString(), bookingEnd = end.toString()
        )
        every { reservations.reschedule(original, savedStart, end) } answers {
            emit(listOf(original.copy(bookingStart = savedStart.toString())))
            Tasks.forResult(true)
        }
        show("admin", listOf(original), ReservationCategory.PAST)

        compose.onNodeWithTag("editReservationTime").performTouchInput { click() }
        compose.onNodeWithTag("editStayCheckInDateButton").assertExists()
        compose.onNodeWithTag("editStayCheckOutDateButton").assertExists()
        compose.onNodeWithTag("editStayCheckOutTimeButton").assertExists()
        changePickerHour("editStayCheckInTimeButton", 4)
        compose.onNodeWithTag("saveReservationTime").performClick()

        verify(exactly = 1) { reservations.reschedule(original, savedStart, end) }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("reservationEditSuccess")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("saveReservationTime").assertDoesNotExist()
    }

    /** Check-in moves the start to the current time and retains the scheduled checkout. */
    @Test fun adminCanCheckInAnUpcomingReservationWithoutChangingCheckout() {
        val start = LocalDateTime.now(AlbertaTime.zone).plusDays(1)
        val end = start.plusDays(1)
        val original = reservation(ReservationStatus.RESERVED).copy(
            bookingStart = start.toString(), bookingEnd = end.toString()
        )
        val savedStart = slot<LocalDateTime>()
        every { reservations.reschedule(original, capture(savedStart), end) } answers {
            emit(listOf(original.copy(bookingStart = savedStart.captured.toString())))
            Tasks.forResult(true)
        }
        show("admin", listOf(original), ReservationCategory.CURRENT)

        val earliest = LocalDateTime.now(AlbertaTime.zone).truncatedTo(ChronoUnit.MINUTES)
        compose.onNodeWithTag("checkInNow").performClick()
        compose.onNodeWithText("Confirm check-in").assertExists()
        verify(exactly = 0) { reservations.reschedule(any(), any(), any()) }
        compose.onNodeWithText("Save check-in").performClick()

        verify(exactly = 1) { reservations.reschedule(original, any(), end) }
        assertTrue(!savedStart.captured.isBefore(earliest))
        assertTrue(!savedStart.captured.isAfter(LocalDateTime.now(AlbertaTime.zone)))
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("reservationEditSuccess")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Check-in time updated.").assertExists()
        compose.onNodeWithTag("checkInNow").assertDoesNotExist()
    }

    /** The booking-period editor displays its early-booking notice and sends the selected lottery ID with both window boundaries. */
    @Test fun adminSeesTheNoticeAndCanSaveBeforeRegistrationCloses() {
        val start = schedule.bookingStart.minusDays(1)
        val end = schedule.bookingEnd.withHour(5)
        every { lotteries.updateBookingPeriods(any(), "camp", start, end, emptyMap(), lottery.id) } returns
            Tasks.forResult(BookingSchedule(lottery, start, end))
        // The campsite fixture has no attached schedule. The editor must load the selected record.
        show("admin", emptyList(), ReservationCategory.CURRENT)

        compose.onNodeWithTag("manageBookingPeriods").performTouchInput { click() }
        compose.onNodeWithTag("bookingPeriodsScreen").assertExists()
        compose.onNodeWithTag("reservationList").assertDoesNotExist()
        compose.onNodeWithTag("manageLottery_${lottery.id}").performTouchInput { click() }
        val startDate = compose.onNodeWithTag("pickBookingStartDateInput")
        startDate.performTouchInput { click() }
        startDate.performTextReplacement(start.toLocalDate().toString())
        compose.onNodeWithTag("earlyBookingPeriodNotice").assertExists()
        compose.onNodeWithTag("bookingPeriodEditError").assertDoesNotExist()
        compose.onNodeWithTag("pickBookingEndTimeInput").performTouchInput { click() }
        compose.onNodeWithTag("pickBookingEndTimeInput").performTextReplacement("05:00")
        compose.onNodeWithTag("saveBookingPeriods").performClick()

        verify(exactly = 1) { schedules.getSchedule(lottery.bookingSchedule.id, any()) }
        verify(exactly = 1) { lotteries.updateBookingPeriods(any(), "camp", start, end, emptyMap(), lottery.id) }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("saveBookingPeriods")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag("reservationEditSuccess").assertExists()
        compose.onNodeWithTag("reservationList").assertExists()
    }

    /** Leaving the booking-period editor preserves the selected reservation category. */
    @Test fun bookingPeriodsBackReturnsToTheSameReservationCategory() {
        show("admin", emptyList(), ReservationCategory.PAST)
        compose.onNodeWithTag("manageBookingPeriods").performTouchInput { click() }
        compose.onNodeWithTag("bookingPeriodsBack").performTouchInput { click() }
        compose.onNodeWithTag("bookingPeriodsScreen").assertDoesNotExist()
        compose.onNodeWithText("Past reservations").assertExists()
    }

    @Test fun campsiteOwnersCannotOpenTheBookingTimeEditor() {
        val start = schedule.bookingStart
        show("campsite owner", listOf(reservation(ReservationStatus.RESERVED).copy(
            bookingStart = start.toString(), bookingEnd = start.plusDays(1).toString()
        )), ReservationCategory.CURRENT)

        compose.onNodeWithTag("editReservationTime").assertDoesNotExist()
        compose.onNodeWithTag("checkInNow").assertDoesNotExist()
    }

    @Test fun adminCanAcceptTheirOwnInvitationInTheManagementFeed() {
        val managed = reservation(ReservationStatus.INVITED)
        val invitation = managed.copy(id = "personal-admin-invitation", entrantId = "admin")
        show("admin", listOf(managed, invitation), ReservationCategory.CURRENT)

        compose.onNodeWithText("Waiting for an answer").assertExists()
        compose.onNodeWithTag("rejectButton").assertExists()
        acceptInvitation(invitation)
    }

    /** A deletion update revokes an already-open date selection before it can be submitted. */
    @Test fun profileDeletionClosesAnAlreadyOpenDatePicker() {
        val invitation = reservation(ReservationStatus.INVITED)
        show("entrant", listOf(invitation))
        compose.onNodeWithTag("reserveButton").performClick()
        compose.onNodeWithText("Reserve a campsite").assertExists()
        compose.runOnIdle { emit(listOf(invitation.copy(status = ReservationStatus.CANCELLED, cancellationReason = "PROFILE_DELETED"))) }
        compose.onNodeWithText("Reserve a campsite").assertDoesNotExist()
        compose.onNodeWithTag("rebookButton").assertDoesNotExist()
    }
}
