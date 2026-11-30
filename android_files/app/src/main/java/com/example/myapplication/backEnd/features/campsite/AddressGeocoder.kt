package com.example.myapplication.features.campsite

/**
 * Looks up the coordinates of a campsite address independently of the platform geocoder.
 *
 * Registration and editing use this contract before attaching coordinates to [CampsiteLocation].
 *
 * Claude (Anthropic) assisted with drafting the geocoding interface in November 2026.
 *
 * @see com.example.myapplication.data.geocoding.AndroidAddressGeocoder
 */
interface AddressGeocoder {

    /**
     * Looks up the coordinates of [address], suspending while the lookup runs.
     *
     * @return Coordinates for the matching address, or `null` if it cannot be resolved.
     */
    suspend fun findCoordinates(address: String): Coordinates?
}

/**
 * A latitude and longitude, independent of any database or map library.
 *
 * @property latitude Degrees north (negative for south).
 * @property longitude Degrees east (negative for west).
 */
data class Coordinates(
    val latitude: Double,
    val longitude: Double
)