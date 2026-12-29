package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryEngineRc87Test {
    private val epoch=1798300000000L
    private fun sample(t:Long, input:Double=100.0, output:Double=200.0, boot:Long?=7L, remaining:Double=100.0, soc:Int=74)=
        EngineSample(epoch+t,t,-12.5,78.4,soc,remaining,135.0,input,output,20,20,bootCount=boot)
    private fun verified(s:EngineSample)=BatteryEngine.initial(s,135.0).copy(
        verifiedIn=true,verifiedOut=true,basis=BatteryBasis.INTEGRAL,sinceFull=true,confidence=BatteryConfidence.MEDIUM)
    private fun step(old:EngineState,b:EngineSample,continuous:Boolean=false)=BatteryEngine.step(old,b,135.0,continuous)!!

    @Test fun exactGapProofNeedsTwoEndpointsAndMonotonicEpoch(){
        assertTrue(EngineGapClock.proven(epoch,1000,7,epoch+10000,11000,7,false))
        assertTrue(EngineGapClock.proven(epoch,1000,null,epoch+10000,11000,null,true))
        assertFalse(EngineGapClock.proven(epoch,1000,null,epoch+10000,11000,null,false))
        assertFalse(EngineGapClock.proven(epoch,1000,7,epoch+10000,11000,8,true))
        assertFalse(EngineGapClock.proven(epoch,1000,7,epoch+13000,11000,7,false))
        assertFalse(EngineGapClock.proven(epoch,1000,7,epoch-1,11000,7,true))
        assertFalse(EngineGapClock.proven(epoch,1000,7,epoch+10000,1000,7,true))
    }
    @Test fun rebootReferenceInvalidatesOldQualificationsForLaterGaps(){
        val a=verified(sample(1000))
        val b=step(a,sample(10000,input=100.03,boot=8))
        assertEquals(BatteryBasis.COUNTER_REFERENCE,b.basis)
        assertFalse(b.verifiedIn);assertFalse(b.verifiedOut);assertFalse(b.sinceFull)
        val c=step(b,sample(20000,input=100.06,boot=8))
        assertEquals(BatteryBasis.COUNTER_REFERENCE,c.basis)
        assertEquals(.06,c.reference.input,1e-9)
        assertEquals(0.0,c.recovered.input,0.0)
        assertEquals(0.0,c.measured.input,0.0)
    }
    @Test fun goodSameBootGapDoesNotAccidentallyDropQualification(){
        val a=verified(sample(1000))
        val b=step(a,sample(10000,input=100.03))
        assertEquals(BatteryBasis.COUNTER,b.basis)
        assertTrue(b.verifiedIn);assertTrue(b.verifiedOut)
        assertTrue(b.anchoredEstimate)
        assertEquals(.03,b.recovered.input,1e-9)
        val c=step(b,sample(20000,input=100.06))
        assertEquals(.06,c.recovered.input,1e-9)
        assertEquals(0.0,c.reference.input,0.0)
    }
    @Test fun staleOrConflictingEndpointCannotReplaceKnownSameBootCheckpoint(){
        val a=verified(sample(1000))
        assertSame(a,step(a,sample(999,input=102.0)))
        assertSame(a,step(a,sample(1000,input=102.0)))
        val legacy=a.copy(last=a.last.copy(bootCount=null))
        assertSame(legacy,step(legacy,sample(1000,input=102.0,boot=null))) // exact clocks, changed values
    }
    @Test fun invalidatedIntervalRetainsEvidenceButCannotBridgeAsMeasuredOrProven(){
        val a=verified(sample(1000)).copy(cycle=EngineCycle(epoch),measured=EngineAmounts(input=1.0))
        val rejected=BatteryEngine.invalidateInterval(a)
        assertEquals(a.last,rejected.last)
        assertEquals(a.remaining,rejected.remaining)
        assertEquals(a.events,rejected.events)
        assertFalse(rejected.verifiedIn);assertFalse(rejected.verifiedOut)
        assertTrue(rejected.cycle!!.invalid)
        val b=step(rejected,sample(2000,input=100.003))
        assertFalse(b.anchoredEstimate)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,b.basis)
        assertEquals(1.0,b.measured.input,0.0)
        assertEquals(0.0,b.recovered.input,0.0)
        assertEquals(.003,b.reference.input,1e-9)
    }
    @Test fun unanchoredDashTrendIsClearlyReferenceAndFusionKeepsRawSafety(){
        val a=BatteryEngine.initial(sample(1000),135.0)
        val b=step(a,sample(2000,input=100+12.5/3600,remaining=103.5,soc=77),true)
        assertEquals(100+12.5/3600,b.remaining!!,1e-9)
        assertTrue(b.referenceOnly)
        val raw=Battery(78.4,-12.5,77,135.0,103.5,0,List(20){3920},listOf(20),20,20,0L,0L,0,1,1)
        val reference=BatteryEngine.display(b,raw,b.last.wall,BatterySource.DASH,true)
        assertTrue(reference.independentReference)
        assertTrue(reference.source.contains("独立参考"))
        assertEquals(BatteryConfidence.LOW,reference.confidence)
        assertEquals(b.remaining,reference.remaining)
        val fusion=BatteryEngine.display(b,raw,b.last.wall,BatterySource.FUSION,true)
        assertFalse(fusion.independentReference)
        assertFalse(fusion.estimated)
        assertEquals(103.5,fusion.remaining!!,0.0)
        assertEquals("尚未校准满充",fusion.fallbackReason)
        val anchored=b.copy(sinceFull=true,basis=BatteryBasis.INTEGRAL,confidence=BatteryConfidence.MEDIUM)
        val good=BatteryEngine.display(anchored,raw,b.last.wall,BatterySource.FUSION,true)
        assertTrue(good.estimated);assertTrue(good.calibrated);assertFalse(good.independentReference)
        val low=BatteryEngine.display(b,raw.copy(soc=5),b.last.wall,BatterySource.DASH,true)
        assertFalse(low.estimated);assertEquals("BMS 低电量",low.fallbackReason)
        val protected=BatteryEngine.display(anchored,raw.copy(protection=1L),b.last.wall,BatterySource.FUSION,true)
        assertFalse(protected.estimated);assertEquals("BMS 保护",protected.fallbackReason)
    }
}
