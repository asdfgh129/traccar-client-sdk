package org.traccar.client

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.traccar.client.db.Database

private fun playServicesAvailable(context: Context): Boolean =
    GoogleApiAvailability.getInstance()
        .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

internal actual fun platformModule(): Module = module {
    single<Context> { applicationContext }
    single<SqlDriver> {
        AndroidSqliteDriver(Database.Schema, get(), "tracker.db").also { driver ->
            get<ComponentCoroutineScope>().coroutineContext[Job]?.invokeOnCompletion { driver.close() }
        }
    }
    single { HttpClient(Android).also { client ->
        get<ComponentCoroutineScope>().coroutineContext[Job]?.invokeOnCompletion { client.close() }
    } }
    single<Uploader> {
        val config = get<Config>()
        when {
            config.udpHost.isNullOrBlank() && config.udpKey.isNullOrBlank() -> HttpUploader(config, get())
            config.udpHost.isNullOrBlank() || config.udpKey.isNullOrBlank() -> DisabledUploader()
            else -> UdpUploader(config, get(), get())
        }
    }
    single<NetworkMonitor> { AndroidNetworkMonitor(get(), get()) }
    single { AndroidPowerState(get()) }
    single<PositionProcessor> { AndroidBatteryProcessor(get()) }

    single<LocationSource>(named("platform")) {
        val context = get<Context>()
        val config = get<Config>()
        val useFused = !config.preferPlatformProviders && playServicesAvailable(context)
        Log.log("Using ${if (useFused) "Fused" else "Android"}LocationSource")
        if (useFused) {
            FusedLocationSource(get(), get(), get(), get())
        } else {
            AndroidLocationSource(get(), get(), get(), get())
        }
    }

    single { ActivityRecognitionDetector(get(), get(), get(), get()) }
    single { GeofenceDetector(get(), get(), get(), get(), get()) }
    single { WakeLockHolder(get(), get(), get()) }
    single { AlarmHeartbeatTrigger(get(), get(), get(), get()) }
    single { PositionStationaryDetector(get(), get(), get(), get()) }
    single { ForegroundServiceHolder(get(), get(), get()) }

    single<List<SignalSource>> {
        val config = get<Config>()
        val available = playServicesAvailable(get<Context>())
        if (config.location.stopDetection && !available) {
            Log.log("Using platform stop detection: Google Play Services unavailable")
        }
        buildList {
            if (config.location.stopDetection) {
                if (available) {
                    add(get<ActivityRecognitionDetector>())
                    add(get<GeofenceDetector>())
                } else {
                    add(get<PositionStationaryDetector>())
                }
                if (config.location.heartbeatIntervalSeconds > 0) {
                    add(get<AlarmHeartbeatTrigger>())
                }
            }
            if (config.wakeLock) {
                add(get<WakeLockHolder>())
            }
            add(get<ForegroundServiceHolder>())
        }
    }
}
