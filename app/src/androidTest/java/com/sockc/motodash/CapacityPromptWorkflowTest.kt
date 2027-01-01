package com.sockc.motodash

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class CapacityPromptWorkflowTest{
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val pack="e8".repeat(32)
    private fun sample(at:Long,wall:Long,current:Double,soc:Int=78)=MeasureSample(at,wall,
        Battery(78.0,current,soc,135.0,105.3,(78*current).toInt(),listOf(3900,3901),listOf(20),20,20,0,0,0,1,1),null,false)
    private fun rec(start:Long,end:Long,phase:ChargePhase)=SessionRecord("capacity-test",pack,SessionKind.CHARGE,start,end,
        seconds=30.0,startSoc=60,endSoc=78,maxDelta=5,maxTemp=20,evidence=SessionEvidence().copy(chargeProof=ChargeProof(phase=phase)))
    private fun clean(block:()->Unit){
        val n=c.getSharedPreferences(NoticeCenter.FILE,0);val old=n.getString("rows",null)
        val master=NoticePrefs.prefs(c);val prev=master.getBoolean(NoticePrefs.MASTER,true);val had=master.contains(NoticePrefs.MASTER)
        try{
            master.edit().putBoolean(NoticePrefs.MASTER,false).commit()
            c.getSharedPreferences("motodash_capacity_prompts_v1",0).edit().remove(pack).commit()
            c.getSharedPreferences("motodash_advanced_v1",0).edit().remove(pack).commit()
            CapacityPrompts.invalidate();AdvancedStore.invalidate();NoticeCenter.invalidate();block()
        }finally{
            CapacityPrompts.invalidate();AdvancedStore.invalidate()
            c.getSharedPreferences("motodash_capacity_prompts_v1",0).edit().remove(pack).commit()
            c.getSharedPreferences("motodash_advanced_v1",0).edit().remove(pack).commit()
            val edit=n.edit();if(old==null)edit.remove("rows")else edit.putString("rows",old);edit.commit();NoticeCenter.invalidate()
            val p=master.edit();if(had)p.putBoolean(NoticePrefs.MASTER,prev)else p.remove(NoticePrefs.MASTER);p.commit()
        }
    }
    private fun emit(s:MeasureSample,r:SessionRecord){
        AdvancedStore.sample(c,pack,s)
        CapacityPrompts.observe(c,pack,r,s,135.0)
    }
    @Test fun oncePerSessionAndOfflineDoesNotEnd()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis();val r=rec(w-30000,w,ChargePhase.CHARGING)
        emit(sample(t,w,-8.0),r)
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingStart)
        val id=CapacityPrompts.load(c,pack)!!.id(NoticeKind.CAPACITY_START)
        assertEquals(1,NoticeCenter.state.value.rows.count{it.id==id})
        CapacityPrompts.invalidate()
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingStart)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,"other",135.0))
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,false,pack,135.0))
        CapacityPrompts.observe(c,pack,r,null,135.0)
        CapacityPrompts.invalidate()
        assertFalse(CapacityPrompts.load(c,pack)!!.pendingEnd)
        assertEquals(CapacityPromptDecision.IGNORED,CapacityPrompts.load(c,pack)!!.start)
        emit(sample(t+1000,w+1000,-8.0),r)
        assertEquals(1,NoticeCenter.state.value.rows.count{it.id==id})
    }
    @Test fun exactEndAnchorSurvivesRestartAndDelayedDischargeIsNotInvented()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        val r=rec(w-60000,w,ChargePhase.CHARGING)
        emit(sample(t-20000,w-20000,-8.0),r)
        for(i in 15L downTo 0L)emit(sample(t-i*1000,w-i*1000,0.0),r.copy(evidence=r.evidence!!.copy(chargeProof=ChargeProof(phase=ChargePhase.PAUSED))))
        val decision=CapacityPrompts.load(c,pack)!!
        assertTrue(decision.pendingEnd)
        assertEquals(w,decision.anchor!!.dischargeStart.start)
        assertEquals(78.0,decision.anchor!!.dischargeStart.startVoltage!!,0.0)
        AdvancedStore.pause(c);AdvancedStore.invalidate();CapacityPrompts.invalidate()
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingEnd)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0)) // offline cannot prove charging has not resumed
        assertNull(AdvancedStore.load(c,pack).run)
        val fresh=sample(SystemClock.elapsedRealtime(),w+60000,5.0,77)
        AdvancedStore.sample(c,pack,fresh);CapacityPrompts.observe(c,pack,null,fresh,135.0)
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0))
        val run=AdvancedStore.load(c,pack).run!!
        assertFalse(run.charge);assertEquals(w,run.start);assertEquals(78,run.startSoc)
        assertEquals(0.0,run.netAh,0.0);assertTrue(AdvancedStore.load(c,pack).reports.isEmpty())
        AdvancedStore.sample(c,pack,sample(fresh.at+1000,w+61000,5.0,77))
        val later=AdvancedStore.load(c,pack).run!!
        assertEquals(w,later.start);assertEquals(0.0,later.netAh,0.0)
        assertEquals(1,later.unresolvedGaps);assertNull(later.correctedNetAh)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0))
        assertEquals(1,NoticeCenter.state.value.rows.count{it.pack==pack&&it.kind==NoticeKind.CAPACITY_END})
    }
    @Test fun resumedChargeWithdrawsEndAndDoesNotRealert()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        val r=rec(w-60000,w,ChargePhase.CHARGING)
        emit(sample(t-20000,w-20000,-8.0),r)
        val idle=r.copy(evidence=r.evidence!!.copy(chargeProof=ChargeProof(phase=ChargePhase.PAUSED)))
        for(i in 15L downTo 0L)emit(sample(t-i*1000,w-i*1000,0.0),idle)
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingEnd)
        emit(sample(t+1000,w+1000,-8.0),r)
        assertFalse(CapacityPrompts.load(c,pack)!!.pendingEnd)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0))
        assertNull(AdvancedStore.load(c,pack).run)
        assertEquals(1,NoticeCenter.state.value.rows.count{it.pack==pack&&it.kind==NoticeKind.CAPACITY_END})
    }
    @Test fun matchingChargeDetectorFinalizesAtSameCheckpoint()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        val existing=CapacityRun(w-40000,w-20000,true,135.0,60,77,81.0,104.0,null,null,null,null,
            totals=Measure(inAh=0.1,inWh=7.8,seconds=20.0),trackingGaps=true,startVoltage=74.0,endVoltage=78.0)
        val json=org.json.JSONObject().put("run",AdvancedStore.runJson(existing)).put("reports",org.json.JSONArray()).toString()
        assertTrue(c.getSharedPreferences("motodash_advanced_v1",0).edit().putString(pack,json).commit())
        AdvancedStore.invalidate()
        val r=rec(w-60000,w,ChargePhase.CHARGING)
        emit(sample(t-20000,w-20000,-8.0),r)
        assertEquals(CapacityPromptDecision.EXISTING,CapacityPrompts.load(c,pack)!!.start)
        val idle=r.copy(evidence=r.evidence!!.copy(chargeProof=ChargeProof(phase=ChargePhase.PAUSED)))
        for(i in 15L downTo 0L)emit(sample(t-i*1000,w-i*1000,0.0),idle)
        val expected=CapacityPrompts.load(c,pack)!!.anchor!!.chargeRun!!
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0))
        val state=AdvancedStore.load(c,pack)
        assertEquals(expected.copy(finished=true),state.reports.single())
        assertEquals(w,state.run!!.start)
        assertFalse(state.run!!.charge)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_END,true,pack,135.0))
        assertEquals(1,AdvancedStore.load(c,pack).reports.size)
    }
    @Test fun unrelatedDischargeRunIsNotOverwrittenByChargingOffer()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        val existing=CapacityRun(w-40000,w-20000,false,135.0,95,78,128.0,105.3,null,null,null,null,
            totals=Measure(outAh=0.1,outWh=7.8,seconds=20.0),trackingGaps=true,startVoltage=84.0,endVoltage=78.0)
        val json=org.json.JSONObject().put("run",AdvancedStore.runJson(existing)).put("reports",org.json.JSONArray()).toString()
        assertTrue(c.getSharedPreferences("motodash_advanced_v1",0).edit().putString(pack,json).commit())
        AdvancedStore.invalidate()
        val r=rec(w-30000,w,ChargePhase.CHARGING)
        emit(sample(t,w,-8.0),r)
        val held=AdvancedStore.load(c,pack).run
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingStart)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,pack,135.0))
        assertEquals(held,AdvancedStore.load(c,pack).run)
        assertTrue(AdvancedStore.load(c,pack).reports.isEmpty())
    }
    /** The tracker confirms charging only after the onset; keep the last real
     * discharge sample and start new measurement only on explicit acceptance. */
    private fun transition():Pair<SessionRecord,CapacityRun>{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        AdvancedStore.sample(c,pack,sample(t-1000,w-1000,5.0,79))
        assertTrue(AdvancedStore.start(c,pack,false,135.0))
        AdvancedStore.sample(c,pack,sample(t-500,w-500,5.0,78))
        val anchor=checkNotNull(AdvancedStore.load(c,pack).run)
        val r=rec(w-25,w,ChargePhase.CHARGING)
        emit(sample(t,w,-8.0),r)
        assertEquals(anchor,CapacityPrompts.load(c,pack)!!.dischargeEnd)
        return r to anchor
    }
    @Test fun dischargeToChargeUsesExactAnchorAndDoesNotBackfill()=clean{
        val (r,anchor)=transition()
        assertTrue(CapacityPrompts.load(c,pack)!!.pendingStart)
        assertTrue(AdvancedStore.load(c,pack).reports.isEmpty())
        CapacityPrompts.invalidate()
        assertEquals(anchor,CapacityPrompts.load(c,pack)!!.dischargeEnd)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,pack,135.0))
        // Re-establish live receiving evidence after reminder reload.
        android.os.SystemClock.sleep(5)
        val fresh=sample(SystemClock.elapsedRealtime(),System.currentTimeMillis(),-8.0)
        emit(fresh,r)
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,pack,135.0))
        val state=AdvancedStore.load(c,pack)
        assertEquals(anchor.copy(finished=true),state.reports.single())
        assertTrue(state.run!!.charge)
        assertEquals(fresh.wall,state.run!!.start)
        assertEquals(0.0,state.run!!.netAh,0.0)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,pack,135.0))
        AdvancedStore.invalidate()
        assertEquals(anchor.copy(finished=true),AdvancedStore.load(c,pack).reports.single())
        assertTrue(AdvancedStore.load(c,pack).run!!.charge)
    }
    @Test fun closeOnlyPreservesDischargeWithoutStartingCharge()=clean{
        val (r,anchor)=transition()
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,false,pack,135.0,closeOnly=true))
        val state=AdvancedStore.load(c,pack)
        assertNull(state.run)
        assertEquals(anchor.copy(finished=true),state.reports.single())
    }
    @Test fun ignoreLeavesExistingDischargeAndNoDuplicateReport()=clean{
        val (r,_)=transition()
        val held=AdvancedStore.load(c,pack).run
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,false,pack,135.0))
        assertEquals(held,AdvancedStore.load(c,pack).run)
        assertTrue(AdvancedStore.load(c,pack).reports.isEmpty())
    }

    @Test fun confirmedExternalChargeFreezesDischargeAcrossIgnoreAndProcessRestart()=clean{
        val (r,anchor)=transition()
        assertEquals(anchor,AdvancedStore.load(c,pack).run)
        assertTrue(AdvancedStore.load(c,pack).dischargeHeld)
        assertNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,false,pack,135.0))
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        emit(sample(t,w,-8.0),r)
        emit(sample(t+1000,w+1000,-8.0),r)
        assertEquals(anchor,AdvancedStore.load(c,pack).run)
        AdvancedStore.pause(c);AdvancedStore.invalidate();CapacityPrompts.invalidate()
        assertTrue(AdvancedStore.load(c,pack).dischargeHeld)
        emit(sample(t+2000,w+2000,-8.0),r)
        assertEquals(anchor,AdvancedStore.load(c,pack).run)
        assertTrue(AdvancedStore.load(c,pack).reports.isEmpty())
        AdvancedStore.finish(c,pack)
        val settled=AdvancedStore.load(c,pack)
        assertFalse(settled.dischargeHeld)
        assertNull(settled.run)
        assertEquals(anchor.copy(finished=true),settled.reports.single())
    }
    @Test fun missedOnsetRetainsObservedPartialRunAndNeverClaimsExactEndpoint()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        val previous=CapacityRun(w-40000,w-20000,false,135.0,95,78,128.0,105.3,null,null,null,null,
            totals=Measure(outAh=0.1,outWh=7.8,seconds=20.0),trackingGaps=true,startVoltage=84.0,endVoltage=78.0)
        val json=org.json.JSONObject().put("run",AdvancedStore.runJson(previous)).put("reports",org.json.JSONArray()).toString()
        assertTrue(c.getSharedPreferences("motodash_advanced_v1",0).edit().putString(pack,json).commit())
        AdvancedStore.invalidate()
        val r=rec(w-10000,w,ChargePhase.CHARGING)
        emit(sample(t,w,-8.0),r)
        val held=AdvancedStore.load(c,pack)
        assertTrue(held.dischargeHeld)
        assertFalse(held.dischargeHeldExact)
        assertEquals(previous,held.run)
        assertNull(CapacityPrompts.load(c,pack)!!.dischargeEnd)
        assertNotNull(CapacityPrompts.choose(c,pack,r.id,NoticeKind.CAPACITY_START,true,pack,135.0))
        assertFalse(AdvancedStore.start(c,pack,true,135.0))
        assertEquals(previous,AdvancedStore.load(c,pack).run)
        AdvancedStore.finish(c,pack)
        assertEquals(previous.copy(finished=true,endUnconfirmed=true),AdvancedStore.load(c,pack).reports.single())
    }

    @Test fun counterIdentitySurvivesRestartAndReplacementCannotProvideDetectorGapDelta()=clean{
        val t=SystemClock.elapsedRealtime();val w=System.currentTimeMillis()
        fun counters(at:Long,wall:Long,input:Double,output:Double):MeasureSample{
            val p=sample(at,wall,5.0)
            return p.copy(battery=p.battery.copy(counters=BmsCounters(chargeAh=input,dischargeAh=output)))
        }
        val a=ChargeCounterObservation("a".repeat(64),7L,true)
        val b=ChargeCounterObservation("b".repeat(64),7L,true)
        AdvancedStore.sample(c,pack,counters(t,w,10.0,20.0),a)
        assertTrue(AdvancedStore.start(c,pack,false,135.0))
        AdvancedStore.pause(c);AdvancedStore.invalidate()
        assertEquals(a.source,AdvancedStore.load(c,pack).run!!.counterSource)
        AdvancedStore.sample(c,pack,counters(t+10000,w+10000,10.01,20.01),b)
        val run=AdvancedStore.load(c,pack).run!!
        assertFalse(run.validCounters)
        assertNull(run.counterIn)
        assertNull(run.counterOut)
        assertEquals(1,run.unresolvedGaps)
        assertNull(run.gapEvidence.single().input)
        assertNull(run.gapEvidence.single().output)
        assertNull(run.correctedNetAh)
    }
}
