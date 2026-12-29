package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class DetectorEvidenceTest {
    private val source="a".repeat(64)
    private val start=1_000_000L
    private val end=start+3_600_000L
    private val boot=12L
    private fun sample()=EngineSample(end,3_600_100L,0.0,72.0,15,15.0,100.0,10.0,95.0,20,20,bootCount=boot)
    private fun report()=CapacityRun(start,end,false,100.0,95,15,95.0,15.0,10.0,15.0,10.0,95.0,
        totals=Measure(outAh=80.0,seconds=3600.0),trackingGaps=true,startVoltage=83.0,endVoltage=72.0,
        detectorProof=DetectorRunProof(source,boot,100L,3_600_100L))
    private fun full()=DetectorAnchor(source,boot,start,start,100L,0.0,0.0,10.0,15.0)
    private fun cycle()=EngineCycle(start,EngineAmounts(output=80.0),detectorStart=full())
    private fun evidence()=CapacityEvidence(start,end,80.0,80.0,0.0,100.0)
    @Test fun exactIntervalCrosscheckCountsOne(){
        val a=DetectorEvidence.anchor(report(),sample(),source,100.0)
        assertNotNull(a)
        val link=DetectorEvidence.link(full(),a,cycle(),evidence(),emptyList())
        assertNotNull(link);assertEquals(80.0,link!!.netAh,.000001)
        val s=BatteryEngine.initial(sample(),100.0)
        val e=evidence().copy(detector=link)
        assertNull(s.copy(capacityEvidence=listOf(e)).learnedCapacity)
        // Distinct second endpoint cycle is still required; provenance adds no extra samples.
        val second=evidence().copy(start=end+1,end=end+3_600_001)
        assertEquals(80.0,s.copy(capacityEvidence=listOf(e,second)).learnedCapacity!!,.000001)
        assertNull(DetectorEvidence.link(full(),a,cycle(),evidence(),listOf(e)))
        assertNull(DetectorEvidence.link(full(),a,cycle(),evidence(),listOf(e.copy(start=start+1))))
    }
    @Test fun partialOldRecoveredDifferentSourceAndClockStayReference(){
        val r=report();val s=sample()
        assertNull(DetectorEvidence.anchor(r.copy(detectorProof=null),s,source,100.0))
        assertNull(DetectorEvidence.anchor(r.copy(gaps=1),s,source,100.0))
        assertNull(DetectorEvidence.anchor(r.copy(validCounters=false),s,source,100.0))
        assertNull(DetectorEvidence.anchor(r.copy(charge=true),s,source,100.0))
        assertNull(DetectorEvidence.anchor(r,s,"b".repeat(64),100.0))
        assertNull(DetectorEvidence.anchor(r,s.copy(bootCount=null),source,100.0))
        assertNull(DetectorEvidence.anchor(r,s.copy(at=s.at+1),source,100.0))
        assertNull(DetectorEvidence.anchor(r,s.copy(protection=true),source,100.0))
        val a=DetectorEvidence.anchor(r,s,source,100.0)
        assertNull(DetectorEvidence.link(full().copy(wall=start+1),a,cycle(),evidence(),emptyList()))
        assertNull(DetectorEvidence.link(full(),a,cycle().copy(invalid=true),evidence(),emptyList()))
        assertNull(DetectorEvidence.link(full(),a,cycle().copy(recoveredGaps=1),evidence(),emptyList()))
        assertNull(DetectorEvidence.link(full(),a,cycle(),evidence().copy(recoveredGaps=1),emptyList()))
        assertNull(DetectorEvidence.link(full(),a,cycle().copy(measured=EngineAmounts(output=70.0)),evidence().copy(ah=70.0,observedAh=70.0),emptyList()))
    }
    @Test fun detectorStartedBeforeFullUsesOnlyAnchoredSlice(){
        val f=full().copy(wall=start+60000,at=60100,input=1.0,output=2.0,inputCounter=11.0,outputCounter=17.0)
        val a=DetectorEvidence.anchor(report().copy(totals=Measure(outAh=82.0,inAh=1.0,seconds=3600.0),endIn=11.0,endOut=97.0),
            sample().copy(inAh=11.0,outAh=97.0),source,100.0)
        val e=evidence().copy(start=f.wall)
        assertNotNull(DetectorEvidence.link(f,a,cycle().copy(start=f.wall,detectorStart=f),e,emptyList()))
    }

    @Test fun proofCannotSurviveMissingSourceOrBootOrCounterReset(){
        val b=Battery(72.0,0.0,95,100.0,95.0,0,listOf(3600,3601),listOf(20),20,20,0,0,0,1,1,
            counters=BmsCounters(chargeAh=10.0,dischargeAh=15.0))
        val p=MeasureSample(100,start,b,null,false)
        val proof=DetectorEvidence.begin(source,boot,p)
        assertNotNull(proof);assertNull(DetectorEvidence.begin(source,null,p))
        val r=report().copy(end=start,endIn=10.0,endOut=15.0,totals=Measure(),detectorProof=proof)
        val q=p.copy(at=1100,wall=start+1000)
        assertNotNull(DetectorEvidence.advance(r,p,q,Measure(seconds=1.0),source,boot))
        assertNull(DetectorEvidence.advance(r,p,q,null,source,boot))
        assertNull(DetectorEvidence.advance(r,p,q,Measure(seconds=1.0),null,boot))
        assertNull(DetectorEvidence.advance(r,p,q,Measure(seconds=1.0),source,boot+1))
        assertNull(DetectorEvidence.advance(r,p,q.copy(wall=start+10000),Measure(seconds=1.0),source,boot))
        assertNull(DetectorEvidence.advance(r,p,q.copy(battery=b.copy(counters=BmsCounters(chargeAh=0.0,dischargeAh=1.0))),Measure(seconds=1.0),source,boot))
    }
}
