package org.traccar.client

import android.util.Base64
import io.ktor.http.formUrlEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

internal class UdpUploader(
    private val config: Config,
    private val scope: CoroutineScope,
) : Uploader {

    private val host = config.udpHost?.takeUnless { it.isBlank() }
        ?: throw IllegalArgumentException("UDP host is required")
    private val port = config.udpPort?.also {
        require(it in 1..65535) { "UDP port must be 1..65535" }
    } ?: throw IllegalArgumentException("UDP port is required")
    private val keyId = config.udpKeyId?.also {
        require(it in 1..255) { "UDP key id must be 1..255" }
    } ?: throw IllegalArgumentException("UDP key id is required")
    private val encodedKey = config.udpKey?.takeUnless { it.isBlank() }
        ?: throw IllegalArgumentException("UDP key is required")
    private val key = try {
        Base64.decode(encodedKey, Base64.DEFAULT)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("UDP key must be base64", e)
    }.also {
        require(it.size == 32) { "UDP key must be 32 bytes" }
    }
    private val address by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { InetAddress.getByName(host) }
    private val socket = DatagramSocket()
    private val copyDelays = buildSendDelays(config)
    private val copyIntervals = copyDelays.zipWithNext { first, second -> second - first }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { close() }
    }

    override suspend fun upload(position: Position): Boolean = withContext(Dispatchers.IO) {
        try {
            val payload = positionParameters(config, position).formUrlEncode().toByteArray(Charsets.UTF_8)
            val packet = UdpPacket.seal(keyId, key, payload)
            sendDatagram(packet)
            scheduleCopies(packet)
            Log.log("UDP upload sent ${packet.size} bytes x${copyDelays.size}")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.log("UDP upload error: ${e.message}")
            false
        }
    }

    private fun sendDatagram(packet: ByteArray) {
        socket.send(DatagramPacket(packet, packet.size, address, port))
    }

    private fun scheduleCopies(packet: ByteArray) {
        if (copyIntervals.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            try {
                for (interval in copyIntervals) {
                    delay(interval)
                    sendDatagram(packet)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.log("UDP copy error: ${e.message}")
            }
        }
    }

    private fun close() {
        socket.close()
    }

    private companion object {
        fun buildSendDelays(config: Config): List<Long> {
            val location = config.location.effective
            if (location.distanceMeters > 0 || location.intervalSeconds <= 0) {
                return listOf(0L)
            }
            val copies = ((location.intervalSeconds + 59) / 60).coerceIn(1, 5)
            return List(copies) { it * 60_000L }
        }
    }
}
