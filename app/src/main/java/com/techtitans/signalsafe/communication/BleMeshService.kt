package com.techtitans.signalsafe.communication

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import com.techtitans.signalsafe.R
import com.techtitans.signalsafe.activities.HomeActivity
import com.techtitans.signalsafe.database.SignalSafeDbHelper
import com.techtitans.signalsafe.models.DeliveryStatus
import com.techtitans.signalsafe.models.Message
import com.techtitans.signalsafe.models.PeerDevice
import com.techtitans.signalsafe.notifications.EmergencyNotification
import com.techtitans.signalsafe.utils.Constants
import com.techtitans.signalsafe.utils.PermissionHelper
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

@SuppressLint("MissingPermission")
class BleMeshService : Service() {

    companion object {
        private const val TAG = "BleMeshService"
        private const val FOREGROUND_ID = 1001

        @Volatile
        var instance: BleMeshService? = null
            private set

        fun start(context: Context) {
            try {
                val intent = Intent(context, BleMeshService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start BleMeshService", e)
            }
        }
    }

    private var bluetoothManager: BluetoothManager? = null
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null

    private val discoveredPeers = ConcurrentHashMap<String, PeerDevice>()
    private val connectingPeers = ConcurrentHashMap.newKeySet<String>()
    private val connectedGattClients = ConcurrentHashMap<String, BluetoothGatt>()
    private val readyGattClients = ConcurrentHashMap.newKeySet<String>()
    private val subscribedServerDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val peerMtus = ConcurrentHashMap<String, Int>()

    private val writeQueues = ConcurrentHashMap<String, ConcurrentLinkedQueue<ByteArray>>()
    private val isWriting = ConcurrentHashMap<String, Boolean>()

    private val notifyQueues = ConcurrentHashMap<String, ConcurrentLinkedQueue<ByteArray>>()
    private val isNotifying = ConcurrentHashMap<String, Boolean>()

    private val seenPacketIds = Collections.synchronizedSet(LinkedHashSet<String>())
    private val rfcommSockets = ConcurrentHashMap<String, android.bluetooth.BluetoothSocket>()
    private var rfcommServerSocket: android.bluetooth.BluetoothServerSocket? = null
    @Volatile
    private var rfcommRunning = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isAdvertising = false
    private var isScanning = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        EmergencyNotification.ensureChannels(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    FOREGROUND_ID,
                    buildForegroundNotification("Offline Mesh Active — Listening"),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(FOREGROUND_ID, buildForegroundNotification("Offline Mesh Active — Listening"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
            return
        }
        initBluetooth()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (PermissionHelper.hasAllCorePermissions(this)) {
            startMesh()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopMesh()
        instance = null
        super.onDestroy()
    }

    private fun buildForegroundNotification(status: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, HomeActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, Constants.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_signal_safe)
            .setContentTitle("SignalSafe Offline Mesh")
            .setContentText(status)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun initBluetooth() {
        bluetoothManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = bluetoothManager?.adapter
    }

    fun startMesh() {
        if (!PermissionHelper.hasAllCorePermissions(this)) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        try {
            startGattServer()
        } catch (e: Throwable) {
            Log.e(TAG, "startGattServer error", e)
        }
        try {
            startAdvertising()
        } catch (e: Throwable) {
            Log.e(TAG, "startAdvertising error", e)
        }
        try {
            startScanning()
        } catch (e: Throwable) {
            Log.e(TAG, "startScanning error", e)
        }
        try {
            startRfcommServer()
        } catch (e: Throwable) {
            Log.e(TAG, "startRfcommServer error", e)
        }
    }

    fun stopMesh() {
        try {
            if (isAdvertising) {
                advertiser?.stopAdvertising(advertiseCallback)
                isAdvertising = false
            }
            if (isScanning) {
                scanner?.stopScan(scanCallback)
                isScanning = false
            }
            connectedGattClients.values.forEach { it.close() }
            connectedGattClients.clear()
            readyGattClients.clear()
            connectingPeers.clear()
            gattServer?.close()
            gattServer = null
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping mesh", e)
        }
    }

    fun getPeers(): List<PeerDevice> {
        // Also include bonded/paired phones as fallback peers so users can connect even if BLE scan is restricted
        try {
            if (PermissionHelper.hasAllCorePermissions(this)) {
                bluetoothAdapter?.bondedDevices?.forEach { dev ->
                    val addr = dev.address
                    if (!discoveredPeers.containsKey(addr)) {
                        discoveredPeers[addr] = PeerDevice(
                            address = addr,
                            name = dev.name ?: "Paired Phone",
                            rssi = -50,
                            isConnected = rfcommSockets.containsKey(addr) || readyGattClients.contains(addr),
                            transport = "BT_PAIRED"
                        )
                    }
                }
            }
        } catch (_: Throwable) {}
        return discoveredPeers.values.sortedByDescending { it.isConnected }
    }

    fun getConnectedCount(): Int =
        (readyGattClients + subscribedServerDevices.keys + rfcommSockets.keys).distinct().size

    fun getLocalDeviceName(): String {
        val prefs = getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
        val saved = prefs.getString(Constants.KEY_DEVICE_NAME, null)
        if (!saved.isNullOrBlank()) return saved
        return try {
            bluetoothAdapter?.name ?: Build.MODEL
        } catch (_: Exception) {
            Build.MODEL
        }
    }

    private fun emitBroadcast(intent: Intent) {
        intent.setPackage(packageName)
        sendBroadcast(intent)
    }

    // ==================== GATT SERVER (RECEIVER) ====================

    private fun startGattServer() {
        if (gattServer != null) return
        val server = bluetoothManager?.openGattServer(this, gattServerCallback) ?: return
        val service = BluetoothGattService(
            Constants.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )

        val writeChar = BluetoothGattCharacteristic(
            Constants.CHAR_MESSAGE_WRITE_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )

        val notifyChar = BluetoothGattCharacteristic(
            Constants.CHAR_MESSAGE_NOTIFY_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val cccd = BluetoothGattDescriptor(
            Constants.CLIENT_CHAR_CONFIG_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        notifyChar.addDescriptor(cccd)

        service.addCharacteristic(writeChar)
        service.addCharacteristic(notifyChar)
        server.addService(service)
        gattServer = server
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                subscribedServerDevices[addr] = device
                updatePeerConnection(addr, device.name ?: "SignalSafe Peer", true)
                flushPendingMessages()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                subscribedServerDevices.remove(addr)
                notifyQueues.remove(addr)
                isNotifying[addr] = false
                updatePeerConnection(addr, device.name ?: "SignalSafe Peer", false)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
            subscribedServerDevices[device.address] = device
            flushPendingMessages()
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            val addr = device.address
            isNotifying[addr] = false
            drainNotifyQueue(addr)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
            if (characteristic.uuid == Constants.CHAR_MESSAGE_WRITE_UUID && value != null) {
                val packet = PacketCodec.feedChunk(device.address, value)
                if (packet != null) {
                    handleIncomingPacket(packet, device)
                }
            }
        }
    }

    // ==================== BLE ADVERTISING ====================

    private fun startAdvertising() {
        if (isAdvertising) return
        advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(Constants.SERVICE_UUID))
            .build()

        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        advertiser?.startAdvertising(settings, data, scanResponse, advertiseCallback)
    }

    private val advertiseCallback: AdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            Log.d(TAG, "BLE Advertising started")
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            Log.e(TAG, "BLE Advertising failed: $errorCode")
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE) {
                try {
                    val settings = AdvertiseSettings.Builder()
                        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                        .setConnectable(true)
                        .setTimeout(0)
                        .build()
                    val data = AdvertiseData.Builder()
                        .setIncludeDeviceName(false)
                        .addServiceUuid(ParcelUuid(Constants.SERVICE_UUID))
                        .build()
                    advertiser?.startAdvertising(settings, data, advertiseCallback)
                } catch (e: Throwable) {
                    Log.e(TAG, "Fallback advertising failed", e)
                }
            }
        }
    }

