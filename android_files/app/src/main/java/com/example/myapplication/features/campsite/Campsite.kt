package com.example.myapplication.features.campsite

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.lottery.Lottery
import com.google.firebase.firestore.Exclude

/**
 * A campsite that a campsite owner lists and an admin can manage.
 *
 * Stores the campsite's information: location, capacity, owner, rating, and
 * terms and conditions. It is a plain model: it doesn't depend on the UI library,
 * and it doesn't read or write the database itself. CampsiteRepository loads and
 * saves campsites; controllers expose them to the screens.
 *
 * The lotteries and booking schedules a campsite is part of are attached by the
 * repository after loading (see [withRelations]). They are not stored in the
 * campsite's own document, and they are left out of equals()/hashCode() so that
 * campsites and lotteries, which refer to each other, can still be compared.
 *
 * Outstanding issues:
 * - The campsite name is used as its document ID, so renaming a campsite breaks its
 *   links to lotteries, reservations, ratings and reviews. A generated ID (UUID)
 *   would fix this but needs a data migration.
 * - @get:Exclude still ties this model to Firestore; removing it would need the
 *   repository to convert documents manually.
 *
 * Citation: refactored with help from Claude (Anthropic), November 2026, to remove
 * the dependency on Jetpack Compose.
 *
 * @param name The campsite's name, also its document ID.
 * @param location The campsite's address and coordinates, or null when unset.
 * @param description A description of the campsite and its amenities.
 * @param occupancy The maximum number of people the campsite holds.
 * @param photo The campsite's photo as a Base64 string.
 * @param tags Keywords describing the campsite.
 * @param ownerID Device ID of the campsite's owner.
 * @param rating The average rating, kept up to date by FeedbackRepository.
 * @param termsAndConditions The rules and policies for staying at the campsite.
 * @param inLottery true while the campsite has an undrawn lottery.
 * @param ratingTotal Sum of all ratings' stars, used to update [rating].
 * @param ratingCount Number of ratings, used to update [rating].
 */
data class Campsite(
    val name: String = "",
    val location: CampsiteLocation? = null,
    val description: String = "",
    val occupancy: Int = 0,
    val photo: String = "",
    val tags: String = "",
    val ownerID: String = "",
    var rating: Double = 0.0,
    var termsAndConditions: String = "",
    var inLottery: Boolean = false,
    var ratingTotal: Long = 0,
    var ratingCount: Long = 0
) {
    /**
     * Current and past lotteries that include this campsite.
     * Attached by the repository; not saved in the campsite document.
     */
    @get:Exclude
    var lotteryCollection: List<Lottery> = emptyList()

    /**
     * Booking schedules of every lottery that includes this campsite.
     * Attached by the repository; not saved in the campsite document.
     */
    @get:Exclude
    var bookingSchedules: List<BookingSchedule<*>> = emptyList()

    /**
     * A new copy of this campsite with its lotteries and booking schedules attached.
     *
     * Returns a new object rather than changing this one, so whoever holds the
     * list of campsites can replace the old object and observers notice the change.
     *
     * @param lotteries The lotteries that include this campsite.
     * @param schedules The booking schedules of those lotteries.
     */
    fun withRelations(
        lotteries: List<Lottery>,
        schedules: List<BookingSchedule<*>>
    ): Campsite = copy().also {
        it.lotteryCollection = lotteries
        it.bookingSchedules = schedules
    }
}