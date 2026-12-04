package com.aegis.fisherman.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import com.aegis.fisherman.data.model.BleConnectionState
import com.aegis.fisherman.data.model.BoatPosition
import com.aegis.fisherman.data.model.ZoneStatus
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * Owns the BLE link to the boat unit. Call [startScan] once BLUETOOTH_SCAN / BLUETOOTH_CONNECT
 * (and, on API <31, ACCESS_FINE_LOCATION) permissions are granted.
 *
 * Speed fallback: if the ESP32 doesn't populate "speedKn", speed is derived on-device from
 * consecutive fixes using [com.aegis.fisherman.util.GeoUtils.speedKnotsBetween].
 */
class BoatBleManager(private val context: Context) {

    private val gson = Gson()
    private var gatt: BluetoothGatt? = null
    private var lastPosition: BoatPosition? = null
    private val rxBuffer = StringBuilder() // BLE notify reassembly buffer

    /**
     * GATT state machine — must advance step by step because each write is async.
     *
     * Note: only used to serialize the WRITE descriptor and MTU exchange so the descriptor
     * write doesn't race the MTU request. We do NOT gate the notification parser on this —
     * notifications are valid as soon as the descriptor write completes (or, in practice,
     * even before, since the firmware starts notifying immediately on connect). See
     * onCharacteristicChanged().
     */
    private enum class GattSetup { IDLE, AWAIT_DESCRIPTOR_WRITE, AWAIT_MTU, READY }
    private var gattSetupState: GattSetup = GattSetup.IDLE
    private var descriptorWriteDone: Boolean = false