    // ==================== BLE SCANNING & GATT CLIENT ====================

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun restartMeshAndScan() {
        try {
            if (isScanning) {
                scanner?.stopScan(scanCallback)
                isScanning = false
            }
        } catch (_: Exception) {
            isScanning = false
        }
        startMesh()
    }

    fun startScanning() {
        if (!PermissionHelper.hasAllCorePermissions(this)) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return
        if (isScanning) return
        scanner = adapter.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        // Scan with empty filter list for maximum compatibility across OEMs,
        // then filter SignalSafe UUID in software inside scanCallback.
        scanner?.startScan(emptyList(), settings, scanCallback)
        isScanning = true
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val uuids = result.scanRecord?.serviceUuids
            val hasSignalSafeUuid = uuids?.any { it.uuid == Constants.SERVICE_UUID } == true
            if (!hasSignalSafeUuid) return

            val addr = device.address
            val name = result.scanRecord?.deviceName ?: device.name ?: "SignalSafe Peer"
            val existing = discoveredPeers[addr]
            discoveredPeers[addr] = PeerDevice(
                address = addr,
                name = name,
                rssi = result.rssi,
                isConnected = existing?.isConnected ?: false,
                lastSeen = System.currentTimeMillis()
            )
            emitBroadcast(Intent(Constants.ACTION_PEER_LIST_UPDATED))

            if (!connectedGattClients.containsKey(addr) && !connectingPeers.contains(addr)) {
                connectToPeer(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            Log.e(TAG, "BLE Scan failed: $errorCode")
        }
    }

    fun connectToAddress(address: String) {
        val adapter = bluetoothAdapter ?: return
        val device = adapter.getRemoteDevice(address) ?: return
        connectToPeer(device)
        connectRfcommPeer(device)
    }

    // ==================== CLASSIC BT INSECURE RFCOMM FALLBACK ====================

    private fun startRfcommServer() {
        if (rfcommRunning) return
        val adapter = bluetoothAdapter ?: return
        rfcommRunning = true
        Thread {
            try {
                rfcommServerSocket = adapter.listenUsingInsecureRfcommWithServiceRecord(
                    "SignalSafeMesh",
                    Constants.SERVICE_UUID
                )
                while (rfcommRunning) {
                    val socket = rfcommServerSocket?.accept() ?: break
                    handleRfcommSocket(socket)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "RFCOMM server stopped", e)
                rfcommRunning = false
            }
        }.start()
    }

    private fun connectRfcommPeer(device: BluetoothDevice) {
        val addr = device.address
        if (rfcommSockets.containsKey(addr)) return
        Thread {
            try {
                val socket = device.createInsecureRfcommSocketToServiceRecord(Constants.SERVICE_UUID)
                socket.connect()
                handleRfcommSocket(socket)
            } catch (e: Throwable) {
                Log.d(TAG, "RFCOMM connect failed for $addr: ${e.message}")
            }
        }.start()
    }

    private fun handleRfcommSocket(socket: android.bluetooth.BluetoothSocket) {
        val device = socket.remoteDevice
        val addr = device.address
        rfcommSockets[addr] = socket
        updatePeerConnection(addr, device.name ?: "SignalSafe Peer", true)
        flushPendingMessages()

        Thread {
            try {
                val input = java.io.DataInputStream(socket.inputStream)
                while (socket.isConnected) {
                    val len = input.readInt()
                    if (len <= 0 || len > 65536) break
                    val buf = ByteArray(len)
                    input.readFully(buf)
                    val packet = MeshPacket.fromJsonBytes(buf)
                    if (packet != null) {
                        handleIncomingPacket(packet, device)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                rfcommSockets.remove(addr)
                try { socket.close() } catch (_: Throwable) {}
                updatePeerConnection(addr, device.name ?: "SignalSafe Peer", false)
            }
        }.start()
    }

    private fun connectToPeer(device: BluetoothDevice) {
        val addr = device.address
        if (connectedGattClients.containsKey(addr) || connectingPeers.contains(addr)) return
        connectingPeers.add(addr)
        device.connectGatt(this, false, gattClientCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattClientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val addr = gatt.device.address
            connectingPeers.remove(addr)
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedGattClients[addr] = gatt
                gatt.requestMtu(512)
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedGattClients.remove(addr)
                readyGattClients.remove(addr)
                writeQueues.remove(addr)
                isWriting[addr] = false
                updatePeerConnection(addr, gatt.device.name ?: "SignalSafe Peer", false)
                gatt.close()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                peerMtus[gatt.device.address] = (mtu - 5).coerceAtLeast(20)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val addr = gatt.device.address
            val service = gatt.getService(Constants.SERVICE_UUID) ?: return
            val notifyChar = service.getCharacteristic(Constants.CHAR_MESSAGE_NOTIFY_UUID)
            if (notifyChar != null) {
                gatt.setCharacteristicNotification(notifyChar, true)
                val desc = notifyChar.getDescriptor(Constants.CLIENT_CHAR_CONFIG_UUID)
                if (desc != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(desc)
                    }
                }
            }
            readyGattClients.add(addr)
            updatePeerConnection(addr, gatt.device.name ?: "SignalSafe Peer", true)
            drainWriteQueue(addr)
            flushPendingMessages()
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            val addr = gatt.device.address
            isWriting[addr] = false
            drainWriteQueue(addr)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            if (characteristic.uuid == Constants.CHAR_MESSAGE_NOTIFY_UUID) {
                val packet = PacketCodec.feedChunk(gatt.device.address, data)
                if (packet != null) {
                    handleIncomingPacket(packet, gatt.device)
                }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == Constants.CHAR_MESSAGE_NOTIFY_UUID) {
                val packet = PacketCodec.feedChunk(gatt.device.address, value)
                if (packet != null) {
                    handleIncomingPacket(packet, gatt.device)
                }
            }
        }
    }

    // ==================== SENDING & RECEIVING ====================

    fun sendMessage(
        content: String,
        isSos: Boolean = false,
        receiverId: String = "BROADCAST",
        lat: Double? = null,
        lon: Double? = null
    ): Message {
        val msgId = UUID.randomUUID().toString()
        val localName = getLocalDeviceName()
        val msg = Message(
            id = msgId,
            senderId = localName,
            senderName = localName,
            receiverId = receiverId,
            content = content,
            timestamp = System.currentTimeMillis(),
            isIncoming = false,
            isSos = isSos,
            status = DeliveryStatus.PENDING,
            latitude = lat,
            longitude = lon
        )

        SignalSafeDbHelper.getInstance(this).insertMessage(msg)
        seenPacketIds.add(msgId)

        val packet = MeshPacket(
            type = if (isSos) Constants.TYPE_SOS else Constants.TYPE_CHAT,
            msgId = msgId,
            senderId = localName,
            senderName = localName,
            receiverId = receiverId,
            content = content,
            timestamp = msg.timestamp,
            ttl = Constants.DEFAULT_TTL,
            lat = lat,
            lon = lon
        )

        val sentAny = broadcastPacketToPeers(packet, excludeAddress = null)
        val newStatus = if (sentAny) DeliveryStatus.SENT else DeliveryStatus.PENDING
        SignalSafeDbHelper.getInstance(this).updateMessageStatus(msgId, newStatus)

        emitBroadcast(Intent(Constants.ACTION_MESSAGE_STATUS).apply {
            putExtra("msg_id", msgId)
            putExtra("status", newStatus.code)
        })

        return msg.copy(status = newStatus)
    }

    private fun flushPendingMessages() {
        if (getConnectedCount() == 0) return
        val db = SignalSafeDbHelper.getInstance(this)
        val pending = db.getAllMessages().filter { !it.isIncoming && it.status == DeliveryStatus.PENDING }
        for (msg in pending) {
            val packet = MeshPacket(
                type = if (msg.isSos) Constants.TYPE_SOS else Constants.TYPE_CHAT,
                msgId = msg.id,
                senderId = msg.senderId,
                senderName = msg.senderName,
                receiverId = msg.receiverId,
                content = msg.content,
                timestamp = msg.timestamp,
                ttl = Constants.DEFAULT_TTL,
                lat = msg.latitude,
                lon = msg.longitude
            )
            if (broadcastPacketToPeers(packet, excludeAddress = null)) {
                db.updateMessageStatus(msg.id, DeliveryStatus.SENT)
                emitBroadcast(Intent(Constants.ACTION_MESSAGE_STATUS).apply {
                    putExtra("msg_id", msg.id)
                    putExtra("status", DeliveryStatus.SENT.code)
                })
            }
        }
    }

    private fun broadcastPacketToPeers(packet: MeshPacket, excludeAddress: String?): Boolean {
        var queued = false

        // 1. Send via ready GATT Client connections
        for (addr in readyGattClients) {
            if (addr == excludeAddress) continue
            if (!connectedGattClients.containsKey(addr)) continue
            val maxChunk = peerMtus[addr] ?: Constants.FALLBACK_BLE_CHUNK_PAYLOAD
            val chunks = PacketCodec.chunkPacket(packet, maxChunk)
            val queue = writeQueues.getOrPut(addr) { ConcurrentLinkedQueue() }
            queue.addAll(chunks)
            drainWriteQueue(addr)
            queued = true
        }

        // 2. Also notify any devices connected to our GATT Server
        for ((addr, _) in subscribedServerDevices) {
            if (addr == excludeAddress) continue
            val chunks = PacketCodec.chunkPacket(packet, Constants.FALLBACK_BLE_CHUNK_PAYLOAD)
            val queue = notifyQueues.getOrPut(addr) { ConcurrentLinkedQueue() }
            queue.addAll(chunks)
            drainNotifyQueue(addr)
            queued = true
        }

        // 3. Also send via Classic BT RFCOMM sockets
        for ((addr, socket) in rfcommSockets) {
            if (addr == excludeAddress) continue
            try {
                val raw = packet.toJsonBytes()
                val out = java.io.DataOutputStream(socket.outputStream)
                out.writeInt(raw.size)
                out.write(raw)
                out.flush()
                queued = true
            } catch (_: Throwable) {
                rfcommSockets.remove(addr)
            }
        }

        return queued
    }

    private fun drainNotifyQueue(address: String) {
        if (isNotifying[address] == true) return
        val device = subscribedServerDevices[address] ?: return
        val queue = notifyQueues[address] ?: return
        val chunk = queue.poll() ?: return
        val notifyChar = gattServer
            ?.getService(Constants.SERVICE_UUID)
            ?.getCharacteristic(Constants.CHAR_MESSAGE_NOTIFY_UUID) ?: return

        isNotifying[address] = true
        val ok = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gattServer?.notifyCharacteristicChanged(device, notifyChar, false, chunk) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                notifyChar.value = chunk
                @Suppress("DEPRECATION")
                gattServer?.notifyCharacteristicChanged(device, notifyChar, false) == true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed server notify", e)
            false
        }
        if (!ok) {
            isNotifying[address] = false
        }
    }

    private fun drainWriteQueue(address: String) {
        if (isWriting[address] == true) return
        if (!readyGattClients.contains(address)) return
        val gatt = connectedGattClients[address] ?: return
        val queue = writeQueues[address] ?: return
        val nextChunk = queue.poll() ?: return

        val writeChar = gatt
            .getService(Constants.SERVICE_UUID)
            ?.getCharacteristic(Constants.CHAR_MESSAGE_WRITE_UUID) ?: return

        isWriting[address] = true
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                writeChar,
                nextChunk,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            writeChar.value = nextChunk
            @Suppress("DEPRECATION")
            writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(writeChar)
        }

        if (!ok) {
            isWriting[address] = false
        }
    }

