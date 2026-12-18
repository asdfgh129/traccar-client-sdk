package org.traccar.client

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.cos

internal class PositionStationaryDetector(
    private val config: Config,
    private val stateStore: StateStore,
    positions: Flow<Position>,
    scope: CoroutineScope,
) : SignalSource {

    private val _signals = MutableSharedFlow<Signal>(extraBufferCapacity = 1)
    override val signals: Flow<Signal> = _signals

    private var anchor: Position? = null
    private var anchorTime = 0L

    init {
        scope.launch {
            positions.collect { position ->
                val current = anchor
                val now = Clock.System.now().toEpochMilliseconds()
                if (current == null || position.distanceTo(current) > config.location.stationaryRadiusMeters) {
                    anchor = position
                    anchorTime = now
                    if (stateStore.state.value.paused) {
                        _signals.tryEmit(Signal.StationaryExit)
                    }
                    return@collect
                }
                val elapsed = now - anchorTime
                if (!stateStore.state.value.paused && elapsed >= config.location.stopTimeoutSeconds * 1000L) {
                    _signals.tryEmit(Signal.StationaryEnter)
                }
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
}