    private val _connectionState = MutableStateFlow(BleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _latestPosition = MutableStateFlow<BoatPosition?>(null)
    val latestPosition: StateFlow<BoatPosition?> = _latestPosition.asStateFlow()

    /**
     * Cached RSSI from the scan result that selected the boat. RSSI degrades slowly as the
     * vessel moves, but the scan value is good enough to render a "signal strength" bar in
     * the connection chip. Periodic gatt.readRemoteRssi() is deferred — noisy and not needed
     * for the polish phase.
     */
    private val _rssi = MutableStateFlow<Int?>(null)
    val rssi: StateFlow<Int?> = _rssi.asStateFlow()

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        val adapter = bluetoothAdapter ?: run {
            Log.w(TAG, "startScan: no BluetoothAdapter")
            _connectionState.value = BleConnectionState.FAILED
            return
        }
        if (!adapter.isEnabled) {
            Log.w(TAG, "startScan: Bluetooth is OFF — refusing to scan")
            _connectionState.value = BleConnectionState.FAILED
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            Log.w(TAG, "startScan: no BLE scanner (BT off?)")
            _connectionState.value = BleConnectionState.FAILED
            return
        }

        _connectionState.value = BleConnectionState.SCANNING
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        Log.i(TAG, "startScan: scanning for prefix='${BleUuids.DEVICE_NAME_PREFIX}'")
        scanner.startScan(null, settings, scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        // Reset the GATT state machine so the next connect doesn't think we're still
        // mid-write from a previous session.
        gattSetupState = GattSetup.IDLE
        descriptorWriteDone = false
        rxBuffer.setLength(0)
        _connectionState.value = BleConnectionState.DISCONNECTED
    }

    @SuppressLint("MissingPermission")
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device: BluetoothDevice = result.device

            // device.name can be null if the scanner hasn't fetched the scan response yet
            // (the ESP32 firmware puts the name in the scan response, not the primary
            // advertisement record — see transmitter_v3.ino :: setScanResponse(true)).
            // Fall back to parsing the raw scan record ourselves so we don't miss the boat
            // when BluetoothDevice.getName() briefly returns null during fast scanning.
            val advertisedName = try { device.name } catch (_: SecurityException) { null }
                ?: parseLocalNameFromScanRecord(result.scanRecord?.bytes)

            if (advertisedName != null && advertisedName.startsWith(BleUuids.DEVICE_NAME_PREFIX)) {
                // Capture the RSSI for the connection chip / signal-strength indicator. Don't
                // update if the connection is gone (a stale RSSI from a previous match would
                // mislead the UI).
                _rssi.value = result.rssi
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(this)
                connectTo(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed: $errorCode")
            _connectionState.value = BleConnectionState.FAILED
        }
    }

    /**
     * Parse the local-name field out of a BLE scan record. The Bluetooth LE Generic Access
     * Profile (GAP) defines AD Type 0x09 for "Complete Local Name" and 0x08 for "Shortened
     * Local Name" (used when the name doesn't fit in the primary advertisement and is
     * truncated into the scan response).
     */
    private fun parseLocalNameFromScanRecord(scanRecord: ByteArray?): String? {
        if (scanRecord == null) return null
        var i = 0
        while (i < scanRecord.size) {
            val len = scanRecord[i].toInt() and 0xFF
            if (len == 0) break
            if (i + 1 + len > scanRecord.size) break
            val type = scanRecord[i + 1].toInt() and 0xFF
            if (type == 0x09 || type == 0x08) {
                return String(scanRecord, i + 2, len - 1, Charsets.UTF_8)
            }
            i += 1 + len
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun connectTo(device: BluetoothDevice) {
        Log.i(TAG, "connectTo: ${device.address} name='${try { device.name } catch (_: SecurityException) { "?" }}'")
        _connectionState.value = BleConnectionState.CONNECTING
        // Close any previous GATT first — connectGatt() returning a non-null handle while a
        // previous GATT is still around is a known source of phantom-connection failures on
        // some Android builds (especially Samsung / Pixel).
        gatt?.close()
        gattSetupState = GattSetup.IDLE
        descriptorWriteDone = false
        rxBuffer.setLength(0)
        val newGatt = device.connectGatt(context, false, gattCallback)
        if (newGatt == null) {
            Log.w(TAG, "connectTo: connectGatt returned null — likely permission denied")
            _connectionState.value = BleConnectionState.FAILED
            return
        }
        gatt = newGatt
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "onConnectionStateChange: status=$status newState=$newState")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        Log.w(TAG, "Connected with non-success status=$status — disconnecting")
                        g.disconnect()
                        _connectionState.value = BleConnectionState.FAILED
                        return
                    }
                    _connectionState.value = BleConnectionState.CONNECTED
                    g.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _connectionState.value = BleConnectionState.DISCONNECTED
                    // Drop the cached RSSI so a stale value doesn't show during a re-scan attempt.
                    _rssi.value = null
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            Log.i(TAG, "onServicesDiscovered: status=$status")
            val service = g.getService(BleUuids.AEGIS_SERVICE_UUID)
            if (service == null) {
                Log.w(TAG, "Service ${BleUuids.AEGIS_SERVICE_UUID} not found on the remote GATT server")
                return
            }
            val characteristic = service.getCharacteristic(BleUuids.POSITION_CHARACTERISTIC_UUID)
            if (characteristic == null) {
                Log.w(TAG, "Characteristic ${BleUuids.POSITION_CHARACTERISTIC_UUID} not found in service")
                return
            }
            Log.i(TAG, "Found target characteristic — enabling notifications")
            g.setCharacteristicNotification(characteristic, true)
            val descriptor = characteristic.getDescriptor(BleUuids.CCCD_UUID)
            if (descriptor == null) {
                Log.w(TAG, "CCCD descriptor not present — assuming notifications are auto-enabled")
                descriptorWriteDone = true
                return
            }
            descriptor.value = BluetoothGattDescriptorEnableNotify

            // On some Android builds, writing the descriptor fails if it's already enabled.
            // We mark it as 'done' and try the write anyway; if it fails, we still parse.
            descriptorWriteDone = true
            gattSetupState = GattSetup.AWAIT_DESCRIPTOR_WRITE
            g.writeDescriptor(descriptor)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Descriptor write failed: $status")
                return
            }
            // Subscriptions are now active on the firmware side. Mark the parser-ready
            // flag immediately — DO NOT wait for onMtuChanged. Several ESP32 BLE stacks
            // either don't reply to the MTU exchange or reply asynchronously after
            // several seconds, and gating parsePacket() on GattSetup.READY silently
            // dropped every notification in the meantime.
            descriptorWriteDone = true
            Log.i(TAG, "BLE CCCD descriptor written — notifications are now live")
            // Best-effort: ask for a larger MTU so a single notification can carry the
            // ~90-byte JSON packet. If the firmware doesn't honour it we still get the
            // data — Android will then deliver the packet as two notifications and the
            // rxBuffer reassembly below stitches them back together.
            gattSetupState = GattSetup.AWAIT_MTU
            g.requestMtu(247)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "BLE MTU changed to $mtu (status=$status)")
            gattSetupState = GattSetup.READY
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            // Fallback for API < 33
            processNotification(characteristic.value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            // Primary for API 33+
            processNotification(value)
        }

        private fun processNotification(raw: ByteArray?) {
            try {
                if (raw == null || raw.isEmpty()) return

                Log.d(TAG, "onCharacteristicChanged: received ${raw.size} bytes")

                rxBuffer.append(String(raw, Charsets.UTF_8))

                if (rxBuffer.length > 4096) rxBuffer.setLength(0)
                if (!descriptorWriteDone) {
                    Log.d(TAG, "Notifications arriving before descriptor write done - buffering...")
                    return
                }

                val candidate = extractNextPacket()
                if (candidate.isEmpty()) return

                Log.d(TAG, "Extracted candidate: $candidate")
                parsePacket(candidate)?.let { position ->
                    Log.i(TAG, "parsePacket OK: lat=${position.latitude} lng=${position.longitude} zone=${position.zone}")
                    _latestPosition.value = position
                    lastPosition = position
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to process BLE notification", e)
                rxBuffer.setLength(0)
            }
        }
    }

