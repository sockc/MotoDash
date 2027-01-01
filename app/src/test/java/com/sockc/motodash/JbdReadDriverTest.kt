package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JbdReadDriverTest {
    private fun bytes(h:String)=h.trim().split(Regex("\\s+")).map{it.toInt(16).toByte()}.toByteArray()
    private val basic=bytes("DD 03 00 1D 06 18 00 00 01 F2 01 F4 00 00 2C 7C 00 00 00 00 00 00 80 64 03 04 03 0B 8B 0B 8A 0B 84 FA 8D 77")
    private val cells=bytes("DD 04 00 08 0F 45 0F 3D 0F 37 0F 3D FE C6 77")
    @Test fun liveRequiresExpectedRegistersAndCompletePair(){
        val d=JbdReadDriver()
        assertTrue(d.receive(basic+cells).isEmpty())
        assertArrayEquals(JbdProtocol.basicRequest(),d.request(d.nextOperation()))
        assertNull(d.request(BmsReadOperation.Cells))
        assertTrue(d.receive(cells).isEmpty())
        assertTrue(d.awaiting)
        assertTrue(d.receive(basic.copyOfRange(0,8)).isEmpty())
        assertTrue(d.receive(basic.copyOfRange(8,basic.size)+cells).isEmpty())
        assertFalse(d.awaiting)
        assertEquals(BmsReadOperation.Cells,d.nextOperation())
        assertArrayEquals(JbdProtocol.cellsRequest(),d.request(d.nextOperation()))
        val result=d.receive(cells)
        assertEquals(1,result.size)
        val sample=(result.single() as BmsReadFrame.Live).battery!!
        assertEquals(BmsFamily.JBD,sample.family)
        assertEquals(15.6,sample.voltage,.001)
        assertEquals(4,sample.cells.size)
        assertNull(sample.counters.chargeAh)
        assertNull(sample.counters.dischargeAh)
        assertEquals(BmsReadOperation.DeviceInfo,d.nextOperation())
        assertArrayEquals(JbdProtocol.deviceInfoRequest(),d.request(d.nextOperation()))
        assertTrue(d.waitingForInfo)
        d.abandonInfo()
        assertEquals(BmsReadOperation.Live(false),d.nextOperation())
    }
    @Test fun generationResetRejectsOldCellsAndUnsupportedOps(){
        val d=JbdReadDriver()
        assertNull(d.request(BmsReadOperation.History(1)))
        d.request(d.nextOperation())
        d.receive(basic)
        d.request(d.nextOperation())
        d.clear()
        assertFalse(d.awaiting)
        assertTrue(d.receive(cells).isEmpty())
        assertEquals(BmsReadOperation.Live(false),d.nextOperation())
        assertNull(d.request(BmsReadOperation.Cells))
        d.request(d.nextOperation())
        assertTrue(d.receive(cells).isEmpty())
        assertTrue(d.awaiting)
    }
    @Test fun brandHintsAndCanonicalAssetProtocolsDontEnableUnknown(){
        assertEquals(BmsFamily.ANT,BmsDiscovery.hint("ANT@BLE123"))
        assertEquals(BmsFamily.JBD,BmsDiscovery.hint("JBD-BMS"))
        assertNull(BmsDiscovery.hint("Unknown shared UUID"))
        assertEquals(BmsFamily.JK,BmsDiscovery.hint("JK-BMS"))
        assertEquals(BmsFamily.JBD,BmsDeviceProfile.family("JBD"))
        assertEquals(BmsFamily.ANT,BmsDeviceProfile.family("ANT_LEGACY"))
        assertTrue(BmsReadDrivers.open(BmsFamily.JK) is JkReadDriver)
    }
    @Test fun sourceFamilyLockNeverReinterpretsVerifiedHistory(){
        assertEquals(BmsFamily.ANT,BmsDeviceProfile.locked(null,null,null,true))
        assertNull(BmsDeviceProfile.locked(null,null,BmsFamily.ANT,true))
        assertEquals(BmsFamily.JBD,BmsDeviceProfile.locked(null,BmsFamily.JBD,BmsFamily.ANT,false))
        assertEquals(BmsFamily.ANT,BmsDeviceProfile.locked(BmsFamily.ANT,null,BmsFamily.JBD,false))
        assertNull(BmsDeviceProfile.locked(null,null,null,false))
        assertTrue(BmsDeviceProfile.admits(BmsFamily.JBD,null,null,BmsFamily.ANT,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JBD,null,BmsFamily.ANT,BmsFamily.ANT,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.ANT,null,BmsFamily.JBD,BmsFamily.JBD,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JBD,null,null,null,true,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JBD,null,null,null,false,true))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.ANT,null,null,null,false,true))
        assertTrue(BmsDeviceProfile.admits(BmsFamily.JBD,BmsFamily.JBD,null,null,false,true))
        assertTrue(BmsDeviceProfile.admits(BmsFamily.JK,null,null,null,false,false))
        assertFalse(BmsDeviceProfile.admits(BmsFamily.JBD,BmsFamily.JBD,BmsFamily.ANT,null,false,true))
    }
}
