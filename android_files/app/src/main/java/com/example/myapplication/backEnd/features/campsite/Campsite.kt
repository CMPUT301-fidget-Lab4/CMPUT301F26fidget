package com.example.myapplication.features.campsite

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.lottery.Lottery
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties

/**
 * A campsite listing and the Firestore fields used to display it, check capacity, and apply its stay policies.
 *
 * [com.example.myapplication.data.firebase.CampsiteRepository] loads each listing by its name.
 * It attaches [lotteryCollection] and [bookingSchedules] in memory for the details and availability screens.
 * This class uses reference equality. The repository creates new listing instances for published snapshots.
 *
 * Claude (Anthropic) assisted with removing the model's Jetpack Compose dependency in November 2026.
 *
 * @property name The display name and Firestore document ID. Related records use it as their campsite ID.
 * @property location The address and any resolved coordinates, or `null` when unset.
 * @property description The listing description and amenities.
 * @property occupancy The maximum number of concurrent bookings counted per calendar day.
 * @property photo The Base64 listing photo, or an empty string when absent.
 * @property tags Keywords in their stored display order.
 * @property ownerID The device profile ID of the campsite owner.
 * @property rating The average maintained with [ratingTotal] and [ratingCount].
 * @property termsAndConditions The policies displayed for stays at the campsite.
 * @property inLottery Persisted listing flag. The details route also resolves the draw from [lotteryCollection].
 * @property ratingTotal The sum of stars on the campsite's ratings.
 * @property ratingCount The number of saved ratings.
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

    /** Creates a new listing instance and attaches the supplied relations for a repository snapshot. */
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

/** Trims tag labels, drops blanks, and keeps the casing and order of the first case-insensitive occurrence. */
internal fun normalizeCampsiteTags(tags: List<String>): List<String> =
    tags.map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy(String::lowercase)
