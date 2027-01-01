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
    @Test fun offlineCloudOnlyForMatchingAssetAndReportTimeNotQueryTime(){
        assertEquals(HomeHudSoc(78,HomeHudSocSource.CLOUD,100),HomeHudSocPolicy.select(null,false,v,b,cloud,65,90,200))
        assertEquals(HomeHudSoc(78,HomeHudSocSource.CLOUD,null),HomeHudSocPolicy.select(null,false,v,b,cloud.copy(reportedAt=null),65,90,200))
        assertEquals(HomeHudSoc(65,HomeHudSocSource.HISTORY,90),HomeHudSocPolicy.select(null,false,v,AssetId.new(),cloud,65,90,200))
        assertEquals(HomeHudSoc(65,HomeHudSocSource.HISTORY,90),HomeHudSocPolicy.select(null,true,v,b,cloud,65,90,200))
        assertEquals(HomeHudSoc(null,HomeHudSocSource.NONE),HomeHudSocPolicy.select(null,false,null,null,cloud,null,null,200))
        assertEquals(HomeHudSoc(null,HomeHudSocSource.NONE),HomeHudSocPolicy.select(null,false,v,b,cloud.copy(percent=101),null,null,200))
    }
}
