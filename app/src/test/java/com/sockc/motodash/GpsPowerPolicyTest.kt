package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class GpsPowerPolicyTest {
    private fun GpsPowerPolicy.smart(t:Long,p:Double?=20.0,i:Double?=0.3,s:Double?=0.0,phone:Boolean=false,aa:Boolean=false,manual:Boolean=false)=
        step(t,GpsMode.SMART,phone,aa,manual,p,i,s)
    @Test fun idleSleepAndLoadWake(){
        val p=GpsPowerPolicy()
        assertTrue(p.smart(1000).enabled)
        // Continuous fresh BMS samples, not one sample after a link outage.
        for(t in 2000L..180000L step 1000L)assertTrue(p.smart(t).enabled)
        assertFalse(p.smart(181000).enabled)
        assertFalse(p.smart(182000,p=2.0,s=4.0).enabled)
        assertTrue(p.smart(183000,p=350.0,s=null).enabled)
        assertTrue(p.smart(210000,p=10.0,s=0.0).enabled)
    }
    @Test fun awayAndReturn(){
        val p=GpsPowerPolicy()
        assertFalse(p.smart(1000,p=null,i=null).enabled)
        assertTrue(p.smart(2000,p=120.0).enabled)
        assertTrue(p.smart(61999,p=null,i=null).enabled)
        assertFalse(p.smart(62000,p=null,i=null).enabled)
        assertTrue(p.smart(63000).enabled)
    }
    @Test fun visibleRequestsAndModeOverrides(){
        val p=GpsPowerPolicy()
        assertFalse(p.smart(1000,p=null,phone=true).enabled)
        assertTrue(p.smart(2000,p=null,aa=true).enabled)
        assertTrue(p.smart(3000,p=null,manual=true).enabled)
        assertFalse(p.step(4000,GpsMode.AA_ONLY,true,false,true,400.0,5.0,10.0).enabled)
        assertTrue(p.step(5000,GpsMode.AA_ONLY,false,true,false,null,null,null).enabled)
        assertFalse(p.step(6000,GpsMode.BATTERY_ONLY,true,true,true,400.0,5.0,10.0).enabled)
        assertTrue(p.step(7000,GpsMode.CONTINUOUS,false,false,false,null,null,null).enabled)
        assertEquals(GpsMode.SMART,GpsMode.parse("invalid"))
    }
    @Test fun stationaryChargeSleepsButRegenerationDoesNot(){
        val p=GpsPowerPolicy()
        assertTrue(p.smart(1000,p=-300.0,i=-4.0,s=0.0,aa=true).enabled)
        assertTrue(p.smart(30000,p=-300.0,i=-4.0,s=0.0,aa=true).enabled)
        assertFalse(p.smart(31000,p=-300.0,i=-4.0,s=0.0,aa=true).enabled)
        assertTrue(p.smart(32000,p=350.0,i=4.0,s=5.0).enabled)
        assertTrue(p.smart(33000,p=-300.0,i=-4.0,s=12.0).enabled)
        assertTrue(p.smart(64000,p=-300.0,i=-4.0,s=10.0).enabled)
    }
    @Test fun reconnectBackoffOnlyInBackground(){
        val p=GpsPowerPolicy()
        assertFalse(p.shouldSlowReconnect(60999,GpsMode.SMART,false,false,false,1000))
        assertTrue(p.shouldSlowReconnect(61000,GpsMode.SMART,false,false,false,1000))
        assertFalse(p.shouldSlowReconnect(61000,GpsMode.SMART,true,false,false,1000))
        assertFalse(p.shouldSlowReconnect(61000,GpsMode.SMART,false,true,false,1000))
        assertFalse(p.shouldSlowReconnect(61000,GpsMode.CONTINUOUS,false,false,false,1000))
    }
}
