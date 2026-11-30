package com.example.myapplication.messaging

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.messaging.Message
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.MessageViews.ConversationScreen
import com.google.firebase.firestore.ListenerRegistration
import io.mockk.every
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises party names and campsite context in reservation conversation headers without requiring messages. */
@RunWith(AndroidJUnit4::class)
class ConversationHeaderTest {
    @get:Rule
    val compose = createComposeRule()

    private val owner = User(userType = "campsite owner", deviceID = "owner", name = "Morgan")
    private val entrant = User(userType = "entrant", deviceID = "entrant", name = "Alex")
    private val invitation = Reservation(id = "reservation", lotteryId = "lottery", ownerId = owner.deviceID, entrantId = entrant.deviceID)

    /** An unbooked invitation presents the other participant and all eligible campsite names. */
    @Test
    fun anEmptyInvitationShowsTheOwnerAndBothCampsitesBeforeBooking() {
        val lottery = Lottery(id = invitation.lotteryId, campsiteIds = listOf("Pine River", "Lakeview"))
        showConversation(entrant, invitation, lottery = lottery)

        compose.onNodeWithTag("conversationTitle").assertIsDisplayed().assertTextContains("Morgan", substring = true)
        compose.onNodeWithTag("conversationCampsite").assertIsDisplayed()
            .assertTextContains("Pine River", substring = true)
            .assertTextContains("Lakeview", substring = true)
        compose.onNodeWithText("No messages yet.").assertIsDisplayed()
    }

    /** After confirmation the header uses the assigned site and the other participant’s name. */
    @Test
    fun anEmptyBookedConversationShowsTheEntrantAndTheReservedCampsite() {
        val booked = invitation.copy(campsiteId = "Lakeview", status = ReservationStatus.RESERVED)
        val lottery = Lottery(id = booked.lotteryId, campsiteIds = listOf("Pine River", "Lakeview"))
        showConversation(owner, booked, lottery = lottery)

        compose.onNodeWithTag("conversationTitle").assertIsDisplayed().assertTextContains("Alex", substring = true)
        compose.onNodeWithTag("conversationCampsite").assertIsDisplayed().assertTextContains("Lakeview", substring = true)
        compose.onNodeWithText("Pine River", substring = true).assertDoesNotExist()
    }

    /** A schedule supplies the campsite label when the historical invitation lacks a live listing. */
    @Test
    fun aHistoricalInvitationUsesTheCampsiteFromItsBookingSchedule() {
        val historicalLottery = Lottery(id = invitation.lotteryId, campsiteIds = listOf("Cedar Creek"))
        showConversation(entrant, invitation, schedule = BookingSchedule(historicalLottery))

        compose.onNodeWithTag("conversationTitle").assertIsDisplayed().assertTextContains("Morgan", substring = true)
        compose.onNodeWithTag("conversationCampsite").assertIsDisplayed().assertTextContains("Cedar Creek", substring = true)
    }

    private fun showConversation(
        viewer: User,
        reservation: Reservation,
        lottery: Lottery? = null,
        schedule: BookingSchedule<Lottery>? = null
    ) {
        val messages = mockk<MessageRepository>()
        val reservations = mockk<ReservationRepository>()
        val schedules = mockk<BookingScheduleRepository>()
        every { messages.listenToConversation(reservation.id, any()) } answers {
            secondArg<(List<Message>) -> Unit>()(emptyList())
            mockk<ListenerRegistration>(relaxed = true)
        }
        every { reservations.listenToReservation(reservation.id, any()) } answers {
            secondArg<(Reservation?) -> Unit>()(reservation)
            mockk<ListenerRegistration>(relaxed = true)
        }
        every { schedules.getSchedule(reservation.lotteryId, any()) } answers {
            secondArg<(BookingSchedule<Lottery>?) -> Unit>()(schedule)
        }
        val profiles = listOf(owner, entrant).associateBy(User::deviceID)
        compose.setContent {
            ConversationScreen(
                rememberNavController(), reservation.id, viewer, profiles::get, messages, reservations, schedules,
                findLottery = { id -> lottery?.takeIf { it.id == id } }
            )
        }
    }
}
