/*
 * OpenAI Codex generated most of the campsite search, filtering, and map logic tests.
 * https://openai.com/codex/
 */

package com.example.myapplication.campsite

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.campsite.Coordinates
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteMapViewport
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteSearchFilters
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteSearchQuery
import com.example.myapplication.frontEnd.screens.campsiteViews.SearchCampsite
import com.example.myapplication.frontEnd.screens.campsiteViews.nearestFirst
import com.example.myapplication.frontEnd.screens.campsiteViews.searchCampsites
import com.example.myapplication.frontEnd.screens.campsiteViews.visibleCampsitePins
import com.google.firebase.firestore.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.LocalDate

/** Exercises campsite matching, stay availability, location ordering, and map visibility. */
class CampsiteSearchTest {
    /** The lakeside site at the lower capacity boundary. */
    private val shore = Campsite(name = "Pine Lake", occupancy = 4, tags = listOf("Lakeside"))

    /** The treed site at the upper capacity boundary. */
    private val meadow = Campsite(name = "Pine Meadow", occupancy = 8, tags = listOf("Treed"))

    /** The higher-capacity lakeside site with a different name prefix. */
    private val riverside = Campsite(name = "River Bend", occupancy = 10, tags = listOf("Lakeside"))

    /** The fixture catalog in its original browse order. */
    private val catalog = linkedMapOf("river" to riverside, "shore" to shore, "meadow" to meadow)

    /** Empty and whitespace-only queries keep the original catalog order. */
    @Test fun blankSearchPreservesCatalogOrder() {
        assertEquals(listOf("river", "shore", "meadow"), searchCampsites(catalog, CampsiteSearchQuery()).ids())
        assertEquals(listOf("river", "shore", "meadow"), searchCampsites(catalog, CampsiteSearchQuery(" \t ")).ids())
    }

    /** Normalized name prefixes rank ahead of matches elsewhere in the name. */
    @Test fun partialNamesIgnoreCaseAndExtraSpacesAndRankPrefixMatchesFirst() {
        val sites = linkedMapOf(
            "contains" to Campsite(name = "Upper Pine Lake"),
            "prefix-north" to Campsite(name = "Pine  Lake North"),
            "unrelated" to Campsite(name = "Evergreen Valley"),
            "prefix-south" to Campsite(name = "PINE LAKE SOUTH")
        )

        val matches = searchCampsites(sites, CampsiteSearchQuery(" \tpiNe   \u00a0la "))

        assertEquals(listOf("prefix-north", "prefix-south", "contains"), matches.ids())
        assertTrue(searchCampsites(sites, CampsiteSearchQuery("Aspen")).isEmpty())
    }

    /** A suggestion binds to its campsite ID until the user edits the query. */
    @Test fun selectingADuplicateNameUsesTheSelectedCampsiteId() {
        val sites = linkedMapOf(
            "edmonton" to Campsite(name = "Pine Lake", location = CampsiteLocation(address = "Edmonton, AB")),
            "calgary" to Campsite(name = "Pine Lake", location = CampsiteLocation(address = "Calgary, AB"))
        )
        val query = CampsiteSearchQuery("pine")
        val matches = searchCampsites(sites, query)

        assertEquals(listOf("Edmonton, AB", "Calgary, AB"), matches.map { it.campsite.location?.address })
        val selection = query.select(matches.last())
        assertEquals("Pine Lake", selection.text)
        assertEquals(listOf("calgary"), searchCampsites(sites, selection).ids())
        assertEquals(listOf("edmonton", "calgary"), searchCampsites(sites, selection.edit("Pine La")).ids())
    }

    /** Clearing a suggestion resets the name while retaining active tag and capacity bounds. */
    @Test fun clearingASelectionRestoresTheActiveFilterResults() {
        val filters = CampsiteSearchFilters(tags = setOf("Lakeside"), minimum = "4")
        val query = CampsiteSearchQuery("pine")
        val selection = query.select(searchCampsites(catalog, query, filters).single())

        val cleared = selection.edit("")

        assertNull(cleared.selectedId)
        assertEquals(listOf("river", "shore"), searchCampsites(catalog, cleared, filters).ids())
    }

    /** A campsite must satisfy every active name, tag, capacity, and date criterion. */
    @Test fun nameTagsCapacityAndDatesWorkTogether() {
        val sites = linkedMapOf(
            "match" to Campsite(name = "Pine Lake", occupancy = 6, tags = listOf("Waterfront", "Treed")),
            "wrong-name" to Campsite(name = "River Bend", occupancy = 6, tags = listOf("Waterfront", "Treed")),
            "wrong-tag" to Campsite(name = "Pine Meadow", occupancy = 6, tags = listOf("Waterfront")),
            "too-small" to Campsite(name = "Pine Creek", occupancy = 3, tags = listOf("Waterfront", "Treed")),
            "no-window" to Campsite(name = "Pine Ridge", occupancy = 6, tags = listOf("Waterfront", "Treed"))
        )
        val night = LocalDate.of(2030, 7, 10)
        val filters = CampsiteSearchFilters(
            tags = setOf("waterfront", "TREED"), minimum = "4", maximum = "8", firstNight = night
        )
        val schedules = sites.keys.filter { it != "no-window" }.associateWith { id ->
            listOf(schedule(id, night, night.plusDays(1)))
        }

        assertEquals(listOf("match"), searchCampsites(sites, CampsiteSearchQuery("pine"), filters, schedules).ids())
    }

