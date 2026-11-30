package com.example.myapplication.campsite

import android.location.Geocoder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.data.geocoding.AndroidAddressGeocoder
import com.example.myapplication.features.campsite.CampsiteLocation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented tests for [AndroidAddressGeocoder], which looks up real addresses
 * with Android's Geocoder.
 *
 * These need a device or emulator with a geocoding service and internet access.
 * Tests that use the service are skipped when the device has none.
 */
@RunWith(AndroidJUnit4::class)
class AndroidAddressGeocoderTest {

    private val knownAddress = "1600 Amphitheatre Parkway, Mountain View, CA, USA"
    private val banffAddress = "Banff National Park, Alberta, Canada"
    private val nonsenseAddress = "asdkjhqwe zxcmnb 99999999"

    private val geocoder = AndroidAddressGeocoder(
        InstrumentationRegistry.getInstrumentation().targetContext
    )

    /** Skips service-dependent cases unless Android reports a geocoder and a known lookup succeeds. */
    private fun requireGeocoder() {
        assumeTrue("This device does not provide a geocoder.", Geocoder.isPresent())
        val reachable = runBlocking { geocoder.findCoordinates(knownAddress) != null }
        assumeTrue("The geocoding service is not reachable from this device.", reachable)
    }

    @Test
    fun knownAddress_isFound() = runBlocking {
        requireGeocoder()

        assertNotNull(geocoder.findCoordinates(knownAddress))
    }

    @Test
    fun knownAddress_isNearExpectedCoordinates() = runBlocking {
        requireGeocoder()

        val coordinates = geocoder.findCoordinates(knownAddress)!!

        // Google HQ is roughly at 37.42, -122.08.
        assertEquals(37.42, coordinates.latitude, 0.1)
        assertEquals(-122.08, coordinates.longitude, 0.1)
    }

    @Test
    fun banffAddress_isFound() = runBlocking {
        requireGeocoder()

        assertNotNull(geocoder.findCoordinates(banffAddress))
    }

    @Test
    fun nonsenseAddress_isNotFound() = runBlocking {
        requireGeocoder()

        assertNull(geocoder.findCoordinates(nonsenseAddress))
    }

    /** Blank input is rejected without requiring a working Android geocoding service. */
    @Test
    fun blankAddress_isNotFound() = runBlocking {
        // Returns null before contacting the service, so this runs on any device.
        assertNull(geocoder.findCoordinates(""))
        assertNull(geocoder.findCoordinates("   "))
    }

    /** A successful lookup supplies a valid coordinate pair while preserving the original address. */
    @Test
    fun foundCoordinates_makeLocationValid() = runBlocking {
        requireGeocoder()

        val coordinates = geocoder.findCoordinates(banffAddress)!!
        val location = CampsiteLocation(banffAddress).withCoordinates(coordinates)

        assertTrue(location.isValid)
        assertEquals(banffAddress, location.address)
    }
}