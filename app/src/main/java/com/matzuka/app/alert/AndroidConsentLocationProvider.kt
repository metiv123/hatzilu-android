package com.matzuka.app.alert

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

class AndroidConsentLocationProvider(private val context: Context) : ConsentLocationProvider {
    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(): IncidentLocation? {
        val granted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val manager = context.getSystemService(LocationManager::class.java)
        val provider = when {
            runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
            runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) -> LocationManager.NETWORK_PROVIDER
            else -> return lastKnown(manager)
        }
        return withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine { continuation ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val cancellation = CancellationSignal()
                    val executor = Executors.newSingleThreadExecutor()
                    continuation.invokeOnCancellation { cancellation.cancel(); executor.shutdownNow() }
                    manager.getCurrentLocation(provider, cancellation, executor) { location ->
                        executor.shutdown()
                        if (continuation.isActive) continuation.resume(location?.toIncident())
                    }
                } else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resume(location.toIncident())
                        }
                    }
                    continuation.invokeOnCancellation { manager.removeUpdates(listener) }
                    @Suppress("DEPRECATION") manager.requestSingleUpdate(provider, listener, null)
                }
            }
        } ?: lastKnown(manager)
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(manager: LocationManager): IncidentLocation? = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull(Location::getTime)?.toIncident()
    private fun Location.toIncident() = IncidentLocation(latitude, longitude)
}
