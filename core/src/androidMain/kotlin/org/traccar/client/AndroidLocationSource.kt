package org.traccar.client

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

@SuppressLint("MissingPermission")
class AndroidLocationSource(
    scope: ComponentCoroutineScope,
    context: Context,
    config: Config,
    state: StateFlow<State>,
) : LocationSource {

    private val locationConfig = config.location.effective
    private val appContext = context.applicationContext
    private val locationManager: LocationManager = checkNotNull(appContext.getSystemService())

    override val positions = MutableSharedFlow<Position>(extraBufferCapacity = 64)

    private var listener: LocationListenerCompat? = null
    private var currentLocationCancellation: CancellationSignal? = null

    init {
        scope.observeState(state, State::locationMode, inactive = LocationMode.Off) { mode ->
            try {
                when (mode) {
                    LocationMode.Active -> ensureStarted()
                    LocationMode.Stationary -> ensureStopped(awaitFinalFix = true)
                    LocationMode.Off -> ensureStopped(awaitFinalFix = false)
                }
            } catch (e: SecurityException) {
                Log.log("Location permission missing: $e")
            } catch (e: IllegalStateException) {
                Log.log("Location provider unavailable: $e")
            }
        }
    }

    private fun ensureStarted() {
        if (listener != null) return
        startUpdates()
    }

    private suspend fun ensureStopped(awaitFinalFix: Boolean) {
        if (listener == null) return
        if (awaitFinalFix) {
            val finalFix = withTimeoutOrNull(LOCATION_FETCH_TIMEOUT) { awaitCurrentLocation() }
            finalFix?.let { positions.emit(it.toPosition()) }
        }
        stopUpdates()
    }

    override suspend fun fetchOnce(allowCached: Boolean): Position? = try {
        val fresh = withTimeoutOrNull(LOCATION_FETCH_TIMEOUT) { awaitCurrentLocation() }
        if (fresh != null) {
            fresh.toPosition()
        } else if (allowCached) {
            lastKnownPosition()
        } else {
            null
        }
    } catch (e: SecurityException) {
        Log.log("Location permission missing: $e")
        null
    } catch (e: IllegalStateException) {
        Log.log("Location provider unavailable: $e")
        null
    }

    override fun lastKnownPosition(): Position? = try {
        locationManager.getLastKnownLocation(locationConfig.accuracy.toAndroidProvider())?.toPosition()
    } catch (e: SecurityException) {
        Log.log("Location permission missing: $e")
        null
    } catch (e: IllegalStateException) {
        Log.log("Location provider unavailable: $e")
        null
    }

    private fun startUpdates() {
        val newListener = LocationListenerCompat { location ->
            positions.tryEmit(location.toPosition())
        }
        val provider = locationConfig.accuracy.toAndroidProvider()
        locationManager.requestLocationUpdates(
            provider,
            locationConfig.intervalSeconds * 1000L,
            locationConfig.distanceMeters.toFloat(),
            newListener,
            Looper.getMainLooper(),
        )
        listener = newListener
        Log.log("Location updates started provider=$provider")
    }

    private fun stopUpdates() {
        listener?.let {
            locationManager.removeUpdates(it)
            Log.log("Location updates stopped")
        }
        listener = null
    }

    private suspend fun awaitCurrentLocation(): Location? {
        currentLocationCancellation?.cancel()
        val signal = CancellationSignal()
        currentLocationCancellation = signal
        return try {
            suspendCancellableCoroutine { continuation ->
                LocationManagerCompat.getCurrentLocation(
                    locationManager,
                    locationConfig.accuracy.toAndroidProvider(),
                    signal,
                    ContextCompat.getMainExecutor(appContext),
                ) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
                continuation.invokeOnCancellation { signal.cancel() }
            }
        } finally {
            if (currentLocationCancellation === signal) currentLocationCancellation = null
        }
    }

    private fun Location.toPosition(): Position = Position(
        latitude = latitude,
        longitude = longitude,
        accuracy = accuracy.toDouble().takeIf { hasAccuracy() && it.isFinite() },
        time = time,
        altitude = altitude.takeIf { hasAltitude() && it.isFinite() },
        speed = speed.toDouble().takeIf { hasSpeed() && it.isFinite() },
        bearing = bearing.toDouble().takeIf { hasBearing() && it.isFinite() },
    )

    private fun Accuracy.toAndroidProvider(): String {
        val ordered = when (this) {
            Accuracy.HIGHEST, Accuracy.HIGH -> listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
            )
            Accuracy.MEDIUM, Accuracy.LOW -> listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
            )
        }
        val enabled = locationManager.getProviders(true)
        return ordered.firstOrNull { it in enabled }
            ?: enabled.firstOrNull()
            ?: throw IllegalStateException("No location provider available")
    }
}