    /** Each capacity bound works independently and includes sites exactly on the boundary. */
    @Test fun eitherCapacityBoundWorksAloneAndBothAreInclusive() {
        val browse = CampsiteSearchQuery()
        val minimumOnly = CampsiteSearchFilters(minimum = "8")
        val maximumOnly = CampsiteSearchFilters(maximum = "8")
        val range = CampsiteSearchFilters(minimum = "4", maximum = "8")
        val exact = CampsiteSearchFilters(minimum = "8", maximum = "8")

        assertEquals(listOf("river", "meadow"), searchCampsites(catalog, browse, minimumOnly).ids())
        assertEquals(listOf("shore", "meadow"), searchCampsites(catalog, browse, maximumOnly).ids())
        assertEquals(listOf("shore", "meadow"), searchCampsites(catalog, browse, range).ids())
        assertEquals(listOf("meadow"), searchCampsites(catalog, browse, exact).ids())
    }

    /** Reversed bounds produce a validation message and equal bounds remain valid. */
    @Test fun reversedCapacityBoundsHaveValidationMessage() {
        assertEquals(
            "Minimum capacity cannot exceed maximum capacity.",
            CampsiteSearchFilters(minimum = "9", maximum = "8").validationMessage
        )
        assertNull(CampsiteSearchFilters(minimum = "8", maximum = "8").validationMessage)
        assertNull(CampsiteSearchFilters(minimum = "8").validationMessage)
        assertNull(CampsiteSearchFilters(maximum = "8").validationMessage)
    }

    /** A range includes its last night and requires room throughout the stay. */
    @Test fun aRangeIncludesTheLastNightAndChecksRoomOnAnInteriorNight() {
        val first = LocalDate.of(2030, 7, 10)
        val last = first.plusDays(2)
        val sites = linkedMapOf(
            "available" to Campsite(name = "Available", occupancy = 1),
            "ends-too-soon" to Campsite(name = "Ends too soon", occupancy = 1),
            "full-in-middle" to Campsite(name = "Full in middle", occupancy = 1)
        )
        val fullInMiddle = schedule("full-in-middle", first, last.plusDays(1)).apply {
            restoreBooking(
                BookingSchedule.Booking(
                    entrantId = "another-camper",
                    campsiteId = "full-in-middle",
                    startDate = first.plusDays(1).atStartOfDay(),
                    endDate = last.atStartOfDay()
                )
            )
        }
        val schedules = mapOf(
            "available" to listOf(schedule("available", first, last.plusDays(1))),
            "ends-too-soon" to listOf(schedule("ends-too-soon", first, last)),
            "full-in-middle" to listOf(fullInMiddle)
        )

        val range = searchCampsites(
            sites, CampsiteSearchQuery(), CampsiteSearchFilters(firstNight = first, lastNight = last), schedules
        )
        val lastNightOnly = searchCampsites(
            sites, CampsiteSearchQuery(), CampsiteSearchFilters(firstNight = last), schedules
        )

        assertEquals(listOf("available"), range.ids())
        assertEquals(listOf("available", "full-in-middle"), lastNightOnly.ids())
    }

    /** One booking window must cover the entire stay, even when other windows touch. */
    @Test fun adjacentLotterySchedulesCannotBeCombinedIntoOneStay() {
        val first = LocalDate.of(2030, 7, 10)
        val last = first.plusDays(1)
        val filters = CampsiteSearchFilters(firstNight = first, lastNight = last)
        val schedules = mapOf("shore" to listOf(schedule("shore", first, last), schedule("shore", last, last.plusDays(1))))

        assertTrue(searchCampsites(catalog, CampsiteSearchQuery("pine"), filters, schedules).isEmpty())
    }

    /** A rebooked reservation in another schedule still occupies a space during the search range. */
    @Test fun rebookedStayFromAnotherScheduleCountsAgainstRangeCapacity() {
        val first = LocalDate.of(2030, 7, 10)
        val checkout = first.plusDays(2)
        val rebooked = schedule("shore", first.minusDays(9), first.minusDays(7)).apply {
            restoreBooking(
                BookingSchedule.Booking(
                    entrantId = "rebooked-camper",
                    campsiteId = "shore",
                    startDate = first.plusDays(1).atStartOfDay(),
                    endDate = checkout.atStartOfDay()
                )
            )
        }
        val sites = mapOf("shore" to Campsite(name = "Pine Lake", occupancy = 1))
        val filters = CampsiteSearchFilters(firstNight = first, lastNight = first.plusDays(1))
        val openWindow = schedule("shore", first, checkout)
        val query = CampsiteSearchQuery("Pine")

        assertEquals(listOf("shore"), searchCampsites(sites, query, filters, mapOf("shore" to listOf(openWindow))).ids())
        assertTrue(searchCampsites(sites, query, filters, mapOf("shore" to listOf(openWindow, rebooked))).isEmpty())
    }

