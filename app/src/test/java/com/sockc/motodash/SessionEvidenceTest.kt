package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SessionEvidenceTest{
    private fun s(t:Long,speed:Double?,source:SpeedSource?=SpeedSource.GPS,fix:RouteFix?=null)=SessionSample("p",t,100000+t,speed,3600.0,36.0,80,10,20,source,voltage=80.0,remaining=100.0,fix=fix)
    @Test fun binsOnlyUseAdjacentSameSourceAndNoGap(){
        val tracker=SessionTracker{"r"}
        for(i in 0..15)tracker.step(s(i*1000L,35.0),true)
        val r=tracker.liveRide!!
        val bin=r.evidence!!.bins[3]!!
        assertEquals(15L,bin.count);assertEquals(15.0,bin.outWh,0.0001)
        tracker.step(null,true);tracker.step(s(40000,35.0),true)
        tracker.step(s(41000,35.0,SpeedSource.VEHICLE),true)
        assertEquals(15L,tracker.liveRide!!.evidence!!.bins[3]!!.count)
        assertEquals(3600.0,r.evidence!!.outW,0.0)
    }
    @Test fun codecRoundTripsAndRejectsBadCoordinates(){
        val e=SessionEvidence.start(s(1000,35.0,fix=RouteFix(100000,23.0,113.0)))
        val updated=e.interval(s(1000,35.0),s(2000,36.0),1.0,0.01,1.0,0.0,0.01,0.0)
            .sample(s(12000,35.0,fix=RouteFix(111000,23.01,113.0)),null,0.1,2.0)
        val restored=EvidenceCodec.decode(EvidenceCodec.encode(updated))
        assertEquals(updated.bins,restored.bins);assertEquals(updated.route,restored.route)
        assertTrue(runCatching{EvidenceCodec.decode(EvidenceCodec.encode(updated).replace("23.01","123.01"))}.isFailure)
    }
}
