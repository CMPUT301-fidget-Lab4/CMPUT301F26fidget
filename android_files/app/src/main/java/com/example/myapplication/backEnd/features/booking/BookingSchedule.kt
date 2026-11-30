package com.example.myapplication.features.booking

import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.core.datetime.AlbertaTime

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.TreeMap

/**
 * Stores one lottery's stay windows and confirmed bookings. Each campsite uses its override
 * when present, or the default window otherwise. A confirmed stay names its entrant and campsite.
 *
 * @param RegistrationType The type of registration that authorizes booking. Firestore schedules use a lottery.
 * @param campsitePeriods Stay-window overrides, keyed by campsite ID. The schedule copies the supplied map.
 * @property registration The registration associated with this schedule.
 * @property bookingStart Default start of a stay window.
 * @property bookingEnd Default end of a stay window.
 * @constructor Creates a schedule with no confirmed bookings.
 * @throws IllegalArgumentException if an override is assigned to an entrant or its campsite ID differs from its key.
 */
class BookingSchedule<RegistrationType : Any>(
    val registration: RegistrationType,
    var bookingStart: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
    var bookingEnd: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
    campsitePeriods: Map<String, Booking> = emptyMap()
) {
    /** Stored unassigned stay windows for campsites that override the default period. */
    val campsitePeriods: Map<String, Booking> = campsitePeriods.toMap()
    private val bookings = mutableListOf<Booking>()

    init {
        require(campsitePeriods.all { (id, booking) ->
            id.isNotBlank() && booking.campsiteId == id && booking.entrantId == null
        }) { "Campsite stay windows must be unassigned bookings for their campsite." }
    }

    /** An unassigned Booking describing the dates allowed at this campsite. */
    fun periodFor(campsiteId: String): Booking =
        campsitePeriods[campsiteId] ?: Booking(campsiteId = campsiteId, startDate = bookingStart, endDate = bookingEnd)

    /** Returns a validation message if any selected campsite's stay window or the default window starts before registration closes. */
    internal fun registrationEndError(registrationEnd: LocalDateTime, campsiteIds: List<String>): String? =
        if (bookingStart.isBefore(registrationEnd) ||
            campsiteIds.any { campsitePeriods[it]?.startDate?.isBefore(registrationEnd) == true }
        ) {
            "Registration must close by the time booking starts."
        } else {
            null
        }

    /**
     * Represents either a stay window offered to winners or an entrant's confirmed stay.
     *
     * @property entrantId Device profile ID for a confirmed stay, or `null` for a stay window.
     * @property campsiteId Campsite document ID. A default or unsaved window may leave it blank.
     * @property startDate Inclusive start of the interval.
     * @property endDate Exclusive end of the interval.
     * @throws IllegalArgumentException if [endDate] is the same as or earlier than [startDate].
     */
    data class Booking(
        val entrantId: String? = null,
        val campsiteId: String = "",
        val startDate: LocalDateTime,
        val endDate: LocalDateTime
    ) {
        init {
            require(endDate.isAfter(startDate)) { "End date must be after start date." }
        }

        /** Checks this stay window. An admin override passes null to check only its time range. */
        fun validationError(registrationEnd: LocalDateTime?): String? =
            validationError(startDate, endDate, registrationEnd)

        /** True when the whole positive-length stay fits within this window, including an exact checkout at its end. */
        fun contains(start: LocalDateTime, end: LocalDateTime): Boolean =
            end.isAfter(start) && !start.isBefore(startDate) && !end.isAfter(endDate)

        /** True when the intervals share time. One stay may start at the exact time another ends. */
        fun overlaps(other: Booking): Boolean =
            startDate.isBefore(other.endDate) && endDate.isAfter(other.startDate)

        /** Validates date ranges before callers create a [Booking]. */
        companion object {
            /**
             * Validates a positive date range before constructing a [Booking]. When [registrationEnd]
             * is supplied, the window must start at or after it and contain a full midnight-to-midnight night.
             *
             * @return The first validation message, or `null` when the range is valid.
             */
            fun validationError(
                start: LocalDateTime,
                end: LocalDateTime,
                registrationEnd: LocalDateTime?
            ): String? {
                if (!end.isAfter(start)) return "Booking must end after it starts."
                if (registrationEnd == null) return null
                if (start.isBefore(registrationEnd)) return "Booking cannot start before registration closes."
                val midnight = start.toLocalDate().atStartOfDay()
                val firstNight = if (midnight.isBefore(start)) midnight.plusDays(1) else midnight
                if (firstNight.plusDays(1).isAfter(end)) {
                    return "Choose a booking period that includes at least one full night, from midnight to midnight."
                }
                return null
            }
        }

        /** true if this booking covers any part of the given day. */
        fun covers(day: LocalDate): Boolean {
            val dayStart = day.atStartOfDay()
            val dayEnd = day.plusDays(1).atStartOfDay()
            return startDate.isBefore(dayEnd) && endDate.isAfter(dayStart)
        }
    }

    /**
     * Adds a booking if it fits.
     *
     * The dates must be inside the booking period, the entrant can only
     * have one booking in this schedule, and the campsite must have room
     * on every day of the stay.
     *
     * @param booking The booking to add.
     * @param occupancy Maximum bookings the campsite can hold on a calendar day.
     * @param otherBookings Bookings from other schedules that share this campsite.
     * @return `true` if the booking was added.
     */
    fun addBooking(booking: Booking, occupancy: Int, otherBookings: List<Booking> = emptyList()): Boolean {

        // Available windows belong in campsitePeriods, never in the confirmed-booking list.
        if (booking.entrantId.isNullOrBlank() || booking.campsiteId.isBlank()) return false

        // One booking per entrant
        if (bookings.any { it.entrantId == booking.entrantId }) {
            return false
        }

        if (!isStayAvailable(booking.campsiteId, booking.startDate, booking.endDate, occupancy, otherBookings)) {
            return false
        }

        return bookings.add(booking)
    }

    /** Checks that the stay fits the campsite window and that every calendar day touched has capacity. */
    fun isStayAvailable(
        campsiteId: String,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        otherBookings: List<Booking> = emptyList()
    ): Boolean = periodFor(campsiteId).contains(start, end) &&
        hasRoom(campsiteId, start, end, occupancy, otherBookings)

    /** Changes a confirmed stay without applying the lottery's window, while honoring campsite capacity. */
    internal fun rescheduleBooking(
        previous: Booking,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        otherBookings: List<Booking>
    ): Boolean {
        val index = bookings.indexOf(previous)
        if (index < 0 || !end.isAfter(start)) return false
        if (!hasRoom(previous.campsiteId, start, end, occupancy, otherBookings, previous)) return false
        bookings[index] = previous.copy(startDate = start, endDate = end)
        return true
    }

    /**
     * Restores a confirmed booking loaded from storage. This preserves saved stays even when current
     * booking windows or capacity would reject a new booking for those dates.
     *
     * @throws IllegalArgumentException if [booking] has no entrant or campsite ID.
     */
    fun restoreBooking(booking: Booking) {
        require(!booking.entrantId.isNullOrBlank() && booking.campsiteId.isNotBlank()) {
            "Only an entrant's confirmed booking can be restored."
        }
        bookings.add(booking)
    }

    /**
     * Removes an entrant's booking, freeing up their dates.
     *
     * @param entrantId Device ID of the entrant.
     * @return true if a booking was removed.
     */
    fun removeBooking(entrantId: String): Boolean {
        return bookings.removeAll { it.entrantId == entrantId }
    }

    /** All bookings, earliest first. */
    fun getBookings(): List<Booking> = bookings.sortedBy { it.startDate }

    /**
     * Bookings happening at a given moment.
     *
     * @param time The moment to check.
     * @param campsiteId Only count this campsite, or null for all.
     */
    fun getBookingsAt(
        time: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
        campsiteId: String? = null
    ): List<Booking> =
        getBookings().filter { booking ->
            (campsiteId == null || booking.campsiteId == campsiteId) &&
                    !time.isBefore(booking.startDate) &&
                    time.isBefore(booking.endDate)
        }

    /**
     * Bookings for one campsite that cover any part of a day.
     */
    fun bookingsOn(campsiteId: String, day: LocalDate): List<Booking> =
        bookings.filter { it.campsiteId == campsiteId && it.covers(day) }

    /**
     * Checks capacity across every calendar day the proposed stay touches. A midnight checkout
     * leaves that day free. The sweep sorts date boundaries of overlapping bookings, avoiding a
     * per-night scan of the selected range.
     *
     * @param campsiteId Campsite whose bookings consume capacity.
     * @param start Proposed check-in, inclusive.
     * @param end Proposed checkout, exclusive.
     * @param occupancy Maximum concurrent bookings counted per day.
     * @param otherBookings Bookings in other lottery schedules.
     * @param excludedBooking A local booking to omit when moving an existing stay.
     * @return `true` if the stay has positive length and every day can fit one more booking.
     */
    fun hasRoom(
        campsiteId: String,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        otherBookings: List<Booking> = emptyList(),
        excludedBooking: Booking? = null
    ): Boolean {
        if (occupancy <= 0 || !end.isAfter(start)) return false
        val firstDay = start.toLocalDate().toEpochDay()
        val endDay = end.exclusiveBookingDay()
        val changes = TreeMap<Long, Int>()
        val existing = bookings.asSequence().filter { it != excludedBooking } + otherBookings.asSequence()
        for (booking in existing.filter { it.campsiteId == campsiteId }) {
            val arrival = maxOf(firstDay, booking.startDate.toLocalDate().toEpochDay())
            val departure = minOf(endDay, booking.endDate.exclusiveBookingDay())
            if (arrival < departure) {
                changes.merge(arrival, 1, Int::plus)
                changes.merge(departure, -1, Int::plus)
            }
        }
        var count = 0
        return changes.values.none { change ->
            count += change
            count >= occupancy
        }
    }

    /**
     * Converts checkout to the first calendar day free after the stay.
     *
     * @receiver The checkout in Alberta local time.
     * @return The exclusive epoch-day boundary for the capacity sweep.
     */
    private fun LocalDateTime.exclusiveBookingDay(): Long =
        toLocalDate().toEpochDay() + if (toLocalTime() == LocalTime.MIDNIGHT) 0L else 1L

    /**
     * Days in the booking period where the campsite still has room.
     * Used to show winners which dates they can pick.
     *
     * @param occupancy Maximum number of people the campsite holds.
     */
    fun availableDates(campsiteId: String, occupancy: Int, otherBookings: List<Booking> = emptyList()): List<LocalDate> =
        daysInPeriod(campsiteId).filter { day ->
            bookingsOn(campsiteId, day).size + otherBookings.count { it.campsiteId == campsiteId && it.covers(day) } < occupancy
        }

    /**
     * Days in the booking period where the campsite has at least one booking.
     * Used to show the owner their booked dates.
     */
    fun bookedDates(campsiteId: String): List<LocalDate> =
        daysInPeriod(campsiteId).filter { bookingsOn(campsiteId, it).isNotEmpty() }

    /** Enumerates arrival dates whose entire midnight-to-midnight night fits inside the campsite's effective stay window. */
    private fun daysInPeriod(campsiteId: String): List<LocalDate> {
        val period = periodFor(campsiteId)
        val days = mutableListOf<LocalDate>()
        var day = period.startDate.toLocalDate()
        if (day.atStartOfDay().isBefore(period.startDate)) day = day.plusDays(1)
        while (!day.plusDays(1).atStartOfDay().isAfter(period.endDate)) {
            days.add(day)
            day = day.plusDays(1)
        }
        return days
    }
}
