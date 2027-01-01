package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JbdProtocolTest {
    private fun bytes(hex: String): ByteArray =
        hex.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    // Source: syssi/esphome-jbd-bms docs/pdus/JBD-SP04S034-L4S-200A-B-U.txt;
    // exact commit in docs/v0.37-rc2-jbd-protocol.md. Recorded data, not device testing.
    private val basicRaw = bytes("DD 03 00 1D 06 18 00 00 01 F2 01 F4 00 00 2C 7C 00 00 00 00 00 00 80 64 03 04 03 0B 8B 0B 8A 0B 84 FA 8D 77")
    private val cellRaw = bytes("DD 04 00 08 0F 45 0F 3D 0F 37 0F 3D FE C6 77")

    private fun response(register: Int, data: ByteArray, status: Int = 0): ByteArray {
        val sum = status + data.size + data.sumOf { it.toInt() and 255 }
        val check = (-sum) and 65535
        return byteArrayOf(0xdd.toByte(), register.toByte(), status.toByte(), data.size.toByte()) +
            data + byteArrayOf((check shr 8).toByte(), check.toByte(), 0x77)
    }

    private fun basicPayload() = basicRaw.copyOfRange(4, basicRaw.size - 3)
    private fun parseBasic(payload: ByteArray): JbdBasic? =
        JbdProtocol.decodeBasic(JbdAssembler().feed(response(3, payload)).single())
    private fun set16(p: ByteArray, offset: Int, value: Int) {
        p[offset] = (value shr 8).toByte()
        p[offset + 1] = value.toByte()
    }

    @Test fun readCommandsAreFixedAndEmpty() {
        assertArrayEquals(bytes("DD A5 03 00 FF FD 77"), JbdProtocol.basicRequest())
        assertArrayEquals(bytes("DD A5 04 00 FF FC 77"), JbdProtocol.cellsRequest())
        assertArrayEquals(bytes("DD A5 05 00 FF FB 77"), JbdProtocol.deviceInfoRequest())
    }

    @Test fun recordedFramesDecodeExactUnitsAndStatus() {
        val a = JbdAssembler()
        val frames = a.feed(basicRaw + cellRaw)
        assertEquals(2, frames.size)
        val basic = JbdProtocol.decodeBasic(frames[0])!!
        assertEquals(15.60, basic.voltage, 0.001)
        assertEquals(0.0, basic.current, 0.001)
        assertEquals(100, basic.soc)
        assertEquals(4.98, basic.remaining!!, 0.001)
        assertEquals(5.0, basic.capacity!!, 0.001)
        assertEquals(0, basic.cycleCount)
        assertEquals(4, basic.cellCount)
        assertEquals(22.4, basic.temperatures[0], 0.001)
        assertEquals(22.3, basic.temperatures[1], 0.001)
        assertEquals(21.7, basic.temperatures[2], 0.001)
        assertTrue(basic.temperatureDataComplete)
        assertEquals(0L, basic.balanceMask)
        assertEquals(0, basic.protectionMask)
        assertEquals(true, basic.chargeMos)
        assertEquals(true, basic.dischargeMos)
        assertEquals(listOf(3909,3901,3895,3901), JbdProtocol.decodeCells(frames[1])!!.millivolts)
    }

    @Test fun supportsAnySplitAndMultipleFrames() {
        for (i in 1 until basicRaw.size) {
            val a = JbdAssembler()
            assertTrue(a.feed(basicRaw.copyOfRange(0,i)).isEmpty())
            val result = a.feed(basicRaw.copyOfRange(i,basicRaw.size) + cellRaw)
            assertEquals(listOf(3,4), result.map { it.register })
        }
        val a = JbdAssembler()
        assertEquals(listOf(3,4), (basicRaw + cellRaw).flatMap { a.feed(byteArrayOf(it)) }.map { it.register })
    }

    @Test fun leadingNoiseAndBadChecksumDoNotYieldSamples() {
        val a = JbdAssembler()
        val bad = cellRaw.copyOf().apply { this[size - 2] = 0 }
        assertEquals(listOf(3), a.feed(bytes("AB 01 DD 80 11") + bad + basicRaw).map { it.register })
        assertTrue(a.feed(bad).isEmpty())
        assertTrue(a.feed(cellRaw.copyOf().apply { this[size-1] = 0 }).isEmpty())
        assertEquals(4,a.feed(cellRaw).single().register)
    }

    @Test fun timeoutClearDiscardsPartialAndOldData() {
        val a = JbdAssembler()
        assertTrue(a.feed(basicRaw.copyOfRange(0, 10)).isEmpty())
        a.clear()
        assertEquals(4,a.feed(cellRaw).single().register)
    }

    @Test fun validErrorResponseNeverDecodesToTelemetry() {
        val r = JbdAssembler().feed(response(3, byteArrayOf(), 0x80)).single()
        assertEquals(0x80,r.status)
        assertNull(JbdProtocol.decodeBasic(r))
        assertNull(JbdProtocol.decodeCells(r))
    }

    @Test fun positiveDischargeNegativeChargeAndPower() {
        val p = basicPayload()
        set16(p,2,1234)
        val charge = parseBasic(p)!!
        assertEquals(-12.34, charge.current, 0.001)
        assertEquals(-192.504, charge.power, 0.001)
        set16(p,2,-1234)
        val discharge = parseBasic(p)!!
        assertEquals(12.34,discharge.current,0.001)
        assertEquals(192.504,discharge.power,0.001)
    }

    @Test fun scaledCurrentCapacityAndBalanceWords() {
        val p = basicPayload()
        set16(p,2,-1234)
        set16(p,4,3000)
        set16(p,6,4000)
        set16(p,12,1)
        set16(p,14,0x8000)
        set16(p,16,0x1001)
        p[19] = 75
        p[20] = 0x83.toByte()
        p[21] = 32
        val b = parseBasic(p)!!
        assertEquals(123.4,b.current,0.001)
        assertEquals(300.0,b.remaining!!,0.001)
        assertEquals(400.0,b.capacity!!,0.001)
        assertEquals(75,b.soc)
        assertEquals(0x80000001L,b.balanceMask)
        assertEquals(0x1001,b.protectionMask)
        set16(p,2,1234)
        assertEquals(-123.4,parseBasic(p)!!.current,0.001)
    }

    @Test fun missingOptionalFieldsRemainUnknownAndInvalidCoreRejected() {
        val p = basicPayload().copyOf(23)
        p[19] = 0xff.toByte()
        set16(p,4,0xffff)
        set16(p,6,0)
        val b = parseBasic(p)!!
        assertNull(b.soc)
        assertNull(b.remaining)
        assertNull(b.capacity)
        assertTrue(b.temperatures.isEmpty())
        assertFalse(b.temperatureDataComplete)
        assertNull(JbdProtocol.decodeBasic(JbdResponse(3,0,p.copyOf(22))))
        p[21] = 0
        assertNull(parseBasic(p))
    }

    @Test fun payloadStartEndMarkersAndFirmwareTrailingBytesAreNotDelimiters() {
        val p = basicPayload() + bytes("77 DD 03 00 FF")
        val a = JbdAssembler()
        val frames = a.feed(response(3,p) + cellRaw)
        assertEquals(listOf(3,4),frames.map { it.register })
        assertEquals(15.6,JbdProtocol.decodeBasic(frames[0])!!.voltage,0.001)
        val max = response(3, basicPayload() + ByteArray(255-basicPayload().size))
        assertEquals(255,a.feed(max).single().payload.size)
    }

    @Test fun cellPacketCountAndDataMustBeValid() {
        assertNull(JbdProtocol.decodeCells(JbdResponse(4,0,byteArrayOf(1))))
        assertNull(JbdProtocol.decodeCells(JbdResponse(4,0,ByteArray(66))))
        assertNull(JbdProtocol.decodeCells(JbdResponse(4,0,byteArrayOf(0,0))))
        assertNull(JbdProtocol.decodeCells(JbdResponse(4,0,bytes("FF FF"))))
    }

    @Test fun printableHardwareInfoOnly() {
        val model = "JBD-SP04S034-L4S-200A-B-U"
        val a = JbdAssembler()
        val r = a.feed(response(5,model.toByteArray() + byteArrayOf(0,0))).single()
        assertEquals(model,JbdProtocol.decodeDeviceInfo(r)!!.hardwareVersion)
        assertNull(JbdProtocol.decodeDeviceInfo(JbdResponse(5,0,bytes("FF 00"))))
        assertNull(JbdProtocol.decodeDeviceInfo(JbdResponse(3,0,model.toByteArray())))
    }

    @Test fun unsupportedRegistersNeverYieldReadFrames() {
        val a = JbdAssembler()
        assertEquals(listOf(4),a.feed(response(0xaa,bytes("00 00")) + cellRaw).map { it.register })
    }
}
