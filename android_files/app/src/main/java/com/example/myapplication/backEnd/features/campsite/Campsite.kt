package com.example.myapplication.features.campsite

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.lottery.Lottery
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties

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
 * Campsites are compared by identity because campsites and lotteries can refer to each other.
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
 * @param tags Ordered keywords stored as a Firestore array. Defaults to an empty list.
 * @param ownerID Device ID of the owner. The owner list checks this field when resolving profile campsite IDs.
 * @param rating The average rating, kept up to date by FeedbackRepository.
 * @param termsAndConditions The rules and policies for staying at the campsite.
 * @param inLottery Stored flag for an active lottery. The details route uses [lotteryCollection]
 * to identify the actual draw and check whether the signed-in user can join it.
 * @param ratingTotal Sum of all ratings' stars, used to update [rating].
 * @param ratingCount Number of ratings, used to update [rating].
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 02.01.02 (provide campsite details including name, location, description, maximum occupancy, optional image, and tags) | implements
 * US 01.01.04 (see campsite summary: name, location, maximum occupancy, rating) | implements
 * US 01.01.05 & 02.01.04 (view campsite details) | major role
 * US 02.01.01 (register a campsite) | major role
 * US 02.01.03 (update campsite details) | major role
 * US 01.13.01 (give a rating) | major role
 * US 02.11.01 (confirm campsite rules and policies) | major role
 *
 */
@IgnoreExtraProperties
class Campsite(
    val name: String = "",
    val location: CampsiteLocation? = null,
    val description: String = "",
    val occupancy: Int = 0,
    val photo: String = "",
    val tags: List<String> = emptyList(),
    val ownerID: String = "",
    var rating: Double = 0.0,
    var termsAndConditions: String = "",
    var inLottery: Boolean = false,
    var ratingTotal: Long = 0,
    var ratingCount: Long = 0
) {
    /**
     * Current and past lotteries whose participating campsite IDs include this document.
     * The repository attaches these records after loading them. Selecting a campsite then lets
     * its details route resolve the draw ID to send with a join or leave request.
     */
    @get:Exclude
    var lotteryCollection: List<Lottery> = emptyList()

    /**
     * Booking schedules of every lottery that includes this campsite.
     * Set by the repository; not saved in the campsite document.
     */
    @get:Exclude
    var bookingSchedules: List<BookingSchedule<*>> = emptyList()

    /** Captures the listing and its current relations for a repository snapshot. */
    internal fun copyWithRelations(lotteries: List<Lottery>, schedules: List<BookingSchedule<*>>): Campsite =
        Campsite(
            name = name,
            location = location,
            description = description,
            occupancy = occupancy,
            photo = photo,
            tags = tags,
            ownerID = ownerID,
            rating = rating,
            termsAndConditions = termsAndConditions,
            inLottery = inLottery,
            ratingTotal = ratingTotal,
            ratingCount = ratingCount
        ).also {
            it.lotteryCollection = lotteries
            it.bookingSchedules = schedules
        }
}

/** Cleans up tag labels while retaining the order and spelling of each first entry. */
internal fun normalizeCampsiteTags(tags: List<String>): List<String> =
    tags.map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy(String::lowercase)