    private fun handleIncomingPacket(packet: MeshPacket, fromDevice: BluetoothDevice) {
        if (packet.type == Constants.TYPE_ACK) {
            val targetId = packet.content
            SignalSafeDbHelper.getInstance(this).updateMessageStatus(targetId, DeliveryStatus.DELIVERED)
            emitBroadcast(Intent(Constants.ACTION_MESSAGE_STATUS).apply {
                putExtra("msg_id", targetId)
                putExtra("status", DeliveryStatus.DELIVERED.code)
            })
            return
        }

        if (seenPacketIds.contains(packet.msgId)) return
        seenPacketIds.add(packet.msgId)
        if (seenPacketIds.size > 500) {
            val it = seenPacketIds.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }

        val incomingMsg = Message(
            id = packet.msgId,
            senderId = packet.senderId,
            senderName = packet.senderName,
            receiverId = packet.receiverId,
            content = packet.content,
            timestamp = packet.timestamp,
            isIncoming = true,
            isSos = packet.type == Constants.TYPE_SOS,
            status = DeliveryStatus.DELIVERED,
            latitude = packet.lat,
            longitude = packet.lon,
            hopCount = Constants.DEFAULT_TTL - packet.ttl
        )

        SignalSafeDbHelper.getInstance(this).insertMessage(incomingMsg)
        EmergencyNotification.showIncomingMessage(this, incomingMsg)

        emitBroadcast(Intent(Constants.ACTION_MESSAGE_RECEIVED).apply {
            putExtra("msg_id", incomingMsg.id)
            putExtra("sender_name", incomingMsg.senderName)
            putExtra("content", incomingMsg.content)
            putExtra("is_sos", incomingMsg.isSos)
        })

        // Send ACK back to sender (via Server notify or Client write)
        val ackPacket = MeshPacket(
            type = Constants.TYPE_ACK,
            msgId = UUID.randomUUID().toString(),
            senderId = getLocalDeviceName(),
            senderName = getLocalDeviceName(),
            receiverId = packet.senderId,
            content = packet.msgId,
            timestamp = System.currentTimeMillis(),
            ttl = 0
        )
        val fromAddr = fromDevice.address
        val rfcommSock = rfcommSockets[fromAddr]
        if (rfcommSock != null) {
            try {
                val rawAck = ackPacket.toJsonBytes()
                val out = java.io.DataOutputStream(rfcommSock.outputStream)
                out.writeInt(rawAck.size)
                out.write(rawAck)
                out.flush()
            } catch (_: Throwable) {}
        } else if (subscribedServerDevices.containsKey(fromAddr)) {
            val queue = notifyQueues.getOrPut(fromAddr) { ConcurrentLinkedQueue() }
            queue.addAll(PacketCodec.chunkPacket(ackPacket, Constants.FALLBACK_BLE_CHUNK_PAYLOAD))
            drainNotifyQueue(fromAddr)
        } else if (readyGattClients.contains(fromAddr)) {
            val maxChunk = peerMtus[fromAddr] ?: Constants.FALLBACK_BLE_CHUNK_PAYLOAD
            val queue = writeQueues.getOrPut(fromAddr) { ConcurrentLinkedQueue() }
            queue.addAll(PacketCodec.chunkPacket(ackPacket, maxChunk))
            drainWriteQueue(fromAddr)
        }

        // Multi-hop relay if enabled & TTL > 0
        val prefs = getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(Constants.KEY_RELAY_ENABLED, true) && packet.ttl > 0) {
            broadcastPacketToPeers(packet.copy(ttl = packet.ttl - 1), excludeAddress = fromAddr)
        }
    }

    private fun updatePeerConnection(address: String, name: String, connected: Boolean) {
        val prev = discoveredPeers[address]
        discoveredPeers[address] = PeerDevice(
            address = address,
            name = prev?.name ?: name,
            rssi = prev?.rssi ?: -60,
            isConnected = connected,
            lastSeen = System.currentTimeMillis()
        )
        mainHandler.post {
            emitBroadcast(Intent(Constants.ACTION_PEER_LIST_UPDATED))
            emitBroadcast(Intent(Constants.ACTION_CONNECTION_STATE).apply {
                putExtra("connected_count", getConnectedCount())
            })
        }
    }
}
