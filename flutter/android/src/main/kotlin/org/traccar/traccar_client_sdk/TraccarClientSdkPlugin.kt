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
        val location = args["location"] as Map<*, *>
        val notification = args["notification"] as Map<*, *>
        val config = Config(
            serverUrl = args["serverUrl"] as String,
            headers = args["headers"] as? Map<String, String> ?: emptyMap(),
            deviceId = args["deviceId"] as String,
            location = LocationConfig(
                accuracy = Accuracy.valueOf(location["accuracy"] as String),
                distanceMeters = (location["distanceMeters"] as Number).toInt(),
                intervalSeconds = (location["intervalSeconds"] as Number).toInt(),
                angleDegrees = (location["angleDegrees"] as Number).toInt(),
                stopDetection = location["stopDetection"] as Boolean,
                stopTimeoutSeconds = (location["stopTimeoutSeconds"] as Number).toInt(),
                stationaryRadiusMeters = (location["stationaryRadiusMeters"] as Number).toInt(),
                heartbeatIntervalSeconds = (location["heartbeatIntervalSeconds"] as Number).toInt(),
            ),
            wakeLock = args["wakeLock"] as Boolean,
            buffer = args["buffer"] as Boolean,
            preferPlatformProviders = args["preferPlatformProviders"] as? Boolean ?: true,
            notification = NotificationConfig(text = notification["text"] as String),
        )

        val udpHost = args["udpHost"] as? String
        val udpPort = (args["udpPort"] as? Number)?.toInt()
        val udpKeyId = (args["udpKeyId"] as? Number)?.toInt() ?: 1
        val udpKey = args["udpKey"] as? String
        val udpComplete = !udpHost.isNullOrBlank() && udpPort != null && !udpKey.isNullOrBlank()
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
}
