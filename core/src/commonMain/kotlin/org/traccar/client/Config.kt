package org.traccar.client

import kotlinx.serialization.Serializable

@Serializable
data class Config(
    val serverUrl: String,
    val deviceId: String,
    val location: LocationConfig = LocationConfig(),
    val wakeLock: Boolean = false,
    val buffer: Boolean = true,
    @Deprecated("GMS has been removed; platform providers are always used")
    val preferPlatformProviders: Boolean = false,
    val notification: NotificationConfig = NotificationConfig(),
    val headers: Map<String, String> = emptyMap(),
    val udpHost: String? = null,
    val udpPort: Int? = null,
    val udpKeyId: Int? = 1,
    val udpKey: String? = null,
    val queueCapacity: Int = 2000,
    val queueTtlSeconds: Long = 604800L,
    val queueBatchSize: Int = 20,
    val maxUploadAttempts: Int = 5,
    val lowBatteryThreshold: Int = 20,
) {
    constructor(serverUrl: String, deviceId: String) : this(serverUrl, deviceId, LocationConfig())

    init {
        require(queueCapacity >= 1) { "queueCapacity must be at least 1" }
        require(queueTtlSeconds >= 0) { "queueTtlSeconds cannot be negative" }
        require(queueBatchSize in 1..queueCapacity) { "queueBatchSize must be 1..queueCapacity" }
        require(maxUploadAttempts >= 1) { "maxUploadAttempts must be at least 1" }
        require(lowBatteryThreshold in 0..100) { "lowBatteryThreshold must be 0..100" }
    }
}

@Serializable
data class NotificationConfig(
    val text: String = "Location tracking",
)

@Serializable
data class LocationConfig(
    val accuracy: Accuracy = Accuracy.MEDIUM,
    val distanceMeters: Int = 75,
    val intervalSeconds: Int = 300,
    val angleDegrees: Int = 0,
    val stopDetection: Boolean = true,
    val stopTimeoutSeconds: Int = 60,
    val stationaryRadiusMeters: Int = 50,
    val heartbeatIntervalSeconds: Int = 300,
)

@Serializable
enum class Accuracy {
    HIGHEST,
    HIGH,
    MEDIUM,
    LOW,
}

val LocationConfig.effective: LocationConfig
    get() = when {
        accuracy == Accuracy.HIGHEST -> copy(distanceMeters = 0, intervalSeconds = 0)
        distanceMeters > 0 -> copy(intervalSeconds = 0)
        else -> this
    }
