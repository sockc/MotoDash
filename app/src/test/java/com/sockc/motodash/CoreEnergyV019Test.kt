package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CoreEnergyV019Test {
    private val base=1798300000000L
    private fun sample(s:Long,current:Double=-30.0,input:Double=100+s/120.0,output:Double=20.0,soc:Int=20,time:Long=s,speed:Double?=0.0,elapsed:Long=s*1000)=
        SessionSample("p",elapsed,base+s*1000,speed,80*current,current,soc,7,23,cumIn=input,cumOut=output,voltage=80.0,remaining=27.0,chargeCounterSeconds=time)
    private fun charged(t:PersistentChargeTracker):SessionRecord {
        val updates=(0L..40L).flatMap{t.step(sample(it),false,true)}
        assertTrue(updates.isNotEmpty())
        return t.detach()!!.record
    }
    @Test fun eightHourRestartOneIdAndNoDoubleCounting(){
        val t=PersistentChargeTracker{"stable"}
        val first=charged(t)
        val restored=PersistentChargeTracker{"new"}.apply{restore(first.copy(evidence=EvidenceCodec.decode(EvidenceCodec.encode(first.evidence!!))))}
        val gap=8*3600L
        val s=sample(40+gap,input=first.endIn!!+5,output=first.endOut!!,soc=100,time=first.evidence!!.lastChargeSeconds!!+600,elapsed=1000)
        val update=restored.step(s,false,true).single()
        assertEquals("stable",update.record.id)
        assertEquals(first.chargeAh,update.record.chargeAh,1e-8)
        assertEquals(first.seconds,update.record.seconds,0.0)
        val proof=update.record.evidence!!.chargeProof!!
        assertEquals(0.0,proof.recoveredAh,1e-8)
        assertEquals(5.0,proof.referenceAh,1e-8)
        assertEquals(1,proof.unknownGaps)
        assertEquals(gap.toDouble(),proof.offlineSeconds,0.0)
        assertEquals(600L,proof.gapChargeSeconds)
        assertTrue(proof.inferred)
        assertTrue(restored.step(s,false,true).isEmpty())
        val next=s.copy(elapsed=2000,wall=s.wall+1000,cumIn=s.cumIn!!+30.0/3600,chargeCounterSeconds=s.chargeCounterSeconds!!+1)
        restored.step(next,false,true)
        val final=restored.detach()!!.record
        assertEquals(first.chargeAh+30.0/3600,final.chargeAh,1e-8)
        val d=ChargeContinuity.breakdown(final,listOf(final))
        assertEquals(0.0,d.recoveredAh!!,1e-8)
        assertEquals(5.0,d.referenceAh!!,1e-8)
        assertEquals(1,d.gapCount)
    }
    @Test fun onlinePauseResumeAndMovementBoundary(){
        val t=PersistentChargeTracker{"stable"}
        (0L..40L).forEach{t.step(sample(it),false,true)}
        (41L..55L).forEach{t.step(sample(it,0.0,input=100+40/120.0,time=40),false,true)}
        assertNull(t.active)
        t.step(sample(56,input=100+40/120.0,time=40),false,true)
        assertEquals("stable",t.active!!.id)
        assertEquals(14.0,t.active!!.evidence!!.chargeProof!!.pausedSeconds,0.0)
        val end=t.step(sample(57,10.0,speed=20.0),true,true).single()
        assertEquals(ChargePhase.COMPLETE,end.record.evidence!!.chargeProof!!.phase)
        assertFalse(end.record.gapEnd)
    }
    @Test fun rollbackAndUnknownAreReviewNotMerged(){
        val t=PersistentChargeTracker{"one"}
        val r=charged(t)
        var id=0
        val new=PersistentChargeTracker{"new-${++id}"}.apply{restore(r)}
        val s=sample(1000,input=1.0,output=1.0,time=1)
        val old=new.step(s,false,true).single().record
        assertEquals("one",old.id)
        assertEquals(ChargePhase.REVIEW,old.evidence!!.chargeProof!!.phase)
        assertTrue(old.gapEnd)
        (1001L..1035L).forEach{new.step(sample(it,input=1+(it-1000)/120.0,output=1.0,time=it-999),false,true)}
        assertEquals("new-1",new.active!!.id)
        assertEquals(2,ChargeContinuity.group(listOf(old,new.active!!)).size)
    }
    @Test fun unverifiedGapOnlyReferenceAndBilledIdFrozen(){
        val t=PersistentChargeTracker{"one"}
        val r=charged(t)
        val new=PersistentChargeTracker{"next"}.apply{restore(r)}
        val a=new.step(sample(1000,input=r.endIn!!+2,output=r.endOut!!,time=100),false,false).single().record
        assertEquals(0.0,a.evidence!!.chargeProof!!.recoveredAh,0.0)
        assertEquals(2.0,a.evidence!!.chargeProof!!.referenceAh,1e-8)
        assertEquals(1,a.evidence!!.chargeProof!!.unknownGaps)
        val end=new.step(sample(1001,input=r.endIn!!+2,output=r.endOut!!,time=101),false,true,setOf("one")).single()
        assertEquals(ChargePhase.COMPLETE,end.record.evidence!!.chargeProof!!.phase)
        assertNull(new.active)
    }
    private fun battery(input:Double?,output:Double?,current:Double=-30.0)=Battery(80.0,current,90,135.0,120.0,(80*current).toInt(),List(20){4000},listOf(20),20,20,0,0,4,1,1,BmsCounters(chargeAh=input,dischargeAh=output))
    @Test fun capacityGapSeparatesMeasuredRecoveredAndUnknown(){
        val r=CapacityRun(base,base+3600000,true,135.0,20,77,27.0,103.65,0.0,0.0,76.65,0.0,
            Measure(inAh=76.65,inWh=6000.0,seconds=3600.0),trackingGaps=true)
        val next=MeasureSample(1,base+7200000,battery(115.581,0.0),null,false)
        val a=r.advance(next,null,true)
        assertEquals(76.65,a.netAh,1e-8)
        assertEquals(38.931,a.recoveredIn,1e-8)
        assertEquals(115.581,a.correctedNetAh!!,1e-8)
        assertEquals(6000.0,a.totals.inWh,0.0)
        assertEquals(.5,a.coverage,0.0)
        assertEquals(1.0,a.accountedCoverage!!,0.0)
        val b=r.advance(next,null,false)
        assertNull(b.correctedNetAh);assertEquals(38.931,b.referenceIn,1e-8)
        val c=r.advance(next.copy(battery=battery(0.0,0.0)),null,true)
        assertNull(c.correctedNetAh);assertEquals(1,c.unresolvedGaps);assertEquals(0.0,c.recoveredIn,0.0)
        val legacy=r.copy(trackingGaps=false,gaps=1)
        assertNull(legacy.correctedNetAh)
        val offlineFinish=a.finishAt(base+10800000,false)
        assertTrue(offlineFinish.finished);assertEquals(2,offlineFinish.gaps)
        assertNull(offlineFinish.correctedNetAh);assertNull(offlineFinish.counterIn)
        assertEquals(1,offlineFinish.unresolvedGaps)
    }
    @Test fun reserveFixedPackBasisAndFusionReason(){
        val p=RidePreferences()
        assertEquals(0.0,RangeReserve.range(13.5,34.0,72.0,10,135.0)!!,0.0)
        assertEquals(0.0,SessionStats.range(0.0,34.0)!!,0.0)
        assertEquals(57.176470588,RangeReserve.range(40.5,34.0,72.0,10,135.0)!!,1e-6)
        assertNull(RangeReserve.range(null,34.0,72.0,10,135.0))
        val selected=BatteryDisplay(15.0,135.0,11.0,base,"test",true,BatteryConfidence.HIGH,false,learnedCapacity=120.0)
        assertEquals(216.0,selected.usableWh(p)!!,1e-8)
        val raw=battery(100.0,200.0)
        val d=BatteryEngine.display(null,raw,base,BatterySource.FUSION,true)
        assertEquals("尚无独立基准",d.fallbackReason)
        assertEquals(raw.remaining,d.remaining!!,0.0)
        assertNull(BatteryEngine.display(null,raw,base,BatterySource.DASH,true).remaining)
    }
}
