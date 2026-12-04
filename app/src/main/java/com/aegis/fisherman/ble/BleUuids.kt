package com.aegis.fisherman.ble

import java.util.UUID

/**
 * BLE contract between the phone and the boat unit's ESP32.
 *
 * IMPORTANT: These UUIDs match the Nordic UART service used by the AEGIS SMBDS
 * firmware (transmitter_v3.ino :: initBLE()). They MUST stay in sync on both
 * sides — change one, change the other.
 *
 * Payload format (sent as UTF-8 JSON bytes on POSITION_CHARACTERISTIC_UUID, via notify).
 * The exact wire format is produced by transmitter_v3.ino :: buildJsonPacket():
 * {
 *   "boatId": "B-01",        // boat identifier from config.h :: BOAT_ID
 *   "seq":    12345,         // monotonically-increasing packet counter
 *   "lat":    8.0832,        // decimal degrees (0.0 / 0.0 when GPS has no fix)
 *   "lng":    77.5495,       // decimal degrees (0.0 / 0.0 when GPS has no fix)
 *   "zone":   "WARN",        // firmware's SHORT codes: "NOFIX" | "SAFE" | "WARN" | "DANG"
 *                            //   (see zoneShort() in transmitter_v3.ino; ZoneStatus.fromString()
 *                            //   in Models.kt accepts both the short and the long form)
 *   "distM":  4200,          // distance to the boundary in metres; ~9_999_000 means "no fix"
 *   "ts":     1735689600     // unix epoch seconds (boat unit's own clock)
 * }
 *
 * The payload is small (≈ 90 bytes) and is emitted once per loop tick (≈ 1 Hz)
 * over BLE notify. We request a 247-byte MTU during GATT setup so a single
 * notification always carries the full packet — see BoatBleManager.onMtuChanged.
 *
 * This deliberately mirrors the {latitude, longitude, zone, timestamp} record the
 * boat unit already builds for its SD-card log and LoRa uplink (AEGIS doc, §5.1) —
 * the BLE link to the phone is just a third consumer of the same data.
 */
object BleUuids {
    val AEGIS_SERVICE_UUID: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val POSITION_CHARACTERISTIC_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")

    // Standard Client Characteristic Configuration Descriptor - needed to enable notifications.
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Advertised local name to filter for during scanning. Set this to whatever
    // BLEDevice::setName(...) or NimBLE equivalent uses on the ESP32.
    const val DEVICE_NAME_PREFIX = "AEGIS-BOAT"
}
