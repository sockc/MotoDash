package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CoreEnergyV020Test{
    private fun sample(t:Long,kmh:Double,p:Double,i:Double)=SessionSample("p",t,100000+t,kmh,p,i,70,10,20,SpeedSource.GPS)
    @Test fun splitAcrossSpeedBandsAndKeepLegacySeparate(){
        val a=sample(1000,20.0,3600.0,36.0);val b=sample(2000,60.0,-1800.0,-18.0)
        val e=SessionEvidence.start(a).interval(a,b,1.0,40.0/3600,.5,.25,.005,.0025)
        assertEquals(listOf(2,3,4,5,6),e.bins.keys.sorted())
        assertEquals(40.0/3600,e.bins.values.sumOf{it.km},1e-10)
        assertEquals(.5,e.bins.values.sumOf{it.outWh},1e-10)
        assertEquals(.25,e.bins.values.sumOf{it.inWh},1e-10)
        assertEquals(1.0,e.bins.values.sumOf{it.seconds},1e-10)
        assertEquals(.005,e.bins.values.sumOf{it.outAh},1e-10)
        assertTrue(EvidenceCodec.decode(EvidenceCodec.encode(e)).centeredBins)
        assertFalse(EvidenceCodec.decode(EvidenceCodec.encode(e.copy(centeredBins=false))).centeredBins)
        assertTrue(SessionEvidence.start(a).interval(a,b.copy(binAt=null),1.0,.01,.5,.25,.005,.0025).bins.isEmpty())
        assertTrue(SessionEvidence.start(a).interval(a,b.copy(binAt=a.binAt),1.0,.01,.5,.25,.005,.0025).bins.isEmpty())
    }
    @Test fun idleEnergyOnlyRecentNotSpeedBinAndNoExternalCharge(){
        val a=EnergySample("p",SpeedSource.GPS,1000,0.0,360.0);val b=a.copy(at=2000)
        val idle=RangeSegments.slices(a,b,true).single()
        assertEquals(0.0,idle.first.km,0.0);assertEquals(.1,idle.first.wh,1e-10);assertNull(idle.second)
        assertTrue(RangeSegments.slices(a,b.copy(power=-360.0),true).isEmpty())
        val old=RangeProfile().add(EnergySlice(1.0,40.0),40,1000000)
        val updated=old.add(idle.first,idle.second,1000000)
        assertEquals(40.1,updated.recentReference!!,1e-9)
        assertEquals(old.bins,updated.bins)
        assertEquals(1.0,old.bins[40]!!.decayed(1000000+30*86400000L).observedKm,0.0)
    }
    private fun p(t:Long,speed:Double?,out:Double,temp:Int=20,current:Double=2.0)=BatteryLogPoint(t,80.0,current,100,50,50.0,10,temp,30,"4200,4190",speed=speed,source="GPS",cumIn=10.0,cumOut=out)
    @Test fun parkingCounterGapNotMeasured(){
        val e=ParkingEvidence(emptyList())
        listOf(p(1000,0.0,20.0),p(31000,0.0,20.02),p(91000,0.0,20.5),p(121000,null,20.6)).forEach(e::accept)
        val r=e.result()
        assertEquals(30.0,r.seconds,0.0);assertEquals(90.0,r.unknownSeconds,0.0)
        assertEquals(.02,r.counterAh!!,1e-9);assertEquals(.58,r.gapCounterOut!!,1e-9)
        assertEquals(1,r.sessions);assertEquals(2,r.gapCount)
    }
    @Test fun comparableCellsUseOnlyActualMatchingSamples(){
        val c=ComparableCells(2,2)
        for(i in 0..5)c.accept(p(1000+i*60000L,0.0,20.0))
        c.accept(p(500000,0.0,20.0,temp=30))
        c.accept(p(600000,0.0,20.0,current=25.0))
        val r=c.result();assertEquals(3,r.size);assertEquals(6,r.first().samples)
        assertEquals(listOf(5.0,-5.0),r.first().meanOffsets)
    }
}
