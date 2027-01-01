package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CounterEnergyRc6Test{
    private val t=1_700_000_000_000L
    private val key="a".repeat(64)
    private val device="b".repeat(64)
    private fun frame(s:Long,input:Double?=100.0,output:Double?=200.0,current:Double=0.0,process:String="live",
        boot:Long?=1L,family:BmsFamily=BmsFamily.ANT,stationary:Boolean=false)=
        CounterEnergyFrame(key,device,family,t+s*1000,s*1000,boot,process,current,76.0,input,output,null,null,70,94.5,135.0,null,null,stationary)
    private class Run{
        var state:CounterEnergyCheckpoint?=null
        val rows=mutableListOf<CounterEnergyRecord>()
        fun add(p:CounterEnergyFrame){val step=CounterEnergyPolicy.step(state,p);state=step.state;rows+=step.rows}
        fun missing()=rows.filter{it.kind!=CounterEnergyKind.ONLINE}
    }
    private fun ready()=Run().apply{for(s in 0L..60L)add(frame(s));assertTrue(state!!.synchronized)}
    @Test fun offlineBothDirectionsAndRegenUnclassifiedNoWhAndExactlyOnce(){
        val r=ready()
        // A whole missing interval contains BOTH directions: it cannot prove
        // external charge, parking or regenerative riding independently.
        r.add(frame(3600,110.0,203.0))
        assertTrue(r.missing().isEmpty())
        for(s in 3601L..3720L)r.add(frame(s,110.0,203.0))
        val e=r.missing().single()
        assertEquals(CounterEnergyKind.UNCLASSIFIED,e.kind)
        assertEquals(10.0,e.inputAh!!,1e-8);assertEquals(3.0,e.outputAh!!,1e-8)
        assertEquals(Measure(),e.online);assertEquals(Measure(),e.parking)
        assertEquals(t+60_000,e.gapStart);assertEquals(t+3_600_000,e.gapEnd)
        r.add(frame(3720,110.0,203.0))
        for(s in 3721L..3841L)r.add(frame(s,110.0,203.0))
        assertEquals(1,r.missing().size)
    }
    @Test fun subtractOnlineCoverageAndDoNotPayPriorDelayedCounterTwice(){
        val r=ready()
        // Online readout is delayed for one minute. The reconnect counter
        // includes that 1Ah, then another 2Ah in the offline interval.
        for(s in 61L..120L)r.add(frame(s,current=-60.0))
        val measuredBefore=r.rows.filter{it.kind==CounterEnergyKind.ONLINE}.sumOf{it.online.inAh}
        r.add(frame(360,103.0,current=0.0))
        for(s in 361L..480L)r.add(frame(s,103.0))
        val e=r.missing().single()
        assertEquals(CounterEnergyKind.UNCLASSIFIED,e.kind)
        assertTrue(e.inputAh!!<3.0)
        assertEquals(3.0-e.comparedOnlineIn,e.inputAh!!+e.uncertaintyIn,1e-7)
        assertEquals(measuredBefore,e.comparedOnlineIn,1e-7)
        assertTrue(e.inputAh!! in 1.9..2.1)
    }
    @Test fun counterLagsAfterReconnectWaitAndUseOnlySettledWindow(){
        val r=ready();r.add(frame(120))
        for(s in 121L..170L)r.add(frame(s))
        assertTrue(r.missing().isEmpty())
        for(s in 171L..239L)r.add(frame(s,input=101.0))
        assertTrue(r.missing().isEmpty())
        r.add(frame(240,input=101.0))
        assertEquals(1.0,r.missing().single().inputAh!!,1e-8)
    }
    @Test fun rebootAndUncleanDeathOnlyReferenceButCleanSameBootCanContinue(){
        val r=ready();r.add(frame(3600,110.0,203.0,process="restart",boot=2L))
        assertEquals(CounterEnergyKind.REFERENCE,r.missing().single().kind)
        assertFalse(r.missing().single().compensated)
        val crash=ready();crash.add(frame(3600,110.0,process="restart"))
        assertEquals(CounterEnergyKind.REFERENCE,crash.missing().single().kind)
        val clean=ready();clean.state=clean.state!!.copy(cleanClose=true)
        clean.add(frame(3600,110.0,process="restart"))
        for(s in 3601L..3720L)clean.add(frame(s,110.0,process="restart"))
        assertEquals(CounterEnergyKind.UNCLASSIFIED,clean.missing().single().kind)
    }
    @Test fun rolloverHugeJumpAndSocDriftCannotCreatePhantomAh(){
        val reset=ready();reset.add(frame(61,0.0,0.0))
        assertEquals(CounterEnergyKind.RESET,reset.missing().single().kind)
        assertNull(reset.missing().single().inputAh)
        val huge=ready();for(s in 61L..120L)huge.add(frame(s,input=1e6))
        assertEquals(CounterEnergyKind.MISMATCH,huge.missing().single().kind)
        assertFalse(huge.missing().single().compensated)
        val soc=ready()
        for(s in 61L..120L)soc.add(frame(s).copy(soc=50,remaining=68.0))
        assertTrue(soc.missing().isEmpty())
        assertEquals(0.0,soc.rows.sumOf{it.online.outAh},0.0)
    }
    @Test fun unsupportedJbdJkStillIntegrateWithoutInventingCounterValues(){
        for(family in listOf(BmsFamily.JBD,BmsFamily.JK)){
            val r=Run();for(s in 0L..5L)r.add(frame(s,null,null,10.0,family=family))
            r.add(frame(100,null,null,10.0,family=family))
            assertEquals(10.0*5/3600,r.rows.sumOf{it.online.outAh},1e-8)
            assertEquals(CounterEnergyKind.REFERENCE,r.missing().single().kind)
            assertNull(r.missing().single().outputAh)
        }
    }
    @Test fun parkingRequiresObservedDwellAndNeverBridgesOfflineOrCloud(){
        val r=Run()
        for(s in 0L..120L)r.add(frame(s,current=.5,stationary=true,output=200.0+s*.5/3600))
        assertEquals(60.0,r.rows.sumOf{it.parking.seconds},1e-7)
        val parks=r.rows.filter{it.parking.seconds>0}
        assertEquals(70,parks.first().parkingStartSoc);assertEquals(70,parks.last().parkingEndSoc)
        assertTrue(r.rows.filter{it.parking.seconds==0.0}.all{it.parkingStartSoc==null&&it.parkingEndSoc==null})
        val observed=r.rows.sumOf{it.parking.outAh}
        r.add(frame(1000,current=.5,stationary=true,output=200.5))
        assertEquals(observed,r.rows.sumOf{it.parking.outAh},1e-8)
        for(s in 1001L..1120L)r.add(frame(s,input=101.0,current=0.0,stationary=false,output=200.5))
        assertTrue(r.missing().all{it.kind!=CounterEnergyKind.PARKING&&it.kind!=CounterEnergyKind.CHARGE})
        assertEquals(observed,r.rows.sumOf{it.parking.outAh},1e-8)
    }
    @Test fun signCrossingSeparatesMeasuredInAndOutWithoutCancelling(){
        val a=frame(1,current=-10.0);val b=frame(3,current=10.0)
        val m=CounterEnergyPolicy.measured(a,b)
        assertEquals(5.0/3600,m.inAh,1e-8);assertEquals(5.0/3600,m.outAh,1e-8)
        assertEquals(76*m.inAh,m.inWh,1e-8);assertEquals(76*m.outAh,m.outWh,1e-8)
    }
    private fun sample(s:Long,counters:Boolean=true,lag:Boolean=false)=SessionSample(key,s*1000,t+s*1000,0.0,-900.0,-12.5,60,5,20,
        cumIn=if(counters)100.0+12.5*(if(lag)0 else s)/3600 else null,cumOut=if(counters)30.0 else null,
        chargeCounterSeconds=if(counters)1000+s else null)
    @Test fun counterlessShortChargeGapRetainsLogicalSessionButNoRecoveredAh(){
        val p=PersistentChargeTracker{"charge"};val o=ChargeCounterObservation(key,1L,false)
        for(s in 1L..32L)p.step(sample(s,false),false,false,observation=o)
        val before=p.captureRecord!!;assertTrue(before.qualified)
        p.detach();p.step(sample(50,false),false,false,observation=o)
        val after=p.captureRecord!!
        assertEquals(before.id,after.id);assertEquals(before.chargeAh,after.chargeAh,1e-8)
        assertEquals(0.0,after.evidence!!.chargeProof!!.recoveredAh,0.0)
        assertTrue(after.evidence!!.chargeProof!!.inferred);assertEquals(1,after.evidence!!.chargeProof!!.unknownGaps)
    }
    @Test fun receiptNoticeLinksOnlyAlreadyCoveredPureChargeAndMixedResidualUsesOwnEvidence(){
        val row=CounterEnergyRecord(key,t,t+10_000,CounterEnergyKind.UNCLASSIFIED,0.0,0.0,sessionId="session",coveredChargeAh=2.0)
        assertEquals(CounterEnergyNotice("CHARGE",2.0,null,"session"),row.notice())
        assertEquals(CounterEnergyNotice("UNCLASSIFIED",1.0,.2,null),row.copy(inputAh=1.0,outputAh=.2).notice())
        assertNull(row.copy(coveredChargeAh=0.0,sessionId=null).notice())
        assertNull(row.copy(kind=CounterEnergyKind.ONLINE).notice())
    }
    @Test fun delayedChargeCounterOnlineDebtDoesNotBecomeRecovery(){
        val p=PersistentChargeTracker{"charge"};val o=ChargeCounterObservation(key,1L,true)
        for(s in 1L..32L)p.step(sample(s,lag=true),false,true,observation=o)
        p.detach();p.step(sample(40),false,true,observation=o)
        val proof=p.captureRecord!!.evidence!!.chargeProof!!
        assertEquals(0.0,proof.recoveredAh,0.0);assertTrue(proof.referenceAh>0)
    }
    @Test fun longGapWithoutChargeTimeWitnessIsReviewNotForcedMerge(){
        val p=PersistentChargeTracker{"charge"};val o=ChargeCounterObservation(key,1L,true)
        for(s in 1L..32L)p.step(sample(s),false,true,observation=o)
        val old=p.detach()!!.record
        val r=PersistentChargeTracker{"next"}.apply{restore(old)}
        val resumed=sample(32+8*3600L).copy(cumIn=old.endIn!!+1.0,cumOut=old.endOut,chargeCounterSeconds=null,elapsed=1000)
        val result=r.step(resumed,false,true).single().record
        assertEquals(old.id,result.id)
        assertEquals(ChargePhase.REVIEW,result.evidence!!.chargeProof!!.phase)
        assertEquals(old.chargeAh,result.chargeAh,1e-8)
    }

}
