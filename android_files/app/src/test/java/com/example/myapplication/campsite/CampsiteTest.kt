package com.example.myapplication.campsite

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.campsite.normalizeCampsiteTags
import com.example.myapplication.features.lottery.Lottery
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

/**
 * Exercises [Campsite] defaults, tag normalization, mutable details, and Firestore getter annotations on the JVM.
 *
 * Related lotteries and booking schedules are non-null lists and default to empty.
 * Claude (Anthropic) assisted with updating these tests after the campsite model moved
 * to non-null lists for related lotteries and booking schedules in November 2026.
 */
class CampsiteTest {

    private lateinit var campsite: Campsite

    @Before
    fun setUp() {
        campsite = Campsite(
            name = "Lakeview",
            description = "A quiet lakeside campsite",
            occupancy = 4,
            ownerID = "owner-123"
        )
    }

    private fun makeLottery(id: String = "lottery-1"): Lottery = Lottery(
        id = id,
        ownerId = "owner-123",
        campsiteIds = listOf("Lakeview"),
        numWinners = 2,
        waitlistCapacity = 10
    )

    private fun makeSchedule(lotteryId: String = "lottery-1"): BookingSchedule<Lottery> = BookingSchedule(
        registration = makeLottery(lotteryId),
        bookingStart = LocalDateTime.of(2035, 7, 1, 0, 0),
        bookingEnd = LocalDateTime.of(2035, 7, 8, 0, 0)
    )

    // -------------------- Construction --------------------

    @Test
    fun defaultConstructor_hasExpectedValues() {
        val emptyCampsite = Campsite()

        assertEquals("", emptyCampsite.name)
        assertNull(emptyCampsite.location)
        assertEquals("", emptyCampsite.description)
        assertEquals(0, emptyCampsite.occupancy)
        assertEquals("", emptyCampsite.photo)
        assertTrue(emptyCampsite.tags.isEmpty())
        assertEquals("", emptyCampsite.ownerID)
        assertEquals(0.0, emptyCampsite.rating, 0.0001)
        assertEquals("", emptyCampsite.termsAndConditions)
        assertFalse(emptyCampsite.inLottery)
        assertEquals(0L, emptyCampsite.ratingTotal)
        assertEquals(0L, emptyCampsite.ratingCount)
        assertTrue(emptyCampsite.lotteryCollection.isEmpty())
        assertTrue(emptyCampsite.bookingSchedules.isEmpty())
    }

    @Test
    fun constructor_storesAllProvidedDetails() {
        val coordinates = GeoPoint(53.5461, -113.4937)
        val location = CampsiteLocation(
            address = "Edmonton, Alberta",
            geoPoint = coordinates
        )

        val fullCampsite = Campsite(
            name = "Pine Ridge",
            location = location,
            description = "Forest site with a fire pit",
            occupancy = 6,
            photo = "photo-reference",
            tags = listOf("forest", "hiking"),
            ownerID = "device-456",
            rating = 4.5,
            termsAndConditions = "No fires after 10 PM",
            inLottery = true,
            ratingTotal = 9,
            ratingCount = 2
        )

        assertEquals("Pine Ridge", fullCampsite.name)
        assertSame(location, fullCampsite.location)
        assertEquals("Edmonton, Alberta", fullCampsite.location?.address)
        assertEquals(coordinates, fullCampsite.location?.geoPoint)
        assertEquals("Forest site with a fire pit", fullCampsite.description)
        assertEquals(6, fullCampsite.occupancy)
        assertEquals("photo-reference", fullCampsite.photo)
        assertEquals(listOf("forest", "hiking"), fullCampsite.tags)
        assertEquals("device-456", fullCampsite.ownerID)
        assertEquals(4.5, fullCampsite.rating, 0.0001)
        assertEquals("No fires after 10 PM", fullCampsite.termsAndConditions)
        assertTrue(fullCampsite.inLottery)
        assertEquals(9L, fullCampsite.ratingTotal)
        assertEquals(2L, fullCampsite.ratingCount)
    }

