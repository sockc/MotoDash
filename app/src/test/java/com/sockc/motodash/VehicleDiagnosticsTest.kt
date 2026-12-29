package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class VehicleDiagnosticsTest {
    @Test fun manualDualChannelPolicy() {
        val a=NiuSpeedCandidate.SERVICE+"/1/"+NiuSpeedCandidate.CHARACTERISTIC+"/2"
        val b="61751276-fdd6-11ed-be56-0242ac120002/3/7ee484ea-fbc4-11ed-be56-0242ac120002/4"
        val hid="1812/1/2a4d/2"
        assertTrue(VehicleDiagnostics.canSubscribe(a,emptySet()))
        assertTrue(VehicleDiagnostics.canSubscribe(b,setOf(a)))
        assertTrue(VehicleDiagnostics.canSubscribe(a,setOf(b)))
        assertFalse(VehicleDiagnostics.canSubscribe(hid,setOf(a)))
        assertFalse(VehicleDiagnostics.canSubscribe(a,setOf(hid)))
        assertFalse(VehicleDiagnostics.canSubscribe(hid,setOf(a,b)))
        assertFalse(VehicleDiagnostics.canSubscribe(a,setOf(a)))
    }
    @Test fun sameChannelRefreshIsNotASecondSubscription() {
        val a=NiuSpeedCandidate.SERVICE+"/45/"+NiuSpeedCandidate.CHARACTERISTIC+"/47"
        val otherInstance=NiuSpeedCandidate.SERVICE+"/46/"+NiuSpeedCandidate.CHARACTERISTIC+"/48"
        val b="61751276-fdd6-11ed-be56-0242ac120002/3/7ee484ea-fbc4-11ed-be56-0242ac120002/4"
        val hid="1812/1/2a4d/2"
        assertFalse(VehicleDiagnostics.subscriptionAllowed(a,setOf(a),true,false))
        assertTrue(VehicleDiagnostics.subscriptionAllowed(a,setOf(a),true,true))
        assertTrue(VehicleDiagnostics.subscriptionAllowed(a,setOf(a,b),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(b,setOf(a,b),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(otherInstance,setOf(a),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(a,emptySet(),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(a,setOf(b),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(a,setOf(a,hid),true,true))
        assertFalse(VehicleDiagnostics.subscriptionAllowed(a,setOf(a),false,true))
        assertTrue(VehicleDiagnostics.subscriptionAllowed(a,setOf(a),false,false))
    }
    @Test fun callbackCountsAndReport() {
        val x=VehicleRxStats().step(true,false,1).step(false,false,2).step(true,true,3)
        assertEquals(2L,x.modern)
        assertEquals(1L,x.legacy)
        assertEquals(1L,x.accepted)
        assertEquals(1L,x.firstMs!!)
        assertEquals(3L,x.lastMs!!)
        val f=VehicleDiagnostics.frame(3,"test",byteArrayOf(1),null).copy(bmsPower=123,bmsAgeMs=20)
        val r=VehicleDiagnostics.report(VehicleState(subscriptions=setOf("test"),channels=mapOf("test" to x),frames=listOf(f)))
        assertTrue(r.contains("Subscribed: test"))
        assertTrue(r.contains("modern=2 legacy=1 accepted=1"))
        assertTrue(r.contains("bmsW=123 bmsAge=20"))
    }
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
    @Test fun reportOmitsAddressAndNameAndScopesValidation() {
        val s=VehicleState(selectedAddress="AA:BB:CC:DD:EE:FF",selectedName="NIU PRIVATE",frames=listOf(VehicleDiagnostics.frame(1,"service",byteArrayOf(1),null)))
        val r=VehicleDiagnostics.report(s)
        assertFalse(r.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(r.contains("NIU PRIVATE"))
        assertTrue(r.contains("higher speeds experimental"))
        assertTrue(r.contains("gps=—"))
    }
}
