package com.example.myapplication.booking

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import org.junit.Assert
import org.junit.Test
import java.time.LocalDateTime

/** Exercises reservation transitions and schedule occupancy after cancellation, rejection, and profile deletion. */
class ReservationRebookingTest {
    private val now = LocalDateTime.of(2035, 1, 1, 0, 0)
    private fun schedule() = BookingSchedule(
        Lottery(id = "lottery", campsiteIds = listOf("camp")),
        now.plusDays(1), now.plusDays(10)
    )
    private fun reservation() = Reservation(lotteryId = "lottery", entrantId = "entrant")

    /** Restoring an invitation removes old booking details and requires a new availability check. */
    @Test
    fun unrejectRestoresInvitationWithoutReclaimingOccupiedDates() {
        val schedule = schedule()
        val reservation = reservation()
        Assert.assertTrue(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(1),
                now.plusDays(2),
                1,
                now
            )
        )
        Assert.assertTrue(reservation.reject(schedule))
        Assert.assertTrue(
            schedule.addBooking(
                BookingSchedule.Booking(
                    "other",
                    "camp",
                    now.plusDays(1),
                    now.plusDays(2)
                ), 1
            )
        )
        Assert.assertTrue(reservation.unreject())
        Assert.assertEquals(ReservationStatus.INVITED, reservation.status)
        Assert.assertEquals("", reservation.campsiteId)
        Assert.assertNull(reservation.bookingStartDate)
        Assert.assertNull(reservation.bookingEndDate)
        Assert.assertEquals("other", schedule.getBookings().single().entrantId)
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(1),
                now.plusDays(2),
                1,
                now
            )
        )
        Assert.assertTrue(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(3),
                now.plusDays(4),
                1,
                now
            )
        )
    }

    @Test
    fun unrejectOnlyChangesRejectedReservations() {
        ReservationStatus.entries.filter { it != ReservationStatus.REJECTED }.forEach { status ->
            val reservation = reservation().apply { this.status = status }
            val before = reservation.copy()
            Assert.assertFalse(reservation.unreject())
            Assert.assertEquals(before, reservation)
        }
    }

    @Test
    fun cancellationFreesOldDatesAndAllowsOneNewBooking() {
        val schedule = schedule()
        val reservation = reservation()
        Assert.assertTrue(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(1),
                now.plusDays(2),
                1,
                now
            )
        )
        Assert.assertTrue(reservation.cancel(schedule, now))
        Assert.assertTrue(schedule.getBookings().isEmpty())
        Assert.assertTrue(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(3),
                now.plusDays(4),
                1,
                now
            )
        )
        Assert.assertEquals(ReservationStatus.RESERVED, reservation.status)
        Assert.assertEquals(now.plusDays(3), schedule.getBookings().single().startDate)
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(5),
                now.plusDays(6),
                1,
                now
            )
        )
    }

    /** Rebooking repeats the original admission checks and leaves the cancellation intact on failure. */
    @Test
    fun rebookingStillEnforcesWindowCapacityAndCampsite() {
        val schedule = schedule()
        val reservation = reservation().apply { status = ReservationStatus.CANCELLED }
        schedule.addBooking(BookingSchedule.Booking("other", "camp", now.plusDays(3), now.plusDays(4)), 1)
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(3),
                now.plusDays(4),
                1,
                now
            )
        )
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(9),
                now.plusDays(11),
                1,
                now
            )
        )
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "unrelated",
                now.plusDays(5),
                now.plusDays(6),
                1,
                now
            )
        )
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(1),
                now.plusDays(2),
                1,
                now.plusDays(2)
            )
        )
        Assert.assertEquals(ReservationStatus.CANCELLED, reservation.status)
        Assert.assertEquals(1, schedule.getBookings().size)
    }

    @Test
    fun managementCancellationFreesDatesButDoesNotAllowRebooking() {
        val schedule = schedule()
        val reservation = reservation()
        Assert.assertTrue(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(1),
                now.plusDays(2),
                1,
                now
            )
        )
        Assert.assertTrue(reservation.reject(schedule))
        Assert.assertTrue(schedule.getBookings().isEmpty())
        Assert.assertEquals(ReservationStatus.REJECTED, reservation.status)
        Assert.assertFalse(
            reservation.reserve(
                schedule,
                "camp",
                now.plusDays(3),
                now.plusDays(4),
                1,
                now
            )
        )
    }
    /** A deletion reason survives copies of the reservation and takes precedence over an otherwise usable schedule. */
    @Test
    fun profileDeletionBlocksBookingEvenWhenScheduleAndCampsiteRemain() {
        val reservation = reservation().apply {
            status = ReservationStatus.CANCELLED
            cancellationReason = "PROFILE_DELETED"
        }
        val schedule = schedule()
        Assert.assertFalse(reservation.canChooseDates())
        Assert.assertFalse(reservation.reserve(schedule, "camp", now.plusDays(1), now.plusDays(2), 1, now))
        Assert.assertTrue(schedule.getBookings().isEmpty())
        Assert.assertEquals(ReservationStatus.CANCELLED, reservation.status)
        Assert.assertEquals("PROFILE_DELETED", reservation.copy().cancellationReason)
    }

    @Test
    fun profileDeletionCannotBeRestoredToAnInvitation() {
        val reservation = reservation().apply {
            status = ReservationStatus.REJECTED
            cancellationReason = "PROFILE_DELETED"
        }
        Assert.assertFalse(reservation.unreject())
        Assert.assertEquals(ReservationStatus.REJECTED, reservation.status)
    }

    /** The status and deletion reason together determine whether date selection is available. */
    @Test
    fun onlyInvitationsAndEntrantCancellationsAllowChoosingDates() {
        ReservationStatus.entries.forEach { status ->
            val reservation = reservation().apply { this.status = status }
            Assert.assertEquals(status in setOf(ReservationStatus.INVITED, ReservationStatus.CANCELLED), reservation.canChooseDates())
            reservation.cancellationReason = "PROFILE_DELETED"
            Assert.assertFalse(reservation.canChooseDates())
        }
    }
}