    /** Unloaded schedules retain other matches and a loaded empty catalog returns zero date matches. */
    @Test fun unloadedAvailabilityPreservesOtherMatchesAndLoadedEmptyAvailabilityDoesNot() {
        val filters = CampsiteSearchFilters(minimum = "5", firstNight = LocalDate.of(2030, 7, 10))
        val query = CampsiteSearchQuery("pine")

        assertEquals(listOf("meadow"), searchCampsites(catalog, query, filters, schedules = null).ids())
        assertTrue(searchCampsites(catalog, query, filters, schedules = emptyMap()).isEmpty())
    }

    /** Unavailable coordinates retain search order and distance sorting includes unmapped sites. */
    @Test fun absentDeviceLocationLeavesOrdinarySearchOrderAndNearbySortKeepsUnmappedSites() {
        val sites = linkedMapOf(
            "far" to locatedCampsite("Pine Far", GeoPoint(51.17, -115.57)),
            "missing" to Campsite(name = "Pine Valley"),
            "near" to locatedCampsite("Pine Near", GeoPoint(53.54, -113.49)),
            "unrelated" to locatedCampsite("River Bend", GeoPoint(53.55, -113.49))
        )
        val matches = searchCampsites(sites, CampsiteSearchQuery("pine"))

        assertEquals(listOf("far", "missing", "near"), matches.nearestFirst(null).ids())
        assertEquals(listOf("far", "missing", "near"), matches.nearestFirst(Coordinates(Double.NaN, 0.0)).ids())
        assertEquals(listOf("near", "far", "missing"), matches.nearestFirst(Coordinates(53.55, -113.49)).ids())
    }

    /** Different viewport bounds change pin visibility while search retains campsites with unusable coordinates. */
    @Test fun zoomingAndPanningUpdateVisiblePinsWhileUnmappedSitesStayInSearch() {
        val nonFinite = mock(GeoPoint::class.java)
        `when`(nonFinite.latitude).thenReturn(Double.NaN)
        val outOfRange = mock(GeoPoint::class.java)
        `when`(outOfRange.longitude).thenReturn(181.0)
        val sites = linkedMapOf(
            "edmonton" to locatedCampsite("Edmonton Woods", GeoPoint(53.54, -113.49)),
            "banff" to locatedCampsite("Banff Woods", GeoPoint(51.17, -115.57)),
            "address-only" to locatedCampsite("Aspen Woods", null),
            "no-location" to Campsite(name = "Willow Woods"),
            "invalid-latitude" to locatedCampsite("Birch Woods", nonFinite),
            "invalid-longitude" to locatedCampsite("Spruce Woods", outOfRange),
            "unmatched" to locatedCampsite("River Bend", GeoPoint(53.54, -113.48))
        )
        val matches = searchCampsites(sites, CampsiteSearchQuery("woods"))
        val wide = CampsiteMapViewport(-90.0, -180.0, 90.0, 180.0)
        val edmonton = CampsiteMapViewport(53.0, -114.0, 54.0, -113.0)
        val banff = CampsiteMapViewport(51.0, -116.0, 52.0, -115.0)

        assertEquals(sites.keys.filter { it != "unmatched" }, matches.ids())
        assertEquals(listOf("edmonton", "banff"), visibleCampsitePins(matches, wide).ids())
        assertEquals(listOf("edmonton"), visibleCampsitePins(matches, edmonton).ids())
        assertEquals(listOf("banff"), visibleCampsitePins(matches, banff).ids())
    }

    /** A viewport crossing the date line includes matches on both sides. */
    @Test fun viewportCanCrossTheInternationalDateLine() {
        val sites = linkedMapOf(
            "east" to locatedCampsite("East", GeoPoint(0.0, 179.0)),
            "west" to locatedCampsite("West", GeoPoint(0.0, -179.0)),
            "outside" to locatedCampsite("Outside", GeoPoint(0.0, 0.0))
        )
        val matches = searchCampsites(sites, CampsiteSearchQuery())
        val viewport = CampsiteMapViewport(-10.0, 170.0, 10.0, -170.0)

        assertEquals(listOf("east", "west"), visibleCampsitePins(matches, viewport).ids())
    }

    /** Creates a campsite with an address and optional map coordinates. */
    private fun locatedCampsite(name: String, coordinates: GeoPoint?) =
        Campsite(name = name, location = CampsiteLocation(address = name, geoPoint = coordinates))

    /** Creates a lottery booking window from [firstNight] through the night before [checkout]. */
    private fun schedule(id: String, firstNight: LocalDate, checkout: LocalDate) = BookingSchedule(
        registration = Lottery(id = "$id-$firstNight", ownerId = "owner", campsiteIds = listOf(id)),
        bookingStart = firstNight.atStartOfDay(),
        bookingEnd = checkout.atStartOfDay()
    )

    /** Extracts campsite IDs in result order for assertions. */
    private fun List<SearchCampsite>.ids() = map(SearchCampsite::id)
}
