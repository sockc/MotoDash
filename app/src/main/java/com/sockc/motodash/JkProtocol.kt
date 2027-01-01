package com.sockc.motodash

import java.util.UUID
import kotlin.math.abs

/** Frame layout is established by a validated device-info response, never cell count. */
internal enum class JkVariant { JK02_24S, JK02_32S }
internal data class JkResponse(val type: Int, val raw: ByteArray)
internal data class JkDeviceInfo(
    val model: String, val hardwareVersion: String, val softwareVersion: String, val variant: JkVariant
)
internal data class JkLive(
    val variant: JkVariant,
    val voltage: Double,
    val current: Double, // Positive discharge, negative charge (MotoDash).
    val soc: Int?,
    val capacity: Double?, // Vendor full-charge capacity, not configured nominal capacity.
    val remaining: Double?,
    val cycleCount: Long?,
    val cells: List<Int>, // mV, contiguous physical indices only.
    val temperatures: List<Double>,
    val mosTemperature: Double?,
    val balanceState: Int?,
    val balanceCurrent: Double?,
    val protectionMask: Long?,
    val chargeMos: Boolean?,
    val dischargeMos: Boolean?,
    val cellMask: Long,
    val cycleCapacity: Double?, // Vendor total cycle capacity; NOT an offline charge/discharge counter.
    val temperatureDataComplete: Boolean
) {
    val power: Double get() = voltage * current
}

/** Read-only JK02 protocol. Pinned reference and field provenance are in docs/v0.37-rc3-jk-protocol.md. */
internal object JkProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val NOTIFY_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    val WRITE_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    const val LIVE_TYPE = 2
    const val DEVICE_INFO_TYPE = 3
    internal val preamble = byteArrayOf(0x55, 0xaa.toByte(), 0xeb.toByte(), 0x90.toByte())
    const val FRAME_SIZE = 300
    fun liveRequest(): ByteArray = readFrame(0x96)
    fun deviceInfoRequest(): ByteArray = readFrame(0x97)
    // The only commands construct fixed payload-free read requests. There is no public register write API.
    private fun readFrame(command: Int): ByteArray = ByteArray(20).apply {
        this[0] = 0xaa.toByte(); this[1] = 0x55; this[2] = 0x90.toByte(); this[3] = 0xeb.toByte()
        this[4] = command.toByte()
        this[19] = checksum(this, 19).toByte()
    }

    /** Never export/persist the raw type-3 response: other offsets may contain passwords and identifiers. */
    fun decodeDeviceInfo(frame: JkResponse): JkDeviceInfo? {
        if (frame.type != DEVICE_INFO_TYPE || !valid(frame.raw, DEVICE_INFO_TYPE)) return null
        val data = frame.raw
        val model = ascii(data, 6, 16) ?: return null
        val hardware = ascii(data, 22, 8) ?: return null
        val software = ascii(data, 30, 8) ?: return null
        val upper = model.uppercase()
        // Recognized JK family naming; exclude explicitly reported legacy JK04 family despite its 8.x firmware.
        if (!Regex("^JK[-_](?:B[12]A|BD[46]A|PB[12]A)[0-9]{1,2}S(?:[0-9]{1,2}P)?$").matches(upper)) return null
        val version = Regex("^([0-9]{1,2})\\.[0-9][0-9A-Za-z.]*$").matchEntire(software) ?: return null
        val major = version.groupValues[1].toInt()
        if (major !in 6..19) return null
        val variant = if (major >= 11) JkVariant.JK02_32S else JkVariant.JK02_24S
        return JkDeviceInfo(model, hardware, software, variant)
    }

    fun decodeLive(frame: JkResponse, variant: JkVariant): JkLive? {
        if (frame.type != LIVE_TYPE || !valid(frame.raw, LIVE_TYPE)) return null
        val data = frame.raw
        val wide = variant == JkVariant.JK02_32S
        val cellShift = if (wide) 16 else 0
        val shift = cellShift * 2
        val slots = if (wide) 32 else 24
        val mask = u32(data, 54 + cellShift)
        val allowed = (1L shl slots) - 1L
        if (mask == 0L || (mask and allowed) != mask) return null
        val count = java.lang.Long.bitCount(mask)
        // Existing battery UI uses sequential cell numbers; reject gaps instead of falsely renumbering physical cells.
        if (mask != (1L shl count) - 1L) return null
        val cells = ArrayList<Int>(count)
        for (i in 0 until slots) {
            val value = u16(data, 6 + i * 2)
            if (i < count) {
                if (value !in 1..6000) return null
                cells.add(value)
            } else if (value != 0) return null
        }
        val voltage = u32(data, 118 + shift) / 1000.0
        val sum = cells.sum() / 1000.0
        // Conservative cross-check guards wrong layout/garbage; no substitution of summed voltage.
        if (voltage <= 0.0 || abs(voltage - sum) > maxOf(2.0, sum * 0.10)) return null
        val rawCurrent = u32(data, 126 + shift).toInt()
        if (rawCurrent == Int.MIN_VALUE || abs(rawCurrent.toLong()) > 10_000_000L) return null
        val current = -rawCurrent.toDouble() / 1000.0
        val sensorMask = u8(data, 182 + shift)
        val temps = ArrayList<Double>()
        var complete = true
        val tempSlots = if (wide) intArrayOf(130 + shift, 132 + shift, 226 + shift, 224 + shift, 222 + shift)
                        else intArrayOf(130, 132)
        for ((index, at) in tempSlots.withIndex()) {
            val raw = s16(data, at)
            if (raw == -2000) continue // Documented disconnected probe sentinel.
            val value = temp(raw)
            val reported = sensorMask and (1 shl (index + 1)) != 0
            // Extra unused inputs can be flagged present; zero without a confirmed sensor is ambiguous.
            if (value != null && reported && (index < 2 || raw != 0)) temps.add(value)
            else { complete = false }
        }
        val mosAt = if (wide) 112 + shift else 134
        val mos = if (sensorMask and 1 != 0) temp(s16(data, mosAt)) else null
        val remaining = capacity(u32(data, 142 + shift), allowZero = true)
        val full = capacity(u32(data, 146 + shift), allowZero = false)
        val cycles = u32(data, 150 + shift).takeUnless { it == 0xffffffffL }
        val capacityCycles = capacity(u32(data, 154 + shift), allowZero = true)
        val protection = if (wide) u32(data, 134 + shift) else u16(data, 136).toLong()
        val balance = u8(data, 140 + shift).takeIf { it in 0..2 }
        return JkLive(
            variant, voltage, current, u8(data, 141 + shift).takeIf { it in 0..100 },
            full, remaining, cycles, cells, temps, mos,
            balance, s16(data, 138 + shift).toDouble() / 1000.0, protection,
            bool(data, 166 + shift), bool(data, 167 + shift), mask, capacityCycles,
            complete && temps.isNotEmpty()
        )
    }

    private fun temp(raw: Int): Double? = raw.takeIf { it != -2000 && it in -1000..2000 }?.div(10.0)
    private fun capacity(raw: Long, allowZero: Boolean): Double? =
        raw.takeIf { it != 0xffffffffL && (allowZero || it > 0) }?.div(1000.0)
    private fun bool(data: ByteArray, i: Int): Boolean? = when(u8(data,i)) { 0 -> false; 1 -> true; else -> null }
    private fun ascii(data: ByteArray, offset: Int, size: Int): String? {
        val raw = data.copyOfRange(offset, offset + size)
        val length = raw.indexOf(0).let { if (it >= 0) it else size }
        if (length == 0 || (0 until length).any { u8(raw,it) !in 32..126 }) return null
        return raw.copyOfRange(0,length).toString(Charsets.US_ASCII).trim().takeIf { it.isNotEmpty() }
    }
    internal fun checksum(data: ByteArray, length: Int): Int {
        var sum = 0
        for (i in 0 until length) sum += u8(data,i)
        return sum and 255
    }
    internal fun valid(data: ByteArray, type: Int): Boolean =
        data.size == FRAME_SIZE && preamble.indices.all { data[it] == preamble[it] } &&
        u8(data,4) == type && checksum(data, FRAME_SIZE - 1) == u8(data,FRAME_SIZE - 1)
    internal fun u8(data: ByteArray, i: Int): Int = data[i].toInt() and 255
    private fun u16(data: ByteArray, i: Int): Int = u8(data,i) or (u8(data,i + 1) shl 8)
    private fun s16(data: ByteArray, i: Int): Int = u16(data,i).toShort().toInt()
    private fun u32(data: ByteArray, i: Int): Long =
        u16(data,i).toLong() or (u16(data,i + 2).toLong() shl 16)
}

