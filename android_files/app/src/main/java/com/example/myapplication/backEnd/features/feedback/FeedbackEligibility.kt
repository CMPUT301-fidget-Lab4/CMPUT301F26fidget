package com.example.myapplication.features.feedback

import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import java.time.LocalDateTime

/**
 * Decides who can rate or review a campsite.
 *
 * An entrant can give feedback once they have actually stayed there: they
 * need a RESERVED reservation at that campsite whose stay has started.
 * This covers "check the entrant actually won the lottery to stay at the
 * campsite" from US 01.13.01, since only winners get reservations.
 */
object FeedbackEligibility {

    /**
     * Checks whether an entrant's stay at a campsite has started.
     *
     * @param reservations The entrant's reservations (others are ignored).
     * @param entrantId The entrant's device ID.
     * @param campsiteId The campsite they want to rate or review.
     * @param now The current date and time.
     * @return true if they have a reserved stay there that has started.
     */
    fun hasStayStarted(
        reservations: List<Reservation>,
        entrantId: String,
        campsiteId: String,
        now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
    ): Boolean = earliestCheckIn(reservations, entrantId, campsiteId)?.let { !now.isBefore(it) } == true

    /** The first valid check-in for the viewer at this campsite. */
    internal fun earliestCheckIn(
        reservations: Iterable<Reservation>,
        entrantId: String,
        campsiteId: String
    ): LocalDateTime? {
        if (entrantId.isBlank() || campsiteId.isBlank()) return null
        return reservations.asSequence()
            .filter { it.entrantId == entrantId && it.campsiteId == campsiteId && it.status == ReservationStatus.RESERVED }
            .mapNotNull { runCatching { it.bookingStartDate }.getOrNull() }
            .minOrNull()
    }
}
