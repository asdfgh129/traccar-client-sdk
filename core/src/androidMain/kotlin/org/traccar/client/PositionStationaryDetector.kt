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

    private val _signals = MutableSharedFlow<Signal>(extraBufferCapacity = 8)
    override val signals: Flow<Signal> = _signals

    private val lock = Any()
    private var anchor: Position? = stateStore.state.value.lastAcceptedLocation
    private var anchorTime = Clock.System.now().toEpochMilliseconds()

    private val stopTimeoutMs = config.location.stopTimeoutSeconds.coerceAtLeast(1) * 1000L

    // Movement polling is intentionally independent from the heartbeat interval.
    // It also stays short enough that movement is noticed soon after a pause.
    private val pollInterval = (config.location.stopTimeoutSeconds / 2)
        .coerceIn(MIN_POLL_SECONDS, MAX_POLL_SECONDS) * 1000L

    // Never require more movement to leave stationary than the configured
    // reporting distance; otherwise a moved device can stay paused.
    private val stationaryRadiusMeters = run {
        val configured = config.location.stationaryRadiusMeters.coerceAtLeast(1).toDouble()
        val reportingDistance = config.location.distanceMeters
        if (reportingDistance > 0) {
            minOf(configured, reportingDistance.coerceAtLeast(1).toDouble())
        } else {
            configured
        }
    }

    init {
        scope.launch {
            locationSource.positions.collect { observe(it, Clock.System.now().toEpochMilliseconds()) }
        }
        // Location updates stop while stationary, so poll a fresh fix to detect
        // movement and emit StationaryExit. While active, poll after the stop
        // timeout when the provider stops delivering updates (for example with a
        // distance filter) so StationaryEnter can still be emitted.
        scope.launch {
            while (currentCoroutineContext().isActive) {
                delay(pollInterval)
                val state = stateStore.state.value
                if (!state.enabled) {
                    continue
                }
                val now = Clock.System.now().toEpochMilliseconds()
                if (!state.paused && !stopTimeoutElapsed(now)) {
                    continue
                }
                val fresh = locationSource.fetchOnce(allowCached = false)
                if (fresh != null) {
                    observe(fresh, Clock.System.now().toEpochMilliseconds())
                } else if (state.paused) {
                    Log.log("Stationary poll skipped - no fresh location")
                } else {
                    Log.log("Stationary check skipped - no fresh location")
                }
            }
        }
    }

    private fun stopTimeoutElapsed(now: Long): Boolean = synchronized(lock) {
        val current = anchor ?: return false
        current.latitude != null && current.longitude != null && now - anchorTime >= stopTimeoutMs
    }

    private fun observe(position: Position, now: Long) {
        if (position.latitude == null || position.longitude == null) return
        synchronized(lock) {
            val current = anchor
            if (current == null) {
                anchor = position
                anchorTime = now
                return
            }
            if (position.distanceTo(current) > stationaryRadiusMeters) {
                anchor = position
                anchorTime = now
                if (stateStore.state.value.paused) {
                    _signals.tryEmit(Signal.StationaryExit)
                }
                return
            }
            if (!stateStore.state.value.paused && now - anchorTime >= stopTimeoutMs) {
                _signals.tryEmit(Signal.StationaryEnter)
            }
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

    private companion object {
        const val MIN_POLL_SECONDS = 15
        const val MAX_POLL_SECONDS = 60
    }
}
