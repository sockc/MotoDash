package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class NiuControlPolicyTest{
    @Test fun localSafetyConflictAndFreshness(){
        assertFalse(NiuControlPolicy.localConflict(Dashboard(),1000,false))
        assertTrue(NiuControlPolicy.localConflict(Dashboard(),1000,true))
        assertTrue(NiuControlPolicy.localConflict(Dashboard(recording=true),1000,false))
        assertTrue(NiuControlPolicy.localConflict(Dashboard(aaConnected=true),1000,false))
        val r=NiuCloudRead("a".repeat(64),"FX",1000,1001,true,true,true,false,null,null,null,null,null,null)
        assertEquals(true,NiuControlPolicy.powerState(r,30_000,false))
        assertNull(NiuControlPolicy.powerState(r,32_000,false))
        assertNull(NiuControlPolicy.powerState(r,30_000,true))
        assertNull(NiuControlPolicy.powerState(r.copy(reportAt=null),30_000,false))
        assertNull(NiuControlPolicy.powerState(r,1000,false))
        assertNull(NiuControlPolicy.historicalPower(r,1000))
        assertNull(NiuControlPolicy.powerState(r.copy(reportAt=1002),30_000,false))
        assertNull(NiuControlPolicy.historicalPower(r.copy(reportAt=1002),30_000))
    }
    @Test fun historyIsGrayEvenWhenStillFresh(){
        val v=AssetId.new();val b=AssetId.new()
        val c=HomeCloudSoc(v,b,80,1000,2000,cached=true)
        val s=HomeHudSocPolicy.select(null,false,v,b,c,20,300,3000)
        assertTrue(s.stale(3000))
        assertFalse(HomeHudSocPolicy.select(null,false,v,b,c.copy(cached=false),20,300,3000).stale(3000))
        assertTrue(HomeHudSocPolicy.select(null,true,v,b,c,20,300,3000).stale(3000))
    }
}
