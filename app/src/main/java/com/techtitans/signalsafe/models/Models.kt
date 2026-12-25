package com.techtitans.signalsafe.models

enum class DeliveryStatus(val code: Int) {
    PENDING(0),
    SENT(1),
    DELIVERED(2),
    FAILED(3);

    companion object {
        fun fromCode(code: Int): DeliveryStatus = entries.firstOrNull { it.code == code } ?: PENDING
    }
}

data class Message(
    val id: String,
    val senderId: String,
    val senderName: String,
    val receiverId: String, // "BROADCAST" or specific peer address/name
    val content: String,
    val timestamp: Long,
    val isIncoming: Boolean,
    val isSos: Boolean = false,
    val status: DeliveryStatus = DeliveryStatus.PENDING,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val hopCount: Int = 0
)

data class PeerDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isConnected: Boolean = false,
    val lastSeen: Long = System.currentTimeMillis(),
    val transport: String = "BLE" // BLE or WIFI_DIRECT
)

data class EmergencyContact(
    val id: Long = 0,
    val name: String,
    val deviceId: String,
    val note: String = ""
)
