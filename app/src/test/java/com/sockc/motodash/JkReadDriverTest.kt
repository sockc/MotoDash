package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JkReadDriverTest{
    private fun bytes(hex:String)=hex.trim().split(Regex("\\s+")).map{it.toInt(16).toByte()}.toByteArray()
    private fun checksum(raw:ByteArray)=raw.apply{this[299]=(take(299).sumOf{it.toInt() and 255} and 255).toByte()}
    // Recorded fixtures from the upstream protocol evidence in JkProtocolTest.
    // Device info contains only non-sensitive prefix fields; no serial/password.
    private val info24=checksum(bytes("55 aa eb 90 03 fc 4a 4b 2d 42 32 41 32 34 53 32 30 50 00 00 00 00 31 30 2e 58 47 00 00 00 31 30 2e 30 37 00 00 00").copyOf(300))
    private val info32=checksum(bytes("55 aa eb 90 03 6b 4a 4b 5f 50 42 32 41 31 36 53 31 35 50 00 00 00 31 34 2e 58 41 00 00 00 31 34 2e 32 30 00 00 00").copyOf(300))
    private val live24=bytes("55 aa eb 90 02 fc d4 0c d0 0c cf 0c d0 0c d0 0c cf 0c cf 0c d1 0c d0 0c cf 0c d0 0c cf 0c d2 0c d4 0c cf 0c cf 0c d0 0c cf 0c d1 0c d2 0c d2 0c d2 0c d5 0c d1 0c ff ff ff 00 d1 0c 05 00 00 03 64 00 6c 00 68 00 63 00 5f 00 5d 00 5b 00 5e 00 7f 00 79 00 6b 00 6f 00 6f 00 68 00 64 00 60 00 5b 00 58 00 58 00 5b 00 60 00 65 00 68 00 61 00 00 00 00 00 00 00 8f 33 01 00 00 00 00 00 00 00 00 00 cf 00 cf 00 ea 00 00 00 00 00 00 55 34 a7 00 00 50 c3 00 00 00 00 00 00 f9 34 00 00 64 00 40 05 1c 1c 04 00 01 00 85 06 00 00 00 00 00 00 00 00 00 00 00 00 07 00 01 00 00 00 fa 03 00 00 00 00 00 d2 3f 40 00 00 00 00 e2 04 00 00 00 00 00 01 00 03 00 00 1a 19 29 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 43")
    private val live32=bytes("55 aa eb 90 02 e8 ae 0c 9e 0c 9a 0c 9f 0c a1 0c 9f 0c a0 0c a0 0c 99 0c a0 0c 90 0c 99 0c a5 0c 9f 0c 99 0c aa 0c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ff ff 00 00 9f 0c 1f 00 00 0a 68 00 68 00 7a 00 73 00 72 00 85 00 70 00 67 00 82 00 77 00 65 00 66 00 7e 00 78 00 74 00 9c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ad 00 00 00 00 00 e9 c9 00 00 00 00 00 00 00 00 00 00 b1 00 b1 00 00 00 00 00 00 00 00 34 13 04 00 00 d0 07 00 00 00 00 00 00 00 00 00 00 64 00 00 00 98 a3 01 00 01 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ff 00 01 00 00 00 e2 04 00 00 01 00 f6 c7 40 40 00 00 00 00 30 14 fe 01 00 01 01 01 00 06 00 00 60 0c 00 00 00 00 00 00 ad 00 b3 00 b4 00 90 03 da 26 9d 07 18 06 00 00 80 51 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 fe ff 7f dd 2f 01 01 b0 07 00 00 00 16")

    @Test fun sharedUuidRoutesRequireUniqueCharacteristicInstances(){
        assertEquals(JkGattRoute(12,12),JkGattRoutePlan.select(listOf(JkGattFeature(12,true,true,true))))
        assertEquals(JkGattRoute(3,5),JkGattRoutePlan.select(listOf(JkGattFeature(3,true,false,false),JkGattFeature(5,false,true,true))))
        assertNull(JkGattRoutePlan.select(listOf(JkGattFeature(3,true,false,false),JkGattFeature(5,false,true,false))))
        assertNull(JkGattRoutePlan.select(listOf(JkGattFeature(3,true,false,false),JkGattFeature(3,false,true,true))))
        assertNull(JkGattRoutePlan.select(listOf(JkGattFeature(3,true,false,false),JkGattFeature(4,true,false,false),JkGattFeature(5,false,true,true))))
        assertNull(JkGattRoutePlan.select(listOf(JkGattFeature(3,true,true,true),JkGattFeature(5,false,true,true))))
        val rx=JkGattIdentity(JkProtocol.SERVICE_UUID,1,JkProtocol.NOTIFY_UUID,5)
        assertEquals(rx,JkGattIdentity(JkProtocol.SERVICE_UUID,1,JkProtocol.NOTIFY_UUID,5))
        assertNotEquals(rx,JkGattIdentity(JkProtocol.SERVICE_UUID,1,JkProtocol.WRITE_UUID,3))
        assertNotEquals(rx,JkGattIdentity(JkProtocol.SERVICE_UUID,2,JkProtocol.NOTIFY_UUID,5))
    }
    @Test fun infoMustPrecedeStreamingAndPushFramesDoNotIssueMoreCommands(){
        val d=JkReadDriver()
        assertTrue(d.receive(live24).isEmpty())
        assertNull(d.request(BmsReadOperation.Live(false)))
        assertNull(d.request(BmsReadOperation.History(1)))
        assertArrayEquals(JkProtocol.deviceInfoRequest(),d.request(d.nextOperation()!!))
        assertTrue(d.awaitingInfo)
        assertTrue(d.receive(live24).isEmpty())
        assertTrue(d.receive(info24.copyOfRange(0,32)).isEmpty())
        val info=d.receive(info24.copyOfRange(32,300)+live24)
        assertEquals(1,info.size)
        assertEquals(JkVariant.JK02_24S,(info.single() as BmsReadFrame.JkInfo).info.variant)
        assertArrayEquals(JkProtocol.liveRequest(),d.request(d.nextOperation()!!))
        assertTrue(d.streaming);assertNull(d.nextOperation())
        val samples=d.receive(live24+live24)
        assertEquals(2,samples.size)
        val b=(samples[0] as BmsReadFrame.Live).battery!!
        assertEquals(BmsFamily.JK,b.family);assertEquals(24,b.cells.size)
        assertEquals(78.735,b.voltage,0.001)
        assertNull(b.counters.chargeAh);assertNull(b.counters.dischargeAh)
        assertNull(d.request(BmsReadOperation.Live(false)))
        assertNull((d.receive(live32).single() as BmsReadFrame.Live).battery)
        d.clear();assertFalse(d.streaming);assertNull(d.info)
        assertTrue(d.receive(live24).isEmpty())
        assertEquals(BmsReadOperation.DeviceInfo,d.nextOperation())
    }
    @Test fun explicitVariantCannotOverrideConflictingOrUnknownDeviceInfo(){
        val d=JkReadDriver(JkVariant.JK02_32S)
        d.request(d.nextOperation()!!)
        assertTrue(d.receive(info24).isEmpty())
        assertNotNull(d.rejection);assertNull(d.nextOperation())
        assertTrue(d.receive(live24).isEmpty())
        d.clear();d.request(d.nextOperation()!!);d.receive(info32)
        assertEquals(JkVariant.JK02_32S,d.info?.variant)
        d.request(d.nextOperation()!!)
        assertNotNull((d.receive(live32).single() as BmsReadFrame.Live).battery)
        val unknown=info24.copyOf();unknown.fill(0,30,38);checksum(unknown)
        d.clear();d.request(d.nextOperation()!!);d.receive(unknown)
        assertNotNull(d.rejection);assertNull(d.nextOperation())
    }
    @Test fun boundedInformationWriteAndPushTimeouts(){
        assertNull(JkLinkPolicy.timeout(1000,100,0,false,0,true,500))
        assertEquals(JkLinkTimeout.DEVICE_INFO,JkLinkPolicy.timeout(4500,100,0,false,0,true,500))
        assertEquals(JkLinkTimeout.WRITE_CALLBACK,JkLinkPolicy.timeout(3000,100,0,true,500,true,500))
        assertEquals(JkLinkTimeout.NO_LIVE,JkLinkPolicy.timeout(12101,100,0,false,0,false,0))
        assertNull(JkLinkPolicy.timeout(10000,100,8000,false,0,false,0))
        assertEquals(JkLinkTimeout.NO_LIVE,JkLinkPolicy.timeout(14001,100,8000,false,0,false,0))
    }
    @Test fun assetsAndLegacyLocksKeepFamilyAndVariantIndependent(){
        assertEquals(BmsFamily.JK,BmsDiscovery.hint("JK-TEST"))
        assertEquals(BmsFamily.JK,BmsDeviceProfile.family("JK02_32S"))
        assertEquals(JkVariant.JK02_24S,BmsDeviceProfile.variant("JK02_24S"))
        assertEquals("JK02_32S",BmsDeviceProfile.protocolFor(BmsFamily.JK,JkVariant.JK02_32S))
        assertEquals("JK",BmsDeviceProfile.protocolFor(BmsFamily.JK,null))
        assertTrue(BmsDeviceProfile.admits(BmsFamily.JK,null,null,null,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JK,null,BmsFamily.ANT,BmsFamily.ANT,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JK,null,null,null,true,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JK,null,null,null,false,true))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JBD,BmsFamily.JK,BmsFamily.JK,BmsFamily.JK,false,false))
        assertTrue(BmsDeviceProfile.admitsVariant(null,null,JkVariant.JK02_32S))
        assertTrue(BmsDeviceProfile.admitsVariant(JkVariant.JK02_24S,null,null))
        assertFalse(BmsDeviceProfile.admitsVariant(JkVariant.JK02_24S,null,JkVariant.JK02_32S))
        assertFalse(BmsDeviceProfile.admitsVariant(null,JkVariant.JK02_24S,JkVariant.JK02_32S))
        assertFalse(BmsDeviceProfile.admitsVariant(JkVariant.JK02_24S,JkVariant.JK02_32S,null))
    }

    @Test fun delayedIdenticalInformationIsBenignButContradictionRejectsPendingSamples(){
        val d=JkReadDriver()
        d.request(d.nextOperation()!!);d.receive(info24);d.request(d.nextOperation()!!)
        val benign=d.receive(info24+live24)
        assertEquals(1,benign.size)
        assertNotNull((benign.single() as BmsReadFrame.Live).battery)
        assertNull(d.rejection)
        // A valid but contradictory info frame in the same chunk must cancel
        // even a preceding candidate live frame from that callback.
        assertTrue(d.receive(live24+info32+live32).isEmpty())
        assertEquals(JkIdentityRefusal.CHANGED,d.rejection)
        assertTrue(d.receive(live24).isEmpty())
        assertNull(d.nextOperation())
    }
    @Test fun verifiedMetadataOnlyMatchesSameHardwareAndRefusalReasonsAreSanitized(){
        val old=JkDeviceInfo("JK-B2A24S20P","10.XG","10.07",JkVariant.JK02_24S)
        assertTrue(BmsDeviceProfile.sameJkHardware(old,old.copy(softwareVersion="10.08")))
        assertFalse(BmsDeviceProfile.sameJkHardware(old,old.copy(model="JK-PB2A16S15P")))
        assertFalse(BmsDeviceProfile.sameJkHardware(old,old.copy(hardwareVersion="11.XG")))
        assertFalse(BmsDeviceProfile.sameJkHardware(old,old.copy(variant=JkVariant.JK02_32S)))
        assertTrue(JkIdentityRefusal.recognized(JkIdentityRefusal.CHANGED))
        assertFalse(JkIdentityRefusal.recognized("private raw device info"))
    }
}
