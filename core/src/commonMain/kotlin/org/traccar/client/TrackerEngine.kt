package org.traccar.client

import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class TrackerEngine internal constructor(
    private val stateStore: StateStore,
    private val queue: PositionQueue,
    private val network: NetworkMonitor,
    private val locationSource: LocationSource,
    signalSources: List<SignalSource>,
    private val processors: List<PositionProcessor>,
    private val uploader: Uploader,
    private val buffer: Boolean,
    private val batchSize: Int = 20,
    private val maxAttempts: Int = 5,
    scope: ComponentCoroutineScope,
    private val initialBackoff: Duration = 5.seconds,
    private val maxBackoff: Duration = 5.minutes,
) {
    private val mutex = Mutex()
    private val pipelineWakeUp = Channel<Unit>(Channel.CONFLATED)
    private val heartbeatPositions = MutableSharedFlow<Position>(extraBufferCapacity = 4)

    init {
        scope.launch { signalSources.map { it.signals }.merge().collect { handle(it) } }
        scope.launch { pipelineLoop() }
        scope.launch { syncLoop() }
    }

    suspend fun handle(signal: Signal) = mutex.withLock {
        when (signal) {
            Signal.StationaryEnter -> applyStationaryEnter()
            Signal.StationaryExit -> applyStationaryExit()
            Signal.HeartbeatTick -> applyHeartbeatTick()
        }
    }

    private suspend fun applyStationaryEnter() {
        val state = stateStore.state.value
        if (!state.enabled || state.paused) return
        Log.log("StationaryEnter: pausing")
        stateStore.update { it.copy(paused = true) }
    }

    private suspend fun applyStationaryExit() {
        val state = stateStore.state.value
        if (!state.enabled || !state.paused) return
        Log.log("StationaryExit: resuming")
        stateStore.update { it.copy(paused = false) }
    }

    private suspend fun applyHeartbeatTick() {
        val state = stateStore.state.value
        if (!state.enabled || !state.paused) return
        Log.log("HeartbeatTick")
        val now = Clock.System.now().toEpochMilliseconds()
        val fresh = locationSource.fetchOnce(allowCached = false)
        val position = if (fresh != null) {
            fresh.copy(time = now)
        } else {
            val cached = locationSource.lastKnownPosition()
            if (cached != null) {
                Log.log("Heartbeat using cached location")
                cached.copy(time = now, speed = 0.0, bearing = 0.0)
            } else {
                Log.log("Heartbeat without coordinates")
                Position(time = now)
            }
        }
        heartbeatPositions.emit(position.copy(heartbeat = true))
    }

    private suspend fun pipelineLoop() {
        merge(locationSource.positions, heartbeatPositions).collect { incoming ->
            if (!stateStore.state.value.enabled) return@collect
            var current: Position? = incoming
            for (processor in processors) {
                current = processor.process(current ?: break)
            }
            val final = current ?: return@collect
            if (buffer) {
                queue.enqueue(final)
                pipelineWakeUp.trySend(Unit)
            } else {
                uploader.upload(final)
            }
        }
    }

    private suspend fun syncLoop() {
        var backoff = initialBackoff
        var attempts = 0
        while (currentCoroutineContext().isActive) {
            val batch = queue.peekBatch(batchSize)
            when {
                batch.isEmpty() -> pipelineWakeUp.receive()
                !network.isOnline.value -> {
                    Log.log("Offline, waiting for network")
                    withTimeoutOrNull(30.seconds) { network.isOnline.first { it } }
                    Log.log("Network check finished")
                }
                uploader.uploadBatch(batch) -> {
                    queue.remove(batch.size)
                    backoff = initialBackoff
                    attempts = 0
                }
                else -> {
                    attempts++
                    if (attempts >= maxAttempts) {
                        Log.log("Dropping ${batch.size} positions after $attempts failed attempts")
                        queue.remove(batch.size)
                        attempts = 0
                        backoff = initialBackoff
                    } else {
                        val jitter = Random.nextLong(0, backoff.inWholeMilliseconds / 5 + 1)
                        val delayDuration = backoff + jitter.milliseconds
                        Log.log("Upload failed, retrying in $delayDuration")
                        delay(delayDuration)
                        backoff = (backoff * 2).coerceAtMost(maxBackoff)
                    }
                }
            }
        }
    }
}
