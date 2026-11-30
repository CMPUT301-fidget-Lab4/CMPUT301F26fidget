package com.example.myapplication.features.lottery

import com.example.myapplication.core.datetime.AlbertaTime

import java.time.LocalDateTime

/**
 * The waitlist entry window in Alberta local time. Entry opens at [registrationStart] and
 * closes the instant [registrationEnd] is reached. Booking dates are stored in the schedule.
 */
class Registration (
    var registrationStart: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
    var registrationEnd: LocalDateTime = LocalDateTime.now(AlbertaTime.zone),
)
{
    /** Checks whether Alberta local time [now] falls in the start-inclusive, end-exclusive entry window. */
    fun registrationIsOpen(
        now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
    ): Boolean {
        return !now.isBefore(registrationStart) &&
                now.isBefore(registrationEnd)
    }
}