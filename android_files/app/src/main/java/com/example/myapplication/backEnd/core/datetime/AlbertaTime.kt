package com.example.myapplication.core.datetime

import java.time.ZoneOffset

/**
 * Supplies the fixed UTC−06:00 offset used for current and future application dates.
 *
 * A fixed offset keeps deadline, stay, and eligibility calculations consistent on devices whose
 * time-zone database still applies the former winter clock change to `America/Edmonton`.
 *
 * See [Alberta's time system](https://www.alberta.ca/albertas-new-time-system-abt) for the policy behind the offset.
 */
object AlbertaTime {
    /** Shared offset used when comparing lottery deadlines, reservation stays and feedback eligibility times. */
    val zone: ZoneOffset = ZoneOffset.ofHours(-6)
}
