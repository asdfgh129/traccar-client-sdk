package org.traccar.client

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

internal fun coreModule(): Module = module {
    single { ConfigStore(get()) }
    single<PositionQueue> { DatabaseQueue(get(), get()) }
    single<LocationSource> { CoalescingLocationSource(get(named("platform"))) }
    single<Flow<Position>> { get<LocationSource>().positions }
    single<StateFlow<State>> { get<StateStore>().state }
    single { ComponentCoroutineScope() }
    single<CoroutineScope> { get<ComponentCoroutineScope>() }

    single { LocationFilter(get(), get()) }

    single {
        TrackerEngine(
            stateStore = get(),
            queue = get(),
            network = get(),
            locationSource = get(),
            signalSources = get(),
            processors = listOf(get<LocationFilter>(), get()),
            uploader = get(),
            buffer = get<Config>().buffer,
            batchSize = get<Config>().queueBatchSize,
            maxAttempts = get<Config>().maxUploadAttempts,
            scope = get(),
        )
    }

    single {
        Tracker(
            config = get(),
            stateStore = get(),
            locationSource = get(),
            batteryProcessor = get(),
            uploader = get(),
            componentScope = get(),
        )
    }
}

internal expect fun platformModule(): Module
