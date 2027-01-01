package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryEngineTest{
    val base=1798300000000L
    fun sample(t:Long,current:Double=0.0,remaining:Double=120.0,soc:Int=89,input:Double?=100.0,output:Double?=200.0,voltage:Double=78.4)=
        EngineSample(base+t,t,current,voltage,soc,remaining,135.0,input,output,20,20)
    fun step(old:EngineState?,b:EngineSample,live:Boolean=true)=BatteryEngine.step(old,b,135.0,live)!!
    @Test fun socJumpDoesNotCreateCharge(){
        val a=step(null,sample(1,remaining=127.943,soc=96))
        val b=step(a,sample(1001,remaining=131.472,soc=99))
        val c=step(b,sample(2001,remaining=133.236,soc=100))
        assertEquals(127.943,c.remaining!!,1e-8)
        assertEquals(0.0,c.measured.input,0.0)
        assertEquals(0.0,c.measured.inWh,0.0)
        assertEquals(2,c.events.count{it.kind=="BMS SOC/Ah 修正"})
    }
    @Test fun signedIntegrationAtZeroCrossing(){
        val a=step(null,sample(1,36.0))
        val b=step(a,sample(1001,-36.0))
        assertEquals(.0025,b.measured.input,1e-10)
        assertEquals(.0025,b.measured.output,1e-10)
        assertEquals(120.0,b.remaining!!,1e-10)
        assertSame(b,step(b,sample(1001,-36.0)))
    }
    @Test fun loanMultipleChargesAndRestartNoDoubleCount(){
        val a=step(null,sample(1).copy(bootCount=7)).copy(verifiedIn=true,verifiedOut=true,sinceFull=true,confidence=BatteryConfidence.MEDIUM,cycle=EngineCycle(base))
        val end=sample(2*86400000L,remaining=80.0,input=135.0,output=280.0).copy(bootCount=7)
        val b=step(a,end,false)
        assertEquals(75.0,b.remaining!!,1e-9)
        assertEquals(35.0,b.recovered.input,1e-9)
        assertEquals(80.0,b.recovered.output,1e-9)
        assertEquals(0.0,b.recovered.inWh,0.0)
        assertEquals(0.0,b.measured.input,0.0)
        assertEquals(BatteryBasis.COUNTER,b.basis)
        assertSame(b,step(b,end))
        val c=step(b,end.copy(at=end.at+1000,wall=end.wall+1000))
        assertEquals(75.0,c.remaining!!,1e-9)
        assertEquals(35.0,c.recovered.input,1e-9)
    }
    @Test fun unverifiedCountersOnlyReferenceAndResetUnknown(){
        val a=step(null,sample(1))
        val b=step(a,sample(10000000,input=135.0,output=280.0),false)
        assertEquals(75.0,b.remaining!!,1e-9)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,b.basis)
        assertEquals(0.0,b.recovered.input,0.0)
        assertEquals(35.0,b.reference.input,0.0)
        assertFalse(b.sinceFull)
        val c=step(b,sample(20000000,input=0.0,output=0.0),false)
        assertNull(c.remaining);assertFalse(c.verifiedIn);assertEquals(BatteryBasis.UNKNOWN,c.basis)
    }
    @Test fun clockRollbackAndMissingCannotInventRecovery(){
        val a=step(null,sample(1000)).copy(verifiedIn=true,verifiedOut=true)
        assertNull(step(a,sample(900,input=100.1,output=200.0),false).remaining)
        assertNull(step(a,sample(100000,input=null,output=210.0),false).remaining)
        assertNull(step(a,sample(100000,input=100.0,output=200.0+200),false).remaining)
    }
    @Test fun counterEvidenceRequiresActualThroughputBothDirections(){
        var s=step(null,sample(1,60.0))
        for(i in 1..120)s=step(s,sample(1+i*1000L,60.0,output=200+i/60.0))
        assertTrue(s.verifiedOut);assertFalse(s.verifiedIn)
        for(i in 1..122)s=step(s,sample(120001+i*1000L,-60.0,input=100+i/60.0,output=202.0))
        assertTrue(s.verifiedIn);assertTrue(s.verifiedOut)
    }
    @Test fun independentCapacityNeedsTwoContinuousEndpointCycles(){
        val s=step(null,sample(3600000,remaining=3.0,soc=3)).copy(rest=EngineRest(base+3300000,78.4,20),cycle=EngineCycle(base,EngineAmounts(output=130.0)),sinceFull=true)
        val low=BatteryEngine.lower(s)!!
        assertNull(low.learnedCapacity)
        val second=s.copy(last=s.last.copy(wall=base+7200000),rest=EngineRest(base+6900000,78.4,20),cycle=EngineCycle(base+4000000,EngineAmounts(output=132.0)),capacityEvidence=low.capacityEvidence)
        assertEquals(131.0,BatteryEngine.lower(second)!!.learnedCapacity!!,1e-8)
        val missing=second.copy(cycle=second.cycle!!.copy(recoveredGaps=1))
        assertNull(BatteryEngine.lower(missing)!!.learnedCapacity)
    }
    @Test fun fullRequiresRestAndUserEvidence(){
        val a=step(null,sample(100,remaining=132.0,soc=100))
        assertNull(BatteryEngine.full(a))
        val b=a.copy(last=a.last.copy(wall=base+61000),rest=EngineRest(base+100,78.4,20))
        val full=BatteryEngine.full(b)!!
        assertEquals(135.0,full.remaining!!,0.0)
        assertEquals(0.0,full.measured.input,0.0)
        assertTrue(full.sinceFull)
    }
    @Test fun learnedCapacityRejectsRecoveredAmountAndRepeatedOrOverlappingEndpoints(){
        val e=CapacityEvidence(base,base+3600000,130.0,130.0,0.0,135.0)
        val state=step(null,sample(3600000))
        val second=e.copy(start=base+4000000,end=base+7600000,ah=132.0,observedAh=132.0)
        assertNull(state.copy(capacityEvidence=listOf(e,e)).learnedCapacity)
        assertNull(state.copy(capacityEvidence=listOf(e,second.copy(start=base+2000000))).learnedCapacity)
        assertNull(state.copy(capacityEvidence=listOf(e,second.copy(recoveredAh=1.0))).learnedCapacity)
        assertNull(state.copy(capacityEvidence=listOf(e,second.copy(observedAh=131.0))).learnedCapacity)
        assertEquals(131.0,state.copy(capacityEvidence=listOf(e,second)).learnedCapacity!!,1e-9)
    }
}
