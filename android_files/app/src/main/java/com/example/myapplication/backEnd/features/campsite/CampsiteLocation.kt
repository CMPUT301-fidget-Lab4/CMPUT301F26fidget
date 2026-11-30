package com.example.myapplication.features.campsite

import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.GeoPoint

/**
 * A campsite's address and, once it has been looked up, its coordinates.
 *
 * This class only holds location data. Finding coordinates for an address is
 * done by an [AddressGeocoder]. Registration looks up the new address, and the edit
 * route looks up an address when the owner changes it. Both use [withCoordinates] to
 * attach the result before asking the repository to save the listing.
 *
 * Outstanding issue: geoPoint uses Firestore's GeoPoint type so existing campsite
 * documents keep loading unchanged. Replacing it with [Coordinates] would remove
 * the last Firestore type here, but needs the repository to convert both ways.
 *
 * Citation: refactored with help from Claude (Anthropic), November 2026, to move
 * geocoding out of the model.
 *
 * @param address The address the owner entered.
 * @param geoPoint The address's latitude and longitude, or null if it hasn't been found.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 02.01.02 (provide campsite details including location and map location) | implements
 * US 01.01.04 (see campsite summary including location) | major role
 * US 01.01.02 (filter campsites by location) | major role
 *
 */
data class CampsiteLocation(
    var address: String = "",
    var geoPoint: GeoPoint? = null
) {
    /** true once the address has coordinates. Calculated, so it isn't saved to Firestore. */
    @get:Exclude
    val isValid: Boolean
        get() = geoPoint != null

    /**
     * A copy of this location with the given coordinates.
     *
     * @param coordinates The coordinates found for [address].
     */
    fun withCoordinates(coordinates: Coordinates): CampsiteLocation =
        copy(geoPoint = GeoPoint(coordinates.latitude, coordinates.longitude))
}