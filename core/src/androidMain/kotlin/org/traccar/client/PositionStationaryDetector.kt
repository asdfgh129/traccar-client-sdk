package org.traccar.client

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.cos

internal class PositionStationaryDetector(
    private val config: Config,
    private val stateStore: StateStore,
    private val locationSource: LocationSource,
    scope: CoroutineScope,
) : SignalSource {

    private val _signals = MutableSharedFlow<Signal>(extraBufferCapacity = 1)
    override val signals: Flow<Signal> = _signals

    @Volatile
    private var anchor: Position? = null
    private var anchorTime = 0L

    private val pollInterval = (
        config.location.heartbeatIntervalSeconds.takeIf { it > 0 }
            ?: config.location.stopTimeoutSeconds.coerceIn(30, 300)
        ) * 1000L

    init {
        scope.launch {
            locationSource.positions.collect { observe(it, Clock.System.now().toEpochMilliseconds()) }
        }
        // Location updates are stopped while stationary, so poll a single fix
        // to detect movement and emit StationaryExit instead of staying paused.
        scope.launch {
            while (currentCoroutineContext().isActive) {
                delay(pollInterval)
                val state = stateStore.state.value
                if (state.enabled && state.paused) {
                    val fresh = locationSource.fetchOnce(allowCached = false)
                    if (fresh != null) {
                        observe(fresh, Clock.System.now().toEpochMilliseconds())
                    } else {
                        Log.log("Stationary poll skipped - no fresh location")
                    }
                }
            }
        }
    }

    private fun observe(position: Position, now: Long) {
        val current = anchor
        if (current == null || position.distanceTo(current) > config.location.stationaryRadiusMeters) {
            anchor = position
            anchorTime = now
            if (stateStore.state.value.paused) {
                _signals.tryEmit(Signal.StationaryExit)
            }
            return
        }
        val elapsed = now - anchorTime
        if (!stateStore.state.value.paused && elapsed >= config.location.stopTimeoutSeconds * 1000L) {
            _signals.tryEmit(Signal.StationaryEnter)
        }
    }

    private fun Position.distanceTo(other: Position): Double {
        val latitude = latitude ?: return Double.MAX_VALUE
        val longitude = longitude ?: return Double.MAX_VALUE
        val otherLatitude = other.latitude ?: return Double.MAX_VALUE
        val otherLongitude = other.longitude ?: return Double.MAX_VALUE
        val latDiff = (latitude - otherLatitude) * 111_320.0
        val meanLat = Math.toRadians((latitude + otherLatitude) / 2.0)
        val lonDiff = (longitude - otherLongitude) * 111_320.0 * cos(meanLat)
        return kotlin.math.sqrt(latDiff * latDiff + lonDiff * lonDiff)
    }
}
