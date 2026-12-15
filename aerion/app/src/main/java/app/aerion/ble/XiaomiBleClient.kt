package app.aerion.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto
import java.util.ArrayDeque

enum class WatchConnectionState {
    DISCONNECTED,
    CONNECTING,
    AUTHENTICATING,
    CONNECTED,
    ERROR
}

data class LiveWatchStats(
    val heartRate: Int,
    val steps: Int,
    val timestampMs: Long
)

/**
 * Minimal, standalone BLE GATT client for Redmi Watch 2 Lite (Xiaomi V1 encrypted protocol).
 * Handles: connect -> MTU -> CCCD notify -> auth handshake -> continuous 1s realtime HR stream.
 */
@SuppressLint("MissingPermission")
class XiaomiBleClient(private val context: Context) {

    private val _connectionState = MutableStateFlow(WatchConnectionState.DISCONNECTED)
    val connectionState: StateFlow<WatchConnectionState> = _connectionState.asStateFlow()

    private val _liveStats = MutableStateFlow<LiveWatchStats?>(null)
    val liveStats: StateFlow<LiveWatchStats?> = _liveStats.asStateFlow()

    private val _isRealtimeStreaming = MutableStateFlow(false)
    val isRealtimeStreaming: StateFlow<Boolean> = _isRealtimeStreaming.asStateFlow()

    private val _statusMessage = MutableStateFlow("Disconnected")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var charCmdRead: BluetoothGattCharacteristic? = null
    private var charCmdWrite: BluetoothGattCharacteristic? = null
    private var charActivityData: BluetoothGattCharacteristic? = null

    private var authSession: XiaomiAuthSession? = null
    private var encryptedIndex = 1
    private val readAssembler = XiaomiPacketV1.ChunkAssembler()

    private val gattQueue = ArrayDeque<() -> Unit>()
    private var gattBusy = false

