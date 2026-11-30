package com.example.myapplication.features.booking

import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.core.datetime.AlbertaTime

import com.google.firebase.firestore.Exclude
import java.time.LocalDateTime

/**
 * Booking lifecycle state persisted on a [Reservation].
 *
 * - [ReservationStatus.INVITED] is an unanswered winner invitation.
 * - [ReservationStatus.RESERVED] is a confirmed campsite and stay.
 * - [ReservationStatus.DECLINED] is an invitation declined by the entrant.
 * - [ReservationStatus.CANCELLED] is a confirmed stay the entrant cancelled.
 * - [ReservationStatus.REJECTED] is an invitation or stay rejected by the owner or administrator.
 */
enum class ReservationStatus { INVITED, RESERVED, DECLINED, CANCELLED, REJECTED }

/**
 * The contract between one entrant and one lottery.
 *
 * Created as INVITED when the entrant wins. If they reserve, the campsite
 * and dates are copied here (as well as into a Booking) so Firestore can
 * filter reservations by campsite, status and date.
 *
 * Every field has a default so Firestore's toObject() works. Dates are
 * stored as LocalDateTime.toString() because Firestore can't store
 * LocalDateTime directly.
 *
 * @property id Firestore document id.
 * @property lotteryId The lottery this came from.
 * @property ownerId Device ID of the campsite owner.
 * @property entrantId Device ID of the entrant.
 * @property campsiteId The selected campsite, blank before a stay is booked.
 * @property bookingStart Local check-in as ISO text, blank before a stay is booked.
 * @property bookingEnd Local checkout as ISO text, blank before a stay is booked.
 * @property status Current status.
 * @property createdAt When the invitation was made, in milliseconds.
 * @property updatedAt When the status last changed, in milliseconds.
 * @property cancellationReason Stored reason for cancellation; PROFILE_DELETED permanently blocks booking.
 * @property lastMessageId Latest message document ID used to detect changes during profile cleanup.
 */
