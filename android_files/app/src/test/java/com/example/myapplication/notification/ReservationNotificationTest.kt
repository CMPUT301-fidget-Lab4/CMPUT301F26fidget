package com.example.myapplication.features.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Exercises how reservation confirmations and cancellations are addressed and formatted, including optional data and fallback titles. */
class ReservationNotificationTest {

    private val format = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.CANADA)
    private val checkIn = LocalDateTime.of(2026, 12, 15, 0, 0)
    private val checkOut = LocalDateTime.of(2026, 12, 17, 0, 0)

    // ---- confirmation (US 01.05.01 / 01.05.02) ----

    @Test fun confirmation_isAddressedToTheEntrantWithTheRightType() {
        val n = buildReservationConfirmation("entrant1", "lottery1", "Lakeside", checkIn, checkOut, "1 Main St")
        assertEquals("entrant1", n.userId)
        assertEquals("lottery1", n.lotteryId)
        assertEquals(RESERVATION_CONFIRMED_NOTIFICATION_TYPE, n.type)
    }

    /** The draft remains unread and leaves document ID assignment to the repository. */
    @Test fun confirmation_isUnreadAndHasNoIdYet() {
        val n = buildReservationConfirmation("entrant1", "lottery1", "Lakeside", checkIn, checkOut, "1 Main St")
        assertFalse(n.read)
        assertEquals("", n.id)   // NotificationRepository.send assigns the real id
    }

    /** A complete confirmation includes formatted arrival, departure, and address lines. */
    @Test fun confirmation_mentionsCampsiteDatesAndAddress() {
        val n = buildReservationConfirmation("entrant1", "lottery1", "Lakeside", checkIn, checkOut, "1 Main St")
        assertTrue(n.message.contains("Lakeside"))
        assertTrue(n.message.contains("Check-in: ${checkIn.format(format)}"))
        assertTrue(n.message.contains("Check-out: ${checkOut.format(format)}"))
        assertTrue(n.message.contains("Address: 1 Main St"))
    }

    @Test fun confirmation_leavesOutAddressWhenBlank() {
        val n = buildReservationConfirmation("entrant1", "lottery1", "Lakeside", checkIn, checkOut, "")
        assertFalse(n.message.contains("Address"))
    }

    @Test fun confirmation_leavesOutDatesWhenMissing() {
        val n = buildReservationConfirmation("entrant1", "lottery1", "Lakeside", null, null, "1 Main St")
        assertFalse(n.message.contains("Check-in"))
        assertFalse(n.message.contains("Check-out"))
        assertTrue(n.message.contains("Lakeside"))
    }

    // ---- cancellation (US 01.07.02) ----

    @Test fun cancellation_isAddressedToTheEntrantWithTheRightType() {
        val n = buildReservationCancellation("entrant1", "lottery1", "Lakeside", checkIn, checkOut)
        assertEquals("entrant1", n.userId)
        assertEquals("lottery1", n.lotteryId)
        assertEquals(RESERVATION_CANCELLED_NOTIFICATION_TYPE, n.type)
        assertFalse(n.read)
    }

    @Test fun cancellation_mentionsCampsiteAndDates() {
        val n = buildReservationCancellation("entrant1", "lottery1", "Lakeside", checkIn, checkOut)
        assertTrue(n.message.contains("at Lakeside"))
        assertTrue(n.message.contains(checkIn.format(format)))
        assertTrue(n.message.contains(checkOut.format(format)))
        assertTrue(n.message.endsWith("was cancelled."))
    }

    @Test fun cancellation_leavesOutCampsiteWhenBlank() {
        val n = buildReservationCancellation("entrant1", "lottery1", "", checkIn, checkOut)
        assertFalse(n.message.contains(" at "))
        assertTrue(n.message.contains("was cancelled"))
    }

    @Test fun cancellation_leavesOutDatesWhenMissing() {
        val n = buildReservationCancellation("entrant1", "lottery1", "Lakeside", null, null)
        assertEquals("Your reservation at Lakeside was cancelled.", n.message)
    }

    // ---- titles shown in the inbox, the phone alert and the admin log ----

    private fun titleFor(type: String) = AppNotification(type = type).displayTitle()

    @Test fun title_reservationConfirmed() =
        assertEquals("Reservation confirmed", titleFor(RESERVATION_CONFIRMED_NOTIFICATION_TYPE))

    @Test fun title_reservationCancelled() =
        assertEquals("Reservation cancelled", titleFor(RESERVATION_CANCELLED_NOTIFICATION_TYPE))

    /** Arrival of reservation-specific titles leaves the existing lottery and profile cleanup labels available. */
    @Test fun title_existingTypesStillWork() {
        assertEquals("You won!", titleFor("WIN"))
        assertEquals("Campsite and lottery update", titleFor(PROFILE_CLEANUP_NOTIFICATION_TYPE))
        assertEquals("Lottery result", titleFor("LOSE"))
    }

    @Test fun title_unknownTypeFallsBackToLotteryResult() =
        assertEquals("Lottery result", titleFor("SOMETHING_NEW"))

    // ---- lottery results still behave (regression) ----

    @Test fun resultNotifications_oneWinAndOneLosePerEntrantWithoutDuplicates() {
        val results = buildResultNotifications(
            lotteryId = "L1",
            campsiteName = "Lakeside",
            waitlist = listOf("a", "b", "b", "c"),
            winners = listOf("a")
        )
        assertEquals(3, results.size)
        assertEquals("WIN", results.first { it.userId == "a" }.type)
        assertEquals("LOSE", results.first { it.userId == "b" }.type)
        assertEquals("L1_a", results.first { it.userId == "a" }.id)
    }
}