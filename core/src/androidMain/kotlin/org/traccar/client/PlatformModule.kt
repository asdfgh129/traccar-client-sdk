package org.traccar.client

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import kotlinx.coroutines.Job
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.traccar.client.db.Database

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
        Log.log("Using AndroidLocationSource")
        AndroidLocationSource(get(), get(), get(), get())
    }

    single { WakeLockHolder(get(), get(), get()) }
    single { AlarmHeartbeatTrigger(get(), get(), get(), get()) }
    single { PositionStationaryDetector(get(), get(), get(), get()) }
    single { ForegroundServiceHolder(get(), get(), get()) }

    single<List<SignalSource>> {
        val config = get<Config>()
        buildList {
            if (config.location.stopDetection) {
                add(get<PositionStationaryDetector>())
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
