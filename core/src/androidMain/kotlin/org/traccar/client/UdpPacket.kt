package org.traccar.client

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object UdpPacket {

    fun seal(keyId: Int, key: ByteArray, payload: ByteArray): ByteArray {
        val timestamp = System.currentTimeMillis()
        val nonce = ByteArray(NONCE_LENGTH)
        secureRandom.nextBytes(nonce)
        val header = ByteBuffer.allocate(HEADER_LENGTH)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(VERSION)
            .put(keyId.toByte())
            .putLong(timestamp)
            .put(nonce)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, nonce),
        )
        cipher.updateAAD(header)
        return header + cipher.doFinal(payload)
    }

    private val MAGIC = byteArrayOf('U'.code.toByte(), 'I'.code.toByte())
    private const val VERSION: Byte = 1
    private const val NONCE_LENGTH = 12
    private const val TAG_BITS = 128
    private const val HEADER_LENGTH = 2 + 1 + 1 + 8 + NONCE_LENGTH
    private val secureRandom = SecureRandom()
}