    @Test
    fun constructor_withOnlyRequiredDetails_usesDefaultsForOtherFields() {
        assertEquals("Lakeview", campsite.name)
        assertEquals("A quiet lakeside campsite", campsite.description)
        assertEquals(4, campsite.occupancy)
        assertEquals("owner-123", campsite.ownerID)
        assertNull(campsite.location)
        assertEquals("", campsite.photo)
        assertTrue(campsite.tags.isEmpty())
        assertEquals(0.0, campsite.rating, 0.0001)
    }

    /** Trimmed, case-insensitive duplicate tags preserve the spelling and order of their first occurrence. */
    @Test
    fun tagsKeepFirstSpellingAndOrder() {
        assertEquals(
            listOf("Forest", "pet friendly"),
            normalizeCampsiteTags(listOf(" Forest ", "", "forest", "pet friendly", " PET FRIENDLY "))
        )
    }

    // -------------------- Mutable Details --------------------

    @Test
    fun rating_canBeUpdatedMoreThanOnce() {
        campsite.rating = 3.5
        assertEquals(3.5, campsite.rating, 0.0001)

        campsite.rating = 4.75
        assertEquals(4.75, campsite.rating, 0.0001)
    }

    @Test
    fun ratingTotals_canBeUpdated() {
        campsite.ratingTotal = 12
        campsite.ratingCount = 3

        assertEquals(12L, campsite.ratingTotal)
        assertEquals(3L, campsite.ratingCount)
    }

    @Test
    fun termsAndConditions_canBeAddedAndReplaced() {
        campsite.termsAndConditions = "No pets"
        assertEquals("No pets", campsite.termsAndConditions)

        campsite.termsAndConditions = "Pets allowed on leash"
        assertEquals("Pets allowed on leash", campsite.termsAndConditions)
    }

    @Test
    fun termsAndConditions_canBeCleared() {
        campsite.termsAndConditions = "Quiet hours after 10 PM"
        campsite.termsAndConditions = ""

        assertEquals("", campsite.termsAndConditions)
    }

    // -------------------- Lottery State --------------------

    @Test
    fun inLottery_startsFalseAndCanBeToggled() {
        assertFalse(campsite.inLottery)

        campsite.inLottery = true
        assertTrue(campsite.inLottery)

        campsite.inLottery = false
        assertFalse(campsite.inLottery)
    }

    @Test
    fun lotteryCollection_startsEmpty() {
        assertTrue(campsite.lotteryCollection.isEmpty())
    }

    @Test
    fun lotteryCollection_canStoreMultipleLotteries() {
        val first = makeLottery("lottery-1")
        val second = makeLottery("lottery-2")
        val lotteries = listOf(first, second)

        campsite.lotteryCollection = lotteries

        assertSame(lotteries, campsite.lotteryCollection)
        assertEquals(2, campsite.lotteryCollection.size)
        assertEquals(
            listOf("lottery-1", "lottery-2"),
            campsite.lotteryCollection.map { it.id }
        )
        assertTrue(campsite.lotteryCollection.contains(first))
    }

    @Test
    fun lotteryCollection_canBeReplacedAndCleared() {
        campsite.lotteryCollection = listOf(makeLottery("old"))
        campsite.lotteryCollection = listOf(makeLottery("new"))

        assertEquals("new", campsite.lotteryCollection.single().id)

        campsite.lotteryCollection = emptyList()
        assertTrue(campsite.lotteryCollection.isEmpty())
    }

    /** Attaching related lotteries is independent of the persisted current-lottery flag. */
    @Test
    fun changingLotteryCollection_doesNotAutomaticallyChangeInLottery() {
        campsite.lotteryCollection = listOf(makeLottery())
        assertFalse(campsite.inLottery)

        campsite.inLottery = true
        campsite.lotteryCollection = emptyList()
        assertTrue(campsite.inLottery)
    }

    // -------------------- Booking Schedules --------------------

    @Test
    fun bookingSchedules_startsEmpty() {
        assertTrue(campsite.bookingSchedules.isEmpty())
    }

    @Test
    fun bookingSchedules_canStoreARealSchedule() {
        val schedule = makeSchedule()
        val schedules = listOf(schedule)

        campsite.bookingSchedules = schedules

        assertSame(schedules, campsite.bookingSchedules)
        assertSame(schedule, campsite.bookingSchedules.single())
        assertEquals("lottery-1", schedule.registration.id)
    }

