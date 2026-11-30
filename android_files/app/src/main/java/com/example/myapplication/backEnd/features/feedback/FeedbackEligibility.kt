package com.example.myapplication.features.feedback

import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import java.time.LocalDateTime

/**
 * Determines whether a reserved stay qualifies an entrant to rate or review a campsite.
 *
 * Feedback becomes available at check-in. The stay may still be in progress or already completed
 * as long as the reservation is still [ReservationStatus.RESERVED].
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

    /** Finds the earliest parseable check-in for a matching confirmed stay, or `null` when none qualifies. */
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
