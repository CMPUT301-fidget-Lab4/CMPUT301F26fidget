package com.example.myapplication.data.geocoding

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.myapplication.features.campsite.AddressGeocoder
import com.example.myapplication.features.campsite.Coordinates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

private const val GEOCODING_TIMEOUT_MILLIS = 15_000L

/**
 * Looks up addresses with Android's built-in Geocoder.
 *
 * This is the Android-specific side of [AddressGeocoder]: it is the only class
 * that talks to the geocoding service, so CampsiteLocation can stay a plain model.
 *
 * On Android 13 (API 33) and newer it uses the asynchronous Geocoder API. On older
 * versions it uses the older blocking call on a background thread, so it never
 * freezes the UI.
 *
 * Outstanding issue: some devices and emulators have no geocoding backend; then
 * every lookup returns null, which callers should show as "address not found".
 *
 * Citations:
 * - Original lookup approach adapted from: <answer author>, answer to "Convert
 *   address to geo coordinates in Android", Stack Overflow, <answer date>,
 *   https://stackoverflow.com/questions/63030562/convert-address-to-geo-coordinates-in-android,
 *   licensed under CC BY-SA 4.0.
 * - Android Geocoder documentation: https://developer.android.com/reference/android/location/Geocoder
 * - Refactored into this class with help from Claude (Anthropic), November 2026.
 *
 * @param context Any context; only its application context is kept.
 * @param locale The language used to read addresses.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 * US 02.01.02 (provide campsite details including location and map) | major role
 *
 */
class AndroidAddressGeocoder(
    context: Context,
    private val locale: Locale = Locale.ENGLISH
) : AddressGeocoder {

    private val appContext = context.applicationContext

    /**
     * Returns latitude and longitude from the first matching address, or null for an empty address,
     * an unavailable geocoder, or a result without coordinates. On Android 13 and later the callback
     * has a timeout. Earlier releases run the blocking lookup on an I/O dispatcher.
     */
    override suspend fun findCoordinates(address: String): Coordinates? {
        if (address.isBlank() || !Geocoder.isPresent()) {
            return null
        }

        val geocoder = Geocoder(appContext, locale)

        val match: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            withTimeoutOrNull(GEOCODING_TIMEOUT_MILLIS) {
                findWithListener(geocoder, address)
            }
        } else {
            findBlocking(geocoder, address)
        }

        if (match == null || !match.hasLatitude() || !match.hasLongitude()) {
            return null
        }

        return Coordinates(match.latitude, match.longitude)
    }

    /** Android 13+: the Geocoder calls back when it's done. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun findWithListener(geocoder: Geocoder, address: String): Address? =
        suspendCancellableCoroutine { continuation ->
            try {
                geocoder.getFromLocationName(address, 1, object : Geocoder.GeocodeListener {
                    /** Delivers the first address match if the caller is still waiting. */
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (continuation.isActive) continuation.resume(addresses.firstOrNull())
                    }

                    /** Completes a pending lookup with null when the Android geocoder reports a failure. */
                    override fun onError(errorMessage: String?) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                })
            } catch (e: IllegalArgumentException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    /** Older Android: the call blocks, so run it on a background thread. */
    private suspend fun findBlocking(geocoder: Geocoder, address: String): Address? =
        withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(address, 1)?.firstOrNull()
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }
}
