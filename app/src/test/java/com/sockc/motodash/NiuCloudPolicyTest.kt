package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class NiuCloudPolicyTest{
    @Test fun noCloudWhileBmsActive(){
        assertTrue(NiuCloudPolicy.blocks(Dashboard(active=true,status="连接中"),false))
        assertTrue(NiuCloudPolicy.blocks(Dashboard(active=true,status="连接失败"),false))
        assertTrue(NiuCloudPolicy.blocks(Dashboard(active=false),true))
        assertFalse(NiuCloudPolicy.blocks(Dashboard(active=false),false))
        assertFalse(NiuCloudPolicy.blocks(Dashboard(active=true,status="离车休眠"),false))
    }
    @Test fun httpsOnlyAndFixedPath(){
        assertEquals("https://example.com/motodash/v1/status",NiuCloudPolicy.validEndpoint("https://example.com"))
        assertNull(NiuCloudPolicy.validEndpoint("http://example.com"))
        assertNull(NiuCloudPolicy.validEndpoint("https://u:p@example.com"))
        assertNull(NiuCloudPolicy.validEndpoint("https://example.com/?token=abc"))
        assertNull(NiuCloudPolicy.validEndpoint("https://example.com/other"))
        assertFalse(NiuCloudPolicy.validToken("short"))
    }
    @Test fun lateResponseAndLegacyIdentity(){
        assertFalse(NiuCloudPolicy.accepts("A","A",false))
        assertFalse(NiuCloudPolicy.accepts("A","B",true))
        assertTrue(NiuCloudPolicy.accepts("A","A",true))
        val c=HomeCloudSoc(null,null,84,100L,200L,"a")
        assertEquals(HomeHudSocSource.CLOUD,HomeHudSocPolicy.select(null,false,null,null,c,70,100,300,"a").source)
        assertEquals(HomeHudSocSource.HISTORY,HomeHudSocPolicy.select(null,false,null,null,c,70,100,300,"b").source)
        assertEquals(HomeHudSocSource.BMS,HomeHudSocPolicy.select(72,true,null,null,c,70,100,300,"a").source)
        assertEquals(HomeHudSocSource.HISTORY,HomeHudSocPolicy.select(null,true,null,null,c,70,100,300,"a").source)
        assertEquals(HomeHudSocSource.HISTORY,HomeHudSocPolicy.select(null,false,AssetId.new(),AssetId.new(),c,70,100,300,"a").source)
    }
    @Test fun boundedRetry(){
        assertEquals(30,NiuCloudPolicy.delaySeconds(1,null))
        assertEquals(120,NiuCloudPolicy.delaySeconds(3,null))
        assertEquals(1800,NiuCloudPolicy.delaySeconds(1,1800))
        assertEquals(3600,NiuCloudPolicy.delaySeconds(99,99999))
        assertEquals(60,NiuCloudPolicy.interval(1))
    }
    @Test fun pendingIsNotAuthorizationFailureOrOrdinaryBackoff(){
        assertTrue(NiuCloudPolicy.pendingResponse(202,null))
        assertTrue(NiuCloudPolicy.pendingResponse(503,"refresh_pending"))
        assertFalse(NiuCloudPolicy.pendingResponse(503,"upstream_unavailable"))
        assertFalse(NiuCloudPolicy.pendingResponse(401,"refresh_pending"))
        assertEquals(2,NiuCloudPolicy.pendingDelaySeconds(2,1))
        assertEquals(300,NiuCloudPolicy.pendingDelaySeconds(99999,1))
        assertTrue(NiuCloudPolicy.pendingDelaySeconds(2,4)>=2)
    }

}
