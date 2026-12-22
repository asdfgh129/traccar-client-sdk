package org.traccar.client

import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class CoalescingLocationSource(
    private val delegate: LocationSource,
) : LocationSource {

    override val positions = delegate.positions

    private val mutex = Mutex()
    private var cached: Pair<Long, Position>? = null

    override suspend fun fetchOnce(allowCached: Boolean): Position? = mutex.withLock {
        val now = Clock.System.now().toEpochMilliseconds()
        if (allowCached) {
            cached?.let { (time, position) ->
                if (now - time < CACHE_DURATION.inWholeMilliseconds) {
                    return@withLock position
                }
            }
        }
        val position = delegate.fetchOnce(allowCached)
        if (position != null) {
            cached = now to position
        }
        position
    }

    override fun lastKnownPosition(): Position? = delegate.lastKnownPosition()

    private companion object {
        val CACHE_DURATION = 10.seconds
    }
}
