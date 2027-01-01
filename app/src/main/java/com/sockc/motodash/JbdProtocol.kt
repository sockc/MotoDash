package com.sockc.motodash

import java.util.UUID

/** JBD standard read responses; never interpret these masks using ANT definitions. */
internal data class JbdResponse(val register: Int, val status: Int, val payload: ByteArray)
internal data class JbdBasic(
    val voltage: Double,
    val current: Double, // MotoDash convention: positive discharge, negative charge.
    val soc: Int?,
    val capacity: Double?,
    val remaining: Double?,
    val cycleCount: Int?,
    val cellCount: Int,
    val temperatures: List<Double>, // Celsius, only complete and plausible values.
    val balanceMask: Long?,
    val protectionMask: Int?,
    val chargeMos: Boolean?,
    val dischargeMos: Boolean?,
    val rawFetStatus: Int,
    val temperatureSensorCount: Int,
    val temperatureDataComplete: Boolean,
    val softwareVersionRaw: Int
) {
    val power: Double get() = voltage * current
}
internal data class JbdCells(val millivolts: List<Int>)
internal data class JbdDeviceInfo(val hardwareVersion: String)

/**
 * Independently implemented standard JBD read codec.
 * Protocol reference: syssi/esphome-jbd-bms, 69ff6efa830e0ec1f9acbcb6c8d8e4f2ae31a704,
 * Apache-2.0. See docs/v0.37-rc2-jbd-protocol.md for offsets and provenance.
 * No generic public register request, password exchange, configuration or control.
 */
internal object JbdProtocol {
    const val BASIC_REGISTER = 0x03
    const val CELLS_REGISTER = 0x04
    const val DEVICE_INFO_REGISTER = 0x05
    val SERVICE_UUID: UUID = UUID.fromString("0000ff00-0000-1000-8000-00805f9b34fb")
    val NOTIFY_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val WRITE_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")
    fun basicRequest(): ByteArray = request(BASIC_REGISTER)
    fun cellsRequest(): ByteArray = request(CELLS_REGISTER)
    fun deviceInfoRequest(): ByteArray = request(DEVICE_INFO_REGISTER)
    private fun request(register: Int): ByteArray {
        // A5 is the read command. Byte 3 is always zero (no payload).
        val check = (-register) and 0xffff
        return byteArrayOf(0xdd.toByte(), 0xa5.toByte(), register.toByte(), 0,
            (check ushr 8).toByte(), check.toByte(), 0x77)
    }
    internal fun supportedRegister(register: Int): Boolean =
        register == BASIC_REGISTER || register == CELLS_REGISTER || register == DEVICE_INFO_REGISTER

    fun decodeBasic(response: JbdResponse): JbdBasic? {
        if (response.register != BASIC_REGISTER || response.status != 0) return null
        val p = response.payload
        // Standard fixed prefix ends with the temperature sensor count.
        if (p.size < 23) return null
        val voltage = u16(p, 0) / 100.0
        val count = u8(p, 21)
        if (voltage <= 0.0 || count !in 1..32) return null
        val fet = u8(p, 20)
        val divisor = if (fet and 0x80 != 0) 10.0 else 100.0
        val current = -u16(p, 2).toShort().toInt() / divisor
        val remainingRaw = u16(p, 4)
        val capacityRaw = u16(p, 6)
        val cycles = u16(p, 8)
        val tempCount = u8(p, 22)
        val available = minOf(tempCount, 6, (p.size - 23) / 2)
        val temperatures = ArrayList<Double>(available)
        for (i in 0 until available) {
            val raw = u16(p, 23 + i * 2)
            val c = (raw - 2731) / 10.0
            // Omit protocol/all-zero/all-ones garbage and do not synthesize missing readings.
            if (raw != 0 && raw != 0xffff && c in -100.0..200.0) temperatures.add(c)
        }
        val balance = (u16(p, 14).toLong() shl 16) or u16(p, 12).toLong()
        return JbdBasic(
            voltage, current,
            u8(p, 19).takeIf { it in 0..100 },
            capacityRaw.takeIf { it > 0 && it != 0xffff }?.div(divisor),
            remainingRaw.takeIf { it != 0xffff }?.div(divisor),
            cycles.takeIf { it != 0xffff },
            count, temperatures,
            balance, u16(p, 16),
            fet and 1 != 0, fet and 2 != 0, fet,
            tempCount, available == tempCount && temperatures.size == tempCount, u8(p, 18)
        )
    }

