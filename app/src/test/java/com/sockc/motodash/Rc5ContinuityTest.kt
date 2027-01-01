package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class Rc5ContinuityTest {
    @Test fun shortTrafficLightPauseDoesNotEraseLostMotionEvidenceOrTriggerParkedRecovery(){
        val p=VehicleAaRecoveryPolicy()
        val none=VehicleAaRecoveryPolicy.Action.NONE
        assertEquals(none,p.review(1000,true,false))
        assertEquals(none,p.review(16000,true,false))
        assertEquals(none,p.review(17000,false,false))
        assertEquals(-1L,p.nextAt(17000))
        assertEquals(none,p.review(47000,false,false))
        assertEquals(none,p.review(48000,true,false))
        assertEquals(none,p.review(61999,true,false))
        val action=p.review(62000,true,false)
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,action)
        p.completed(62000,action,true)
        assertEquals(1,p.dispatchedInCycle())
        assertEquals(none,p.review(152000,false,false))
        assertEquals(none,p.review(280000,false,false))
        assertEquals(none,p.review(281000,true,false))
        // A fresh original zero counts as measured data exactly like a nonzero frame.
        p.validSpeed(282000)
        assertEquals(none,p.review(282000,false,true))
        assertEquals(none,p.review(320000,false,false))
    }
    @Test fun nativePublicationCannotRegressOrReplaceFreshGpsWithExpiredFrame(){
        assertTrue(NativeSpeedPublication.newer(5000,4999,5000))
        assertFalse(NativeSpeedPublication.newer(4999,5000,5000))
        assertFalse(NativeSpeedPublication.newer(5000,5000,5000))
        assertFalse(NativeSpeedPublication.newer(5000,4999,8000))
        assertFalse(NativeSpeedPublication.newer(5001,4999,5000))
        val zero=SpeedReading(0.0,5000,SpeedSource.VEHICLE)
        assertTrue(NativeSpeedPublication.mayDisplay(zero,7999,SpeedMode.AUTO,true))
        assertFalse(NativeSpeedPublication.mayDisplay(zero,8000,SpeedMode.AUTO,true))
        assertFalse(NativeSpeedPublication.mayDisplay(zero,5000,SpeedMode.AUTO,false))
        assertFalse(NativeSpeedPublication.mayDisplay(zero,5000,SpeedMode.GPS,true))
        val a=CandidateSpeedStats().step(NiuSpeedCandidate.Result(NiuSpeedCandidate.Kind.CANDIDATE,25),5000,null,null)
        val late=NativeSpeedPublication.diagnostics(a,NiuSpeedCandidate.Result(NiuSpeedCandidate.Kind.CANDIDATE,0),4999,null,null,false)
        assertEquals(2L,late.valid) // raw valid packet count is preserved
        assertEquals(25,late.latest!!)
        assertEquals(5000L,late.latestAt)
    }
    @Test fun pairedGpsFallbackOnlyWhenModeAllowsAndNativeUnpaired(){
        val zero=SpeedReading(0.0,5000,SpeedSource.VEHICLE)
        val gps=SpeedReading(18.0,5000,SpeedSource.GPS)
        val fused=SpeedReading(15.0,5000,SpeedSource.FUSED)
        fun allowed(s:SpeedSource)=s!=SpeedSource.VEHICLE
        assertEquals(gps,NativeSpeedPublication.selectAllowed(SpeedMode.AUTO,5000,gps,zero,fused,::allowed))
        assertEquals(fused,NativeSpeedPublication.selectAllowed(SpeedMode.AUTO,5000,null,zero,fused,::allowed))
        assertNull(NativeSpeedPublication.selectAllowed(SpeedMode.VEHICLE,5000,gps,zero,fused,::allowed))
        assertEquals(zero,NativeSpeedPublication.selectAllowed(SpeedMode.AUTO,5000,gps,zero,fused){true})
        val freshGps=gps.copy(at=8000)
        assertEquals(freshGps,NativeSpeedPublication.selectAllowed(SpeedMode.AUTO,8000,freshGps,zero,null){true})
    }
    @Test fun switchesCountOnlyMeasuredSourcesAcrossNativeLoss(){
        val s=SpeedContinuity()
        assertNull(s.sourceChanges)
        s.observe(1000,true,false,null)
        assertNull(s.sourceChanges)
        s.observe(2000,true,true,"VEHICLE")
        assertEquals(0L,s.sourceChanges!!)
        s.observe(3000,true,false,null)
        s.observe(4000,true,true,"VEHICLE")
        assertEquals(0L,s.sourceChanges!!)
        s.observe(5000,true,false,null)
        s.observe(6000,true,false,"GPS")
        assertEquals(1L,s.sourceChanges!!)
        s.observe(7000,true,false,null)
        s.observe(8000,true,true,"VEHICLE")
        assertEquals(2L,s.sourceChanges!!)
        s.reset()
        assertNull(s.sourceChanges)
    }
    @Test fun onlyQualifiedOpenChargeCanRehydrateAndNoGapIntegralIsInvented(){
        val tracker=PersistentChargeTracker{"existing"}
        val base=1700000000000L
        fun sample(i:Long)=SessionSample("A",1000L+i*1000,base+i*1000,0.0,-900.0,-12.5,66,6,16,
            cumIn=100.0+i*12.5/3600,cumOut=200.0,chargeCounterSeconds=1000L+i)
        for(i in 0L..35L)tracker.step(sample(i),false,false)
        val existing=tracker.captureRecord!!
        assertTrue(existing.qualified)
        val restored=PersistentChargeTracker{"new"}
        restored.restore(existing.copy(seconds=0.0))
        assertNull(restored.captureRecord)
        restored.restore(existing.copy(evidence=existing.evidence!!.copy(chargeProof=ChargeProof(phase=ChargePhase.COMPLETE))))
        assertNull(restored.captureRecord)
        restored.restore(existing)
        assertEquals(existing.id,restored.captureRecord!!.id)
        assertNull(restored.active)
        restored.step(sample(50),false,false)
        val recovered=restored.captureRecord!!
        assertEquals(existing.id,recovered.id)
        assertEquals(existing.chargeAh,recovered.chargeAh,1e-10)
        assertEquals(existing.chargeWh,recovered.chargeWh,1e-10)
        assertTrue(recovered.evidence!!.chargeProof!!.referenceAh>0)
        assertEquals(0.0,recovered.evidence!!.chargeProof!!.recoveredAh,1e-10)
    }
}