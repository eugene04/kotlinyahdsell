package com.gari.yahdsell2.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import androidx.core.content.ContextCompat
import com.gari.yahdsell2.shared.model.GeoLocation
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's location and free address lookups (Android's own geocoder, no API key). */
@Singleton
class Locator @Inject constructor(@ApplicationContext private val context: Context) {
    var lastKnown: GeoLocation? = null
        private set

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun current(): GeoLocation? {
        if (!hasPermission()) return lastKnown
        val client = LocationServices.getFusedLocationProviderClient(context)
        val location = runCatching {
            withTimeoutOrNull(10_000) {
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token).await()
            } ?: client.lastLocation.await()
        }.getOrNull()
        return location?.let { GeoLocation(it.latitude, it.longitude) }?.also { lastKnown = it } ?: lastKnown
    }

    @Suppress("DEPRECATION")
    suspend fun addressFor(location: GeoLocation): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        runCatching {
            Geocoder(context, Locale.getDefault()).getFromLocation(location.lat, location.lng, 1)?.firstOrNull()?.let { a ->
                listOfNotNull(a.thoroughfare ?: a.featureName, a.subLocality, a.locality ?: a.subAdminArea, a.countryName)
                    .distinct().joinToString(", ")
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    suspend fun search(place: String): GeoLocation? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent() || place.isBlank()) return@withContext null
        runCatching {
            Geocoder(context, Locale.getDefault()).getFromLocationName(place, 1)?.firstOrNull()?.let { GeoLocation(it.latitude, it.longitude) }
        }.getOrNull()
    }
}
