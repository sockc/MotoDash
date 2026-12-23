package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class VehicleDiagnosticsTest {
    @Test fun candidateNames() {
        assertTrue(VehicleDiagnostics.candidate("NIU Link"))
        assertTrue(VehicleDiagnostics.candidate("niu"))
        assertFalse(VehicleDiagnostics.candidate("ANT@BLE24CBUB"))
    }
    @Test fun framesAreBoundedAndPreserveByteContent() {
        val f=VehicleDiagnostics.frame(10,"abcd",byteArrayOf(0,-1,127),42.5)
        assertEquals("00ff7f",f.hex)
        assertEquals(3,f.length)
        assertEquals(42.5,f.gpsKmh!!,0.0)
        val large=VehicleDiagnostics.frame(12,"abcd",ByteArray(512),Double.NaN)
        assertEquals(512,large.length)
        assertEquals(512,large.hex.length)
        assertNull(large.gpsKmh)
        var history=emptyList<VehicleFrame>()
        repeat(600){history=VehicleDiagnostics.append(history,f.copy(elapsedMs=it.toLong()))}
        assertEquals(512,history.size)
        assertEquals(88L,history.first().elapsedMs)
    }
    @Test fun reportOmitsAddressAndNameAndNeverClaimsVehicleSpeed() {
        val s=VehicleState(selectedAddress="AA:BB:CC:DD:EE:FF",selectedName="NIU PRIVATE",frames=listOf(VehicleDiagnostics.frame(1,"service",byteArrayOf(1),null)))
        val r=VehicleDiagnostics.report(s)
        assertFalse(r.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(r.contains("NIU PRIVATE"))
        assertTrue(r.contains("NOT VERIFIED"))
        assertTrue(r.contains("gps=—"))
    }
}