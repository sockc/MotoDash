package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class RideDisplayTest{
    @Test fun staleAndStoppedDataNotDisplayed(){
        val b=DemoEngine.sample(DemoScene.CRUISE,0,RidePreferences()).battery
        val d=Dashboard(battery=b,batteryAt=1000,speed=50.0,gpsAt=2500,active=true)
        val fresh=RideDisplay.sample(d,3500)
        assertEquals(50.0,fresh.speed!!,0.0);assertEquals(76,fresh.soc!!)
        val stale=RideDisplay.sample(d,4500)
        assertNull(stale.powerKw);assertNull(stale.soc);assertEquals(50.0,stale.speed!!,0.0)
        assertEquals(RideDisplay(null,null,null),RideDisplay.sample(d.copy(active=false),3500))
        assertEquals(RideDisplay(null,null,null),RideDisplay.sample(d,6000))
    }
    @Test fun chargeEstimatesAndMotion(){
        val b=DemoEngine.sample(DemoScene.CHARGE,0,RidePreferences()).battery.copy(remaining=100.0,capacity=135.0,current=-20.0,counters=BmsCounters(chargeRemainingMinutes=125))
        val e=ChargingEstimate.compute(b,0.0)!!
        assertEquals(105,e.constantCurrentMinutes!!);assertEquals(125,e.bmsMinutes!!);assertEquals(35.0,e.missingAh!!,0.0)
        assertNull(ChargingEstimate.compute(b,20.0))
        assertNull(ChargingEstimate.compute(b.copy(current=20.0),0.0))
        assertNull(ChargingEstimate.compute(b.copy(power=3000),0.0))
        assertNull(ChargingEstimate.compute(b.copy(capacity=50.0),null)!!.constantCurrentMinutes)
        assertNull(ChargingEstimate.compute(b.copy(counters=BmsCounters(chargeRemainingMinutes=65535)),0.0)!!.bmsMinutes)
    }
    @Test fun releaseVersion(){
        assertEquals(true,ReleaseVersion.newer("0.8.0","v0.10.0"))
        assertEquals(false,ReleaseVersion.newer("0.8.0","v0.8.0"))
        assertEquals(false,ReleaseVersion.newer("0.8.0","v0.7.9"))
        assertNull(ReleaseVersion.newer("0.8.0","v0.9.0-beta"))
        assertNull(ReleaseVersion.newer("0.8.0","v0.9.0/../../other"))
    }
    @Test fun perPackPreferenceKeys(){
        val a="a".repeat(64);val b="b".repeat(64)
        assertNotEquals(RidePreferences.profileKey(a,"reserve"),RidePreferences.profileKey(b,"reserve"))
        assertEquals("reserve",RidePreferences.profileKey(null,"reserve"))
        assertEquals("reserve",RidePreferences.profileKey("untrusted","reserve"))
    }
}
