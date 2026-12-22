package org.traccar.traccar_client_sdk

import android.content.Context
import android.util.Base64
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.traccar.client.Accuracy
import org.traccar.client.Config
import org.traccar.client.LocationConfig
import org.traccar.client.NotificationConfig
import org.traccar.client.requestPosition
import org.traccar.client.sendSealedUdp
import org.traccar.client.sharedTracker
import org.traccar.client.startTracking

class TraccarClientSdkPlugin :
    FlutterPlugin,
    MethodCallHandler {

    private lateinit var channel: MethodChannel
    private lateinit var context: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        channel = MethodChannel(binding.binaryMessenger, "traccar_client_sdk")
        channel.setMethodCallHandler(this)
    }

    override fun onMethodCall(call: MethodCall, result: Result) {
        when (call.method) {
            "init" -> scope.launchHandler(result) {
                sharedTracker(parseConfig(call.arguments as Map<*, *>))
                null
            }
            "setConfig" -> scope.launchHandler(result) {
                sharedTracker()!!.updateConfig(parseConfig(call.arguments as Map<*, *>))
                null
            }
            "start" -> scope.launchHandler(result) {
                sharedTracker()!!.startTracking(context)
                null
            }
            "stop" -> scope.launchHandler(result) {
                sharedTracker()?.stop()
                null
            }
            "requestPosition" -> scope.launchHandler(result) {
                val alarm = (call.arguments as? Map<*, *>)?.get("alarm") as? String
                sharedTracker()?.requestPosition(context, alarm) ?: false
            }
            "isTracking" -> scope.launchHandler(result) {
                sharedTracker()?.state?.value?.enabled ?: false
            }
            "getLogs" -> scope.launchHandler(result) {
                val args = call.arguments as? Map<*, *>
                val since = (args?.get("sinceMs") as? Number)?.toLong() ?: 0L
                sharedTracker()?.getLogs(since)?.map {
                    mapOf("time" to it.time, "message" to it.message)
                } ?: emptyList<Map<String, Any>>()
            }
            "clearLogs" -> scope.launchHandler(result) {
                sharedTracker()?.clearLogs()
                null
            }
            "sendSealed" -> scope.launchHandler(result) {
                val args = call.arguments as Map<*, *>
                val host = args["host"] as String
                val port = (args["port"] as Number).toInt()
                val keyId = (args["keyId"] as? Number)?.toInt() ?: 1
                val key = try {
                    Base64.decode(args["key"] as String, Base64.DEFAULT)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("UDP key must be base64", e)
                }
                val payload = args["payload"] as String
                val delays = (args["delaysMs"] as? List<*>)?.map {
                    (it as Number).toLong()
                } ?: listOf(0L)
                sendSealedUdp(host, port, keyId, key, payload, delays)
            }
            else -> result.notImplemented()
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        scope.cancel()
    }

    private fun CoroutineScope.launchHandler(result: Result, block: suspend () -> Any?) {
        launch {
            val outcome = withTimeoutOrNull(30_000L) {
                try {
                    Pair(block(), null)
                } catch (e: Throwable) {
                    Pair(null, e)
                }
            }
            try {
                when {
                    outcome == null -> result.error("Timeout", "Method call timed out", null)
                    outcome.second != null -> {
                        val error = outcome.second!!
                        result.error(error::class.simpleName ?: "error", error.message, null)
                    }
                    else -> result.success(outcome.first)
                }
            } catch (_: IllegalStateException) {
                // Engine detached before the result could be delivered.
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseConfig(args: Map<*, *>): Config {
        val location = args["location"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val notification = args["notification"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val serverUrl = (args["serverUrl"] as? String)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("serverUrl is required")
        val deviceId = (args["deviceId"] as? String)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("deviceId is required")
        val headers = (args["headers"] as? Map<*, *>)
            ?.entries
            ?.associate { it.key.toString() to it.value.toString() }
            ?: emptyMap()
        val config = Config(
            serverUrl = serverUrl,
            headers = headers,
            deviceId = deviceId,
            location = LocationConfig(
                accuracy = parseAccuracy(location["accuracy"]),
                distanceMeters = location.intValue("distanceMeters", 75).coerceAtLeast(0),
                intervalSeconds = location.intValue("intervalSeconds", 300).coerceAtLeast(0),
                angleDegrees = location.intValue("angleDegrees", 0).coerceIn(0, 360),
                stopDetection = location.boolValue("stopDetection", true),
                stopTimeoutSeconds = location.intValue("stopTimeoutSeconds", 60).coerceAtLeast(1),
                stationaryRadiusMeters = location.intValue("stationaryRadiusMeters", 50).coerceAtLeast(1),
                heartbeatIntervalSeconds = location.intValue("heartbeatIntervalSeconds", 300).coerceAtLeast(0),
            ),
            wakeLock = args.boolValue("wakeLock", false),
            buffer = args.boolValue("buffer", true),
            preferPlatformProviders = args.boolValue("preferPlatformProviders", false),
            notification = NotificationConfig(
                text = (notification["text"] as? String)?.takeIf { it.isNotBlank() }
                    ?: NotificationConfig().text,
            ),
        )

        val udpHost = (args["udpHost"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val udpPort = args.intValueOrNull("udpPort")
        val udpKeyId = args.intValueOrNull("udpKeyId") ?: 1
        val udpKey = (args["udpKey"] as? String)?.takeIf { it.isNotBlank() }
        val udpComplete = udpHost != null && udpPort != null && udpKey != null
        if (udpComplete) {
            require(udpPort!! in 1..65535) { "UDP port must be 1..65535" }
            require(udpKeyId in 1..255) { "UDP key id must be 1..255" }
            val decoded = try {
                Base64.decode(udpKey!!, Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("UDP key must be base64", e)
            }
            require(decoded.size == 32) { "UDP key must be 32 bytes" }
        }

        return config.copy(
            udpHost = if (udpComplete) udpHost else null,
            udpPort = if (udpComplete) udpPort else null,
            udpKeyId = udpKeyId,
            udpKey = if (udpComplete) udpKey else null,
        )
    }

    private fun parseAccuracy(value: Any?): Accuracy = when ((value as? String)?.uppercase()) {
        "HIGHEST" -> Accuracy.HIGHEST
        "HIGH" -> Accuracy.HIGH
        "LOW" -> Accuracy.LOW
        else -> Accuracy.MEDIUM
    }

    private fun Map<*, *>.intValueOrNull(key: String): Int? =
        (this[key] as? Number)?.toInt()
            ?: (this[key] as? String)?.trim()?.toIntOrNull()

    private fun Map<*, *>.intValue(key: String, default: Int): Int =
        intValueOrNull(key) ?: default

    private fun Map<*, *>.boolValue(key: String, default: Boolean): Boolean =
        this[key] as? Boolean ?: default
}
