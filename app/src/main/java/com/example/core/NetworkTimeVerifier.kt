package com.example.core

import android.os.SystemClock
import com.example.data.TimeSource
import com.example.data.VerifiedTimeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Network-verified SNTP (RFC 4330) clock anchored to SystemClock.elapsedRealtime()
 * so tampering with Android device Date & Time settings cannot forge photo timestamps.
 */
class NetworkTimeVerifier {

    @Volatile
    private var anchoredUtcMillis: Long? = null

    @Volatile
    private var anchoredElapsedMs: Long = 0L

    @Volatile
    private var lastServer: String = "Offline"

    @Volatile
    private var lastSyncSucceeded: Boolean = false

    private val ntpServers = listOf(
        "time.google.com",
        "time.cloudflare.com",
        "pool.ntp.org"
    )

    suspend fun syncWithNtp(): VerifiedTimeSnapshot = withContext(Dispatchers.IO) {
        for (host in ntpServers) {
            val ntpMillis = querySntpServer(host)
            if (ntpMillis != null && ntpMillis > 1_700_000_000_000L) {
                anchoredUtcMillis = ntpMillis
                anchoredElapsedMs = SystemClock.elapsedRealtime()
                lastServer = host
                lastSyncSucceeded = true
                return@withContext currentSnapshot()
            }
        }
        lastSyncSucceeded = false
        currentSnapshot()
    }

    fun currentSnapshot(): VerifiedTimeSnapshot {
        val anchorUtc = anchoredUtcMillis
        val deviceWallMs = System.currentTimeMillis()
        return if (anchorUtc != null) {
            val elapsedDelta = (SystemClock.elapsedRealtime() - anchoredElapsedMs).coerceAtLeast(0L)
            val verifiedUtc = anchorUtc + elapsedDelta
            val drift = deviceWallMs - verifiedUtc
            VerifiedTimeSnapshot(
                utcMillis = verifiedUtc,
                source = if (lastSyncSucceeded) TimeSource.NTP_VERIFIED else TimeSource.MONOTONIC_ANCHORED,
                deviceClockDriftMs = drift,
                ntpServer = lastServer
            )
        } else {
            VerifiedTimeSnapshot(
                utcMillis = deviceWallMs,
                source = TimeSource.DEVICE_OFFLINE,
                deviceClockDriftMs = 0L,
                ntpServer = "Offline"
            )
        }
    }

    private fun querySntpServer(host: String, timeoutMs: Int = 2500): Long? {
        var socket: DatagramSocket? = null
        return try {
            socket = DatagramSocket()
            socket.soTimeout = timeoutMs
            val address = InetAddress.getByName(host)
            val buffer = ByteArray(48)
            buffer[0] = 0x1B // LI=0, VN=3, Mode=3 (client)

            val requestTime = System.currentTimeMillis()
            val requestTicks = SystemClock.elapsedRealtime()
            writeTimestamp(buffer, 40, requestTime)

            val requestPacket = DatagramPacket(buffer, buffer.size, address, 123)
            socket.send(requestPacket)

            val responsePacket = DatagramPacket(buffer, buffer.size)
            socket.receive(responsePacket)

            val responseTicks = SystemClock.elapsedRealtime()
            val responseTime = requestTime + (responseTicks - requestTicks)

            val originateTime = readTimestamp(buffer, 24)
            val receiveTime = readTimestamp(buffer, 32)
            val transmitTime = readTimestamp(buffer, 40)

            val clockOffset = ((receiveTime - originateTime) + (transmitTime - responseTime)) / 2L
            responseTime + clockOffset
        } catch (_: Exception) {
            null
        } finally {
            socket?.close()
        }
    }

    private fun read32(buffer: ByteArray, offset: Int): Long {
        val b0 = buffer[offset].toLong() and 0xFF
        val b1 = buffer[offset + 1].toLong() and 0xFF
        val b2 = buffer[offset + 2].toLong() and 0xFF
        val b3 = buffer[offset + 3].toLong() and 0xFF
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    private fun readTimestamp(buffer: ByteArray, offset: Int): Long {
        val seconds = read32(buffer, offset)
        val fraction = read32(buffer, offset + 4)
        return ((seconds - OFFSET_1900_TO_1970) * 1000L) + ((fraction * 1000L) / 0x100000000L)
    }

    private fun writeTimestamp(buffer: ByteArray, offset: Int, timeMs: Long) {
        val seconds = timeMs / 1000L
        val milliseconds = timeMs - seconds * 1000L
        val ntpSeconds = seconds + OFFSET_1900_TO_1970
        buffer[offset] = (ntpSeconds shr 24).toByte()
        buffer[offset + 1] = (ntpSeconds shr 16).toByte()
        buffer[offset + 2] = (ntpSeconds shr 8).toByte()
        buffer[offset + 3] = ntpSeconds.toByte()

        val fraction = milliseconds * 0x100000000L / 1000L
        buffer[offset + 4] = (fraction shr 24).toByte()
        buffer[offset + 5] = (fraction shr 16).toByte()
        buffer[offset + 6] = (fraction shr 8).toByte()
        buffer[offset + 7] = (Math.random() * 255.0).toInt().toByte()
    }

    companion object {
        private const val OFFSET_1900_TO_1970 = 2_208_988_800L
    }
}
