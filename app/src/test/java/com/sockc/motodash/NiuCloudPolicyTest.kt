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
    @Test fun explicitBmsTransportGatesOnlyActiveConnectionAndRecovery(){
        for(link in listOf(BmsLinkState.CONNECTING,BmsLinkState.BLE_CONNECTED,BmsLinkState.DISCOVERING,
            BmsLinkState.SUBSCRIBING,BmsLinkState.SUBSCRIBED,BmsLinkState.DATA_READY,BmsLinkState.RETRY_WAIT)){
            assertTrue(NiuCloudPolicy.blocks(Dashboard(active=true,bmsLink=link),false,false))
        }
        for(link in listOf(BmsLinkState.IDLE,BmsLinkState.SCANNING,BmsLinkState.SELECTING,BmsLinkState.BLOCKED,BmsLinkState.SLEEPING)){
            assertFalse(NiuCloudPolicy.blocks(Dashboard(active=true,bmsLink=link),false,true))
            assertTrue(NiuCloudPolicy.blocks(Dashboard(active=true,bmsLink=link),true,true))
        }
        assertTrue(NiuCloudPolicy.blocks(Dashboard(active=false),false,true))
    }
    @Test fun retryHeaderAndRestartHoldAreBounded(){
        val wall=java.time.Instant.parse("2015-10-21T07:27:00Z").toEpochMilli()
        assertEquals(60,NiuCloudPolicy.retryAfter("Wed, 21 Oct 2015 07:28:00 GMT",wall))
        assertEquals(120,NiuCloudPolicy.retryAfter("120",wall))
        assertEquals(3600,NiuCloudPolicy.retryAfter("999999",wall))
        assertNull(NiuCloudPolicy.retryAfter("bad",wall))
        assertEquals(119_000L,NiuCloudPolicy.restoredDelayMs(wall,120_000L,wall+1000L))
        assertEquals(120_000L,NiuCloudPolicy.restoredDelayMs(wall,120_000L,wall-500L))
        assertEquals(0L,NiuCloudPolicy.restoredDelayMs(wall,120_000L,wall+120_000L))
    }
    @Test fun exactTwoHourSocAgeDoesNotUseQueryAsReport(){
        val now=9_000_000L
        val c=HomeCloudSoc(null,null,88,now-HomeHudSocPolicy.FRESH_MS,now,"w")
        val selected=HomeHudSocPolicy.select(null,false,null,null,c,50,1,now,"w")
        assertEquals(HomeHudSocSource.CLOUD,selected.source)
        assertTrue(selected.stale(now))
        assertFalse(selected.copy(at=selected.at!!+1).stale(now))
        assertTrue(selected.copy(at=null).stale(now))
        assertTrue(selected.copy(at=now,cached=true).stale(now))
        assertEquals(HomeHudSocSource.HISTORY,HomeHudSocPolicy.select(null,true,null,null,c,50,1,now,"w").source)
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