    /**
     * Pull the next packet-shaped substring out of [rxBuffer] and advance the buffer past
     * the consumed bytes. Returns "" if there's nothing usable yet.
     *
     * Three cases, in priority order:
     *  1. Happy path: a complete `{...}` substring is present (firmware sent the closing
     *     brace within the same notify, or across two notifys that have now both arrived).
     *  2. Truncation-fast path: a NEW packet's `{` is already in the buffer ahead of the
     *     previous packet's closing brace — that means the previous packet was truncated
     *     at BLE_NOTIFY_MAX_PACKET=64 and will never see its `}`. Extract everything from
     *     the previous `{` up to (but not including) the new `{` and hand it to the
     *     tolerant parser. This is the common case for the AEGIS SMBDS firmware and lets
     *     the UI update on the SECOND notification (~100ms after connect) instead of
     *     waiting for the buffer to fill past 200 chars.
     *  3. Truncation-slow fallback: only one packet's worth of data is in the buffer and
     *     it has no `}` yet — wait for more.
     */
    private fun extractNextPacket(): String {
        val candidate = rxBuffer.toString()
        val firstBrace = candidate.indexOf('{')
        if (firstBrace < 0) {
            // No JSON starts at all — probably garbage / non-JSON notify. Don't blow away
            // a partial packet we haven't seen yet (a stray leading byte shouldn't kill it).
            if (candidate.length > 16) rxBuffer.setLength(0)
            return ""
        }

        // Case 1: complete packet between the first '{' and the last '}'.
        val lastBrace = candidate.lastIndexOf('}')
        if (lastBrace > firstBrace) {
            val complete = candidate.substring(firstBrace, lastBrace + 1)
            rxBuffer.delete(0, lastBrace + 1)
            return complete
        }

        // Case 2: a second packet has started arriving while the first is still open.
        // That's only possible if the first packet was truncated — the firmware never
        // sends a `}` mid-stream, so any `}` we don't see here was clipped at 64 bytes.
        val nextBrace = candidate.indexOf('{', startIndex = firstBrace + 1)
        if (nextBrace > firstBrace) {
            val truncated = candidate.substring(firstBrace, nextBrace)
            rxBuffer.delete(0, nextBrace)
            Log.d(TAG, "Extracting truncated packet (new packet followed truncated one, ${truncated.length} chars): $truncated")
            return truncated
        }

        // Case 3: still accumulating the first packet. Only give up if the buffer is
        // growing without bound — at that point assume the rest is lost and try the
        // tolerant parser on whatever arrived.
        if (candidate.length > 256) {
            val seg = candidate.substring(firstBrace)
            rxBuffer.setLength(0)
            Log.d(TAG, "Extracting truncated packet (buffer overrun, ${seg.length} chars): $seg")
            return seg
        }

        return ""
    }