data class Reservation(
    var id: String = "",
    var lotteryId: String = "",
    var ownerId: String = "",
    var entrantId: String = "",
    var campsiteId: String = "",
    var bookingStart: String = "",
    var bookingEnd: String = "",
    var status: ReservationStatus = ReservationStatus.INVITED,
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = createdAt,
    var cancellationReason: String = "",
    var lastMessageId: String = ""
) {

    /**
     * Parses the stored check-in, or returns `null` for a blank value.
     *
     * @throws java.time.format.DateTimeParseException if [bookingStart] contains malformed date text.
     */
    @get:Exclude
    val bookingStartDate: LocalDateTime?
        get() = if (bookingStart.isBlank()) null else LocalDateTime.parse(bookingStart)

    /**
     * Parses the stored checkout, or returns `null` for a blank value.
     *
     * @throws java.time.format.DateTimeParseException if [bookingEnd] contains malformed date text.
     */
    @get:Exclude
    val bookingEndDate: LocalDateTime?
        get() = if (bookingEnd.isBlank()) null else LocalDateTime.parse(bookingEnd)

    /** Checks for an invitation or a confirmed stay whose checkout is after [now] or absent. */
    fun isActive(now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)): Boolean {
        return when (status) {
            ReservationStatus.INVITED -> true
            ReservationStatus.RESERVED -> bookingEndDate?.isAfter(now) ?: true
            else -> false
        }
    }

    /** Checks whether a confirmed stay has a known checkout at or before [now]. */
    fun isPast(now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)): Boolean {
        return status == ReservationStatus.RESERVED &&
                bookingEndDate?.isAfter(now) == false
    }


    // ---------------------------------------------------------------
    // Entrant actions
    // ---------------------------------------------------------------

    /**
     * Accepts the invitation by picking a campsite and dates.
     *
     * Adds a Booking to the schedule, which checks the dates are in the
     * booking period and the campsite has room.
     *
     * @param schedule The booking schedule for this reservation's lottery.
     * @param campsiteId The campsite the entrant picked.
     * @param start Start of their stay.
     * @param end End of their stay.
     * @param occupancy Maximum number of people the campsite holds.
     * @param now Current time. Stays must start strictly after it.
     * @param otherBookings Other lottery bookings that count toward campsite capacity.
     * @return true if the reservation was made.
     */
    fun reserve(
        schedule: BookingSchedule<Lottery>,
        campsiteId: String,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
        otherBookings: List<BookingSchedule.Booking> = emptyList()
    ): Boolean {

        // Entrant cancellation preserves the lottery win for rebooking.
        if (!canChooseDates()) {
            return false
        }

        // Schedule must belong to this reservation's lottery
        val lottery = schedule.registration
        if (lottery.id != lotteryId) {
            return false
        }

        // Campsite must be in the lottery.
        if (campsiteId !in lottery.campsiteIds) {
            return false
        }

        // End must be after start (checked here so Booking's require() never throws)
        if (!end.isAfter(start) || !start.isAfter(now)) {
            return false
        }

        // Adds the booking only if the dates fit and there's room
        val booking = BookingSchedule.Booking(entrantId, campsiteId, start, end)
        if (!schedule.addBooking(booking, occupancy, otherBookings)) {
            return false
        }

        this.campsiteId = campsiteId
        bookingStart = start.toString()
        bookingEnd = end.toString()
        moveTo(ReservationStatus.RESERVED)
        return true
    }

    /**
     * Moves a confirmed stay and its matching schedule entry within the same campsite. Capacity
     * still applies to the new dates, including dates outside the original stay window.
     *
     * @return `true` if both records were updated, or `false` if the stay could not be matched or moved.
     */
    internal fun reschedule(
        schedule: BookingSchedule<Lottery>,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        otherBookings: List<BookingSchedule.Booking>
    ): Boolean {
        if (status != ReservationStatus.RESERVED) return false
        val previous = matchingBooking(schedule) ?: return false
        if (!schedule.rescheduleBooking(previous, start, end, occupancy, otherBookings)) return false

        bookingStart = start.toString()
        bookingEnd = end.toString()
        moveTo(ReservationStatus.RESERVED)
        return true
    }

    /**
     * Says no to the invitation.
     *
     * @return true if declined.
     */
    fun decline(): Boolean {
        if (status != ReservationStatus.INVITED) {
            return false
        }
        moveTo(ReservationStatus.DECLINED)
        return true
    }

    /**
     * Cancels a reservation before the stay starts.
     * Frees up the dates in the schedule.
     *
     * @param schedule The booking schedule for this reservation's lottery.
     * @param now The current date and time.
     * @return true if cancelled.
     */
    fun cancel(
        schedule: BookingSchedule<Lottery>,
        now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
    ): Boolean {
        if (status != ReservationStatus.RESERVED) {
            return false
        }

        // Can't cancel a stay that has already started
        val start = bookingStartDate ?: return false
        if (!now.isBefore(start)) {
            return false
        }

        if (!releaseBooking(schedule)) return false
        moveTo(ReservationStatus.CANCELLED)
        return true
    }


    // ---------------------------------------------------------------
    // Owner actions
    // ---------------------------------------------------------------

    /**
     * Owner rejects an invitation or a reservation.
     * If it was reserved, the dates are freed up.
     *
     * @param schedule The booking schedule for this reservation's lottery, required for a reserved stay.
     * @return true if rejected.
     */
    fun reject(schedule: BookingSchedule<Lottery>? = null): Boolean {
        if (status != ReservationStatus.INVITED &&
            status != ReservationStatus.RESERVED
        ) {
            return false
        }

        if (status == ReservationStatus.RESERVED && (schedule == null || !releaseBooking(schedule))) return false
        moveTo(ReservationStatus.REJECTED)
        return true
    }

    /** Frees capacity only when the schedule, entrant, campsite and both dates match this reservation. */
    private fun releaseBooking(schedule: BookingSchedule<Lottery>): Boolean {
        if (matchingBooking(schedule) == null) return false
        return schedule.removeBooking(entrantId)
    }

    /** Finds the unique schedule row for this entrant and checks the campsite and original stay dates. */
    private fun matchingBooking(schedule: BookingSchedule<Lottery>): BookingSchedule.Booking? {
        if (schedule.registration.id != lotteryId) return null
        return schedule.getBookings().singleOrNull { it.entrantId == entrantId }?.takeIf {
            it.campsiteId == campsiteId && it.startDate == bookingStartDate && it.endDate == bookingEndDate
        }
    }

    /**
     * Whether this invitation or entrant-cancelled reservation can accept new dates.
     * Profile deletion ends the booking entitlement even if schedule history remains.
     * The caller must also check that a live campsite and valid schedule are available.
     */
    fun canChooseDates(): Boolean = cancellationReason != "PROFILE_DELETED" &&
        status in setOf(ReservationStatus.INVITED, ReservationStatus.CANCELLED)

    /** Restores the invitation; previously released dates must be chosen again. */
    fun unreject(): Boolean {
        if (status != ReservationStatus.REJECTED || cancellationReason == "PROFILE_DELETED") return false
        campsiteId = ""
        bookingStart = ""
        bookingEnd = ""
        moveTo(ReservationStatus.INVITED)
        return true
    }

    /** Records a successful state transition and refreshes its modification time. */
    private fun moveTo(next: ReservationStatus) {
        status = next
        updatedAt = System.currentTimeMillis()
    }
}
