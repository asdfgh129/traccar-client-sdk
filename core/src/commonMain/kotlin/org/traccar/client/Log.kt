package org.traccar.client

import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

internal object Log {

    @Volatile
    var store: LogStore? = null

    @Volatile
    var retention: Int = 5000

    @Volatile
    var retentionDays: Int = 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val writes = AtomicInteger()

    fun log(message: String) {
        scope.launch {
            // Logging is best-effort: during updateConfig the old SQLite driver
            // is closed while teardown logs are still in flight. An uncaught
            // exception here would kill the whole app process, so never throw.
            try {
                val target = store ?: return@launch
                target.insert(message)
                if (writes.incrementAndGet() % 100 == 0) {
                    val cutoff = Clock.System.now().toEpochMilliseconds() - retentionDays * 86_400_000L
                    target.trim(retention)
                    target.trimBefore(cutoff)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Ignore: store may be closed or temporarily unavailable.
            }
        }
    }
}
