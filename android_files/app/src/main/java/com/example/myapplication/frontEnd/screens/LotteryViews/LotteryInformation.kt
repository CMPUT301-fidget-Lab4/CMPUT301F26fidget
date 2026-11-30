package com.example.myapplication.frontEnd.screens.LotteryViews

import com.example.myapplication.features.lottery.Lottery
import java.time.LocalDateTime

/** Formats membership against the configured capacity. Nonpositive capacity permits an unlimited waitlist. */
internal fun waitlistSummary(lottery: Lottery): String {
    val count = lottery.waitlist.size
    return if (lottery.waitlistCapacity > 0) {
        "Waitlist: $count / ${lottery.waitlistCapacity} joined" +
            if (count >= lottery.waitlistCapacity) " (full)" else ""
    } else "Waitlist: $count joined (no limit)"
}

/**
 * Summarizes the draw and registration window without evaluating entry eligibility.
 *
 * @param now Alberta-local time used to check the inclusive start and exclusive end.
 */
internal fun lotteryRegistrationStatus(lottery: Lottery, now: LocalDateTime): String = when {
    lottery.drawn -> "Lottery drawn"
    now.isBefore(lottery.period.registrationStart) -> "Registration has not opened"
    !now.isBefore(lottery.period.registrationEnd) -> "Registration closed"
    else -> "Registration open"
}
