package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SpeedRc825Test {
    @Test fun actualNativeZeroRemainsFreshForSameWindowAsMoving(){
        for(v in listOf(0.0,25.0)){
            val reading=SpeedReading(v,10000,SpeedSource.VEHICLE)
            for(age in listOf(0L,1500L,1501L,2999L))
                assertEquals(reading,RideSpeedSample.measured(reading,10000+age))
            assertNull(RideSpeedSample.measured(reading,13000))
            assertNull(RideSpeedSample.measured(reading,9999))
        }
        assertNull(RideSpeedSample.measured(null,11000))
    }
    @Test fun nativeZeroCountsOnlyObservedStationaryPairs(){
        val tracker=SessionTracker{"zero"}
        fun sample(i:Long,v:Double?)=SessionSample("pack",10000+i*1000,100000+i*1000,v,360.0,5.0,80,2,20,SpeedSource.VEHICLE)
        for(i in 0L..10L)tracker.step(sample(i,36.0),true)
        for(i in 11L..15L)tracker.step(sample(i,0.0),true)
        for(i in 16L..18L)tracker.step(sample(i,null),true)
        tracker.step(sample(19,0.0),true)
        tracker.step(sample(20,0.0),true)
        val r=tracker.liveRide!!
        val times=RideStatistics.time(r)
        assertEquals(5.0,times.stationary!!,0.00001)
        assertEquals(4.0,times.unpaired!!,0.00001)
        assertEquals(0.0,r.estimatedSeconds!!,0.00001)
        assertEquals(20.0,r.seconds,0.00001)
        assertEquals(2.0,r.dischargeWh,0.00001)
    }
    @Test fun autoRideKeepsGpsWarmWithoutChangingSourceModes(){
        val handoff=SpeedGpsHandoff()
        val on=GpsDemand(true,"ride")
        val off=GpsDemand(false,"away")
        val native=SpeedReading(15.0,10000,SpeedSource.VEHICLE)
        val gps=SpeedReading(14.0,13000,SpeedSource.GPS)
        assertTrue(handoff.step(on,SpeedMode.AUTO,native,10000,null,false,true).enabled)
        assertEquals(native,SpeedSelector.choose(SpeedMode.AUTO,10000,null,native))
        assertEquals(gps,SpeedSelector.choose(SpeedMode.AUTO,13000,gps,native))
        assertFalse(handoff.step(off,SpeedMode.AUTO,native,13000,null,false,true).enabled)
        assertFalse(handoff.step(on,SpeedMode.VEHICLE,native,13000,null,true,true).enabled)
        assertNull(SpeedSelector.choose(SpeedMode.VEHICLE,13000,gps,native))
    }
    @Test fun reconnectEvidenceRetainsOnlySameTargetPriorNonemptySession(){
        val evidence=LastFrameEvidence()
        val received=FrameContinuity().step(100,"CANDIDATE",11)
        evidence.observe("A",1,received)
        evidence.observe("A",2,FrameContinuity())
        assertTrue(evidence.report("A",2,FrameContinuity()).contains("PREVIOUS_NONEMPTY session=1 FRAME_CONTINUITY rx=1 valid=1"))
        assertFalse(evidence.report("A",2,received).contains("PREVIOUS_NONEMPTY"))
        evidence.observe("B",3,FrameContinuity())
        assertFalse(evidence.report("B",3,FrameContinuity()).contains("PREVIOUS_NONEMPTY"))
        evidence.reset()
        assertFalse(evidence.report("A",4,FrameContinuity()).contains("PREVIOUS_NONEMPTY"))
    }
}
