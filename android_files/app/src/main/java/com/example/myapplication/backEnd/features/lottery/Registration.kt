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
    /**
     * Registration is open from the start time
     * until, but not including, the end time.
     */
    fun registrationIsOpen(
        now: LocalDateTime = LocalDateTime.now(AlbertaTime.zone)
    ): Boolean {
        return !now.isBefore(registrationStart) &&
                now.isBefore(registrationEnd)
    }
}