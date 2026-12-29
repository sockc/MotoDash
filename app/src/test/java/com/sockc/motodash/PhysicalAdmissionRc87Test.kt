package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class PhysicalAdmissionRc87Test{
    private val base=1_000_000L
    private val good=ChargeCounterObservation("scope",4L,true)
    private fun sample(t:Long,wall:Long=base+t)=SessionSample("pack",t,wall,0.0,-1000.0,-12.5,60,5,20,
        cumIn=100.0+12.5*t/3600000,cumOut=30.0,chargeCounterSeconds=1000+t/1000)
    private fun seeded()=PersistentChargeTracker{"same"}.also{tracker->
        (1L..32L).forEach{tracker.step(sample(it*1000),false,true,observation=good)}
    }
    @Test fun firstConflictingFrameNotPublishedAndDuplicateAdmittedOnce(){
        val committed=mutableListOf<Pair<Long,List<Int>>>()
        val admission=PhysicalAdmission<Int>({a,b->a==b}){t,frames->committed+=t to frames}
        admission.offer(100,1);admission.flush(100)
        assertTrue(committed.isEmpty())
        admission.offer(100,2);admission.offer(100,1)
        assertTrue(committed.isEmpty())
        admission.offer(101,3)
        assertEquals(listOf(100L to listOf(1,2)),committed)
        admission.offer(101,3);admission.flush(102)
        assertEquals(listOf(100L to listOf(1,2),101L to listOf(3)),committed)
        admission.clear();assertFalse(admission.pending)
    }
    @Test fun clockAndEndpointProofDoesNotCarryAcrossRestoreOrWallDrift(){
        val t=seeded();val old=t.captureRecord!!
        val restored=PersistentChargeTracker{"new"}.apply{restore(old)}
        restored.step(sample(40_000),false,true,observation=good)
        val after=restored.captureRecord!!;val proof=after.evidence!!.chargeProof!!
        assertEquals(old.id,after.id)
        assertEquals(old.chargeAh,after.chargeAh,1e-9)
        assertEquals(0.0,proof.recoveredAh,1e-9);assertTrue(proof.referenceAh>0)
        t.step(sample(40_000,base+45_000),false,true,observation=good)
        assertEquals(0.0,t.captureRecord!!.evidence!!.chargeProof!!.recoveredAh,1e-9)
        assertTrue(t.captureRecord!!.evidence!!.chargeProof!!.referenceAh>0)
    }
    @Test fun liveTransportGapRecoversOnceButConflictNextIntervalIsReference(){
        val t=seeded();val before=t.captureRecord!!
        t.detach()
        t.step(sample(40_000),false,true,observation=good)
        val one=t.captureRecord!!;val p=one.evidence!!.chargeProof!!
        assertEquals(before.id,one.id)
        assertEquals(before.chargeAh,one.chargeAh,1e-9)
        assertEquals(12.5*8/3600,p.recoveredAh,1e-9)
        t.invalidateInterval()
        t.step(sample(42_000),false,true,observation=good)
        val two=t.captureRecord!!;val q=two.evidence!!.chargeProof!!
        assertEquals(p.recoveredAh,q.recoveredAh,1e-9)
        assertEquals(12.5*2/3600,q.referenceAh,1e-9)
        assertEquals(one.chargeAh,two.chargeAh,1e-9)
        t.step(sample(43_000),false,true,observation=good)
        assertEquals(two.chargeAh+12.5/3600,t.captureRecord!!.chargeAh,1e-9)
    }
    @Test fun bootChangeAndMissingEndpointQualificationDoNotAwardRecoveredAh(){
        val t=seeded();t.step(sample(40_000),false,true,observation=good.copy(boot=5L))
        assertEquals(0.0,t.captureRecord!!.evidence!!.chargeProof!!.recoveredAh,1e-9)
        val u=seeded();u.step(sample(33_000),false,false,observation=good.copy(qualified=false))
        u.step(sample(40_000),false,true,observation=good)
        assertEquals(0.0,u.captureRecord!!.evidence!!.chargeProof!!.recoveredAh,1e-9)
    }
    @Test fun explicitScopeChangeCannotJoinChargeProof(){
        val t=seeded();val old=t.captureRecord!!
        val events=t.step(sample(40_000),false,true,observation=good.copy(source="other"))
        assertEquals(ChargePhase.REVIEW,events.single().record.evidence!!.chargeProof!!.phase)
        assertEquals(old.id,events.single().record.id)
        assertEquals(0.0,t.captureRecord!!.chargeAh,1e-9)
    }
    @Test fun explicitConflictLabelRejectsMatchingNumericRowsAndBreaksBothIntegrals(){
        fun p(t:Long)=BatteryLogPoint(base+t,76.0,-12.5,-950,60,81.0,5,20,20,"3800,3805",cumIn=100.0+t/360000.0,cumOut=30.0)
        val marker=p(2000).copy(event=PhysicalSample.CONFLICT_PREFIX+" · #1")
        assertNull(CounterGapClassifier.endpoint(listOf(p(2000),marker)))
        val emitted=mutableListOf<CanonicalLogSample>()
        val stream=CanonicalLogStream{emitted+=it}
        listOf(p(1000),p(2000),marker,p(3000),p(4000)).forEach(stream::accept);stream.finish()
        assertEquals(listOf(base+1000,base+3000,base+4000),emitted.map{it.point.at})
        assertTrue(emitted[1].breakBefore);assertTrue(emitted[1].counterBreak)
        assertEquals(1,stream.conflicts)
    }
}
