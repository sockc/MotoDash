package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class RideStatisticsTest{
    private fun ride(id:String="a",km:Double=2.0,wh:Double=100.0,ah:Double?=2.0,covered:Double=90.0,observed:Double=100.0,wall:Long=100000)=
        SessionRecord(id,"pack",SessionKind.RIDE,1000,1000+wall,seconds=observed,km=km,dischargeWh=wh+10,chargeWh=10.0,chargeAh=0.2,
            startSoc=50,maxDelta=20,maxTemp=20,dischargeAh=ah?.plus(0.2),coveredSeconds=covered,movingSeconds=covered-10,pairedWh=wh,pairedAh=ah,estimatedSeconds=0.0)
    @Test fun highAndPartialNeverMix(){
        val s=RideStatistics.summarize(listOf(ride(),ride("b",4.0,100.0,4.0),ride("c",1.0,60.0,null,40.0)),ZoneId.of("UTC"))
        assertEquals(2,s.high.count);assertEquals(1,s.partial.count)
        assertEquals(200.0/6,s.high.whKm.value!!,0.0001)
        assertEquals(60.0,s.partial.whKm.value!!,0.0001)
        assertNull(s.partial.kmAh.value);assertNotNull(s.partial.kmh.value)
        assertEquals(2,s.ahCount);assertEquals(6.0,s.netAh!!,0.0001)
        assertEquals(7.0,s.km,0.0001)
    }
    @Test fun timeDistinguishesParkingFromMissing(){
        val r=ride(covered=60.0,observed=80.0,wall=100000)
        val t=RideStatistics.time(r)
        assertEquals(50.0,t.moving!!,0.0001);assertEquals(10.0,t.stationary!!,0.0001)
        assertEquals(20.0,t.bmsMissing!!,0.0001);assertEquals(20.0,t.unpaired!!,0.0001)
        assertNull(RideStatistics.time(r.copy(coveredSeconds=null,movingSeconds=null)).stationary)
        assertTrue(r.partialSampling);assertFalse(r.usable)
    }
    @Test fun checkpointExtremaDoNotFillUnknown(){
        val p=listOf(SessionPoint("a",0,10,20,voltage=79.0,current=5.0,power=395.0,remaining=51.0),
            SessionPoint("a",15,10,20,voltage=75.0,current=-4.0,power=-300.0))
        val s=RideStatistics.checkpoints(p)
        assertEquals(395.0,s.outW!!,0.0);assertEquals(300.0,s.inW!!,0.0)
        assertEquals(75.0,s.minV!!,0.0);assertNull(s.lastAh)
    }
    @Test fun csvSharesTimeEvidence(){
        val r=ride(covered=60.0,observed=80.0,wall=100000)
        val lines=SessionStats.csv(listOf(r)).lines()
        val columns=lines[0].split(",").zip(lines[1].split(",")).toMap()
        assertEquals(20.0,columns.getValue("bms_missing_seconds").toDouble(),0.0)
        assertEquals(20.0,columns.getValue("speed_unpaired_seconds").toDouble(),0.0)
        assertEquals(10.0,columns.getValue("stationary_paired_seconds").toDouble(),0.0)
        assertEquals("",columns.getValue("net_counter_Ah"))
    }
    @Test fun countersRequireBothMonotonicEndpoints(){
        val r=ride().copy(startIn=2.0,endIn=3.0,startOut=4.0,endOut=7.0)
        assertEquals(2.0,RideStatistics.counterNet(r)!!,0.0)
        assertNull(RideStatistics.counterNet(r.copy(endIn=1.0)))
        assertNull(RideStatistics.counterNet(r.copy(endOut=null)))
    }
}
