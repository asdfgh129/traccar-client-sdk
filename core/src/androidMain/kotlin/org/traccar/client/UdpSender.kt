package org.traccar.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

suspend fun sendSealedUdp(
    host: String,
    port: Int,
    keyId: Int,
    key: ByteArray,
    payload: String,
    delaysMs: List<Long>,
): Boolean = withContext(Dispatchers.IO) {
    try {
        require(host.isNotBlank()) { "UDP host is required" }
        require(port in 1..65535) { "UDP port must be 1..65535" }
        require(keyId in 1..255) { "UDP key id must be 1..255" }
        require(key.size == 32) { "UDP key must be 32 bytes" }
        val address = InetAddress.getByName(host)
        val packet = UdpPacket.seal(keyId, key, payload.toByteArray(Charsets.UTF_8))
        DatagramSocket().use { socket ->
            for (delayMillis in delaysMs) {
                if (delayMillis > 0) delay(delayMillis)
                socket.send(DatagramPacket(packet, packet.size, address, port))
            }
        }
        Log.log("Sealed UDP sent ${packet.size} bytes x${delaysMs.size}")
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.log("Sealed UDP error: ${e.message}")
        false
    }
}