    fun decodeCells(response: JbdResponse): JbdCells? {
        if (response.register != CELLS_REGISTER || response.status != 0) return null
        val p = response.payload
        if (p.size !in 2..64 || p.size % 2 != 0) return null
        val values = (0 until p.size step 2).map { u16(p, it) }
        // A missing or impossible cell voltage must not make a fabricated min/delta.
        if (values.any { it !in 1..6000 }) return null
        return JbdCells(values)
    }

    fun decodeDeviceInfo(response: JbdResponse): JbdDeviceInfo? {
        if (response.register != DEVICE_INFO_REGISTER || response.status != 0) return null
        val p = response.payload
        val end = p.indexOf(0).let { if (it < 0) p.size else it }
        if (end == 0 || (0 until end).any { u8(p, it) !in 0x20..0x7e }) return null
        val model = p.copyOfRange(0, end).toString(Charsets.US_ASCII).trim()
        return model.takeIf { it.isNotEmpty() }?.let(::JbdDeviceInfo)
    }

    internal fun u8(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xff
    internal fun u16(bytes: ByteArray, offset: Int): Int =
        (u8(bytes, offset) shl 8) or u8(bytes, offset + 1)
}

/**
 * One-byte length makes 262 the maximum full response size.
 * Header/length determine framing (DD and 77 are legal inside payloads).
 * Invalid candidates are discarded one start byte at a time; multiple complete
 * frames in a notification and split notifications are supported. The transport
 * owns response timeouts and must call clear() on expiration/rebind/disconnect.
 */
internal class JbdAssembler {
    private val buffer = ByteArray(262)
    private var size = 0

    fun clear() { size = 0 }

    fun feed(chunk: ByteArray): List<JbdResponse> {
        val frames = ArrayList<JbdResponse>()
        for (byte in chunk) {
            if (size == 0 && byte != 0xdd.toByte()) continue
            if (size == buffer.size) discard(1)
            buffer[size++] = byte
            drain(frames)
        }
        return frames
    }

    private fun drain(frames: MutableList<JbdResponse>) {
        while (size > 0) {
            if (buffer[0] != 0xdd.toByte()) {
                discard(1)
                continue
            }
            if (size < 4) return
            val register = JbdProtocol.u8(buffer, 1)
            if (!JbdProtocol.supportedRegister(register)) {
                discard(1)
                continue
            }
            val status = JbdProtocol.u8(buffer, 2)
            val length = JbdProtocol.u8(buffer, 3)
            // Known successful cell/basic packet lengths; reject impossible candidate headers.
            if (status == 0 && ((register == JbdProtocol.BASIC_REGISTER && length < 23) ||
                (register == JbdProtocol.CELLS_REGISTER && (length !in 2..64 || length % 2 != 0)) ||
                (register == JbdProtocol.DEVICE_INFO_REGISTER && length == 0))) {
                discard(1)
                continue
            }
            val total = length + 7
            if (size < total) return
            var sum = 0
            for (i in 2 until total - 3) sum += JbdProtocol.u8(buffer, i)
            val checksum = (-sum) and 0xffff
            if (buffer[total - 1] != 0x77.toByte() || JbdProtocol.u16(buffer, total - 3) != checksum) {
                discard(1)
                continue
            }
            // Preserve checked error status for caller diagnostics; no decoder accepts it.
            frames.add(JbdResponse(register, status, buffer.copyOfRange(4, total - 3)))
            discard(total)
        }
    }

    private fun discard(count: Int) {
        if (count >= size) { size = 0; return }
        buffer.copyInto(buffer, 0, count, size)
        size -= count
    }
}
