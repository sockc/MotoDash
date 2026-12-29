package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class NiuAssetScopeTest {
    @Test fun vehicleAndBindingNotBatteryIdentifyConsent(){
        val v=AssetId.new();val other=AssetId.new();val battery=AssetId.new()
        val d=AssetId.new();val binding=AssetId.new();val addr="AA:BB:CC:DD:EE:01"
        fun topology(vehicle:AssetId=v,pack:AssetId=battery,device:AssetId=d,rel:AssetId=binding):CaptureTopology{
            val e=CaptureEndpoint(CaptureScope(CaptureSource.VEHICLE_BLE,vehicle,pack,device,rel,AssetId.new()),addr)
            return CaptureTopology(AssetSelection(vehicle,pack,pack),null,e,null,null)
        }
        val a=NiuVehicleScope.fromTopology(topology(),addr)!!
        assertEquals(v.value,a.profile)
        assertEquals(a,NiuVehicleScope.fromTopology(topology(pack=AssetId.new()),addr))
        assertNotEquals(a,NiuVehicleScope.fromTopology(topology(rel=AssetId.new()),addr))
        assertNotEquals(a,NiuVehicleScope.fromTopology(topology(device=AssetId.new()),addr))
        assertNotEquals(a.profile,NiuVehicleScope.fromTopology(topology(vehicle=other),addr)!!.profile)
        assertNull(NiuVehicleScope.fromTopology(topology(),"AA:BB:CC:DD:EE:02"))
        assertNull(NiuVehicleScope.fromTopology(topology().copy(vehicle=null),addr))
        assertNull(NiuVehicleScope.fromTopology(topology().copy(selection=AssetSelection(other,battery,battery)),addr))
        assertFalse(AssetCaptureRuntime.ENABLED)
    }
}
