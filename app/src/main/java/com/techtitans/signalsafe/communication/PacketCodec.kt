package com.techtitans.signalsafe.communication

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

data class MeshPacket(
    val type: String,
    val msgId: String,
    val senderId: String,
    val senderName: String,
    val receiverId: String,
    val content: String,
    val timestamp: Long,
    val ttl: Int,
    val lat: Double? = null,
    val lon: Double? = null
) {
    fun toJsonBytes(): ByteArray {
        val obj = JSONObject().apply {
            put("t", type)
            put("id", msgId)
            put("sid", senderId)
            put("sn", senderName)
            put("rid", receiverId)
            put("c", content)
            put("ts", timestamp)
            put("ttl", ttl)
            if (lat != null && lon != null) {
                put("lat", lat)
                put("lon", lon)
            }
        }
        return obj.toString().toByteArray(StandardCharsets.UTF_8)
    }

    companion object {
        fun fromJsonBytes(bytes: ByteArray): MeshPacket? {
            return try {
                val obj = JSONObject(String(bytes, StandardCharsets.UTF_8))
                MeshPacket(
                    type = obj.getString("t"),
                    msgId = obj.getString("id"),
                    senderId = obj.optString("sid", "unknown"),
                    senderName = obj.optString("sn", "SignalSafe User"),
                    receiverId = obj.optString("rid", "BROADCAST"),
                    content = obj.optString("c", ""),
                    timestamp = obj.optLong("ts", System.currentTimeMillis()),
                    ttl = obj.optInt("ttl", 0),
                    lat = if (obj.has("lat")) obj.getDouble("lat") else null,
                    lon = if (obj.has("lon")) obj.getDouble("lon") else null
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * Splits MeshPacket JSON bytes into BLE-safe chunks:
 * [4 bytes: packet hash/id][1 byte: chunkIndex][1 byte: totalChunks][payload...]
 */
object PacketCodec {
    private const val HEADER_SIZE = 6

    private val reassemblyBuffers = ConcurrentHashMap<String, MutableMap<Int, ByteArray>>()
    private val reassemblyTotals = ConcurrentHashMap<String, Int>()

    fun chunkPacket(packet: MeshPacket, maxChunkBytes: Int): List<ByteArray> {
        val raw = packet.toJsonBytes()
        val payloadLimit = (maxChunkBytes - HEADER_SIZE).coerceAtLeast(14)
        val totalChunks = ((raw.size + payloadLimit - 1) / payloadLimit).coerceIn(1, 120)
        val shortId = packet.msgId.hashCode()

        val chunks = ArrayList<ByteArray>(totalChunks)
        for (i in 0 until totalChunks) {
            val start = i * payloadLimit
            val end = minOf(start + payloadLimit, raw.size)
            val sliceLen = end - start
            val buf = ByteBuffer.allocate(HEADER_SIZE + sliceLen)
            buf.putInt(shortId)
            buf.put(i.toByte())
            buf.put(totalChunks.toByte())
            buf.put(raw, start, sliceLen)
            chunks.add(buf.array())
        }
        return chunks
    }

    fun feedChunk(sourceKey: String, data: ByteArray): MeshPacket? {
        if (data.size <= HEADER_SIZE) return null
        val buf = ByteBuffer.wrap(data)
        val shortId = buf.int
        val index = buf.get().toInt() and 0xFF
        val total = buf.get().toInt() and 0xFF
        if (total <= 0 || index >= total) return null

        val payload = ByteArray(data.size - HEADER_SIZE)
        buf.get(payload)

        val key = "$sourceKey:$shortId"
        val map = reassemblyBuffers.getOrPut(key) { ConcurrentHashMap() }
        map[index] = payload
        reassemblyTotals[key] = total

        if (map.size == total) {
            val ordered = ByteArray(map.values.sumOf { it.size })
            var offset = 0
            for (i in 0 until total) {
                val part = map[i] ?: return null
                System.arraycopy(part, 0, ordered, offset, part.size)
                offset += part.size
            }
            reassemblyBuffers.remove(key)
            reassemblyTotals.remove(key)
            return MeshPacket.fromJsonBytes(ordered)
        }
        return null
    }
}
