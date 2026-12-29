package com.sockc.motodash

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DetectorEvidenceStoreTest{
    private val key="a".repeat(64)
    @Test fun proofAndLinkedEvidenceRoundTripWithoutChangingOldLearning(){
        val wall=1798300000000L;val end=wall+3600000
        val sample=EngineSample(end,3600100,0.0,72.0,15,15.0,100.0,10.0,95.0,20,20,bootCount=7)
        val a=DetectorAnchor(key,7,wall,wall,100,0.0,0.0,10.0,15.0)
        val b=DetectorAnchor(key,7,wall,end,3600100,0.0,80.0,10.0,95.0)
        val evidence=CapacityEvidence(wall,end,80.0,80.0,0.0,100.0,detector=DetectorCapacityLink(a,b))
        val state=BatteryEngine.initial(sample,100.0).copy(capacityEvidence=listOf(evidence))
        val encoded=BatteryEngineCodec.encode(state)
        assertEquals(state,BatteryEngineCodec.decode(encoded))
        val j=JSONObject(encoded);j.getJSONArray("capacityEvidence").getJSONArray(0).remove(7)
        val old=BatteryEngineCodec.decode(j.toString())
        assertEquals(evidence.copy(detector=null),old.capacityEvidence.single())
        assertNull(old.learnedCapacity);assertNull(state.learnedCapacity)
        val active=state.copy(cycle=EngineCycle(wall,detectorStart=a))
        assertEquals(active,BatteryEngineCodec.decode(BatteryEngineCodec.encode(active)))
        // Invalid/malformed optional provenance must not corrupt the original evidence.
        val malformed=JSONObject(encoded)
        malformed.getJSONArray("capacityEvidence").getJSONArray(0).getJSONObject(7).getJSONObject("end").put("source","wrong")
        assertEquals(old,BatteryEngineCodec.decode(malformed.toString()))
        val report=CapacityRun(wall,end,false,100.0,95,15,95.0,15.0,10.0,15.0,10.0,95.0,
            totals=Measure(outAh=80.0,seconds=3600.0),trackingGaps=true,startVoltage=83.0,endVoltage=72.0,
            detectorProof=DetectorRunProof(key,7,100,3600100))
        assertEquals(report,AdvancedStore.parseRun(AdvancedStore.runJson(report)))
        val legacy=AdvancedStore.runJson(report);legacy.remove("detectorProof")
        assertEquals(report.copy(detectorProof=null),AdvancedStore.parseRun(legacy))
    }
}