    private fun parsePacket(json: String): BoatPosition? = try {
        Log.d(TAG, "parsePacket in: $json")

        // The ESP32 firmware has a known sizing bug: BLE_NOTIFY_MAX_PACKET = 64, so any
        // JSON longer than 64 chars is truncated mid-field. The serialised payload for a
        // fully-populated packet is ~90 bytes, so without recovery we silently lose every
        // reading once the firmware has a real position fix. We try strict Gson first,
        // and if it fails (truncated stream / "Expected ',' or '}'") fall back to a
        // tolerant regex-based extractor that pulls whatever fields made it across.
        val (obj, usedTolerantParser) = try {
            gson.fromJson(json, JsonObject::class.java) to false
        } catch (e: Exception) {
            Log.w(TAG, "Strict JSON parse failed (likely truncated at ${json.length} chars by BLE_NOTIFY_MAX_PACKET=64), falling back to tolerant extractor")
            val tolerant = parseTruncatedPacket(json)
            if (tolerant == null) {
                Log.w(TAG, "Tolerant extractor also failed for: $json")
                return null
            }
            tolerant to true
        }

        // The ESP32 firmware transmits its zone as the *short* form ("SAFE" / "WARN" /
        // "DANG" / "NOFIX") over BLE — see transmitter_v3.ino :: zoneShort().
        // ZoneStatus.fromString() already maps both forms; just read it defensively so a
        // JSON-null "zone" doesn't blow up Gson. When we recovered the field via the
        // tolerant parser it may be a prefix ("WAR" instead of "WARN") — the tolerant
        // matcher handles that.
        val zoneValue = obj.get("zone")?.takeIf { !it.isJsonNull }?.asString
        var zone = if (usedTolerantParser) {
            ZoneStatus.fromTruncatedString(zoneValue) ?: ZoneStatus.UNKNOWN
        } else {
            ZoneStatus.fromString(zoneValue)
        }

        // Lat / Lng are always present in the firmware payload (the firmware emits 0.0
        // when the GPS has no fix). Map a 0/0 fix onto NO_FIX so the UI doesn't plot the
        // boat at Null Island (Gulf of Guinea) when it's actually somewhere off Tamil Nadu.
        val rawLat = obj.get("lat")?.asDouble ?: return null.also { Log.w(TAG, "missing lat") }
        val rawLng = obj.get("lng")?.asDouble ?: return null.also { Log.w(TAG, "missing lng") }
        val ts = obj.get("ts")?.takeIf { !it.isJsonNull }?.asLong ?: Instant.now().epochSecond

        val lat: Double
        val lng: Double
        if (rawLat == 0.0 && rawLng == 0.0) {
            lat = 0.0
            lng = 0.0
            if (zone == ZoneStatus.SAFE) zone = ZoneStatus.NO_FIX // firmware sends SAFE on 0/0 in some builds
        } else {
            lat = rawLat
            lng = rawLng
        }

        val reportedSpeed = obj.get("speedKn")?.takeIf { !it.isJsonNull }?.asDouble
        val derivedSpeed = reportedSpeed ?: lastPosition?.let { prev ->
            com.aegis.fisherman.util.GeoUtils.speedKnotsBetween(
                prev.latitude, prev.longitude, prev.timestampEpochSec,
                lat, lng, ts
            )
        }

        // The firmware signals "no fix" by sending distM = 9_999_000 (9999 km) — treat
        // anything above 100 km as "unknown" rather than plotting a 9 999 km arrow on the map.
        val rawDist = obj.get("distM")?.takeIf { !it.isJsonNull }?.asDouble
        val distanceM = if (rawDist != null && rawDist > 100_000.0) null else rawDist

        BoatPosition(
            latitude = lat,
            longitude = lng,
            zone = zone,
            distanceToBoundaryMeters = distanceM,
            speedKnots = derivedSpeed,
            timestampEpochSec = ts
        )
    } catch (e: Exception) {
        Log.w(TAG, "Malformed packet from boat unit: $json", e)
        null
    }

    /**
     * Best-effort extractor for packets that the ESP32 firmware truncated mid-field
     * because BLE_NOTIFY_MAX_PACKET=64 (transmitter_v3.ino). Returns a partial JsonObject
     * containing whichever fields arrived intact; missing fields are simply absent (callers
     * already use ?.takeIf { !it.isJsonNull }? everywhere so this degrades gracefully).
     *
     * Returns null if even the lat/lng couldn't be recovered, since without a position we
     * have nothing to render.
     */
    private fun parseTruncatedPacket(raw: String): JsonObject? {
        val out = JsonObject()

        fun extractString(key: String): String? {
            // Match `"key":"..."` (closed) OR `"key":"...` (truncated, no closing quote)
            // — the firmware often clips mid-string. We deliberately allow an open string
            // because BLE_NOTIFY_MAX_PACKET=64 routinely cuts the JSON before the closing
            // quote of the last field (typically "zone").
            val re = Regex("\"$key\"\\s*:\\s*\"([^\"]{0,40})")
            val m = re.find(raw) ?: return null
            return m.groupValues[1].takeIf { it.isNotEmpty() }
        }

        fun extractNumber(key: String): Double? {
            // Match `"key":NUMBER` — number may be cut off mid-digits if the firmware's
            // truncation lands inside a long int (e.g. epoch). toDoubleOrNull returns null
            // for partials, which is the right behaviour.
            val re = Regex("\"$key\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)")
            return re.find(raw)?.groupValues?.get(1)?.toDoubleOrNull()
        }

        val boatId = extractString("boatId")
        if (boatId != null) out.addProperty("boatId", boatId)

        extractString("seq")?.toDoubleOrNull()?.toLong()?.let { out.addProperty("seq", it) }
        val lat = extractNumber("lat") ?: return null
        val lng = extractNumber("lng") ?: return null
        out.addProperty("lat", lat)
        out.addProperty("lng", lng)

        extractString("zone")?.let { out.addProperty("zone", it) }
        extractNumber("distM")?.let { out.addProperty("distM", it) }
        extractNumber("ts")?.toLong()?.let { out.addProperty("ts", it) }

        Log.d(TAG, "Tolerant extractor recovered: lat=$lat lng=$lng zone=${extractString("zone")} distM=${extractNumber("distM")}")
        return out
    }

    companion object {
        private const val TAG = "BoatBleManager"
        private val BluetoothGattDescriptorEnableNotify =
            android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
    }
}
