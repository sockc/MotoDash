package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JkProtocolTest {
    private fun bytes(hex: String): ByteArray =
        hex.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
    private fun checksum(raw: ByteArray): ByteArray = raw.apply {
        this[299] = (this.take(299).sumOf { it.toInt() and 255 } and 255).toByte()
    }
    private fun info(prefix: String): ByteArray = checksum(bytes(prefix).copyOf(300))
    // Upstream recorded cell frames; device-info fixtures retain only non-sensitive first 38 bytes and recompute checksum.
    private val info24 = info("55 aa eb 90 03 fc 4a 4b 2d 42 32 41 32 34 53 32 30 50 00 00 00 00 31 30 2e 58 47 00 00 00 31 30 2e 30 37 00 00 00")
    private val info32 = info("55 aa eb 90 03 6b 4a 4b 5f 50 42 32 41 31 36 53 31 35 50 00 00 00 31 34 2e 58 41 00 00 00 31 34 2e 32 30 00 00 00")
    private val raw24 = bytes("55 aa eb 90 02 fc d4 0c d0 0c cf 0c d0 0c d0 0c cf 0c cf 0c d1 0c d0 0c cf 0c d0 0c cf 0c d2 0c d4 0c cf 0c cf 0c d0 0c cf 0c d1 0c d2 0c d2 0c d2 0c d5 0c d1 0c ff ff ff 00 d1 0c 05 00 00 03 64 00 6c 00 68 00 63 00 5f 00 5d 00 5b 00 5e 00 7f 00 79 00 6b 00 6f 00 6f 00 68 00 64 00 60 00 5b 00 58 00 58 00 5b 00 60 00 65 00 68 00 61 00 00 00 00 00 00 00 8f 33 01 00 00 00 00 00 00 00 00 00 cf 00 cf 00 ea 00 00 00 00 00 00 55 34 a7 00 00 50 c3 00 00 00 00 00 00 f9 34 00 00 64 00 40 05 1c 1c 04 00 01 00 85 06 00 00 00 00 00 00 00 00 00 00 00 00 07 00 01 00 00 00 fa 03 00 00 00 00 00 d2 3f 40 00 00 00 00 e2 04 00 00 00 00 00 01 00 03 00 00 1a 19 29 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 43")
    private val raw32 = bytes("55 aa eb 90 02 e8 ae 0c 9e 0c 9a 0c 9f 0c a1 0c 9f 0c a0 0c a0 0c 99 0c a0 0c 90 0c 99 0c a5 0c 9f 0c 99 0c aa 0c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ff ff 00 00 9f 0c 1f 00 00 0a 68 00 68 00 7a 00 73 00 72 00 85 00 70 00 67 00 82 00 77 00 65 00 66 00 7e 00 78 00 74 00 9c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ad 00 00 00 00 00 e9 c9 00 00 00 00 00 00 00 00 00 00 b1 00 b1 00 00 00 00 00 00 00 00 34 13 04 00 00 d0 07 00 00 00 00 00 00 00 00 00 00 64 00 00 00 98 a3 01 00 01 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ff 00 01 00 00 00 e2 04 00 00 01 00 f6 c7 40 40 00 00 00 00 30 14 fe 01 00 01 01 01 00 06 00 00 60 0c 00 00 00 00 00 00 ad 00 b3 00 b4 00 90 03 da 26 9d 07 18 06 00 00 80 51 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 fe ff 7f dd 2f 01 01 b0 07 00 00 00 16")

    private fun frame(bytes: ByteArray): JkResponse = JkAssembler().feed(bytes).single()
    private fun live(raw: ByteArray, variant: JkVariant): JkLive? = JkProtocol.decodeLive(frame(raw),variant)
    private fun put32(data: ByteArray, i: Int, value: Long) {
        for (j in 0..3) data[i+j] = (value shr (8*j)).toByte()
    }
    private fun put16(data: ByteArray, i: Int, value: Int) {
        data[i] = value.toByte(); data[i+1] = (value shr 8).toByte()
    }

    @Test fun exactReadOnlyRequests() {
        val live = JkProtocol.liveRequest()
        val info = JkProtocol.deviceInfoRequest()
        assertArrayEquals(bytes("AA 55 90 EB 96 00 00 00 00 00 00 00 00 00 00 00 00 00 00 10"),live)
        assertArrayEquals(bytes("AA 55 90 EB 97 00 00 00 00 00 00 00 00 00 00 00 00 00 00 11"),info)
    }

    @Test fun sameSerialCountIsNotAProtocolVersion() {
        assertEquals(JkVariant.JK02_24S, JkProtocol.decodeDeviceInfo(frame(info24))!!.variant)
        assertEquals(JkVariant.JK02_32S, JkProtocol.decodeDeviceInfo(frame(info32))!!.variant)
        assertEquals("JK_PB2A16S15P", JkProtocol.decodeDeviceInfo(frame(info32))!!.model)
        assertEquals("14.20",JkProtocol.decodeDeviceInfo(frame(info32))!!.softwareVersion)
        val changed = info24.copyOf()
        "11.21h".toByteArray().copyInto(changed,30)
        assertEquals(JkVariant.JK02_32S,JkProtocol.decodeDeviceInfo(frame(checksum(changed)))!!.variant)
    }

    @Test fun legacyAndUnknownIdentityRejected() {
        val legacy = info24.copyOf()
        legacy.fill(0,6,22)
        "JK-B5A24S".toByteArray().copyInto(legacy,6)
        legacy.fill(0,30,38); "8.0.3M".toByteArray().copyInto(legacy,30)
        assertNull(JkProtocol.decodeDeviceInfo(frame(checksum(legacy))))
        val older = info24.copyOf()
        older.fill(0,30,38); "3.3.0".toByteArray().copyInto(older,30)
        assertNull(JkProtocol.decodeDeviceInfo(frame(checksum(older))))
        val unknown = info24.copyOf()
        unknown.fill(0,30,38)
        assertNull(JkProtocol.decodeDeviceInfo(frame(checksum(unknown))))
        val future = info24.copyOf()
        future.fill(0,30,38); "20.1".toByteArray().copyInto(future,30)
        assertNull(JkProtocol.decodeDeviceInfo(frame(checksum(future))))
        val foreign = info24.copyOf()
        foreign[6] = 0x58
        assertNull(JkProtocol.decodeDeviceInfo(frame(checksum(foreign))))
    }

    @Test fun deviceInfoSensitiveOffsetsRemovedBeforeEmission() {
        val incoming=info24.copyOf()
        "dummy-private-field".toByteArray().copyInto(incoming,50)
        val safe=frame(checksum(incoming)).raw
        assertTrue(safe.copyOfRange(38,299).all { it == 0.toByte() })
        assertEquals(JkVariant.JK02_24S,JkProtocol.decodeDeviceInfo(JkResponse(3,safe))!!.variant)
    }

    @Test fun recorded24sDecodesCoreFields() {
        val b = live(raw24,JkVariant.JK02_24S)!!
        assertEquals(24,b.cells.size)
        assertEquals(78.735,b.voltage,0.00001)
        assertEquals(0.0,b.current,0.00001)
        assertEquals(85,b.soc)
        assertEquals(42.804,b.remaining!!,0.00001)
        assertEquals(50.0,b.capacity!!,0.00001)
        assertEquals(13.561,b.cycleCapacity!!,0.00001)
        assertEquals(0L,b.cycleCount)
        assertEquals(listOf(20.7,20.7),b.temperatures)
        assertEquals(23.4,b.mosTemperature!!,0.00001)
        assertEquals(true,b.chargeMos)
        assertEquals(false,b.dischargeMos)
        assertEquals(0xffffffL,b.cellMask)
        assertTrue(b.temperatureDataComplete)
        assertNull(live(raw24,JkVariant.JK02_32S))
    }

    @Test fun recorded32sUsesWideOffsetsEvenOn16Cells() {
        val b = live(raw32,JkVariant.JK02_32S)!!
        assertEquals(16,b.cells.size)
        assertEquals(51.689,b.voltage,0.00001)
        assertEquals(52,b.soc)
        assertEquals(1.043,b.remaining!!,0.00001)
        assertEquals(2.0,b.capacity!!,0.00001)
        assertEquals(listOf(17.7,17.7,18.0,17.9,17.3),b.temperatures)
        assertEquals(17.3,b.mosTemperature!!,0.00001)
        assertEquals(0xffffL,b.cellMask)
        assertNull(live(raw32,JkVariant.JK02_24S))
    }

    @Test fun signedCurrentAndProtectionsUseVariantOffsets() {
        val a = raw24.copyOf()
        put32(a,126,12345)
        put16(a,136,0x8001)
        val b = live(checksum(a),JkVariant.JK02_24S)!!
        assertEquals(-12.345,b.current,0.00001)
        assertEquals(0x8001L,b.protectionMask)
        val c = raw32.copyOf()
        put32(c,158,-12345)
        put32(c,166,0x80010002L)
        val d = live(checksum(c),JkVariant.JK02_32S)!!
        assertEquals(12.345,d.current,0.00001)
        assertEquals(0x80010002L,d.protectionMask)
        assertEquals(d.voltage*d.current,d.power,0.00001)
    }

    @Test fun missingOptionalValuesAndUnconnectedSensorsAreNotZeros() {
        val p=raw32.copyOf()
        p[173]=0xff.toByte()
        put32(p,174,0xffffffffL); put32(p,178,0)
        put32(p,182,0xffffffffL);put32(p,186,0xffffffffL)
        put16(p,162,-2000);put16(p,164,-123);put16(p,144,-2000)
        put16(p,258,-2000);put16(p,256,-2000);put16(p,254,-2000)
        p[198]=0xff.toByte()
        val b=live(checksum(p),JkVariant.JK02_32S)!!
        assertNull(b.soc);assertNull(b.capacity);assertNull(b.remaining)
        assertNull(b.cycleCount);assertNull(b.cycleCapacity);assertNull(b.mosTemperature)
        assertNull(b.chargeMos)
        assertEquals(listOf(-12.3),b.temperatures)
    }

    @Test fun invalidCellMaskAndVoltageCannotBecomeSamples() {
        val p=raw32.copyOf();put32(p,70,0x7fff)
        assertNull(live(checksum(p),JkVariant.JK02_32S))
        val missing=raw32.copyOf();put16(missing,6,0)
        assertNull(live(checksum(missing),JkVariant.JK02_32S))
        val wrong=raw32.copyOf();put32(wrong,150,12000)
        assertNull(live(checksum(wrong),JkVariant.JK02_32S))
    }

    @Test fun allSplitPositionsAndCoalescedFrames() {
        for(i in 1 until 300){
            val a=JkAssembler()
            assertTrue(a.feed(raw24.copyOfRange(0,i)).isEmpty())
            val result=a.feed(raw24.copyOfRange(i,300)+raw32)
            assertEquals(listOf(2,2),result.map{it.type})
            assertArrayEquals(raw24,result[0].raw)
            assertArrayEquals(raw32,result[1].raw)
        }
    }

    @Test fun corruptedFrameNoiseAndTrailerRecovery() {
        val a=JkAssembler()
        val bad=raw24.copyOf().apply{this[299]=(this[299].toInt() xor 1).toByte()}
        val result=a.feed(bytes("01 55 55 AA 12")+bad+ByteArray(20)+raw32+ByteArray(20)+info24)
        assertEquals(listOf(2,3),result.map{it.type})
        assertArrayEquals(raw32,result[0].raw)
        assertEquals(JkVariant.JK02_24S,JkProtocol.decodeDeviceInfo(result[1])!!.variant)
    }

    @Test fun embeddedMagicIsNotDelimiterAndIgnoredTypesNotExposed() {
        val p=raw24.copyOf()
        bytes("55 AA EB 90").copyInto(p,290)
        val a=JkAssembler()
        assertEquals(1,a.feed(checksum(p)).size)
        val settings=raw24.copyOf().apply{this[4]=1}
        val history=raw32.copyOf().apply{this[4]=5}
        assertEquals(listOf(2),a.feed(checksum(settings)+checksum(history)+raw24).map{it.type})
    }

    @Test fun clearAndManualResponseValidation() {
        val a=JkAssembler()
        assertTrue(a.feed(raw24.copyOfRange(0,150)).isEmpty())
        a.clear()
        assertArrayEquals(raw32,a.feed(raw32).single().raw)
        assertNull(JkProtocol.decodeLive(JkResponse(2,raw24.copyOf(299)),JkVariant.JK02_24S))
        assertNull(JkProtocol.decodeLive(JkResponse(2,raw24.copyOf().apply{this[9]=0}),JkVariant.JK02_24S))
    }
}
