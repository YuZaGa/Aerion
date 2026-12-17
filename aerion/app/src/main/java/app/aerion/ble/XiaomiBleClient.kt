package app.aerion.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.google.protobuf.ByteString
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.ActivitySyncRequestToday
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Health
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.RelaxReminder
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Stress
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto
import app.aerion.data.ParsedHealthFile
import app.aerion.data.SleepArchive
import app.aerion.data.XiaomiActivityFileId
import app.aerion.data.ParsedWorkoutFile
import app.aerion.data.XiaomiHealthParser
import app.aerion.data.XiaomiWorkoutParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.ArrayDeque
import java.util.PriorityQueue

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
    val calories: Int = 0,
    val standingHours: Int = 0,
    val timestampMs: Long
)

data class HealthSyncState(
    val syncing: Boolean = false,
    val filesFetched: Int = 0,
    val lastMessage: String? = null,
    val completedAtMs: Long? = null
)

data class ScannedBleDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val advertisesXiaomiService: Boolean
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

    private val _healthSyncState = MutableStateFlow(HealthSyncState())
    val healthSyncState: StateFlow<HealthSyncState> = _healthSyncState.asStateFlow()

    private val _scanResults = MutableStateFlow<List<ScannedBleDevice>>(emptyList())
    val scanResults: StateFlow<List<ScannedBleDevice>> = _scanResults.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _watchBatteryPercent = MutableStateFlow<Int?>(null)
    val watchBatteryPercent: StateFlow<Int?> = _watchBatteryPercent.asStateFlow()

    private val _watchCharging = MutableStateFlow<Boolean?>(null)
    val watchCharging: StateFlow<Boolean?> = _watchCharging.asStateFlow()

    private val _watchWorn = MutableStateFlow<Boolean?>(null)
    val watchWorn: StateFlow<Boolean?> = _watchWorn.asStateFlow()

    private val _watchSleeping = MutableStateFlow<Boolean?>(null)
    val watchSleeping: StateFlow<Boolean?> = _watchSleeping.asStateFlow()

    private var bleScanner: BluetoothLeScanner? = null
    private var scanStopRunnable: Runnable? = null

    /** Called (off the main thread) with each parsed watch health file. */
    @Volatile
    var activityFileListener: ((ParsedHealthFile) -> Unit)? = null
    var workoutFileListener: ((ParsedWorkoutFile, String?) -> Unit)? = null

    private val _watchSpo2AllDayCapable = MutableStateFlow<Boolean?>(null)
    val watchSpo2AllDayCapable: StateFlow<Boolean?> = _watchSpo2AllDayCapable.asStateFlow()
    private val _watchSpo2Mode = MutableStateFlow<Int?>(null)
    val watchSpo2Mode: StateFlow<Int?> = _watchSpo2Mode.asStateFlow()
    private var lastSpo2Config: nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.SpO2? = null

    private var gatt: BluetoothGatt? = null
    private var charCmdRead: BluetoothGattCharacteristic? = null
    private var charCmdWrite: BluetoothGattCharacteristic? = null
    private var charActivityData: BluetoothGattCharacteristic? = null

    private var authSession: XiaomiAuthSession? = null
    private var encryptedIndex = 1
    private val readAssembler = XiaomiPacketV1.ChunkAssembler()

    // Watch activity/history fetch state
    private val activityLock = Any()
    private val activityAssembler = XiaomiPacketV1.ChunkAssembler()
    private val activityInnerBuffer = ByteArrayOutputStream()
    private var activityInnerExpectedChunks = 0
    private val activityFetchQueue = PriorityQueue<XiaomiActivityFileId>()
    private var fetchingActivityFile: XiaomiActivityFileId? = null
    private var awaitingPastActivityResponse = false
    private var activityResponseReceived = false
    private var activitySyncActive = false
    private var activityFilesFetched = 0
    private var activityTimeoutRunnable: Runnable? = null

    private val gattQueue = ArrayDeque<() -> Unit>()
    private var gattBusy = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connectTimeoutRunnable: Runnable? = null

    fun connect(macAddress: String, authKeyHex: String) {
        disconnect()
        stopScan()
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
        val newGatt = device.connectGatt(context, false, gattCallback, BluetoothDeviceCompat.TRANSPORT_LE)
        gatt = newGatt
        if (newGatt == null) {
            _connectionState.value = WatchConnectionState.ERROR
            _statusMessage.value = "Could not open Bluetooth connection"
        } else {
            scheduleConnectTimeout(newGatt)
        }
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

    // ---- BLE scan for nearby watches/devices ----

    fun startScan() {
        when (_connectionState.value) {
            WatchConnectionState.CONNECTED -> return
            WatchConnectionState.CONNECTING,
            WatchConnectionState.AUTHENTICATING -> disconnect()
            else -> Unit
        }
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val scanner = btManager?.adapter?.bluetoothLeScanner ?: run {
            _scanResults.value = emptyList()
            return
        }
        stopScan()
        _scanResults.value = emptyList()
        bleScanner = scanner
        _isScanning.value = true
        try {
            scanner.startScan(scanCallback)
        } catch (e: Exception) {
            Log.w(TAG, "BLE scan failed", e)
            _isScanning.value = false
            bleScanner = null
            return
        }
        val stop = Runnable { stopScan() }
        scanStopRunnable = stop
        mainHandler.postDelayed(stop, SCAN_DURATION_MS)
    }

    fun stopScan() {
        scanStopRunnable?.let { mainHandler.removeCallbacks(it) }
        scanStopRunnable = null
        val scanner = bleScanner
        bleScanner = null
        if (scanner != null) {
            try {
                scanner.stopScan(scanCallback)
            } catch (_: Exception) {
            }
        }
        _isScanning.value = false
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            recordScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { recordScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed with error $errorCode")
            stopScan()
        }
    }

    private fun recordScanResult(result: ScanResult) {
        val record = result.scanRecord
        val advertisesXiaomi = record?.serviceUuids?.any { it.uuid == XiaomiUuids.SERVICE } == true
        val rawName = record?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { result.device.name }.getOrNull()?.takeIf { it.isNotBlank() }
        Log.d(
            TAG,
            "BLE scan result ${result.device.address} name=$rawName xiaomi=$advertisesXiaomi rssi=${result.rssi}"
        )
        if (rawName == null && !advertisesXiaomi && record == null) return
        val entry = ScannedBleDevice(
            name = rawName ?: if (advertisesXiaomi) "Xiaomi device" else "BLE device",
            address = result.device.address,
            rssi = result.rssi,
            advertisesXiaomiService = advertisesXiaomi
        )
        val merged = (_scanResults.value.filterNot { it.address == entry.address } + entry)
            .sortedWith(compareByDescending<ScannedBleDevice> { it.advertisesXiaomiService }.thenByDescending { it.rssi })
            .take(20)
        _scanResults.value = merged
    }

    // ---- Watch health history sync (ACTIVITY_DAILY, sleep, manual samples) ----

    /** Requests today's + stored health files from the watch (safe to call repeatedly). */
    fun syncHealthData() {
        if (_connectionState.value != WatchConnectionState.CONNECTED) return
        synchronized(activityLock) {
            if (activitySyncActive) return
            activitySyncActive = true
            activityFilesFetched = 0
            activityResponseReceived = false
            activityFetchQueue.clear()
            fetchingActivityFile = null
            awaitingPastActivityResponse = true
        }
        _healthSyncState.value = HealthSyncState(
            syncing = true,
            filesFetched = 0,
            lastMessage = "Requesting watch health data…"
        )
        cancelActivityTimeout()
        sendActivityFetchToday()
    }

    private fun sendActivityFetchToday() {
        scheduleActivityTimeout()
        val health = Health.newBuilder()
            .setActivitySyncRequestToday(ActivitySyncRequestToday.newBuilder().setUnknown1(0))
            .build()
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_ACTIVITY_FETCH_TODAY)
                .setHealth(health)
                .build()
        )
    }

    private fun sendActivityFetchPast() {
        scheduleActivityTimeout()
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_ACTIVITY_FETCH_PAST)
                .build()
        )
    }

    private fun sendActivityRequest(fileId: XiaomiActivityFileId) {
        val health = Health.newBuilder()
            .setActivityRequestFileIds(ByteString.copyFrom(fileId.toBytes()))
            .build()
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_ACTIVITY_FETCH_REQUEST)
                .setHealth(health)
                .build()
        )
    }

    private fun isSleepDetailsFile(fileId: XiaomiActivityFileId): Boolean =
        fileId.typeCode == 0 && fileId.subtypeCode == 8 && fileId.detailTypeCode == 0 && fileId.version == 2

    private fun sleepFileKey(fileId: XiaomiActivityFileId): String =
        "${fileId.timestampMs}:${fileId.timezone}:${fileId.version}"

    private fun sleepPrefs() = context.getSharedPreferences("aerion_prefs", Context.MODE_PRIVATE)

    private fun keepSleepOnWatch(): Boolean = sleepPrefs().getBoolean("keep_sleep_on_watch", false)

    private fun isSleepFileFinalized(fileId: XiaomiActivityFileId): Boolean =
        sleepPrefs().getStringSet("finalized_sleep_file_ids", emptySet())?.contains(sleepFileKey(fileId)) == true

    private fun markSleepFileFinalized(fileId: XiaomiActivityFileId) {
        val prefs = sleepPrefs()
        val cutoff = System.currentTimeMillis() - 60L * 24L * 60L * 60L * 1000L
        val keys = (prefs.getStringSet("finalized_sleep_file_ids", emptySet()) ?: emptySet())
            .filterTo(HashSet()) { key ->
                (key.substringBefore(':').toLongOrNull() ?: Long.MAX_VALUE) >= cutoff
            }
        keys.add(sleepFileKey(fileId))
        prefs.edit().putStringSet("finalized_sleep_file_ids", keys).apply()
    }

    private fun sendActivityAck(fileId: XiaomiActivityFileId) {
        val health = Health.newBuilder()
            .setActivitySyncAckFileIds(ByteString.copyFrom(fileId.toBytes()))
            .build()
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_ACTIVITY_FETCH_ACK)
                .setHealth(health)
                .build()
        )
    }

    private fun handleActivityFetchResponse(subtype: Int, recordIds: ByteArray) {
        if (!activitySyncActive) return
        synchronized(activityLock) { activityResponseReceived = true }
        Log.d(TAG, "Activity fetch response subtype=$subtype bytes=${recordIds.size}")
        if (recordIds.isEmpty()) {
            if (subtype == CMD_ACTIVITY_FETCH_TODAY) {
                synchronized(activityLock) { awaitingPastActivityResponse = true }
                sendActivityFetchPast()
            } else {
                synchronized(activityLock) { awaitingPastActivityResponse = false }
                cancelActivityTimeout()
                triggerNextActivityFetch()
            }
            return
        }
        if (recordIds.size % 7 != 0) {
            finishActivitySync("Invalid health sync response")
            return
        }
        val fileIds = ArrayList<XiaomiActivityFileId>()
        var offset = 0
        while (offset + 7 <= recordIds.size) {
            val id = XiaomiActivityFileId.fromBytes(recordIds, offset)
            offset += 7
            if (id.timestampMs == 0L && id.version == 0) continue
            // Store all recent activity/health/workout files (workout/unsupported ones
            // are persisted raw so no watch data is thrown away).
            val recentCutoffMs = System.currentTimeMillis() - 45L * 24L * 60L * 60L * 1000L
            if ((id.typeCode == 0 || id.typeCode == 1) && id.timestampMs >= recentCutoffMs) {
                // When leaving the sleep file pending for Mi Fitness, skip re-fetching it
                // once we've already parsed the finalized night.
                if (keepSleepOnWatch() && isSleepDetailsFile(id) && isSleepFileFinalized(id)) {
                    Log.d(TAG, "Skipping repeat fetch of finalized sleep file $id")
                } else {
                    fileIds.add(id)
                }
            }
        }
        synchronized(activityLock) {
            if (!activitySyncActive) return
            for (id in fileIds) {
                if (id != fetchingActivityFile && !activityFetchQueue.contains(id)) {
                    activityFetchQueue.add(id)
                }
            }
            if (subtype == CMD_ACTIVITY_FETCH_TODAY) {
                awaitingPastActivityResponse = true
            } else if (subtype == CMD_ACTIVITY_FETCH_PAST) {
                awaitingPastActivityResponse = false
            }
        }
        if (subtype == CMD_ACTIVITY_FETCH_TODAY) {
            sendActivityFetchPast()
        } else if (subtype == CMD_ACTIVITY_FETCH_PAST) {
            cancelActivityTimeout()
        }
        triggerNextActivityFetch()
    }

    private fun triggerNextActivityFetch() {
        var next: XiaomiActivityFileId? = null
        var shouldFinish = false
        var waitOnly = false
        synchronized(activityLock) {
            if (!activitySyncActive || fetchingActivityFile != null) return
            next = activityFetchQueue.poll()
            if (next != null) {
                fetchingActivityFile = next
            } else if (!awaitingPastActivityResponse) {
                shouldFinish = true
            } else {
                waitOnly = true
            }
        }
        if (shouldFinish) {
            val count = synchronized(activityLock) { activityFilesFetched }
            finishActivitySync(if (count > 0) "Synced $count health files" else "Watch health data up to date")
        } else if (next != null) {
            scheduleActivityTimeout()
            sendActivityRequest(next)
        } else if (waitOnly) {
            // All fetched files are processed; give the watch a short grace period
            // for the final "past" response instead of blocking the UI for 12s.
            scheduleActivityTimeout(2_000L)
        }
    }

    private fun finishActivitySync(message: String) {
        cancelActivityTimeout()
        val count = synchronized(activityLock) {
            activitySyncActive = false
            activityFetchQueue.clear()
            fetchingActivityFile = null
            awaitingPastActivityResponse = false
            activityResponseReceived = false
            activityInnerBuffer.reset()
            activityInnerExpectedChunks = 0
            activityFilesFetched
        }
        _healthSyncState.value = HealthSyncState(
            syncing = false,
            filesFetched = count,
            lastMessage = message,
            completedAtMs = System.currentTimeMillis()
        )
    }

    private fun scheduleActivityTimeout(delayMs: Long = ACTIVITY_TIMEOUT_MS) {
        cancelActivityTimeout()
        val runnable = Runnable {
            if (!activitySyncActive) return@Runnable
            var shouldFinish = false
            var fetchedCount = 0
            var gotResponse = false
            synchronized(activityLock) {
                fetchedCount = activityFilesFetched
                gotResponse = activityResponseReceived
                fetchingActivityFile = null
                awaitingPastActivityResponse = false
                activityInnerBuffer.reset()
                activityInnerExpectedChunks = 0
                shouldFinish = activityFetchQueue.isEmpty()
            }
            if (shouldFinish) {
                when {
                    fetchedCount > 0 -> finishActivitySync("Synced $fetchedCount health files")
                    gotResponse -> finishActivitySync("Watch health data up to date")
                    else -> finishActivitySync("Watch health sync timed out")
                }
            } else {
                triggerNextActivityFetch()
            }
        }
        activityTimeoutRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelActivityTimeout() {
        activityTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activityTimeoutRunnable = null
    }

    private fun resetActivitySync(message: String? = null) {
        cancelActivityTimeout()
        activityAssembler.reset()
        synchronized(activityLock) {
            activityFetchQueue.clear()
            fetchingActivityFile = null
            awaitingPastActivityResponse = false
            activitySyncActive = false
            activityResponseReceived = false
            activityFilesFetched = 0
            activityInnerBuffer.reset()
            activityInnerExpectedChunks = 0
        }
        _healthSyncState.value = HealthSyncState(syncing = false, lastMessage = message)
    }

    private fun handleActivityCharacteristic(value: ByteArray) {
        when (val frame = XiaomiPacketV1.parseIncoming(value)) {
            is XiaomiPacketV1.IncomingFrame.SingleCommand -> {
                writeCharacteristic(charActivityData, XiaomiPacketV1.PAYLOAD_ACK)
                val plain = if (frame.encrypted) {
                    try {
                        authSession?.decrypt(frame.payload) ?: return
                    } catch (e: Exception) {
                        Log.e(TAG, "Activity decrypt failed", e)
                        return
                    }
                } else {
                    frame.payload
                }
                handleActivityChunk(plain)
            }
            is XiaomiPacketV1.IncomingFrame.ChunkStart -> {
                activityAssembler.start(frame.numChunks, frame.encrypted)
                writeCharacteristic(charActivityData, XiaomiPacketV1.PAYLOAD_CHUNK_START_ACK)
            }
            is XiaomiPacketV1.IncomingFrame.ChunkData -> {
                val completed = activityAssembler.addChunk(frame.index, frame.data) ?: return
                writeCharacteristic(charActivityData, XiaomiPacketV1.PAYLOAD_CHUNK_END_ACK)
                val (encrypted, payload) = completed
                val plain = if (encrypted) {
                    try {
                        authSession?.decrypt(payload) ?: return
                    } catch (e: Exception) {
                        Log.e(TAG, "Activity chunk decrypt failed", e)
                        return
                    }
                } else {
                    payload
                }
                handleActivityChunk(plain)
            }
            else -> Unit
        }
    }

    /**
     * Every decrypted activity-characteristic payload is one logical activity
     * chunk prefixed with uint16 totalChunks + uint16 chunkNumber. Large files are
     * split across several such chunks; only once all arrive do we have a complete
     * file (fileId + payload + CRC32) to parse.
     */
    private fun handleActivityChunk(chunk: ByteArray) {
        if (chunk.size < 4) return
        val total = (chunk[0].toInt() and 0xFF) or ((chunk[1].toInt() and 0xFF) shl 8)
        val num = (chunk[2].toInt() and 0xFF) or ((chunk[3].toInt() and 0xFF) shl 8)
        if (total <= 0 || num <= 0) return

        var complete: ByteArray? = null
        synchronized(activityLock) {
            if (num == 1) {
                activityInnerBuffer.reset()
                activityInnerExpectedChunks = total
            }
            if (activityInnerExpectedChunks <= 0) {
                Log.w(TAG, "Ignoring activity chunk $num/$total without start")
                return
            }
            activityInnerBuffer.write(chunk, 4, chunk.size - 4)
            if (num >= activityInnerExpectedChunks) {
                complete = activityInnerBuffer.toByteArray()
                activityInnerBuffer.reset()
                activityInnerExpectedChunks = 0
            }
        }
        val fileBytes = complete
        if (fileBytes == null) {
            scheduleActivityTimeout()
        } else {
            handleActivityFilePayload(fileBytes)
        }
    }

    private fun handleActivityFilePayload(data: ByteArray) {
        cancelActivityTimeout()
        val current = synchronized(activityLock) {
            fetchingActivityFile.also { fetchingActivityFile = null }
        }
        val parsed = XiaomiHealthParser.parse(data, context)
        // Keep every sleep file received from the watch (raw bytes + parsed labels)
        // in a local archive for offline model training later.
        val incomingId = runCatching { XiaomiActivityFileId.fromBytes(data, 0) }.getOrNull()
        if (incomingId != null &&
            incomingId.typeCode == 0 &&
            (incomingId.subtypeCode == 8 || incomingId.subtypeCode == 3) &&
            hasValidCrc(data)
        ) {
            val sleepParsed = parsed as? ParsedHealthFile.Sleep
            SleepArchive.archive(
                context = context,
                data = data,
                fileId = incomingId,
                session = sleepParsed?.session,
                stages = sleepParsed?.stages.orEmpty()
            )
        }
        val keepSleepPending = keepSleepOnWatch() &&
            current != null && isSleepDetailsFile(current) && parsed is ParsedHealthFile.Sleep
        if (current != null && !keepSleepPending) sendActivityAck(current)
        if (keepSleepPending && current != null && parsed is ParsedHealthFile.Sleep) {
            if (parsed.session.isFinalized == true) {
                markSleepFileFinalized(current)
                Log.d(TAG, "Sleep file finalized; left unacknowledged on watch for other apps")
            } else {
                Log.d(TAG, "Sleep file incomplete; left unacknowledged on watch and will re-check next sync")
            }
        }
        if (parsed == null) {
            val id = runCatching { XiaomiActivityFileId.fromBytes(data, 0) }.getOrNull()
            val crcOk = runCatching {
                val crc = java.util.zip.CRC32()
                crc.update(data, 0, data.size - 4)
                val expected = java.nio.ByteBuffer.wrap(data, data.size - 4, 4)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                crc.value == expected
            }.getOrDefault(false)
            var rawPath: String? = null
            if (id != null && crcOk) {
                runCatching {
                    val dir = File(context.filesDir, "watch_raw").apply { mkdirs() }
                    val name = "${id.timestampMs / 1000}_${id.typeCode}_${id.subtypeCode}_${id.detailTypeCode}_v${id.version}.bin"
                    val file = File(dir, name)
                    file.writeBytes(data)
                    rawPath = file.absolutePath
                }
            }
            val parsedWorkout = if (id?.typeCode == 1 && crcOk) XiaomiWorkoutParser.parse(data) else null
            if (parsedWorkout != null) {
                val detail = when (parsedWorkout) {
                    is ParsedWorkoutFile.Summary -> "WorkoutSummary ${parsedWorkout.workout.activityName} start=${parsedWorkout.workout.startMs} active=${parsedWorkout.workout.activeSeconds}s"
                    is ParsedWorkoutFile.Gps -> "WorkoutGps points=${parsedWorkout.workout.gpsPoints.size}"
                    is ParsedWorkoutFile.Details -> "WorkoutDetails samples=${parsedWorkout.samples.size} hrPoints=${parsedWorkout.samples.count { it.hr != null }}"
                }
                Log.d(TAG, "Parsed watch workout file ${data.size}B id=$id -> $detail")
                val count = synchronized(activityLock) {
                    activityFilesFetched += 1
                    activityFilesFetched
                }
                _healthSyncState.value = HealthSyncState(
                    syncing = activitySyncActive,
                    filesFetched = count,
                    lastMessage = "Syncing watch health data… (${count})"
                )
                workoutFileListener?.invoke(parsedWorkout, rawPath)
            } else {
                Log.w(
                    TAG,
                    "Unparsed watch activity file ${data.size}B id=$id crcOk=$crcOk head=${data.take(24).joinToString(" ") { "%02X".format(it) }}"
                )
            }
        } else {
            val id = runCatching { XiaomiActivityFileId.fromBytes(data, 0) }.getOrNull()
            val detail = when (parsed) {
                is ParsedHealthFile.DailyDetails ->
                    "DailyDetails samples=${parsed.samples.size} first=${parsed.samples.firstOrNull()?.timestampMs} last=${parsed.samples.lastOrNull()?.timestampMs}"
                is ParsedHealthFile.DailySummary ->
                    "DailySummary date=${parsed.daily.dateIso} steps=${parsed.daily.steps} hr=${parsed.daily.avgHr} stress=${parsed.daily.stressAvg}"
                is ParsedHealthFile.ManualSamples -> "ManualSamples n=${parsed.samples.size}"
                is ParsedHealthFile.Sleep -> "Sleep total=${parsed.session.totalMinutes} date=${parsed.session.dateIso}"
            }
            Log.d(TAG, "Parsed watch activity file ${data.size}B id=$id -> $detail")
            val count = synchronized(activityLock) {
                activityFilesFetched += 1
                activityFilesFetched
            }
            _healthSyncState.value = HealthSyncState(
                syncing = activitySyncActive,
                filesFetched = count,
                lastMessage = "Syncing watch health data… (${count})"
            )
            activityFileListener?.invoke(parsed)
        }
        mainHandler.postDelayed({ triggerNextActivityFetch() }, 120L)
    }

    private fun hasValidCrc(data: ByteArray): Boolean {
        if (data.size < 4) return false
        return runCatching {
            val crc = java.util.zip.CRC32()
            crc.update(data, 0, data.size - 4)
            val expected = java.nio.ByteBuffer.wrap(data, data.size - 4, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            crc.value == expected
        }.getOrDefault(false)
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
        cancelConnectTimeout()
        resetActivitySync("Disconnected")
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
        _liveStats.value = null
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

    private fun sendStressAllDayConfig() {
        val stress = Stress.newBuilder()
            .setAllDayTracking(true)
            .setRelaxReminder(RelaxReminder.newBuilder().setEnabled(false))
            .build()
        val cmd = XiaomiProto.Command.newBuilder()
            .setType(HEALTH_COMMAND_TYPE)
            .setSubtype(CMD_CONFIG_STRESS_SET)
            .setHealth(Health.newBuilder().setStress(stress).build())
            .build()
        sendCommand(cmd)
    }

    fun requestSpo2Config() {
        if (_connectionState.value != WatchConnectionState.CONNECTED) return
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_CONFIG_SPO2_GET)
                .build()
        )
    }

    fun setSpo2AllDay(enabled: Boolean) {
        if (_connectionState.value != WatchConnectionState.CONNECTED) return
        val targetMode = if (enabled) {
            nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Spo2Mode.SPO2_MODE_ALL_DAY
        } else {
            nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Spo2Mode.SPO2_MODE_SLEEP_ONLY
        }
        val builder = lastSpo2Config?.toBuilder()
            ?: nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.SpO2.newBuilder().setAllDayCapable(1)
        builder.setMode(targetMode)
        val spo2 = builder.build()
        lastSpo2Config = spo2
        _watchSpo2Mode.value = targetMode.number
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(HEALTH_COMMAND_TYPE)
                .setSubtype(CMD_CONFIG_SPO2_SET)
                .setHealth(Health.newBuilder().setSpo2(spo2).build())
                .build()
        )
    }

    private fun readBatteryLevel() {
        val currentGatt = gatt ?: return
        val characteristic = currentGatt
            .getService(BATTERY_SERVICE_UUID)
            ?.getCharacteristic(BATTERY_LEVEL_UUID)
            ?: return
        enqueueGatt {
            val started = currentGatt.readCharacteristic(characteristic)
            if (!started) onGattOpDone()
        }
    }

    private fun requestWatchStatus() {
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(SYSTEM_COMMAND_TYPE)
                .setSubtype(CMD_BATTERY_GET)
                .build()
        )
        sendCommand(
            XiaomiProto.Command.newBuilder()
                .setType(SYSTEM_COMMAND_TYPE)
                .setSubtype(CMD_DEVICE_STATE_GET)
                .build()
        )
    }

    private fun handleSystemCommand(cmd: XiaomiProto.Command) {
        Log.d(TAG, "System response subtype=${cmd.subtype} hasSystem=${cmd.hasSystem()}")
        when (cmd.subtype) {
            CMD_BATTERY_GET -> {
                if (cmd.hasSystem() && cmd.system.hasPower() && cmd.system.power.hasBattery()) {
                    val battery = cmd.system.power.battery
                    if (battery.hasLevel() && battery.level in 0..100) {
                        _watchBatteryPercent.value = battery.level
                    }
                    if (battery.hasState()) {
                        _watchCharging.value = when (battery.state) {
                            1 -> true
                            2, 3 -> false
                            else -> null
                        }
                    }
                }
            }
            CMD_DEVICE_STATE_GET, CMD_DEVICE_STATE -> {
                if (!cmd.hasSystem()) return
                val sys = cmd.system
                if (sys.hasBasicDeviceState()) {
                    val st = sys.basicDeviceState
                    if (st.hasBatteryLevel() && st.batteryLevel in 0..100) {
                        _watchBatteryPercent.value = st.batteryLevel
                    }
                    if (st.hasIsCharging()) _watchCharging.value = st.isCharging
                    if (st.hasIsWorn()) _watchWorn.value = st.isWorn
                    if (st.hasIsUserAsleep()) _watchSleeping.value = st.isUserAsleep
                } else if (sys.hasDeviceState()) {
                    val st = sys.deviceState
                    if (st.hasChargingState()) _watchCharging.value = st.chargingState == 1
                    if (st.hasWearingState()) _watchWorn.value = st.wearingState == 1
                    if (st.hasSleepState()) _watchSleeping.value = st.sleepState == 1
                }
            }
        }
    }

    private fun handleBatteryRead(characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
        if (characteristic.uuid != BATTERY_LEVEL_UUID) return
        if (status == BluetoothGatt.GATT_SUCCESS && value != null && value.isNotEmpty()) {
            val pct = value[0].toInt() and 0xFF
            if (pct in 0..100) _watchBatteryPercent.value = pct
        }
    }

    /** Runs the nonce handshake after service discovery/MTU negotiation. */
    private fun beginAuthentication(gatt: BluetoothGatt) {
        if (_connectionState.value == WatchConnectionState.AUTHENTICATING ||
            _connectionState.value == WatchConnectionState.CONNECTED
        ) {
            return
        }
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
                    val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(target, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                            BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        target.value = frame
                        @Suppress("DEPRECATION")
                        target.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(target)
                    }
                    if (!started) onGattOpDone()
                } else {
                    onGattOpDone()
                }
            } else {
                onGattOpDone()
            }
        }
    }

    /** Fails a stuck connect/auth attempt instead of leaving the UI in "Connecting…" forever. */
    private fun scheduleConnectTimeout(targetGatt: BluetoothGatt) {
        cancelConnectTimeout()
        val timeout = Runnable {
            if (gatt === targetGatt &&
                (_connectionState.value == WatchConnectionState.CONNECTING ||
                    _connectionState.value == WatchConnectionState.AUTHENTICATING)
            ) {
                Log.w(TAG, "BLE connect/auth timed out")
                releaseGattState()
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Connection timed out"
            }
        }
        connectTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, CONNECT_TIMEOUT_MS)
    }

    private fun cancelConnectTimeout() {
        connectTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        connectTimeoutRunnable = null
    }

    /** Clears all connection-scoped state after a drop/error. */
    private fun releaseGattState() {
        cancelConnectTimeout()
        resetActivitySync("Disconnected")
        gattQueue.clear()
        gattBusy = false
        readAssembler.reset()
        authSession = null
        charCmdRead = null
        charCmdWrite = null
        charActivityData = null
        try {
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        _isRealtimeStreaming.value = false
        _liveStats.value = null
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
            SYSTEM_COMMAND_TYPE -> handleSystemCommand(cmd)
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
                    releaseGattState()
                    _statusMessage.value = "Auth failed: HMAC mismatch (check 0x key)"
                    _connectionState.value = WatchConnectionState.ERROR
                    return
                }
                sendCommand(step2)
            }
            XiaomiAuthSession.CMD_AUTH -> {
                cancelConnectTimeout()
                session.markAuthenticated()
                encryptedIndex = 1
                _connectionState.value = WatchConnectionState.CONNECTED
                _statusMessage.value = "Connected"
                Log.i(TAG, "Authenticated! Starting realtime HR stats...")
                startRealtimeStats()
                sendStressAllDayConfig()
                requestSpo2Config()
                requestWatchStatus()
            }
        }
    }

    private fun handleHealthCommand(cmd: XiaomiProto.Command) {
        when (cmd.subtype) {
            CMD_ACTIVITY_FETCH_TODAY, CMD_ACTIVITY_FETCH_PAST -> {
                if (cmd.hasHealth()) {
                    handleActivityFetchResponse(cmd.subtype, cmd.health.activityRequestFileIds.toByteArray())
                }
            }
            CMD_REALTIME_STATS_EVENT -> {
                if (cmd.hasHealth() && cmd.health.hasRealTimeStats()) {
                    val stats = cmd.health.realTimeStats
                    Log.d(TAG, "Realtime stats: hr=${stats.heartRate}, steps=${stats.steps}")
                    _liveStats.value = LiveWatchStats(
                        heartRate = stats.heartRate,
                        steps = stats.steps,
                        calories = stats.calories,
                        standingHours = stats.standingHours,
                        timestampMs = System.currentTimeMillis()
                    )
                }
            }
            CMD_CONFIG_SPO2_GET -> {
                if (cmd.hasHealth() && cmd.health.hasSpo2()) {
                    val spo2 = cmd.health.spo2
                    lastSpo2Config = spo2
                    if (spo2.hasAllDayCapable()) _watchSpo2AllDayCapable.value = spo2.allDayCapable != 0
                    if (spo2.hasMode()) _watchSpo2Mode.value = spo2.mode.number
                    Log.d(TAG, "SpO2 config: allDayCapable=${spo2.allDayCapable} mode=${spo2.mode} interval=${spo2.interval}")
                }
            }
            CMD_CONFIG_SPO2_SET -> {
                Log.d(TAG, "SpO2 config set ack status=${cmd.status}")
                requestSpo2Config()
            }
            else -> Unit
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Ignore late callbacks from a previously closed GATT connection.
            if (this@XiaomiBleClient.gatt !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "GATT connected, discovering services...")
                _statusMessage.value = "Discovering services..."
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "GATT disconnected (status=$status)")
                releaseGattState()
                _connectionState.value = WatchConnectionState.DISCONNECTED
                _statusMessage.value = "Disconnected"
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "GATT connection failed (status=$status, state=$newState)")
                releaseGattState()
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Connection failed ($status)"
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                releaseGattState()
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Service discovery failed ($status)"
                return
            }
            val service = gatt.getService(XiaomiUuids.SERVICE)
            if (service == null) {
                releaseGattState()
                _connectionState.value = WatchConnectionState.ERROR
                _statusMessage.value = "Xiaomi FE95 service not found"
                return
            }
            charCmdRead = service.getCharacteristic(XiaomiUuids.CHAR_COMMAND_READ)
            charCmdWrite = service.getCharacteristic(XiaomiUuids.CHAR_COMMAND_WRITE)
            charActivityData = service.getCharacteristic(XiaomiUuids.CHAR_ACTIVITY_DATA)
            // Some phone/watch combinations silently ignore the MTU request. Do not
            // leave the whole auth handshake waiting for a callback that never comes.
            if (!gatt.requestMtu(512)) beginAuthentication(gatt)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            Log.i(TAG, "MTU changed to $mtu (status=$status)")
            beginAuthentication(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value
            handleBatteryRead(characteristic, value, status)
            onGattOpDone()
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            handleBatteryRead(characteristic, value, status)
            onGattOpDone()
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            onGattOpDone()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            onGattOpDone()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleCharacteristicValue(characteristic, value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (this@XiaomiBleClient.gatt !== gatt) return
            handleCharacteristicValue(characteristic, value)
        }

        private fun handleCharacteristicValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == XiaomiUuids.CHAR_ACTIVITY_DATA) {
                handleActivityCharacteristic(value)
                return
            }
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
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val SCAN_DURATION_MS = 12_000L
        private const val ACTIVITY_TIMEOUT_MS = 12_000L
        private const val SYSTEM_COMMAND_TYPE = 2
        private const val CMD_BATTERY_GET = 1
        private const val CMD_DEVICE_STATE_GET = 78
        private const val CMD_DEVICE_STATE = 79
        private const val CMD_ACTIVITY_FETCH_TODAY = 1
        private const val CMD_ACTIVITY_FETCH_PAST = 2
        private const val CMD_ACTIVITY_FETCH_REQUEST = 3
        private const val CMD_ACTIVITY_FETCH_ACK = 5
        private const val CMD_CONFIG_STRESS_SET = 15
        private const val CMD_CONFIG_SPO2_GET = 8
        private const val CMD_CONFIG_SPO2_SET = 9
        private val BATTERY_SERVICE_UUID: java.util.UUID =
            java.util.UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        private val BATTERY_LEVEL_UUID: java.util.UUID =
            java.util.UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        const val NOTIFICATION_COMMAND_TYPE = 7
        const val CMD_NOTIFICATION_SEND = 0
        const val HEALTH_COMMAND_TYPE = 8
        const val CMD_CONFIG_HEART_RATE_SET = 11
        const val CMD_REALTIME_STATS_START = 45
        const val CMD_REALTIME_STATS_STOP = 46
        const val CMD_REALTIME_STATS_EVENT = 47
    }
}
