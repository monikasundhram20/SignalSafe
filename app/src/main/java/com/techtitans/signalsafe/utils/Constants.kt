package com.techtitans.signalsafe.utils

import java.util.UUID

object Constants {
    // SignalSafe Custom BLE Service & Characteristics UUIDs
    val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val CHAR_MESSAGE_WRITE_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val CHAR_MESSAGE_NOTIFY_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    val CLIENT_CHAR_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Packet types
    const val TYPE_CHAT = "CHAT"
    const val TYPE_SOS = "SOS"
    const val TYPE_ACK = "ACK"

    // Mesh relay settings
    const val DEFAULT_TTL = 3
    const val MAX_BLE_CHUNK_PAYLOAD = 160
    const val FALLBACK_BLE_CHUNK_PAYLOAD = 16

    // Notification channels
    const val CHANNEL_SERVICE = "signalsafe_mesh_service"
    const val CHANNEL_EMERGENCY = "signalsafe_emergency_alerts"
    const val CHANNEL_MESSAGES = "signalsafe_messages"

    // Broadcast actions
    const val ACTION_MESSAGE_RECEIVED = "com.techtitans.signalsafe.MESSAGE_RECEIVED"
    const val ACTION_MESSAGE_STATUS = "com.techtitans.signalsafe.MESSAGE_STATUS"
    const val ACTION_PEER_LIST_UPDATED = "com.techtitans.signalsafe.PEER_LIST_UPDATED"
    const val ACTION_CONNECTION_STATE = "com.techtitans.signalsafe.CONNECTION_STATE"

    // Prefs
    const val PREFS_NAME = "signalsafe_prefs"
    const val KEY_DEVICE_NAME = "device_name"
    const val KEY_AUTO_TTS = "auto_tts"
    const val KEY_RELAY_ENABLED = "relay_enabled"
}
