package com.example.myapplication.campsite

import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.campsite.Coordinates
import com.google.firebase.firestore.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises location values, validity, and coordinate replacement on Android.
 *
 * @see CampsiteLocation
 * @see AndroidAddressGeocoderTest
 */
class CampsiteLocationTest {

    private val banffAddress = "Banff National Park, Alberta, Canada"
    private val edmonton = Coordinates(53.5461, -113.4937)

    @Test
    fun defaultConstructor_hasDefaultValues() {
        val location = CampsiteLocation()

        assertEquals("", location.address)
        assertNull(location.geoPoint)
        assertFalse(location.isValid)
    }

    @Test
    fun constructorStoresAddress() {
        val location = CampsiteLocation(banffAddress)

        assertEquals(banffAddress, location.address)
    }

    @Test
    fun addressWithoutCoordinates_isNotValid() {
        val location = CampsiteLocation(banffAddress)

        assertFalse(location.isValid)
        assertNull(location.geoPoint)
    }

    @Test
    fun emptyAddress_isNotValid() {
        val location = CampsiteLocation("")

        assertFalse(location.isValid)
        assertNull(location.geoPoint)
    }

    @Test
    fun constructor_withGeoPoint_isValid() {
        val point = GeoPoint(53.5461, -113.4937)

        val location = CampsiteLocation("Edmonton, Alberta", point)

        assertEquals(point, location.geoPoint)
        assertTrue(location.isValid)
    }

    @Test
    fun withCoordinates_setsGeoPoint() {
        val location = CampsiteLocation("Edmonton, Alberta").withCoordinates(edmonton)

        assertNotNull(location.geoPoint)
        assertEquals(53.5461, location.geoPoint!!.latitude, 0.0)
        assertEquals(-113.4937, location.geoPoint!!.longitude, 0.0)
        assertTrue(location.isValid)
    }

    @Test
    fun withCoordinates_keepsAddress() {
        val location = CampsiteLocation(banffAddress).withCoordinates(edmonton)

        assertEquals(banffAddress, location.address)
    }

    /** Attaching known coordinates creates a separate valid location and leaves the original unresolved. */
    @Test
    fun withCoordinates_doesNotChangeOriginal() {
        val original = CampsiteLocation("Edmonton, Alberta")

        original.withCoordinates(edmonton)

        assertNull(original.geoPoint)
        assertFalse(original.isValid)
    }

    @Test
    fun withCoordinates_replacesExistingGeoPoint() {
        val location = CampsiteLocation("Edmonton, Alberta", GeoPoint(1.0, 2.0))
            .withCoordinates(edmonton)

        assertEquals(53.5461, location.geoPoint!!.latitude, 0.0)
        assertEquals(-113.4937, location.geoPoint!!.longitude, 0.0)
    }

    /** Copying the address alone leaves the coordinate unset. */
    @Test
    fun changingAddress_doesNotLookItUp() {
        val location = CampsiteLocation()

        location.address = banffAddress

        assertEquals(banffAddress, location.address)
        assertNull(location.geoPoint)
        assertFalse(location.isValid)
    }

    @Test
    fun sameValues_areEqual() {
        val first = CampsiteLocation("Edmonton, Alberta").withCoordinates(edmonton)
        val second = CampsiteLocation("Edmonton, Alberta").withCoordinates(edmonton)

        assertEquals(first, second)
    }
}