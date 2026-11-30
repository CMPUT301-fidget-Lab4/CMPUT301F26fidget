package com.example.myapplication.features.campsite

import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.GeoPoint

/**
 * Stores the address and its optional Firestore coordinates. Registration and editing use
 * [AddressGeocoder] to resolve new addresses and [withCoordinates] to attach the result.
 *
 * Claude (Anthropic) assisted with moving geocoding out of this model in November 2026.
 *
 * @property address The address entered on the campsite form.
 * @property geoPoint Latitude and longitude in the persisted Firestore format, or `null` before resolution.
 */
data class CampsiteLocation(
    var address: String = "",
    var geoPoint: GeoPoint? = null
) {
    /** Indicates whether coordinates have been attached. This computed property is excluded from Firestore. */
    @get:Exclude
    val isValid: Boolean
        get() = geoPoint != null

    /**
     * Returns a copy of this location with [coordinates] converted to its stored [GeoPoint] format.
     *
     * @throws IllegalArgumentException if the latitude or longitude is outside the valid range for a [GeoPoint].
     */
    fun withCoordinates(coordinates: Coordinates): CampsiteLocation =
        copy(geoPoint = GeoPoint(coordinates.latitude, coordinates.longitude))
}