package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class HomeCloudChargePolicyTest{
    @Test fun freshActualCloudChargeOnlyForExactOfflineScope(){
        val v=AssetId.new();val b=AssetId.new()
        val scope=NiuCloudScope(v.value,"installation|"+b.value,v,b)
        val now=2_000_000L
        val r=HomeCloudCharge(scope,true,true,now-8*60_000,now-10_000,false)
        assertTrue(HomeCloudChargePolicy.eligible(r,scope,now,false,false))
        assertTrue(HomeCloudChargePolicy.afterRetreat(r,0L))
        assertFalse(HomeCloudChargePolicy.afterRetreat(r,now-60_000L))
        assertTrue(HomeCloudChargePolicy.afterRetreat(r.copy(vehicleReportedAt=now-60_000L),now-60_000L))
        assertFalse(HomeCloudChargePolicy.afterRetreat(r.copy(vehicleReportedAt=null),now-60_000L))
        assertFalse(HomeCloudChargePolicy.eligible(r,scope.copy(witness="different"),now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r,scope,now,true,false))
        assertFalse(HomeCloudChargePolicy.eligible(r,scope,now,false,true))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(cached=true),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(charging=false),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(charging=null),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(online=false),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(vehicleReportedAt=null),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(vehicleReportedAt=now-HomeCloudChargePolicy.FRESH_MS),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(vehicleReportedAt=now+1),scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(r.copy(queriedAt=now+1),scope,now,false,false))
    }
    @Test fun freshVsHistoricalPowerAndUnknownAck(){
        val r=NiuCloudRead("a".repeat(64),"FX",1000,1001,true,true,true,false,null,null,null,null,null,null)
        assertEquals(true,niuPowerBadge(r,null,20_000,false).actual)
        assertEquals("已开机",niuPowerBadge(r,null,20_000,false).label)
        assertTrue(niuPowerBadge(r,null,32_000,false).historical)
        assertNull(niuPowerBadge(r,null,32_000,false).actual)
        assertTrue(niuPowerBadge(r,null,20_000,true).historical)
        val ack=NiuControlReceipt(java.util.UUID.randomUUID().toString(),NiuControlAction.OFF,NiuControlState.ACCEPTED,at=2000)
        assertNull(niuPowerBadge(r,ack,20_000,false).actual)
        assertEquals("结果待核对",niuPowerBadge(r,ack,20_000,false).label)
        assertEquals(VehicleRunState.CONTROL_PENDING,niuPowerBadge(r,ack,20_000,false).state)
        assertEquals("历史关机",niuPowerBadge(r.copy(acc=false),null,32_000,false).label)
    }
}
