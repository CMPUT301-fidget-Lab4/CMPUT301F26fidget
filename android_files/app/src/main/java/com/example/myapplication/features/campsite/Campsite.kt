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
 * saves campsites, and notifies the screens when they change.
 *
 * The lotteries and booking schedules a campsite is part of are attached by the
 * repository after loading. They are not stored in the campsite's own document.
 *
 * This is a regular class rather than a data class on purpose: campsites and lotteries
 * refer to each other, and each campsite is one shared object that the repository
 * updates in place, so campsites are compared by identity.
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
class Campsite(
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
     * Set by the repository; not saved in the campsite document.
     */
    @get:Exclude
    var lotteryCollection: List<Lottery> = emptyList()

    /**
     * Booking schedules of every lottery that includes this campsite.
     * Set by the repository; not saved in the campsite document.
     */
    @get:Exclude
    var bookingSchedules: List<BookingSchedule<*>> = emptyList()
}