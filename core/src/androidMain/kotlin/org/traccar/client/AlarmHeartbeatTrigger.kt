package org.traccar.client

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.AlarmManagerCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AlarmHeartbeatTrigger(
    scope: ComponentCoroutineScope,
    context: Context,
    config: Config,
    private val state: StateFlow<State>,
) : SignalSource {

    private val intervalSeconds = config.location.heartbeatIntervalSeconds
    private val appContext = context.applicationContext
    private val alarmManager: AlarmManager = checkNotNull(appContext.getSystemService())
    private val createdAtElapsed = SystemClock.elapsedRealtime()

    override val signals = MutableSharedFlow<Signal>(extraBufferCapacity = 8)

    init {
        scope.launch {
            HeartbeatReceiver.events.collect { firedAt ->
                if (firedAt >= createdAtElapsed) {
                    signals.emit(Signal.HeartbeatTick)
                    if (state.value.enabled && state.value.paused) scheduleNext()
                } else {
                    Log.log("Ignoring stale heartbeat alarm")
                }
            }
        }
        scope.observeState(state, { it.enabled && it.paused }, inactive = false) { active ->
            if (active) scheduleNext() else cancelScheduled()
        }
    }

    private fun scheduleNext() {
        val triggerAt = SystemClock.elapsedRealtime() + intervalSeconds * 1000L
        AlarmManagerCompat.setAndAllowWhileIdle(
            alarmManager,
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            triggerAt,
            pendingIntent(),
        )
        Log.log("Heartbeat alarm scheduled in ${intervalSeconds}s")
    }

    private fun cancelScheduled() {
        alarmManager.cancel(pendingIntent())
        Log.log("Heartbeat alarm cancelled")
    }

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        appContext,
        0,
        Intent(appContext, HeartbeatReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class HeartbeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.log("Heartbeat alarm fired")
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (sharedTracker() != null) {
                    events.tryEmit(SystemClock.elapsedRealtime())
                } else {
                    Log.log("Heartbeat ignored - tracker not initialized")
                }
            } catch (e: Throwable) {
                Log.log("Heartbeat receiver failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        // Replay keeps a tick delivered when the alarm fires while the
        // component collector is starting; each trigger ignores events older
        // than its own creation time so a new tracker never replays old ticks.
        val events = MutableSharedFlow<Long>(replay = 1, extraBufferCapacity = 8)
    }
}
