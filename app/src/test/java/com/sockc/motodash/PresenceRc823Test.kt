package com.sockc.motodash

import org.junit.Test
import org.junit.Assert.*

class PresenceRc823Test {
    @Test fun departureRequiresQuietAndAllDemandGone(){
        val p=PresenceExitPolicy()
        fun step(t:Long,away:String?="CDM_ABSENT",aa:Boolean=false,explicit:Boolean=false,ride:Boolean=false,charge:Boolean=false,bms:Boolean=false,vehicle:Boolean=false,warmup:Boolean=false)=
            p.evaluate(t,away,aa,explicit,ride,charge,bms,vehicle,warmup)
        assertEquals("NO_DEPARTURE_PROOF",step(0,null))
        assertEquals("DEPARTURE_QUIET",step(100))
        assertEquals("RIDE",step(30000,ride=true))
        assertEquals("CHARGE_OPEN",step(40000,charge=true))
        assertEquals("AA",step(50000,aa=true))
        assertEquals("USER_DEMAND",step(60000,explicit=true))
        assertEquals("BMS_LIVE",step(70000,bms=true))
        assertEquals("VEHICLE_LINK",step(80000,vehicle=true))
        assertEquals("WARMUP",step(90000,warmup=true))
        assertEquals("DEPARTURE_QUIET",step(100000))
        assertEquals("DEPARTURE_QUIET",step(129999))
        assertEquals("SLEEP",step(130000))
        assertEquals("NO_DEPARTURE_PROOF",step(130001,null))
        assertEquals("DEPARTURE_QUIET",step(130002))
    }
    @Test fun countsLongValidGapsDespiteOtherFrames(){
        val s=FrameContinuity().step(100,"CANDIDATE",11).step(1100,"OTHER",14)
            .step(4100,"INVALID",11).step(11100,"CANDIDATE",11)
        assertEquals(4L,s.rxCount);assertEquals(2L,s.validCount)
        assertEquals(11000L,s.speedMaxGap);assertEquals(7000L,s.rxMaxGap)
        assertEquals(1L,s.speedOver3s);assertEquals(1L,s.speedOver10s)
        assertEquals(2L,s.shapes["CANDIDATE:11"]?:-1L)
        assertEquals(s,s.step(100,"OTHER",4))
    }
    @Test fun lossIsNotInitialWaitAndSourcesAreObserved(){
        val s=SpeedContinuity()
        assertNull(s.observe(100,true,false,null))
        assertNull(s.observe(200,true,true,"VEHICLE"))
        assertNotNull(s.observe(3200,true,false,"GPS"))
        assertNull(s.observe(4200,true,false,"GPS"))
        assertEquals("SPEED_GAP_END reason=RESTORED durationMs=2000",s.observe(5200,true,true,"VEHICLE"))
        assertTrue(s.report(5200).contains("losses=1 totalObservedMs=2000"))
        assertTrue(s.report(5200).contains("sourceChanges=2")) // native → GPS → native; initial absence is not a source
        s.observe(6200,false,false,null)
        assertNull(s.observe(7200,true,false,null))
    }
}