    @Test
    fun bookingSchedules_canBeReplaced() {
        val first = makeSchedule("lottery-1")
        val second = makeSchedule("lottery-2")

        campsite.bookingSchedules = listOf(first, second)
        assertEquals(2, campsite.bookingSchedules.size)
        assertSame(second, campsite.bookingSchedules[1])

        campsite.bookingSchedules = listOf(second)
        assertSame(second, campsite.bookingSchedules.single())
    }

    @Test
    fun bookingSchedules_canBeCleared() {
        campsite.bookingSchedules = listOf(makeSchedule())
        campsite.bookingSchedules = emptyList()

        assertTrue(campsite.bookingSchedules.isEmpty())
    }

    /** The linked schedule retains the new booking after its dates are reserved. */
    @Test
    fun storedBookingSchedule_retainsBookings() {
        val schedule = makeSchedule()
        campsite.bookingSchedules = listOf(schedule)

        val booking = BookingSchedule.Booking(
            entrantId = "entrant-1",
            campsiteId = campsite.name,
            startDate = LocalDateTime.of(2035, 7, 2, 0, 0),
            endDate = LocalDateTime.of(2035, 7, 4, 0, 0)
        )

        assertTrue(schedule.addBooking(booking, occupancy = campsite.occupancy))
        assertEquals(1, schedule.getBookings().size)
        assertSame(schedule, campsite.bookingSchedules.single())
        assertSame(booking, schedule.getBookings().single())
    }

    // -------------------- Identity --------------------

    @Test
    fun campsitesWithSameDetails_areDifferentObjects() {
        // Each campsite is one shared object updated in place, so it is compared by identity.
        val first = Campsite(name = "Lakeview", occupancy = 4, ownerID = "owner-123")
        val second = Campsite(name = "Lakeview", occupancy = 4, ownerID = "owner-123")

        assertNotEquals(first, second)
        assertEquals(first, first)
    }

    // -------------------- Object Independence --------------------

    @Test
    fun updatingOneCampsite_doesNotChangeAnother() {
        val another = Campsite(name = "Pine Ridge", occupancy = 2)

        campsite.rating = 4.8
        campsite.termsAndConditions = "No pets"
        campsite.inLottery = true
        campsite.lotteryCollection = listOf(makeLottery())
        campsite.bookingSchedules = listOf(makeSchedule())

        assertEquals(0.0, another.rating, 0.0001)
        assertEquals("", another.termsAndConditions)
        assertFalse(another.inLottery)
        assertTrue(another.lotteryCollection.isEmpty())
        assertTrue(another.bookingSchedules.isEmpty())
        assertEquals(2, another.occupancy)
    }

    // -------------------- Firestore Annotations --------------------

    /** Repository-assembled lottery relationships stay out of the serialized campsite document. */
    @Test
    fun lotteryCollection_getterIsExcludedFromFirestore() {
        val getter = Campsite::class.java.getMethod("getLotteryCollection")
        assertTrue(getter.isAnnotationPresent(Exclude::class.java))
    }

    /** Related schedules have separate persistence and are excluded from campsite serialization. */
    @Test
    fun bookingSchedules_getterIsExcludedFromFirestore() {
        val getter = Campsite::class.java.getMethod("getBookingSchedules")
        assertTrue(getter.isAnnotationPresent(Exclude::class.java))
    }

    @Test
    fun inLottery_getterIsNotExcludedFromFirestore() {
        val getter = Campsite::class.java.getMethod("getInLottery")
        assertFalse(getter.isAnnotationPresent(Exclude::class.java))
    }

    /** The aggregate total and count remain serializable for later average updates. */
    @Test
    fun ratingTotals_areSavedToFirestore() {
        val total = Campsite::class.java.getMethod("getRatingTotal")
        val count = Campsite::class.java.getMethod("getRatingCount")

        assertFalse(total.isAnnotationPresent(Exclude::class.java))
        assertFalse(count.isAnnotationPresent(Exclude::class.java))
    }
}
