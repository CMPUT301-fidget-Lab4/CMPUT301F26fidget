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

/** Maximum time to wait for the asynchronous Android geocoder callback. */
private const val GEOCODING_TIMEOUT_MILLIS = 15_000L

/**
 * Adapts Android's platform [Geocoder] to [AddressGeocoder]. A device or emulator
 * without a geocoding backend returns no match.
 *
 * Uses the listener API on Android 13 and later and an I/O dispatcher on older releases.
 * See the [Android Geocoder reference](https://developer.android.com/reference/android/location/Geocoder).
 *
 * The address lookup approach was adapted from Scott Johnson's July 22, 2020
 * [Stack Overflow answer](https://stackoverflow.com/a/63030701), licensed under
 * [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). The Kotlin adapter
 * uses a cancellable listener on Android 13 and later and runs the legacy lookup on
 * an I/O dispatcher. Claude (Anthropic) assisted with the refactor in November 2026.
 *
 * @param context Context used to obtain and retain the application context.
 * @param locale Preferred locale for returned address data.
 */
class AndroidAddressGeocoder(
    context: Context,
    private val locale: Locale = Locale.ENGLISH
) : AddressGeocoder {

    private val appContext = context.applicationContext

    /**
     * Looks up the first geocoding match for [address].
     *
     * @return Coordinates for the first match when both latitude and longitude are available,
     * or `null` for blank input, an unavailable service, a lookup failure, or a timeout on Android 13 and later.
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

    /**
     * Bridges the Android 13 listener to a cancellable suspension. A late callback is
     * ignored after the caller cancels or the enclosing timeout expires.
     */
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

    /** Runs the legacy lookup on the I/O dispatcher and converts I/O and input errors to `null`. */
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