    fun connect(macAddress: String, authKeyHex: String) {
        disconnect()
        val secretKey = try {
            XiaomiCrypto.parseAuthKey(authKeyHex)
        } catch (e: Exception) {
            _statusMessage.value = "Invalid auth key: ${e.message}"
            _connectionState.value = WatchConnectionState.ERROR
            return
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _statusMessage.value = "Bluetooth is disabled"
            _connectionState.value = WatchConnectionState.ERROR
            return
        }

        val device = try {
            adapter.getRemoteDevice(macAddress.trim())
        } catch (e: IllegalArgumentException) {
            _statusMessage.value = "Invalid MAC address"
            _connectionState.value = WatchConnectionState.ERROR
            return
        }

        authSession = XiaomiAuthSession(secretKey)
        encryptedIndex = 1
        readAssembler.reset()
        _connectionState.value = WatchConnectionState.CONNECTING
        _statusMessage.value = "Connecting to $macAddress..."
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDeviceCompat.TRANSPORT_LE)
    }

    fun startRealtimeStats() {
        if (_connectionState.value != WatchConnectionState.CONNECTED || _isRealtimeStreaming.value) return
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(HEALTH_COMMAND_TYPE)
            .setSubtype(CMD_REALTIME_STATS_START)
            .build()
        _isRealtimeStreaming.value = true
        sendCommand(cmd)
    }

    fun stopRealtimeStats() {
        if (!_isRealtimeStreaming.value) return
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(HEALTH_COMMAND_TYPE)
            .setSubtype(CMD_REALTIME_STATS_STOP)
            .build()
        _isRealtimeStreaming.value = false
        sendCommand(cmd)
    }

    /**
     * Sends an instant notification + wrist vibration to the Redmi Watch 2 Lite (type=7, subtype=0).
     */
    private var notificationCounter = 1

    fun sendWatchNotification(title: String, body: String) {
        if (_connectionState.value != WatchConnectionState.CONNECTED) return
        val ts = java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss", java.util.Locale.ROOT)
            .format(java.util.Date())
        val n3 = nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Notification3.newBuilder()
            .setId(notificationCounter++)
            .setUnknown4("")
            .setTimestamp(ts)
            .setPackage("app.aerion")
            .setAppName("Aerion")
            .setTitle(title)
            .setBody(body)
            .build()
        val n2 = nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Notification2.newBuilder()
            .setNotification3(n3)
            .build()
        val notification = nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Notification.newBuilder()
            .setNotification2(n2)
            .build()
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(NOTIFICATION_COMMAND_TYPE)
            .setSubtype(CMD_NOTIFICATION_SEND)
            .setNotification(notification)
            .build()
        sendCommand(cmd)
    }

    /**
     * Programs high/low heart-rate vibration alerts directly on the Redmi Watch 2 Lite.
     */
    fun setHeartRateAlerts(enabled: Boolean, highBpm: Int, lowBpm: Int) {
        val heartRate = nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.HeartRate.newBuilder()
            .setInterval(1)
            .setDisabled(false)
            .setAdvancedMonitoring(
                nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AdvancedMonitoring.newBuilder()
                    .setEnabled(true)
            )
            .setBreathingScore(2)
            .setAlarmHighEnabled(enabled && highBpm > 0)
            .setAlarmHighThreshold(highBpm)
            .setHeartRateAlarmLow(
                nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.HeartRateAlarmLow.newBuilder()
                    .setAlarmLowEnabled(enabled && lowBpm > 0)
                    .setAlarmLowThreshold(lowBpm)
                    .build()
            )
            .setUnknown7(1)
            .build()
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(HEALTH_COMMAND_TYPE)
            .setSubtype(CMD_CONFIG_HEART_RATE_SET)
            .setHealth(
                nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Health.newBuilder()
                    .setHeartRate(heartRate)
                    .build()
            )
            .build()
        sendCommand(cmd)
    }

    fun disconnect() {
        gattQueue.clear()
        gattBusy = false
        readAssembler.reset()
        authSession = null
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        charCmdRead = null
        charCmdWrite = null
        charActivityData = null
        _isRealtimeStreaming.value = false
        _connectionState.value = WatchConnectionState.DISCONNECTED
        _statusMessage.value = "Disconnected"
    }

    private fun enqueueGatt(op: () -> Unit) {
        synchronized(gattQueue) {
            gattQueue.addLast(op)
            if (!gattBusy) {
                gattBusy = true
                gattQueue.removeFirst().invoke()
            }
        }
    }

    private fun onGattOpDone() {
        val next = synchronized(gattQueue) {
            if (gattQueue.isEmpty()) {
                gattBusy = false
                null
            } else {
                gattQueue.removeFirst()
            }
        }
        next?.invoke()
    }

    private fun writeCharacteristic(char: BluetoothGattCharacteristic?, value: ByteArray) {
        val currentGatt = gatt ?: return
        val target = char ?: return
        enqueueGatt {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                currentGatt.writeCharacteristic(
                    target,
                    value,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                )
            } else {
                @Suppress("DEPRECATION")
                target.value = value
                @Suppress("DEPRECATION")
                target.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                currentGatt.writeCharacteristic(target)
            }
        }
    }

    private fun enableNotify(char: BluetoothGattCharacteristic?) {
        val currentGatt = gatt ?: return
        val target = char ?: return
        val cccd = target.getDescriptor(XiaomiUuids.CCCD) ?: return
        enqueueGatt {
            currentGatt.setCharacteristicNotification(target, true)
            val enableValue = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                currentGatt.writeDescriptor(cccd, enableValue)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = enableValue
                @Suppress("DEPRECATION")
                currentGatt.writeDescriptor(cccd)
            }
        }
    }

    private fun sendCommand(command: XiaomiProto.Command) {
        val session = authSession ?: return
        val raw = command.toByteArray()
        val encrypted = session.isEncryptionInitialized
        val frame = if (encrypted) {
            val seq = encryptedIndex++
            val encBytes = session.encrypt(raw, seq)
            XiaomiPacketV1.encodeSingleCommand(encBytes, encrypted = true, sequence = seq)
        } else {
            XiaomiPacketV1.encodeSingleCommand(raw, encrypted = false)
        }
        writeCharacteristic(charCmdWrite, frame)
    }

    private fun handleIncomingCommandBytes(bytes: ByteArray) {
        val cmd = try {
            XiaomiProto.Command.parseFrom(bytes)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse XiaomiProto.Command", e)
            return
        }

        when (cmd.type) {
            XiaomiAuthSession.COMMAND_TYPE -> handleAuthCommand(cmd)
            HEALTH_COMMAND_TYPE -> handleHealthCommand(cmd)
            else -> Log.d(TAG, "Unhandled command type=${cmd.type}, subtype=${cmd.subtype}")
        }
    }

    private fun handleAuthCommand(cmd: XiaomiProto.Command) {
        val session = authSession ?: return
        when (cmd.subtype) {
            XiaomiAuthSession.CMD_NONCE -> {
                val step2 = session.handleWatchNonce(cmd.auth.deviceVerify)
                if (step2 == null) {
                    _statusMessage.value = "Auth failed: HMAC mismatch (check 0x key)"
                    _connectionState.value = WatchConnectionState.ERROR
                    return
                }
                sendCommand(step2)
            }
            XiaomiAuthSession.CMD_AUTH -> {
                session.markAuthenticated()
                encryptedIndex = 1
                _connectionState.value = WatchConnectionState.CONNECTED
                _statusMessage.value = "Connected"
                Log.i(TAG, "Authenticated! Starting realtime HR stats...")
                startRealtimeStats()
            }
        }
    }

    private fun handleHealthCommand(cmd: XiaomiProto.Command) {
        if (cmd.subtype == CMD_REALTIME_STATS_EVENT && cmd.hasHealth() && cmd.health.hasRealTimeStats()) {
            val stats = cmd.health.realTimeStats
            Log.d(TAG, "Realtime stats: hr=${stats.heartRate}, steps=${stats.steps}")
            _liveStats.value = LiveWatchStats(
                heartRate = stats.heartRate,
                steps = stats.steps,
                timestampMs = System.currentTimeMillis()
            )
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.i(TAG, "GATT connected, discovering services...")
                _statusMessage.value = "Discovering services..."
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "GATT disconnected (status=$status)")
                _connectionState.value = WatchConnectionState.DISCONNECTED
                _statusMessage.value = "Disconnected"
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Service discovery failed ($status)"
                return
            }
            val service = gatt.getService(XiaomiUuids.SERVICE)
            if (service == null) {
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Xiaomi FE95 service not found"
                return
            }
            charCmdRead = service.getCharacteristic(XiaomiUuids.CHAR_COMMAND_READ)
            charCmdWrite = service.getCharacteristic(XiaomiUuids.CHAR_COMMAND_WRITE)
            charActivityData = service.getCharacteristic(XiaomiUuids.CHAR_ACTIVITY_DATA)
            gatt.requestMtu(512)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "MTU changed to $mtu (status=$status)")
            _connectionState.value = WatchConnectionState.AUTHENTICATING
            _statusMessage.value = "Authenticating..."
            enableNotify(charCmdWrite)
            enableNotify(charCmdRead)
            enableNotify(charActivityData)
            enqueueGatt {
                val step1 = authSession?.buildStep1NonceCommand()
                if (step1 != null) {
                    val frame = XiaomiPacketV1.encodeSingleCommand(step1.toByteArray(), encrypted = false)
                    val target = charCmdWrite
                    if (target != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeCharacteristic(target, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
                        } else {
                            @Suppress("DEPRECATION")
                            target.value = frame
                            @Suppress("DEPRECATION")
                            target.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            @Suppress("DEPRECATION")
                            gatt.writeCharacteristic(target)
                        }
                    } else {
                        onGattOpDone()
                    }
                } else {
                    onGattOpDone()
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            onGattOpDone()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            onGattOpDone()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleCharacteristicValue(characteristic, value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleCharacteristicValue(characteristic, value)
        }

        private fun handleCharacteristicValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid != XiaomiUuids.CHAR_COMMAND_READ) return
            when (val frame = XiaomiPacketV1.parseIncoming(value)) {
                is XiaomiPacketV1.IncomingFrame.SingleCommand -> {
                    writeCharacteristic(characteristic, XiaomiPacketV1.PAYLOAD_ACK)
                    val plain = if (frame.encrypted) {
                        try {
                            authSession?.decrypt(frame.payload) ?: return
                        } catch (e: Exception) {
                            Log.e(TAG, "Decrypt failed", e)
                            return
                        }
                    } else {
                        frame.payload
                    }
                    handleIncomingCommandBytes(plain)
                }
                is XiaomiPacketV1.IncomingFrame.ChunkStart -> {
                    readAssembler.start(frame.numChunks, frame.encrypted)
                    writeCharacteristic(characteristic, XiaomiPacketV1.PAYLOAD_CHUNK_START_ACK)
                }
                is XiaomiPacketV1.IncomingFrame.ChunkData -> {
                    val completed = readAssembler.addChunk(frame.index, frame.data) ?: return
                    writeCharacteristic(characteristic, XiaomiPacketV1.PAYLOAD_CHUNK_END_ACK)
                    val (enc, payload) = completed
                    val plain = if (enc) {
                        try {
                            authSession?.decrypt(payload) ?: return
                        } catch (e: Exception) {
                            Log.e(TAG, "Chunk decrypt failed", e)
                            return
                        }
                    } else {
                        payload
                    }
                    handleIncomingCommandBytes(plain)
                }
                else -> {}
            }
        }
    }

    private object BluetoothDeviceCompat {
        const val TRANSPORT_LE = 2
    }

    companion object {
        private const val TAG = "XiaomiBleClient"
        const val NOTIFICATION_COMMAND_TYPE = 7
        const val CMD_NOTIFICATION_SEND = 0
        const val HEALTH_COMMAND_TYPE = 8
        const val CMD_CONFIG_HEART_RATE_SET = 11
        const val CMD_REALTIME_STATS_START = 45
        const val CMD_REALTIME_STATS_STOP = 46
        const val CMD_REALTIME_STATS_EVENT = 47
    }
}
