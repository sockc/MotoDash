package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class ParkingObservationTest{
    private val end=100000L
    private fun p(offset:Long,remaining:Double=60.0,speed:Double?=0.0,source:String="VEHICLE",current:Double=0.0,broken:Boolean=false)=
        CanonicalLogSample(BatteryLogPoint(end+offset,73.2,current,0,45,remaining,3,20,21,"",speed=speed,source=source),broken,broken)
    @Test fun continuousSamplesOnly(){
        val found=ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000),p(61000,60.2),p(91000,60.3)))
        assertNotNull(found);assertEquals(4,found!!.samples);assertEquals(0.3,found.last.remaining-found.first.remaining,0.000001)
    }
    @Test fun rejectsMissingSpeedAndGaps(){
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000,speed=null),p(61000))))
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(51000),p(81000))))
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000,source="FUSED"),p(61000))))
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000,broken=true),p(61000))))
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000,current=-2.0),p(61000))))
        assertNull(ParkingObservation.find(end,end+300000,listOf(p(1000),p(31000,speed=10.0),p(61000))))
    }
    @Test fun nextSamePackSessionBoundsObservation(){
        val r=SessionRecord("ride","pack",SessionKind.RIDE,1000,end,startSoc=50,maxDelta=3,maxTemp=20)
        val next=r.copy(id="next",start=end+30000,end=end+120000)
        assertEquals(end+29999,ParkingObservation.limit(r,listOf(r,next)))
        assertEquals(end+300000,ParkingObservation.limit(r,listOf(r,next.copy(pack="other"))))
        assertNull(ParkingObservation.find(end,ParkingObservation.limit(r,listOf(next)),listOf(p(1000),p(31000),p(61000))))
    }
}
