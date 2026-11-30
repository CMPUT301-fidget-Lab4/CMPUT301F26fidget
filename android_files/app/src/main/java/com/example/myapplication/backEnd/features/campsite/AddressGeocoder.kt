package com.example.myapplication.features.campsite

/**
 * Finds the coordinates of an address.
 *
 * This is the only thing the rest of the app knows about geocoding. The real
 * implementation (AndroidAddressGeocoder) uses Android's Geocoder; tests can use
 * a fake that returns fixed coordinates, and a different service (for example a
 * web API) could be swapped in without changing the models or screens.
 *
 * Citation: written with help from Claude (Anthropic), November 2026.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 02.01.02 (provide campsite details including map location) | major role
 *
 */
interface AddressGeocoder {

    /**
     * Looks up an address.
     *
     * Suspends while the lookup runs, so call it from a coroutine (for example
     * a controller's scope), never directly while drawing the UI.
     *
     * @param address The address to look up.
     * @return The coordinates, or null if the address can't be found or the
     * service is unavailable.
     */
    suspend fun findCoordinates(address: String): Coordinates?
}

/**
 * A latitude and longitude, independent of any database or map library.
 *
 * @param latitude Degrees north (negative for south).
 * @param longitude Degrees east (negative for west).
 */
data class Coordinates(
    val latitude: Double,
    val longitude: Double
)