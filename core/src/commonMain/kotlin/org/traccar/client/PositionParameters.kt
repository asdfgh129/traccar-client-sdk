package org.traccar.client

import io.ktor.http.Parameters
import kotlin.math.round

internal fun positionParameters(config: Config, position: Position): Parameters = Parameters.build {
    append("id", config.deviceId)
    position.latitude?.let { append("lat", it.toString()) }
    position.longitude?.let { append("lon", it.toString()) }
    append("timestamp", (position.time / 1000).toString())
    position.accuracy?.let { append("accuracy", it.toString()) }
    position.altitude?.let { append("altitude", it.toString()) }
    position.speed?.let { append("speed", it.toKnots().toString()) }
    position.bearing?.let { append("bearing", it.toString()) }
    position.battery?.let { append("batt", it.toString()) }
    position.charging?.let { append("charge", it.toString()) }
    position.alarm?.let { append("alarm", it) }
}

private fun Double.toKnots(): Double = round(this * 1.94384 * 100) / 100
