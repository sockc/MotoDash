package com.sockc.motodash
import org.junit.Test
import org.junit.Assert.*

class HomeHudSocPolicyTest{
    private val v=AssetId.new()
    private val b=AssetId.new()
    private val cloud=HomeCloudSoc(v,b,78,100L,150L)
    @Test fun liveAlwaysWinsAndConnectedNeverQueries(){
        val live=HomeHudSocPolicy.select(70,true,v,b,cloud,65,90,200)
        assertEquals(HomeHudSoc(70,HomeHudSocSource.BMS),live)
        assertFalse(HomeHudSocPolicy.mayQuery(true,true,99_000,true))
        assertFalse(HomeHudSocPolicy.mayQuery(false,false,99_000,true))
        assertFalse(HomeHudSocPolicy.mayQuery(true,false,14_999,false))
        assertTrue(HomeHudSocPolicy.mayQuery(true,false,15_000,false))
        assertTrue(HomeHudSocPolicy.mayQuery(true,false,0,true))
    }
    @Test fun anyHistoricalSourceExpiresAtTwoHours(){
        val now=10_000_000L
        for(source in listOf(HomeHudSocSource.CLOUD,HomeHudSocSource.HISTORY)){
            assertEquals(source==HomeHudSocSource.HISTORY,HomeHudSoc(78,source,now-7_199_999).stale(now))
            assertTrue(HomeHudSoc(78,source,now-7_200_000).stale(now))
            assertTrue(HomeHudSoc(78,source,null).stale(now))
        }
        assertFalse(HomeHudSoc(78,HomeHudSocSource.BMS).stale(now))
    }
    @Test fun retainedSocCannotStayBlueAfterQueryClockBecomesFuture(){
        val retained=HomeHudSocPolicy.select(null,false,v,b,cloud,65,90,200)
        assertEquals(HomeHudSocSource.CLOUD,retained.source)
        assertFalse(retained.stale(200))
        assertTrue(retained.stale(120))
        assertTrue(retained.copy(queriedAt=99).stale(200))
        assertEquals(HomeHudSocSource.HISTORY,HomeHudSocPolicy.select(null,false,v,b,cloud,65,90,120).source)
        assertTrue(cloudTimestampStale(100,1000,false,120,150))
        assertTrue(cloudTimestampStale(100,1000,false,200,99))
        assertFalse(cloudTimestampStale(100,1000,false,200,150))
        assertTrue(cloudTimestampStale(100,1000,false,1100,150))
    }
    @Test fun offlineCloudOnlyForMatchingAssetAndReportTimeNotQueryTime(){
        assertEquals(HomeHudSoc(78,HomeHudSocSource.CLOUD,100,queriedAt=150),HomeHudSocPolicy.select(null,false,v,b,cloud,65,90,200))
        assertEquals(HomeHudSoc(78,HomeHudSocSource.CLOUD,null,queriedAt=150),HomeHudSocPolicy.select(null,false,v,b,cloud.copy(reportedAt=null),65,90,200))
        assertEquals(HomeHudSoc(65,HomeHudSocSource.HISTORY,90),HomeHudSocPolicy.select(null,false,v,AssetId.new(),cloud,65,90,200))
        assertEquals(HomeHudSoc(65,HomeHudSocSource.HISTORY,90),HomeHudSocPolicy.select(null,true,v,b,cloud,65,90,200))
        assertEquals(HomeHudSoc(null,HomeHudSocSource.NONE),HomeHudSocPolicy.select(null,false,null,null,cloud,null,null,200))
        assertEquals(HomeHudSoc(null,HomeHudSocSource.NONE),HomeHudSocPolicy.select(null,false,v,b,cloud.copy(percent=101),null,null,200))
    }
}