/** Bounded streaming reassembly; split/coalesced frames and 20-byte firmware trailers supported. */
internal class JkAssembler {
    private val buffer = ByteArray(JkProtocol.FRAME_SIZE)
    private var size = 0
    fun clear() { buffer.fill(0); size = 0 }

    fun feed(chunk: ByteArray): List<JkResponse> {
        val result = ArrayList<JkResponse>()
        for (b in chunk) {
            if (size == 0 && b != JkProtocol.preamble[0]) continue
            buffer[size++] = b
            drain(result)
        }
        return result
    }

    private fun drain(result: MutableList<JkResponse>) {
        while (size > 0) {
            val prefix = minOf(size, 4)
            if ((0 until prefix).any { buffer[it] != JkProtocol.preamble[it] }) {
                discard(1); continue
            }
            if (size < 5) return
            val type = JkProtocol.u8(buffer,4)
            // Known settings and logbook frame types are consumed but not exposed.
            if (type != 1 && type != 2 && type != 3 && type != 5) { discard(1); continue }
            if (size < JkProtocol.FRAME_SIZE) return
            if (!JkProtocol.valid(buffer,type)) { discard(1); continue }
            if (type == JkProtocol.LIVE_TYPE || type == JkProtocol.DEVICE_INFO_TYPE) {
                val safe = buffer.copyOf()
                if (type == JkProtocol.DEVICE_INFO_TYPE) {
                    // Original checksum is already verified. Keep only model/hardware/software;
                    // remove all other bytes (including passwords/serials) before returning.
                    safe.fill(0,38,299)
                    safe[299] = JkProtocol.checksum(safe,299).toByte()
                }
                result.add(JkResponse(type,safe))
            }
            if (type == JkProtocol.DEVICE_INFO_TYPE) buffer.fill(0)
            discard(JkProtocol.FRAME_SIZE)
        }
    }

    private fun discard(n: Int) {
        if (n >= size) { clear(); return }
        val old = size
        buffer.copyInto(buffer,0,n,size)
        size -= n
        buffer.fill(0,size,old)
    }
}
