package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryEngineRc86Test{
    private val base=1798300000000L
    private fun sample(t:Long,current:Double=0.0,remaining:Double=100.0,soc:Int=74,input:Double?=100.0,output:Double?=200.0,
        voltage:Double=78.4)=EngineSample(base+t,t,current,voltage,soc,remaining,135.0,input,output,20,20,
        deltaMv=5,minMv=3918,maxMv=3923,speed=0.0)
    private fun step(old:EngineState?,b:EngineSample,continuous:Boolean=true)=BatteryEngine.step(old,b,135.0,continuous)!!
    private fun jump(s:EngineState)=s.events.last{it.jump!=null}.jump!!

    @Test fun stableVoltageAndCounterAgreementIdentifyUpAndDownCorrectionsWithoutEnergy(){
        val a=step(null,sample(1000)).copy(sinceFull=true,confidence=BatteryConfidence.MEDIUM)
        val b=step(a,sample(2000,remaining=103.5,soc=77))
        val c=step(b,sample(3000,remaining=101.5,soc=75))
        assertEquals(100.0,c.remaining!!,1e-9)
        assertEquals(0.0,c.measured.input+c.measured.output,0.0)
        assertEquals(EngineJumpClass.PROBABLE_CORRECTION,jump(b).classification)
        assertEquals(EngineJumpKind.BOTH,jump(b).kind)
        assertEquals(EngineContext.STATIC,jump(b).context)
        assertTrue(jump(b).voltageStable)
        assertEquals(3.5,jump(b).correctionAh!!,1e-9)
        assertEquals(-2.0,jump(c).correctionAh!!,1e-9)
        assertEquals(2L,c.correctionSteps)
        assertEquals(1.5,c.correctionNetAh,1e-9)
        assertEquals(BatteryConfidence.MEDIUM,c.confidence)
    }
    @Test fun voltageStableAloneAndNetCancelledCountersDoNotProveCorrection(){
        val a=step(null,sample(1000))
        val noCounters=step(a,sample(2000,remaining=105.0,input=null,output=null))
        assertTrue(jump(noCounters).voltageStable)
        assertEquals(EngineJumpClass.UNKNOWN,jump(noCounters).classification)
        assertNull(jump(noCounters).correctionAh)
        val cancelled=step(a,sample(2000,remaining=105.0,input=100.1,output=200.1))
        assertEquals(EngineJumpClass.UNKNOWN,jump(cancelled).classification)
        assertEquals(0L,cancelled.correctionSteps)
        assertEquals(100.0,cancelled.remaining!!,1e-9)
    }
    @Test fun differentiatesSocOnlyAhOnlyAndProtection(){
        val a=step(null,sample(1000))
        val soc=step(a,sample(2000,soc=77))
        assertEquals(EngineJumpKind.SOC_ONLY,jump(soc).kind)
        assertEquals(EngineJumpClass.SOC_CALIBRATION,jump(soc).classification)
        val ah=step(soc,sample(3000,remaining=103.0,soc=77))
        assertEquals(EngineJumpKind.AH_ONLY,jump(ah).kind)
        val protection=step(ah,sample(4000,remaining=98.0,soc=73).copy(protection=true))
        assertEquals(EngineJumpClass.PROTECTED,jump(protection).classification)
        assertNull(jump(protection).correctionAh)
        assertEquals(1L,protection.correctionSteps)
    }
    @Test fun voltageChangesFromLoadAndRelaxationDoNotRebaseAh(){
        val a=step(null,sample(1000,voltage=79.0,current=60.0))
        val b=step(a,sample(2000,voltage=76.0,current=60.0,remaining=100.0-60.0/3600,output=200+60.0/3600))
        val c=step(b,sample(3000,voltage=79.1,current=0.0,remaining=100.0-90.0/3600,output=200+90.0/3600))
        assertEquals(100.0-90.0/3600,c.remaining!!,1e-9)
        assertEquals(90.0/3600,c.measured.output,1e-9)
        assertEquals(0L,c.correctionSteps)
        assertTrue(c.events.none{it.jump!=null})
    }
    @Test fun chargingAndRegenUseMeasuredIntegrationNotObservedAhJump(){
        val a=step(null,sample(1000,current=-12.5).copy(charging=true))
        val b=step(a,sample(2000,current=-12.5,remaining=104.0,soc=77,input=100+12.5/3600).copy(charging=true))
        assertEquals(EngineContext.CHARGE,jump(b).context)
        assertEquals(100.0+12.5/3600,b.remaining!!,1e-9)
        val c=step(b,sample(3000,current=-12.5,remaining=107.0,soc=79,input=100+25.0/3600).copy(riding=true,speed=16.0))
        assertEquals(EngineContext.RIDE,jump(c).context)
        assertEquals(25.0/3600,c.measured.input,1e-9)
        assertEquals(100.0+25.0/3600,c.remaining!!,1e-9)
    }
    @Test fun invalidReadingsAndDuplicateRestartDoNotReplaceCheckpoint(){
        val a=step(null,sample(1000))
        assertSame(a,step(a,sample(2000,remaining=Double.NaN)))
        assertSame(a,step(a,sample(3000).copy(capacity=Double.POSITIVE_INFINITY)))
        assertSame(a,step(a,sample(4000,input=Double.NaN)))
        assertSame(a,step(a,a.last,false))
        val b=step(a,sample(2000,remaining=99.0,output=201.0),false)
        assertEquals(99.0,b.remaining!!,1e-9)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,b.basis)
        assertSame(b,step(b,b.last,false))
    }
    @Test fun wallClockStepFailsClosedAndCounterResetCancelsQualification(){
        val a=step(null,sample(1000)).copy(verifiedIn=true,verifiedOut=true,sinceFull=true,confidence=BatteryConfidence.MEDIUM)
        val gap=step(a,sample(10000,input=100.1,output=200.0).copy(wall=base+120000))
        assertNull(gap.remaining)
        assertFalse(gap.verifiedIn)
        assertEquals(0.0,gap.recovered.input,0.0)
        val adjacent=step(a,sample(2000,current=10.0,output=200.001).copy(wall=base+120000))
        assertEquals(100.0-5.0/3600,adjacent.remaining!!,1e-9)
        assertEquals(5.0/3600,adjacent.measured.output,1e-9)
        assertFalse(adjacent.verifiedIn)
        assertTrue(adjacent.events.any{it.kind=="时间基准变化"})
        val reset=step(a,sample(2000,remaining=104.0,input=0.0,output=0.0))
        assertEquals(EngineJumpClass.COUNTER_RESET,jump(reset).classification)
        assertFalse(reset.verifiedOut)
        assertEquals(100.0,reset.remaining!!,1e-9)
    }
    @Test fun restartBootIdentityRequiresMatchingTimeForVerifiedRecovery(){
        val a=step(null,sample(1000).copy(bootCount=7)).copy(verifiedIn=true,verifiedOut=true,sinceFull=true,confidence=BatteryConfidence.MEDIUM)
        val next=sample(100000,remaining=99.0,output=201.0).copy(bootCount=7)
        val resumed=step(a,next,false)
        assertEquals(BatteryBasis.COUNTER,resumed.basis)
        assertEquals(99.0,resumed.remaining!!,1e-9)
        val shifted=step(a,next.copy(wall=next.wall+3600000),false)
        assertNull(shifted.remaining);assertEquals(0.0,shifted.recovered.output,0.0)
        val rebooted=step(a,next.copy(bootCount=8,at=2000),false)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,rebooted.basis)
        assertFalse(rebooted.sinceFull);assertEquals(0.0,rebooted.recovered.output,0.0)
        assertEquals(1.0,rebooted.reference.output,1e-9)
        val unknown=step(a,next.copy(bootCount=null),false)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,unknown.basis)
        val upgraded=step(a.copy(last=a.last.copy(bootCount=null)),next,false)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,upgraded.basis)
        val legacy=step(a.copy(last=a.last.copy(bootCount=null)),next.copy(bootCount=null),false)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,legacy.basis)
    }
    @Test fun restModelOnlyLearnsUninterruptedAnchoredStableSamplesAndNeverOverwrites(){
        val x=sample(1000,remaining=135.0,soc=100)
        var s=step(null,x).copy(lastFullAt=x.wall,sinceFull=true,cycle=EngineCycle(x.wall),confidence=BatteryConfidence.MEDIUM,basis=BatteryBasis.FULL)
        for(i in 1..302)s=step(s,x.copy(wall=x.wall+i*1000L,at=x.at+i*1000L,voltage=78.40))
        assertEquals(1,s.restEvidence.size)
        assertTrue(s.restEvidence.first().qualified)
        assertEquals(1,s.qualifiedRestCycles)
        assertEquals(x.wall,s.latestFull)
        val recoveredCycle=s.copy(rest=null,restEvidence=emptyList(),cycle=s.cycle!!.copy(recoveredGaps=1))
        var r=recoveredCycle
        for(i in 1..302)r=step(r,recoveredCycle.last.copy(wall=recoveredCycle.last.wall+i*1000L,at=recoveredCycle.last.at+i*1000L))
        assertTrue(r.restEvidence.isEmpty())
        val moving=step(s,s.last.copy(wall=s.last.wall+1000,at=s.last.at+1000,riding=true,speed=15.0))
        assertNull(moving.rest)
    }
    @Test fun referenceModelNeedsTwoDifferentAnchoredCyclesAndIsLowConfidenceOnly(){
        val a=step(null,sample(600000)).copy(remaining=null,basis=BatteryBasis.UNKNOWN,confidence=BatteryConfidence.UNKNOWN,
            rest=EngineRest(base+300000,78.4,20,300000,5))
        val e1=RestEvidence(base+1000,base+100,78.4,20,98.0,135.0,true,300000,5)
        val e2=RestEvidence(base+2000,base+200,78.4,20,99.0,135.0,true,300000,5)
        val next=sample(601000)
        assertNull(step(a.copy(restEvidence=listOf(e1,e1.copy(at=base+2000))),next).remaining)
        assertNull(step(a.copy(restEvidence=listOf(e1,e2.copy(qualified=false))),next).remaining)
        val restored=step(a.copy(restEvidence=listOf(e1,e2)),next)
        assertEquals(98.5,restored.remaining!!,1e-9)
        assertEquals(BatteryBasis.REST_REFERENCE,restored.basis)
        assertEquals(BatteryConfidence.LOW,restored.confidence)
        val valid=step(a.copy(remaining=80.0,restEvidence=listOf(e1,e2)),next)
        assertEquals(80.0,valid.remaining!!,1e-9)
    }
    @Test fun sameBatteryNewBoardUsesHistoricalReferenceNeverNewRawCapacity(){
        val a=step(null,sample(1000)).copy(remaining=100.0,verifiedIn=true,verifiedOut=true,sinceFull=true,cycle=EngineCycle(base+1000),
            lastFullAt=base+1000,correctionSteps=5,correctionNetAh=3.0)
        val b=AssetBatteryEngine.rebase(a,sample(2000,remaining=120.0,input=999.0,output=0.0),135.0)
        assertEquals(100.0,b.remaining!!,1e-9)
        assertEquals(BatteryBasis.SOURCE_CHANGE_REFERENCE,b.basis)
        assertEquals(BatteryConfidence.LOW,b.confidence)
        assertFalse(b.sinceFull);assertFalse(b.verifiedIn);assertNull(b.cycle)
        assertEquals(5L,b.correctionSteps)
        assertEquals(3.0,b.correctionNetAh,1e-9)
        assertEquals(a.latestFull,b.latestFull)
        assertEquals(a.recovered,b.recovered)
        assertNull(AssetBatteryEngine.rebase(a,sample(2000).copy(cells=21),135.0).remaining)
    }
    @Test fun dashModeCannotMaskRawProtectionOrLowSoc(){
        val s=step(null,sample(1000)).copy(sinceFull=true,confidence=BatteryConfidence.HIGH)
        val raw=Battery(78.4,0.0,5,135.0,6.75,0,List(20){3920},listOf(20),20,20,0L,0L,0,1,1)
        val low=BatteryEngine.display(s,raw,s.last.wall,BatterySource.DASH,true)
        assertEquals(5,low.roundedSoc)
        assertEquals("BMS 低电量",low.fallbackReason)
        val protection=BatteryEngine.display(s,raw.copy(soc=74,protection=1L),s.last.wall,BatterySource.FUSION,true)
        assertEquals("BMS 保护",protection.fallbackReason)
    }
}
